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
  signal,
} from '@angular/core';
import {MatButtonModule} from '@angular/material/button';
import {MatCheckboxModule} from '@angular/material/checkbox';
import {MatIconModule} from '@angular/material/icon';

import {
  DeviceTarget,
  DimensionList,
} from '../../../core/models/device_config_models';
import {DiffChipsComponent} from '../../../shared/components/config_common/diff_chips/diff_chips';
import {getValueDiff} from '../../../shared/components/config_common/diff_chips/diff_chips_utils';
import {formatPlural} from '../../../shared/components/config_common/dimension_form/dimension_form_utils';
import {ApplyStep} from './device_config_template_apply_utils';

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
    MatButtonModule,
    MatCheckboxModule,
    MatIconModule,
    DiffChipsComponent,
  ],
})
export class TemplateChangeStepComponent {
  readonly step = input.required<ApplyStep>();
  /**
   * Whether the step shows what the change does to the previous template
   * values; otherwise it shows the template values as they are.
   */
  readonly showsDiff = input(true);
  /** IDs of the devices selected to get the change. */
  readonly selectedDeviceIds = model.required<ReadonlySet<string>>();

  /** The groups whose devices are listed, by their index. */
  private readonly expandedGroups = signal<ReadonlySet<number>>(new Set());

  readonly name = computed(() => this.step().change.name);
  /** What the change does to the template values of the dimension. */
  readonly templateDiff = computed(() => {
    const {previousValues = [], values = []} = this.step().change;
    return getValueDiff(this.showsDiff() ? previousValues : values, values);
  });

  /** What the change means for tests, shown for a Required dimension. */
  readonly requiredCaution = computed(() => {
    const {name, dimensionList, values} = this.step().change;
    if (dimensionList !== DimensionList.DIMENSION_LIST_REQUIRED) return '';
    return values?.length
      ? `Tests must explicitly request matching ${name} values to use these devices.`
      : `Removing ${name} allows tests that don\u2019t specify ${name} to run on these devices.`;
  });

  /** The device groups with their selection. */
  readonly groups = computed(() => {
    const selected = this.selectedDeviceIds();
    const expanded = this.expandedGroups();
    return (this.step().drift.groups ?? []).map((group, index) => {
      const {
        devices = [],
        hostCount = 0,
        keptValues = [],
        removedValues = [],
        addedValues = [],
      } = group;
      const selectedCount = devices.filter((device) =>
        selected.has(device.deviceId),
      ).length;
      return {
        index,
        keptValues,
        removedValues,
        addedValues,
        countLabel: formatPlural(devices.length, 'device'),
        hostCountLabel: `on ${formatPlural(hostCount, 'host')}`,
        isSelected: selectedCount === devices.length,
        isPartlySelected: selectedCount > 0 && selectedCount < devices.length,
        isExpanded: expanded.has(index),
        devices: devices.map((device) => ({
          ...device,
          isSelected: selected.has(device.deviceId),
        })),
      };
    });
  });

  private readonly devices = computed(() =>
    (this.step().drift.groups ?? []).flatMap((group) => group.devices ?? []),
  );
  readonly selectedCount = computed(() => this.selectedDeviceIds().size);
  readonly isAllSelected = computed(
    () => this.selectedCount() === this.devices().length,
  );

  /** The devices that the change leaves out. */
  readonly skippedNote = computed(() => {
    const {alreadyMatchesCount = 0, readOnlyDevices = []} = this.step().drift;
    const readOnlyCount = readOnlyDevices.length;
    const notes: string[] = [];
    if (alreadyMatchesCount > 0) {
      notes.push(
        `${formatPlural(alreadyMatchesCount, 'device')} already ` +
          `${alreadyMatchesCount === 1 ? 'has' : 'have'} the template values.`,
      );
    }
    if (readOnlyCount > 0) {
      notes.push(
        `${formatPlural(readOnlyCount, 'device')} ` +
          `${readOnlyCount === 1 ? 'is' : 'are'} read-only for you.`,
      );
    }
    return notes.join(' ');
  });

  toggleAll(isSelected: boolean): void {
    this.select(this.devices(), isSelected);
  }

  /** Selects or deselects the given devices. */
  select(devices: readonly DeviceTarget[], isSelected: boolean): void {
    const selected = new Set(this.selectedDeviceIds());
    for (const {deviceId} of devices) {
      if (isSelected) {
        selected.add(deviceId);
      } else {
        selected.delete(deviceId);
      }
    }
    this.selectedDeviceIds.set(selected);
  }

  /** Shows or hides the devices of a group. */
  toggleExpanded(groupIndex: number): void {
    this.expandedGroups.update((expanded) => {
      const next = new Set(expanded);
      if (!next.delete(groupIndex)) {
        next.add(groupIndex);
      }
      return next;
    });
  }
}
