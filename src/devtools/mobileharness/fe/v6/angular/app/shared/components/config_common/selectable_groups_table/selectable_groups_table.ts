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
  SelectableGroup,
} from './selectable_groups_table_utils';

/**
 * Lists groups of devices or hosts with a checkbox for all of them, one per
 * group and, once a group is opened, one per device or host. What the change
 * does to a group is rendered by the projected `#changesCell` template.
 */
@Component({
  selector: 'app-selectable-groups-table',
  templateUrl: './selectable_groups_table.ng.html',
  styleUrl: './selectable_groups_table.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [
    ConfigListPagerComponent,
    MatButtonModule,
    MatCheckboxModule,
    MatIconModule,
    MatTableModule,
    NgTemplateOutlet,
    PluralPipe,
  ],
  host: {
    '[class.sgt-sticky]': 'stickyHeader()',
    '[class.sgt-stable]': 'stableLayout()',
  },
})
export class SelectableGroupsTableComponent<TGroup extends SelectableGroup> {
  /** The groups, in the order to list them. */
  readonly groups = input.required<readonly TGroup[]>();
  /** Keys of the selected devices or hosts. */
  readonly selectedKeys = model.required<ReadonlySet<string>>();
  /** What is selected: it words the counts, a header and the table name. */
  readonly noun = input<'device' | 'host'>('device');
  /** Header of the column that the `#changesCell` template renders. */
  readonly changesHeader = input.required<string>();
  /** Optional initial group count before paging with Show N more. */
  readonly pageSize = input<number | null>(null);
  /** Whether the header row sticks inside a scrolling ancestor. */
  readonly stickyHeader = input(false);
  /**
   * Whether to apply 1P column widths, wrapping subtitles, and single-host
   * labels.
   */
  readonly stableLayout = input(false);

  /** Renders what the change does to a group. */
  readonly changesCell =
    contentChild.required<TemplateRef<{$implicit: TGroup}>>('changesCell');

  protected readonly getTargets = getTargets;
  protected readonly getTargetId = getTargetId;
  protected readonly getTargetHost = getTargetHost;
  /** What identifies a device or host in the selection. */
  protected readonly getTargetKey = getTargetKey;

  protected getTargetAriaLabel(target: string | {deviceId: string; hostName?: string}): string {
    const id = getTargetId(target);
    const host = getTargetHost(target);
    return host ? `Update ${id} on ${host}` : `Update ${id}`;
  }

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

  /** Per group, the host subtitle rendered in stable layout mode. */
  protected readonly hostSubtitles = computed(() =>
    this.noun() === 'device' && this.stableLayout()
      ? this.groups().map((group) =>
          getGroupHostSubtitle(group, getTargets(group)),
        )
      : [],
  );

  private readonly pageSource = computed(() => ({
    groups: this.groups(),
    first: this.pageSize(),
  }));

  protected readonly visibleCount = linkedSignal<
    {readonly groups: readonly TGroup[]; readonly first: number | null},
    number
  >({
    source: this.pageSource,
    computation: ({groups, first}) =>
      first === null ? groups.length : initialPageCount(groups.length, first),
  });

  /** Prefix of `groups` currently rendered; selection still covers all groups. */
  protected readonly visibleGroups = computed(() =>
    this.pageSize() === null
      ? this.groups()
      : this.groups().slice(0, this.visibleCount()),
  );

  /** Per group, what identifies each of its devices or hosts in the selection. */
  readonly targetKeys = computed(() =>
    this.groups().map((group) => getTargets(group).map(getTargetKey)),
  );

  /** Per group, how many of its devices or hosts are selected. */
  readonly selectedCounts = computed(() => {
    const selected = this.selectedKeys();
    return this.targetKeys().map(
      (keys) => keys.filter((key) => selected.has(key)).length,
    );
  });

  private readonly allKeys = computed(() => this.targetKeys().flat());
  /**
   * How many of the listed devices or hosts are selected. Selected keys that
   * are not listed do not count.
   */
  readonly selectedCount = computed(() =>
    this.selectedCounts().reduce((sum, count) => sum + count, 0),
  );
  /** Whether there are devices or hosts and all of them are selected. */
  readonly isAllSelected = computed(() => {
    const targetCount = this.allKeys().length;
    return targetCount > 0 && this.selectedCount() === targetCount;
  });

  toggleAll(isSelected: boolean): void {
    this.select(this.allKeys(), isSelected);
  }

  /** Selects or deselects the given devices or hosts. */
  select(keys: readonly string[], isSelected: boolean): void {
    const selected = new Set(this.selectedKeys());
    for (const key of keys) {
      if (isSelected) {
        selected.add(key);
      } else {
        selected.delete(key);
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
