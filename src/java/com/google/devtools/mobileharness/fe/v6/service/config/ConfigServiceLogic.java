/*
 * Copyright 2022 Google LLC
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *    https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.google.devtools.mobileharness.fe.v6.service.config;

import com.google.common.util.concurrent.ListenableFuture;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.ApplyDeviceConfigTemplateRequest;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.ApplyDeviceConfigTemplateResponse;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.BatchGetConfigurableDimensionKeysRequest;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.BatchGetConfigurableDimensionKeysResponse;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.BatchGetDeviceDimensionConfigsRequest;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.BatchGetDeviceDimensionConfigsResponse;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.BatchGetDeviceWifiConfigsRequest;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.BatchGetDeviceWifiConfigsResponse;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.BatchGetHostWifiConfigsRequest;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.BatchGetHostWifiConfigsResponse;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.BatchUpdateDeviceDimensionConfigsRequest;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.BatchUpdateDeviceDimensionConfigsResponse;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.BatchUpdateDeviceWifiConfigsRequest;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.BatchUpdateDeviceWifiConfigsResponse;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.BatchUpdateHostWifiConfigsRequest;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.BatchUpdateHostWifiConfigsResponse;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.CheckDeviceConfigPermissionRequest;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.CheckDeviceConfigPermissionResponse;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.CheckHostConfigPermissionRequest;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.CheckHostConfigPermissionResponse;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.GetBatchConfigDimensionKeySuggestionsRequest;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.GetBatchConfigDimensionKeySuggestionsResponse;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.GetBatchConfigDimensionStateRequest;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.GetBatchConfigDimensionStateResponse;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.GetBatchConfigOptionsRequest;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.GetBatchConfigOptionsResponse;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.GetConfigurableDimensionsRequest;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.GetConfigurableDimensionsResponse;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.GetDeviceConfigRequest;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.GetDeviceConfigResponse;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.GetDeviceConfigTemplateDriftRequest;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.GetDeviceConfigTemplateDriftResponse;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.GetDeviceConfigTemplateRequest;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.GetDeviceConfigTemplateResponse;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.GetDeviceDimensionConfigRequest;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.GetDeviceDimensionConfigResponse;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.GetDimensionValueSuggestionsRequest;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.GetDimensionValueSuggestionsResponse;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.GetHostConfigRequest;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.GetHostConfigResponse;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.GetHostDefaultDeviceConfigRequest;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.GetHostDefaultDeviceConfigResponse;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.GetHostWifiConfigRequest;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.GetHostWifiConfigResponse;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.GetRecommendedWifiRequest;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.GetRecommendedWifiResponse;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.GetWifiSuggestionsRequest;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.GetWifiSuggestionsResponse;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.PreviewBatchDeviceDimensionConfigUpdateRequest;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.PreviewBatchDeviceDimensionConfigUpdateResponse;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.PreviewBatchHostWifiConfigUpdateRequest;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.PreviewBatchHostWifiConfigUpdateResponse;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.UnlockHostPropertiesRequest;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.UnlockHostPropertiesResponse;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.UpdateDeviceConfigRequest;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.UpdateDeviceConfigResponse;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.UpdateDeviceConfigTemplateRequest;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.UpdateDeviceConfigTemplateResponse;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.UpdateDeviceDimensionConfigRequest;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.UpdateDeviceDimensionConfigResponse;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.UpdateHostConfigRequest;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.UpdateHostConfigResponse;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.UpdateHostWifiConfigRequest;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.UpdateHostWifiConfigResponse;
import java.util.Optional;

/** Interface for the core logic of the Config Service. */
public interface ConfigServiceLogic {
  ListenableFuture<GetDeviceConfigResponse> getDeviceConfig(GetDeviceConfigRequest request);

  ListenableFuture<CheckDeviceConfigPermissionResponse> checkDeviceConfigPermission(
      CheckDeviceConfigPermissionRequest request, Optional<String> username);

  ListenableFuture<UpdateDeviceConfigResponse> updateDeviceConfig(
      UpdateDeviceConfigRequest request, Optional<String> username);

  ListenableFuture<GetRecommendedWifiResponse> getRecommendedWifi(
      GetRecommendedWifiRequest request);

  ListenableFuture<GetHostDefaultDeviceConfigResponse> getHostDefaultDeviceConfig(
      GetHostDefaultDeviceConfigRequest request);

  ListenableFuture<GetHostConfigResponse> getHostConfig(GetHostConfigRequest request);

  ListenableFuture<CheckHostConfigPermissionResponse> checkHostConfigPermission(
      CheckHostConfigPermissionRequest request, Optional<String> username);

  ListenableFuture<UpdateHostConfigResponse> updateHostConfig(
      UpdateHostConfigRequest request, Optional<String> username);

  ListenableFuture<UnlockHostPropertiesResponse> unlockHostProperties(
      UnlockHostPropertiesRequest request);

  ListenableFuture<GetBatchConfigOptionsResponse> getBatchConfigOptions(
      GetBatchConfigOptionsRequest request);

  ListenableFuture<GetBatchConfigDimensionKeySuggestionsResponse>
      getBatchConfigDimensionKeySuggestions(GetBatchConfigDimensionKeySuggestionsRequest request);

  ListenableFuture<GetConfigurableDimensionsResponse> getConfigurableDimensions(
      GetConfigurableDimensionsRequest request);

  ListenableFuture<BatchGetConfigurableDimensionKeysResponse> batchGetConfigurableDimensionKeys(
      BatchGetConfigurableDimensionKeysRequest request);

  ListenableFuture<GetDimensionValueSuggestionsResponse> getDimensionValueSuggestions(
      GetDimensionValueSuggestionsRequest request);

  ListenableFuture<BatchGetDeviceDimensionConfigsResponse> batchGetDeviceDimensionConfigs(
      BatchGetDeviceDimensionConfigsRequest request, Optional<String> username);

  ListenableFuture<BatchUpdateDeviceDimensionConfigsResponse> batchUpdateDeviceDimensionConfigs(
      BatchUpdateDeviceDimensionConfigsRequest request, Optional<String> username);

  ListenableFuture<GetBatchConfigDimensionStateResponse> getBatchConfigDimensionState(
      GetBatchConfigDimensionStateRequest request, Optional<String> username);

  ListenableFuture<PreviewBatchDeviceDimensionConfigUpdateResponse>
      previewBatchDeviceDimensionConfigUpdate(
          PreviewBatchDeviceDimensionConfigUpdateRequest request, Optional<String> username);

  ListenableFuture<GetWifiSuggestionsResponse> getWifiSuggestions(
      GetWifiSuggestionsRequest request);

  ListenableFuture<BatchGetDeviceWifiConfigsResponse> batchGetDeviceWifiConfigs(
      BatchGetDeviceWifiConfigsRequest request, Optional<String> username);

  ListenableFuture<BatchUpdateDeviceWifiConfigsResponse> batchUpdateDeviceWifiConfigs(
      BatchUpdateDeviceWifiConfigsRequest request, Optional<String> username);

  ListenableFuture<GetDeviceConfigTemplateResponse> getDeviceConfigTemplate(
      GetDeviceConfigTemplateRequest request);

  ListenableFuture<UpdateDeviceConfigTemplateResponse> updateDeviceConfigTemplate(
      UpdateDeviceConfigTemplateRequest request);

  ListenableFuture<GetDeviceConfigTemplateDriftResponse> getDeviceConfigTemplateDrift(
      GetDeviceConfigTemplateDriftRequest request);

  ListenableFuture<ApplyDeviceConfigTemplateResponse> applyDeviceConfigTemplate(
      ApplyDeviceConfigTemplateRequest request);

  ListenableFuture<GetDeviceDimensionConfigResponse> getDeviceDimensionConfig(
      GetDeviceDimensionConfigRequest request);

  ListenableFuture<UpdateDeviceDimensionConfigResponse> updateDeviceDimensionConfig(
      UpdateDeviceDimensionConfigRequest request);

  ListenableFuture<GetHostWifiConfigResponse> getHostWifiConfig(GetHostWifiConfigRequest request);

  ListenableFuture<BatchGetHostWifiConfigsResponse> batchGetHostWifiConfigs(
      BatchGetHostWifiConfigsRequest request);

  ListenableFuture<PreviewBatchHostWifiConfigUpdateResponse> previewBatchHostWifiConfigUpdate(
      PreviewBatchHostWifiConfigUpdateRequest request);

  ListenableFuture<UpdateHostWifiConfigResponse> updateHostWifiConfig(
      UpdateHostWifiConfigRequest request);

  ListenableFuture<BatchUpdateHostWifiConfigsResponse> batchUpdateHostWifiConfigs(
      BatchUpdateHostWifiConfigsRequest request);
}
