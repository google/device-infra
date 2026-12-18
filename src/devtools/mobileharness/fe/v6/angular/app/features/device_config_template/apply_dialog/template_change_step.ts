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
    MatButtonModule,
    MatCheckboxModule,
    MatIconModule,
    DiffChipsComponent,
    PluralPipe,
  ],
})
export class TemplateChangeStepComponent {
  readonly step = input.required<ApplyStep>();
  /** IDs of the devices selected to get the change. */
  readonly selectedDeviceKeys = model.required<ReadonlySet<string>>();

  /** The groups whose devices are listed, by their index. */
  readonly expandedGroups = signal<ReadonlySet<number>>(new Set());

  /** The differing devices of the dimension, as the backend returns them. */
  readonly drift = computed(() => this.step().drift);
  /** Whether tests must request the dimension to use a device. */
  readonly isRequired = computed(
    () => this.drift().dimensionList === DimensionList.DIMENSION_LIST_REQUIRED,
  );

  /** The groups of devices that differ, as the backend returns them. */
  readonly groups = computed(() => this.drift().groups ?? []);

  /** Per group, how many of its devices are selected. */
  readonly selectedCounts = computed(() => {
    const selected = this.selectedDeviceKeys();
    return this.groups().map(
      (group) =>
        (group.devices ?? []).filter((device) =>
          selected.has(getDeviceKey(device)),
        ).length,
    );
  });

  private readonly devices = computed(() =>
    this.groups().flatMap((group) => group.devices ?? []),
  );
  readonly selectedCount = computed(() => this.selectedDeviceKeys().size);
  readonly isAllSelected = computed(
    () => this.selectedCount() === this.devices().length,
  );

  isSelected(device: DeviceTarget): boolean {
    return this.selectedDeviceKeys().has(getDeviceKey(device));
  }

  toggleAll(isSelected: boolean): void {
    this.select(this.devices(), isSelected);
  }

  /** Selects or deselects the given devices. */
  select(devices: readonly DeviceTarget[], isSelected: boolean): void {
    const selected = new Set(this.selectedDeviceKeys());
    for (const device of devices) {
      if (isSelected) {
        selected.add(getDeviceKey(device));
      } else {
        selected.delete(getDeviceKey(device));
      }
    }
    this.selectedDeviceKeys.set(selected);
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
