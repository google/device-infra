/**
 * @fileoverview Models of the table of the selected devices or hosts grouped
 * by what they currently have.
 */

import {SelectableGroup} from '../selectable_groups_table/selectable_groups_table_utils';

/** Selected devices or hosts that currently have the same value. */
export interface CurrentGroup extends SelectableGroup {
  /** Whether the devices or hosts have no value. */
  readonly isUnset: boolean;
  /** Whether the value of the group is the one being set. */
  readonly isActive: boolean;
  /** Names the value for assistive technology, e.g. in "Use lab-a". */
  readonly label: string;
  /** Whether to hide the Use action and render the row as non-interactive. */
  readonly hideUse?: boolean;
}
