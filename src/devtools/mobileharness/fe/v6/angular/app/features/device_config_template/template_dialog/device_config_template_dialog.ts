/**
 * @fileoverview ATS Device config template dialog. Loads the controller-wide
 * template and shows it read-only, with how many devices differ from each
 * dimension; a template without dimensions opens in the dimension editor.
 * Saves the edited template or clears it, and closes with what the flow
 * continues with.
 */

import {
  ChangeDetectionStrategy,
  Component,
  computed,
  DestroyRef,
  inject,
  linkedSignal,
  signal,
  viewChild,
} from '@angular/core';
import {rxResource, takeUntilDestroyed} from '@angular/core/rxjs-interop';
import {MatButtonModule} from '@angular/material/button';
import {MatDialog, MatDialogRef} from '@angular/material/dialog';
import {MatIconModule} from '@angular/material/icon';
import {MatProgressSpinnerModule} from '@angular/material/progress-spinner';
import {Observable, of} from 'rxjs';
import {filter} from 'rxjs/operators';

import {TemplateDimension} from '../../../core/models/device_config_models';
import {CONFIG_SERVICE} from '../../../core/services/config/config_service';
import {DimensionFormComponent} from '../../../shared/components/config_common/dimension_form/dimension_form';
import {DIMENSION_SECTIONS} from '../../../shared/components/config_common/dimension_form/dimension_form_utils';
import {DimensionSectionHeadComponent} from '../../../shared/components/config_common/dimension_form/dimension_section_head';
import {ConfirmDialog} from '../../../shared/components/confirm_dialog/confirm_dialog';
import {Dialog} from '../../../shared/components/dialog/dialog';
import {getErrorMessage} from '../../../shared/utils/error_utils';
import {
  DeviceConfigTemplateDialogResult,
  getDriftLabel,
} from './device_config_template_dialog_utils';

/** Dialog editing the controller-wide ATS device config template. */
@Component({
  selector: 'app-device-config-template-dialog',
  standalone: true,
  templateUrl: './device_config_template_dialog.ng.html',
  styleUrl: './device_config_template_dialog.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [
    Dialog,
    DimensionFormComponent,
    DimensionSectionHeadComponent,
    MatButtonModule,
    MatIconModule,
    MatProgressSpinnerModule,
  ],
})
export class DeviceConfigTemplateDialog {
  private readonly configService = inject(CONFIG_SERVICE);
  private readonly destroyRef = inject(DestroyRef);
  private readonly dialog = inject(MatDialog);
  private readonly dialogRef =
    inject<
      MatDialogRef<DeviceConfigTemplateDialog, DeviceConfigTemplateDialogResult>
    >(MatDialogRef);

  private readonly form = viewChild(DimensionFormComponent);

  /** The controller-wide template with what the dimension editor offers. */
  readonly template = rxResource({
    stream: () => this.configService.getDeviceConfigTemplate(),
  });
  readonly loadError = computed(() =>
    getErrorMessage(
      this.template.error(),
      'Failed to load device config template.',
    ),
  );
  private readonly response = computed(() =>
    this.template.hasValue() ? this.template.value() : undefined,
  );
  readonly dimensions = computed(
    () => this.response()?.deviceConfigTemplate?.dimensions ?? [],
  );
  readonly curatedDimensions = computed(
    () => this.response()?.curatedDimensions ?? [],
  );
  readonly candidateKeys = computed(() => this.response()?.candidateKeys ?? []);
  readonly blockedDimensionNames = computed(
    () => this.response()?.blockedDimensionNames ?? [],
  );

  private readonly hasSavedTemplate = computed(
    () => this.dimensions().length > 0,
  );
  /**
   * Whether the dimension editor is shown instead of the saved template. A
   * template without dimensions opens in the editor.
   */
  readonly isEditing = linkedSignal(() => !this.hasSavedTemplate());
  readonly dialogTitle = computed(() =>
    this.isEditing() && this.hasSavedTemplate()
      ? 'Edit device config template'
      : 'Device config template',
  );

  /**
   * The saved dimensions by section, each with how many devices differ from
   * it.
   */
  readonly overviewSections = computed(() => {
    const dimensions = this.dimensions();
    const deviceCount = this.response()?.deviceCount ?? 0;
    return DIMENSION_SECTIONS.map((section) => ({
      ...section,
      dimensions: dimensions
        .filter(
          (dimension) => dimension.dimensionList === section.dimensionList,
        )
        .map(({name, dimensionList, values, differingDeviceCount = 0}) => ({
          name,
          dimensionList,
          values,
          differingDeviceCount,
          driftLabel: getDriftLabel(differingDeviceCount, deviceCount),
        })),
    }));
  });

  readonly isSaving = signal(false);
  /** Why the last save failed; empty when it did not. */
  readonly saveError = signal('');
  readonly canSave = computed(
    () => !this.isSaving() && (this.form()?.canSave() ?? false),
  );

  constructor() {
    // The dialog decides itself when it closes, to keep unsaved edits.
    this.dialogRef.disableClose = true;
    this.dialogRef
      .backdropClick()
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe(() => {
        this.close();
      });
    this.dialogRef
      .keydownEvents()
      .pipe(
        filter((event) => event.key === 'Escape'),
        takeUntilDestroyed(this.destroyRef),
      )
      .subscribe(() => {
        this.close();
      });
  }

  /** Saves the edited template. */
  save(): void {
    const dimensions = this.form()?.draft();
    if (this.canSave() && dimensions) {
      this.store(dimensions);
    }
  }

  /** Removes all dimensions from the saved template, after confirmation. */
  clear(): void {
    this.dialog
      .open(ConfirmDialog, {
        data: {
          title: 'Clear template?',
          content:
            'New devices will no longer get dimensions from the template. ' +
            'Next you can choose whether to remove them from existing ' +
            'devices too.',
          type: 'error',
          customIcon: 'delete',
          primaryButtonLabel: 'Clear template',
          secondaryButtonLabel: 'Cancel',
        },
      })
      .afterClosed()
      .pipe(
        filter((result) => result === 'primary'),
        takeUntilDestroyed(this.destroyRef),
      )
      .subscribe(() => {
        this.store([]);
      });
  }

  /**
   * Closes the dialog to apply a saved dimension to the devices that differ
   * from it.
   */
  applyDimension(dimension: TemplateDimension): void {
    this.dialogRef.close({dimensionToApply: dimension});
  }

  /**
   * Leaves the dimension editor without saving: back to the saved template,
   * or out of the dialog when no template is saved.
   */
  cancelEdit(): void {
    this.confirmDiscard().subscribe(() => {
      if (this.hasSavedTemplate()) {
        this.saveError.set('');
        this.isEditing.set(false);
      } else {
        this.dialogRef.close();
      }
    });
  }

  /** Closes the dialog, unless it is saving or the user keeps their edits. */
  close(): void {
    if (this.isSaving()) return;
    this.confirmDiscard().subscribe(() => {
      this.dialogRef.close();
    });
  }

  /**
   * Stores the dimensions as the template and closes the dialog with the
   * response. The dialog stays locked meanwhile; when storing fails, it shows
   * the error and keeps the edits.
   */
  private store(dimensions: TemplateDimension[]): void {
    this.isSaving.set(true);
    this.saveError.set('');
    this.configService
      .updateDeviceConfigTemplate({dimensions})
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe({
        next: (updated) => {
          this.dialogRef.close({updated});
        },
        error: (err) => {
          this.saveError.set(getErrorMessage(err, 'Request failed.'));
          this.isSaving.set(false);
        },
      });
  }

  /**
   * Emits once the edits can be dropped: at once when there are none,
   * otherwise when the user confirms to discard them.
   */
  private confirmDiscard(): Observable<unknown> {
    if (!this.form()?.isDirty()) return of(undefined);
    return this.dialog
      .open(ConfirmDialog, {
        data: {
          title: 'Discard changes?',
          content: 'Your edits to the device config template are not saved.',
          type: 'warning',
          primaryButtonLabel: 'Discard',
          secondaryButtonLabel: 'Keep editing',
        },
      })
      .afterClosed()
      .pipe(filter((result) => result === 'primary'));
  }
}
