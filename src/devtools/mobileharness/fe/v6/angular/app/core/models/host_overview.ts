/**
 * @fileoverview Defines interfaces for Host Overview data, structured for
 * presentation in the UI, corresponding to messages in host_resources.proto.
 * These interfaces are designed according to the BFF principle, where the
 * backend provides semantic state and pre-formatted text, and the frontend
 * uses this data to render the UI, including icons, colors, and layouts.
 */

import {DeviceActions, IneligibilityReasonCode} from './device_action';
import {HealthState, SubDeviceInfo, UiState} from './device_overview';
import type {LabServerReleaseState} from './host_action';
import {HostHeaderInfo, LabServerActions} from './host_action';


// Note: advanced_operations is defined in host_action.ts LabServerActions.
/**
 * Semantic state of host connectivity with the OmniLab master server.
 * Frontend uses this to determine icon and color.
 */
export type HostConnectivityState = 'RUNNING' | 'MISSING' | 'UNKNOWN';

/**
 * Represents the data needed to render the Host Connectivity card.
 * Corresponds to HostConnectivityStatus in host_resources.proto.
 */
export declare interface HostConnectivityStatus {
  /** The semantic state used by FE to determine styling (icon/color). */
  readonly state: HostConnectivityState;
  /** The display text for the state, e.g., "Running", "Missing". */
  readonly title: string;
  /**
   * Timestamp of when host was first detected as missing, in
   * RFC 3339 format (e.g., "2025-11-04T23:38:00Z").
   * Only provided by backend if state is 'MISSING'.
   * Frontend uses this to calculate and display offline duration.
   */
  readonly missingStartTime?: string;
  /** Tooltip text explaining the current connectivity status. */
  readonly tooltip: string;
}

export type {LabServerReleaseState};

/**
 * Represents the Lab Server release status as reported by the release system.
 * Corresponds to LabServerReleaseStatus in host_resources.proto.
 * Displayed in the Daemon Server card as "Lab Server Release Status".
 */
export declare interface LabServerReleaseStatus {
  /** The semantic state used by FE to determine styling (icon/color/spin). */
  readonly state: LabServerReleaseState;
  /** The display text for the state, e.g., "Running", "Stopping". */
  readonly title: string;
  /** Tooltip text explaining the current release state. */
  readonly tooltip: string;
}

/**
 * Represents the data needed to render the Lab Server card.
 * Corresponds to LabServerInfo in host_resources.proto.
 */
export declare interface LabServerInfo {
  /** Host connectivity status details. */
  readonly connectivity: HostConnectivityStatus;
  /** The version of the lab server software. */
  readonly version: string;
  /** Pass-through flags configured for the lab server. */
  passThroughFlags: string;

  /** Actions available for the lab server. */
  readonly actions?: LabServerActions;
}

/**
 * Semantic state of the Daemon server process.
 * Frontend uses this to determine icon and color.
 */
export type DaemonServerState = 'RUNNING' | 'MISSING' | 'UNKNOWN';

/**
 * Represents the data needed to render Daemon server status.
 * Corresponds to DaemonServerInfo.Status in host_resources.proto.
 */
export declare interface DaemonServerStatus {
  /** The semantic state used by FE to determine styling (icon/color). */
  readonly state: DaemonServerState;
  /** The display text for the state, e.g., "Running", "Missing". */
  readonly title: string;
  /**
   * Timestamp of when daemon was first detected as missing, in RFC 3339
   * format (e.g., "2025-11-04T23:38:00Z").
   * Only provided by backend if state is 'MISSING'.
   * Frontend uses this to calculate and display missing duration.
   */
  readonly missingStartTime?: string;
  /** Tooltip text explaining the current daemon status. */
  readonly tooltip: string;
}

/**
 * Represents the data needed to render the Daemon Server card.
 * Corresponds to DaemonServerInfo in host_resources.proto.
 */
export declare interface DaemonServerInfo {
  /** The status of the daemon server. */
  readonly status: DaemonServerStatus;
  /** The version of the daemon server software. */
  readonly version: string;
  /**
   * Lab Server release status, as reported by the release system.
   * Displayed as "Lab Server Release Status" in the Daemon Server card.
   * Optional; absent if release info is unavailable (e.g. Core Labs).
   */
  readonly labServerReleaseStatus?: LabServerReleaseStatus;
  /**
   * Whether to show the warning callout instructing the user to re-install the
   * Daemon Server when it is missing on a Satellite Lab host.
   */
  readonly showMissingDaemonWarning?: boolean;
}

/**
 * Semantic state of the device health.
 * Frontend uses this to determine icon and color.
 */
export declare interface DeviceHealthState {
  /** The semantic state used by FE to determine styling (icon/color). */
  readonly health: HealthState;
  /** The display text for the state, e.g., "In Service", "Out of Service". */
  readonly title: string;
  /** Tooltip text explaining the current health state. */
  readonly tooltip: string;
}

/**
 * A summary of a device connected to the host, for display in the device list.
 * Corresponds to DeviceSummary in host_resources.proto.
 */
export declare interface DeviceSummary {
  readonly id: string;
  readonly healthState: DeviceHealthState;
  readonly types?: Array<{
    /** The type string. */
    type: string;
    /**
     * Backend-determined flag indicating if this type suggests an abnormal
     * or unhealthy state (e.g., FailedAndroidDevice, DisconnectedDevice)
     * and should be highlighted visually.
     */
    isAbnormal: boolean;
  }>;
  readonly deviceStatus: {
    /** The status string, e.g., IDLE, BUSY, MISSING, FAILED, INIT, DIRTY. */
    status: string;
    /**
     * Backend-determined flag indicating if this raw status is considered
     * critical and should be highlighted visually (e.g., red chip).
     */
    isCritical: boolean;
  };
  readonly label?: string;
  readonly actions?: DeviceActions;
  // TODO: Consider if we need to display more complex form of required dimensions.
  // The type of `requiredDims` may need to update.
  readonly requiredDims?: string;
  readonly model?: string;
  readonly version?: string;
  readonly subDevices?: SubDeviceInfo[];
  /** Whether the lab server reported any errors for the device. */
  readonly hasDeviceError?: boolean;

  // The columns of the ATS legacy host page's device list that no field above
  // covers. As there, each is the last value of a supported dimension.

  /** Run target: the product_board dimension, e.g. "panther". */
  readonly runTarget?: string;
  /** Build alias: the build dimension, e.g. "up1a.230905.011". */
  readonly buildAlias?: string;
  /** SDK version: the sdk_version dimension, e.g. "34". */
  readonly sdkVersion?: string;
  /**
   * Battery level percentage: the battery_level dimension. Absent if the device
   * does not report a valid battery level.
   */
  readonly batteryLevel?: number | null;
}

/**
 * Semantic state of the diagnostic link category.
 * Frontend uses this to determine where to display the link.
 */
export type DiagnosticLinkCategory =
  | 'OVERVIEW'
  | 'LAB_SERVER'
  | 'DAEMON_SERVER';

/**
 * Represents a link to a diagnostic tool or log.
 * Corresponds to DiagnosticLink in host_resources.proto.
 */
export declare interface DiagnosticLink {
  /** The display text for the link, e.g., "Tradefed Log". */
  readonly label: string;
  /** The full URL of the diagnostic tool. */
  readonly url: string;
  /** Which section of the UI to display this link in. */
  readonly category: DiagnosticLinkCategory;
}

/**
 * Per-status device count within a health bucket.
 * Corresponds to DeviceHealthBreakdown.StatusBreakdown in host_resources.proto.
 */
export declare interface DeviceHealthStatusBreakdown {
  /** Raw device status name, e.g., "IDLE", "BUSY", "MISSING". */
  readonly status: string;
  /** The number of devices in this status. */
  readonly count: number;
}

/**
 * One health category and the number of the host's devices in it.
 * Corresponds to DeviceHealthBreakdown.Bucket in host_resources.proto.
 */
export declare interface DeviceHealthBucket {
  /** The display title of the category, e.g., "In Service". */
  readonly title: string;
  /** The number of devices in the category, at least one. */
  readonly count: number;
  /**
   * Presentation intent that the frontend maps to a color. Absent for the
   * Unknown category, whose intent is unspecified.
   */
  readonly uiState?: UiState;
  /** Share of the host's devices in percent (0-100). */
  readonly percent?: number;
  /** Per-status breakdown within the category, in canonical DeviceStatus order. */
  readonly statusBreakdown?: readonly DeviceHealthStatusBreakdown[];
}

/**
 * How many of a host's devices are in each health category, for the Device
 * Breakdown in the Overview card. The backend decides the categories, their
 * order, counts, and shares. Corresponds to DeviceHealthBreakdown in
 * host_resources.proto.
 */
export declare interface DeviceHealthBreakdown {
  /** The number of devices on the host. Absent when the host has none. */
  readonly total?: number;
  /** The categories that have devices, in display order. */
  readonly buckets?: readonly DeviceHealthBucket[];
}

/**
 * Response for GetHostDeviceSummaries API.
 */
export declare interface GetHostDeviceSummariesResponse {
  deviceSummaries: DeviceSummary[];
  /** The devices counted by health category. */
  healthBreakdown?: DeviceHealthBreakdown;
}

/**
 * Represents a device to check for remote control eligibility.
 */
export interface DeviceTarget {
  /** The identifier of the physical or parent device. */
  deviceId: string;
  /** Optional. The specific sub-device ID if targeting a testbed component. */
  subDeviceId?: string;
}

/**
 * Semantic state of the lab type.
 * Frontend uses this to determine display name and logic.
 */
export type UiLabType =
  | 'CORE'
  | 'FUSION'
  | 'SATELLITE'
  | 'SLAAS'
  | 'ATE'
  | 'RIEMANN_FIELD';

/**
 * Represents the comprehensive data required to render the Host Detail Page's
 * overview section. This is the top-level interface for host overview data.
 * Corresponds to HostOverview in host_resources.proto.
 */
export declare interface HostOverview {
  /** The unique name (ID) of the host. */
  readonly hostName: string;
  /** The IP address of the host. */
  readonly ip: string;
  /**
   * The user-friendly lab type name, derived by the backend,
   * e.g., "Core Lab", "Satellite Lab (SLaaS)".
   * @deprecated Use labType, deviceManagerType, and isAte instead.
   */
  readonly labTypeDisplayNames?: string[];
  /** Lab server information. */
  readonly labServer: LabServerInfo;
  /** Daemon server information. */
  readonly daemonServer: DaemonServerInfo;
  /** A map of host-level properties for display. */
  readonly properties: {[key: string]: string};
  /** OS of the host machine, e.g., "gLinux", "macOS". */
  readonly os: string;
  /** The logical release key, e.g., "mobileharness_lab_server". */
  readonly releaseName?: string;
  /** Links to diagnostic tools (logs, statusz, etc.). */
  readonly diagnosticLinks?: DiagnosticLink[];
  /** Whether a newer release version is available for this host. */
  readonly canUpgrade?: boolean;
  /** Whether to show the pass-through flags in the host overview. */
  readonly showPassThroughFlags: boolean;
  /**
   * Legacy semantic types of the lab (retained for backward compatibility with
   * mock scenarios; prefer labType, deviceManagerType, and isAte).
   */
  readonly uiLabTypes?: UiLabType[];
  /** The single lab type display name of the host ("Core", "SLaaS", or "Satellite"). */
  readonly labType?: string;
  /** The device manager type of the host ("Fusion" or "MH"). */
  readonly deviceManagerType?: string;
  /** Whether the host is an ATE lab. */
  readonly isAte?: boolean;
}

/**
 * Types of proxy supported by devices for remote control.
 * The values are the proto enum names, which is how the backend serializes
 * them and how the frontend sends them. Members are declared in proto order.
 */
export enum DeviceProxyType {
  /** No explicit proxy type: the backend picks the default for the device. */
  DEVICE_PROXY_TYPE_UNSPECIFIED = 'DEVICE_PROXY_TYPE_UNSPECIFIED',
  /**
   * Represents ADB + Video streaming capability, typically provided by ACID.
   * This type is available if 'AcidRemoteDriver' is listed in device's supportedDrivers.
   */
  ADB_AND_VIDEO = 'ADB_AND_VIDEO',
  ADB_ONLY = 'ADB_ONLY',
  USB_IP = 'USB_IP',
  SSH = 'SSH',
  VIDEO = 'VIDEO',
}

/**
 * What a Run as candidate is. The values are the proto enum names.
 */
export enum RunAsCandidateType {
  TYPE_UNSPECIFIED = 'TYPE_UNSPECIFIED',
  /** The signed-in user. */
  USER = 'USER',
  /** A group the signed-in user is a member of. */
  GROUP = 'GROUP',
}

/**
 * An identity a remote control session can run as, described by the backend
 * for display.
 */
export declare interface RunAsCandidate {
  /**
   * The owner or executor as configured on the device. It is shown as is and
   * sent back as `runAs`.
   */
  name: string;
  /** The tooltip of the candidate, for example `group1 (MDB group)`. */
  tooltip: string;
  type: RunAsCandidateType;
}

/**
 * The eligibility result for a sub-device.
 */
export declare interface SubDeviceEligibilityResult {
  deviceId: string;
  isEligible: boolean;
  ineligibilityReason?: {
    code: IneligibilityReasonCode;
    message: string;
  };
}

/**
 * The eligibility result for a single device.
 */
export declare interface DeviceEligibilityResult {
  deviceId: string;
  /** Whether this specific device can be remotely controlled. */
  isEligible: boolean;
  /**
   * Detailed reason if the device is ineligible.
   * Populated only if isEligible is false.
   * Used for displaying error messages in BLOCK_DEVICES_INELIGIBLE status.
   */
  ineligibilityReason?: {
    code: IneligibilityReasonCode;
    message: string;
  };
  /**
   * Supported proxy types for this device.
   * Used for displaying compatibility details in BLOCK_NO_COMMON_PROXY status.
   */
  supportedProxyTypes: DeviceProxyType[];
  /**
   * Options for 'Run As' for this device, in display order: the signed-in
   * user first.
   */
  runAsOptions: RunAsCandidate[];
  /**
   * If the device is a composite device (e.g. testbed), this field contains
   * eligibility details for its sub-devices. Empty for other devices.
   */
  subDeviceResults: SubDeviceEligibilityResult[];
}

/**
 * The overall verdict dictating the frontend flow.
 */
export enum EligibilityStatus {
  /**
   * Default value. The backend returns it only for a request without targets,
   * which the frontend never sends.
   */
  ELIGIBILITY_STATUS_UNSPECIFIED = 'ELIGIBILITY_STATUS_UNSPECIFIED',

  /**
   * At least one selected device is eligible and all eligible devices share a
   * common proxy. Ineligible devices are returned in `results` so the dialog
   * can show them as skipped while starting sessions on the eligible ones.
   * UI Action: Open the configuration dialog.
   */
  READY = 'READY',

  /**
   * None of the selected devices are eligible (e.g. status is busy, missing; no
   * acid support; etc). This includes a selection whose devices could each
   * start alone but cannot start together, such as two testbeds.
   * UI Action: Show dialog listing ineligible devices and reasons.
   */
  BLOCK_DEVICES_INELIGIBLE = 'BLOCK_DEVICES_INELIGIBLE',

  /**
   * At least one selected device is eligible, but for multiple eligible
   * devices, they share no common proxy type, or for a single eligible device,
   * it has no supported proxy type.
   * UI Action: Show dialog listing supported proxies for each device.
   */
  BLOCK_NO_COMMON_PROXY = 'BLOCK_NO_COMMON_PROXY',

  /**
   * The request has no authenticated user, so no device is checked.
   * UI Action: Show global permission denied error.
   */
  BLOCK_ALL_PERMISSION_DENIED = 'BLOCK_ALL_PERMISSION_DENIED',
}

/**
 * Options for creating a remote control session, applicable only if
 * status is 'READY'.
 */
export declare interface SessionOptions {
  /**
   * List of proxy types supported by ALL ELIGIBLE devices.
   */
  commonProxyTypes: DeviceProxyType[];
  /**
   * List of identities that have permission to access ALL ELIGIBLE devices,
   * in the order of the first eligible device. With one eligible device,
   * these are that device's own `runAsOptions`. Empty when the eligible
   * devices share none.
   */
  commonRunAsOptions: RunAsCandidate[];
  /**
   * Maximum allowed session duration in hours: 3 if any eligible device is in
   * a shared pool, otherwise 12. Skipped devices do not shorten it.
   */
  maxDurationHours: number;
}

/**
 * Response structure for checkRemoteControlEligibility API.
 */
export declare interface CheckRemoteControlEligibilityResponse {
  /**
   * The overall verdict dictating the frontend flow.
   */
  status: EligibilityStatus;

  /**
   * Results for all requested devices, in request order. Empty when the
   * request has no targets, or no authenticated user
   * (BLOCK_ALL_PERMISSION_DENIED).
   */
  results: DeviceEligibilityResult[];

  /**
   * Session options derived from the intersection of all ELIGIBLE devices.
   * Present only if status is 'READY'.
   */
  sessionOptions?: SessionOptions;
}

/**
 * Flash options for remote control.
 */
export declare interface FlashOptions {
  branch: string;
  buildId: string;
  target: string;
  subDeviceId?: string;
}

/**
 * Configuration for controlling a single device within a batch request.
 */
export declare interface DeviceRemoteControlConfig {
  deviceId: string;
  runAs: string;
  subDeviceId?: string;
}

/**
 * Request for RemoteControlDevices API for multiple devices.
 */
export declare interface RemoteControlDevicesRequest {
  deviceConfigs: DeviceRemoteControlConfig[];
  durationSeconds: number;
  proxyType: DeviceProxyType;
  videoResolution?: 'DEFAULT' | 'HIGH' | 'LOW';
  maxVideoSize?: 'DEFAULT' | '1024';
  flashOptions?: FlashOptions;
}

/**
 * Response for RemoteControlDevices API.
 */
export declare interface RemoteControlDevicesResponse {
  sessions: RemoteControlSessionResult[];
}

/**
 * The result of starting a remote control session on one device. Corresponds
 * to RemoteControlDevicesResponse.SessionResult in host_service.proto.
 */
export declare interface RemoteControlSessionResult {
  deviceId: string;
  /** The ACID session URL. Absent when the session could not be started. */
  sessionUrl?: string;
  /** Why the session could not be started. Absent on success. */
  errorMessage?: string;
}

/**
 * Represents the data needed for the host detail page overview tab.
 */
export declare interface HostOverviewPageData {
  readonly headerInfo: HostHeaderInfo;
  readonly overviewContent: HostOverview;
}

/**
 * Per-device outcome status for ReinitializeDevices.
 */
export type DeviceReinitializeStatus =
  | 'STATUS_UNSPECIFIED'
  | 'ACCEPTED'
  | 'SKIPPED'
  | 'NOT_FOUND';

/**
 * What the lab server did with one device in ReinitializeDevices.
 */
export declare interface DeviceReinitializeResult {
  readonly deviceId: string;
  readonly status: DeviceReinitializeStatus;
  readonly message: string;
}

/**
 * Why a ReinitializeDevices request reached no lab server that could take it.
 */
export type ReinitializeFailureReason =
  | 'REASON_UNSPECIFIED'
  | 'LAB_SERVER_UNREACHABLE'
  | 'LAB_SERVER_OUTDATED'
  | 'LAB_SERVER_NO_DEVICE_CONFIG';

/**
 * Request-level failure for ReinitializeDevices.
 */
export declare interface ReinitializeFailure {
  readonly reason: ReinitializeFailureReason;
  readonly message: string;
}

/**
 * Response for ReinitializeDevices API.
 */
export declare interface ReinitializeDevicesResponse {
  readonly results?: DeviceReinitializeResult[];
  readonly failure?: ReinitializeFailure;
}

// The remote control and reinitialize request and response types above mirror
// host_service.proto.
