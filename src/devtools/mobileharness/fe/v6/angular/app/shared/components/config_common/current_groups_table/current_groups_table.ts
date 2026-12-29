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
  linkedSignal,
  output,
  signal,
  TemplateRef,
} from '@angular/core';
import {MatIconModule} from '@angular/material/icon';
import {MatTableModule} from '@angular/material/table';

import {PluralPipe} from '../../../pipes/plural_pipe';
import {
  ConfigListPagerComponent,
  initialPageCount,
} from '../list_pager/list_pager';
import {
  getGroupHostSubtitle,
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
  imports: [
    ConfigListPagerComponent,
    MatIconModule,
    MatTableModule,
    NgTemplateOutlet,
    PluralPipe,
  ],
  host: {
    '[class.cgt-sticky]': 'stickyHeader()',
    '[class.cgt-stable]': 'stableLayout()',
  },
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
  /** Optional initial group count before paging with Show N more. */
  readonly pageSize = input<number | null>(null);
  /** Whether the header row sticks inside a scrolling ancestor. */
  readonly stickyHeader = input(false);
  /**
   * Whether to apply 1P column widths, a fixed 48px Use slot, and wrapping
   * target rows.
   */
  readonly stableLayout = input(false);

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
    const useStableSub = this.stableLayout() && this.noun() === 'device';
    return this.groups().map((group) => {
      const targets = getTargets(group);
      return {
        group,
        targets,
        isExpanded: expanded.has(getGroupKey(group)),
        hostSubtitle: useStableSub
          ? getGroupHostSubtitle(group, targets)
          : null,
      };
    });
  });

  private readonly pageSource = computed(
    () => ({
      keys: this.groups().map(getGroupKey),
      first: this.pageSize(),
    }),
    {
      equal: (a, b) =>
        a.first === b.first &&
        a.keys.length === b.keys.length &&
        a.keys.every((key, i) => key === b.keys[i]),
    },
  );

  protected readonly visibleCount = linkedSignal<
    {readonly keys: readonly string[]; readonly first: number | null},
    number
  >({
    source: this.pageSource,
    computation: ({keys, first}) =>
      first === null ? keys.length : initialPageCount(keys.length, first),
  });

  protected readonly visibleRows = computed(() =>
    this.pageSize() === null
      ? this.rows()
      : this.rows().slice(0, this.visibleCount()),
  );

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
