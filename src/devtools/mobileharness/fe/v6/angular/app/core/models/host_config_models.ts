/**
 * @fileoverview Data models for the Host Configuration feature.
 */

import {WritePermissionResult} from './action_common';
import {
  BatchConfigChangeGroup,
  BatchDeviceConfigFailure,
  BatchPrincipalChange,
  BatchPrincipalState,
  BatchWifiState,
  ConfigBlockedGroup,
  ConfigEditAccess,
  ConfigPusherScope,
  ConfigurableDimension,
  DeviceConfig,
  ConfigSection as DeviceConfigSection,
  DeviceConfigUiStatus,
  DeviceTarget,
  DimensionList,
  TargetDeviceWifi,
  UpdateError,
  UpdateOptions,
} from './device_config_models';

export type {UpdateOptions};

/**
 * Permissions for the host.
 */
export declare interface HostPermissions {
  hostAdmins: string[]; // Users/groups who can edit this host config
}

/**
 * Interface for a select option with label and value.
 */
export declare interface SelectOption {
  label: string;
  value: string;
}

/**
 * Device configuration mode for the host.
 */
export type DeviceConfigMode =
  | 'DEVICE_CONFIG_MODE_UNSPECIFIED'
  | 'PER_DEVICE'
  | 'SHARED';

/**
 * Specifications for Maneki device detection.
 */
export declare interface ManekiSpec {
  type: string;
  macAddress: string;
}

/**
 * SSH device discovery entry.
 * Aligns with config_resources.proto DeviceDiscoverySettings.OverSshDevice.
 */
export declare interface OverSshDevice {
  ipAddress: string;
  username: string;
  password: string;
  sshDeviceType: string;
  /** SSH port in the range 1 to 65535. Defaults to 22 when unset. */
  port?: number;
  /** Whether a non-empty SSH password is stored for this entry. */
  hasPassword?: boolean;
}

/**
 * Settings for device discovery.
 */
export declare interface DeviceDiscoverySettings {
  monitoredDeviceUuids: string[];
  testbedUuids: string[];
  miscDeviceUuids: string[];
  overTcpIps: string[];
  overSshDevices: OverSshDevice[];
  manekiSpecs: ManekiSpec[];
}

/**
 * Represents a single host property key-value pair.
 */
export declare interface HostProperty {
  key: string;
  value: string;
}

/**
 * The main interface for host configuration.
 */
export declare interface HostConfig {
  permissions: HostPermissions;
  deviceConfigMode: DeviceConfigMode;
  deviceConfig?: DeviceConfig; // Optional to match JSON omission
  hostProperties: HostProperty[]; // Array of key-value pairs
  deviceDiscovery: DeviceDiscoverySettings;
}

/**
 * Describes the editability of a visible part.
 */
export declare interface Editability {
  editable?: boolean;
  // Message explaining why editable is false.
  reason?: string;
}

/**
 * Represents the UI control status of a single configuration part.
 */
export declare interface PartStatus {
  // True if the part should be visible in the UI.
  visible?: boolean;
  // Details about editability, only relevant and expected if visible is true.
  editability?: Editability;
}

/**
 * Defines the UI status for the Host Properties section.
 */
export declare interface HostPropertiesUiStatus {
  // Status of the Host Properties section as a whole.
  // visible: controls if the section is shown.
  // editability.editable: controls if the "Add Property" button is enabled.
  sectionStatus: PartStatus;

  // Optional overrides for the editability of specific HostProperty items,
  // keyed by their index in the HostConfig.hostProperties array.
  // Items NOT in this map are considered editable by default.
  itemEditabilityOverrides?: {[index: number]: Editability};

  // Indicates if this section can be unlocked.
  unlockable?: boolean;
  // Prompt message to show to the user when they attempt to unlock.
  unlockPrompt?: string;
}

/**
 * Request to unlock host properties.
 */
export declare interface UnlockHostPropertiesRequest {
  hostName: string;
}

/**
 * Response of unlocking host properties.
 */
export declare interface UnlockHostPropertiesResponse {
  success: boolean;
  error?: UpdateError;
}

/**
 * Defines the UI status for the Device Config section within Host Config.
 */
export declare interface HostDeviceConfigUiStatus {
  // Status of the 'Device Configs' section/group as a whole.
  sectionStatus: PartStatus;

  // Status of the specific sub-sections (Permissions, Wifi, etc.).
  subSections: Partial<DeviceConfigUiStatus>;
}

/**
 * Defines which parts of the HostConfig are visible and editable in the Lab Console UI.
 * This is derived from the backend's management mode and host type.
 */
export declare interface HostConfigUiStatus {
  // Corresponds to parts within the HOST_PERMISSIONS section
  hostAdmins: PartStatus;

  // Corresponds to the DEVICE_CONFIG_MODE section
  deviceConfigMode: PartStatus;

  // Corresponds to the DEVICE_CONFIG section
  deviceConfig: HostDeviceConfigUiStatus;

  // Corresponds to the HOST_PROPERTIES section
  hostProperties: HostPropertiesUiStatus;

  // Corresponds to the DEVICE_DISCOVERY section
  deviceDiscovery: PartStatus;
}

/**
 * Indicates that host device counts should not be displayed.
 * Aligns with config_service.proto HostDeviceCountNotShown.
 */
export type HostDeviceCountNotShown = Record<string, never>;

/**
 * Device counts displayed for a host.
 * Aligns with config_service.proto HostDeviceCountShown.
 */
export declare interface HostDeviceCountShown {
  deviceCount: number;
  volatileIdDeviceCount: number;
}

/**
 * Display decision for a host's device counts.
 * Aligns with config_service.proto HostDeviceCountInfo.
 */
export declare interface HostDeviceCountInfo {
  notShown?: HostDeviceCountNotShown;
  shown?: HostDeviceCountShown;
}

/**
 * Result of fetching host configuration.
 */
export declare interface GetHostConfigResult {
  hostConfig?: HostConfig; // Optional as the whole config might be null
  uiStatus: HostConfigUiStatus;
  /** Whether the caller can edit this host's configuration (1P only). */
  editAccess?: ConfigEditAccess;
  /** Config Pusher management scope for this host (1P only). */
  configPusherScope?: ConfigPusherScope;
  /** Link to the Config Pusher source files for this host (1P only). */
  configSourceUrl?: string;
  /** Display decision and counts for devices listed on this host (1P only). */
  deviceCountInfo?: HostDeviceCountInfo;
  /** Curated dimensions offered in the default device config editor (1P only). */
  curatedDimensions?: ConfigurableDimension[];
  /** Dimension names that cannot be edited in the console (1P only). */
  blockedDimensionNames?: string[];
  /** Host property keys that cannot be edited in the console (1P only). */
  blockedPropertyKeys?: string[];
  /** Authenticated caller username (1P only). */
  userName?: string;
}

/**
 * Enum representing the top-level sections (UI tabs) of the HostConfig object for partial updates.
 */
export enum HostConfigSection {
  HOST_CONFIG_SECTION_UNSPECIFIED = 'HOST_CONFIG_SECTION_UNSPECIFIED',
  HOST_PERMISSIONS = 'HOST_PERMISSIONS',
  DEVICE_CONFIG_MODE = 'DEVICE_CONFIG_MODE',
  DEVICE_CONFIG = 'DEVICE_CONFIG',
  HOST_PROPERTIES = 'HOST_PROPERTIES',
  DEVICE_DISCOVERY = 'DEVICE_DISCOVERY',
}

/**
 * Defines the scope of a partial update.
 */
export declare interface HostConfigUpdateScope {
  /** @deprecated Use updateMask instead. */
  section?: HostConfigSection;
  /** @deprecated Use updateMask instead. */
  deviceConfigSection?: DeviceConfigSection;
  updateMask?: {paths: string[]};
}

/**
 * Request to update host configuration.
 */
export declare interface UpdateHostConfigRequest {
  hostName: string;
  config: HostConfig;
  // If scope is omitted, it implies updating all editable parts of the HostConfig
  // based on the user's permissions and the HostConfigUiStatus.
  scope?: HostConfigUpdateScope;
  options?: UpdateOptions;
}

/**
 * Result of updating host configuration.
 */
export declare interface UpdateHostConfigResult {
  success: boolean;
  error?: UpdateError;
}

/**
 * Result of checking host config permission.
 */
export declare interface CheckHostConfigPermissionResult
  extends WritePermissionResult {}

/**
 * The response object for fetching host default device configuration.
 */
export declare interface GetHostDefaultDeviceConfigResponse {
  deviceConfig: DeviceConfig | null;
}

/**
 * Per-host failure returned by a 1P batch host update.
 * Aligns with config_service.proto BatchHostConfigFailure.
 */
export declare interface BatchHostConfigFailure {
  hostName: string;
  error?: UpdateError;
  retryable?: boolean;
}

/**
 * Summary of a host's device config mode and device count in batch host flows.
 * Aligns with config_service.proto BatchHostSummary.
 */
export declare interface BatchHostSummary {
  hostName: string;
  sharedDeviceConfig?: boolean;
  deviceCount?: number;
}

/**
 * Selects host admins in GetBatchHostConfigState.
 * Aligns with config_service.proto BatchHostAdminsTarget.
 */
export type BatchHostAdminsTarget = Record<string, never>;

/**
 * Selects host default device Wi-Fi in GetBatchHostConfigState.
 * Aligns with config_service.proto BatchHostDefaultWifiTarget.
 */
export type BatchHostDefaultWifiTarget = Record<string, never>;

/**
 * Selects host property key suggestions in GetBatchHostConfigState.
 * Aligns with config_service.proto BatchHostPropertyKeysTarget.
 */
export type BatchHostPropertyKeysTarget = Record<string, never>;

/**
 * Selects a single host property key in GetBatchHostConfigState.
 * Aligns with config_service.proto BatchHostPropertyTarget.
 */
export declare interface BatchHostPropertyTarget {
  key: string;
}

/**
 * Suggested host property key with its count among updatable selected hosts.
 * Aligns with config_service.proto BatchHostPropertyKeySuggestion.
 */
export declare interface BatchHostPropertyKeySuggestion {
  key: string;
  selectedHostCount: number;
}

/**
 * Host property key suggestions and blocked keys for batch editing.
 * Aligns with config_service.proto BatchHostPropertyKeysState.
 */
export declare interface BatchHostPropertyKeysState {
  suggestions?: BatchHostPropertyKeySuggestion[];
  blockedPropertyKeys?: string[];
}

/**
 * Updatable hosts sharing the same values for a host property key.
 * Aligns with config_service.proto BatchHostPropertyValueGroup.
 */
export declare interface BatchHostPropertyValueGroup {
  values?: string[];
  hostNames?: string[];
}

/**
 * Suggested value list for a host property key from outside the selection.
 * Aligns with config_service.proto BatchHostPropertyValueSuggestion.
 */
export declare interface BatchHostPropertyValueSuggestion {
  values?: string[];
  hostCount: number;
}

/**
 * Current state of a single host property key across updatable hosts.
 * Aligns with config_service.proto BatchHostPropertyState.
 */
export declare interface BatchHostPropertyState {
  groups?: BatchHostPropertyValueGroup[];
  otherValueSuggestions?: BatchHostPropertyValueSuggestion[];
}

/**
 * Removes all entries for the targeted host property key.
 * Aligns with config_service.proto ClearHostPropertyValues.
 */
export type ClearHostPropertyValues = Record<string, never>;

/**
 * Replaces all entries for the targeted host property key with these values.
 * Aligns with config_service.proto HostPropertyValueList.
 */
export declare interface HostPropertyValueList {
  values: string[];
}

/**
 * Change to a single host property key.
 * Aligns with config_service.proto BatchHostPropertyChange.
 */
export declare interface BatchHostPropertyChange {
  key: string;
  clearValues?: ClearHostPropertyValues;
  valueList?: HostPropertyValueList;
}

/**
 * Request for GetBatchHostConfigState (1P only).
 * Aligns with config_service.proto GetBatchHostConfigStateRequest.
 */
export declare interface GetBatchHostConfigStateRequest {
  hostNames: string[];
  hostAdmins?: BatchHostAdminsTarget;
  defaultWifi?: BatchHostDefaultWifiTarget;
  hostPropertyKeys?: BatchHostPropertyKeysTarget;
  hostProperty?: BatchHostPropertyTarget;
}

/**
 * Response for GetBatchHostConfigState (1P only).
 * Aligns with config_service.proto GetBatchHostConfigStateResponse.
 */
export declare interface GetBatchHostConfigStateResponse {
  updatableCount: number;
  blockedGroups?: ConfigBlockedGroup[];
  hostSummaries?: BatchHostSummary[];
  principals?: BatchPrincipalState;
  wifi?: BatchWifiState;
  hostPropertyKeys?: BatchHostPropertyKeysState;
  hostProperty?: BatchHostPropertyState;
}

/**
 * Change to preview or apply in a 1P batch host configuration operation.
 * Aligns with config_service.proto BatchHostConfigChange.
 */
export declare interface BatchHostConfigChange {
  hostAdmins?: BatchPrincipalChange;
  defaultWifi?: TargetDeviceWifi;
  hostProperty?: BatchHostPropertyChange;
}

/**
 * Request for PreviewBatchHostConfigUpdate (1P only).
 * Aligns with config_service.proto PreviewBatchHostConfigUpdateRequest.
 */
export declare interface PreviewBatchHostConfigUpdateRequest {
  hostNames: string[];
  change: BatchHostConfigChange;
}

/**
 * Response for PreviewBatchHostConfigUpdate (1P only).
 * Aligns with config_service.proto PreviewBatchHostConfigUpdateResponse.
 */
export declare interface PreviewBatchHostConfigUpdateResponse {
  groups?: BatchConfigChangeGroup[];
  alreadyMatchesCount: number;
  blockedGroups?: ConfigBlockedGroup[];
  hostSummaries?: BatchHostSummary[];
}

/**
 * Request for BatchUpdateHostConfigs (1P only).
 * Aligns with config_service.proto BatchUpdateHostConfigsRequest.
 */
export declare interface BatchUpdateHostConfigsRequest {
  hostNames: string[];
  change: BatchHostConfigChange;
  acknowledgesAccessLoss?: boolean;
  acknowledgesPublicAccess?: boolean;
}

/**
 * Response for BatchUpdateHostConfigs (1P only).
 * Aligns with config_service.proto BatchUpdateHostConfigsResponse.
 */
export declare interface BatchUpdateHostConfigsResponse {
  updatedCount: number;
  failures?: BatchHostConfigFailure[];
  /** Devices on updated per-device hosts for follow-up Wi-Fi updates (capped at 1,000). */
  perDeviceWifiTargets?: DeviceTarget[];
  /** Total devices on updated per-device hosts when defaultWifi changed. */
  perDeviceWifiDeviceCount?: number;
}

/**
 * Kind of item in a host's default device configuration.
 * Aligns with config_service.proto HostDefaultConfigItemKind.
 */
export type HostDefaultConfigItemKind =
  | 'HOST_DEFAULT_CONFIG_ITEM_KIND_UNSPECIFIED'
  | 'HOST_DEFAULT_CONFIG_ITEM_KIND_OWNERS'
  | 'HOST_DEFAULT_CONFIG_ITEM_KIND_EXECUTORS'
  | 'HOST_DEFAULT_CONFIG_ITEM_KIND_WIFI'
  | 'HOST_DEFAULT_CONFIG_ITEM_KIND_MAX_CONSECUTIVE_FAIL'
  | 'HOST_DEFAULT_CONFIG_ITEM_KIND_MAX_CONSECUTIVE_TEST'
  | 'HOST_DEFAULT_CONFIG_ITEM_KIND_DIMENSION';

/**
 * Identifies one item in a host's default device configuration.
 * Aligns with config_service.proto HostDefaultConfigItemKey.
 */
export declare interface HostDefaultConfigItemKey {
  kind: HostDefaultConfigItemKind;
  dimensionList?: DimensionList;
  dimensionName?: string;
}

/**
 * Drift between one saved default device config item and devices on the host.
 * Aligns with config_service.proto HostDefaultConfigItemDrift.
 */
export declare interface HostDefaultConfigItemDrift {
  item: HostDefaultConfigItemKey;
  defaultValues?: string[];
  differingDeviceCount: number;
  alreadyMatchesCount: number;
  groups?: BatchConfigChangeGroup[];
  blockedGroups?: ConfigBlockedGroup[];
}

/**
 * Request for GetHostDefaultDeviceConfigDrift (1P only).
 * Aligns with config_service.proto GetHostDefaultDeviceConfigDriftRequest.
 */
export declare interface GetHostDefaultDeviceConfigDriftRequest {
  hostName: string;
  items?: HostDefaultConfigItemKey[];
  includeGroups?: boolean;
}

/**
 * Response for GetHostDefaultDeviceConfigDrift (1P only).
 * Aligns with config_service.proto GetHostDefaultDeviceConfigDriftResponse.
 */
export declare interface GetHostDefaultDeviceConfigDriftResponse {
  deviceCount: number;
  volatileIdDeviceCount: number;
  differingDeviceCount: number;
  items?: HostDefaultConfigItemDrift[];
}

/**
 * One default device config item and the devices to apply it to.
 * Aligns with config_service.proto HostDefaultConfigItemApply.
 */
export declare interface HostDefaultConfigItemApply {
  item: HostDefaultConfigItemKey;
  deviceIds: string[];
}

/**
 * Request for ApplyHostDefaultDeviceConfig (1P only).
 * Aligns with config_service.proto ApplyHostDefaultDeviceConfigRequest.
 */
export declare interface ApplyHostDefaultDeviceConfigRequest {
  hostName: string;
  applies: HostDefaultConfigItemApply[];
  acknowledgesAccessLoss?: boolean;
  acknowledgesPublicAccess?: boolean;
}

/**
 * Per-item update count for ApplyHostDefaultDeviceConfig.
 * Aligns with config_service.proto HostDefaultConfigItemApplyResult.
 */
export declare interface HostDefaultConfigItemApplyResult {
  item: HostDefaultConfigItemKey;
  updatedCount: number;
}

/**
 * Response for ApplyHostDefaultDeviceConfig (1P only).
 * Aligns with config_service.proto ApplyHostDefaultDeviceConfigResponse.
 */
export declare interface ApplyHostDefaultDeviceConfigResponse {
  updatedCount: number;
  itemResults?: HostDefaultConfigItemApplyResult[];
  failures?: BatchDeviceConfigFailure[];
}

/**
 * Request for SwitchHostToPerDeviceConfig (1P only).
 * Aligns with config_service.proto SwitchHostToPerDeviceConfigRequest.
 */
export declare interface SwitchHostToPerDeviceConfigRequest {
  hostName: string;
  validateOnly?: boolean;
}

/**
 * Response for SwitchHostToPerDeviceConfig (1P only).
 * Aligns with config_service.proto SwitchHostToPerDeviceConfigResponse.
 */
export declare interface SwitchHostToPerDeviceConfigResponse {
  switched: boolean;
  deviceCount: number;
  volatileIdDeviceCount: number;
  copyTargetCount: number;
  copiedDeviceCount: number;
  ownedByOthersGroups?: ConfigBlockedGroup[];
  failures?: BatchDeviceConfigFailure[];
  hostUpdateFailed?: boolean;
  hostUpdateError?: UpdateError;
}
