/**
 * @fileoverview Device configuration dialog that edits the Supported and
 * Required dimensions of a single device. It opens in the dimension editor
 * and saves the edited dimensions as a whole.
 */

import {
  ChangeDetectionStrategy,
  Component,
  computed,
  DestroyRef,
  inject,
  signal,
  viewChild,
} from '@angular/core';
import {rxResource, takeUntilDestroyed} from '@angular/core/rxjs-interop';
import {MatButtonModule} from '@angular/material/button';
import {MAT_DIALOG_DATA, MatDialogRef} from '@angular/material/dialog';
import {MatIconModule} from '@angular/material/icon';
import {MatProgressSpinnerModule} from '@angular/material/progress-spinner';

import {CONFIG_SERVICE} from '../../../../../core/services/config/config_service';
import {DimensionFormComponent} from '../../../../../shared/components/config_common/dimension_form/dimension_form';
import {ConfigErrorBannerComponent} from '../../../../../shared/components/config_common/error_banner/error_banner';
import {ConfigLoadStatusComponent} from '../../../../../shared/components/config_common/load_status/load_status';
import {Dialog} from '../../../../../shared/components/dialog/dialog';
import {useUnsavedChangesGuard} from '../../../../../shared/composables/unsaved_changes_guard';
import {getErrorMessage} from '../../../../../shared/utils/error_utils';
import {
  DEVICE_DIMENSION_LABELS,
  DeviceDimensionsDialogData,
  DeviceDimensionsDialogResult,
} from './device_dimensions_dialog_utils';

/** Dialog editing the configured dimensions of a device. */
@Component({
  selector: 'app-device-dimensions-dialog',
  standalone: true,
  templateUrl: './device_dimensions_dialog.ng.html',
  styleUrl: './device_dimensions_dialog.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [
    ConfigErrorBannerComponent,
    ConfigLoadStatusComponent,
    Dialog,
    DimensionFormComponent,
    MatButtonModule,
    MatIconModule,
    MatProgressSpinnerModule,
  ],
})
export class DeviceDimensionsDialog {
  private readonly configService = inject(CONFIG_SERVICE);
  readonly data = inject<DeviceDimensionsDialogData>(MAT_DIALOG_DATA);
  private readonly destroyRef = inject(DestroyRef);
  private readonly dialogRef =
    inject<MatDialogRef<DeviceDimensionsDialog, DeviceDimensionsDialogResult>>(
      MatDialogRef,
    );

  private readonly form = viewChild(DimensionFormComponent);

  /** The configured dimensions with what the dimension editor offers. */
  readonly deviceDimensions = rxResource({
    stream: () =>
      this.configService.getDeviceDimensionConfig({
        deviceId: this.data.deviceId,
        hostName: this.data.hostName,
      }),
  });
  private readonly response = computed(() =>
    this.deviceDimensions.hasValue()
      ? this.deviceDimensions.value()
      : undefined,
  );
  readonly dimensions = computed(() => this.response()?.dimensions ?? []);
  readonly curatedDimensions = computed(
    () => this.response()?.curatedDimensions ?? [],
  );
  readonly candidateKeys = computed(() => this.response()?.candidateKeys ?? []);
  readonly blockedDimensionNames = computed(
    () => this.response()?.blockedDimensionNames ?? [],
  );

  readonly labels = DEVICE_DIMENSION_LABELS;

  readonly isSaving = signal(false);
  /** Why the last save failed; empty when it did not. */
  readonly saveError = signal('');
  readonly canSave = computed(
    () => !this.isSaving() && (this.form()?.canSave() ?? false),
  );

  /** Asks before unsaved edits are dropped, also on Escape and backdrop. */
  private readonly guard = useUnsavedChangesGuard(this.dialogRef, {
    isDirty: () => this.form()?.isDirty() ?? false,
    isLocked: () => this.isSaving(),
    message: `Your dimension edits for ${this.data.deviceId} are not saved.`,
  });

  /** Closes the dialog, unless it is saving or the user keeps their edits. */
  close(): void {
    this.guard.close();
  }

  /**
   * Saves the edited dimensions and closes the dialog. The dialog stays
   * locked meanwhile; when saving fails, it shows the error and keeps the
   * edits.
   */
  save(): void {
    const dimensions = this.form()?.draft();
    if (!this.canSave() || !dimensions) return;
    this.isSaving.set(true);
    this.saveError.set('');
    this.configService
      .updateDeviceDimensionConfig({
        deviceId: this.data.deviceId,
        hostName: this.data.hostName,
        dimensions,
      })
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe({
        next: () => {
          this.dialogRef.close('saved');
        },
        error: (err) => {
          this.saveError.set(getErrorMessage(err, 'Request failed.'));
          this.isSaving.set(false);
        },
      });
  }
}
