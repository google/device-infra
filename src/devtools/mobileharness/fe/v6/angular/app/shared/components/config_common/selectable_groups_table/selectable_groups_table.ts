/**
 * @fileoverview Table of groups of devices or hosts to select, with what a
 * change does to each group.
 */

import {NgTemplateOutlet} from '@angular/common';
import {
  ChangeDetectionStrategy,
  Component,
  computed,
  contentChild,
  input,
  linkedSignal,
  model,
  TemplateRef,
} from '@angular/core';
import {MatButtonModule} from '@angular/material/button';
import {MatCheckboxModule} from '@angular/material/checkbox';
import {MatIconModule} from '@angular/material/icon';
import {MatTableModule} from '@angular/material/table';

import {PluralPipe} from '../../../pipes/plural_pipe';

/** A device or host that can be selected. */
export interface SelectableTarget {
  /** Device ID or host name. */
  readonly id: string;
  /**
   * Identifies the device or host in the selection; its ID by default. Set
   * it when the ID alone may not be unique.
   */
  readonly key?: string;
  /** Host of a device. */
  readonly hostName?: string;
}

function getKey({key, id}: SelectableTarget): string {
  return key ?? id;
}

/** Devices or hosts that a change affects in the same way. */
export interface SelectableGroup {
  readonly targets: readonly SelectableTarget[];
  /** Number of hosts that the devices of the group are on. */
  readonly hostCount?: number;
}

/**
 * Lists groups of devices or hosts with a checkbox for all of them, one per
 * group and, once a group is opened, one per device or host. What the change
 * does to a group is rendered by the projected `#changesCell` template.
 */
@Component({
  selector: 'app-selectable-groups-table',
  standalone: true,
  templateUrl: './selectable_groups_table.ng.html',
  styleUrl: './selectable_groups_table.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [
    MatButtonModule,
    MatCheckboxModule,
    MatIconModule,
    MatTableModule,
    NgTemplateOutlet,
    PluralPipe,
  ],
})
export class SelectableGroupsTableComponent<TGroup extends SelectableGroup> {
  /** The groups, in the order to list them. */
  readonly groups = input.required<readonly TGroup[]>();
  /** Keys of the selected devices or hosts. */
  readonly selectedKeys = model.required<ReadonlySet<string>>();
  /** What is selected, in the singular, for the counts ("3 devices"). */
  readonly noun = input<'device' | 'host'>('device');
  /** Header of the column of devices or hosts. */
  readonly targetsHeader = input('Devices');
  /** Header of the column that the `#changesCell` template renders. */
  readonly changesHeader = input.required<string>();
  /** Accessible name of the table. */
  readonly ariaLabel = input('Devices to update');

  /** Renders what the change does to a group. */
  readonly changesCell =
    contentChild.required<TemplateRef<{$implicit: TGroup}>>('changesCell');

  /** Columns of the row of a group. */
  readonly columns: readonly string[] = ['select', 'targets', 'changes'];
  /** The only column of the row that lists the devices or hosts of a group. */
  readonly groupTargetsColumns: readonly string[] = ['groupTargets'];

  /**
   * The groups whose devices or hosts are listed, by their index; none once
   * the groups change.
   */
  readonly expandedGroups = linkedSignal<
    readonly TGroup[],
    ReadonlySet<number>
  >({
    source: this.groups,
    computation: () => new Set<number>(),
  });

  /** Per group, how many of its devices or hosts are selected. */
  readonly selectedCounts = computed(() => {
    const selected = this.selectedKeys();
    return this.groups().map(
      (group) =>
        group.targets.filter((target) => selected.has(getKey(target))).length,
    );
  });

  private readonly targets = computed(() =>
    this.groups().flatMap((group) => group.targets),
  );
  /**
   * How many of the listed devices or hosts are selected. Selected keys that
   * are not listed do not count.
   */
  readonly selectedCount = computed(() =>
    this.selectedCounts().reduce((sum, count) => sum + count, 0),
  );
  /** Whether there are devices or hosts and all of them are selected. */
  readonly isAllSelected = computed(() => {
    const targetCount = this.targets().length;
    return targetCount > 0 && this.selectedCount() === targetCount;
  });

  isSelected(target: SelectableTarget): boolean {
    return this.selectedKeys().has(getKey(target));
  }

  toggleAll(isSelected: boolean): void {
    this.select(this.targets(), isSelected);
  }

  /** Selects or deselects the given devices or hosts. */
  select(targets: readonly SelectableTarget[], isSelected: boolean): void {
    const selected = new Set(this.selectedKeys());
    for (const target of targets) {
      if (isSelected) {
        selected.add(getKey(target));
      } else {
        selected.delete(getKey(target));
      }
    }
    this.selectedKeys.set(selected);
  }

  /** Shows or hides the devices or hosts of a group. */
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
