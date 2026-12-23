/**
 * @fileoverview Models of the table of the selected devices or hosts grouped
 * by what they currently have.
 */

import {SelectableTarget} from '../selectable_groups_table/selectable_groups_table_utils';

/** Selected devices or hosts that currently have the same value. */
export interface CurrentGroup {
  readonly targets: readonly SelectableTarget[];
  /** Number of hosts that the devices of the group are on. */
  readonly hostCount?: number;
  /** Whether the devices or hosts have no value. */
  readonly isUnset: boolean;
  /** Whether the value of the group is the one being set. */
  readonly isActive: boolean;
  /** Names the value for assistive technology, e.g. in "Use lab-a". */
  readonly label: string;
}
