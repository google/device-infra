/**
 * @fileoverview Multi-step wizard dialog for batch-configuring curated or custom dimensions across selected Fleet devices.
 */

import {OverlayModule} from '@angular/cdk/overlay';
import {NgTemplateOutlet} from '@angular/common';
import {
  ChangeDetectionStrategy,
  Component,
  computed,
  effect,
  ElementRef,
  inject,
  signal,
  viewChild,
} from '@angular/core';
import {FormsModule} from '@angular/forms';
import {
  MatAutocompleteModule,
  MatAutocompleteSelectedEvent,
  MatAutocompleteTrigger,
} from '@angular/material/autocomplete';
import {MAT_DIALOG_DATA} from '@angular/material/dialog';
import {MatIconModule} from '@angular/material/icon';

import {
  CandidateDimensionKey,
  CandidateDimensionValue,
  DeviceConfigChangeStatus,
  DeviceDimensionConfigEntry,
  DeviceTarget,
  DimensionList,
  TargetDimensionValues,
} from '../../../../../core/models/device_config_models';
import {CONFIG_SERVICE} from '../../../../../core/services/config/config_service';
import {Dialog} from '../../../../../shared/components/dialog/dialog';
import {BulkConfigDialogData} from '../../../models';
import {
  analyzeSelectedDimensionValues,
  buildDimensionReviewGroups,
  buildOtherDimensionValueOptions,
  buildSelectedDimensionValueGroups,
  canonicalizeValueSet,
  DimensionDiffChip,
  extractDimensionTokens,
  filterCandidateDimensionKeys,
  formatDeviceCount,
  formatHostCount,
  formatNothingToUpdateMessage,
  formatSelectedDeviceCount,
  formatWizardHeadline,
  formatWizardSupportText,
  getDeviceTargetKey,
  hasClosedQuotes,
  normalizeDimensionValues,
  validateCustomDimensionKey,
  validateDimensionValue,
} from '../../../utils';
import {BulkPanelStatus} from '../common/bulk_panel_status';
import {
  useBulkWizardSession,
  useInlineTask,
} from '../common/bulk_wizard_session';
import {BulkWizardStatusView} from '../common/bulk_wizard_status_view';

/** Step descriptor rendered in the horizontal wizard step bar. */
export interface BulkDimensionWizardStep {
  readonly id: 'key' | 'values' | 'review';
  readonly number: number;
  readonly label: string;
  readonly summary: string;
  readonly isCurrent: boolean;
  readonly isCompleted: boolean;
}

/** Per-device view model inside an expanded review group. */
export interface ReviewGroupDeviceViewModel {
  readonly deviceId: string;
  readonly hostName: string;
  readonly targetKey: string;
  readonly isIncluded: boolean;
}

/** Grouped review row view model with precomputed selection and expansion state. */
export interface ReviewGroupViewModel {
  readonly key: string;
  readonly diffChips: readonly DimensionDiffChip[];
  readonly devices: readonly ReviewGroupDeviceViewModel[];
  readonly isSingleDevice: boolean;
  readonly singleDevice: ReviewGroupDeviceViewModel | null;
  readonly deviceCountLabel: string;
  readonly hostCountLabel: string;
  readonly ariaLabel: string;
  readonly isExpanded: boolean;
  readonly allIncluded: boolean;
  readonly someIncluded: boolean;
  readonly noneIncluded: boolean;
}

/** Grouped current-values row view model rendered on Step 1 for mixed selections. */
export interface Step1CurrentGroupViewModel {
  readonly key: string;
  readonly values: readonly string[];
  readonly displayText: string;
  readonly isEmpty: boolean;
  readonly devices: readonly DeviceDimensionConfigEntry[];
  readonly isSingleDevice: boolean;
  readonly singleDevice: DeviceDimensionConfigEntry | null;
  readonly deviceCountLabel: string;
  readonly hostCountLabel: string;
  readonly isExpanded: boolean;
  readonly isActive: boolean;
}

/**
 * Bulk Dimension Configuration Dialog (2-step or 3-step wizard) for OmniLab Console FE v6.
 *
 * Curated dimension flow (2-step wizard):
 *   Step 1: Choose action (`Set values for <key>` vs `Remove <key>` radio group,
 *           M3 outlined chip input with shared-value prefill, floating `<mat-autocomplete>`
 *           for values used on other devices, and grouped `Current values on selected
 *           devices` table with quiet `Use` actions on mixed selections).
 *   Step 2: Review (Grouped diff table `[checkbox] | Devices | Changes to current <key>`
 *           with expandable device checklists to exclude outliers and expandable read-only details).
 *
 * Custom dimension flow (3-step wizard):
 *   Step 1: Dimension key (M3 outlined input, validation against system dimensions and
 *           `subdevice_dimensions`, and disjoint selected vs other existing-key lists).
 *   Step 2: Choose action.
 *   Step 3: Review.
 */
@Component({
  selector: 'app-bulk-config-dimension-dialog',
  standalone: true,
  templateUrl: './bulk_config_dimension_dialog.ng.html',
  styleUrl: './bulk_config_dimension_dialog.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [
    BulkPanelStatus,
    BulkWizardStatusView,
    Dialog,
    FormsModule,
    MatAutocompleteModule,
    MatIconModule,
    NgTemplateOutlet,
    OverlayModule,
  ],
})
export class BulkConfigDimensionDialog {
  readonly dialogData: BulkConfigDialogData = inject(MAT_DIALOG_DATA);
  private readonly configService = inject(CONFIG_SERVICE);

  /** Whether this dialog is operating on a custom dimension. */
  readonly isCustom = !this.dialogData.dimension;

  readonly wizard = useBulkWizardSession<
    DeviceDimensionConfigEntry,
    'key' | 'values' | 'review'
  >(this.isCustom ? 'key' : 'values');

  readonly chipInputField =
    viewChild<ElementRef<HTMLInputElement>>('chipInput');
  readonly customKeyInputField =
    viewChild<ElementRef<HTMLInputElement>>('customKeyInput');
  readonly autocompleteTrigger = viewChild(MatAutocompleteTrigger);

  /** Which dimension list in composite_dimension to configure. */
  readonly dimensionList: DimensionList =
    this.dialogData.dimension?.dimensionList ??
    this.dialogData.dimensionList ??
    DimensionList.DIMENSION_LIST_SUPPORTED;

  /** Pluralized device count text (e.g. '3 devices'). */
  readonly deviceLabel = formatDeviceCount(this.dialogData.devices.length);

  /** Pluralized selected device count text (e.g. '3 selected devices'). */
  readonly selectedDeviceLabel = formatSelectedDeviceCount(
    this.dialogData.devices.length,
  );

  /** Whether this dimension is in the required scope. */
  readonly isRequired =
    this.dimensionList === DimensionList.DIMENSION_LIST_REQUIRED;

  // --- Step 1 (Key Step) State ---
  readonly customKey = signal<string>('');
  readonly candidateKeys = signal<CandidateDimensionKey[]>([]);
  readonly keysTask = useInlineTask(
    'Failed to load configurable dimension keys',
  );
  readonly systemDimensionNames = signal<Set<string>>(new Set());

  /** Validation error for custom key, computed reactively from input and system blocklist. */
  readonly customKeyError = computed<string>(() =>
    validateCustomDimensionKey(this.customKey(), this.systemDimensionNames()),
  );

  // --- Dimension Target Metadata ---
  readonly dimensionKey = signal<string>(
    this.dialogData.dimension?.dimensionName ?? '',
  );

  // --- Values Step State ---
  /** Whether the target operation is to remove the dimension from selected devices. */
  readonly isClearDimension = signal<boolean>(false);
  readonly targetValues = signal<string[]>([]);
  readonly inputValue = signal<string>('');
  readonly candidateValues = signal<CandidateDimensionValue[]>([]);
  readonly valuesTask = useInlineTask('Failed to load suggested values');
  readonly currentValuesTask = useInlineTask(
    'Failed to load current device values',
  );
  readonly selectedCurrentEntries = signal<
    readonly DeviceDimensionConfigEntry[]
  >([]);

  private readonly loadedValuesKey = signal<string>('');
  private readonly hasEditedValues = signal<boolean>(false);
  readonly showSelectedIds = signal<boolean>(false);
  readonly step1ExpandedGroupKeys = signal<ReadonlySet<string>>(new Set());

  // --- Review & Apply State ---
  private readonly lastReviewSignature = signal<string>('');
  readonly excludedDeviceKeys = signal<ReadonlySet<string>>(new Set());
  readonly expandedGroupKeys = signal<ReadonlySet<string>>(new Set());
  readonly showReadOnlyDetails = signal<boolean>(false);

  /** Analysis of current values across selected devices for prefill, badges, and Remove visibility. */
  readonly selectedValuesAnalysis = computed(() =>
    analyzeSelectedDimensionValues(
      this.selectedCurrentEntries(),
      this.dialogData.devices.length,
    ),
  );

  /** True when every selected device has been confirmed to have this dimension unset. */
  readonly allSelectedUnset = computed<boolean>(
    () => this.selectedValuesAnalysis().allUnset,
  );

  /** Effective target values including any uncommitted text currently typed in the chip box. */
  readonly effectiveTargetValues = computed<readonly string[]>(() => {
    const draftTokens = extractDimensionTokens(this.inputValue());
    if (draftTokens.length === 0) {
      return this.targetValues();
    }
    return normalizeDimensionValues([...this.targetValues(), ...draftTokens]);
  });

  /** Validation error for reserved dimension values (`exclude`, `regex:*`). */
  readonly valueError = computed<string>(() => {
    if (this.isClearDimension()) return '';
    for (const token of this.effectiveTargetValues()) {
      const err = validateDimensionValue(token);
      if (err) return err;
    }
    return '';
  });

  /** True when every selected device already matches the effective target values. */
  readonly allSelectedMatchTarget = computed<boolean>(() => {
    if (this.isClearDimension()) return false;
    const entries = this.selectedCurrentEntries();
    const total = this.dialogData.devices.length;
    if (total === 0 || entries.length !== total) return false;
    const effective = this.effectiveTargetValues();
    if (effective.length === 0) return false;
    const targetCanon = canonicalizeValueSet(effective);
    return entries.every(
      (entry) => canonicalizeValueSet(entry.values ?? []) === targetCanon,
    );
  });

  /** Contextual hint displayed below the chip input on the Values step. */
  readonly valueContextNote = computed<string>(() => {
    const n = this.dialogData.devices.length;
    const analysis = this.selectedValuesAnalysis();
    const hasOtherSuggestions = this.otherValueOptionsUnfilteredCount() > 0;
    if (this.allSelectedMatchTarget()) {
      const eff = this.effectiveTargetValues();
      const actionHint = hasOtherSuggestions
        ? 'Edit or select another value.'
        : eff.length === 1
          ? 'Edit to update.'
          : 'Edit values to update.';
      const valDesc =
        eff.length === 1 && eff[0].length <= 40
          ? eff[0]
          : eff.length === 1
            ? 'this value'
            : 'these values';
      return n === 1
        ? `Currently set to ${valDesc}. ${actionHint}`
        : `All ${n.toLocaleString()} selected devices currently have ${valDesc}. ${actionHint}`;
    }
    if (analysis.sharedValues && analysis.sharedValues.length > 0) {
      const shared = analysis.sharedValues;
      if (shared.length === 1 && shared[0].length <= 40) {
        return n === 1
          ? `Currently set to ${shared[0]}.`
          : `All ${n.toLocaleString()} selected devices currently have ${shared[0]}.`;
      }
      return n === 1
        ? `Currently set to ${shared.length.toLocaleString()} values.`
        : `All ${n.toLocaleString()} selected devices currently share ${shared.length.toLocaleString()} values.`;
    }
    if (analysis.allUnset) {
      return n === 1
        ? 'Not currently set on the selected device.'
        : `Not currently set on any of the ${n.toLocaleString()} selected devices.`;
    }
    return '';
  });

  /** Quiet current-value summary shown in Remove mode when all selected devices share one set. */
  readonly removeSharedContextNote = computed<string>(() => {
    const shared = this.selectedValuesAnalysis().sharedValues;
    if (!shared || shared.length === 0) return '';
    const n = this.dialogData.devices.length;
    const valDesc =
      shared.length === 1 && shared[0].length <= 40
        ? shared[0]
        : `${shared.length.toLocaleString()} ${shared.length === 1 ? 'value' : 'values'}`;
    return n === 1
      ? `Currently set to ${valDesc}.`
      : `All ${n.toLocaleString()} selected devices currently have ${valDesc}.`;
  });

  /** Constructs the reactive TargetDimensionValues message according to current UI state. */
  readonly targetDimensionValues = computed<TargetDimensionValues>(() =>
    this.isClearDimension()
      ? {clearValues: {}}
      : {valueList: {values: this.targetValues()}},
  );

  /** Dialog headline title according to current journey, phase, and terminal apply state. */
  readonly headline = computed<string>(() => {
    const key = this.dimensionKey();
    const stepHeadline =
      this.wizard.phase() === 'key'
        ? `Configure ${this.isRequired ? 'required' : 'supported'} dimension`
        : `Configure ${key}`;
    return formatWizardHeadline(this.wizard.viewMode(), key, stepHeadline);
  });

  /** Dialog supporting subtitle text. */
  readonly supportText = computed<string>(() => {
    const stepSupportText =
      this.wizard.phase() === 'key'
        ? `For ${this.selectedDeviceLabel}`
        : `${this.isRequired ? 'Required' : 'Supported'} dimension for ${this.selectedDeviceLabel}`;
    return formatWizardSupportText(this.wizard.viewMode(), stepSupportText);
  });

  /** Prefix before the interactive selected-device toggle in the dialog subtitle. */
  readonly interactiveSubtitlePrefix = computed<string>(() =>
    this.wizard.phase() === 'key'
      ? 'For'
      : `${this.isRequired ? 'Required' : 'Supported'} dimension for`,
  );

  /** Whether the horizontal M3 step bar should be rendered. */
  readonly showStepBar = computed<boolean>(() => {
    const mode = this.wizard.viewMode();
    return mode === 'key' || mode === 'values' || mode === 'review';
  });

  /** Whether the header subtitle renders the clickable selected-devices drawer. */
  readonly showInteractiveSubtitle = computed<boolean>(
    () => this.showStepBar() && this.dialogData.devices.length > 0,
  );

  /** Summary subtitle shown under the completed Choose action step in the step bar. */
  private readonly valuesStepSummary = computed<string>(() => {
    if (this.isClearDimension()) return 'Remove';
    const vals = this.targetValues();
    if (vals.length === 1) return vals[0];
    if (vals.length > 1) return `${vals.length.toLocaleString()} values`;
    return '';
  });

  /** Horizontal step bar descriptors derived reactively from the current wizard phase. */
  readonly wizardSteps = computed<readonly BulkDimensionWizardStep[]>(() => {
    const phase = this.wizard.phase();
    if (this.isCustom) {
      return [
        {
          id: 'key',
          number: 1,
          label: 'Dimension key',
          summary: this.dimensionKey(),
          isCurrent: phase === 'key',
          isCompleted: phase === 'values' || phase === 'review',
        },
        {
          id: 'values',
          number: 2,
          label: 'Choose action',
          summary: this.valuesStepSummary(),
          isCurrent: phase === 'values',
          isCompleted: phase === 'review',
        },
        {
          id: 'review',
          number: 3,
          label: 'Review',
          summary: '',
          isCurrent: phase === 'review',
          isCompleted: false,
        },
      ];
    }
    return [
      {
        id: 'values',
        number: 1,
        label: 'Choose action',
        summary: this.valuesStepSummary(),
        isCurrent: phase === 'values',
        isCompleted: phase === 'review',
      },
      {
        id: 'review',
        number: 2,
        label: 'Review',
        summary: '',
        isCurrent: phase === 'review',
        isCompleted: false,
      },
    ];
  });

  /** Placeholder for the custom dimension key input. */
  readonly keyInputPlaceholder = computed<string>(() =>
    this.candidateKeys().length > 0
      ? 'Enter a key, or pick one below'
      : 'Enter a dimension key',
  );

  /** Count of non-selected value-set suggestions before query filtering. */
  private readonly otherValueOptionsUnfilteredCount = computed<number>(
    () =>
      buildOtherDimensionValueOptions(
        this.candidateValues(),
        this.selectedValuesAnalysis().countByCanon,
        this.isClearDimension(),
        this.targetValues(),
        '',
      ).length,
  );

  /** Floating autocomplete options for value sets used on non-selected devices. */
  readonly otherValueOptions = computed(() =>
    buildOtherDimensionValueOptions(
      this.candidateValues(),
      this.selectedValuesAnalysis().countByCanon,
      this.isClearDimension(),
      this.targetValues(),
      this.inputValue(),
    ),
  );

  /** True while the chip box still holds an untouched homogeneous prefill. */
  private readonly isUntouchedPrefill = computed<boolean>(
    () =>
      !this.hasEditedValues() &&
      this.selectedValuesAnalysis().sharedValues !== null,
  );

  /** Whether the floating mat-autocomplete menu should open when focusing or typing in the chip box. */
  readonly autocompleteEnabled = computed<boolean>(
    () =>
      !this.isClearDimension() &&
      this.otherValueOptions().length > 0 &&
      (this.targetValues().length === 0 ||
        this.isUntouchedPrefill() ||
        this.inputValue().trim().length > 0),
  );

  /** Placeholder for the chip input box. */
  readonly chipPlaceholder = computed<string>(() => {
    if (this.targetValues().length > 0) {
      return 'Add value';
    }
    return this.otherValueOptionsUnfilteredCount() > 0
      ? 'Enter or choose a value'
      : 'Enter a value';
  });

  /** O(1) lookup set of existing dimension names. */
  private readonly existingKeyNames = computed(
    () => new Set(this.candidateKeys().map((c) => c.dimensionName)),
  );

  /** Filtered candidate keys in Step 1 matching user input. */
  readonly filteredCandidateKeys = computed(() =>
    filterCandidateDimensionKeys(
      this.candidateKeys(),
      this.customKey(),
      this.dialogData.devices.length,
    ),
  );

  /** Candidate keys currently set on at least one selected device. */
  readonly selectedCandidateKeys = computed(() =>
    this.filteredCandidateKeys().filter((k) => k.onSelected),
  );

  /** Candidate keys used only on non-selected devices. */
  readonly otherCandidateKeys = computed(() =>
    this.filteredCandidateKeys().filter((k) => !k.onSelected),
  );

  /** Grouped current values on selected devices for Step 1 (mixed selections only). */
  readonly step1CurrentGroups = computed<readonly Step1CurrentGroupViewModel[]>(
    () => {
      if (this.selectedValuesAnalysis().distinctSetCount <= 1) return [];
      const groups = buildSelectedDimensionValueGroups(
        this.selectedCurrentEntries(),
      );
      const expanded = this.step1ExpandedGroupKeys();
      const targetCanon =
        this.isClearDimension() || this.targetValues().length === 0
          ? null
          : canonicalizeValueSet(this.targetValues());

      return groups.map((group) => {
        const isSingleDevice = group.devices.length === 1;
        return {
          key: group.key,
          values: group.values,
          displayText: group.displayText,
          isEmpty: group.isEmpty,
          devices: group.devices,
          isSingleDevice,
          singleDevice: isSingleDevice ? group.devices[0] : null,
          deviceCountLabel: formatDeviceCount(group.devices.length),
          hostCountLabel:
            group.hostCount > 0 ? `on ${formatHostCount(group.hostCount)}` : '',
          isExpanded: !isSingleDevice && expanded.has(group.key),
          isActive:
            !group.isEmpty && targetCanon !== null && group.key === targetCanon,
        };
      });
    },
  );

  /** Whether the user can proceed from Key Step to Choose action Step. */
  readonly canProceedFromKeyStep = computed<boolean>(
    () => Boolean(this.customKey()) && !this.customKeyError(),
  );

  /** Whether the user typed a valid new key that is not yet in candidateKeys. */
  readonly isNewKey = computed<boolean>(
    () =>
      this.canProceedFromKeyStep() &&
      this.keysTask.hasLoaded() &&
      !this.existingKeyNames().has(this.customKey()),
  );

  /** Whether the user can proceed from Choose action Step to Review Step via Next. */
  readonly canProceedFromValuesStep = computed<boolean>(() => {
    if (this.isClearDimension()) {
      return !this.allSelectedUnset();
    }
    if (this.valueError()) return false;
    if (this.effectiveTargetValues().length === 0) return false;
    return !this.allSelectedMatchTarget();
  });

  /** All writable devices returned by the review RPC (`WILL_UPDATE`). */
  private readonly willUpdateEntries = computed<
    readonly DeviceDimensionConfigEntry[]
  >(() =>
    this.wizard
      .reviewEntries()
      .filter(
        (entry) =>
          entry.status ===
          DeviceConfigChangeStatus.DEVICE_CONFIG_CHANGE_STATUS_WILL_UPDATE,
      ),
  );

  /** All read-only devices returned by the review RPC (`READ_ONLY`). */
  readonly readOnlyEntries = computed<readonly DeviceDimensionConfigEntry[]>(
    () =>
      this.wizard
        .reviewEntries()
        .filter(
          (entry) =>
            entry.status ===
            DeviceConfigChangeStatus.DEVICE_CONFIG_CHANGE_STATUS_READ_ONLY,
        ),
  );

  /** Writable device targets currently checked for update in Review. */
  readonly includedTargets = computed<readonly DeviceTarget[]>(() => {
    const excluded = this.excludedDeviceKeys();
    const out: DeviceTarget[] = [];
    for (const entry of this.willUpdateEntries()) {
      if (excluded.has(getDeviceTargetKey(entry))) continue;
      out.push(
        entry.hostName
          ? {deviceId: entry.deviceId, hostName: entry.hostName}
          : {deviceId: entry.deviceId},
      );
    }
    return out;
  });

  /** Number of writable devices explicitly unchecked by the operator in Review. */
  readonly excludedWillUpdateCount = computed<number>(
    () => this.willUpdateEntries().length - this.includedTargets().length,
  );

  /** Formatted label for the number of currently checked devices in Review (e.g. '5 devices'). */
  readonly includedDeviceLabel = computed<string>(() =>
    formatDeviceCount(this.includedTargets().length),
  );

  /** True when every writable device in Review is currently checked. */
  readonly allReviewDevicesIncluded = computed<boolean>(() => {
    const total = this.willUpdateEntries().length;
    return total > 0 && this.includedTargets().length === total;
  });

  /** True when some (but not all) writable devices in Review are checked. */
  readonly someReviewDevicesIncluded = computed<boolean>(() => {
    const total = this.willUpdateEntries().length;
    const included = this.includedTargets().length;
    return included > 0 && included < total;
  });

  /** Grouped review table view models with precomputed diff chips, checkbox states, and expansion state. */
  readonly reviewGroups = computed<readonly ReviewGroupViewModel[]>(() => {
    const targetVals = this.isClearDimension() ? [] : this.targetValues();
    const groups = buildDimensionReviewGroups(
      this.wizard.reviewEntries(),
      targetVals,
    );
    const excluded = this.excludedDeviceKeys();
    const expanded = this.expandedGroupKeys();

    return groups.map((group) => {
      const devices: ReviewGroupDeviceViewModel[] = group.devices.map(
        (entry) => {
          const targetKey = getDeviceTargetKey(entry);
          return {
            deviceId: entry.deviceId,
            hostName: entry.hostName ?? '',
            targetKey,
            isIncluded: !excluded.has(targetKey),
          };
        },
      );
      const total = devices.length;
      const includedCount = devices.filter((d) => d.isIncluded).length;
      const isSingleDevice = total === 1;
      const singleDevice = isSingleDevice ? devices[0] : null;
      const deviceCountLabel = formatDeviceCount(total);
      const hostCountLabel =
        group.hostCount > 0 ? `on ${formatHostCount(group.hostCount)}` : '';

      return {
        key: group.key,
        diffChips: group.diffChips,
        devices,
        isSingleDevice,
        singleDevice,
        deviceCountLabel,
        hostCountLabel,
        ariaLabel: `Update ${singleDevice ? singleDevice.deviceId : deviceCountLabel}`,
        isExpanded: !isSingleDevice && expanded.has(group.key),
        allIncluded: includedCount === total,
        someIncluded: includedCount > 0 && includedCount < total,
        noneIncluded: includedCount === 0,
      };
    });
  });

  /** Quiet note shown below the grouped review table when some devices already match. */
  readonly alreadyMatchingNote = computed<string>(() => {
    const count = this.wizard.reviewSummary().alreadyMatchCount;
    if (count === 0) return '';
    const key = this.dimensionKey();
    const verb = count === 1 ? 'has' : 'have';
    const detail = this.isClearDimension()
      ? `${key} unset`
      : this.targetValues().length === 1
        ? 'this value'
        : 'these values';
    return `${formatSelectedDeviceCount(count)} already ${verb} ${detail}.`;
  });

  /** Quiet note shown below the grouped review table when some devices are read-only. */
  readonly readOnlyNote = computed<string>(() => {
    const count = this.readOnlyEntries().length;
    if (count === 0) return '';
    const verb = count === 1 ? 'is' : 'are';
    return `${formatSelectedDeviceCount(count)} ${verb} read-only and cannot be updated.`;
  });

  /** Informational message shown when willUpdateCount is 0 in the review step. */
  readonly nothingToUpdateMessage = computed<string>(() => {
    const key = this.dimensionKey();
    const singleVal = this.targetValues().length === 1;
    return formatNothingToUpdateMessage(
      this.wizard.reviewSummary(),
      this.isClearDimension()
        ? {
            singular: `already has ${key} unset`,
            plural: `already have ${key} unset`,
          }
        : {
            singular: `already has ${singleVal ? 'this' : 'these'} ${key} ${singleVal ? 'value' : 'values'}`,
            plural: `already have ${singleVal ? 'this' : 'these'} ${key} ${singleVal ? 'value' : 'values'}`,
          },
      `${key} value`,
    );
  });

  constructor() {
    effect(() => {
      // Focus the custom key input on Custom Step 1; leave Step 1 Values
      // unfocused on initial open so the floating autocomplete stays closed
      // until the operator clicks or tabs into the chip input.
      this.customKeyInputField()?.nativeElement.focus();
    });
    if (this.isCustom) {
      this.loadConfigurableDimensionKeys();
    } else {
      this.loadValuesStepData();
    }
  }

  /** Prevents input blur when clicking footer or inline chip buttons. */
  preventBlur(event: MouseEvent): void {
    event.preventDefault();
  }

  /** Toggles the selected-device ID chip drawer in the dialog subtitle. */
  toggleSelectedIds(): void {
    this.showSelectedIds.update((open) => !open);
  }

  /** Toggles expansion of a current-value group on Step 1. */
  toggleStep1GroupExpanded(groupKey: string): void {
    this.step1ExpandedGroupKeys.update((current) => {
      const next = new Set(current);
      if (next.has(groupKey)) {
        next.delete(groupKey);
      } else {
        next.add(groupKey);
      }
      return next;
    });
  }

  /** Switches Step 1 between Set values mode and Remove mode. */
  setActionMode(mode: 'set' | 'remove'): void {
    if (mode === 'remove') {
      if (this.allSelectedUnset()) return;
      if (!this.isClearDimension()) {
        this.commitInput();
      }
      this.isClearDimension.set(true);
      return;
    }
    this.isClearDimension.set(false);
  }

  /** Keeps the chip text input empty when picking a value-set option from mat-autocomplete. */
  readonly formatAutocompleteDisplay = (): string => '';

  /** Applies the selected value-set option from the floating mat-autocomplete menu. */
  onAutocompleteSelected(event: MatAutocompleteSelectedEvent): void {
    const vals = event.option.value as readonly string[] | null;
    if (!vals || vals.length === 0) return;
    this.useValueSet(vals);
    const input = this.chipInputField()?.nativeElement;
    if (input) {
      input.value = '';
    }
  }

  /** Jumps back to a completed step from the horizontal step bar. */
  jumpToStep(stepId: 'key' | 'values' | 'review'): void {
    if (stepId === 'key' && this.isCustom && this.wizard.phase() !== 'key') {
      this.goBackToKey();
      return;
    }
    if (stepId === 'values' && this.wizard.phase() === 'review') {
      this.goBackToValues();
    }
  }

  // ================= STEP 1: KEY SELECTION (CUSTOM ONLY) =================

  /** Loads configurable dimension keys and system dimension blocklist from backend. */
  loadConfigurableDimensionKeys(): void {
    this.keysTask.run(
      () =>
        this.configService.batchGetConfigurableDimensionKeys({
          devices: this.dialogData.devices,
          dimensionList: this.dimensionList,
        }),
      (res) => {
        this.candidateKeys.set(res.candidateKeys ?? []);
        this.systemDimensionNames.set(new Set(res.systemDimensionNames));
      },
    );
  }

  /** Normalizes custom dimension key as user types. Validation updates reactively. */
  onCustomKeyInput(val: string): void {
    this.customKey.set(
      (val || '')
        .trim()
        .toLowerCase()
        .replace(/^dim::/, ''),
    );
  }

  /** Selects an existing candidate key and immediately advances to the Values step. */
  pickAndAdvanceKey(key: string): void {
    this.onCustomKeyInput(key);
    this.goFromKeyToValues();
  }

  /** Advances from Key Step to Values Step, reusing state when returning to the same key. */
  goFromKeyToValues(): void {
    if (!this.canProceedFromKeyStep()) return;

    const nextKey = this.customKey();
    const compositeKey = `${this.dimensionList}::${nextKey}`;
    this.wizard.setPhase('values');
    if (this.loadedValuesKey() !== compositeKey) {
      this.dimensionKey.set(nextKey);
      this.loadValuesStepData();
    }
  }

  /** Returns back from Values Step to Key Step while committing valid pending input. */
  goBackToKey(): void {
    if (!this.isClearDimension()) {
      this.commitInput();
    }
    this.isClearDimension.set(false);
    this.wizard.setPhase('key');
  }

  // ================= STEP: CHOOSE ACTION =================

  /** Loads candidate value-set suggestions and selected devices' current values in parallel. */
  loadValuesStepData(): void {
    const key = this.dimensionKey();
    const compositeKey = `${this.dimensionList}::${key}`;
    this.loadedValuesKey.set(compositeKey);
    this.hasEditedValues.set(false);
    this.isClearDimension.set(false);
    this.targetValues.set([]);
    this.inputValue.set('');
    this.candidateValues.set([]);
    this.selectedCurrentEntries.set([]);
    this.step1ExpandedGroupKeys.set(new Set());

    this.valuesTask.run(
      () =>
        this.configService.getDimensionValueSuggestions({
          dimensionName: key,
          dimensionList: this.dimensionList,
        }),
      (suggestions) => {
        this.candidateValues.set(suggestions.candidateValues ?? []);
      },
    );

    this.currentValuesTask.run(
      () =>
        this.configService.batchGetDeviceDimensionConfigs({
          devices: this.dialogData.devices,
          dimensionName: key,
          dimensionList: this.dimensionList,
        }),
      (res) => {
        const entries = res.entries ?? [];
        this.selectedCurrentEntries.set(entries);
        const analysis = analyzeSelectedDimensionValues(
          entries,
          this.dialogData.devices.length,
        );
        if (analysis.sharedValues && !this.hasEditedValues()) {
          this.targetValues.set([...analysis.sharedValues]);
        }
      },
    );
  }

  /** Commits any valid uncommitted text in the input box into targetValues. Returns false if invalid. */
  commitInput(): boolean {
    const raw = this.inputValue();
    const tokens = extractDimensionTokens(raw);
    if (tokens.length === 0) {
      this.inputValue.set('');
      return true;
    }
    for (const token of tokens) {
      if (validateDimensionValue(token)) {
        return false;
      }
    }

    this.hasEditedValues.set(true);
    this.isClearDimension.set(false);
    this.targetValues.update((current) =>
      normalizeDimensionValues([...current, ...tokens]),
    );
    this.inputValue.set('');
    return true;
  }

  /** Tracks live edits in the chip input field. */
  onChipInputChange(val: string): void {
    this.hasEditedValues.set(true);
    this.isClearDimension.set(false);
    this.inputValue.set(val);
  }

  /** Handles keydown events in the chip input field. */
  onInputKeydown(event: KeyboardEvent): void {
    if (event.key === 'Enter') {
      if (this.autocompleteTrigger()?.activeOption) {
        return;
      }
      event.preventDefault();
      this.commitInput();
      return;
    }

    const input =
      event.target instanceof HTMLInputElement ? event.target : null;
    if (event.key === ',' || event.key === ';') {
      const value = input?.value ?? this.inputValue();
      const cursor = input?.selectionStart ?? value.length;
      if (hasClosedQuotes(value.slice(0, cursor))) {
        event.preventDefault();
        this.commitInput();
      }
      return;
    }

    const last = this.targetValues().at(-1);
    if (
      event.key === 'Backspace' &&
      last !== undefined &&
      input?.selectionStart === 0 &&
      input.selectionEnd === 0 &&
      !input.value
    ) {
      event.preventDefault();
      this.hasEditedValues.set(true);
      this.targetValues.update((current) => current.slice(0, -1));
      this.inputValue.set(last);
    }
  }

  /** Handles paste events to automatically tokenize pasted text. */
  onInputPaste(event: ClipboardEvent): void {
    event.preventDefault();
    const pasted = event.clipboardData?.getData('text') || '';
    this.hasEditedValues.set(true);
    this.inputValue.update((cur) => cur + pasted);
    this.commitInput();
  }

  /** Removes a chip at the specified index. */
  removeChip(index: number): void {
    this.hasEditedValues.set(true);
    this.targetValues.update((current) =>
      current.filter((_, i) => i !== index),
    );
  }

  /** Clears all currently entered value chips without entering dimension-removal mode. */
  clearChips(): void {
    this.hasEditedValues.set(true);
    this.isClearDimension.set(false);
    this.targetValues.set([]);
    this.inputValue.set('');
    this.chipInputField()?.nativeElement.focus();
  }

  /** Copies a distinct value set suggestion into targetValues. */
  useValueSet(values: readonly string[]): void {
    this.hasEditedValues.set(true);
    this.isClearDimension.set(false);
    this.targetValues.set([...values]);
    this.inputValue.set('');
    this.autocompleteTrigger()?.closePanel();
  }

  // ================= STEP TRANSITION: ADVANCE TO REVIEW =================

  /** Advances to Review step in either Set values or Remove mode. */
  goToReview(): void {
    if (this.isClearDimension()) {
      this.startRemoveReview();
      return;
    }
    if (!this.commitInput()) return;
    this.isClearDimension.set(false);
    if (!this.canProceedFromValuesStep()) return;
    this.loadReviewStep();
  }

  /** Advances to Review step in dimension-removal mode. */
  startRemoveReview(): void {
    if (this.allSelectedUnset()) return;
    this.isClearDimension.set(true);
    this.loadReviewStep();
  }

  /** Returns from Review step back to Choose action step, preserving Set/Remove selection. */
  goBackToValues(): void {
    this.wizard.setPhase('values');
  }

  private loadReviewStep(): void {
    const clearing = this.isClearDimension();
    const sig = `${this.dimensionList}::${this.dimensionKey()}::${
      clearing ? 'remove' : canonicalizeValueSet(this.targetValues())
    }`;
    if (this.lastReviewSignature() !== sig) {
      this.lastReviewSignature.set(sig);
      this.excludedDeviceKeys.set(new Set());
      this.expandedGroupKeys.set(new Set());
      this.showReadOnlyDetails.set(false);
    }

    this.wizard.loadReview(
      () =>
        this.configService.batchGetDeviceDimensionConfigs({
          devices: this.dialogData.devices,
          dimensionName: this.dimensionKey(),
          dimensionList: this.dimensionList,
          target: this.targetDimensionValues(),
        }),
      'Failed to check device dimension status',
    );
  }

  // ================= REVIEW SELECTION & EXPANSION =================

  /** Selects or deselects all writable devices in the grouped review table. */
  toggleAllReviewDevices(event: Event): void {
    const checked =
      event.target instanceof HTMLInputElement ? event.target.checked : false;
    if (checked) {
      this.excludedDeviceKeys.set(new Set());
      return;
    }
    this.excludedDeviceKeys.set(
      new Set(this.willUpdateEntries().map((e) => getDeviceTargetKey(e))),
    );
  }

  /** Selects or deselects all devices belonging to a single review value group. */
  toggleReviewGroup(groupKey: string, event: Event): void {
    const checked =
      event.target instanceof HTMLInputElement ? event.target.checked : false;
    const group = this.reviewGroups().find((g) => g.key === groupKey);
    if (!group) return;

    this.excludedDeviceKeys.update((current) => {
      const next = new Set(current);
      for (const dev of group.devices) {
        if (checked) {
          next.delete(dev.targetKey);
        } else {
          next.add(dev.targetKey);
        }
      }
      return next;
    });
  }

  /** Expands or collapses the per-device checklist for a review group. */
  toggleReviewGroupExpanded(groupKey: string): void {
    this.expandedGroupKeys.update((current) => {
      const next = new Set(current);
      if (next.has(groupKey)) {
        next.delete(groupKey);
      } else {
        next.add(groupKey);
      }
      return next;
    });
  }

  /** Selects or deselects an individual device inside an expanded review group. */
  toggleReviewDevice(targetKey: string, event: Event): void {
    const checked =
      event.target instanceof HTMLInputElement ? event.target.checked : false;
    this.excludedDeviceKeys.update((current) => {
      const next = new Set(current);
      if (checked) {
        next.delete(targetKey);
      } else {
        next.add(targetKey);
      }
      return next;
    });
  }

  /** Toggles visibility of the read-only device details disclosure. */
  toggleReadOnlyDetails(): void {
    this.showReadOnlyDetails.update((open) => !open);
  }

  // ================= APPLY & RESULT =================

  /** Applies the batch dimension update to the currently checked writable devices. */
  apply(): void {
    const targets = this.includedTargets();
    if (targets.length === 0) return;
    this.wizard.apply(
      (devices) =>
        this.configService.batchUpdateDeviceDimensionConfigs({
          devices,
          dimensionName: this.dimensionKey(),
          dimensionList: this.dimensionList,
          target: this.targetDimensionValues(),
        }),
      'Server error while applying dimension update',
      targets,
    );
  }
}
