import {SubDeviceInfo} from '../../../core/models/device_overview';
import {
  DeviceEligibilityResult,
  DeviceProxyType,
  RemoteControlDevicesRequest,
  RunAsCandidate,
  RunAsCandidateType,
  SessionOptions,
  SubDeviceEligibilityResult,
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

/** Shortest session duration the dialog accepts, in minutes. */
export const MIN_DURATION_MINUTES = 10;

/** Session duration the dialog opens with, in minutes. */
export const DEFAULT_DURATION_MINUTES = 180;

/** Duration presets in minutes. */
export const DURATION_CHIPS: readonly number[] = [60, 120, 180, 360, 720];

/** Short duration presets in minutes for devices with low max duration. */
export const DURATION_CHIPS_SHORT: readonly number[] = [30, 60, 90, 120, 180];

/**
 * Longest session, in hours, of a selection that includes a shared pool
 * device. A dialog with this limit or a lower one offers the short presets
 * and explains the limit.
 */
export const SHARED_POOL_MAX_DURATION_HOURS = 3;

/** Milliseconds in one minute. */
export const MS_PER_MINUTE = 60_000;

/** Stream quality of a remote control session. */
export type VideoResolution = NonNullable<
  RemoteControlDevicesRequest['videoResolution']
>;

/** A stream quality choice of the segmented control. */
export interface VideoResolutionOption {
  /** The stream quality sent in the request. */
  readonly value: VideoResolution;
  /** The text shown on the segment. */
  readonly label: string;
}

/** Stream quality options for the segmented control. */
export const VIDEO_RESOLUTION_OPTIONS: readonly VideoResolutionOption[] = [
  {value: 'DEFAULT', label: 'Default'},
  {value: 'HIGH', label: 'High'},
  {value: 'LOW', label: 'Low'},
];

/** Material icon for each Run as candidate type. */
export const RUN_AS_CANDIDATE_ICONS: Partial<
  Record<RunAsCandidateType, 'person' | 'group'>
> = {
  [RunAsCandidateType.USER]: 'person',
  [RunAsCandidateType.GROUP]: 'group',
};

/** A duration preset chip of the dialog. */
export interface DurationChip {
  /** The text shown on the chip, such as `30m` or `3h`. */
  readonly label: string;
  /** The duration in minutes. */
  readonly value: number;
}

/** Control name of a required build field in the dialog's `flash` group. */
export type FlashBuildFieldKey = 'branch' | 'buildId' | 'target';

/** A required build field of the Flash build section. */
export interface FlashBuildField {
  /** The control name in the `flash` form group. */
  readonly key: FlashBuildFieldKey;
  /** The element ID of the input. */
  readonly inputId: string;
  /** The label above the input. */
  readonly label: string;
  /** An example value, shown while the input is empty. */
  readonly placeholder: string;
  /** The name of the field in the message that lists the missing fields. */
  readonly messageName: string;
  /** Whether the value is shown in a monospace font. */
  readonly isMonospace: boolean;
}

/** The required build fields of the Flash build section, in display order. */
export const FLASH_BUILD_FIELDS: readonly FlashBuildField[] = [
  {
    key: 'branch',
    inputId: 'rc-build-branch',
    label: 'Branch',
    placeholder: 'git_main',
    messageName: 'branch',
    isMonospace: false,
  },
  {
    key: 'buildId',
    inputId: 'rc-build-id',
    label: 'Build ID',
    placeholder: '12345678',
    messageName: 'build ID',
    isMonospace: true,
  },
  {
    key: 'target',
    inputId: 'rc-build-target',
    label: 'Build target',
    placeholder: 'husky-userdebug',
    messageName: 'target',
    isMonospace: false,
  },
];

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

/** Internal state representation for a device row in the dialog. */
export interface DeviceListItem {
  /** The device the row shows. For a sub-device target, the sub-device. */
  readonly summary: RemoteControlDeviceInfo;
  /** The device ID sent in the request. */
  readonly requestDeviceId: string;
  /** Whether a session can start on the device. */
  readonly isEligible: boolean;
  /** Why the device is skipped. Empty when the device is eligible. */
  readonly skipReason: string;
  /** Run as identities the device accepts, in backend order. */
  readonly runAsOptions: readonly RunAsCandidate[];
  /** Eligibility results for sub-devices if any, ready ones first. */
  readonly subDevices: readonly SubDeviceEligibilityResult[];
  /** Count of sub-devices that are ready/eligible. */
  readonly readySubDeviceCount: number;
  /** Notice about skipped sub-devices. Empty when none is skipped. */
  readonly subDeviceSkippedWarning: string;
}
