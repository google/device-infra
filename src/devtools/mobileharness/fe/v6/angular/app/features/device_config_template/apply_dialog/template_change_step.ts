/**
 * @fileoverview One step of the Apply template changes dialog: the change of
 * one dimension and the devices to apply it to.
 */

import {
  ChangeDetectionStrategy,
  Component,
  computed,
  input,
  model,
} from '@angular/core';

import {DimensionList} from '../../../core/models/device_config_models';
import {DiffChipsComponent} from '../../../shared/components/config_common/diff_chips/diff_chips';
import {DimensionTargetSummaryComponent} from '../../../shared/components/config_common/dimension_target_summary/dimension_target_summary';
import {SelectableGroupsTableComponent} from '../../../shared/components/config_common/selectable_groups_table/selectable_groups_table';
import {PluralPipe} from '../../../shared/pipes/plural_pipe';
import {ApplyStep, getDeviceKey} from './device_config_template_apply_utils';

/**
 * Shows the template change of one dimension and lets the user select the
 * devices to update, grouped by their current values of the dimension.
 */
@Component({
  selector: 'app-template-change-step',
  standalone: true,
  templateUrl: './template_change_step.ng.html',
  styleUrl: './template_change_step.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [
    DiffChipsComponent,
    DimensionTargetSummaryComponent,
    PluralPipe,
    SelectableGroupsTableComponent,
  ],
})
export class TemplateChangeStepComponent {
  readonly step = input.required<ApplyStep>();
  /** Keys of the devices selected to get the change. */
  readonly selectedDeviceKeys = model.required<ReadonlySet<string>>();

  /** The differing devices of the dimension, as the backend returns them. */
  readonly drift = computed(() => this.step().drift);
  /** Whether tests must request the dimension to use a device. */
  readonly isRequired = computed(
    () => this.drift().dimensionList === DimensionList.DIMENSION_LIST_REQUIRED,
  );

  /**
   * The groups of devices that differ, as the backend returns them, with
   * their devices as the selectable entries of the table.
   */
  readonly groups = computed(() =>
    (this.drift().groups ?? []).map((group) => ({
      ...group,
      targets: (group.devices ?? []).map((device) => ({
        key: getDeviceKey(device),
        id: device.deviceId,
        hostName: device.hostName,
      })),
    })),
  );
}
