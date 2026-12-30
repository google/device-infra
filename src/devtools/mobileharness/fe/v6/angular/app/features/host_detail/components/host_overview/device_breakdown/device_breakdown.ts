import {DecimalPipe} from '@angular/common';
import {ChangeDetectionStrategy, Component, input} from '@angular/core';
import {MatProgressBarModule} from '@angular/material/progress-bar';
import {MatTooltipModule} from '@angular/material/tooltip';

import {DeviceHealthBreakdown} from '../../../../../core/models/host_overview';

import {BucketTooltipPipe} from './bucket_tooltip_pipe';

/**
 * Shows how many of a host's devices are in each health category: the total, a
 * stacked bar with one segment per category, and a legend whose items start
 * under their segments when they fit on one line. It shows a loading state
 * until it gets a breakdown.
 *
 * The compact mode fits a table cell, such as host search's Device Breakdown
 * column: it leaves out the total and shows only each category's count in the
 * legend, while the tooltips still name the categories and their statuses.
 *
 * The backend supplies the categories, their order, counts, shares, and
 * per-status breakdown; this component only formats them for display. The
 * stylesheet maps the presentation intent of a category to its color and lays
 * out the legend: each item shares its line in proportion to its count, like
 * its segment.
 */
@Component({
  selector: 'app-device-breakdown',
  templateUrl: './device_breakdown.ng.html',
  styleUrl: './device_breakdown.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [
    BucketTooltipPipe,
    DecimalPipe,
    MatProgressBarModule,
    MatTooltipModule,
  ],
  host: {
    '[class.compact]': "mode() === 'compact'",
  },
})
export class DeviceBreakdown {
  /** The breakdown to show, or undefined while the host's devices load. */
  readonly breakdown = input.required<DeviceHealthBreakdown | undefined>();

  /** `card` for the host page's Overview card, `compact` for a table cell. */
  readonly mode = input<'card' | 'compact'>('card');
}
