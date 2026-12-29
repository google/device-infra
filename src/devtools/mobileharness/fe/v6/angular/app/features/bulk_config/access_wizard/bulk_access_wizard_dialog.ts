/**
 * @fileoverview 1P v2 batch wizard dialog for configuring device owners and
 * executors (Choose action, Review, and chunked apply).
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
import {
  MAT_DIALOG_DATA,
  MatDialog,
  MatDialogRef,
} from '@angular/material/dialog';
import {MatRadioModule} from '@angular/material/radio';
import {MatTooltipModule} from '@angular/material/tooltip';

import {
  ConfigBlockedGroup,
  DeviceTarget,
  PrincipalUsage,
} from '../../../core/models/device_config_models';
import {CONFIG_SERVICE} from '../../../core/services/config/config_service';
import {ConfigBlockedTargetsComponent} from '../../../shared/components/config_common/blocked_targets/blocked_targets';
import {DiffChipsComponent} from '../../../shared/components/config_common/diff_chips/diff_chips';
import {ConfigPrincipalInputComponent} from '../../../shared/components/config_common/principal_input/principal_input';
import {
  DEFAULT_MAX_PRINCIPALS,
  getPrincipalLabel,
  getRealPrincipals,
  isPlaceholderPrincipal,
} from '../../../shared/components/config_common/principal_input/principal_input_utils';
import {
  ConfigPrincipalsTableComponent,
  PrincipalsTableMode,
} from '../../../shared/components/config_common/principals_table/principals_table';
import {SelectableGroupsTableComponent} from '../../../shared/components/config_common/selectable_groups_table/selectable_groups_table';
import {useAccidentalCloseGuard} from '../../../shared/composables/unsaved_changes_guard';
import {
  BulkAccessWizardDialogData,
  BulkConfigDialogResult,
} from '../models/bulk_config_models';
import {
  getSelectedDeviceTargets,
  runChunkedDeviceApply,
} from '../v2_common/bulk_v2_apply';
import {
  formatCurrentHeading,
  formatSelectionLine,
  PRINCIPAL_CHIP_TOOLTIPS,
} from '../v2_common/bulk_v2_copy';
import {BulkV2WizardShellComponent} from '../v2_common/bulk_v2_wizard_shell';
import {BulkV2WizardState} from '../v2_common/bulk_v2_wizard_state';

import {
  AccessReviewGroup,
  buildAccessSuggestions,
  buildDeviceAccessChange,
  buildRemovableNamesLower,
  canProceedAccess,
  createRetryPicked,
  getAccessFieldSpec,
  getAccessInputSupport,
  getAccessNoChangeText,
  getAccessSameText,
  getAccessTargetLabel,
  getPickedForMode,
  PickedByMode,
  toAccessReviewGroups,
  withPickedForMode,
} from './bulk_access_utils';

const STEP_LABELS: readonly string[] = ['Choose action', 'Review'];
const DONE_TEXT = 'Access changes can take up to 5 minutes.';

/**
 * Batch wizard for adding, removing, or replacing owners or executors on
 * selected 1P devices, with grouped Review diffs and retryable chunked apply.
 */
@Component({
  selector: 'app-bulk-access-wizard-dialog',
  templateUrl: './bulk_access_wizard_dialog.ng.html',
  styleUrl: './bulk_access_wizard_dialog.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [
    BulkV2WizardShellComponent,
    ConfigBlockedTargetsComponent,
    ConfigPrincipalInputComponent,
    ConfigPrincipalsTableComponent,
    DiffChipsComponent,
    MatRadioModule,
    MatTooltipModule,
    SelectableGroupsTableComponent,
  ],
})
export class BulkAccessWizardDialog {
  private readonly data = inject<BulkAccessWizardDialogData>(MAT_DIALOG_DATA);
  private readonly dialogRef =
    inject<MatDialogRef<BulkAccessWizardDialog, BulkConfigDialogResult>>(
      MatDialogRef,
    );
  private readonly dialog = inject(MatDialog);
  private readonly configService = inject(CONFIG_SERVICE);
  private readonly principalInput = viewChild(ConfigPrincipalInputComponent);

  protected readonly state = new BulkV2WizardState(inject(DestroyRef));
  protected readonly spec = getAccessFieldSpec(this.data.field);
  protected readonly stepLabels = STEP_LABELS;
  protected readonly doneText = DONE_TEXT;
  protected readonly maxPrincipals = DEFAULT_MAX_PRINCIPALS;
  protected readonly chipTooltips = PRINCIPAL_CHIP_TOOLTIPS;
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
  protected readonly realUsages = signal<readonly PrincipalUsage[]>([]);
  protected readonly emptyCount = signal(0);
  protected readonly unclaimedCount = signal(0);
  private readonly sharedList = signal<readonly string[] | null>(null);
  private readonly candidatePrincipals = signal<readonly PrincipalUsage[]>([]);

  protected readonly mode = signal<PrincipalsTableMode>('add');
  private readonly picked = signal<PickedByMode>({
    add: [],
    remove: [],
    replace: null,
  });

  protected readonly reviewGroups = signal<readonly AccessReviewGroup[]>([]);
  protected readonly reviewMode = signal<PrincipalsTableMode>('add');
  protected readonly reviewNames = signal<readonly string[]>([]);
  private readonly retryDevices = signal<readonly DeviceTarget[]>([]);

  private startPicks: string | null | undefined = undefined;
  private goToReviewAfterLoad = false;

  protected readonly currentPicked = computed(() =>
    getPickedForMode(this.picked(), this.mode()),
  );
  protected readonly canRemove = computed(
    () =>
      this.realUsages().length > 0 ||
      (this.spec.showUnclaimed && this.unclaimedCount() > 0),
  );
  private readonly usageCountByName = computed(() => {
    const map = new Map<string, number>();
    for (const usage of this.realUsages()) {
      map.set(usage.principal, usage.targetCount);
    }
    return map;
  });
  private readonly removableNamesLower = computed(() =>
    buildRemovableNamesLower(
      this.realUsages(),
      this.spec.showUnclaimed,
      this.unclaimedCount(),
    ),
  );
  protected readonly checkRemoveName = (name: string): string =>
    this.removableNamesLower().has(name.toLowerCase())
      ? ''
      : this.spec.absent(name);

  private readonly effectiveNames = computed<readonly string[]>(
    () => this.principalInput()?.effectiveValues() ?? this.currentPicked(),
  );
  private readonly hasInputProblem = computed(() =>
    Boolean(this.principalInput()?.problem()),
  );

  protected readonly canProceed = computed(() =>
    canProceedAccess({
      mode: this.mode(),
      names: this.effectiveNames(),
      updatableCount: this.updatableCount(),
      hasInputProblem: this.hasInputProblem(),
      usageCountByName: this.usageCountByName(),
      removableNamesLower: this.removableNamesLower(),
      sharedList: this.sharedList(),
      showUnclaimed: this.spec.showUnclaimed,
    }),
  );
  protected readonly noChangeText = computed(() =>
    getAccessNoChangeText({
      spec: this.spec,
      mode: this.mode(),
      names: this.effectiveNames(),
      updatableCount: this.updatableCount(),
      selectedCount: this.targetIds().length,
      hasInputProblem: this.hasInputProblem(),
      canProceed: this.canProceed(),
    }),
  );
  protected readonly inputSupport = computed(() =>
    getAccessInputSupport(this.spec, this.mode(), this.noChangeText()),
  );
  protected readonly suggestions = computed(() =>
    buildAccessSuggestions({
      mode: this.mode(),
      noun: this.spec.noun,
      singular: this.spec.one,
      updatableCount: this.updatableCount(),
      realUsages: this.realUsages(),
      candidatePrincipals: this.candidatePrincipals(),
    }),
  );
  protected readonly currentHeading = computed(() =>
    formatCurrentHeading({
      what: this.spec.many,
      noun: this.spec.noun,
      updatableCount: this.updatableCount(),
      selectedCount: this.targetIds().length,
    }),
  );
  protected readonly targetLabel = computed(() =>
    getAccessTargetLabel(this.spec, this.reviewMode()),
  );
  protected readonly targetChipLabels = computed(() =>
    this.reviewNames().map(getPrincipalLabel),
  );
  protected readonly selectionLine = computed(() =>
    formatSelectionLine({
      selectedCount: this.state.selectedKeys().size,
      totalCount: this.state.changingCount(),
      noun: this.spec.noun,
      keepText: this.spec.many,
    }),
  );
  protected readonly sameText = computed(() =>
    getAccessSameText({
      spec: this.spec,
      mode: this.reviewMode(),
      sameCount: this.state.sameCount(),
      nameCount: this.reviewNames().length,
    }),
  );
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

  protected onModeChange(nextMode: PrincipalsTableMode): void {
    if (nextMode === 'remove' && !this.canRemove()) return;
    this.mode.set(nextMode);
    this.state.dockError.set(null);
    this.principalInput()?.setValues(getPickedForMode(this.picked(), nextMode));
  }

  protected setCurrentPicked(values: readonly string[]): void {
    this.picked.update((current) =>
      withPickedForMode(current, this.mode(), values),
    );
  }

  protected onTableSelectionChange(values: readonly string[]): void {
    this.setCurrentPicked(values);
    this.principalInput()?.setValues(values);
  }

  protected onStepSelected(index: number): void {
    if (index === 0 && this.state.view() === 'review') this.goToAction();
  }

  protected goToAction(): void {
    this.state.cancelPending();
    this.state.dockError.set(null);
    this.state.view.set('step');
  }

  protected reloadState(): void {
    void this.loadState();
  }

  protected async goToReview(): Promise<void> {
    if (this.state.isLoadingPreview()) return;
    const input = this.principalInput();
    if (input && !input.commit()) return;
    if (input) this.setCurrentPicked(input.values());
    if (!this.canProceed()) return;
    await this.runPreview(this.mode(), this.currentPicked());
  }

  protected retryPreview(): void {
    if (this.state.isLoadingPreview()) return;
    void this.runPreview(this.reviewMode(), this.reviewNames());
  }

  protected async apply(): Promise<void> {
    const targets = getSelectedDeviceTargets(
      this.state.rawReviewGroups(),
      this.state.selectedKeys(),
    );
    if (targets.length === 0) return;
    const plan = await this.state.confirmApply(this.dialog, this.spec.field);
    if (!plan) return;

    const change = buildDeviceAccessChange(
      this.spec.field,
      this.reviewMode(),
      this.reviewNames(),
    );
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
          change,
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
    const activeMode = this.reviewMode();
    this.devices.set(remaining);
    this.state.showBlocked.set(false);
    this.mode.set(activeMode);
    this.picked.set(createRetryPicked(activeMode, this.reviewNames()));
    this.startPicks = null;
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
    if (this.principalInput()?.pendingText().trim()) return true;
    return JSON.stringify(this.picked()) !== this.startPicks;
  }

  private loadState(): Promise<void> {
    return this.state.runLoad(
      () =>
        this.configService.getBatchDeviceConfigState({
          devices: [...this.devices()],
          field: this.spec.deviceField,
        }),
      async (response) => {
        const blocked = response.blockedGroups ?? [];
        const principals = response.principals;
        const shared = principals?.sharedList
          ? (principals.sharedList.principals ?? [])
          : null;
        this.updatableCount.set(response.updatableCount);
        this.stateBlockedGroups.set(blocked);
        this.realUsages.set(
          (principals?.usages ?? []).filter(
            (usage) => !isPlaceholderPrincipal(usage.principal),
          ),
        );
        this.emptyCount.set(principals?.emptyCount ?? 0);
        this.unclaimedCount.set(principals?.unclaimedCount ?? 0);
        this.sharedList.set(shared);
        this.candidatePrincipals.set(principals?.candidatePrincipals ?? []);
        if (response.updatableCount === 0 && blocked.length > 0) {
          this.goToReviewAfterLoad = false;
          this.state.view.set('all_blocked');
          return;
        }
        if (this.picked().replace === null) {
          this.picked.update((current) => ({
            ...current,
            replace: shared ? getRealPrincipals(shared) : [],
          }));
        }
        if (this.startPicks === undefined) {
          this.startPicks = JSON.stringify(this.picked());
        }
        if (this.mode() === 'remove' && !this.canRemove()) {
          const retryNames = this.picked().remove;
          this.mode.set('add');
          if (this.goToReviewAfterLoad) {
            this.goToReviewAfterLoad = false;
            await this.runPreview('remove', retryNames);
            return;
          }
        }
        if (this.goToReviewAfterLoad) {
          this.goToReviewAfterLoad = false;
          await this.runPreview(this.mode(), this.currentPicked());
          return;
        }
        this.state.view.set('step');
      },
    );
  }

  private runPreview(
    targetMode: PrincipalsTableMode,
    names: readonly string[],
  ): Promise<void> {
    return this.state.runPreview(
      () =>
        this.configService.previewBatchDeviceConfigUpdate({
          devices: [...this.devices()],
          change: buildDeviceAccessChange(this.spec.field, targetMode, names),
        }),
      (groups) => {
        this.reviewGroups.set(toAccessReviewGroups(groups, this.spec.field));
        this.reviewMode.set(targetMode);
        this.reviewNames.set([...names]);
      },
    );
  }
}
