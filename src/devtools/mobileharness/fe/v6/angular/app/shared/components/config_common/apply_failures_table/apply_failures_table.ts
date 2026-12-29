/**
 * @fileoverview Table of the devices or hosts that a change could not be
 * applied to, with the reason.
 */

import {
  ChangeDetectionStrategy,
  Component,
  computed,
  input,
  linkedSignal,
} from '@angular/core';
import {MatTableModule} from '@angular/material/table';

import {ConfigCopyListButtonComponent} from '../copy_list_button/copy_list_button';
import {
  ConfigListPagerComponent,
  initialPageCount,
} from '../list_pager/list_pager';

import {ApplyFailure} from './apply_failures_table_models';

/** Lists the devices or hosts that could not be updated and why. */
@Component({
  selector: 'app-apply-failures-table',
  templateUrl: './apply_failures_table.ng.html',
  styleUrl: './apply_failures_table.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [
    ConfigCopyListButtonComponent,
    ConfigListPagerComponent,
    MatTableModule,
  ],
  host: {
    '[class.aft-with-dimension]': 'showsDimension()',
    '[class.aft-with-host]': 'showsHost()',
    '[class.aft-with-tools]': 'showCopy() || pageSize() !== null',
  },
})
export class ApplyFailuresTableComponent {
  readonly failures = input.required<readonly ApplyFailure[]>();
  /** What could not be updated: it words a header and the table name. */
  readonly noun = input<'device' | 'host'>('device');
  /** Whether the failures name the dimension that could not be applied. */
  readonly showsDimension = input(false);
  /**
   * Optional label shown when a device failure has no host name. When empty,
   * keeps the default dash.
   */
  readonly missingHostText = input('');
  /** Header text for the host column (and the ID column when `noun` is host). */
  readonly hostHeader = input('Host Name');
  /**
   * Overrides whether the host column is shown for device failures. When
   * `undefined`, shows it if any failure has a host name.
   */
  readonly withHost = input<boolean | undefined>(undefined);
  /** Optional initial row count before paging with Show N more. */
  readonly pageSize = input<number | null>(null);
  /** Whether to show a copy-all button above the table. */
  readonly showCopy = input(false);

  readonly showsHost = computed(() => {
    if (this.noun() === 'host') return false;
    const override = this.withHost();
    if (override !== undefined) return override;
    return this.failures().some((failure) => !!failure.hostName);
  });

  readonly columns = computed(() => {
    const cols = ['id'];
    if (this.showsHost()) cols.push('hostName');
    if (this.showsDimension()) cols.push('dimensionName');
    cols.push('reason');
    return cols;
  });

  private readonly pageSource = computed(() => ({
    failures: this.failures(),
    first: this.pageSize(),
  }));

  protected readonly visibleCount = linkedSignal<
    {readonly failures: readonly ApplyFailure[]; readonly first: number | null},
    number
  >({
    source: this.pageSource,
    computation: ({failures, first}) =>
      first === null
        ? failures.length
        : initialPageCount(failures.length, first),
  });

  protected readonly visibleFailures = computed(() =>
    this.pageSize() === null
      ? this.failures()
      : this.failures().slice(0, this.visibleCount()),
  );

  protected readonly failureIds = computed(() =>
    this.failures().map((failure) => failure.id),
  );

  protected readonly copyWord = computed(() =>
    this.noun() === 'host' ? 'host name' : 'device ID',
  );
}
