import {DecimalPipe, formatNumber} from '@angular/common';
import {
  ChangeDetectionStrategy,
  Component,
  computed,
  inject,
  input,
  LOCALE_ID,
} from '@angular/core';
import {MatProgressBarModule} from '@angular/material/progress-bar';
import {MatTooltipModule} from '@angular/material/tooltip';

import {
  DeviceHealthBreakdown,
  DeviceHealthBucket,
} from '../../../../../core/models/host_overview';

interface DisplayBucket extends DeviceHealthBucket {
  readonly tooltip: string;
}

function formatStatusLabel(status: string): string {
  if (!status || status === 'UNRECOGNIZED') {
    return 'Unknown';
  }
  return status.charAt(0).toUpperCase() + status.slice(1).toLowerCase();
}

function formatPercent(percent: number): string {
  if (percent > 0 && percent < 1) {
    return '<1%';
  }
  return `${Math.round(percent)}%`;
}

/**
 * Shows how many of a host's devices are in each health category: the total, a
 * stacked bar with one segment per category, and a legend whose items start
 * under their segments when they fit on one line. It shows a loading state
 * until it gets a breakdown.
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
  imports: [DecimalPipe, MatProgressBarModule, MatTooltipModule],
})
export class DeviceBreakdown {
  private readonly locale = inject(LOCALE_ID);

  /** The breakdown to show, or undefined while the host's devices load. */
  readonly breakdown = input.required<DeviceHealthBreakdown | undefined>();

  protected readonly displayBuckets = computed<readonly DisplayBucket[]>(() => {
    const data = this.breakdown();
    const total = data?.total ?? 0;
    if (!total) {
      return [];
    }
    const totalText = formatNumber(total, this.locale);
    return (data?.buckets ?? []).map((bucket) => {
      const countText = formatNumber(bucket.count, this.locale);
      const percentText = formatPercent(bucket.percent ?? 0);
      const header = `${bucket.title}: ${countText} of ${totalText} (${percentText})`;
      const details = (bucket.statusBreakdown ?? [])
        .map(
          (item) =>
            `${formatNumber(item.count, this.locale)} ${formatStatusLabel(item.status)}`,
        )
        .join(', ');
      return {
        ...bucket,
        tooltip: details ? `${header}, ${details}` : header,
      };
    });
  });
}
