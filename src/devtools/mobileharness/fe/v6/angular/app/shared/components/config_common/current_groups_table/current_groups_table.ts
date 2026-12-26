/**
 * @fileoverview Table of the selected devices or hosts grouped by what they
 * currently have, in the Choose action step of a bulk config wizard.
 */

import {NgTemplateOutlet} from '@angular/common';
import {
  ChangeDetectionStrategy,
  Component,
  computed,
  contentChild,
  input,
  output,
  signal,
  TemplateRef,
} from '@angular/core';
import {MatIconModule} from '@angular/material/icon';
import {MatTableModule} from '@angular/material/table';

import {PluralPipe} from '../../../pipes/plural_pipe';
import {
  getTargetHost,
  getTargetId,
  getTargetKey,
  getTargets,
} from '../selectable_groups_table/selectable_groups_table_utils';

import {CurrentGroup} from './current_groups_table_models';

/**
 * Lists the groups, one per row: the devices or hosts of the group, which
 * open in a row of their own, and its current value, rendered by the
 * `#valueCell` template of the caller. Unless the table is read-only, the
 * value of a group is a button that reports the group through `used`, so that
 * the caller sets that value for all the selected devices or hosts.
 */
@Component({
  selector: 'app-config-current-groups-table',
  templateUrl: './current_groups_table.ng.html',
  styleUrl: './current_groups_table.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [MatIconModule, MatTableModule, NgTemplateOutlet, PluralPipe],
})
export class ConfigCurrentGroupsTableComponent<TGroup extends CurrentGroup> {
  /** The groups, in the order to show them. */
  readonly groups = input.required<readonly TGroup[]>();
  /** What the groups hold. */
  readonly noun = input<'device' | 'host'>('device');
  /** Header of the column of the current values, also names the table. */
  readonly valueHeader = input.required<string>();
  /** Shown for a group without a value. */
  readonly unsetText = input('Not set');
  /** Whether the values are shown without the Use action. */
  readonly isReadOnly = input(false);

  /** Emits the group whose value the user wants to use. */
  readonly used = output<TGroup>();

  /** Renders the current value of a group. */
  readonly valueCell =
    contentChild.required<TemplateRef<{$implicit: TGroup}>>('valueCell');

  protected readonly getTargetId = getTargetId;
  protected readonly getTargetHost = getTargetHost;

  /** Columns of a group. */
  readonly columns: readonly string[] = ['targets', 'value'];
  /** The only column of the row that lists the devices or hosts of a group. */
  readonly groupTargetsColumns: readonly string[] = ['groupTargets'];

  /** The opened groups, each by the key of its first device or host. */
  private readonly expandedGroups = signal<ReadonlySet<string>>(new Set());

  /** The groups with whether their devices or hosts are listed. */
  readonly rows = computed(() => {
    const expanded = this.expandedGroups();
    return this.groups().map((group) => ({
      group,
      targets: getTargets(group),
      isExpanded: expanded.has(getGroupKey(group)),
    }));
  });

  /** Preserve focus when expansion or editing rebuilds the row wrappers. */
  readonly trackGroup = (index: number, row: {group: TGroup}) =>
    getGroupKey(row.group) || index;

  /** Lists or hides the devices or hosts of the group. */
  toggle(group: TGroup): void {
    const key = getGroupKey(group);
    this.expandedGroups.update((current) => {
      const next = new Set(current);
      if (!next.delete(key)) next.add(key);
      return next;
    });
  }
}

/** Identifies a group by its first device or host, which is in no other group. */
function getGroupKey(group: CurrentGroup): string {
  const first = getTargets(group)[0];
  return first === undefined ? '' : getTargetKey(first);
}
