/**
 * @fileoverview 1P v2 batch wizard dialog for configuring device stability and
 * reboot limits (Choose limits, Review, and chunked apply).
 */

import {
  afterNextRender,
  ChangeDetectionStrategy,
  Component,
  computed,
  DestroyRef,
  inject,
  Injector,
  signal,
  viewChild,
} from '@angular/core';
import {
  MAT_DIALOG_DATA,
  MatDialog,
  MatDialogRef,
} from '@angular/material/dialog';

import {
  BatchRebootLimitChange,
  BatchRebootLimitGroup,
  ConfigBlockedGroup,
  DeviceTarget,
} from '../../../core/models/device_config_models';
import {CONFIG_SERVICE} from '../../../core/services/config/config_service';
import {ConfigBlockedTargetsComponent} from '../../../shared/components/config_common/blocked_targets/blocked_targets';
import {
  formatCount,
  formatCountedNoun,
} from '../../../shared/components/config_common/config_format_utils';
import {ConfigCurrentGroupsTableComponent} from '../../../shared/components/config_common/current_groups_table/current_groups_table';
import {CurrentGroup} from '../../../shared/components/config_common/current_groups_table/current_groups_table_models';
import {DiffChipsComponent} from '../../../shared/components/config_common/diff_chips/diff_chips';
import {
  ConfigLimitFieldComponent,
  DEFAULT_MAX_CONSECUTIVE_FAIL,
  DEFAULT_MAX_CONSECUTIVE_TEST,
  MAX_REBOOT_LIMIT,
  REBOOT_LIMITS,
} from '../../../shared/components/config_common/limit_field/limit_field';
import {SelectableGroupsTableComponent} from '../../../shared/components/config_common/selectable_groups_table/selectable_groups_table';
import {SelectableGroup} from '../../../shared/components/config_common/selectable_groups_table/selectable_groups_table_utils';
import {useAccidentalCloseGuard} from '../../../shared/composables/unsaved_changes_guard';
import {
  BulkConfigDialogResult,
  BulkStabilityWizardDialogData,
} from '../models/bulk_config_models';
import {
  getSelectedDeviceTargets,
  runChunkedDeviceApply,
} from '../v2_common/bulk_v2_apply';
import {
  buildGroupCautions,
  formatCurrentHeading,
  formatSelectionLine,
} from '../v2_common/bulk_v2_copy';
import {BulkV2WizardShellComponent} from '../v2_common/bulk_v2_wizard_shell';
import {BulkV2WizardState} from '../v2_common/bulk_v2_wizard_state';

interface LimitDraft {
  readonly fails: number | null;
  readonly tests: number | null;
}

interface CurrentLimitRow extends CurrentGroup {
  readonly fails: number;
  readonly tests: number;
}

interface LimitReviewGroup extends SelectableGroup {
  readonly keptChips: readonly string[];
  readonly removedChips: readonly string[];
  readonly addedChips: readonly string[];
}

const STEP_LABELS: readonly string[] = ['Choose limits', 'Review'];
const DONE_TEXT = 'Lab servers pick up changes within about a minute.';

/**
 * Batch wizard for updating `max_consecutive_fail` and `max_consecutive_test`
 * on selected 1P devices. Empty fields keep each device's current value.
 */
@Component({
  selector: 'app-bulk-stability-wizard-dialog',
  templateUrl: './bulk_stability_wizard_dialog.ng.html',
  styleUrl: './bulk_stability_wizard_dialog.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [
    BulkV2WizardShellComponent,
    ConfigBlockedTargetsComponent,
    ConfigCurrentGroupsTableComponent,
    ConfigLimitFieldComponent,
    DiffChipsComponent,
    SelectableGroupsTableComponent,
  ],
})
export class BulkStabilityWizardDialog {
  private readonly data =
    inject<BulkStabilityWizardDialogData>(MAT_DIALOG_DATA);
  private readonly dialogRef =
    inject<MatDialogRef<BulkStabilityWizardDialog, BulkConfigDialogResult>>(
      MatDialogRef,
    );
  private readonly dialog = inject(MatDialog);
  private readonly configService = inject(CONFIG_SERVICE);
  private readonly injector = inject(Injector);
  private readonly failsField =
    viewChild<ConfigLimitFieldComponent>('failsField');
  private readonly testsField =
    viewChild<ConfigLimitFieldComponent>('testsField');

  protected readonly state = new BulkV2WizardState(inject(DestroyRef));
  protected readonly stepLabels = STEP_LABELS;
  protected readonly doneText = DONE_TEXT;
  protected readonly emptyList: readonly string[] = [];

  private readonly devices = signal<readonly DeviceTarget[]>([
    ...this.data.devices,
  ]);
  protected readonly targetIds = computed(() =>
    this.devices().map((device) => device.deviceId),
  );
  protected readonly targetHostNames = computed(() =>
    this.devices().map((device) => device.hostName ?? ''),
  );

  protected readonly updatableCount = signal(0);
  protected readonly stateBlockedGroups = signal<readonly ConfigBlockedGroup[]>(
    [],
  );
  protected readonly minValue = signal(0);
  protected readonly maxValue = signal(MAX_REBOOT_LIMIT);
  protected readonly defaultFails = signal(DEFAULT_MAX_CONSECUTIVE_FAIL);
  protected readonly defaultTests = signal(DEFAULT_MAX_CONSECUTIVE_TEST);
  private readonly rawGroups = signal<readonly BatchRebootLimitGroup[]>([]);

  protected readonly failsValue = signal<number | null>(null);
  protected readonly testsValue = signal<number | null>(null);
  private hasDraft = false;
  private startText: string | null | undefined = undefined;
  private goToReviewAfterLoad = false;

  protected readonly reviewGroups = signal<readonly LimitReviewGroup[]>([]);
  private readonly reviewDraft = signal<LimitDraft>({fails: null, tests: null});
  private readonly retryDevices = signal<readonly DeviceTarget[]>([]);

  protected readonly failsEmptyText = computed(() =>
    formatLimitRange(
      this.rawGroups().map((group) => group.maxConsecutiveFail),
      this.defaultFails(),
    ),
  );
  protected readonly testsEmptyText = computed(() =>
    formatLimitRange(
      this.rawGroups().map((group) => group.maxConsecutiveTest),
      this.defaultTests(),
    ),
  );

  private readonly hasProblem = computed(
    () =>
      Boolean(this.failsField()?.hasProblem()) ||
      Boolean(this.testsField()?.hasProblem()),
  );

  protected readonly canProceed = computed(() => {
    if (this.updatableCount() === 0 || this.hasProblem()) return false;
    const fails = this.failsValue();
    const tests = this.testsValue();
    return this.rawGroups().some(
      (group) =>
        (fails !== null && fails !== group.maxConsecutiveFail) ||
        (tests !== null && tests !== group.maxConsecutiveTest),
    );
  });

  protected readonly currentRows = computed<readonly CurrentLimitRow[]>(() => {
    const fails = this.failsValue();
    const tests = this.testsValue();
    const valid = !this.hasProblem();
    return this.rawGroups().map((group) => ({
      devices: group.devices,
      hostCount: group.hostCount,
      fails: group.maxConsecutiveFail,
      tests: group.maxConsecutiveTest,
      isUnset: false,
      isActive:
        valid &&
        fails === group.maxConsecutiveFail &&
        tests === group.maxConsecutiveTest,
      label: `${REBOOT_LIMITS.fails.chip(group.maxConsecutiveFail)}, ${REBOOT_LIMITS.tests.chip(group.maxConsecutiveTest)}`,
    }));
  });

  protected readonly currentHeading = computed(() =>
    formatCurrentHeading({
      what: 'limits',
      noun: 'device',
      updatableCount: this.updatableCount(),
      selectedCount: this.targetIds().length,
    }),
  );

  protected readonly targetChips = computed<readonly string[]>(() => {
    const draft = this.reviewDraft();
    const chips: string[] = [];
    if (draft.fails !== null) chips.push(REBOOT_LIMITS.fails.chip(draft.fails));
    if (draft.tests !== null) chips.push(REBOOT_LIMITS.tests.chip(draft.tests));
    return chips;
  });

  protected readonly selectionLine = computed(() =>
    formatSelectionLine({
      selectedCount: this.state.selectedKeys().size,
      totalCount: this.state.changingCount(),
      noun: 'device',
      keepText: 'limits',
    }),
  );

  protected readonly sameText = computed(() => {
    const same = this.state.sameCount();
    if (same <= 0) return '';
    return `${formatCountedNoun(same, 'selected device')} already ${same === 1 ? 'uses' : 'use'} these limits.`;
  });

  protected readonly successFacts = computed(() =>
    this.state.formatSuccessFacts(),
  );
  protected readonly retryCount = computed(() => this.retryDevices().length);

  constructor() {
    useAccidentalCloseGuard(this.dialogRef, {
      hasInput: () => this.hasUnsavedInput(),
      close: () => {
        this.close();
      },
    });
    void this.loadState();
  }

  protected useGroup(row: CurrentLimitRow): void {
    this.failsValue.set(row.fails);
    this.testsValue.set(row.tests);
    this.failsField()?.set(row.fails);
    this.testsField()?.set(row.tests);
  }

  protected onStepSelected(index: number): void {
    if (index === 0 && this.state.view() === 'review') this.goToAction();
  }

  protected goToAction(): void {
    this.state.cancelPending();
    this.state.dockError.set(null);
    this.state.view.set('step');
    this.focusFirstField();
  }

  protected reloadState(): void {
    void this.loadState();
  }

  protected async goToReview(): Promise<void> {
    if (this.state.isLoadingPreview() || !this.canProceed()) return;
    await this.runPreview({
      fails: this.failsValue(),
      tests: this.testsValue(),
    });
  }

  protected retryPreview(): void {
    if (this.state.isLoadingPreview()) return;
    void this.runPreview(this.reviewDraft());
  }

  protected async apply(): Promise<void> {
    const targets = getSelectedDeviceTargets(
      this.state.rawReviewGroups(),
      this.state.selectedKeys(),
    );
    if (targets.length === 0) return;
    const plan = await this.state.confirmApply(this.dialog, 'device_other');
    if (!plan) return;

    const rebootLimits = toRebootLimitChange(this.reviewDraft());
    this.state.beginApply(targets.length);
    const result = await runChunkedDeviceApply({
      targets,
      isCancelled: () => this.state.isDestroyed,
      onProgress: (done) => {
        this.state.applyDone.set(done);
      },
      send: (chunk) =>
        this.configService.batchUpdateDeviceConfigs({
          devices: chunk,
          change: {rebootLimits},
          acknowledgesAccessLoss: plan.acknowledgesAccessLoss,
          acknowledgesPublicAccess: plan.acknowledgesPublicAccess,
        }),
    });
    if (this.state.finishApply(result)) {
      this.retryDevices.set(result.retryTargets);
    }
  }

  protected retryFailed(): void {
    const remaining = this.retryDevices();
    if (remaining.length === 0) return;
    const draft = this.reviewDraft();
    this.devices.set(remaining);
    this.state.showBlocked.set(false);
    this.failsValue.set(draft.fails);
    this.testsValue.set(draft.tests);
    this.hasDraft = true;
    this.startText = null;
    this.goToReviewAfterLoad = true;
    void this.loadState();
  }

  protected close(): void {
    this.state.close(this.dialogRef);
  }

  private hasUnsavedInput(): boolean {
    const current = this.state.view();
    if (current === 'applying' || current === 'review') return true;
    if (current !== 'step') return false;
    const failsRaw =
      this.failsField()?.rawText() ?? formatDraftValue(this.failsValue());
    const testsRaw =
      this.testsField()?.rawText() ?? formatDraftValue(this.testsValue());
    return `${failsRaw}\n${testsRaw}` !== this.startText;
  }

  private focusFirstField(): void {
    afterNextRender(
      () => {
        if (this.state.view() === 'step') this.failsField()?.focus();
      },
      {injector: this.injector},
    );
  }

  private loadState(): Promise<void> {
    return this.state.runLoad(
      () =>
        this.configService.getBatchDeviceConfigState({
          devices: [...this.devices()],
          field: 'BATCH_DEVICE_CONFIG_FIELD_REBOOT_LIMITS',
        }),
      async (response) => {
        const blocked = response.blockedGroups ?? [];
        const limits = response.rebootLimits;
        const groups = limits?.groups ?? [];
        this.updatableCount.set(response.updatableCount);
        this.stateBlockedGroups.set(blocked);
        this.minValue.set(limits?.minValue ?? 0);
        this.maxValue.set(limits?.maxValue ?? MAX_REBOOT_LIMIT);
        this.defaultFails.set(
          limits?.defaultMaxConsecutiveFail ?? DEFAULT_MAX_CONSECUTIVE_FAIL,
        );
        this.defaultTests.set(
          limits?.defaultMaxConsecutiveTest ?? DEFAULT_MAX_CONSECUTIVE_TEST,
        );
        this.rawGroups.set(groups);
        if (response.updatableCount === 0 && blocked.length > 0) {
          this.goToReviewAfterLoad = false;
          this.state.view.set('all_blocked');
          return;
        }
        if (!this.hasDraft) {
          this.failsValue.set(
            getSharedLimit(groups.map((group) => group.maxConsecutiveFail)),
          );
          this.testsValue.set(
            getSharedLimit(groups.map((group) => group.maxConsecutiveTest)),
          );
          this.hasDraft = true;
        }
        if (this.startText === undefined) {
          this.startText = `${formatDraftValue(this.failsValue())}\n${formatDraftValue(this.testsValue())}`;
        }
        if (this.goToReviewAfterLoad) {
          this.goToReviewAfterLoad = false;
          await this.runPreview({
            fails: this.failsValue(),
            tests: this.testsValue(),
          });
          return;
        }
        this.state.view.set('step');
        this.focusFirstField();
      },
    );
  }

  private runPreview(draft: LimitDraft): Promise<void> {
    return this.state.runPreview(
      () =>
        this.configService.previewBatchDeviceConfigUpdate({
          devices: [...this.devices()],
          change: {rebootLimits: toRebootLimitChange(draft)},
        }),
      (groups) => {
        this.reviewGroups.set(
          groups.map((group) => ({
            devices: group.devices,
            hostCount: group.hostCount,
            keptChips: group.keptValues ?? [],
            removedChips: group.removedValues ?? [],
            addedChips: group.addedValues ?? [],
            cautions: buildGroupCautions(group, 'device_other'),
          })),
        );
        this.reviewDraft.set(draft);
      },
    );
  }
}

function getSharedLimit(values: readonly number[]): number | null {
  if (values.length === 0) return null;
  const first = values[0];
  return values.every((value) => value === first) ? first : null;
}

function formatLimitRange(
  values: readonly number[],
  defaultValue: number,
): string {
  if (values.length === 0) return '';
  let lo = values[0];
  let hi = values[0];
  for (const value of values) {
    if (value < lo) lo = value;
    if (value > hi) hi = value;
  }
  const span =
    lo === hi ? formatCount(lo) : `${formatCount(lo)} to ${formatCount(hi)}`;
  return `Currently ${span} (default ${formatCount(defaultValue)}).`;
}

function formatDraftValue(value: number | null): string {
  return value === null ? '' : String(value);
}

function toRebootLimitChange(draft: LimitDraft): BatchRebootLimitChange {
  return {
    ...(draft.fails !== null ? {maxConsecutiveFail: draft.fails} : {}),
    ...(draft.tests !== null ? {maxConsecutiveTest: draft.tests} : {}),
  };
}
