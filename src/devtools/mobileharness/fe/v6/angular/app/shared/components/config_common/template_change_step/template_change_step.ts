/**
 * @fileoverview One setting or dimension change and the differing devices to
 * apply it to, shared by the ATS template apply dialog and 1P host defaults.
 */

import {
  ChangeDetectionStrategy,
  Component,
  computed,
  input,
  model,
} from '@angular/core';
import {MatIconModule} from '@angular/material/icon';

import {
  ConfigBlockedGroup,
  DimensionList,
} from '../../../../core/models/device_config_models';
import {PluralPipe} from '../../../pipes/plural_pipe';
import {
  ConfigBlockedTargetsComponent,
  countBlockedTargets,
} from '../blocked_targets/blocked_targets';
import {formatCount, formatCountedNoun} from '../config_format_utils';
import {DiffChipsComponent} from '../diff_chips/diff_chips';
import {DimensionTargetSummaryComponent} from '../dimension_target_summary/dimension_target_summary';
import {SelectableGroupsTableComponent} from '../selectable_groups_table/selectable_groups_table';
import {
  getTargets,
  SelectableGroup,
} from '../selectable_groups_table/selectable_groups_table_utils';

/** Value diff shown for a changed setting or one group of differing devices. */
export interface TemplateChangeStepDiff {
  readonly keptValues?: readonly string[];
  readonly removedValues?: readonly string[];
  readonly addedValues?: readonly string[];
}

/** One group of differing devices with its value diff and optional cautions. */
export interface TemplateChangeStepGroup
  extends SelectableGroup,
    TemplateChangeStepDiff {}

/** Drift details for one setting or dimension. */
export interface TemplateChangeStepDrift {
  readonly name: string;
  readonly dimensionList?: DimensionList;
  readonly templateValues?: readonly string[];
  readonly groups?: readonly TemplateChangeStepGroup[];
  readonly alreadyMatchesCount?: number;
}

/** One setting or dimension with its differing devices and optional change. */
export interface TemplateChangeStep {
  readonly drift: TemplateChangeStepDrift;
  readonly change?: TemplateChangeStepDiff;
}

/**
 * Shows the target value or change of one setting or dimension and lets the
 * user select the differing devices to update, grouped by their current values.
 */
@Component({
  selector: 'app-template-change-step',
  templateUrl: './template_change_step.ng.html',
  styleUrl: './template_change_step.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [
    ConfigBlockedTargetsComponent,
    DiffChipsComponent,
    DimensionTargetSummaryComponent,
    MatIconModule,
    PluralPipe,
    SelectableGroupsTableComponent,
  ],
})
export class TemplateChangeStepComponent {
  readonly step = input.required<TemplateChangeStep>();
  /** Keys of the devices selected to get the change. */
  readonly selectedDeviceKeys = model.required<ReadonlySet<string>>();
  /** Optional heading overriding "Template change" / "Template value". */
  readonly summaryHeading = input('');
  /** Whether to show section headings and the grouped-by line. */
  readonly showHeadings = input(true);
  /** Optional sentence overriding "Devices are grouped by their current ...". */
  readonly groupedByText = input('');
  /** Optional header overriding "Changes to current <name>". */
  readonly changesHeader = input('');
  /** Optional note overriding the empty-selection sentence. */
  readonly emptySelectionText = input('');
  /**
   * Optional override for the already-matches note. `null` keeps the default
   * ATS sentence; `''` hides it.
   */
  readonly alreadyMatchesText = input<string | null>(null);
  /** Whether to show a polite "N of M devices selected." line when selected. */
  readonly showSelectionCount = input(false);
  /** Optional secondary label shown under the setting name in the summary. */
  readonly itemHint = input('');
  /** Optional singular noun passed to `DiffChipsComponent` in table rows. */
  readonly keptWord = input('');
  /** Optional per-kind chip cap passed to `DiffChipsComponent`. */
  readonly maxChipsPerKind = input<number | null>(null);
  /** Whether to clamp long chip values to two lines. */
  readonly clampChips = input(false);
  /** Optional initial group count before paging the selection table. */
  readonly pageSize = input<number | null>(null);
  /** Whether the selection table header sticks while scrolling. */
  readonly stickyHeader = input(false);
  /** Whether to apply 1P stable layout options to the selection table. */
  readonly stableLayout = input(false);
  /** Optional devices that cannot be updated for this setting. */
  readonly blockedGroups = input<readonly ConfigBlockedGroup[]>([]);
  /** Optional heading overriding the default blocked-targets heading. */
  readonly blockedHeading = input('');

  /** The differing devices of the setting, as the backend returns them. */
  readonly drift = computed(() => this.step().drift);
  /** Whether tests must request the dimension to use a device. */
  readonly isRequired = computed(
    () => this.drift().dimensionList === DimensionList.DIMENSION_LIST_REQUIRED,
  );

  protected readonly useCustomSummary = computed(
    () =>
      this.itemHint() !== '' ||
      this.maxChipsPerKind() !== null ||
      this.clampChips(),
  );

  protected readonly summaryKept = computed(() => {
    const change = this.step().change;
    return change
      ? (change.keptValues ?? [])
      : (this.drift().templateValues ?? []);
  });
  protected readonly summaryRemoved = computed(
    () => this.step().change?.removedValues ?? [],
  );
  protected readonly summaryAdded = computed(
    () => this.step().change?.addedValues ?? [],
  );

  protected readonly requiredCaution = computed(() => {
    if (!this.isRequired()) return '';
    const name = this.drift().name;
    const isGone =
      (this.drift().templateValues?.length ?? 0) === 0 &&
      this.summaryKept().length === 0 &&
      this.summaryAdded().length === 0;
    return isGone
      ? `Removing ${name} allows tests that don\u2019t specify ${name} ` +
          'to run on these devices.'
      : `Tests must explicitly request matching ${name} values ` +
          'to use these devices.';
  });

  protected readonly resolvedSummaryHeading = computed(
    () =>
      this.summaryHeading() ||
      (this.step().change ? 'Template change' : 'Template value'),
  );

  protected readonly resolvedGroupedByText = computed(
    () =>
      this.groupedByText() ||
      `Devices are grouped by their current ${this.drift().name} values.`,
  );

  protected readonly resolvedChangesHeader = computed(
    () => this.changesHeader() || `Changes to current ${this.drift().name}`,
  );

  protected readonly resolvedEmptySelectionText = computed(
    () =>
      this.emptySelectionText() ||
      `No devices are selected, so existing devices keep their current ` +
        `${this.drift().name}.`,
  );

  protected readonly totalDeviceCount = computed(() =>
    (this.drift().groups ?? []).reduce(
      (sum, group) => sum + getTargets(group).length,
      0,
    ),
  );

  protected readonly blockedCount = computed(() =>
    countBlockedTargets(this.blockedGroups()),
  );

  protected readonly showSelectionSection = computed(
    () => this.totalDeviceCount() > 0 || this.blockedCount() === 0,
  );

  protected readonly selectionCountText = computed(() => {
    const selected = this.selectedDeviceKeys().size;
    if (selected === 0) return this.resolvedEmptySelectionText();
    const total = formatCountedNoun(this.totalDeviceCount(), 'device');
    return `${formatCount(selected)} of ${total} selected.`;
  });

  protected readonly resolvedBlockedHeading = computed(() => {
    const custom = this.blockedHeading();
    if (custom) return custom;
    const blocked = this.blockedCount();
    const total = formatCountedNoun(
      this.totalDeviceCount() + blocked,
      'device',
    );
    return `${formatCount(blocked)} of ${total} can\u2019t be updated`;
  });
}
