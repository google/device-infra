/**
 * @fileoverview Wizard dialog for batch-configuring one dimension of the selected devices.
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

import {
  BatchUpdateDeviceDimensionConfigsResponse,
  ConfigBlockedGroup,
  DeviceTarget,
  DimensionList,
  GetBatchConfigDimensionKeySuggestionsResponse,
  GetBatchConfigDimensionStateResponse,
  PreviewBatchDeviceDimensionConfigUpdateRequest,
} from '../../../core/models/device_config_models';
import {CONFIG_SERVICE} from '../../../core/services/config/config_service';
import {ApplyFailuresTableComponent} from '../../../shared/components/config_common/apply_failures_table/apply_failures_table';
import {ApplyFailure} from '../../../shared/components/config_common/apply_failures_table/apply_failures_table_models';
import {ApplyStatusComponent} from '../../../shared/components/config_common/apply_status/apply_status';
import {ConfigBlockedTargetsComponent} from '../../../shared/components/config_common/blocked_targets/blocked_targets';
import {
  formatCount,
  formatCountedNoun,
} from '../../../shared/components/config_common/config_format_utils';
import {DiffChipsComponent} from '../../../shared/components/config_common/diff_chips/diff_chips';
import {
  isReservedDimensionValue,
  parseDimensionValues,
} from '../../../shared/components/config_common/dimension_form/dimension_form_utils';
import {DimensionTargetSummaryComponent} from '../../../shared/components/config_common/dimension_target_summary/dimension_target_summary';
import {ConfigErrorBannerComponent} from '../../../shared/components/config_common/error_banner/error_banner';
import {SelectableGroupsTableComponent} from '../../../shared/components/config_common/selectable_groups_table/selectable_groups_table';
import {ConfigSelectedTargetsComponent} from '../../../shared/components/config_common/selected_targets/selected_targets';
import {ConfigStepBarComponent} from '../../../shared/components/config_common/step_bar/step_bar';
import {Dialog} from '../../../shared/components/dialog/dialog';
import {useAccidentalCloseGuard} from '../../../shared/composables/unsaved_changes_guard';
import {PluralPipe} from '../../../shared/pipes/plural_pipe';
import {getDeviceKey} from '../../../shared/utils/device_target_utils';
import {getErrorMessage} from '../../../shared/utils/error_utils';
import {toPanelStatus} from '../common/bulk_panel_status';
import {
  BulkConfigActionMode,
  BulkConfigDialogResult,
  BulkDimensionWizardDialogData,
} from '../models/bulk_config_models';

import {BulkDimensionActionStep} from './bulk_dimension_action_step';
import {BulkDimensionKeyStep} from './bulk_dimension_key_step';
import {getDimensionKeyProblem, isSameValueSet} from './dimension_values';

/**
 * Bulk dimension configuration wizard dialog, opened for one dimension of the
 * selected devices.
 *
 *   For custom dimensions, choose a key before Step 1.
 *   Step 1: Choose action (set values for the dimension or remove it),
 *     rendered by `BulkDimensionActionStep`; its state lives here so that it
 *     survives while Review is on screen.
 *   Step 2: Review the devices that would change, as the backend groups them,
 *     select which of them to update, and apply.
 */
@Component({
  selector: 'app-bulk-dimension-wizard-dialog',
  templateUrl: './bulk_dimension_wizard_dialog.ng.html',
  styleUrl: './bulk_dimension_wizard_dialog.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
  host: {'[class.bd-1p]': 'isInternalV2'},
  imports: [
    ApplyFailuresTableComponent,
    ApplyStatusComponent,
    BulkDimensionActionStep,
    BulkDimensionKeyStep,
    ConfigBlockedTargetsComponent,
    ConfigErrorBannerComponent,
    ConfigSelectedTargetsComponent,
    ConfigStepBarComponent,
    Dialog,
    DiffChipsComponent,
    DimensionTargetSummaryComponent,
    MatButtonModule,
    PluralPipe,
    SelectableGroupsTableComponent,
  ],
})
export class BulkDimensionWizardDialog {
  private readonly data =
    inject<BulkDimensionWizardDialogData>(MAT_DIALOG_DATA);
  private readonly configService = inject(CONFIG_SERVICE);
  private readonly destroyRef = inject(DestroyRef);
  private readonly dialogRef =
    inject<MatDialogRef<BulkDimensionWizardDialog, BulkConfigDialogResult>>(
      MatDialogRef,
    );

  /** The selected devices. */
  private readonly devices: readonly DeviceTarget[] = this.data.devices;
  /** IDs of the selected devices, listed in the subtitle drawer. */
  readonly deviceIds: readonly string[] = this.devices.map(
    (device) => device.deviceId,
  );
  /** Host names parallel to `deviceIds`, shown when a device ID repeats. */
  readonly deviceHostNames: readonly string[] = this.devices.map(
    (device) => device.hostName ?? '',
  );
  /** Whether 1P configuration v2 layout, paging, and blocked views are active. */
  protected readonly isInternalV2 = Boolean(this.data.internalV2);
  /** Whether the blocked-targets disclosure is expanded across steps. */
  protected readonly showBlocked = signal(false);
  /** Whether the user first chooses the key of a custom dimension. */
  readonly isCustom = this.data.dimension === undefined;
  private readonly dimensionList = this.data.dimension
    ? this.data.dimension.dimensionList
    : this.data.customDimensionList;
  /** Name of the dimension to configure; empty until its key is chosen. */
  readonly dimensionName = signal(this.data.dimension?.dimensionName ?? '');

  /** Whether tests must request the dimension to use a device. */
  readonly isRequired =
    this.dimensionList === DimensionList.DIMENSION_LIST_REQUIRED;

  readonly stepLabels: readonly string[] = this.isCustom
    ? ['Dimension key', 'Choose action', 'Review']
    : ['Choose action', 'Review'];

  // --- Dimension key (custom dimension only) ---

  /** Whether the dialog is on the step that chooses the key. */
  private readonly isOnKeyStep = signal(this.isCustom);
  /** The typed or chosen key. */
  readonly keyText = signal('');

  /** The keys that the backend knows for the selected devices. */
  private readonly keysResource = rxResource<
    GetBatchConfigDimensionKeySuggestionsResponse,
    boolean | undefined
  >({
    defaultValue: {},
    params: () => this.isCustom || undefined,
    stream: () =>
      this.configService.getBatchConfigDimensionKeySuggestions({
        devices: [...this.devices],
        dimensionList: this.dimensionList,
      }),
  });

  /** The loaded keys; empty while loading or after a failure. */
  protected readonly keysResponse =
    computed<GetBatchConfigDimensionKeySuggestionsResponse>(() =>
      this.keysResource.hasValue() ? this.keysResource.value() : {},
    );
  readonly keysStatus = toPanelStatus(
    this.keysResource,
    'Failed to load dimensions on selected devices',
  );

  /** The typed key in the form it is stored in. */
  private readonly typedKey = computed(() =>
    this.keyText().trim().toLowerCase(),
  );

  private readonly blockedKeys = computed(
    () =>
      new Set(
        (this.keysResponse().blockedDimensionNames ?? []).map((key) =>
          key.toLowerCase(),
        ),
      ),
  );
  readonly keyProblem = computed(() =>
    getDimensionKeyProblem(this.typedKey(), this.blockedKeys()),
  );

  // A missing policy during loading or after a failure is not an empty one.
  readonly canProceedFromKey = computed(
    () =>
      this.keysResource.status() === 'resolved' &&
      this.typedKey() !== '' &&
      this.keyProblem() === '',
  );

  // --- Step 1: Choose action ---

  /** Step 1 selected action ('set' or 'remove'), preserved across Review. */
  readonly actionMode = signal<BulkConfigActionMode>('set');
  readonly isRemove = computed(() => this.actionMode() === 'remove');

  /**
   * Current values of the dimension on the selected devices as the backend
   * groups them, with the values to suggest.
   */
  private readonly stateResource = rxResource<
    GetBatchConfigDimensionStateResponse,
    string | undefined
  >({
    defaultValue: {},
    params: () => this.dimensionName() || undefined,
    stream: ({params: dimensionName}) =>
      this.configService.getBatchConfigDimensionState({
        devices: [...this.devices],
        dimensionName,
        dimensionList: this.dimensionList,
      }),
  });

  /** The loaded response; empty while loading or after a failure. */
  readonly dimensionState = computed<GetBatchConfigDimensionStateResponse>(
    () => (this.stateResource.hasValue() ? this.stateResource.value() : {}),
  );

  protected readonly stateStatus = toPanelStatus(
    this.stateResource,
    'Failed to load current values on selected devices',
  );
  private readonly isStateLoaded = computed(
    () => this.stateResource.status() === 'resolved',
  );
  private readonly currentGroups = computed(
    () => this.dimensionState().groups ?? [],
  );
  private readonly updatableCount = computed(() =>
    this.currentGroups().reduce(
      (sum, group) => sum + (group.devices?.length ?? 0),
      0,
    ),
  );
  protected readonly stateBlockedGroups = computed<
    readonly ConfigBlockedGroup[]
  >(() =>
    this.isInternalV2 ? (this.dimensionState().blockedGroups ?? []) : [],
  );

  /** Only a homogeneous selection can prefill the editor. */
  private readonly sharedValues = computed(() => {
    const groups = this.currentGroups();
    return groups.length === 1 ? (groups[0].values ?? []) : [];
  });

  // Undefined means untouched. An explicit empty list must not be prefilled
  // again when a delayed or retried state request finishes.
  readonly editedValues = signal<readonly string[] | undefined>(undefined);
  readonly values = computed(() => this.editedValues() ?? this.sharedValues());
  readonly typedText = signal('');
  /** Refused draft value, kept here so returning to the same key keeps the error. */
  readonly rejectedValue = signal('');

  /** Freeze the current chips on the first keystroke, before tokenization. */
  editText(text: string): void {
    if (text && this.editedValues() === undefined) {
      this.editedValues.set(this.values());
    }
    this.typedText.set(text);
  }

  private readonly draftValues = computed(
    () => parseDimensionValues(this.typedText()).values,
  );

  /** Next includes text not yet committed as chips. */
  private readonly targetValues = computed(() => [
    ...new Set([...this.values(), ...this.draftValues()]),
  ]);

  /** Whether every selected device already has the values to set. */
  readonly allMatchTarget = computed(() => {
    const shared = this.sharedValues();
    return shared.length > 0 && isSameValueSet(shared, this.targetValues());
  });

  /**
   * Whether the dimension can be removed: known to be set on at least one
   * selected device.
   */
  readonly canRemove = computed(
    () =>
      this.isStateLoaded() &&
      this.currentGroups().some((group) => (group.values ?? []).length > 0),
  );

  /**
   * Whether the user can proceed to Review. Set needs values that differ from
   * what every selected device already has; it does not wait for the current
   * values to load, since Review checks each device again.
   */
  readonly canProceed = computed(() => {
    if (this.isRemove()) return this.canRemove();
    if (
      this.draftValues().some(isReservedDimensionValue) ||
      this.targetValues().length === 0
    ) {
      return false;
    }
    if (!this.isStateLoaded()) return !this.isInternalV2;
    if (this.currentGroups().length === 0) return false;
    return !this.allMatchTarget();
  });

  // --- Step 2: Review ---

  /**
   * The change to review, set by Next and unset by Back. Review and Apply use
   * the same snapshot. Step 1 is inert while the preview loads.
   */
  private readonly previewRequest = signal<
    PreviewBatchDeviceDimensionConfigUpdateRequest | undefined
  >(undefined);

  private readonly previewResource = rxResource({
    params: () => this.previewRequest(),
    stream: ({params}) =>
      this.configService.previewBatchDeviceDimensionConfigUpdate(params),
  });

  /** Whether the backend is being asked what the change would do. */
  readonly isLoadingPreview = this.previewResource.isLoading;
  /** Why the backend could not tell what the change would do. */
  readonly previewError = computed(() => {
    const error = this.previewResource.error();
    return error ? getErrorMessage(error, 'Request failed.') : '';
  });
  /** What the change would do to the selected devices; set while on Review. */
  readonly preview = computed(() =>
    this.previewResource.hasValue() ? this.previewResource.value() : undefined,
  );
  protected readonly previewBlockedGroups = computed<
    readonly ConfigBlockedGroup[]
  >(() => (this.isInternalV2 ? (this.preview()?.blockedGroups ?? []) : []));
  protected readonly previewBlockedCount = computed(() =>
    countBlockedDevices(this.previewBlockedGroups()),
  );

  /** The values that the change on Review sets; none for a removal. */
  readonly reviewValues = computed(
    () => this.previewRequest()?.target.valueList?.values ?? [],
  );
  /** Whether the change on Review removes the dimension. */
  readonly isReviewRemove = computed(
    () => this.previewRequest()?.target.clearValues !== undefined,
  );

  /** Original preview targets, in backend order, keyed by host and device ID. */
  private readonly changingDevices = computed(() => {
    const devices = new Map<string, DeviceTarget>();
    for (const group of this.preview()?.groups ?? []) {
      for (const device of group.devices ?? []) {
        devices.set(getDeviceKey(device), device);
      }
    }
    return devices;
  });
  readonly changingCount = computed(() => this.changingDevices().size);
  /** Signature of the current Review target and candidate device set. */
  private readonly reviewSignature = computed(() => {
    const request = this.previewRequest();
    if (!request || this.changingCount() === 0) return '';
    return JSON.stringify([
      request.dimensionName,
      request.dimensionList,
      request.target.clearValues !== undefined,
      [...new Set(request.target.valueList?.values ?? [])].sort(),
      [...this.changingDevices().keys()].sort(),
    ]);
  });
  private savedReviewSelection:
    | {signature: string; selectedKeys: ReadonlySet<string>}
    | undefined;
  readonly selectedDeviceKeys = linkedSignal<
    {signature: string; keys: ReadonlySet<string>},
    ReadonlySet<string>
  >({
    source: () => ({
      signature: this.reviewSignature(),
      keys: new Set(this.changingDevices().keys()),
    }),
    computation: (source) => {
      const saved = this.savedReviewSelection;
      if (saved && source.signature && saved.signature === source.signature) {
        return new Set(
          [...source.keys].filter((key) => saved.selectedKeys.has(key)),
        );
      }
      return source.keys;
    },
  });

  // --- Apply ---

  readonly canApply = computed(
    () => this.state() === 'review' && this.selectedDeviceKeys().size > 0,
  );
  private readonly isApplying = signal(false);
  /** Request error, distinct from a completed response with per-device failures. */
  readonly applyError = signal('');
  /** Number of devices that the change was applied to. */
  private readonly appliedCount = signal(0);
  /** What the backend reports of the applied change. */
  readonly result = signal<
    BatchUpdateDeviceDimensionConfigsResponse | undefined
  >(undefined);

  /** What the dialog shows. */
  readonly state = computed(() => {
    if (this.result()) return 'done';
    if (this.isApplying()) return 'applying';
    if (this.preview()) return 'review';
    return this.isOnKeyStep() ? 'key' : 'action';
  });

  /** Whether every selected device is blocked on the 1P Choose action step. */
  protected readonly isAllBlocked = computed(
    () =>
      this.isInternalV2 &&
      this.state() === 'action' &&
      this.isStateLoaded() &&
      this.updatableCount() === 0 &&
      this.stateBlockedGroups().length > 0,
  );

  /** Always-visible selection summary under the 1P Review table. */
  protected readonly selectionLine = computed(() => {
    const included = this.selectedDeviceKeys().size;
    const total = this.changingCount();
    if (included > 0) {
      return `${formatCount(included)} of ${formatCountedNoun(total, 'device')} selected.`;
    }
    return `No devices are selected, so existing devices keep their current ${this.dimensionName()}.`;
  });

  /** Widest Apply button label so toggling selection keeps button width fixed. */
  protected readonly applyWidestLabel = computed(
    () => `Apply to ${formatCount(Math.max(this.changingCount(), 2))} devices`,
  );

  /**
   * The devices that could not be updated, as rows of a table, each with the
   * reason the backend gives. Prefers `result.failures` (which carries
   * `hostName`), falling back to legacy `result.errors`.
   */
  readonly failures = computed<ApplyFailure[]>(() => {
    const result = this.result();
    if (!result) return [];
    if (result.failures && result.failures.length > 0) {
      return result.failures.map((failure) => ({
        id: failure.device?.deviceId ?? '',
        hostName: failure.device?.hostName || undefined,
        reason: failure.error?.message?.trim() || 'No failure reason provided.',
      }));
    }
    return Object.entries(result.errors ?? {}).map(([id, error]) => ({
      id,
      reason: error.message?.trim() || 'No failure reason provided.',
    }));
  });

  /** Number of devices that were updated. */
  readonly updatedCount = computed(() => {
    const result = this.result();
    if (!result) return 0;
    if (result.updatedCount !== undefined) return result.updatedCount;
    return Math.max(0, this.appliedCount() - this.failures().length);
  });

  /** Number of devices that would change and that the user left out. */
  readonly excludedCount = computed(
    () => this.changingCount() - this.selectedDeviceKeys().size,
  );

  /**
   * Whether closing would drop what the user chose and has not applied: an
   * action other than the one the dialog opens with, values that the user
   * entered, or the Review of a change to at least one device. Also while the
   * change is applied.
   */
  private readonly hasUnappliedInput = computed(() => {
    const state = this.state();
    if (state === 'applying') return true;
    if (state === 'review') return this.changingCount() > 0;
    if (state === 'key') return this.keyText().trim() !== '';
    if (state !== 'action') return false;
    if (this.isCustom && this.keyText().trim() !== '') return true;
    if (this.isRemove()) return true;
    return !isSameValueSet(this.sharedValues(), this.targetValues());
  });

  constructor() {
    // Escape and the backdrop close the dialog as its buttons do, so that the
    // page is told of an update however the dialog is closed; they leave it
    // open while it has unapplied input.
    useAccidentalCloseGuard(this.dialogRef, {
      hasInput: () => this.hasUnappliedInput(),
      close: () => {
        this.close();
      },
    });
  }

  /** Index of the shown step in `stepLabels`. */
  readonly stepIndex = computed(() => {
    const actionIndex = this.isCustom ? 1 : 0;
    switch (this.state()) {
      case 'key':
        return 0;
      case 'review':
        return actionIndex + 1;
      default:
        return actionIndex;
    }
  });

  /** Opens an earlier step from the steps of the dialog. */
  goToStep(index: number): void {
    if (this.isCustom && index === 0) {
      this.goToKey();
    } else {
      this.goToAction();
    }
  }

  /** Both Back and step navigation cancel any in-flight preview. */
  goToKey(): void {
    this.goToAction();
    this.isOnKeyStep.set(true);
  }

  /**
   * Takes the typed key as the dimension to configure and shows Choose
   * action. Another key than before starts Choose action afresh.
   */
  goToActionWithKey(): void {
    if (!this.canProceedFromKey()) return;
    const key = this.typedKey();
    if (key !== this.dimensionName()) {
      this.actionMode.set('set');
      this.editedValues.set(undefined);
      this.typedText.set('');
      this.rejectedValue.set('');
      this.showBlocked.set(false);
      this.savedReviewSelection = undefined;
      this.dimensionName.set(key);
    }
    this.keyText.set(key);
    this.isOnKeyStep.set(false);
  }

  /** Asks the backend what the change would do, then shows Review. */
  goToReview(): void {
    if (!this.canProceed() || this.isLoadingPreview()) return;
    // A new object, so that asking again after a failure loads the preview
    // again.
    this.previewRequest.set({
      devices: [...this.devices],
      dimensionName: this.dimensionName(),
      dimensionList: this.dimensionList,
      target: this.isRemove()
        ? {clearValues: {}}
        : {valueList: {values: this.targetValues()}},
    });
  }

  /** Returns to Choose action, which keeps what the user entered. */
  goToAction(): void {
    const signature = this.reviewSignature();
    if (signature) {
      this.savedReviewSelection = {
        signature,
        selectedKeys: new Set(this.selectedDeviceKeys()),
      };
    }
    this.applyError.set('');
    this.previewRequest.set(undefined);
  }

  /**
   * Applies the change on Review to the selected devices, then shows what
   * happened to each. A lost response does not establish which writes succeeded.
   */
  apply(): void {
    const request = this.previewRequest();
    if (!request || !this.canApply()) return;
    const selectedKeys = this.selectedDeviceKeys();
    const devices: DeviceTarget[] = [];
    for (const [key, device] of this.changingDevices()) {
      if (selectedKeys.has(key)) devices.push(device);
    }
    this.isApplying.set(true);
    this.applyError.set('');
    this.configService
      .batchUpdateDeviceDimensionConfigs({...request, devices})
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe({
        next: (result) => {
          this.isApplying.set(false);
          this.appliedCount.set(devices.length);
          this.result.set(result);
        },
        error: (err: unknown) => {
          this.isApplying.set(false);
          this.applyError.set(getErrorMessage(err, 'Request failed.'));
        },
      });
  }

  /** Reloads current dimension state, for example after a blocked load failure. */
  protected retryState(): void {
    this.stateResource.reload();
  }

  /** Reloads the Review preview, for example after a blocked load failure. */
  protected retryPreview(): void {
    this.previewResource.reload();
  }

  /** Closes the dialog, telling whether a device was updated. */
  close(): void {
    if (this.state() === 'applying') return;
    this.dialogRef.close(this.updatedCount() > 0 ? {updated: true} : undefined);
  }
}

/**
 * Counts blocked devices locally so `blocked_targets.ts` stays exclusively
 * inside `@defer` blocks for lazy chunk splitting.
 */
function countBlockedDevices(groups: readonly ConfigBlockedGroup[]): number {
  return groups.reduce((sum, group) => sum + (group.devices?.length ?? 0), 0);
}
