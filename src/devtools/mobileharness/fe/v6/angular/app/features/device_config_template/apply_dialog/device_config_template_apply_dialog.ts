/**
 * @fileoverview Apply template changes dialog. After the ATS device config
 * template changed, lets the user choose, dimension by dimension, which
 * existing devices get the change, and applies the changes to them.
 */

import {KeyValuePipe} from '@angular/common';
import {
  ChangeDetectionStrategy,
  Component,
  computed,
  DestroyRef,
  inject,
  linkedSignal,
  signal,
} from '@angular/core';
import {rxResource, takeUntilDestroyed} from '@angular/core/rxjs-interop';
import {FormControl, Validators} from '@angular/forms';
import {MatButtonModule} from '@angular/material/button';
import {MAT_DIALOG_DATA, MatDialogRef} from '@angular/material/dialog';
import {MatIconModule} from '@angular/material/icon';
import {MatProgressSpinnerModule} from '@angular/material/progress-spinner';
import {MatStepperModule} from '@angular/material/stepper';
import {MatTableModule} from '@angular/material/table';
import {of} from 'rxjs';
import {catchError, map} from 'rxjs/operators';

import {
  GetDeviceConfigTemplateDriftResponse,
  TemplateDimensionApply,
  TemplateDimensionApplyResult,
  TemplateDimensionTarget,
} from '../../../core/models/device_config_models';
import {CONFIG_SERVICE} from '../../../core/services/config/config_service';
import {DiffChipsComponent} from '../../../shared/components/config_common/diff_chips/diff_chips';
import {Dialog} from '../../../shared/components/dialog/dialog';
import {PluralPipe} from '../../../shared/pipes/plural_pipe';
import {getErrorMessage} from '../../../shared/utils/error_utils';
import {
  ApplyStep,
  DeviceConfigTemplateApplyDialogData,
  DeviceConfigTemplateApplyDialogResult,
  getDeviceKey,
  getSingleApplyNote,
  isSameDimension,
  toFailedResults,
} from './device_config_template_apply_utils';
import {TemplateChangeStepComponent} from './template_change_step';

/**
 * Dialog applying template changes to existing devices. Each changed
 * dimension that devices differ from gets a step to select its devices.
 * Several steps are followed by a review of all of them. Nothing is written
 * to a device before Apply.
 */
@Component({
  selector: 'app-device-config-template-apply-dialog',
  standalone: true,
  templateUrl: './device_config_template_apply_dialog.ng.html',
  styleUrl: './device_config_template_apply_dialog.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [
    Dialog,
    MatButtonModule,
    MatIconModule,
    MatProgressSpinnerModule,
    MatStepperModule,
    KeyValuePipe,
    MatTableModule,
    PluralPipe,
    TemplateChangeStepComponent,
    DiffChipsComponent,
  ],
})
export class DeviceConfigTemplateApplyDialog {
  private readonly configService = inject(CONFIG_SERVICE);
  readonly data = inject<DeviceConfigTemplateApplyDialogData>(MAT_DIALOG_DATA);
  private readonly destroyRef = inject(DestroyRef);
  private readonly dialogRef =
    inject<
      MatDialogRef<
        DeviceConfigTemplateApplyDialog,
        DeviceConfigTemplateApplyDialogResult
      >
    >(MatDialogRef);

  /**
   * The changed dimensions that existing devices differ from; none when the
   * dialog applies a saved dimension.
   */
  private readonly changes =
    this.data.kind === 'changes'
      ? this.data.changes.filter((change) => change.differingDeviceCount)
      : [];

  /**
   * The existing devices that differ from the template values of each
   * dimension to apply, loaded in one request.
   */
  private readonly drifts = rxResource({
    stream: () => {
      const dimensions: TemplateDimensionTarget[] =
        this.data.kind === 'saved'
          ? [this.data.dimension]
          : this.changes.map(({name, dimensionList}) => ({
              name,
              dimensionList,
            }));
      // Without a dimension that devices differ from, nothing is loaded.
      return dimensions.length > 0
        ? this.configService.getDeviceConfigTemplateDrift({dimensions})
        : of<GetDeviceConfigTemplateDriftResponse>({});
    },
  });
  readonly loadError = computed(() =>
    getErrorMessage(this.drifts.error(), 'Request failed.'),
  );

  private readonly isApplying = signal(false);
  /** The result of each applied dimension, once the changes are applied. */
  private readonly results = signal<
    readonly TemplateDimensionApplyResult[] | undefined
  >(undefined);

  /** Whether any device was updated, regardless of how the dialog closes. */
  readonly hasUpdates = computed(() =>
    (this.results() ?? []).some((result) => result.updatedDeviceIds?.length),
  );

  /** What the dialog shows. */
  readonly state = computed(() => {
    if (this.drifts.isLoading()) return 'loading';
    if (this.drifts.error()) return 'load-error';
    if (this.results()) return 'done';
    if (this.isApplying()) return 'applying';
    return this.steps().length > 0 ? 'selecting' : 'empty';
  });

  /**
   * The dimensions that have devices to select, each with its change if the
   * template changed.
   */
  readonly steps = computed<readonly ApplyStep[]>(() =>
    this.drifts.hasValue()
      ? (this.drifts.value().drifts ?? [])
          .filter((drift) => drift.groups?.length)
          .map(
            (drift): ApplyStep => ({
              drift,
              change: this.changes.find((change) =>
                isSameDimension(change, drift),
              ),
            }),
          )
      : [],
  );
  /** The keys of the devices selected in each step; none at first. */
  readonly selections = linkedSignal<ReadonlyArray<ReadonlySet<string>>>(() =>
    this.steps().map(() => new Set<string>()),
  );
  /** The shown step; after the last step comes the review of all steps. */
  readonly stepIndex = signal(0);
  /** The last step the user has seen. */
  readonly lastSeenStepIndex = signal(0);
  /**
   * Per step, whether the user moved on from it with Next. The stepper opens
   * a step from its header only when every step before it is confirmed, so
   * a step that Next has not led to yet cannot be opened. These are form
   * controls because the stepper checks them at the moment the shown step
   * changes, before the inputs of its steps are updated.
   */
  readonly stepControls = computed(() =>
    this.steps().map(
      () => new FormControl(false, {validators: Validators.requiredTrue}),
    ),
  );

  /** Whether the steps are followed by a review of all of them. */
  readonly hasReview = computed(() => this.steps().length > 1);
  readonly isReviewing = computed(
    () => this.hasReview() && this.stepIndex() === this.steps().length,
  );
  readonly step = computed<ApplyStep | undefined>(
    () => this.steps()[this.stepIndex()],
  );
  readonly selection = computed(
    () => this.selections()[this.stepIndex()] ?? new Set<string>(),
  );

  /** Number of distinct devices selected in any step. */
  readonly deviceCount = computed(
    () => new Set(this.selections().flatMap((keys) => [...keys])).size,
  );

  /**
   * Per step, the result of applying it; undefined for a step the user
   * selected no device for, which was not sent.
   */
  readonly stepResults = computed(() => {
    const results = this.results() ?? [];
    return this.steps().map(({drift}) =>
      results.find((result) => isSameDimension(result, drift)),
    );
  });

  /** Number of devices updated, over all applied dimensions. */
  readonly updatedCount = computed(() =>
    (this.results() ?? []).reduce(
      (count, result) => count + (result.updatedDeviceIds?.length ?? 0),
      0,
    ),
  );

  /** The devices that could not be updated, as rows of a table. */
  readonly failures = computed(() =>
    (this.results() ?? []).flatMap(({name, errors = {}}) =>
      Object.entries(errors).map(([deviceId, error]) => ({
        deviceId,
        dimensionName: name,
        reason: error.message || 'Unknown error',
      })),
    ),
  );

  /**
   * What else is to know once the only change is applied: how many devices
   * already matched and how many the user left out.
   */
  readonly singleApplyNote = computed(() => {
    const [step] = this.steps();
    return step ? getSingleApplyNote(step, this.selections()[0].size) : '';
  });

  /** Columns of the review of all steps. */
  readonly reviewColumns: readonly string[] = [
    'dimension',
    'change',
    'devices',
    'edit',
  ];

  /** The failures name the dimension only when several were applied. */
  readonly failureColumns = computed(() =>
    this.hasReview()
      ? ['deviceId', 'dimensionName', 'reason']
      : ['deviceId', 'reason'],
  );

  /** Sets the devices selected in the shown step. */
  setSelection(deviceKeys: ReadonlySet<string>): void {
    const stepIndex = this.stepIndex();
    this.selections.update((selections) =>
      selections.map((keys, index) =>
        index === stepIndex ? deviceKeys : keys,
      ),
    );
  }

  /** Shows the step, or the review when given the index after the last step. */
  goToStep(stepIndex: number): void {
    this.stepIndex.set(stepIndex);
    this.lastSeenStepIndex.update((lastSeen) =>
      Math.max(lastSeen, Math.min(stepIndex, this.steps().length - 1)),
    );
  }

  /** Confirms the shown step and shows the next one, or the review. */
  goToNextStep(): void {
    this.stepControls()[this.stepIndex()]?.setValue(true);
    this.goToStep(this.stepIndex() + 1);
  }

  /**
   * Applies each change to the devices selected for it, in one request, and
   * then shows what happened to each.
   */
  apply(): void {
    if (this.isApplying() || this.results()) return;
    const selections = this.selections();
    const applies = this.steps()
      .map(
        ({drift}, index): TemplateDimensionApply => ({
          name: drift.name,
          dimensionList: drift.dimensionList,
          values: drift.templateValues ?? [],
          devices: (drift.groups ?? [])
            .flatMap((group) => group.devices ?? [])
            .filter((device) => selections[index].has(getDeviceKey(device))),
        }),
      )
      .filter((dimension) => dimension.devices.length > 0);
    if (!applies.length) return;

    this.isApplying.set(true);
    this.dialogRef.disableClose = true;
    this.configService
      .applyDeviceConfigTemplate({applies})
      .pipe(
        map((response) => response.results ?? []),
        catchError((err) =>
          of(toFailedResults(applies, getErrorMessage(err, 'Request failed.'))),
        ),
        takeUntilDestroyed(this.destroyRef),
      )
      .subscribe((results) => {
        this.results.set(results);
        this.dialogRef.disableClose = false;
      });
  }

  close(): void {
    this.dialogRef.close();
  }

  /** Closes the dialog to return to the saved template. */
  goBack(): void {
    this.dialogRef.close('back');
  }
}
