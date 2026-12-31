import {InjectionToken} from '@angular/core';
import {Observable} from 'rxjs';
import {
  ApplyDeviceConfigTemplateRequest,
  ApplyDeviceConfigTemplateResponse,
  BatchGetDeviceDimensionConfigsRequest,
  BatchGetDeviceDimensionConfigsResponse,
  BatchGetDeviceWifiConfigsRequest,
  BatchGetDeviceWifiConfigsResponse,
  BatchGetHostWifiConfigsRequest,
  BatchGetHostWifiConfigsResponse,
  BatchUpdateDeviceConfigsRequest,
  BatchUpdateDeviceConfigsResponse,
  BatchUpdateDeviceDimensionConfigsRequest,
  BatchUpdateDeviceDimensionConfigsResponse,
  BatchUpdateDeviceWifiConfigsRequest,
  BatchUpdateDeviceWifiConfigsResponse,
  BatchUpdateHostWifiConfigsRequest,
  BatchUpdateHostWifiConfigsResponse,
  CheckDeviceConfigPermissionResult,
  DeviceConfig,
  GetBatchConfigDimensionKeySuggestionsRequest,
  GetBatchConfigDimensionKeySuggestionsResponse,
  GetBatchConfigDimensionStateRequest,
  GetBatchConfigDimensionStateResponse,
  GetBatchConfigOptionsRequest,
  GetBatchConfigOptionsResponse,
  GetBatchDeviceConfigStateRequest,
  GetBatchDeviceConfigStateResponse,
  GetDeviceConfigResult,
  GetDeviceConfigTemplateDriftRequest,
  GetDeviceConfigTemplateDriftResponse,
  GetDeviceConfigTemplateResponse,
  GetDeviceDimensionConfigRequest,
  GetDeviceDimensionConfigResponse,
  GetDimensionValueSuggestionsRequest,
  GetDimensionValueSuggestionsResponse,
  GetHostWifiConfigRequest,
  GetHostWifiConfigResponse,
  GetWifiSuggestionsRequest,
  GetWifiSuggestionsResponse,
  PreviewBatchDeviceConfigUpdateRequest,
  PreviewBatchDeviceConfigUpdateResponse,
  PreviewBatchDeviceDimensionConfigUpdateRequest,
  PreviewBatchDeviceDimensionConfigUpdateResponse,
  PreviewBatchHostWifiConfigUpdateRequest,
  PreviewBatchHostWifiConfigUpdateResponse,
  RecommendedWifi,
  UpdateDeviceConfigRequest,
  UpdateDeviceConfigResult,
  UpdateDeviceConfigTemplateRequest,
  UpdateDeviceConfigTemplateResponse,
  UpdateDeviceDimensionConfigRequest,
  UpdateDeviceDimensionConfigResponse,
  UpdateHostWifiConfigRequest,
  UpdateHostWifiConfigResponse,
} from '../../models/device_config_models';
import {
  ApplyHostDefaultDeviceConfigRequest,
  ApplyHostDefaultDeviceConfigResponse,
  BatchUpdateHostConfigsRequest,
  BatchUpdateHostConfigsResponse,
  CheckHostConfigPermissionResult,
  GetBatchHostConfigStateRequest,
  GetBatchHostConfigStateResponse,
  GetHostConfigResult,
  GetHostDefaultDeviceConfigDriftRequest,
  GetHostDefaultDeviceConfigDriftResponse,
  PreviewBatchHostConfigUpdateRequest,
  PreviewBatchHostConfigUpdateResponse,
  SwitchHostToPerDeviceConfigRequest,
  SwitchHostToPerDeviceConfigResponse,
  UnlockHostPropertiesResponse,
  UpdateHostConfigRequest,
  UpdateHostConfigResult,
} from '../../models/host_config_models';

/**
 * Injection token for the ConfigService.
 */
export const CONFIG_SERVICE = new InjectionToken<ConfigService>(
  'ConfigService',
);

/**
 * Abstract class defining the contract for configuration management operations
 * for both devices and host defaults.
 */
export abstract class ConfigService {
  // ===== Device Config Methods =====

  /**
   * Retrieves the configuration for a specific device.
   * Also returns metadata about host management.
   * @param deviceId The unique identifier of the device.
   * @param hostName The host name to disambiguate devices with same ID under different hosts.
   * @return An Observable emitting the device configuration result.
   */
  abstract getDeviceConfig(
    deviceId: string,
    hostName: string, // hostName is required to disambiguate devices.
  ): Observable<GetDeviceConfigResult>;

  /**
   * Checks if the current authenticated user has permission to write/modify
   * the configuration of the specified device.
   * @param deviceId The unique identifier of the device.
   * @return An Observable emitting the permission check result.
   */
  abstract checkDeviceConfigPermission(
    deviceId: string,
    universe?: string,
  ): Observable<CheckDeviceConfigPermissionResult>;

  /**
   * Updates the configuration for a specific device.
   * This method handles self-lockout prevention checks on the backend.
   * @param request The update request object.
   * @return An Observable emitting the result of the update operation.
   */
  abstract updateDeviceConfig(
    request: UpdateDeviceConfigRequest,
  ): Observable<UpdateDeviceConfigResult>;

  /**
   * Retrieves a list of recommended Wi-Fi networks.
   * @return An Observable emitting the list of recommended Wi-Fi configurations.
   */
  abstract getRecommendedWifi(): Observable<RecommendedWifi[]>;

  /**
   * Retrieves candidate Wi-Fi networks (curated presets in 1P; fleet-in-use networks
   * ranked by deviceCount descending in ATS).
   * @param request Optional request object.
   * @return An Observable emitting candidate Wi-Fi networks.
   */
  abstract getWifiSuggestions(
    request?: GetWifiSuggestionsRequest,
  ): Observable<GetWifiSuggestionsResponse>;

  /**
   * Retrieves current Wi-Fi configurations and writability for the selected devices.
   * @param request The batch request containing device IDs.
   * @return An Observable emitting device Wi-Fi configs and writability.
   */
  abstract batchGetDeviceWifiConfigs(
    request: BatchGetDeviceWifiConfigsRequest,
  ): Observable<BatchGetDeviceWifiConfigsResponse>;

  /**
   * Updates the default Wi-Fi configuration across the selected devices.
   * @param request The batch update request with target device IDs and Wi-Fi configuration.
   * @return An Observable emitting per-device update errors.
   */
  abstract batchUpdateDeviceWifiConfigs(
    request: BatchUpdateDeviceWifiConfigsRequest,
  ): Observable<BatchUpdateDeviceWifiConfigsResponse>;

  /**
   * Retrieves the configured Wi-Fi of a host and the networks configured on
   * other hosts. ATS only.
   */
  abstract getHostWifiConfig(
    request: GetHostWifiConfigRequest,
  ): Observable<GetHostWifiConfigResponse>;

  /** Sets or removes the Wi-Fi of a host. ATS only. */
  abstract updateHostWifiConfig(
    request: UpdateHostWifiConfigRequest,
  ): Observable<UpdateHostWifiConfigResponse>;

  /**
   * Retrieves the configured Wi-Fi of the selected hosts grouped by network,
   * and the networks configured on hosts outside the selection. ATS only.
   */
  abstract batchGetHostWifiConfigs(
    request: BatchGetHostWifiConfigsRequest,
  ): Observable<BatchGetHostWifiConfigsResponse>;

  /**
   * Previews setting or clearing Wi-Fi on the selected hosts: the hosts that
   * would change, grouped by what changes, and how many already match. ATS
   * only.
   */
  abstract previewBatchHostWifiConfigUpdate(
    request: PreviewBatchHostWifiConfigUpdateRequest,
  ): Observable<PreviewBatchHostWifiConfigUpdateResponse>;

  /**
   * Sets or clears Wi-Fi on the selected hosts. ATS only.
   * @return An Observable emitting the updated hosts and per-host errors.
   */
  abstract batchUpdateHostWifiConfigs(
    request: BatchUpdateHostWifiConfigsRequest,
  ): Observable<BatchUpdateHostWifiConfigsResponse>;

  /**
   * Retrieves batch configuration availability, curated dimension shortcuts,
   * and custom-dimension policy for the selection toolbar menu.
   * @param request Optional request object.
   * @return An Observable emitting the batch configuration options response.
   */
  abstract getBatchConfigOptions(
    request?: GetBatchConfigOptionsRequest,
  ): Observable<GetBatchConfigOptionsResponse>;

  /**
   * Retrieves dimension key suggestions for Step 1 of custom batch dimension
   * configuration along with dimension names blocked from manual editing.
   * @param request The batch dimension key suggestions request.
   * @return An Observable emitting suggested keys and blocked dimension names.
   */
  abstract getBatchConfigDimensionKeySuggestions(
    request: GetBatchConfigDimensionKeySuggestionsRequest,
  ): Observable<GetBatchConfigDimensionKeySuggestionsResponse>;

  /**
   * Retrieves fleet-wide candidate value-sets for a specific dimension target.
   * @param request The dimension value suggestions request.
   * @return An Observable emitting candidate value-sets.
   */
  abstract getDimensionValueSuggestions(
    request: GetDimensionValueSuggestionsRequest,
  ): Observable<GetDimensionValueSuggestionsResponse>;

  /**
   * Retrieves current values and writability for selected devices under a dimension target.
   * @param request The batch get device dimension configs request.
   * @return An Observable emitting per-device dimension configurations.
   */
  abstract batchGetDeviceDimensionConfigs(
    request: BatchGetDeviceDimensionConfigsRequest,
  ): Observable<BatchGetDeviceDimensionConfigsResponse>;

  /**
   * Replaces the value-set for a specific dimension target across selected devices.
   * @param request The batch update device dimension configs request.
   * @return An Observable emitting per-device update errors.
   */
  abstract batchUpdateDeviceDimensionConfigs(
    request: BatchUpdateDeviceDimensionConfigsRequest,
  ): Observable<BatchUpdateDeviceDimensionConfigsResponse>;

  /**
   * Retrieves what the Choose action step of the batch dimension wizard shows
   * for the selected devices and one dimension: the devices grouped by their
   * current values, and the values to suggest.
   */
  abstract getBatchConfigDimensionState(
    request: GetBatchConfigDimensionStateRequest,
  ): Observable<GetBatchConfigDimensionStateResponse>;

  /**
   * Previews setting or removing one dimension on the selected devices: the
   * devices whose values would change, grouped by what changes, and how many
   * already match.
   */
  abstract previewBatchDeviceDimensionConfigUpdate(
    request: PreviewBatchDeviceDimensionConfigUpdateRequest,
  ): Observable<PreviewBatchDeviceDimensionConfigUpdateResponse>;

  // ===== Device Config Template Methods (ATS only) =====

  /**
   * Retrieves the controller's device config template along with curated keys,
   * existing controller candidate keys, blocked dimension names, and drift counts.
   */
  abstract getDeviceConfigTemplate(): Observable<GetDeviceConfigTemplateResponse>;

  /**
   * Replaces the controller's device config template and returns the key-level
   * diff against the previous template.
   */
  abstract updateDeviceConfigTemplate(
    request: UpdateDeviceConfigTemplateRequest,
  ): Observable<UpdateDeviceConfigTemplateResponse>;

  /**
   * Retrieves, for each requested dimension, the existing devices whose
   * values differ from the saved template, grouped by their current values.
   */
  abstract getDeviceConfigTemplateDrift(
    request: GetDeviceConfigTemplateDriftRequest,
  ): Observable<GetDeviceConfigTemplateDriftResponse>;

  /**
   * Applies template values to the explicitly selected devices, one entry per
   * dimension.
   */
  abstract applyDeviceConfigTemplate(
    request: ApplyDeviceConfigTemplateRequest,
  ): Observable<ApplyDeviceConfigTemplateResponse>;

  // ===== Single Device Dimensions Methods (ATS only) =====

  /**
   * Retrieves the configured dimensions of a device along with curated keys,
   * existing controller candidate keys, and blocked dimension names.
   */
  abstract getDeviceDimensionConfig(
    request: GetDeviceDimensionConfigRequest,
  ): Observable<GetDeviceDimensionConfigResponse>;

  /**
   * Replaces the configured supported and required dimensions of a device.
   */
  abstract updateDeviceDimensionConfig(
    request: UpdateDeviceDimensionConfigRequest,
  ): Observable<UpdateDeviceDimensionConfigResponse>;

  // ===== Host Config Methods =====

  /**
   * Retrieves the default DeviceConfig set at the host level.
   * @param hostName The name of the host.
   * @return An Observable emitting the host's default DeviceConfig, or null if not set.
   */
  abstract getHostDefaultDeviceConfig(
    hostName: string,
  ): Observable<DeviceConfig | null>;

  /**
   * Retrieves the configuration and UI control status for a specific host.
   * @param hostName The name of the host.
   * @return An Observable emitting the host configuration result.
   */
  abstract getHostConfig(hostName: string): Observable<GetHostConfigResult>;

  /**
   * Checks if the current authenticated user has permission to write/modify
   * the configuration of the specified host.
   * @param hostName The name of the host.
   * @return An Observable emitting the permission check result.
   */
  abstract checkHostConfigPermission(
    hostName: string,
    universe?: string,
  ): Observable<CheckHostConfigPermissionResult>;

  /**
   * Updates the configuration for a specific host.
   * This method handles self-lockout prevention checks on the backend.
   * @param request The update request object.
   * @return An Observable emitting the result of the update operation.
   */
  abstract updateHostConfig(
    request: UpdateHostConfigRequest,
  ): Observable<UpdateHostConfigResult>;

  /**
   * Unlocks the host properties for a specific host by disabling Config Pusher management.
   * @param hostName The name of the host.
   * @return An Observable emitting the result of the unlock operation.
   */
  abstract unlockHostProperties(
    hostName: string,
  ): Observable<UnlockHostPropertiesResponse>;

  // ===== 1P Batch and Host Default Config Methods (1P only) =====

  /**
   * Returns current state and blocked groups for a 1P batch device config
   * field.
   */
  abstract getBatchDeviceConfigState(
    request: GetBatchDeviceConfigStateRequest,
  ): Observable<GetBatchDeviceConfigStateResponse>;

  /**
   * Previews a 1P batch device config change grouped by diff without writing.
   */
  abstract previewBatchDeviceConfigUpdate(
    request: PreviewBatchDeviceConfigUpdateRequest,
  ): Observable<PreviewBatchDeviceConfigUpdateResponse>;

  /** Applies a 1P batch device config change to the selected devices. */
  abstract batchUpdateDeviceConfigs(
    request: BatchUpdateDeviceConfigsRequest,
  ): Observable<BatchUpdateDeviceConfigsResponse>;

  /**
   * Returns current state and blocked groups for a 1P batch host config target.
   */
  abstract getBatchHostConfigState(
    request: GetBatchHostConfigStateRequest,
  ): Observable<GetBatchHostConfigStateResponse>;

  /** Previews a 1P batch host config change grouped by diff without writing. */
  abstract previewBatchHostConfigUpdate(
    request: PreviewBatchHostConfigUpdateRequest,
  ): Observable<PreviewBatchHostConfigUpdateResponse>;

  /** Applies a 1P batch host config change to the selected hosts. */
  abstract batchUpdateHostConfigs(
    request: BatchUpdateHostConfigsRequest,
  ): Observable<BatchUpdateHostConfigsResponse>;

  /**
   * Compares a host's saved default device config against devices on that host.
   */
  abstract getHostDefaultDeviceConfigDrift(
    request: GetHostDefaultDeviceConfigDriftRequest,
  ): Observable<GetHostDefaultDeviceConfigDriftResponse>;

  /**
   * Applies selected items from a host's saved default device config to
   * devices.
   */
  abstract applyHostDefaultDeviceConfig(
    request: ApplyHostDefaultDeviceConfigRequest,
  ): Observable<ApplyHostDefaultDeviceConfigResponse>;

  /**
   * Copies a shared host's default device config and switches to per-device
   * mode.
   */
  abstract switchHostToPerDeviceConfig(
    request: SwitchHostToPerDeviceConfigRequest,
  ): Observable<SwitchHostToPerDeviceConfigResponse>;
}
