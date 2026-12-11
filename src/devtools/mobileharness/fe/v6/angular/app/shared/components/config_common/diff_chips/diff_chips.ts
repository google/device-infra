/**
 * @fileoverview The values of a list before and after a change, as chips.
 */

import {
  ChangeDetectionStrategy,
  Component,
  computed,
  input,
} from '@angular/core';
import {MatChipsModule} from '@angular/material/chips';

/**
 * Chips for what a change does to a list of values: values that
 * stay are neutral, removed values are struck through, added values carry a
 * plus sign.
 */
@Component({
  selector: 'app-diff-chips',
  standalone: true,
  templateUrl: './diff_chips.ng.html',
  styleUrl: './diff_chips.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [MatChipsModule],
})
export class DiffChipsComponent {
  /** Values that the change keeps. */
  readonly kept = input<readonly string[]>([]);
  /** Values that the change removes. */
  readonly removed = input<readonly string[]>([]);
  /** Values that the change adds. */
  readonly added = input<readonly string[]>([]);

  readonly isEmpty = computed(
    () =>
      this.kept().length + this.removed().length + this.added().length === 0,
  );
}
