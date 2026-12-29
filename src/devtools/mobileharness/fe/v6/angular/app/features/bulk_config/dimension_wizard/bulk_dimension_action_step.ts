/**
 * @fileoverview "Choose action" step of the bulk dimension wizard: set values for the dimension (chips, autocomplete, current values) or remove it.
 */

import {NgTemplateOutlet} from '@angular/common';
import {
  ChangeDetectionStrategy,
  Component,
  computed,
  input,
  model,
  viewChild,
} from '@angular/core';
import {MatIconModule} from '@angular/material/icon';
import {MatRadioModule} from '@angular/material/radio';
import {MatTooltipModule} from '@angular/material/tooltip';

import {
  DimensionValueSuggestion,
  GetBatchConfigDimensionStateResponse,
} from '../../../core/models/device_config_models';
import {
  formatCount,
  formatCountedNoun,
} from '../../../shared/components/config_common/config_format_utils';
import {ConfigCurrentGroupsTableComponent} from '../../../shared/components/config_common/current_groups_table/current_groups_table';
import {formatDimensionValues} from '../../../shared/components/config_common/dimension_form/dimension_form_utils';
import {DimensionValuesInputComponent} from '../../../shared/components/config_common/dimension_form/dimension_values_input';
import {PluralPipe} from '../../../shared/pipes/plural_pipe';
import {BulkPanelStatus, PanelStatus} from '../common/bulk_panel_status';
import {BulkConfigActionMode} from '../models/bulk_config_models';

import {isSameValueSet} from './dimension_values';

/**
 * Presentational "Choose action" step of the bulk dimension wizard. The
 * two-way bindings (`actionMode`, `values`, `typedText`) let the wizard dialog
 * own what the user entered while Review is on screen.
 */
@Component({
  selector: 'app-bulk-dimension-action-step',
  templateUrl: './bulk_dimension_action_step.ng.html',
  styleUrl: './bulk_dimension_action_step.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
  host: {'[class.bd-1p]': 'internalV2()'},
  imports: [
    BulkPanelStatus,
    ConfigCurrentGroupsTableComponent,
    DimensionValuesInputComponent,
    MatIconModule,
    MatRadioModule,
    MatTooltipModule,
    NgTemplateOutlet,
    PluralPipe,
  ],
})
export class BulkDimensionActionStep {
  /** Selected action ('set' or 'remove'). */
  readonly actionMode = model.required<BulkConfigActionMode>();
  /** The values to set, as chips. */
  readonly values = model.required<readonly string[]>();
  /** Text typed after the chips that is not a value yet. */
  readonly typedText = model.required<string>();

  /** Name of the dimension. */
  readonly name = input.required<string>();
  /** Groups and suggestions in the order supplied by the backend. */
  readonly dimensionState =
    input.required<GetBatchConfigDimensionStateResponse>();
  /** Loading, error and retry of the current values of the selected devices. */
  readonly currentStatus = input.required<PanelStatus>();
  /** Whether every selected device already has the values to set. */
  readonly allMatchTarget = input.required<boolean>();
  /** Whether the dimension can be removed from at least one selected device. */
  readonly canRemove = input.required<boolean>();
  /** The typed value that the values input refused; owned by the wizard dialog. */
  readonly rejectedValue = model('');
  protected readonly valuesInput = viewChild(DimensionValuesInputComponent);

  /** Whether the user has edited the initially loaded values. */
  readonly hasEditedValues = input.required<boolean>();
  /** Whether to apply 1P configuration v2 layout, paging, and wording. */
  readonly internalV2 = input(false);
  /** Total number of selected devices, including blocked ones. */
  readonly selectedCount = input(0);

  private readonly updatableCount = computed(() =>
    (this.dimensionState().groups ?? []).reduce(
      (sum, group) => sum + (group.devices?.length ?? 0),
      0,
    ),
  );

  protected readonly hasBlockedDevices = computed(
    () =>
      this.internalV2() &&
      this.selectedCount() > 0 &&
      this.updatableCount() < this.selectedCount(),
  );

  protected readonly currentHeading = computed(() =>
    this.hasBlockedDevices()
      ? `Current values on ${formatCount(this.updatableCount())} of ${formatCountedNoun(this.selectedCount(), 'selected device')}`
      : 'Current values on selected devices',
  );

  /** Device identities and labels do not change when the user edits chips. */
  private readonly tableGroups = computed(() =>
    (this.dimensionState().groups ?? []).map((group) => {
      const values = group.values ?? [];
      return {
        devices: group.devices,
        hostCount: group.hostCount,
        values,
        matchesTemplate: group.matchesTemplate,
        label: formatDimensionValues(values),
        isUnset: values.length === 0,
      };
    }),
  );

  protected readonly currentRows = computed(() => {
    const target = this.values();
    return this.tableGroups().map((group) => ({
      ...group,
      isActive: !group.isUnset && isSameValueSet(group.values, target),
    }));
  });

  /**
   * A suggestion replaces the whole set. Do not offer it after an edit
   * unless the user starts a search or clears the chips.
   */
  protected readonly suggestions = computed(() => {
    const query = this.typedText().trim().toLowerCase();
    if (!query && this.values().length > 0 && this.hasEditedValues()) {
      return {template: undefined, others: []};
    }
    const {templateSuggestion, otherValueSuggestions: others = []} =
      this.dimensionState();
    const template = this.internalV2() ? undefined : templateSuggestion;
    if (!query) return {template, others};

    const matches = (option: DimensionValueSuggestion) =>
      formatDimensionValues(option.values ?? [])
        .toLowerCase()
        .includes(query);
    return {
      template: template && matches(template) ? template : undefined,
      others: others.filter(matches),
    };
  });
}
