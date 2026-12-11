import {HttpClient, HttpParams} from '@angular/common/http';
import {inject, Injectable} from '@angular/core';
import {Observable} from 'rxjs';
import {map} from 'rxjs/operators';

import {APP_DATA, AppData} from '../../models/app_data';
import {
  ApplyDeviceConfigTemplateRequest,
  ApplyDeviceConfigTemplateResponse,
  BatchGetConfigurableDimensionKeysRequest,
  BatchGetConfigurableDimensionKeysResponse,
  BatchGetDeviceDimensionConfigsRequest,
  BatchGetDeviceDimensionConfigsResponse,
  BatchGetDeviceWifiConfigsRequest,
  BatchGetDeviceWifiConfigsResponse,
  BatchUpdateDeviceDimensionConfigsRequest,
  BatchUpdateDeviceDimensionConfigsResponse,
  BatchUpdateDeviceWifiConfigsRequest,
  BatchUpdateDeviceWifiConfigsResponse,
  CheckDeviceConfigPermissionResult,
  DeviceConfig,
  GetConfigurableDimensionsRequest,
  GetConfigurableDimensionsResponse,
  GetDeviceConfigResult,
  GetDeviceConfigTemplateDriftRequest,
  GetDeviceConfigTemplateDriftResponse,
  GetDeviceConfigTemplateResponse,
  GetDeviceDimensionConfigRequest,
  GetDeviceDimensionConfigResponse,
  GetDimensionValueSuggestionsRequest,
  GetDimensionValueSuggestionsResponse,
  GetRecommendedWifiResponse,
  GetWifiSuggestionsRequest,
  GetWifiSuggestionsResponse,
  RecommendedWifi,
  UpdateDeviceConfigRequest,
  UpdateDeviceConfigResult,
  UpdateDeviceConfigTemplateRequest,
  UpdateDeviceConfigTemplateResponse,
  UpdateDeviceDimensionConfigRequest,
  UpdateDeviceDimensionConfigResponse,
} from '../../models/device_config_models';
import {
  CheckHostConfigPermissionResult,
  GetHostConfigResult,
  GetHostDefaultDeviceConfigResponse,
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
      .get<GetDeviceConfigResult>(`${this.apiUrl}/devices/${deviceId}/config`, {
        params,
      })
      .pipe(
        map((result) => {
          result.deviceConfig = normalizeDeviceConfig(result.deviceConfig!);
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
      `${this.apiUrl}/devices/${deviceId}/config:checkConfigPermission`,
      {id: deviceId, universe},
    );
  }

  override updateDeviceConfig(
    request: UpdateDeviceConfigRequest,
  ): Observable<UpdateDeviceConfigResult> {
    return this.http.post<UpdateDeviceConfigResult>(
      `${this.apiUrl}/devices/${request.id}/config:update`,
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

  override getConfigurableDimensions(
    _request?: GetConfigurableDimensionsRequest,
  ): Observable<GetConfigurableDimensionsResponse> {
    return this.http.get<GetConfigurableDimensionsResponse>(
      `${this.apiUrl}/configs/dimensions:configurable`,
    );
  }

  override batchGetConfigurableDimensionKeys(
    request: BatchGetConfigurableDimensionKeysRequest,
  ): Observable<BatchGetConfigurableDimensionKeysResponse> {
    return this.http.post<BatchGetConfigurableDimensionKeysResponse>(
      `${this.apiUrl}/devices:batchGetConfigurableDimensionKeys`,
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

  override getDeviceConfigTemplateDrift({
    dimensionName,
    dimensionList,
  }: GetDeviceConfigTemplateDriftRequest): Observable<GetDeviceConfigTemplateDriftResponse> {
    const params = new HttpParams()
      .set('dimension_name', dimensionName)
      .set('dimension_list', dimensionList);
    return this.http.get<GetDeviceConfigTemplateDriftResponse>(
      `${this.apiUrl}/configs/device-template:drift`,
      {params},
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
      `${this.apiUrl}/devices/${deviceId}/config/dimensions`,
      {params},
    );
  }

  override updateDeviceDimensionConfig(
    request: UpdateDeviceDimensionConfigRequest,
  ): Observable<UpdateDeviceDimensionConfigResponse> {
    return this.http.post<UpdateDeviceDimensionConfigResponse>(
      `${this.apiUrl}/devices/${request.deviceId}/config/dimensions:update`,
      request,
    );
  }

  // ===== Host Config Methods =====

  override getHostDefaultDeviceConfig(
    hostName: string,
  ): Observable<DeviceConfig | null> {
    return this.http
      .post<GetHostDefaultDeviceConfigResponse>(
        `${this.apiUrl}/hosts/${hostName}:getDefaultDeviceConfig`,
        {},
      )
      .pipe(map((response) => response.deviceConfig || null));
  }

  override getHostConfig(hostName: string): Observable<GetHostConfigResult> {
    return this.http
      .get<GetHostConfigResult>(`${this.apiUrl}/hosts/${hostName}/config`)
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
      `${this.apiUrl}/hosts/${hostName}/config:checkConfigPermission`,
      {hostName, universe},
    );
  }

  override updateHostConfig(
    request: UpdateHostConfigRequest,
  ): Observable<UpdateHostConfigResult> {
    return this.http.post<UpdateHostConfigResult>(
      `${this.apiUrl}/hosts/${request.hostName}/config:update`,
      request,
    );
  }

  override unlockHostProperties(
    hostName: string,
  ): Observable<UnlockHostPropertiesResponse> {
    return this.http.post<UnlockHostPropertiesResponse>(
      `${this.apiUrl}/hosts/${hostName}/config:unlockHostProperties`,
      {hostName},
    );
  }
}
