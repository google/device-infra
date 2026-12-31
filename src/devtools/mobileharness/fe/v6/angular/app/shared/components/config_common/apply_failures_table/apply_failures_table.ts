/**
 * @fileoverview Table of the devices or hosts that a change could not be
 * applied to, with the reason.
 */

import {
  ChangeDetectionStrategy,
  Component,
  computed,
  input,
} from '@angular/core';
import {MatTableModule} from '@angular/material/table';

import {ApplyFailure} from './apply_failures_table_models';

/** Lists the devices or hosts that could not be updated and why. */
@Component({
  selector: 'app-apply-failures-table',
  templateUrl: './apply_failures_table.ng.html',
  styleUrl: './apply_failures_table.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [MatTableModule],
  host: {
    '[class.aft-with-dimension]': 'showsDimension()',
    '[class.aft-with-host]': 'showsHost()',
  },
})
export class ApplyFailuresTableComponent {
  readonly failures = input.required<readonly ApplyFailure[]>();
  /** What could not be updated: it words a header and the table name. */
  readonly noun = input<'device' | 'host'>('device');
  /** Optional accessible name for the table; defaults to a noun-based label. */
  readonly ariaLabel = input('');
  /** Whether the failures name the dimension that could not be applied. */
  readonly showsDimension = input(false);

  readonly showsHost = computed(
    () =>
      this.noun() !== 'host' &&
      this.failures().some((failure) => !!failure.hostName),
  );

  readonly columns = computed(() => {
    const cols = ['id'];
    if (this.showsHost()) cols.push('hostName');
    if (this.showsDimension()) cols.push('dimensionName');
    cols.push('reason');
    return cols;
  });
}
