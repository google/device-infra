/**
 * @fileoverview 1P v2 three-step batch wizard dialog for configuring a single
 * host property across selected hosts (Property key, Choose action, Review).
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
import {FormsModule} from '@angular/forms';
import {
  MatAutocompleteModule,
  MatAutocompleteTrigger,
} from '@angular/material/autocomplete';
import {
  MAT_DIALOG_DATA,
  MatDialog,
  MatDialogRef,
} from '@angular/material/dialog';
import {MatRadioModule} from '@angular/material/radio';
import {MatTooltipModule} from '@angular/material/tooltip';

import {ConfigBlockedGroup} from '../../../core/models/device_config_models';
import {
  BatchHostPropertyKeySuggestion,
  BatchHostPropertyValueGroup,
  BatchHostPropertyValueSuggestion,
} from '../../../core/models/host_config_models';
import {CONFIG_SERVICE} from '../../../core/services/config/config_service';
import {ConfigBlockedTargetsComponent} from '../../../shared/components/config_common/blocked_targets/blocked_targets';
import {ConfigCurrentGroupsTableComponent} from '../../../shared/components/config_common/current_groups_table/current_groups_table';
import {DiffChipsComponent} from '../../../shared/components/config_common/diff_chips/diff_chips';
import {SelectableGroupsTableComponent} from '../../../shared/components/config_common/selectable_groups_table/selectable_groups_table';
import {useAccidentalCloseGuard} from '../../../shared/composables/unsaved_changes_guard';
import {
  BulkConfigActionMode,
  BulkConfigDialogResult,
  BulkHostPropertyWizardDialogData,
} from '../models/bulk_config_models';
import {
  getSelectedHostNames,
  runChunkedHostApply,
} from '../v2_common/bulk_v2_apply';
import {
  formatCurrentHeading,
  formatSelectionLine,
} from '../v2_common/bulk_v2_copy';
import {BulkV2WizardShellComponent} from '../v2_common/bulk_v2_wizard_shell';
import {BulkV2WizardState} from '../v2_common/bulk_v2_wizard_state';

import {BulkHostPropertyKeyStepComponent} from './bulk_host_property_key_step';
import {
  allGroupsMatchHostPropertyValue,
  buildHostPropertyKeyRows,
  buildHostPropertyValueOptions,
  CurrentHostPropertyRow,
  getEmptyHostPropertyKeysText,
  getHostPropertyEmptyReviewText,
  getHostPropertyRemoveSharedNote,
  getHostPropertySameText,
  getHostPropertySuccessFallback,
  getHostPropertyValueContextNote,
  getInitialHostPropertyValue,
  HostPropertyReviewGroup,
  normalizeHostPropertyKey,
  toCurrentHostPropertyRows,
  toHostPropertyChange,
  toHostPropertyReviewGroups,
  validateHostPropertyKey,
} from './bulk_host_property_utils';

const STEP_LABELS: readonly string[] = [
  'Property key',
  'Choose action',
  'Review',
];

/**
 * Three-step batch wizard for setting or removing one host property across
 * selected 1P hosts. Set writes one literal trimmed value preserving commas.
 */
@Component({
  selector: 'app-bulk-host-property-wizard-dialog',
  templateUrl: './bulk_host_property_wizard_dialog.ng.html',
  styleUrl: './bulk_host_property_wizard_dialog.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [
    BulkHostPropertyKeyStepComponent,
    BulkV2WizardShellComponent,
    ConfigBlockedTargetsComponent,
    ConfigCurrentGroupsTableComponent,
    DiffChipsComponent,
    FormsModule,
    MatAutocompleteModule,
    MatRadioModule,
    MatTooltipModule,
    SelectableGroupsTableComponent,
  ],
})
export class BulkHostPropertyWizardDialog {
  private readonly data =
    inject<BulkHostPropertyWizardDialogData>(MAT_DIALOG_DATA);
  private readonly dialogRef =
    inject<MatDialogRef<BulkHostPropertyWizardDialog, BulkConfigDialogResult>>(
      MatDialogRef,
    );
  private readonly dialog = inject(MatDialog);
  private readonly configService = inject(CONFIG_SERVICE);
  private readonly valueTrigger = viewChild(MatAutocompleteTrigger);

  protected readonly state = new BulkV2WizardState(inject(DestroyRef));
  protected readonly stepLabels = STEP_LABELS;
  protected readonly emptyList: readonly string[] = [];

  protected readonly hostNames = signal<readonly string[]>([
    ...this.data.hostNames,
  ]);
  protected readonly phase = signal<'key' | 'action'>('key');

  private hasLoadedKeys = false;
  private readonly keyUpdatableCount = signal(0);
  protected readonly keyBlockedGroups = signal<readonly ConfigBlockedGroup[]>(
    [],
  );
  private readonly rawKeySuggestions = signal<
    readonly BatchHostPropertyKeySuggestion[]
  >([]);
  private readonly blockedPropertyKeys = signal<readonly string[]>([]);
  protected readonly keyText = signal('');

  protected readonly activeKey = signal('');
  private readonly valueUpdatableCount = signal(0);
  protected readonly valueBlockedGroups = signal<readonly ConfigBlockedGroup[]>(
    [],
  );
  private readonly rawValueGroups = signal<
    readonly BatchHostPropertyValueGroup[]
  >([]);
  private readonly rawValueSuggestions = signal<
    readonly BatchHostPropertyValueSuggestion[]
  >([]);
  protected readonly mode = signal<BulkConfigActionMode>('set');
  protected readonly valueText = signal('');
  private readonly typedValue = signal<string | undefined>(undefined);
  private hasValueDraft = false;
  private goToReviewAfterLoad = false;

  protected readonly reviewGroups = signal<readonly HostPropertyReviewGroup[]>(
    [],
  );
  protected readonly reviewKey = signal('');
  protected readonly reviewMode = signal<BulkConfigActionMode>('set');
  private readonly reviewValue = signal('');
  private readonly retryHostNames = signal<readonly string[]>([]);

  private readonly isKeyPhase = computed(
    () => this.phase() === 'key' && this.state.view() !== 'review',
  );
  protected readonly activeStepIndex = computed(() =>
    this.state.view() === 'review' ? 2 : this.phase() === 'action' ? 1 : 0,
  );
  protected readonly dialogTitle = computed(() =>
    this.isKeyPhase()
      ? 'Configure host property'
      : `Configure ${this.activeKey()}`,
  );
  protected readonly targetPrefix = computed(() =>
    this.isKeyPhase() ? 'For' : 'Host property for',
  );
  protected readonly activeBlockedGroups = computed(() =>
    this.phase() === 'key' ? this.keyBlockedGroups() : this.valueBlockedGroups(),
  );

  protected readonly keyProblem = computed(() =>
    validateHostPropertyKey(this.keyText(), this.blockedPropertyKeys()),
  );
  protected readonly keyRows = computed(() =>
    buildHostPropertyKeyRows({
      suggestions: this.rawKeySuggestions(),
      activeKey: this.keyText(),
      updatableCount: this.keyUpdatableCount(),
      totalSelectedCount: this.hostNames().length,
    }),
  );
  protected readonly otherKeys = computed(() =>
    this.rawKeySuggestions()
      .filter((item) => item.key && item.selectedHostCount === 0)
      .map((item) => item.key),
  );
  protected readonly keyHeading = computed(() =>
    formatCurrentHeading({
      what: 'host properties',
      noun: 'host',
      updatableCount: this.keyUpdatableCount(),
      selectedCount: this.hostNames().length,
    }),
  );
  protected readonly emptyKeysText = computed(() =>
    getEmptyHostPropertyKeysText(
      this.keyUpdatableCount(),
      this.hostNames().length,
    ),
  );

  private readonly trimmedValue = computed(() => this.valueText().trim());
  protected readonly canRemove = computed(() =>
    this.rawValueGroups().some((group) => (group.values?.length ?? 0) > 0),
  );
  protected readonly hasValueSuggestions = computed(
    () =>
      buildHostPropertyValueOptions(this.rawValueSuggestions(), '').length > 0,
  );
  protected readonly valueOptions = computed(() =>
    buildHostPropertyValueOptions(
      this.rawValueSuggestions(),
      this.typedValue() === this.valueText() ? this.valueText() : '',
    ),
  );
  protected readonly valueContextNote = computed(() =>
    getHostPropertyValueContextNote({
      groups: this.rawValueGroups(),
      trimmedValue: this.trimmedValue(),
      updatableCount: this.valueUpdatableCount(),
      selectedCount: this.hostNames().length,
      hasSuggestions: this.hasValueSuggestions(),
    }),
  );
  protected readonly removeSharedNote = computed(() =>
    getHostPropertyRemoveSharedNote(
      this.rawValueGroups(),
      this.valueUpdatableCount(),
      this.hostNames().length,
    ),
  );
  protected readonly currentValueRows = computed(() =>
    toCurrentHostPropertyRows(
      this.rawValueGroups(),
      this.trimmedValue(),
      this.mode(),
    ),
  );
  protected readonly valueHeading = computed(() =>
    formatCurrentHeading({
      what: 'values',
      noun: 'host',
      updatableCount: this.valueUpdatableCount(),
      selectedCount: this.hostNames().length,
    }),
  );

  protected readonly canProceed = computed(() => {
    if (this.phase() === 'key') {
      return (
        this.keyUpdatableCount() > 0 &&
        Boolean(normalizeHostPropertyKey(this.keyText())) &&
        !this.keyProblem()
      );
    }
    if (this.valueUpdatableCount() === 0) return false;
    if (this.mode() === 'remove') return this.canRemove();
    const value = this.trimmedValue();
    return (
      Boolean(value) &&
      !allGroupsMatchHostPropertyValue(this.rawValueGroups(), value)
    );
  });

  protected readonly targetChips = computed<readonly string[]>(() =>
    this.reviewMode() === 'remove' ? [] : [this.reviewValue()],
  );
  protected readonly selectionLine = computed(() =>
    formatSelectionLine({
      selectedCount: this.state.selectedKeys().size,
      totalCount: this.state.changingCount(),
      noun: 'host',
      keepText: this.reviewKey(),
    }),
  );
  protected readonly sameText = computed(() =>
    getHostPropertySameText({
      key: this.reviewKey(),
      sameCount: this.state.sameCount(),
      isRemove: this.reviewMode() === 'remove',
    }),
  );
  protected readonly emptyReviewText = computed(() =>
    getHostPropertyEmptyReviewText({
      key: this.reviewKey(),
      sameCount: this.state.sameCount(),
      selectedCount: this.hostNames().length,
      isRemove: this.reviewMode() === 'remove',
    }),
  );
  protected readonly successFacts = computed(
    () =>
      this.state.formatSuccessFacts('host') ||
      getHostPropertySuccessFallback(
        this.reviewKey(),
        this.reviewMode() === 'remove',
      ),
  );
  protected readonly retryCount = computed(() => this.retryHostNames().length);

  constructor() {
    useAccidentalCloseGuard(this.dialogRef, {
      hasInput: () => this.hasUnsavedInput(),
      close: () => {
        this.close();
      },
    });
    void this.loadKeys();
  }

  protected onValueInput(value: string): void {
    this.valueText.set(value);
    this.typedValue.set(value);
  }

  protected onValueSelected(value: string): void {
    this.valueText.set(value);
    this.typedValue.set(undefined);
  }

  protected onInputEnter(event: Event): void {
    if (event.defaultPrevented) return;
    event.preventDefault();
    this.valueTrigger()?.closePanel();
    void this.onNext();
  }

  protected onModeChange(nextMode: BulkConfigActionMode): void {
    if (nextMode === 'remove' && !this.canRemove()) return;
    this.mode.set(nextMode);
    this.state.dockError.set(null);
  }

  protected useValueGroup(row: CurrentHostPropertyRow): void {
    if (row.isUnset || row.values.length !== 1 || this.mode() === 'remove') {
      return;
    }
    this.valueText.set(row.singleValue);
    this.typedValue.set(undefined);
  }

  protected onStepSelected(index: number): void {
    const active = this.activeStepIndex();
    if (index === 0 && active > 0) {
      this.goToKeyStep();
    } else if (index === 1 && active === 2) {
      this.onBack();
    }
  }

  protected onBack(): void {
    this.state.cancelPending();
    this.state.dockError.set(null);
    if (this.state.view() === 'review') {
      this.phase.set('action');
      this.state.view.set('step');
      return;
    }
    this.goToKeyStep();
  }

  protected reloadCurrent(): void {
    if (this.phase() === 'key') {
      void this.loadKeys();
    } else {
      void this.loadProperty(this.activeKey());
    }
  }

  protected async onNext(): Promise<void> {
    if (this.state.isLoadingPreview() || !this.canProceed()) return;
    if (this.phase() === 'key') {
      const clean = normalizeHostPropertyKey(this.keyText());
      this.keyText.set(clean);
      this.activeKey.set(clean);
      this.hasValueDraft = false;
      this.mode.set('set');
      this.valueText.set('');
      this.typedValue.set(undefined);
      this.phase.set('action');
      await this.loadProperty(clean);
      return;
    }
    await this.runPreview(this.activeKey(), this.mode(), this.trimmedValue());
  }

  protected retryPreview(): void {
    if (this.state.isLoadingPreview()) return;
    void this.runPreview(
      this.reviewKey(),
      this.reviewMode(),
      this.reviewValue(),
    );
  }

  protected async apply(): Promise<void> {
    const targets = getSelectedHostNames(
      this.state.rawReviewGroups(),
      this.state.selectedKeys(),
    );
    if (targets.length === 0) return;
    const plan = await this.state.confirmApply(this.dialog, 'host_other');
    if (!plan) return;

    const hostProperty = toHostPropertyChange(
      this.reviewKey(),
      this.reviewMode(),
      this.reviewValue(),
    );
    this.state.beginApply(targets.length);
    const result = await runChunkedHostApply({
      hostNames: targets,
      isCancelled: () => this.state.isDestroyed,
      onProgress: (done) => {
        this.state.applyDone.set(done);
      },
      send: (chunk) =>
        this.configService.batchUpdateHostConfigs({
          hostNames: chunk,
          change: {hostProperty},
          acknowledgesAccessLoss: plan.acknowledgesAccessLoss,
          acknowledgesPublicAccess: plan.acknowledgesPublicAccess,
        }),
    });
    if (this.state.finishApply(result)) {
      this.retryHostNames.set(result.retryHostNames);
    }
  }

  protected retryFailed(): void {
    const remaining = this.retryHostNames();
    if (remaining.length === 0) return;
    const key = this.reviewKey();
    this.hostNames.set(remaining);
    this.hasLoadedKeys = false;
    this.state.showBlocked.set(false);
    this.phase.set('action');
    this.keyText.set(key);
    this.activeKey.set(key);
    this.mode.set(this.reviewMode());
    this.valueText.set(this.reviewValue());
    this.typedValue.set(undefined);
    this.hasValueDraft = true;
    this.goToReviewAfterLoad = true;
    void this.loadProperty(key);
  }

  protected close(): void {
    this.state.close(this.dialogRef);
  }

  private goToKeyStep(): void {
    this.state.cancelPending();
    this.state.dockError.set(null);
    this.goToReviewAfterLoad = false;
    this.phase.set('key');
    if (this.hasLoadedKeys) {
      this.state.view.set('step');
    } else {
      void this.loadKeys();
    }
  }

  private hasUnsavedInput(): boolean {
    const current = this.state.view();
    if (current === 'applying' || current === 'review') return true;
    if (current !== 'step') return false;
    return this.phase() === 'action' || Boolean(this.keyText().trim());
  }

  private loadKeys(): Promise<void> {
    return this.state.runLoad(
      () =>
        this.configService.getBatchHostConfigState({
          hostNames: [...this.hostNames()],
          hostPropertyKeys: {},
        }),
      (response) => {
        const blocked = response.blockedGroups ?? [];
        this.keyUpdatableCount.set(response.updatableCount);
        this.keyBlockedGroups.set(blocked);
        this.rawKeySuggestions.set(
          response.hostPropertyKeys?.suggestions ?? [],
        );
        this.blockedPropertyKeys.set(
          response.hostPropertyKeys?.blockedPropertyKeys ?? [],
        );
        if (response.updatableCount === 0 && blocked.length > 0) {
          this.hasLoadedKeys = false;
          this.state.view.set('all_blocked');
          return;
        }
        this.hasLoadedKeys = true;
        this.state.view.set('step');
      },
    );
  }

  private loadProperty(key: string): Promise<void> {
    return this.state.runLoad(
      () =>
        this.configService.getBatchHostConfigState({
          hostNames: [...this.hostNames()],
          hostProperty: {key},
        }),
      async (response) => {
        const blocked = response.blockedGroups ?? [];
        const groups = response.hostProperty?.groups ?? [];
        this.valueUpdatableCount.set(response.updatableCount);
        this.valueBlockedGroups.set(blocked);
        this.rawValueGroups.set(groups);
        this.rawValueSuggestions.set(
          response.hostProperty?.otherValueSuggestions ?? [],
        );
        if (response.updatableCount === 0 && blocked.length > 0) {
          this.goToReviewAfterLoad = false;
          this.state.view.set('all_blocked');
          return;
        }
        if (!this.hasValueDraft) {
          this.valueText.set(getInitialHostPropertyValue(groups));
          this.typedValue.set(undefined);
          this.hasValueDraft = true;
        }
        if (this.mode() === 'remove' && !this.canRemove()) {
          this.mode.set('set');
          this.valueText.set('');
          this.typedValue.set(undefined);
          if (this.goToReviewAfterLoad) {
            this.goToReviewAfterLoad = false;
            await this.runPreview(key, 'remove', '');
            return;
          }
        }
        if (this.goToReviewAfterLoad) {
          this.goToReviewAfterLoad = false;
          await this.runPreview(key, this.mode(), this.trimmedValue());
          return;
        }
        this.state.view.set('step');
      },
    );
  }

  private runPreview(
    key: string,
    targetMode: BulkConfigActionMode,
    value: string,
  ): Promise<void> {
    return this.state.runPreview(
      () =>
        this.configService.previewBatchHostConfigUpdate({
          hostNames: [...this.hostNames()],
          change: {
            hostProperty: toHostPropertyChange(key, targetMode, value),
          },
        }),
      (groups) => {
        this.reviewGroups.set(toHostPropertyReviewGroups(groups));
        this.reviewKey.set(key);
        this.reviewMode.set(targetMode);
        this.reviewValue.set(targetMode === 'remove' ? '' : value);
      },
    );
  }
}
