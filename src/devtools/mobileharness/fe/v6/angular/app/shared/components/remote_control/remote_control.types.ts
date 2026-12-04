import {SubDeviceInfo} from '../../../core/models/device_overview';
import {
  DeviceEligibilityResult,
  DeviceProxyType,
  SessionOptions,
} from '../../../core/models/host_overview';

/** Labels for DeviceProxyType enum values. */
export const PROXY_TYPE_LABELS: Record<DeviceProxyType, string> = {
  [DeviceProxyType.DEVICE_PROXY_TYPE_UNSPECIFIED]: 'Auto (Default)',
  [DeviceProxyType.ADB_AND_VIDEO]: 'ADB & Video',
  [DeviceProxyType.ADB_ONLY]: 'ADB Console',
  [DeviceProxyType.USB_IP]: 'USB-over-IP',
  [DeviceProxyType.SSH]: 'SSH',
  [DeviceProxyType.VIDEO]: 'Video Only',
};

/** Data structure for device list items in the remote control dialog. */
export interface RemoteControlDeviceInfo {
  /** The unique identifier of the device. */
  id: string;
  /** The model name of the device. */
  model: string | undefined;
  /** Whether the device is a testbed. */
  isTestbed: boolean;
  /** Optional sub-devices if this is a parent device (e.g. Testbed). */
  subDevices: SubDeviceInfo[] | undefined;
}

/** Data required to initialize the RemoteControlDialog. */
export interface RemoteControlDialogData {
  /** The list of devices to configure for remote control. */
  devices: RemoteControlDeviceInfo[];
  /** The results of the eligibility check for each device. */
  eligibilityResults: DeviceEligibilityResult[];
  /** Session configuration options common to all selected devices. */
  sessionOptions: SessionOptions;
  /** Whether the selected device is a sub-device. */
  isSubDevice: boolean;
  /** The host of the devices, shown in the dialog subtitle. */
  readonly hostName: string;
}
