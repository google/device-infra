/**
 * @fileoverview Apply template changes dialog. After the ATS device config
 * template changed, lets the user choose, dimension by dimension, which
 * existing devices get the change, and applies the changes to them.
 */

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
import {forkJoin, of} from 'rxjs';
import {catchError, map} from 'rxjs/operators';

import {TemplateDimensionApply} from '../../../core/models/device_config_models';
import {CONFIG_SERVICE} from '../../../core/services/config/config_service';
import {DiffChipsComponent} from '../../../shared/components/config_common/diff_chips/diff_chips';
import {getValueDiff} from '../../../shared/components/config_common/diff_chips/diff_chips_utils';
import {formatPlural} from '../../../shared/components/config_common/dimension_form/dimension_form_utils';
import {Dialog} from '../../../shared/components/dialog/dialog';
import {getErrorMessage} from '../../../shared/utils/error_utils';
import {
  ApplyResult,
  ApplyStep,
  DeviceConfigTemplateApplyDialogData,
  DeviceConfigTemplateApplyDialogResult,
  getApplyResultLabel,
  getSingleApplyNote,
  toApplyResults,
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
    MatTableModule,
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
   * Per change, the devices that differ from the template values of its
   * dimension.
   */
  private readonly drifts = rxResource({
    stream: () =>
      forkJoin(
        this.data.changes.map((change) =>
          this.configService
            .getDeviceConfigTemplateDrift({
              dimensionName: change.name,
              dimensionList: change.dimensionList,
            })
            .pipe(map((drift): ApplyStep => ({change, drift}))),
        ),
      ),
  });
  readonly loadError = computed(() =>
    getErrorMessage(this.drifts.error(), 'Request failed.'),
  );

  private readonly isApplying = signal(false);
  /** What happened to each change, once the changes are applied. */
  private readonly results = signal<readonly ApplyResult[] | undefined>(
    undefined,
  );

  /** What the dialog shows. */
  readonly state = computed(() => {
    if (this.drifts.isLoading()) return 'loading';
    if (this.drifts.error()) return 'load-error';
    if (this.results()) return 'done';
    if (this.isApplying()) return 'applying';
    return this.steps().length > 0 ? 'selecting' : 'empty';
  });

  /** Shown under the title until the changes are being applied. */
  readonly subtitle = computed(() =>
    this.state() === 'applying' || this.state() === 'done'
      ? ''
      : 'Existing devices keep their current values until you apply the change to them.',
  );

  /** The changed dimensions that existing devices differ from. */
  readonly steps = computed<readonly ApplyStep[]>(() =>
    this.drifts.hasValue()
      ? this.drifts.value().filter(({drift}) => drift.groups?.length)
      : [],
  );
  /** The IDs of the devices selected in each step; none at first. */
  readonly selections = linkedSignal<ReadonlyArray<ReadonlySet<string>>>(() =>
    this.steps().map(() => new Set<string>()),
  );
  /** The shown step; after the last step comes the review of all steps. */
  readonly stepIndex = signal(0);
  /** The last step the user has seen. */
  private readonly lastSeenStepIndex = signal(0);
  /**
   * Per step, whether the user moved on from it with Next. The stepper opens
   * a step from its header only when every step before it is confirmed, so
   * a step that Next has not led to yet cannot be opened.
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

  /** The steps with what the user selected in them. */
  readonly stepSummaries = computed(() => {
    const selections = this.selections();
    const stepIndex = this.stepIndex();
    const lastSeenStepIndex = this.lastSeenStepIndex();
    return this.steps().map((step, index) => {
      const count = selections[index].size;
      return {
        index,
        name: step.change.name,
        diff: getValueDiff(
          step.change.previousValues ?? [],
          step.change.values ?? [],
        ),
        devicesLabel: count > 0 ? formatPlural(count, 'device') : '',
        isCurrent: index === stepIndex,
        isSeen: index <= lastSeenStepIndex,
      };
    });
  });

  /** Number of distinct devices selected in any step. */
  readonly deviceCount = computed(
    () => new Set(this.selections().flatMap((ids) => [...ids])).size,
  );
  readonly deviceCountLabel = computed(() =>
    formatPlural(this.deviceCount(), 'device'),
  );

  /** What happened to the changes, shown once they are applied. */
  readonly outcome = computed(() => {
    const results = this.results() ?? [];
    return {
      hasUpdates: results.some((result) => result.updatedCount > 0),
      hasSkippedChanges: results.some((result) => !result.isApplied),
      changes: results.map((result) => ({
        name: result.dimensionName,
        label: getApplyResultLabel(result),
        hasFailures: result.failures.length > 0,
      })),
      failures: results.flatMap((result) => result.failures),
    };
  });

  /**
   * What happened to the only change, shown instead of the outcome of each
   * change when the dialog has a single step.
   */
  readonly singleOutcome = computed(() => {
    const [result] = this.results() ?? [];
    const [step] = this.steps();
    if (this.hasReview() || !result || !step) return undefined;
    return {
      updatedLabel: formatPlural(result.updatedCount, 'device'),
      failedLabel: formatPlural(result.failures.length, 'device'),
      note: getSingleApplyNote(step, this.selections()[0].size),
    };
  });

  /** The failures name the dimension only when several were applied. */
  readonly failureColumns = computed(() =>
    this.hasReview()
      ? ['deviceId', 'dimensionName', 'reason']
      : ['deviceId', 'reason'],
  );

  /** Sets the devices selected in the shown step. */
  setSelection(deviceIds: ReadonlySet<string>): void {
    const stepIndex = this.stepIndex();
    this.selections.update((selections) =>
      selections.map((ids, index) => (index === stepIndex ? deviceIds : ids)),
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
    const selections = this.selections();
    const applies = this.steps()
      .map(
        ({change, drift}, index): TemplateDimensionApply => ({
          name: change.name,
          dimensionList: change.dimensionList,
          values: drift.templateValues ?? [],
          devices: (drift.groups ?? [])
            .flatMap((group) => group.devices ?? [])
            .filter((device) => selections[index].has(device.deviceId)),
        }),
      )
      .filter((dimension) => dimension.devices.length > 0);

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
        this.results.set(toApplyResults(this.steps(), results));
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
