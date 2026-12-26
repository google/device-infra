/**
 * @fileoverview The dimension that a change targets: its key, what happens to
 * its values and, for a Required dimension, what that means for tests.
 */

import {
  ChangeDetectionStrategy,
  Component,
  computed,
  input,
} from '@angular/core';
import {MatIconModule} from '@angular/material/icon';

import {DiffChipsComponent} from '../diff_chips/diff_chips';

/**
 * Shows the key of a dimension with the values a change keeps, removes and
 * adds. A Required dimension is labelled and carries a caution about the
 * tests that can use the devices afterwards.
 */
@Component({
  selector: 'app-dimension-target-summary',
  templateUrl: './dimension_target_summary.ng.html',
  styleUrl: './dimension_target_summary.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [DiffChipsComponent, MatIconModule],
})
export class DimensionTargetSummaryComponent {
  /** Dimension key. */
  readonly name = input.required<string>();
  /** Whether tests must request the dimension to use a device. */
  readonly isRequired = input(false);
  /** Values that the change keeps. */
  readonly kept = input<readonly string[]>([]);
  /** Values that the change removes. */
  readonly removed = input<readonly string[]>([]);
  /** Values that the change adds. */
  readonly added = input<readonly string[]>([]);

  /** Shown instead of the values, e.g. "Not set (removed)"; empty to show the values. */
  readonly unsetText = input('');

  /** Whether the change leaves the dimension without values. */
  readonly isRemoval = computed(
    () => this.kept().length === 0 && this.added().length === 0,
  );
}
