/** @fileoverview Accessors for ConfigService device and host groups. */

import {DeviceTarget} from '../../../../core/models/device_config_models';
import {getDeviceKey} from '../../../utils/device_target_utils';
import {formatCountedNoun} from '../config_format_utils';

/** The target fields shared by current-value and change groups. */
export interface SelectableGroup {
  readonly devices?: readonly DeviceTarget[];
  readonly hostNames?: readonly string[];
  readonly hostCount?: number;
  /** Optional caution lines rendered under the group's change cell. */
  readonly cautions?: readonly string[];
}

/** Device targets retain their host; hosts are identified by name alone. */
export type SelectableTarget = DeviceTarget | string;

/** Subtitle shown beneath a multi-device group count in stable layout mode. */
export interface GroupHostSubtitle {
  readonly text: string;
  readonly title: string | null;
}

/** Returns the original targets in the order supplied by ConfigService. */
export function getTargets(
  group: SelectableGroup,
): readonly SelectableTarget[] {
  // Proto3 JSON serialization can emit an empty `devices: []` on host groups.
  return group.devices?.length ? group.devices : (group.hostNames ?? []);
}

/** Identifies a selection by host name or by the device and its host. */
export function getTargetKey(target: SelectableTarget): string {
  return typeof target === 'string' ? target : getDeviceKey(target);
}

/** Returns the visible device ID or host name for a table row. */
export function getTargetId(target: SelectableTarget): string {
  return typeof target === 'string' ? target : target.deviceId;
}

/** Returns the secondary host label for a device, not for a host row. */
export function getTargetHost(target: SelectableTarget): string | undefined {
  return typeof target === 'string' ? undefined : target.hostName;
}

/**
 * Returns the host subtitle for a multi-device group in stable layout mode:
 * the single host name when all devices share one host, "on N hosts" for
 * multiple hosts, or `null` when no host is reported.
 */
export function getGroupHostSubtitle(
  group: SelectableGroup,
  targets: readonly SelectableTarget[],
): GroupHostSubtitle | null {
  const hosts = new Set<string>();
  for (const target of targets) {
    const host = getTargetHost(target);
    if (host) hosts.add(host);
  }
  if (hosts.size === 1) {
    const [onlyHost] = hosts;
    return {text: onlyHost, title: onlyHost};
  }
  const count = hosts.size > 1 ? hosts.size : (group.hostCount ?? 0);
  if (count <= 0) return null;
  return {text: `on ${formatCountedNoun(count, 'host')}`, title: null};
}
