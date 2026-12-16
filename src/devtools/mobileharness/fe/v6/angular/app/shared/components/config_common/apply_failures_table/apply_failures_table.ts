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

/** A device or host that could not be updated. */
export interface ApplyFailure {
  /** Device ID or host name. */
  readonly id: string;
  /** The dimension that could not be applied, when several were applied. */
  readonly dimensionName?: string;
  readonly reason: string;
}

/** Lists the devices or hosts that could not be updated and why. */
@Component({
  selector: 'app-apply-failures-table',
  standalone: true,
  templateUrl: './apply_failures_table.ng.html',
  styleUrl: './apply_failures_table.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [MatTableModule],
})
export class ApplyFailuresTableComponent {
  readonly failures = input.required<readonly ApplyFailure[]>();
  /** Header of the column of devices or hosts. */
  readonly targetHeader = input('Device ID');
  /** Whether the failures name the dimension that could not be applied. */
  readonly showsDimension = input(false);
  /** Accessible name of the table. */
  readonly ariaLabel = input('Devices that could not be updated');

  readonly columns = computed(() =>
    this.showsDimension()
      ? ['id', 'dimensionName', 'reason']
      : ['id', 'reason'],
  );
}
