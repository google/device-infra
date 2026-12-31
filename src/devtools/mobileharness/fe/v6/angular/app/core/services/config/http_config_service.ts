import {HttpClient, HttpParams} from '@angular/common/http';
import {inject, Injectable} from '@angular/core';
import {Observable} from 'rxjs';
import {map} from 'rxjs/operators';

import {APP_DATA, AppData} from '../../models/app_data';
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
  GetRecommendedWifiResponse,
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
  GetHostDefaultDeviceConfigResponse,
  PreviewBatchHostConfigUpdateRequest,
  PreviewBatchHostConfigUpdateResponse,
  SwitchHostToPerDeviceConfigRequest,
  SwitchHostToPerDeviceConfigResponse,
  UnlockHostPropertiesResponse,
  UpdateHostConfigRequest,
  UpdateHostConfigResult,
} from '../../models/host_config_models';
import {
  normalizeDeviceConfig,
  normalizeDeviceConfigUiStatus,
} from '../../utils/device_config_utils';
import {normalizeHostConfig as normalize} from '../../utils/host_config_utils';
import {ConfigService} from './config_service';

/** An implementation of the ConfigService that uses HTTP to fetch data. */
@Injectable()
export class HttpConfigService extends ConfigService {
  private readonly appData: AppData = inject(APP_DATA);
  private readonly apiUrl = `${this.appData.labConsoleServerUrl}/v6`;
  private readonly http = inject(HttpClient);

  constructor() {
    super();
  }

  // ===== Device Config Methods =====

  /**
   * Retrieves the configuration for a specific device via HTTP.
   *
   * @param deviceId The unique identifier of the device.
   * @param hostName The host name to disambiguate devices with same ID.
   * @return An Observable emitting the device configuration result.
   */
  override getDeviceConfig(
    deviceId: string,
    hostName: string, // hostName is required to disambiguate devices.
  ): Observable<GetDeviceConfigResult> {
    let params = new HttpParams();
    if (hostName) {
      params = params.set('host_name', hostName);
    }
    return this.http
      .get<GetDeviceConfigResult>(
        `${this.apiUrl}/devices/${encodeURIComponent(deviceId)}/config`,
        {params},
      )
      .pipe(
        map((result) => {
          result.deviceConfig = result.deviceConfig
            ? normalizeDeviceConfig(result.deviceConfig)
            : null;
          result.uiStatus = normalizeDeviceConfigUiStatus(result.uiStatus);
          return result;
        }),
      );
  }

  override checkDeviceConfigPermission(
    deviceId: string,
    universe?: string,
  ): Observable<CheckDeviceConfigPermissionResult> {
    return this.http.post<CheckDeviceConfigPermissionResult>(
      `${this.apiUrl}/devices/${encodeURIComponent(deviceId)}/config:checkConfigPermission`,
      {id: deviceId, universe},
    );
  }

  override updateDeviceConfig(
    request: UpdateDeviceConfigRequest,
  ): Observable<UpdateDeviceConfigResult> {
    return this.http.post<UpdateDeviceConfigResult>(
      `${this.apiUrl}/devices/${encodeURIComponent(request.id)}/config:update`,
      request,
    );
  }

  override getRecommendedWifi(): Observable<RecommendedWifi[]> {
    return this.http
      .get<GetRecommendedWifiResponse>(
        `${this.apiUrl}/configs/wifi/recommendations`,
      )
      .pipe(map((response) => response.recommendations || []));
  }

  override getWifiSuggestions(
    _request?: GetWifiSuggestionsRequest,
  ): Observable<GetWifiSuggestionsResponse> {
    return this.http.get<GetWifiSuggestionsResponse>(
      `${this.apiUrl}/configs/wifi:suggestions`,
    );
  }

  override batchGetDeviceWifiConfigs(
    request: BatchGetDeviceWifiConfigsRequest,
  ): Observable<BatchGetDeviceWifiConfigsResponse> {
    return this.http.post<BatchGetDeviceWifiConfigsResponse>(
      `${this.apiUrl}/devices:batchGetWifiConfigs`,
      request,
    );
  }

  override batchUpdateDeviceWifiConfigs(
    request: BatchUpdateDeviceWifiConfigsRequest,
  ): Observable<BatchUpdateDeviceWifiConfigsResponse> {
    return this.http.post<BatchUpdateDeviceWifiConfigsResponse>(
      `${this.apiUrl}/devices:batchUpdateWifiConfigs`,
      request,
    );
  }

  override getHostWifiConfig(
    request: GetHostWifiConfigRequest,
  ): Observable<GetHostWifiConfigResponse> {
    return this.http.get<GetHostWifiConfigResponse>(
      `${this.apiUrl}/hosts/${encodeURIComponent(request.hostName)}/config/wifi`,
    );
  }

  override updateHostWifiConfig(
    request: UpdateHostWifiConfigRequest,
  ): Observable<UpdateHostWifiConfigResponse> {
    return this.http.post<UpdateHostWifiConfigResponse>(
      `${this.apiUrl}/hosts/${encodeURIComponent(request.hostName)}/config/wifi:update`,
      request,
    );
  }

  override batchGetHostWifiConfigs(
    request: BatchGetHostWifiConfigsRequest,
  ): Observable<BatchGetHostWifiConfigsResponse> {
    return this.http.post<BatchGetHostWifiConfigsResponse>(
      `${this.apiUrl}/hosts:batchGetWifiConfigs`,
      request,
    );
  }

  override previewBatchHostWifiConfigUpdate(
    request: PreviewBatchHostWifiConfigUpdateRequest,
  ): Observable<PreviewBatchHostWifiConfigUpdateResponse> {
    return this.http.post<PreviewBatchHostWifiConfigUpdateResponse>(
      `${this.apiUrl}/hosts:previewBatchWifiConfigUpdate`,
      request,
    );
  }

  override batchUpdateHostWifiConfigs(
    request: BatchUpdateHostWifiConfigsRequest,
  ): Observable<BatchUpdateHostWifiConfigsResponse> {
    return this.http.post<BatchUpdateHostWifiConfigsResponse>(
      `${this.apiUrl}/hosts:batchUpdateWifiConfigs`,
      request,
    );
  }

  override getBatchConfigOptions(
    _request?: GetBatchConfigOptionsRequest,
  ): Observable<GetBatchConfigOptionsResponse> {
    return this.http.get<GetBatchConfigOptionsResponse>(
      `${this.apiUrl}/configs/batch:options`,
    );
  }

  override getBatchConfigDimensionKeySuggestions(
    request: GetBatchConfigDimensionKeySuggestionsRequest,
  ): Observable<GetBatchConfigDimensionKeySuggestionsResponse> {
    return this.http.post<GetBatchConfigDimensionKeySuggestionsResponse>(
      `${this.apiUrl}/configs/dimensions:keySuggestions`,
      request,
    );
  }

  override getDimensionValueSuggestions(
    request: GetDimensionValueSuggestionsRequest,
  ): Observable<GetDimensionValueSuggestionsResponse> {
    let params = new HttpParams()
      .set('dimension_name', request.dimensionName)
      .set('dimension_list', request.dimensionList);
    if (request.targetDeviceId) {
      params = params.set('target_device_id', request.targetDeviceId);
    }
    return this.http.get<GetDimensionValueSuggestionsResponse>(
      `${this.apiUrl}/configs/dimensions:valueSuggestions`,
      {params},
    );
  }

  override batchGetDeviceDimensionConfigs(
    request: BatchGetDeviceDimensionConfigsRequest,
  ): Observable<BatchGetDeviceDimensionConfigsResponse> {
    return this.http.post<BatchGetDeviceDimensionConfigsResponse>(
      `${this.apiUrl}/devices:batchGetDimensionConfigs`,
      request,
    );
  }

  override batchUpdateDeviceDimensionConfigs(
    request: BatchUpdateDeviceDimensionConfigsRequest,
  ): Observable<BatchUpdateDeviceDimensionConfigsResponse> {
    return this.http.post<BatchUpdateDeviceDimensionConfigsResponse>(
      `${this.apiUrl}/devices:batchUpdateDimensionConfigs`,
      request,
    );
  }

  override getBatchConfigDimensionState(
    request: GetBatchConfigDimensionStateRequest,
  ): Observable<GetBatchConfigDimensionStateResponse> {
    return this.http.post<GetBatchConfigDimensionStateResponse>(
      `${this.apiUrl}/configs/dimensions:batchState`,
      request,
    );
  }

  override previewBatchDeviceDimensionConfigUpdate(
    request: PreviewBatchDeviceDimensionConfigUpdateRequest,
  ): Observable<PreviewBatchDeviceDimensionConfigUpdateResponse> {
    return this.http.post<PreviewBatchDeviceDimensionConfigUpdateResponse>(
      `${this.apiUrl}/devices:previewBatchDimensionConfigUpdate`,
      request,
    );
  }

  // ===== Device Config Template Methods (ATS only) =====

  override getDeviceConfigTemplate(): Observable<GetDeviceConfigTemplateResponse> {
    return this.http.get<GetDeviceConfigTemplateResponse>(
      `${this.apiUrl}/configs/device-template`,
    );
  }

  override updateDeviceConfigTemplate(
    request: UpdateDeviceConfigTemplateRequest,
  ): Observable<UpdateDeviceConfigTemplateResponse> {
    return this.http.post<UpdateDeviceConfigTemplateResponse>(
      `${this.apiUrl}/configs/device-template:update`,
      request,
    );
  }

  override getDeviceConfigTemplateDrift(
    request: GetDeviceConfigTemplateDriftRequest,
  ): Observable<GetDeviceConfigTemplateDriftResponse> {
    return this.http.post<GetDeviceConfigTemplateDriftResponse>(
      `${this.apiUrl}/configs/device-template:drift`,
      request,
    );
  }

  override applyDeviceConfigTemplate(
    request: ApplyDeviceConfigTemplateRequest,
  ): Observable<ApplyDeviceConfigTemplateResponse> {
    return this.http.post<ApplyDeviceConfigTemplateResponse>(
      `${this.apiUrl}/configs/device-template:apply`,
      request,
    );
  }

  // ===== Single Device Dimensions Methods (ATS only) =====

  override getDeviceDimensionConfig({
    deviceId,
    hostName,
  }: GetDeviceDimensionConfigRequest): Observable<GetDeviceDimensionConfigResponse> {
    let params = new HttpParams();
    if (hostName) {
      params = params.set('host_name', hostName);
    }
    return this.http.get<GetDeviceDimensionConfigResponse>(
      `${this.apiUrl}/devices/${encodeURIComponent(deviceId)}/config/dimensions`,
      {params},
    );
  }

  override updateDeviceDimensionConfig({
    deviceId,
    ...body
  }: UpdateDeviceDimensionConfigRequest): Observable<UpdateDeviceDimensionConfigResponse> {
    // The device ID is part of the URL, so the body carries the rest.
    return this.http.post<UpdateDeviceDimensionConfigResponse>(
      `${this.apiUrl}/devices/${encodeURIComponent(deviceId)}/config/dimensions:update`,
      body,
    );
  }

  // ===== Host Config Methods =====

  override getHostDefaultDeviceConfig(
    hostName: string,
  ): Observable<DeviceConfig | null> {
    return this.http
      .post<GetHostDefaultDeviceConfigResponse>(
        `${this.apiUrl}/hosts/${encodeURIComponent(hostName)}:getDefaultDeviceConfig`,
        {},
      )
      .pipe(map((response) => response.deviceConfig || null));
  }

  override getHostConfig(hostName: string): Observable<GetHostConfigResult> {
    return this.http
      .get<GetHostConfigResult>(
        `${this.apiUrl}/hosts/${encodeURIComponent(hostName)}/config`,
      )
      .pipe(
        map((result) => {
          if (result.hostConfig) {
            result.hostConfig = normalize(result.hostConfig);
          }
          return result;
        }),
      );
  }

  override checkHostConfigPermission(
    hostName: string,
    universe?: string,
  ): Observable<CheckHostConfigPermissionResult> {
    return this.http.post<CheckHostConfigPermissionResult>(
      `${this.apiUrl}/hosts/${encodeURIComponent(hostName)}/config:checkConfigPermission`,
      {hostName, universe},
    );
  }

  override updateHostConfig(
    request: UpdateHostConfigRequest,
  ): Observable<UpdateHostConfigResult> {
    return this.http.post<UpdateHostConfigResult>(
      `${this.apiUrl}/hosts/${encodeURIComponent(request.hostName)}/config:update`,
      request,
    );
  }

  override unlockHostProperties(
    hostName: string,
  ): Observable<UnlockHostPropertiesResponse> {
    return this.http.post<UnlockHostPropertiesResponse>(
      `${this.apiUrl}/hosts/${encodeURIComponent(hostName)}/config:unlockHostProperties`,
      {hostName},
    );
  }

  // ===== 1P Batch and Host Default Config Methods (1P only) =====

  override getBatchDeviceConfigState(
    request: GetBatchDeviceConfigStateRequest,
  ): Observable<GetBatchDeviceConfigStateResponse> {
    return this.http.post<GetBatchDeviceConfigStateResponse>(
      `${this.apiUrl}/devices:batchGetConfigState`,
      request,
    );
  }

  override previewBatchDeviceConfigUpdate(
    request: PreviewBatchDeviceConfigUpdateRequest,
  ): Observable<PreviewBatchDeviceConfigUpdateResponse> {
    return this.http.post<PreviewBatchDeviceConfigUpdateResponse>(
      `${this.apiUrl}/devices:previewBatchConfigUpdate`,
      request,
    );
  }

  override batchUpdateDeviceConfigs(
    request: BatchUpdateDeviceConfigsRequest,
  ): Observable<BatchUpdateDeviceConfigsResponse> {
    return this.http.post<BatchUpdateDeviceConfigsResponse>(
      `${this.apiUrl}/devices:batchUpdateConfigs`,
      request,
    );
  }

  override getBatchHostConfigState(
    request: GetBatchHostConfigStateRequest,
  ): Observable<GetBatchHostConfigStateResponse> {
    return this.http.post<GetBatchHostConfigStateResponse>(
      `${this.apiUrl}/hosts:batchGetConfigState`,
      request,
    );
  }

  override previewBatchHostConfigUpdate(
    request: PreviewBatchHostConfigUpdateRequest,
  ): Observable<PreviewBatchHostConfigUpdateResponse> {
    return this.http.post<PreviewBatchHostConfigUpdateResponse>(
      `${this.apiUrl}/hosts:previewBatchConfigUpdate`,
      request,
    );
  }

  override batchUpdateHostConfigs(
    request: BatchUpdateHostConfigsRequest,
  ): Observable<BatchUpdateHostConfigsResponse> {
    return this.http.post<BatchUpdateHostConfigsResponse>(
      `${this.apiUrl}/hosts:batchUpdateConfigs`,
      request,
    );
  }

  override getHostDefaultDeviceConfigDrift(
    request: GetHostDefaultDeviceConfigDriftRequest,
  ): Observable<GetHostDefaultDeviceConfigDriftResponse> {
    return this.http.post<GetHostDefaultDeviceConfigDriftResponse>(
      `${this.apiUrl}/hosts/${encodeURIComponent(request.hostName)}/config:getDefaultDeviceConfigDrift`,
      request,
    );
  }

  override applyHostDefaultDeviceConfig(
    request: ApplyHostDefaultDeviceConfigRequest,
  ): Observable<ApplyHostDefaultDeviceConfigResponse> {
    return this.http.post<ApplyHostDefaultDeviceConfigResponse>(
      `${this.apiUrl}/hosts/${encodeURIComponent(request.hostName)}/config:applyDefaultDeviceConfig`,
      request,
    );
  }

  override switchHostToPerDeviceConfig(
    request: SwitchHostToPerDeviceConfigRequest,
  ): Observable<SwitchHostToPerDeviceConfigResponse> {
    return this.http.post<SwitchHostToPerDeviceConfigResponse>(
      `${this.apiUrl}/hosts/${encodeURIComponent(request.hostName)}/config:switchToPerDeviceConfig`,
      request,
    );
  }
}
