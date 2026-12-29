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
import {MatButtonModule} from '@angular/material/button';
import {MAT_DIALOG_DATA, MatDialogRef} from '@angular/material/dialog';
import {MatIconModule} from '@angular/material/icon';
import {MatTableModule} from '@angular/material/table';
import {of} from 'rxjs';

import {
  GetDeviceConfigTemplateDriftResponse,
  TemplateDimensionApply,
  TemplateDimensionApplyResult,
  TemplateDimensionTarget,
} from '../../../core/models/device_config_models';
import {CONFIG_SERVICE} from '../../../core/services/config/config_service';
import {ApplyFailuresTableComponent} from '../../../shared/components/config_common/apply_failures_table/apply_failures_table';
import {ApplyFailure} from '../../../shared/components/config_common/apply_failures_table/apply_failures_table_models';
import {ApplyStatusComponent} from '../../../shared/components/config_common/apply_status/apply_status';
import {DiffChipsComponent} from '../../../shared/components/config_common/diff_chips/diff_chips';
import {ConfigErrorBannerComponent} from '../../../shared/components/config_common/error_banner/error_banner';
import {ConfigLoadStatusComponent} from '../../../shared/components/config_common/load_status/load_status';
import {ConfigStepBarComponent} from '../../../shared/components/config_common/step_bar/step_bar';
import {TemplateChangeStepComponent} from '../../../shared/components/config_common/template_change_step/template_change_step';
import {Dialog} from '../../../shared/components/dialog/dialog';
import {useAccidentalCloseGuard} from '../../../shared/composables/unsaved_changes_guard';
import {PluralPipe} from '../../../shared/pipes/plural_pipe';
import {getDeviceKey} from '../../../shared/utils/device_target_utils';
import {getErrorMessage} from '../../../shared/utils/error_utils';
import {
  ApplyStep,
  DeviceConfigTemplateApplyDialogData,
  DeviceConfigTemplateApplyDialogResult,
  getSingleApplyNote,
  isSameDimension,
  normalizeApplyResult,
} from './device_config_template_apply_utils';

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
    ConfigErrorBannerComponent,
    ConfigLoadStatusComponent,
    ApplyFailuresTableComponent,
    ApplyStatusComponent,
    ConfigStepBarComponent,
    Dialog,
    DiffChipsComponent,
    MatButtonModule,
    MatIconModule,
    MatTableModule,
    PluralPipe,
    TemplateChangeStepComponent,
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
  readonly drifts = rxResource({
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

  private readonly isApplying = signal(false);
  /** Request-level failure, distinct from per-device outcomes in `results`. */
  readonly applyError = signal('');
  /** The result of each applied dimension, once the changes are applied. */
  private readonly results = signal<
    readonly TemplateDimensionApplyResult[] | undefined
  >(undefined);

  /** Whether any device was updated, regardless of how the dialog closes. */
  readonly hasUpdates = computed(() =>
    (this.results() ?? []).some(
      (result) => normalizeApplyResult(result).updated > 0,
    ),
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
  /**
   * The furthest step, or the review, that the user has reached. A step can
   * be opened from the steps once Next has led to it.
   */
  readonly reachedStepIndex = signal(0);
  /** The labels of the steps: the dimensions, then the review. */
  readonly stepLabels = computed(() => [
    ...this.steps().map(({drift}) => drift.name),
    'Review',
  ]);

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

  constructor() {
    // Escape and the backdrop leave the dialog open while the changes are
    // applied, and while devices are selected or a later step is shown.
    useAccidentalCloseGuard(this.dialogRef, {
      hasInput: () => {
        const state = this.state();
        return (
          state === 'applying' ||
          (state === 'selecting' &&
            (this.deviceCount() > 0 || this.stepIndex() > 0))
        );
      },
      close: () => {
        this.close();
      },
    });
  }

  /**
   * Per step, how many devices applying it updated and how many it could not
   * update; undefined for a step the user selected no device for, which was
   * not sent.
   */
  readonly stepOutcomes = computed(() => {
    const results = this.results() ?? [];
    return this.steps().map(({drift}) => {
      const result = results.find((result) => isSameDimension(result, drift));
      if (!result) return undefined;
      const normalized = normalizeApplyResult(result);
      return {
        updated: normalized.updated,
        failed: normalized.failures.length,
      };
    });
  });

  /** Only dimensions still in the template can be applied from its overview. */
  readonly canApplyLater = computed(() =>
    this.steps().some(
      ({drift}, index) =>
        !this.stepOutcomes()[index] && (drift.templateValues?.length ?? 0) > 0,
    ),
  );

  /** The devices that could not be updated, as rows of a table. */
  readonly failures = computed<ApplyFailure[]>(() =>
    (this.results() ?? []).flatMap(
      (result) => normalizeApplyResult(result).failures,
    ),
  );

  /** Columns of the review of all steps. */
  readonly reviewColumns: readonly string[] = [
    'dimension',
    'change',
    'devices',
    'edit',
  ];

  /**
   * What else is to know once the only change is applied: how many devices
   * already matched and how many the user left out.
   */
  readonly singleApplyNote = computed(() => {
    const [step] = this.steps();
    return step ? getSingleApplyNote(step, this.selections()[0].size) : '';
  });

  /** Sets the devices selected in the shown step. */
  setSelection(deviceKeys: ReadonlySet<string>): void {
    this.applyError.set('');
    const stepIndex = this.stepIndex();
    this.selections.update((selections) =>
      selections.map((keys, index) =>
        index === stepIndex ? deviceKeys : keys,
      ),
    );
  }

  /** Shows the step, or the review when given the index after the last step. */
  goToStep(stepIndex: number): void {
    this.applyError.set('');
    this.stepIndex.set(stepIndex);
    this.reachedStepIndex.update((reached) => Math.max(reached, stepIndex));
  }

  /** Shows the next step, or the review. */
  goToNextStep(): void {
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
    this.applyError.set('');
    this.configService
      .applyDeviceConfigTemplate({applies})
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe({
        next: (response) => {
          this.isApplying.set(false);
          this.results.set(response.results ?? []);
        },
        error: (err: unknown) => {
          this.isApplying.set(false);
          this.applyError.set(getErrorMessage(err, 'Request failed.'));
        },
      });
  }

  close(): void {
    if (this.state() === 'applying') return;
    this.dialogRef.close();
  }

  /** Closes the dialog to return to the saved template. */
  goBack(): void {
    this.dialogRef.close('back');
  }
}
