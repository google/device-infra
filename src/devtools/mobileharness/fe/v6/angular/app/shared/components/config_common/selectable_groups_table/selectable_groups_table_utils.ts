/**
 * @fileoverview Models and helpers of the table of groups of devices or hosts
 * to select.
 */

/** A device or host that can be selected. */
export interface SelectableTarget {
  /** Device ID or host name. */
  readonly id: string;
  /**
   * Identifies the device or host in the selection; its ID by default. Set
   * it when the ID alone may not be unique.
   */
  readonly key?: string;
  /** Host of a device. */
  readonly hostName?: string;
}

/** Devices or hosts that a change affects in the same way. */
export interface SelectableGroup {
  readonly targets: readonly SelectableTarget[];
  /** Number of hosts that the devices of the group are on. */
  readonly hostCount?: number;
}

/** Returns what identifies the device or host in the selection. */
export function getTargetKey({key, id}: SelectableTarget): string {
  return key ?? id;
}
