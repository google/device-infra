/**
 * @fileoverview Common data models 100% strictly matched with search_common.proto.
 */

import type {DeviceHealthBreakdown} from './host_overview';

/** Structured text segment for rich suggestion rendering. */
export declare interface TextSegment {
  text: string;
  emphasized?: boolean;
}

/** Semantic indicator for status/result cells.
 *  OK      → green  (healthy/success: PASS, In Service (Idle))
 *  ACTIVE  → blue   (in-progress: RUNNING, In Service (Busy))
 *  ERROR   → red    (failure: FAILED, ERROR, Needs Manual Repair)
 *  NEUTRAL → gray   (no judgment: NEW, PREPPING, SUSPENDED)
 *  WARNING → yellow (needs attention, no failure: In Transition,
 *                    In Auto Recovery, Quarantined)
 */
export enum Indicator {
  INDICATOR_UNSPECIFIED = 'INDICATOR_UNSPECIFIED',
  INDICATOR_OK = 'INDICATOR_OK',
  INDICATOR_ACTIVE = 'INDICATOR_ACTIVE',
  INDICATOR_ERROR = 'INDICATOR_ERROR',
  INDICATOR_NEUTRAL = 'INDICATOR_NEUTRAL',
  INDICATOR_WARNING = 'INDICATOR_WARNING',
}

/** Column header in search results. */
export declare interface Column {
  key: string;
  displayName: string;
  /** What the column's value means; absent when the name says it all. */
  description?: string;
}

/** A single row in a search results table. */
export declare interface Row {
  id: string;
  cells?: Cell[];
}

/** A typed, self-describing table cell. */
export declare interface Cell {
  text?: TextCell;
  link?: LinkCell;
  status?: StatusCell;
  chips?: ChipsCell;
  multiLink?: MultiLinkCell;
  utilization?: UtilizationCell;
  /**
   * How many of a host's devices are in each health category, the same
   * breakdown as the host page's Device Breakdown. `{}` for a host without
   * devices (proto3 JSON).
   */
  deviceBreakdown?: DeviceHealthBreakdown;
}

/** Plain text cell. */
export declare interface TextCell {
  value: string;
}

/** A clickable text cell that navigates to another page. */
export declare interface LinkCell {
  text?: string;
  target?: NavTarget;
}

/** A status/result cell with a semantic indicator. */
export declare interface StatusCell {
  text: string;
  indicator?: Indicator;
}

/** Multi-value chip cell. */
export declare interface ChipsCell {
  values?: string[];
}

/** A multi-link cell: multiple clickable entries in one cell. */
export declare interface MultiLinkCell {
  entries?: LinkEntry[];
}

/** A single entry in a MultiLinkCell. */
export declare interface LinkEntry {
  text: string;
  target?: NavTarget;
}

/**
 * A device utilization cell: how many of an entity's devices are busy, idle,
 * or out of service. Zero counts may be absent (proto3 JSON).
 */
export declare interface UtilizationCell {
  busy?: number;
  idle?: number;
  others?: number;
}

/** Semantic navigation identity for a link. */
export declare interface NavTarget {
  device?: DeviceRef;
  host?: HostRef;
  test?: TestRef;
  job?: JobRef;
  session?: SessionRef;
}

/** Navigation identity for a device. */
export declare interface DeviceRef {
  id: string;
  hostName?: string;
  hostIp?: string;
  universe?: string;
}

/** Navigation identity for a host. */
export declare interface HostRef {
  hostName: string;
  hostIp?: string;
  universe?: string;
}

/** Navigation identity for a test. */
export declare interface TestRef {
  testId: string;
  jobId?: string;
}

/** Navigation identity for a job. */
export declare interface JobRef {
  jobId: string;
}

/** Navigation identity for a session. */
export declare interface SessionRef {
  sessionId: string;
}

/** Key identity descriptor. */
export declare interface KeyDescriptor {
  key: string;
  displayName: string;
}
