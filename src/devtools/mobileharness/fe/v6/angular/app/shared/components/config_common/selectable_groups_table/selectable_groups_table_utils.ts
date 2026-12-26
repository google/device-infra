/** @fileoverview Accessors for ConfigService device and host groups. */

import {DeviceTarget} from '../../../../core/models/device_config_models';
import {getDeviceKey} from '../../../utils/device_target_utils';

/** The target fields shared by current-value and change groups. */
export interface SelectableGroup {
  readonly devices?: readonly DeviceTarget[];
  readonly hostNames?: readonly string[];
  readonly hostCount?: number;
}

/** Device targets retain their host; hosts are identified by name alone. */
export type SelectableTarget = DeviceTarget | string;

/** Returns the original targets in the order supplied by ConfigService. */
export function getTargets(
  group: SelectableGroup,
): readonly SelectableTarget[] {
  return group.devices ?? group.hostNames ?? [];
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
