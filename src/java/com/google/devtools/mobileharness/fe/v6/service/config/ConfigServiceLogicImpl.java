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

import static com.google.common.util.concurrent.Futures.immediateFailedFuture;

import com.google.common.util.concurrent.ListenableFuture;
import com.google.devtools.mobileharness.fe.v6.service.config.ats.AtsDeviceConfigTemplateHandler;
import com.google.devtools.mobileharness.fe.v6.service.config.ats.AtsDeviceDimensionConfigHandler;
import com.google.devtools.mobileharness.fe.v6.service.config.ats.AtsHostWifiHandler;
import com.google.devtools.mobileharness.fe.v6.service.config.handlers.BatchGetConfigurableDimensionKeysHandler;
import com.google.devtools.mobileharness.fe.v6.service.config.handlers.BatchGetDeviceDimensionConfigsHandler;
import com.google.devtools.mobileharness.fe.v6.service.config.handlers.BatchGetDeviceWifiConfigsHandler;
import com.google.devtools.mobileharness.fe.v6.service.config.handlers.BatchUpdateDeviceDimensionConfigsHandler;
import com.google.devtools.mobileharness.fe.v6.service.config.handlers.BatchUpdateDeviceWifiConfigsHandler;
import com.google.devtools.mobileharness.fe.v6.service.config.handlers.CheckDeviceConfigPermissionHandler;
import com.google.devtools.mobileharness.fe.v6.service.config.handlers.CheckHostConfigPermissionHandler;
import com.google.devtools.mobileharness.fe.v6.service.config.handlers.GetBatchConfigDimensionStateHandler;
import com.google.devtools.mobileharness.fe.v6.service.config.handlers.GetConfigurableDimensionsHandler;
import com.google.devtools.mobileharness.fe.v6.service.config.handlers.GetDeviceConfigHandler;
import com.google.devtools.mobileharness.fe.v6.service.config.handlers.GetDimensionValueSuggestionsHandler;
import com.google.devtools.mobileharness.fe.v6.service.config.handlers.GetHostConfigHandler;
import com.google.devtools.mobileharness.fe.v6.service.config.handlers.GetHostDefaultDeviceConfigHandler;
import com.google.devtools.mobileharness.fe.v6.service.config.handlers.GetRecommendedWifiHandler;
import com.google.devtools.mobileharness.fe.v6.service.config.handlers.GetWifiSuggestionsHandler;
import com.google.devtools.mobileharness.fe.v6.service.config.handlers.PreviewBatchDeviceDimensionConfigUpdateHandler;
import com.google.devtools.mobileharness.fe.v6.service.config.handlers.UnlockHostPropertiesHandler;
import com.google.devtools.mobileharness.fe.v6.service.config.handlers.UpdateDeviceConfigHandler;
import com.google.devtools.mobileharness.fe.v6.service.config.handlers.UpdateHostConfigHandler;
import com.google.devtools.mobileharness.fe.v6.service.errors.FeServiceException;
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
import com.google.devtools.mobileharness.fe.v6.service.util.Environment;
import com.google.devtools.mobileharness.fe.v6.service.util.UniverseFactory;
import com.google.devtools.mobileharness.fe.v6.service.util.UniverseScope;
import java.util.Optional;
import javax.inject.Inject;
import javax.inject.Singleton;

/** Common implementation of {@link ConfigServiceLogic}. */
@Singleton
public final class ConfigServiceLogicImpl implements ConfigServiceLogic {

  private final GetDeviceConfigHandler getDeviceConfigHandler;
  private final CheckDeviceConfigPermissionHandler checkDeviceConfigPermissionHandler;
  private final UpdateDeviceConfigHandler updateDeviceConfigHandler;
  private final GetRecommendedWifiHandler getRecommendedWifiHandler;
  private final GetHostDefaultDeviceConfigHandler getHostDefaultDeviceConfigHandler;
  private final GetHostConfigHandler getHostConfigHandler;
  private final CheckHostConfigPermissionHandler checkHostConfigPermissionHandler;
  private final UpdateHostConfigHandler updateHostConfigHandler;
  private final UnlockHostPropertiesHandler unlockHostPropertiesHandler;
  private final GetConfigurableDimensionsHandler getConfigurableDimensionsHandler;
  private final BatchGetConfigurableDimensionKeysHandler batchGetConfigurableDimensionKeysHandler;
  private final GetDimensionValueSuggestionsHandler getDimensionValueSuggestionsHandler;
  private final BatchGetDeviceDimensionConfigsHandler batchGetDeviceDimensionConfigsHandler;
  private final BatchUpdateDeviceDimensionConfigsHandler batchUpdateDeviceDimensionConfigsHandler;
  private final GetBatchConfigDimensionStateHandler getBatchConfigDimensionStateHandler;
  private final PreviewBatchDeviceDimensionConfigUpdateHandler
      previewBatchDeviceDimensionConfigUpdateHandler;
  private final GetWifiSuggestionsHandler getWifiSuggestionsHandler;
  private final BatchGetDeviceWifiConfigsHandler batchGetDeviceWifiConfigsHandler;
  private final BatchUpdateDeviceWifiConfigsHandler batchUpdateDeviceWifiConfigsHandler;
  private final AtsDeviceConfigTemplateHandler atsDeviceConfigTemplateHandler;
  private final AtsDeviceDimensionConfigHandler atsDeviceDimensionConfigHandler;
  private final AtsHostWifiHandler atsHostWifiHandler;
  private final Environment environment;
  private final UniverseFactory universeFactory;

  @Inject
  ConfigServiceLogicImpl(
      GetDeviceConfigHandler getDeviceConfigHandler,
      CheckDeviceConfigPermissionHandler checkDeviceConfigPermissionHandler,
      UpdateDeviceConfigHandler updateDeviceConfigHandler,
      GetRecommendedWifiHandler getRecommendedWifiHandler,
      GetHostDefaultDeviceConfigHandler getHostDefaultDeviceConfigHandler,
      GetHostConfigHandler getHostConfigHandler,
      CheckHostConfigPermissionHandler checkHostConfigPermissionHandler,
      UpdateHostConfigHandler updateHostConfigHandler,
      UnlockHostPropertiesHandler unlockHostPropertiesHandler,
      GetConfigurableDimensionsHandler getConfigurableDimensionsHandler,
      BatchGetConfigurableDimensionKeysHandler batchGetConfigurableDimensionKeysHandler,
      GetDimensionValueSuggestionsHandler getDimensionValueSuggestionsHandler,
      BatchGetDeviceDimensionConfigsHandler batchGetDeviceDimensionConfigsHandler,
      BatchUpdateDeviceDimensionConfigsHandler batchUpdateDeviceDimensionConfigsHandler,
      GetBatchConfigDimensionStateHandler getBatchConfigDimensionStateHandler,
      PreviewBatchDeviceDimensionConfigUpdateHandler previewBatchDeviceDimensionConfigUpdateHandler,
      GetWifiSuggestionsHandler getWifiSuggestionsHandler,
      BatchGetDeviceWifiConfigsHandler batchGetDeviceWifiConfigsHandler,
      BatchUpdateDeviceWifiConfigsHandler batchUpdateDeviceWifiConfigsHandler,
      AtsDeviceConfigTemplateHandler atsDeviceConfigTemplateHandler,
      AtsDeviceDimensionConfigHandler atsDeviceDimensionConfigHandler,
      AtsHostWifiHandler atsHostWifiHandler,
      Environment environment,
      UniverseFactory universeFactory) {
    this.getDeviceConfigHandler = getDeviceConfigHandler;
    this.checkDeviceConfigPermissionHandler = checkDeviceConfigPermissionHandler;
    this.updateDeviceConfigHandler = updateDeviceConfigHandler;
    this.getRecommendedWifiHandler = getRecommendedWifiHandler;
    this.getHostDefaultDeviceConfigHandler = getHostDefaultDeviceConfigHandler;
    this.getHostConfigHandler = getHostConfigHandler;
    this.checkHostConfigPermissionHandler = checkHostConfigPermissionHandler;
    this.updateHostConfigHandler = updateHostConfigHandler;
    this.unlockHostPropertiesHandler = unlockHostPropertiesHandler;
    this.getConfigurableDimensionsHandler = getConfigurableDimensionsHandler;
    this.batchGetConfigurableDimensionKeysHandler = batchGetConfigurableDimensionKeysHandler;
    this.getDimensionValueSuggestionsHandler = getDimensionValueSuggestionsHandler;
    this.batchGetDeviceDimensionConfigsHandler = batchGetDeviceDimensionConfigsHandler;
    this.batchUpdateDeviceDimensionConfigsHandler = batchUpdateDeviceDimensionConfigsHandler;
    this.getBatchConfigDimensionStateHandler = getBatchConfigDimensionStateHandler;
    this.previewBatchDeviceDimensionConfigUpdateHandler =
        previewBatchDeviceDimensionConfigUpdateHandler;
    this.getWifiSuggestionsHandler = getWifiSuggestionsHandler;
    this.batchGetDeviceWifiConfigsHandler = batchGetDeviceWifiConfigsHandler;
    this.batchUpdateDeviceWifiConfigsHandler = batchUpdateDeviceWifiConfigsHandler;
    this.atsDeviceConfigTemplateHandler = atsDeviceConfigTemplateHandler;
    this.atsDeviceDimensionConfigHandler = atsDeviceDimensionConfigHandler;
    this.atsHostWifiHandler = atsHostWifiHandler;
    this.environment = environment;
    this.universeFactory = universeFactory;
  }

  @Override
  public ListenableFuture<GetDeviceConfigResponse> getDeviceConfig(GetDeviceConfigRequest request) {
    UniverseScope universe;
    try {
      universe = universeFactory.create(request.getUniverse());
    } catch (IllegalArgumentException e) {
      return immediateFailedFuture(e);
    }
    return getDeviceConfigHandler.getDeviceConfig(request, universe);
  }

  @Override
  public ListenableFuture<CheckDeviceConfigPermissionResponse> checkDeviceConfigPermission(
      CheckDeviceConfigPermissionRequest request, Optional<String> username) {
    UniverseScope universe;
    try {
      universe = universeFactory.create(request.getUniverse());
    } catch (IllegalArgumentException e) {
      return immediateFailedFuture(e);
    }
    return checkDeviceConfigPermissionHandler.checkDeviceConfigPermission(
        request.getId(), universe, username);
  }

  @Override
  public ListenableFuture<UpdateDeviceConfigResponse> updateDeviceConfig(
      UpdateDeviceConfigRequest request, Optional<String> username) {
    UniverseScope universe;
    try {
      universe = universeFactory.create(request.getUniverse());
    } catch (IllegalArgumentException e) {
      return immediateFailedFuture(e);
    }
    return updateDeviceConfigHandler.updateDeviceConfig(request, universe, username);
  }

  @Override
  public ListenableFuture<GetRecommendedWifiResponse> getRecommendedWifi(
      GetRecommendedWifiRequest request) {
    UniverseScope universe;
    try {
      universe = universeFactory.create(request.getUniverse());
    } catch (IllegalArgumentException e) {
      return immediateFailedFuture(e);
    }
    return getRecommendedWifiHandler.getRecommendedWifi(request, universe);
  }

  @Override
  public ListenableFuture<GetHostDefaultDeviceConfigResponse> getHostDefaultDeviceConfig(
      GetHostDefaultDeviceConfigRequest request) {
    UniverseScope universe;
    try {
      universe = universeFactory.create(request.getUniverse());
    } catch (IllegalArgumentException e) {
      return immediateFailedFuture(e);
    }
    return getHostDefaultDeviceConfigHandler.getHostDefaultDeviceConfig(request, universe);
  }

  @Override
  public ListenableFuture<GetHostConfigResponse> getHostConfig(GetHostConfigRequest request) {
    UniverseScope universe;
    try {
      universe = universeFactory.create(request.getUniverse());
    } catch (IllegalArgumentException e) {
      return immediateFailedFuture(e);
    }
    return getHostConfigHandler.getHostConfig(request, universe);
  }

  @Override
  public ListenableFuture<CheckHostConfigPermissionResponse> checkHostConfigPermission(
      CheckHostConfigPermissionRequest request, Optional<String> username) {
    UniverseScope universe;
    try {
      universe = universeFactory.create(request.getUniverse());
    } catch (IllegalArgumentException e) {
      return immediateFailedFuture(e);
    }
    return checkHostConfigPermissionHandler.checkHostConfigPermission(
        request.getHostName(), universe, username);
  }

  @Override
  public ListenableFuture<UpdateHostConfigResponse> updateHostConfig(
      UpdateHostConfigRequest request, Optional<String> username) {
    UniverseScope universe;
    try {
      universe = universeFactory.create(request.getUniverse());
    } catch (IllegalArgumentException e) {
      return immediateFailedFuture(e);
    }
    return updateHostConfigHandler.updateHostConfig(request, universe, username);
  }

  @Override
  public ListenableFuture<UnlockHostPropertiesResponse> unlockHostProperties(
      UnlockHostPropertiesRequest request) {
    UniverseScope universe;
    try {
      universe = universeFactory.create(request.getUniverse());
    } catch (IllegalArgumentException e) {
      return immediateFailedFuture(e);
    }
    return unlockHostPropertiesHandler.unlockHostProperties(request, universe);
  }

  @Override
  public ListenableFuture<GetBatchConfigOptionsResponse> getBatchConfigOptions(
      GetBatchConfigOptionsRequest request) {
    return getConfigurableDimensionsHandler.getBatchConfigOptions(request);
  }

  @Override
  public ListenableFuture<GetBatchConfigDimensionKeySuggestionsResponse>
      getBatchConfigDimensionKeySuggestions(GetBatchConfigDimensionKeySuggestionsRequest request) {
    return batchGetConfigurableDimensionKeysHandler.getBatchConfigDimensionKeySuggestions(request);
  }

  @Override
  public ListenableFuture<GetConfigurableDimensionsResponse> getConfigurableDimensions(
      GetConfigurableDimensionsRequest request) {
    return getConfigurableDimensionsHandler.getConfigurableDimensions(request);
  }

  @Override
  public ListenableFuture<BatchGetConfigurableDimensionKeysResponse>
      batchGetConfigurableDimensionKeys(BatchGetConfigurableDimensionKeysRequest request) {
    return batchGetConfigurableDimensionKeysHandler.batchGetConfigurableDimensionKeys(request);
  }

  @Override
  public ListenableFuture<GetDimensionValueSuggestionsResponse> getDimensionValueSuggestions(
      GetDimensionValueSuggestionsRequest request) {
    return getDimensionValueSuggestionsHandler.getDimensionValueSuggestions(request);
  }

  @Override
  public ListenableFuture<BatchGetDeviceDimensionConfigsResponse> batchGetDeviceDimensionConfigs(
      BatchGetDeviceDimensionConfigsRequest request, Optional<String> username) {
    return batchGetDeviceDimensionConfigsHandler.batchGetDeviceDimensionConfigs(request, username);
  }

  @Override
  public ListenableFuture<BatchUpdateDeviceDimensionConfigsResponse>
      batchUpdateDeviceDimensionConfigs(
          BatchUpdateDeviceDimensionConfigsRequest request, Optional<String> username) {
    return batchUpdateDeviceDimensionConfigsHandler.batchUpdateDeviceDimensionConfigs(
        request, username);
  }

  @Override
  public ListenableFuture<GetBatchConfigDimensionStateResponse> getBatchConfigDimensionState(
      GetBatchConfigDimensionStateRequest request, Optional<String> username) {
    return getBatchConfigDimensionStateHandler.getBatchConfigDimensionState(request, username);
  }

  @Override
  public ListenableFuture<PreviewBatchDeviceDimensionConfigUpdateResponse>
      previewBatchDeviceDimensionConfigUpdate(
          PreviewBatchDeviceDimensionConfigUpdateRequest request, Optional<String> username) {
    return previewBatchDeviceDimensionConfigUpdateHandler.previewBatchDeviceDimensionConfigUpdate(
        request, username);
  }

  @Override
  public ListenableFuture<GetWifiSuggestionsResponse> getWifiSuggestions(
      GetWifiSuggestionsRequest request) {
    return getWifiSuggestionsHandler.getWifiSuggestions(request);
  }

  @Override
  public ListenableFuture<BatchGetDeviceWifiConfigsResponse> batchGetDeviceWifiConfigs(
      BatchGetDeviceWifiConfigsRequest request, Optional<String> username) {
    return batchGetDeviceWifiConfigsHandler.batchGetDeviceWifiConfigs(request, username);
  }

  @Override
  public ListenableFuture<BatchUpdateDeviceWifiConfigsResponse> batchUpdateDeviceWifiConfigs(
      BatchUpdateDeviceWifiConfigsRequest request, Optional<String> username) {
    return batchUpdateDeviceWifiConfigsHandler.batchUpdateDeviceWifiConfigs(request, username);
  }

  @Override
  public ListenableFuture<GetDeviceConfigTemplateResponse> getDeviceConfigTemplate(
      GetDeviceConfigTemplateRequest request) {
    if (!environment.isAts()) {
      return atsOnly("GetDeviceConfigTemplate");
    }
    return atsDeviceConfigTemplateHandler.getDeviceConfigTemplate(request);
  }

  @Override
  public ListenableFuture<UpdateDeviceConfigTemplateResponse> updateDeviceConfigTemplate(
      UpdateDeviceConfigTemplateRequest request) {
    if (!environment.isAts()) {
      return atsOnly("UpdateDeviceConfigTemplate");
    }
    return atsDeviceConfigTemplateHandler.updateDeviceConfigTemplate(request);
  }

  @Override
  public ListenableFuture<GetDeviceConfigTemplateDriftResponse> getDeviceConfigTemplateDrift(
      GetDeviceConfigTemplateDriftRequest request) {
    if (!environment.isAts()) {
      return atsOnly("GetDeviceConfigTemplateDrift");
    }
    return atsDeviceConfigTemplateHandler.getDeviceConfigTemplateDrift(request);
  }

  @Override
  public ListenableFuture<ApplyDeviceConfigTemplateResponse> applyDeviceConfigTemplate(
      ApplyDeviceConfigTemplateRequest request) {
    if (!environment.isAts()) {
      return atsOnly("ApplyDeviceConfigTemplate");
    }
    return atsDeviceConfigTemplateHandler.applyDeviceConfigTemplate(request);
  }

  @Override
  public ListenableFuture<GetDeviceDimensionConfigResponse> getDeviceDimensionConfig(
      GetDeviceDimensionConfigRequest request) {
    if (!environment.isAts()) {
      return atsOnly("GetDeviceDimensionConfig");
    }
    return atsDeviceDimensionConfigHandler.getDeviceDimensionConfig(request);
  }

  @Override
  public ListenableFuture<UpdateDeviceDimensionConfigResponse> updateDeviceDimensionConfig(
      UpdateDeviceDimensionConfigRequest request) {
    if (!environment.isAts()) {
      return atsOnly("UpdateDeviceDimensionConfig");
    }
    return atsDeviceDimensionConfigHandler.updateDeviceDimensionConfig(request);
  }

  @Override
  public ListenableFuture<GetHostWifiConfigResponse> getHostWifiConfig(
      GetHostWifiConfigRequest request) {
    if (!environment.isAts()) {
      return atsOnly("GetHostWifiConfig");
    }
    return atsHostWifiHandler.getHostWifiConfig(request);
  }

  @Override
  public ListenableFuture<BatchGetHostWifiConfigsResponse> batchGetHostWifiConfigs(
      BatchGetHostWifiConfigsRequest request) {
    if (!environment.isAts()) {
      return atsOnly("BatchGetHostWifiConfigs");
    }
    return atsHostWifiHandler.batchGetHostWifiConfigs(request);
  }

  @Override
  public ListenableFuture<PreviewBatchHostWifiConfigUpdateResponse>
      previewBatchHostWifiConfigUpdate(PreviewBatchHostWifiConfigUpdateRequest request) {
    if (!environment.isAts()) {
      return atsOnly("PreviewBatchHostWifiConfigUpdate");
    }
    return atsHostWifiHandler.previewBatchHostWifiConfigUpdate(request);
  }

  @Override
  public ListenableFuture<UpdateHostWifiConfigResponse> updateHostWifiConfig(
      UpdateHostWifiConfigRequest request) {
    if (!environment.isAts()) {
      return atsOnly("UpdateHostWifiConfig");
    }
    return atsHostWifiHandler.updateHostWifiConfig(request);
  }

  @Override
  public ListenableFuture<BatchUpdateHostWifiConfigsResponse> batchUpdateHostWifiConfigs(
      BatchUpdateHostWifiConfigsRequest request) {
    if (!environment.isAts()) {
      return atsOnly("BatchUpdateHostWifiConfigs");
    }
    return atsHostWifiHandler.batchUpdateHostWifiConfigs(request);
  }

  /** Fails an RPC that only the ATS deployment serves. */
  private static <T> ListenableFuture<T> atsOnly(String rpcName) {
    return immediateFailedFuture(
        FeServiceException.unimplemented(rpcName + " is only supported in ATS."));
  }
}
