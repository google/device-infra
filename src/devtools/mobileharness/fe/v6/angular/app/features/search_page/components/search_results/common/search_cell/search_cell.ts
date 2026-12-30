/**
 * @fileoverview Generic search table cell renderer dispatching on protobuf `Cell` `oneof` variants (`text`, `link`, `status`, `chips`, `multiLink`, `utilization`, `deviceBreakdown`).
 */

import {
  ChangeDetectionStrategy,
  Component,
  computed,
  input,
} from '@angular/core';
import {MatTooltipModule} from '@angular/material/tooltip';

import {
  Cell,
  Column,
  LinkEntry,
  NavTarget,
} from '../../../../../../core/models/search';
import {
  NavLink,
  NavLinkConfig,
} from '../../../../../../shared/components/nav_link/nav_link';
import {OverflowChipListComponent} from '../../../../../../shared/components/overflow_chip_list/overflow_chip_list';
import {TooltipIfTruncatedDirective} from '../../../../../../shared/directives/tooltip_if_truncated/tooltip_if_truncated';
import {UtilizationBar} from '../../../../../home/components/utilization_bar';
import {DeviceBreakdown} from '../../../../../host_detail/components/host_overview/device_breakdown/device_breakdown';
import {CellKind} from '../../../../models';
import {
  computeCellKind,
  getStatusClass,
  toDeviceUtilization,
} from '../../../../utils';

/** Standalone component for rendering a single search table cell generically based on Proto Cell type. */
@Component({
  selector: 'app-search-cell',
  standalone: true,
  templateUrl: './search_cell.ng.html',
  styleUrl: './search_cell.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [
    DeviceBreakdown,
    NavLink,
    MatTooltipModule,
    TooltipIfTruncatedDirective,
    OverflowChipListComponent,
    UtilizationBar,
  ],
})
export class SearchCellComponent {
  readonly cell = input<Cell | null | undefined>();
  readonly column = input<Column | undefined>();

  /** Identifies the cell variant conforming to protobuf Cell oneof kind. */
  readonly cellKind = computed<CellKind>(() => computeCellKind(this.cell()));

  /** Pre-resolved nav link config for LinkCell variant. */
  readonly navLinkConfig = computed(() =>
    getNavLinkConfig(this.cell()?.link?.target),
  );

  /** Pre-resolved CSS status dot class for StatusCell variant. */
  readonly statusDotClass = computed(() =>
    getStatusClass(this.cell()?.status?.indicator),
  );

  /** Pre-resolved utilization bar input for UtilizationCell variant. */
  readonly utilization = computed(() =>
    toDeviceUtilization(this.cell()?.utilization),
  );

  /** Pre-resolved entries with nav link configs for MultiLinkCell variant. */
  readonly multiLinkEntries = computed<
    Array<{text: string; navConfig: NavLinkConfig | null}>
  >(() => {
    const entries = this.cell()?.multiLink?.entries;
    if (!entries || entries.length === 0) return [];
    return entries.map((e: LinkEntry) => ({
      text: e.text,
      navConfig: getNavLinkConfig(e.target),
    }));
  });
}

/** Converts a generic Proto NavTarget into a NavLinkConfig for NavLink component. */
export function getNavLinkConfig(
  target: NavTarget | undefined,
): NavLinkConfig | null {
  if (!target) return null;

  if (target.device?.id) {
    return {
      type: 'device',
      deviceId: target.device.id,
      hostName: target.device.hostName || '',
      hostIp: target.device.hostIp || '',
      // Only carry `universe` when the backend set it (ATS fleet), so the
      // config shape (and the generated URL) stays unchanged for 1P entities.
      ...(target.device.universe ? {universe: target.device.universe} : {}),
    };
  }
  if (target.host?.hostName) {
    return {
      type: 'host',
      hostName: target.host.hostName,
      hostIp: target.host.hostIp || '',
      ...(target.host.universe ? {universe: target.host.universe} : {}),
    };
  }
  if (target.job?.jobId) {
    return {
      type: 'job',
      jobId: target.job.jobId,
    };
  }
  if (target.session?.sessionId) {
    return {
      type: 'session',
      sessionId: target.session.sessionId,
    };
  }
  if (target.test?.testId) {
    return {
      type: 'test',
      jobId: target.test.jobId || '',
      testId: target.test.testId,
    };
  }

  return null;
}
