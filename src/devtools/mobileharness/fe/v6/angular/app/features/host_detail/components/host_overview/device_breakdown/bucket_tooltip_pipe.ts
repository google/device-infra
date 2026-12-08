import {formatNumber} from '@angular/common';
import {inject, LOCALE_ID, Pipe, PipeTransform} from '@angular/core';

import {DeviceHealthBucket} from '../../../../../core/models/host_overview';

/**
 * Formats the hover tooltip for a device health bucket using the active Angular
 * locale for number grouping.
 */
@Pipe({
  name: 'bucketTooltip',
})
export class BucketTooltipPipe implements PipeTransform {
  private readonly locale = inject(LOCALE_ID);

  transform(bucket: DeviceHealthBucket, total: number): string {
    const percent = bucket.percent ?? 0;
    const percentText =
      percent > 0 && percent < 1 ? '<1%' : `${Math.round(percent)}%`;
    const header = `${bucket.title}: ${formatNumber(bucket.count, this.locale)} of ${formatNumber(total, this.locale)} (${percentText})`;
    const details = (bucket.statusBreakdown ?? [])
      .map((item) => {
        const status =
          !item.status || item.status === 'UNRECOGNIZED'
            ? 'Unknown'
            : item.status.charAt(0).toUpperCase() +
              item.status.slice(1).toLowerCase();
        return `${formatNumber(item.count, this.locale)} ${status}`;
      })
      .join(', ');
    return details ? `${header}, ${details}` : header;
  }
}
