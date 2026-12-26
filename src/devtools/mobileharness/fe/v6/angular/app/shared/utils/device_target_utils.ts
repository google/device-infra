import {DeviceTarget} from '../../core/models/device_config_models';

/**
 * Identifies a device among the devices of the controller. A device ID alone
 * may not be unique, so the host of the device is part of it.
 */
export function getDeviceKey({deviceId, hostName}: DeviceTarget): string {
  return JSON.stringify([hostName ?? '', deviceId]);
}
