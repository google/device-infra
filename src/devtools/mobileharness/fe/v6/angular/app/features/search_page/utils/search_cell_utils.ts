/**
 * @fileoverview Pure helpers for table cell variant classification, row selection state, pagination range formatting, and group utilization metrics.
 */

import type {DeviceUtilization} from '../../../core/models/home';
import type {DeviceHealthBreakdown} from '../../../core/models/host_overview';
import {
  Cell,
  Column,
  FleetGroup,
  Indicator,
  Row,
  UtilizationCell,
} from '../../../core/models/search';
import {getDeviceTargetKey} from '../../bulk_config/utils/bulk_config_utils';
import {calcUtilizationMetrics} from '../../home/utils';
import {CellKind, SelectableRowItem, UtilizationViewModel} from '../models';

/** Identifies the cell variant conforming to protobuf Cell oneof kind. */
export function computeCellKind(c?: Cell | null): CellKind {
  if (!c) return 'empty';
  if (c.link) return 'link';
  if (c.status) return 'status';
  // A set message is present under both JSON printers (`{}` when all zero).
  if (c.utilization) return 'utilization';
  if (c.deviceBreakdown) return 'deviceBreakdown';
  if (c.chips?.values && c.chips.values.length > 0) return 'chips';
  if (c.multiLink?.entries && c.multiLink.entries.length > 0) {
    return 'multiLink';
  }
  if (c.text?.value) return 'text';
  return 'empty';
}

/**
 * Converts a UtilizationCell into the DeviceUtilization that the home page's
 * utilization bar renders, with no drill-downs. An absent count is 0.
 */
export function toDeviceUtilization(
  cell?: UtilizationCell,
): DeviceUtilization | undefined {
  if (!cell) return undefined;
  return {
    busy: {count: cell.busy ?? 0},
    idle: {count: cell.idle ?? 0},
    others: {count: cell.others ?? 0},
  };
}

/**
 * Formats a UtilizationCell as plain text with the percentages of the home
 * page's utilization bar, e.g. `Busy 7 (58%), Idle 4 (33%), Others 1 (9%)`.
 */
export function formatUtilizationText(cell: UtilizationCell): string {
  const metrics = calcUtilizationMetrics(toDeviceUtilization(cell));
  return [
    `Busy ${cell.busy ?? 0} (${metrics.busyPct}%)`,
    `Idle ${cell.idle ?? 0} (${metrics.idlePct}%)`,
    `Others ${cell.others ?? 0} (${metrics.othersPct}%)`,
  ].join(', ');
}

/**
 * Formats a device breakdown as plain text with the count of each health
 * category in the order of the breakdown, e.g.
 * `In Service 20, Needs Manual Repair 3, In Transition 1`, or `No devices`.
 */
export function formatDeviceBreakdownText(
  breakdown: DeviceHealthBreakdown,
): string {
  const buckets = breakdown.buckets ?? [];
  if (!breakdown.total || buckets.length === 0) return 'No devices';
  return buckets.map((bucket) => `${bucket.title} ${bucket.count}`).join(', ');
}

/** Mapping of protobuf Indicator enum values to CSS status classes. */
const INDICATOR_CLASS_MAP: Record<string, string> = {
  [Indicator.INDICATOR_OK]: 'status-ok',
  [Indicator.INDICATOR_ACTIVE]: 'status-active',
  [Indicator.INDICATOR_ERROR]: 'status-error',
  [Indicator.INDICATOR_NEUTRAL]: 'status-neutral',
  [Indicator.INDICATOR_WARNING]: 'status-warning',
};

/** Computes the CSS status class name directly from protobuf Indicator. */
export function getStatusClass(indicator?: Indicator | string): string {
  return (indicator && INDICATOR_CLASS_MAP[indicator]) || 'status-neutral';
}

/** Returns true if a search result Row is present in the selected collection. */
export function isRowSelected(
  row: {id: string; cells?: Row['cells']},
  selected: ReadonlySet<string> | ReadonlyMap<string, unknown>,
): boolean {
  return selected.has(getDeviceTargetKey(row));
}

/** Computes tri-state checkbox selection state ({all, some}) for a page of rows. */
export function getRowsSelectionState(
  rows: ReadonlyArray<{id: string; cells?: Row['cells']}>,
  selected: ReadonlySet<string> | ReadonlyMap<string, unknown>,
): {all: boolean; some: boolean} {
  if (rows.length === 0) return {all: false, some: false};
  let count = 0;
  for (const r of rows) {
    if (isRowSelected(r, selected)) count++;
  }
  return {
    all: count === rows.length,
    some: count > 0 && count < rows.length,
  };
}

/** Formats pagination range text (e.g. "1–25 of 1,250" or "1–25 of 142 groups"). */
export function formatPaginationRange(
  start?: number,
  end?: number,
  total?: number,
  suffix = '',
): string {
  if (!start || !end || !total) return '';
  return `${start.toLocaleString()}–${end.toLocaleString()} of ${total.toLocaleString()}${suffix}`;
}

/** Maps search result rows into selectable row items with pre-computed composite keys. */
export function toSelectableRows(
  rows: readonly Row[],
  selected: ReadonlySet<string> | ReadonlyMap<string, unknown>,
): SelectableRowItem[] {
  return rows.map((row) => {
    const key = getDeviceTargetKey(row);
    return {row, key, selected: selected.has(key)};
  });
}

/** Computes structured utilization progress and legend metrics from a group's utilization proto. */
export function buildUtilizationViewModel(
  util?: FleetGroup['utilization'],
): UtilizationViewModel | null {
  const total = util?.total || 0;
  if (!util || total <= 0) return null;

  const toMetric = (v = 0) => {
    const width = Math.min(100, Math.max(0, (100 * v) / total));
    return {count: v, pct: Math.round(width), width};
  };

  const busy = toMetric(util.busy);
  const idle = toMetric(util.idle);
  const other = toMetric(util.other);

  return {
    busyCount: busy.count,
    busyPct: busy.pct,
    busyWidth: busy.width,
    idleCount: idle.count,
    idlePct: idle.pct,
    idleWidth: idle.width,
    otherCount: other.count,
    otherPct: other.pct,
    otherWidth: other.width,
  };
}

/** Resolves effective columns for an expanded group's inner table with pre-merged header descriptions. */
export function resolveGroupInnerColumns(
  rawCols: readonly Column[] | undefined,
  displayCols: readonly Column[],
  descriptions: ReadonlyMap<string, string>,
): Column[] {
  const cols = rawCols && rawCols.length > 0 ? rawCols : displayCols;
  return cols.map((col) => {
    const description = col.description || descriptions.get(col.key);
    return description ? {...col, description} : col;
  });
}
