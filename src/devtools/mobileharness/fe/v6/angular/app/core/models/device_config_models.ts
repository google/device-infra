/**
 * @fileoverview Data models for the Device Configuration feature.
 * These interfaces define the shape of data used by the ConfigService
 * and the Device Configuration UI components.
 */

import {WritePermissionResult} from './action_common';


/**
 * Represents a single dimension name-value pair.
 * A device dimension is defined by a name and a corresponding value.
 */
export declare interface DeviceDimension {
  name: string;
  value: string;
}

/**
 * Defines who can control and use a device.
 */
export declare interface PermissionInfo {
  /**
   * List of users or groups who have full control over the device,
   * including changing its configuration.
   * Usernames are typically without domain. Group names are as defined in the system.
   */
  owners?: string[];
  /**
   * List of users or groups who are allowed to execute tests on the device.
   */
  executors?: string[];
}

/**
 * Configuration for the device's default Wi-Fi network.
 */
export declare interface WifiConfig {
  /**
   * Type of Wi-Fi configuration.
   * 'none': No default Wi-Fi is set.
   * 'pre-configured': Uses a known network from a predefined list.
   * 'custom': Uses a custom SSID and PSK.
   */
  type: 'none' | 'pre-configured' | 'custom';
  /** The network name (SSID). Relevant for 'pre-configured' and 'custom'. */
  ssid: string;
  /** The password (PSK) for the network. Relevant for 'custom'. */
  psk: string;
  /** Whether the network is hidden (does not broadcast its SSID). */
  scanSsid: boolean;
  /** Whether a non-empty password (PSK) is stored for this network. */
  hasPsk?: boolean;
}

/**
 * Represents a recommended Wi-Fi network configuration.
 */
export declare interface RecommendedWifi {
  ssid: string;
  psk: string;
}

/**
 * The response object for fetching recommended Wi-Fi networks.
 */
export declare interface GetRecommendedWifiResponse {
  recommendations: RecommendedWifi[];
}

/**
 * Settings related to device stability and reboot behavior during testing.
 */
export declare interface StabilitySettings {
  /**
   * The maximum number of consecutive test failures on this device
   * before the device is rebooted.
   */
  maxConsecutiveFail?: number;
  /**
   * The maximum number of tests (passed or failed) that can run on this device
   * between reboots.
   */
  maxConsecutiveTest?: number;
}

/**
 * The core interface representing the complete device configuration displayed
 * in the UI.
 */
export declare interface DeviceConfig {
  permissions?: PermissionInfo;
  wifi?: WifiConfig;
  dimensions?: {
    /**
     * Dimensions that describe the device's capabilities or attributes.
     * Jobs can request these to target devices.
     */
    supported?: DeviceDimension[];
    /**
     * Dimensions that a job MUST specify to be allocated this device.
     * Used to reserve devices for specific pools or purposes.
     */
    required?: DeviceDimension[];
  };
  settings?: StabilitySettings;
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
 * Defines which parts of the DeviceConfig are visible and editable in the UI.
 */
export declare interface DeviceConfigUiStatus {
  permissions: PartStatus;
  wifi: PartStatus;
  dimensions: PartStatus;
  settings: PartStatus;
}

/**
 * The result object returned when fetching a device's configuration.
 */
export declare interface GetDeviceConfigResult {
  /** The device's configuration, or null if no config is set. */
  deviceConfig: DeviceConfig | null;
  /** True if the device inherits its base configuration from the host. */
  isHostManaged: boolean;
  /** The name of the host the device is connected to. */
  hostName?: string;
  /**
   * The UI status for the device configuration sections.
   * If omitted or partially provided, the frontend assumes visible=true and editable=true by default.
   */
  uiStatus?: Partial<DeviceConfigUiStatus>;
  /** Whether the caller can edit this device's configuration (1P only). */
  editAccess?: ConfigEditAccess;
  /** Where the returned deviceConfig values come from (1P only). */
  origin?: DeviceConfigOrigin;
  /** Summary of the host's default or overriding Wi-Fi network (1P only). */
  hostDefaultWifi?: HostWifiSummary;
  /** Config Pusher management scope on the device's host (1P only). */
  hostConfigPusherScope?: ConfigPusherScope;
  /** Link to the Config Pusher source files for the host (1P only). */
  hostConfigSourceUrl?: string;
  /** Source path recorded for a generated device configuration (1P only). */
  generatedSourcePath?: string;
  /** Curated dimensions offered in the dimension editor (1P only). */
  curatedDimensions?: ConfigurableDimension[];
  /** Dimension names that cannot be edited in the console (1P only). */
  blockedDimensionNames?: string[];
  /** Whether the host has a stored default device config (1P only). */
  hasHostDefaultConfig?: boolean;
  /** Authenticated caller username (1P only). */
  userName?: string;
  /** Whether the device has a volatile ID that can change across reconnects (1P only). */
  hasVolatileId?: boolean;
}

/**
 * The result object returned when checking device config permissions.
 */
export declare interface CheckDeviceConfigPermissionResult extends WritePermissionResult {}

/**
 * Error code for update operations matching config_service.proto UpdateError.Code.
 */
export type UpdateErrorCode =
  | 'CODE_UNSPECIFIED'
  | 'SELF_LOCKOUT_DETECTED'
  | 'PERMISSION_DENIED'
  | 'VALIDATION_ERROR'
  | 'UNKNOWN'
  | 'CONFIRMATION_REQUIRED'
  | 'PUBLIC_ACCESS_DETECTED';

/**
 * Error details for update operations matching config_service.proto UpdateError.
 */
export declare interface UpdateError {
  code: UpdateErrorCode;
  message?: string;
}

/**
 * The result object returned after attempting to update a device's
 * configuration.
 */
export declare interface UpdateDeviceConfigResult {
  /** True if the update operation was successful. */
  success: boolean;
  /** Details about the error if the update failed. */
  error?: UpdateError;
}

/**
 * Enum representing the distinct sections of the device configuration dialog.
 */
export enum ConfigSection {
  DEVICE_CONFIG_SECTION_UNKNOWN = 'DEVICE_CONFIG_SECTION_UNKNOWN',
  PERMISSIONS = 'PERMISSIONS',
  WIFI = 'WIFI',
  DIMENSIONS = 'DIMENSIONS',
  STABILITY = 'STABILITY',
  ALL = 'ALL',
}

/**
 * Options for device and host configuration update requests.
 * Aligns with config_resources.proto UpdateOptions.
 */
export declare interface UpdateOptions {
  overrideSelfLockout?: boolean;
  /** Allows saving a change that opens access to all users when checked. */
  overridePublicAccess?: boolean;
  /** Rejects changes that open access to all users unless overridden. */
  checkPublicAccess?: boolean;
}

/**
 * Interface for the request object used when updating a device's configuration.
 */
export declare interface UpdateDeviceConfigRequest {
  id: string;
  config: DeviceConfig;
  section?: ConfigSection;
  options?: UpdateOptions;
  universe?: string;
  /** Sections to update in one write; takes precedence over section (1P only). */
  sections?: ConfigSection[];
  /** Host name used to disambiguate the device across hosts (1P only). */
  hostName?: string;
  /** Copies the host's default device Wi-Fi on the server when updating Wi-Fi (1P only). */
  copyHostDefaultWifi?: boolean;
}



/**
 * Change classification for a selected device in a batch configuration dialog.
 * Aligns with config_service.proto DeviceConfigChangeStatus.
 */
export enum DeviceConfigChangeStatus {
  DEVICE_CONFIG_CHANGE_STATUS_UNSPECIFIED = 'DEVICE_CONFIG_CHANGE_STATUS_UNSPECIFIED',
  /**
   * The device configuration can be modified by the current user, and no
   * target value was supplied in the request yet (Step 1 initial load).
   */
  DEVICE_CONFIG_CHANGE_STATUS_WRITABLE = 'DEVICE_CONFIG_CHANGE_STATUS_WRITABLE',
  /**
   * The device is writable and its current configuration differs from the
   * requested target configuration (Step 2 review).
   */
  DEVICE_CONFIG_CHANGE_STATUS_WILL_UPDATE = 'DEVICE_CONFIG_CHANGE_STATUS_WILL_UPDATE',
  /**
   * The device is writable and its current configuration already matches the
   * requested target configuration (Step 2 review). No write is needed.
   */
  DEVICE_CONFIG_CHANGE_STATUS_ALREADY_MATCHES = 'DEVICE_CONFIG_CHANGE_STATUS_ALREADY_MATCHES',
  /**
   * The device configuration cannot be modified by the current user (e.g.
   * locked by host-level configuration, Config Pusher, insufficient
   * permission, or per-device config read failure).
   */
  DEVICE_CONFIG_CHANGE_STATUS_READ_ONLY = 'DEVICE_CONFIG_CHANGE_STATUS_READ_ONLY',
}

/**
 * Default Wi-Fi network parameters on a device in batch Wi-Fi operations.
 * Unlike single-device WifiConfig, carries no legacy UI "type" field.
 * Aligns with config_service.proto DeviceWifi.
 */
export declare interface DeviceWifi {
  /** Wi-Fi network name (SSID). Empty when no default Wi-Fi is configured. */
  ssid: string;
  /** Password (PSK) for the Wi-Fi network. Empty for open networks. */
  psk?: string;
  /** True if the network hides its SSID and requires active scanning. */
  scanSsid?: boolean;
}

/**
 * Clears the default Wi-Fi network on the target devices.
 * Aligns with config_service.proto ClearDeviceWifi.
 */
export declare interface ClearDeviceWifi {}

/**
 * Target Wi-Fi state to preview or apply in a batch operation.
 * Aligns with config_service.proto TargetDeviceWifi.
 */
export declare interface TargetDeviceWifi {
  /** Removes default_wifi from the target devices (sets Wi-Fi to None). */
  clearWifi?: ClearDeviceWifi;
  /** Sets default_wifi to this network on the target devices. */
  wifi?: DeviceWifi;
}

/**
 * Indicates the network comes from the curated credential store (1P),
 * where fleet-wide device counts do not apply.
 * Aligns with config_service.proto GetWifiSuggestionsResponse.CuratedWifiPreset.
 */
export declare interface CuratedWifiPreset {}

/**
 * Indicates the network is aggregated from active device configurations
 * in the fleet (ATS), carrying the fleet usage count.
 * Aligns with config_service.proto GetWifiSuggestionsResponse.FleetWifiInUse.
 */
export declare interface FleetWifiInUse {
  deviceCount?: number;
}

/**
 * A candidate Wi-Fi network available to pick from in batch Wi-Fi operations.
 * Aligns with config_service.proto GetWifiSuggestionsResponse.CandidateWifi.
 */
export declare interface CandidateWifi {
  /** Network credentials (ssid, psk, scan_ssid). */
  wifi: DeviceWifi;
  curatedPreset?: CuratedWifiPreset;
  fleetInUse?: FleetWifiInUse;
}

/**
 * Request for GetWifiSuggestions.
 * Aligns with config_service.proto GetWifiSuggestionsRequest.
 */
export declare interface GetWifiSuggestionsRequest {}

/**
 * Response for GetWifiSuggestions.
 * Aligns with config_service.proto GetWifiSuggestionsResponse.
 */
export declare interface GetWifiSuggestionsResponse {
  candidateWifis?: CandidateWifi[];
}

/**
 * Identifies a target device in batch configuration operations.
 * Both deviceId and hostName are provided so the backend can disambiguate
 * and evaluate devices with unrecognizable or non-unique device IDs.
 * Aligns with config_service.proto DeviceTarget.
 */
export declare interface DeviceTarget {
  deviceId: string;
  hostName?: string;
}

/**
 * Current Wi-Fi configuration and change status for a single selected device.
 * Aligns with config_service.proto BatchGetDeviceWifiConfigsResponse.DeviceWifiConfigEntry.
 */
export declare interface DeviceWifiConfigEntry {
  deviceId: string;
  /** Current default Wi-Fi configuration (empty ssid if unconfigured). */
  currentWifi?: DeviceWifi;
  /** Change status for this device. */
  status: DeviceConfigChangeStatus;
  /** Explanation when status is DEVICE_CONFIG_CHANGE_STATUS_READ_ONLY. */
  readOnlyReason?: string;
  /** Host name of the lab the device connects to. */
  hostName?: string;
}

/**
 * Request for BatchGetDeviceWifiConfigs.
 * Aligns with config_service.proto BatchGetDeviceWifiConfigsRequest.
 */
export declare interface BatchGetDeviceWifiConfigsRequest {
  devices: DeviceTarget[];
  target?: TargetDeviceWifi;
}

/**
 * Response for BatchGetDeviceWifiConfigs.
 * Aligns with config_service.proto BatchGetDeviceWifiConfigsResponse.
 */
export declare interface BatchGetDeviceWifiConfigsResponse {
  entries?: DeviceWifiConfigEntry[];
}

/**
 * Selects which dimension list in composite_dimension is read or updated.
 * Aligns with config_service.proto DimensionList.
 */
export enum DimensionList {
  DIMENSION_LIST_UNSPECIFIED = 'DIMENSION_LIST_UNSPECIFIED',
  DIMENSION_LIST_SUPPORTED = 'DIMENSION_LIST_SUPPORTED',
  DIMENSION_LIST_REQUIRED = 'DIMENSION_LIST_REQUIRED',
}

/**
 * Metadata for a configurable dimension in the selection toolbar.
 * Aligns with config_service.proto ConfigurableDimension.
 */
export declare interface ConfigurableDimension {
  /** Dimension name in DeviceConfig (e.g. "recovery", "skip_suw_app", "pool"). */
  dimensionName: string;
  /** Which dimension list in composite_dimension this entry configures. */
  dimensionList: DimensionList;
  /** Operator-facing description rendered in dimension pickers. */
  description?: string;
}

/**
 * Request for GetBatchConfigOptions.
 * Aligns with config_service.proto GetBatchConfigOptionsRequest.
 */
export declare interface GetBatchConfigOptionsRequest {}

/**
 * Response for GetBatchConfigOptions.
 * Aligns with config_service.proto GetBatchConfigOptionsResponse.
 */
export declare interface GetBatchConfigOptionsResponse {
  enabled?: boolean;
  dimensions: ConfigurableDimension[];
  allowCustomDimensions: boolean;
}

/**
 * A suggested dimension key available for batch configuration.
 * Aligns with config_service.proto GetBatchConfigDimensionKeySuggestionsResponse.DimensionKeySuggestion.
 */
export declare interface DimensionKeySuggestion {
  dimensionName: string;
  selectedDeviceCount: number;
  fleetDeviceCount: number;
  description?: string;
}

/**
 * Request for GetBatchConfigDimensionKeySuggestions.
 * Aligns with config_service.proto GetBatchConfigDimensionKeySuggestionsRequest.
 */
export declare interface GetBatchConfigDimensionKeySuggestionsRequest {
  devices: DeviceTarget[];
  dimensionList: DimensionList;
}

/**
 * Response for GetBatchConfigDimensionKeySuggestions.
 * Aligns with config_service.proto GetBatchConfigDimensionKeySuggestionsResponse.
 */
export declare interface GetBatchConfigDimensionKeySuggestionsResponse {
  suggestions?: DimensionKeySuggestion[];
  blockedDimensionNames?: string[];
}

/**
 * A distinct value-set available as a one-click suggestion.
 * Aligns with config_service.proto GetDimensionValueSuggestionsResponse.CandidateDimensionValue.
 */
export declare interface CandidateDimensionValue {
  values: string[];
  deviceCount: number;
  /**
   * Number of devices other than the request's targetDeviceId configured with
   * this exact value-set (equal to deviceCount when targetDeviceId is unset).
   */
  usedOnOtherDevicesCount?: number;
}

/**
 * Request for GetDimensionValueSuggestions.
 * Aligns with config_service.proto GetDimensionValueSuggestionsRequest.
 */
export declare interface GetDimensionValueSuggestionsRequest {
  dimensionName: string;
  dimensionList: DimensionList;
  /**
   * Optional device being configured in a single-device dialog. When set,
   * candidates leave this device out.
   */
  targetDeviceId?: string;
}

/**
 * Response for GetDimensionValueSuggestions.
 * Aligns with config_service.proto GetDimensionValueSuggestionsResponse.
 */
export declare interface GetDimensionValueSuggestionsResponse {
  candidateValues?: CandidateDimensionValue[];
}

/**
 * Clears all entries for the target dimension key from composite_dimension.
 * Aligns with config_service.proto ClearDimensionValues.
 */
export declare interface ClearDimensionValues {}

/**
 * A set of dimension values to assign to a dimension key.
 * Aligns with config_service.proto DimensionValueList.
 */
export declare interface DimensionValueList {
  values: string[];
}

/**
 * Target dimension value state to preview or apply in a batch operation.
 * Aligns with config_service.proto TargetDimensionValues.
 */
export declare interface TargetDimensionValues {
  clearValues?: ClearDimensionValues;
  valueList?: DimensionValueList;
}

/**
 * Current value-set and change status for a single selected device.
 * Aligns with config_service.proto BatchGetDeviceDimensionConfigsResponse.DeviceDimensionConfigEntry.
 */
export declare interface DeviceDimensionConfigEntry {
  deviceId: string;
  values?: string[];
  status: DeviceConfigChangeStatus;
  readOnlyReason?: string;
  hostName?: string;
}

/**
 * Request for BatchGetDeviceDimensionConfigs.
 * Aligns with config_service.proto BatchGetDeviceDimensionConfigsRequest.
 */
export declare interface BatchGetDeviceDimensionConfigsRequest {
  devices: DeviceTarget[];
  dimensionName: string;
  dimensionList: DimensionList;
  target?: TargetDimensionValues;
}

/**
 * Response for BatchGetDeviceDimensionConfigs.
 * Aligns with config_service.proto BatchGetDeviceDimensionConfigsResponse.
 */
export declare interface BatchGetDeviceDimensionConfigsResponse {
  entries?: DeviceDimensionConfigEntry[];
}

/**
 * Request for BatchUpdateDeviceDimensionConfigs.
 * Aligns with config_service.proto BatchUpdateDeviceDimensionConfigsRequest.
 */
export declare interface BatchUpdateDeviceDimensionConfigsRequest {
  devices: DeviceTarget[];
  dimensionName: string;
  dimensionList: DimensionList;
  target: TargetDimensionValues;
}

/**
 * A single device target that failed during BatchUpdateDeviceDimensionConfigs.
 * Aligns with config_service.proto BatchDimensionFailure.
 */
export declare interface BatchDimensionFailure {
  device?: DeviceTarget;
  error?: UpdateError;
}

/**
 * Response for BatchUpdateDeviceDimensionConfigs.
 * Aligns with config_service.proto BatchUpdateDeviceDimensionConfigsResponse.
 */
export declare interface BatchUpdateDeviceDimensionConfigsResponse {
  /** Legacy per-device map keyed by deviceId; prefer updatedCount/failures. */
  errors?: Record<string, UpdateError>;
  updatedCount?: number;
  failures?: BatchDimensionFailure[];
}

/**
 * Request for GetBatchConfigDimensionState.
 * Aligns with config_service.proto GetBatchConfigDimensionStateRequest.
 */
export declare interface GetBatchConfigDimensionStateRequest {
  devices: DeviceTarget[];
  dimensionName: string;
  dimensionList: DimensionList;
}

/**
 * Selected devices that share the same current values for a dimension.
 * Aligns with config_service.proto BatchDimensionValueGroup.
 */
export declare interface BatchDimensionValueGroup {
  /** Current values of the devices (empty when the dimension is not set). */
  values?: string[];
  /** Whether the values equal the device config template values (ATS). */
  matchesTemplate?: boolean;
  /** Number of distinct hosts the devices connect to. */
  hostCount?: number;
  /** Devices in the group. */
  devices?: DeviceTarget[];
}

/**
 * A value-set offered for one-click reuse.
 * Aligns with config_service.proto DimensionValueSuggestion.
 */
export declare interface DimensionValueSuggestion {
  /** Complete value-set for the dimension. */
  values?: string[];
  /** Number of devices outside the selection configured with these values. */
  usedOnOtherDevicesCount?: number;
}

/**
 * Response for GetBatchConfigDimensionState. `read_only_devices` of the proto
 * is 1P only (always empty in ATS) and is not modelled.
 * Aligns with config_service.proto GetBatchConfigDimensionStateResponse.
 */
export declare interface GetBatchConfigDimensionStateResponse {
  /**
   * Selected devices grouped by their current values: groups with values
   * first (a group matching the device config template first, then larger
   * groups first), the group without the dimension last.
   */
  groups?: BatchDimensionValueGroup[];
  /**
   * Device config template values for the dimension. Set only in ATS, when
   * the template sets the dimension and no group already has those values.
   */
  templateSuggestion?: DimensionValueSuggestion;
  /**
   * Value-sets used on devices outside the selection, most used first. Never
   * repeats the values of `groups` or `templateSuggestion`.
   */
  otherValueSuggestions?: DimensionValueSuggestion[];
  /**
   * Selected devices that cannot be updated, grouped by reason and owner or
   * managing source (1P only; always empty in ATS).
   */
  blockedGroups?: ConfigBlockedGroup[];
}

/**
 * Request for PreviewBatchDeviceDimensionConfigUpdate.
 * Aligns with config_service.proto PreviewBatchDeviceDimensionConfigUpdateRequest.
 */
export declare interface PreviewBatchDeviceDimensionConfigUpdateRequest {
  devices: DeviceTarget[];
  dimensionName: string;
  dimensionList: DimensionList;
  target: TargetDimensionValues;
}

/**
 * Selected devices that share the same current values for a dimension, with
 * what applying the target changes.
 * Aligns with config_service.proto BatchDimensionChangeGroup.
 */
export declare interface BatchDimensionChangeGroup {
  /** Current values that the target keeps. */
  keptValues?: string[];
  /** Current values that applying the target removes. */
  removedValues?: string[];
  /** Target values that applying the target adds. */
  addedValues?: string[];
  /** Number of distinct hosts the devices connect to. */
  hostCount?: number;
  /** Devices in the group. */
  devices?: DeviceTarget[];
}

/**
 * Response for PreviewBatchDeviceDimensionConfigUpdate. `read_only_devices`
 * of the proto is 1P only (always empty in ATS) and is not modelled.
 * Aligns with config_service.proto PreviewBatchDeviceDimensionConfigUpdateResponse.
 */
export declare interface PreviewBatchDeviceDimensionConfigUpdateResponse {
  /**
   * Selected devices whose values would change, grouped by their current
   * values, largest group first.
   */
  groups?: BatchDimensionChangeGroup[];
  /** Number of selected devices that already have the target. */
  alreadyMatchesCount?: number;
  /**
   * Selected devices that cannot be updated, grouped by reason and owner or
   * managing source (1P only; always empty in ATS).
   */
  blockedGroups?: ConfigBlockedGroup[];
}

/**
 * Request for BatchUpdateDeviceWifiConfigs.
 * Aligns with config_service.proto BatchUpdateDeviceWifiConfigsRequest.
 */
export declare interface BatchUpdateDeviceWifiConfigsRequest {
  devices: DeviceTarget[];
  target: TargetDeviceWifi;
}

/**
 * Response for BatchUpdateDeviceWifiConfigs.
 * Maps failed device_id to its corresponding UpdateError.
 * An empty map indicates all target devices succeeded.
 * Aligns with config_service.proto BatchUpdateDeviceWifiConfigsResponse.
 */
export declare interface BatchUpdateDeviceWifiConfigsResponse {
  errors?: Record<string, UpdateError>;
}

/**
 * A configured dimension key with its values.
 * Aligns with config_service.proto ConfiguredDimension.
 */
export declare interface ConfiguredDimension {
  /** Dimension key name (e.g. "recovery", "skip_suw_app", "pool"). */
  name: string;
  /** Which dimension list the key belongs to (supported or required). */
  dimensionList: DimensionList;
  /** Non-empty list of configured values for the key. */
  values: string[];
}

/**
 * A dimension of the controller-wide device config template.
 * Aligns with config_service.proto TemplateDimension.
 */
export declare interface TemplateDimension {
  /** Dimension key name. */
  name: string;
  /** Which dimension list the key belongs to (supported or required). */
  dimensionList: DimensionList;
  /** Non-empty list of template values for the key. */
  values: string[];
  /**
   * Number of existing devices whose configured values for (name,
   * dimensionList) differ from values.
   */
  differingDeviceCount?: number;
}

/**
 * Controller-wide template copied once into a new device's configuration when
 * it first connects.
 * Aligns with config_service.proto DeviceConfigTemplate.
 */
export declare interface DeviceConfigTemplate {
  dimensions?: TemplateDimension[];
}

/**
 * An existing dimension key discovered across device configurations on the
 * controller, offered for key autocomplete.
 * Aligns with config_service.proto ConfigDimensionKey.
 */
export declare interface ConfigDimensionKey {
  /** Dimension key name. */
  dimensionName: string;
  /** Which dimension list the key appears in. */
  dimensionList: DimensionList;
  /** Number of devices that configure the key in dimensionList. */
  deviceCount?: number;
}

/**
 * Request for GetDeviceConfigTemplate.
 * Aligns with config_service.proto GetDeviceConfigTemplateRequest.
 */
export declare interface GetDeviceConfigTemplateRequest {}

/**
 * Response for GetDeviceConfigTemplate.
 * Aligns with config_service.proto GetDeviceConfigTemplateResponse.
 */
export declare interface GetDeviceConfigTemplateResponse {
  /** Saved template with per-dimension differing device counts. */
  deviceConfigTemplate?: DeviceConfigTemplate;
  /** Curated dimension keys offered first when adding a dimension. */
  curatedDimensions?: ConfigurableDimension[];
  /** Existing dimension keys on the controller. */
  candidateKeys?: ConfigDimensionKey[];
  /** Dimension names that operators cannot configure manually. */
  blockedDimensionNames?: string[];
  /** Number of devices on the controller. */
  deviceCount?: number;
}

/**
 * Request for UpdateDeviceConfigTemplate.
 * Aligns with config_service.proto UpdateDeviceConfigTemplateRequest.
 */
export declare interface UpdateDeviceConfigTemplateRequest {
  /** Full desired template. An empty list clears the template. */
  dimensions: ConfiguredDimension[];
}

/**
 * A dimension-level difference between the previous and the saved template.
 * Aligns with config_service.proto TemplateDimensionChange.
 */
export declare interface TemplateDimensionChange {
  /** Dimension key name. */
  name: string;
  /** Which dimension list the change targets. */
  dimensionList: DimensionList;
  /** Values present in both the previous and the saved template. */
  keptValues?: string[];
  /** Values removed from the previous template. */
  removedValues?: string[];
  /** Values added in the saved template. */
  addedValues?: string[];
  /**
   * Number of existing devices whose configured values differ from the saved
   * template values for this dimension.
   */
  differingDeviceCount?: number;
}

/**
 * Response for UpdateDeviceConfigTemplate.
 * Aligns with config_service.proto UpdateDeviceConfigTemplateResponse.
 */
export declare interface UpdateDeviceConfigTemplateResponse {
  /** Saved template with per-dimension differing device counts. */
  deviceConfigTemplate?: DeviceConfigTemplate;
  /** Dimension-level changes between the previous and the saved template. */
  changes?: TemplateDimensionChange[];
  /** Number of distinct devices that differ on at least one dimension in changes. */
  changeDifferingDeviceCount?: number;
}

/**
 * Identifies one dimension (key and list) in template drift queries.
 * Aligns with config_service.proto TemplateDimensionTarget.
 */
export declare interface TemplateDimensionTarget {
  /** Dimension key name. */
  name: string;
  /** Which dimension list the key belongs to. */
  dimensionList: DimensionList;
}

/**
 * Request for GetDeviceConfigTemplateDrift.
 * Aligns with config_service.proto GetDeviceConfigTemplateDriftRequest.
 */
export declare interface GetDeviceConfigTemplateDriftRequest {
  /**
   * Dimensions to inspect: one from "N devices differ", or every changed
   * dimension after saving the template. Must be non-empty.
   */
  dimensions: TemplateDimensionTarget[];
}

/**
 * Devices that share the same current values for a dimension, with the
 * difference between those values and the template values.
 * Aligns with config_service.proto TemplateDriftGroup.
 */
export declare interface TemplateDriftGroup {
  /** Current values that the template values keep. */
  keptValues?: string[];
  /** Current values that applying the template removes. */
  removedValues?: string[];
  /** Template values that applying the template adds. */
  addedValues?: string[];
  /** Number of distinct hosts the devices connect to. */
  hostCount?: number;
  /** Devices in the group. */
  devices?: DeviceTarget[];
}

/**
 * Drift of existing controller devices against the saved template for one
 * dimension.
 * Aligns with config_service.proto TemplateDimensionDrift.
 */
export declare interface TemplateDimensionDrift {
  /** Dimension key name. */
  name: string;
  /** Which dimension list the key belongs to. */
  dimensionList: DimensionList;
  /**
   * Values the template gives a new device for the dimension (empty when the
   * template does not set the dimension).
   */
  templateValues?: string[];
  /**
   * Devices whose values differ from templateValues, grouped by current
   * values, largest group first.
   */
  groups?: TemplateDriftGroup[];
  /** Number of devices whose values already match templateValues. */
  alreadyMatchesCount?: number;
}

/**
 * Response for GetDeviceConfigTemplateDrift.
 * Aligns with config_service.proto GetDeviceConfigTemplateDriftResponse.
 */
export declare interface GetDeviceConfigTemplateDriftResponse {
  /** One drift result per requested dimension, in request order. */
  drifts?: TemplateDimensionDrift[];
}

/**
 * Template values to apply for one dimension on selected devices.
 * Aligns with config_service.proto TemplateDimensionApply.
 */
export declare interface TemplateDimensionApply {
  /** Dimension key name. */
  name: string;
  /** Which dimension list the key belongs to. */
  dimensionList: DimensionList;
  /** Values to set (empty removes the dimension from the devices). */
  values: string[];
  /** Devices selected for this dimension. */
  devices: DeviceTarget[];
}

/**
 * Request for ApplyDeviceConfigTemplate.
 * Aligns with config_service.proto ApplyDeviceConfigTemplateRequest.
 */
export declare interface ApplyDeviceConfigTemplateRequest {
  /** One entry per dimension. Dimensions not listed are left untouched. */
  applies: TemplateDimensionApply[];
}

/**
 * Outcome of applying one dimension.
 * Aligns with config_service.proto TemplateDimensionApplyResult.
 */
export declare interface TemplateDimensionApplyResult {
  /** Dimension key name. */
  name: string;
  /** Which dimension list the key belongs to. */
  dimensionList: DimensionList;
  /** Legacy list of updated device IDs; prefer updatedCount. */
  updatedDeviceIds?: string[];
  /** Legacy errors map keyed by deviceId; prefer failures. */
  errors?: Record<string, UpdateError>;
  /** Number of distinct target devices updated for this dimension. */
  updatedCount?: number;
  /** Targets that failed to update, carrying (deviceId, hostName). */
  failures?: BatchDimensionFailure[];
}

/**
 * Response for ApplyDeviceConfigTemplate.
 * Aligns with config_service.proto ApplyDeviceConfigTemplateResponse.
 */
export declare interface ApplyDeviceConfigTemplateResponse {
  /** One result per requested dimension, in request order. */
  results?: TemplateDimensionApplyResult[];
}

/**
 * Request for GetDeviceDimensionConfig.
 * Aligns with config_service.proto GetDeviceDimensionConfigRequest.
 */
export declare interface GetDeviceDimensionConfigRequest {
  /** Device identifier (serial or control ID). */
  deviceId: string;
  /** Optional host name to disambiguate non-unique device IDs. */
  hostName?: string;
}

/**
 * Response for GetDeviceDimensionConfig.
 * Aligns with config_service.proto GetDeviceDimensionConfigResponse.
 */
export declare interface GetDeviceDimensionConfigResponse {
  /** Device identifier. */
  deviceId?: string;
  /** Host name of the lab server managing the device. */
  hostName?: string;
  /** Configured supported and required dimensions. */
  dimensions?: ConfiguredDimension[];
  /** Curated dimension keys offered first when adding a dimension. */
  curatedDimensions?: ConfigurableDimension[];
  /** Existing dimension keys on the controller for key autocomplete. */
  candidateKeys?: ConfigDimensionKey[];
  /** Dimension names that operators cannot configure manually. */
  blockedDimensionNames?: string[];
}

/**
 * Request for UpdateDeviceDimensionConfig.
 * Aligns with config_service.proto UpdateDeviceDimensionConfigRequest.
 */
export declare interface UpdateDeviceDimensionConfigRequest {
  /** Device identifier (serial or control ID). */
  deviceId: string;
  /** Optional host name to disambiguate non-unique device IDs. */
  hostName?: string;
  /**
   * Full desired configured supported and required dimensions. Keys omitted
   * here are removed.
   */
  dimensions: ConfiguredDimension[];
}

/**
 * Response for UpdateDeviceDimensionConfig.
 * Aligns with config_service.proto UpdateDeviceDimensionConfigResponse.
 */
export declare interface UpdateDeviceDimensionConfigResponse {
  /** Saved configured supported and required dimensions. */
  dimensions?: ConfiguredDimension[];
}

/**
 * A Wi-Fi network configured on other hosts, offered for one-click reuse.
 * Aligns with config_service.proto CandidateHostWifi.
 */
export declare interface CandidateHostWifi {
  /** Network credentials (ssid, psk, scan_ssid). */
  wifi: DeviceWifi;
  /** Number of hosts, other than the hosts being configured, that use it. */
  usedOnOtherHostsCount?: number;
}

/**
 * Request for GetHostWifiConfig.
 * Aligns with config_service.proto GetHostWifiConfigRequest.
 */
export declare interface GetHostWifiConfigRequest {
  hostName: string;
}

/**
 * Response for GetHostWifiConfig. A host that is not found or whose
 * configuration cannot be loaded fails the request.
 * Aligns with config_service.proto GetHostWifiConfigResponse.
 */
export declare interface GetHostWifiConfigResponse {
  hostName?: string;
  /** Configured Wi-Fi of the host (empty ssid when not set). */
  currentWifi?: DeviceWifi;
  /** Networks configured on other hosts, most used first. */
  candidateWifis?: CandidateHostWifi[];
}

/**
 * Request for UpdateHostWifiConfig.
 * Aligns with config_service.proto UpdateHostWifiConfigRequest.
 */
export declare interface UpdateHostWifiConfigRequest {
  hostName: string;
  target: TargetDeviceWifi;
}

/**
 * Response for UpdateHostWifiConfig.
 * Aligns with config_service.proto UpdateHostWifiConfigResponse.
 */
export declare interface UpdateHostWifiConfigResponse {
  /** Saved Wi-Fi of the host (empty ssid after clearing). */
  currentWifi?: DeviceWifi;
}

/**
 * Hosts that share the same configured Wi-Fi.
 * Aligns with config_service.proto HostWifiGroup.
 */
export declare interface HostWifiGroup {
  /** Configured Wi-Fi of the hosts (empty ssid when not set). */
  currentWifi?: DeviceWifi;
  hostNames?: string[];
}

/**
 * Hosts that a Wi-Fi change affects in the same way, with what it changes.
 * The values are labels to show: a network name, "Password", "New password"
 * or "Hidden". No password is included.
 * Aligns with config_service.proto HostWifiChangeGroup.
 */
export declare interface HostWifiChangeGroup {
  /** What the hosts keep. */
  keptValues?: string[];
  /** What the change removes from the hosts. */
  removedValues?: string[];
  /** What the change adds to the hosts. */
  addedValues?: string[];
  hostNames?: string[];
}

/**
 * Request for BatchGetHostWifiConfigs.
 * Aligns with config_service.proto BatchGetHostWifiConfigsRequest.
 */
export declare interface BatchGetHostWifiConfigsRequest {
  hostNames: string[];
}

/**
 * Response for BatchGetHostWifiConfigs.
 * Aligns with config_service.proto BatchGetHostWifiConfigsResponse.
 */
export declare interface BatchGetHostWifiConfigsResponse {
  /** Selected hosts grouped by configured Wi-Fi, largest group first. */
  groups?: HostWifiGroup[];
  /** Networks configured on hosts outside the selection, most used first. */
  candidateWifis?: CandidateHostWifi[];
}

/**
 * Request for PreviewBatchHostWifiConfigUpdate.
 * Aligns with config_service.proto PreviewBatchHostWifiConfigUpdateRequest.
 */
export declare interface PreviewBatchHostWifiConfigUpdateRequest {
  hostNames: string[];
  target: TargetDeviceWifi;
}

/**
 * Response for PreviewBatchHostWifiConfigUpdate.
 * Aligns with config_service.proto PreviewBatchHostWifiConfigUpdateResponse.
 */
export declare interface PreviewBatchHostWifiConfigUpdateResponse {
  /** Hosts whose Wi-Fi would change, grouped by what changes. */
  groups?: HostWifiChangeGroup[];
  /** Number of selected hosts whose Wi-Fi already matches the target. */
  alreadyMatchesCount?: number;
}

/**
 * Request for BatchUpdateHostWifiConfigs.
 * Aligns with config_service.proto BatchUpdateHostWifiConfigsRequest.
 */
export declare interface BatchUpdateHostWifiConfigsRequest {
  hostNames: string[];
  target: TargetDeviceWifi;
}

/**
 * Response for BatchUpdateHostWifiConfigs.
 * Aligns with config_service.proto BatchUpdateHostWifiConfigsResponse.
 */
export declare interface BatchUpdateHostWifiConfigsResponse {
  /** Hosts updated successfully. */
  updatedHostNames?: string[];
  /** Errors keyed by host name. Empty when every selected host succeeded. */
  errors?: Record<string, UpdateError>;
}

/**
 * Reason a device or host configuration cannot be updated in 1P.
 * Aligns with config_service.proto ConfigBlockedReason.
 */
export type ConfigBlockedReason =
  | 'CONFIG_BLOCKED_REASON_UNSPECIFIED'
  | 'CONFIG_BLOCKED_REASON_NO_PERMISSION'
  | 'CONFIG_BLOCKED_REASON_HOST_SHARED_CONFIG'
  | 'CONFIG_BLOCKED_REASON_CONFIG_PUSHER'
  | 'CONFIG_BLOCKED_REASON_SAME_ID_ON_OTHER_HOST'
  | 'CONFIG_BLOCKED_REASON_NOT_REPORTED'
  | 'CONFIG_BLOCKED_REASON_UNSUPPORTED_DEVICE_ID'
  | 'CONFIG_BLOCKED_REASON_LOAD_FAILED'
  | 'CONFIG_BLOCKED_REASON_PRINCIPAL_LIMIT'
  | 'CONFIG_BLOCKED_REASON_VOLATILE_DEVICE_ID'
  | 'CONFIG_BLOCKED_REASON_NO_HOST_PERMISSION';

/**
 * Devices or hosts that cannot be updated for the same reason and source.
 * Aligns with config_service.proto ConfigBlockedGroup.
 */
export declare interface ConfigBlockedGroup {
  reason: ConfigBlockedReason;
  contacts?: string[];
  managingHostName?: string;
  configSourceUrl?: string;
  devices?: DeviceTarget[];
  hostNames?: string[];
}

/**
 * How a principal change affects unrestricted access on a target.
 * Aligns with config_service.proto PublicAccessChange.
 */
export type PublicAccessChange =
  | 'PUBLIC_ACCESS_CHANGE_UNSPECIFIED'
  | 'PUBLIC_ACCESS_CHANGE_OPENS_CONFIGURATION'
  | 'PUBLIC_ACCESS_CHANGE_OPENS_TESTS'
  | 'PUBLIC_ACCESS_CHANGE_OPENS_CONFIGURATION_AND_TESTS'
  | 'PUBLIC_ACCESS_CHANGE_CLOSES';

/**
 * Edit-access metadata for a single device or host configuration.
 * Aligns with config_service.proto ConfigEditAccess.
 */
export declare interface ConfigEditAccess {
  editable: boolean;
  reason?: ConfigBlockedReason;
  contacts?: string[];
  managingHostName?: string;
  configSourceUrl?: string;
}

/**
 * Origin of the effective device configuration returned by GetDeviceConfig.
 * Aligns with config_service.proto DeviceConfigOrigin.
 */
export type DeviceConfigOrigin =
  | 'DEVICE_CONFIG_ORIGIN_UNSPECIFIED'
  | 'DEVICE_CONFIG_ORIGIN_STORED'
  | 'DEVICE_CONFIG_ORIGIN_HOST_SHARED'
  | 'DEVICE_CONFIG_ORIGIN_FOLLOWS_HOST_DEFAULT'
  | 'DEVICE_CONFIG_ORIGIN_NOT_STORED';

/**
 * Config Pusher management scope on a 1P host.
 * Aligns with config_service.proto ConfigPusherScope.
 */
export type ConfigPusherScope =
  | 'CONFIG_PUSHER_SCOPE_UNSPECIFIED'
  | 'CONFIG_PUSHER_SCOPE_NONE'
  | 'CONFIG_PUSHER_SCOPE_DEFAULT'
  | 'CONFIG_PUSHER_SCOPE_SSH_ONLY'
  | 'CONFIG_PUSHER_SCOPE_SSH_AND_HOST_PROPERTY'
  | 'CONFIG_PUSHER_SCOPE_INVALID_MODE';

/**
 * Summary of a host's default or overriding Wi-Fi network for a device dialog.
 * Aligns with config_service.proto HostWifiSummary.
 */
export declare interface HostWifiSummary {
  ssid: string;
  scanSsid?: boolean;
  hasPsk?: boolean;
  /** Password (PSK), populated only when the caller may edit the host config. */
  psk?: string;
  overridesDevice?: boolean;
}

/**
 * A list of user or group principals.
 * Aligns with config_service.proto PrincipalList.
 */
export declare interface PrincipalList {
  principals: string[];
}

/**
 * A principal and the number of targets where it appears.
 * Aligns with config_service.proto PrincipalUsage.
 */
export declare interface PrincipalUsage {
  principal: string;
  targetCount: number;
}

/**
 * Current principal state across the updatable targets of a batch operation.
 * Aligns with config_service.proto BatchPrincipalState.
 */
export declare interface BatchPrincipalState {
  usages?: PrincipalUsage[];
  emptyCount?: number;
  unclaimedCount?: number;
  sharedList?: PrincipalList;
  candidatePrincipals?: PrincipalUsage[];
}

/**
 * Operation to apply to an owner, executor, or host admin list.
 * Aligns with config_service.proto BatchPrincipalChange.
 */
export declare interface BatchPrincipalChange {
  add?: PrincipalList;
  remove?: PrincipalList;
  replaceAll?: PrincipalList;
}

/**
 * Updatable devices or hosts sharing the same current Wi-Fi configuration.
 * Aligns with config_service.proto BatchWifiGroup.
 */
export declare interface BatchWifiGroup {
  ssid: string;
  scanSsid?: boolean;
  hasPsk?: boolean;
  /** Password (PSK) for the group's updatable targets, when available. */
  psk?: string;
  hostCount?: number;
  devices?: DeviceTarget[];
  hostNames?: string[];
}

/**
 * Marks a Wi-Fi suggestion from the curated preset list.
 * Aligns with config_service.proto BatchWifiCuratedPreset.
 */
export type BatchWifiCuratedPreset = Record<string, never>;

/**
 * Marks a Wi-Fi suggestion from selected hosts' default device Wi-Fi.
 * Aligns with config_service.proto BatchWifiHostDefaultSource.
 */
export declare interface BatchWifiHostDefaultSource {
  hostCount: number;
}

/**
 * Marks a Wi-Fi suggestion in use across devices.
 * Aligns with config_service.proto BatchWifiFleetInUse.
 */
export declare interface BatchWifiFleetInUse {
  deviceCount: number;
}

/**
 * Suggested Wi-Fi network for a 1P batch Wi-Fi dialog.
 * Aligns with config_service.proto BatchWifiSuggestion.
 */
export declare interface BatchWifiSuggestion {
  wifi: DeviceWifi;
  hasPsk?: boolean;
  curatedPreset?: BatchWifiCuratedPreset;
  hostDefault?: BatchWifiHostDefaultSource;
  fleetInUse?: BatchWifiFleetInUse;
}

/**
 * Current Wi-Fi state across the updatable targets of a batch operation.
 * Aligns with config_service.proto BatchWifiState.
 */
export declare interface BatchWifiState {
  groups?: BatchWifiGroup[];
  suggestions?: BatchWifiSuggestion[];
}

/**
 * Updatable devices sharing the same effective reboot limits.
 * Aligns with config_service.proto BatchRebootLimitGroup.
 */
export declare interface BatchRebootLimitGroup {
  maxConsecutiveFail: number;
  maxConsecutiveTest: number;
  hostCount?: number;
  devices?: DeviceTarget[];
}

/**
 * Current reboot-limit state across the updatable devices of a batch operation.
 * Aligns with config_service.proto BatchRebootLimitState.
 */
export declare interface BatchRebootLimitState {
  minValue: number;
  maxValue: number;
  defaultMaxConsecutiveFail: number;
  defaultMaxConsecutiveTest: number;
  groups?: BatchRebootLimitGroup[];
}

/**
 * Reboot-limit update; unset fields keep each device's current value.
 * Aligns with config_service.proto BatchRebootLimitChange.
 */
export declare interface BatchRebootLimitChange {
  maxConsecutiveFail?: number;
  maxConsecutiveTest?: number;
}

/**
 * Updatable devices or hosts whose configuration changes in the same way.
 * Aligns with config_service.proto BatchConfigChangeGroup.
 */
export declare interface BatchConfigChangeGroup {
  keptValues?: string[];
  removedValues?: string[];
  addedValues?: string[];
  hostCount?: number;
  devices?: DeviceTarget[];
  hostNames?: string[];
  removesCallerAccess?: boolean;
  publicAccessChange?: PublicAccessChange;
  sharedHostConfig?: boolean;
  sharedDeviceCount?: number;
}

/**
 * Per-device failure returned by a 1P batch or host-level device update.
 * Aligns with config_service.proto BatchDeviceConfigFailure.
 */
export declare interface BatchDeviceConfigFailure {
  device?: DeviceTarget;
  error?: UpdateError;
  retryable?: boolean;
}

/**
 * Field configured by the 1P batch device configuration RPCs.
 * Aligns with config_service.proto BatchDeviceConfigField.
 */
export type BatchDeviceConfigField =
  | 'BATCH_DEVICE_CONFIG_FIELD_UNSPECIFIED'
  | 'BATCH_DEVICE_CONFIG_FIELD_OWNERS'
  | 'BATCH_DEVICE_CONFIG_FIELD_EXECUTORS'
  | 'BATCH_DEVICE_CONFIG_FIELD_WIFI'
  | 'BATCH_DEVICE_CONFIG_FIELD_REBOOT_LIMITS';

/**
 * Request for GetBatchDeviceConfigState (1P only).
 * Aligns with config_service.proto GetBatchDeviceConfigStateRequest.
 */
export declare interface GetBatchDeviceConfigStateRequest {
  devices: DeviceTarget[];
  field: BatchDeviceConfigField;
}

/**
 * Response for GetBatchDeviceConfigState (1P only).
 * Aligns with config_service.proto GetBatchDeviceConfigStateResponse.
 */
export declare interface GetBatchDeviceConfigStateResponse {
  updatableCount: number;
  blockedGroups?: ConfigBlockedGroup[];
  principals?: BatchPrincipalState;
  wifi?: BatchWifiState;
  rebootLimits?: BatchRebootLimitState;
}

/**
 * Change to preview or apply in a 1P batch device configuration operation.
 * Aligns with config_service.proto BatchDeviceConfigChange.
 */
export declare interface BatchDeviceConfigChange {
  owners?: BatchPrincipalChange;
  executors?: BatchPrincipalChange;
  wifi?: TargetDeviceWifi;
  rebootLimits?: BatchRebootLimitChange;
}

/**
 * Request for PreviewBatchDeviceConfigUpdate (1P only).
 * Aligns with config_service.proto PreviewBatchDeviceConfigUpdateRequest.
 */
export declare interface PreviewBatchDeviceConfigUpdateRequest {
  devices: DeviceTarget[];
  change: BatchDeviceConfigChange;
}

/**
 * Response for PreviewBatchDeviceConfigUpdate (1P only).
 * Aligns with config_service.proto PreviewBatchDeviceConfigUpdateResponse.
 */
export declare interface PreviewBatchDeviceConfigUpdateResponse {
  groups?: BatchConfigChangeGroup[];
  alreadyMatchesCount: number;
  blockedGroups?: ConfigBlockedGroup[];
}

/**
 * Request for BatchUpdateDeviceConfigs (1P only).
 * Aligns with config_service.proto BatchUpdateDeviceConfigsRequest.
 */
export declare interface BatchUpdateDeviceConfigsRequest {
  devices: DeviceTarget[];
  change: BatchDeviceConfigChange;
  acknowledgesAccessLoss?: boolean;
  acknowledgesPublicAccess?: boolean;
}

/**
 * Response for BatchUpdateDeviceConfigs (1P only).
 * Aligns with config_service.proto BatchUpdateDeviceConfigsResponse.
 */
export declare interface BatchUpdateDeviceConfigsResponse {
  updatedCount: number;
  failures?: BatchDeviceConfigFailure[];
}
