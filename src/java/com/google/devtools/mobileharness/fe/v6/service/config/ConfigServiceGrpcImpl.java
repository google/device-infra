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

import static com.google.common.util.concurrent.Futures.immediateFuture;

import com.google.common.util.concurrent.ListeningExecutorService;
import com.google.devtools.mobileharness.fe.v6.service.grpc.FeGrpcInvoker;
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
import com.google.devtools.mobileharness.fe.v6.service.proto.config.ConfigServiceGrpc;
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
import io.grpc.stub.StreamObserver;
import java.util.Optional;
import javax.inject.Inject;

/** Implementation of the gRPC ConfigService. */
public final class ConfigServiceGrpcImpl extends ConfigServiceGrpc.ConfigServiceImplBase {

  private final ConfigServiceLogic logic;
  private final ListeningExecutorService executor;

  @Inject
  ConfigServiceGrpcImpl(ConfigServiceLogic logic, ListeningExecutorService executor) {
    this.logic = logic;
    this.executor = executor;
  }

  @Override
  public void getDeviceConfig(
      GetDeviceConfigRequest request, StreamObserver<GetDeviceConfigResponse> responseObserver) {
    FeGrpcInvoker.invokeAsync(
        request,
        responseObserver,
        logic::getDeviceConfig,
        executor,
        ConfigServiceGrpc.getServiceDescriptor(),
        ConfigServiceGrpc.getGetDeviceConfigMethod());
  }

  @Override
  public void checkDeviceConfigPermission(
      CheckDeviceConfigPermissionRequest request,
      StreamObserver<CheckDeviceConfigPermissionResponse> responseObserver) {
    FeGrpcInvoker.invokeAsync(
        request,
        responseObserver,
        req ->
            immediateFuture(
                CheckDeviceConfigPermissionResponse.newBuilder().setHasPermission(true).build()),
        executor,
        ConfigServiceGrpc.getServiceDescriptor(),
        ConfigServiceGrpc.getCheckDeviceConfigPermissionMethod());
  }

  @Override
  public void updateDeviceConfig(
      UpdateDeviceConfigRequest request,
      StreamObserver<UpdateDeviceConfigResponse> responseObserver) {
    FeGrpcInvoker.invokeAsync(
        request,
        responseObserver,
        req -> logic.updateDeviceConfig(req, Optional.empty()),
        executor,
        ConfigServiceGrpc.getServiceDescriptor(),
        ConfigServiceGrpc.getUpdateDeviceConfigMethod());
  }

  @Override
  public void getRecommendedWifi(
      GetRecommendedWifiRequest request,
      StreamObserver<GetRecommendedWifiResponse> responseObserver) {
    FeGrpcInvoker.invokeAsync(
        request,
        responseObserver,
        logic::getRecommendedWifi,
        executor,
        ConfigServiceGrpc.getServiceDescriptor(),
        ConfigServiceGrpc.getGetRecommendedWifiMethod());
  }

  @Override
  public void getHostDefaultDeviceConfig(
      GetHostDefaultDeviceConfigRequest request,
      StreamObserver<GetHostDefaultDeviceConfigResponse> responseObserver) {
    FeGrpcInvoker.invokeAsync(
        request,
        responseObserver,
        logic::getHostDefaultDeviceConfig,
        executor,
        ConfigServiceGrpc.getServiceDescriptor(),
        ConfigServiceGrpc.getGetHostDefaultDeviceConfigMethod());
  }

  @Override
  public void getHostConfig(
      GetHostConfigRequest request, StreamObserver<GetHostConfigResponse> responseObserver) {
    FeGrpcInvoker.invokeAsync(
        request,
        responseObserver,
        logic::getHostConfig,
        executor,
        ConfigServiceGrpc.getServiceDescriptor(),
        ConfigServiceGrpc.getGetHostConfigMethod());
  }

  @Override
  public void checkHostConfigPermission(
      CheckHostConfigPermissionRequest request,
      StreamObserver<CheckHostConfigPermissionResponse> responseObserver) {
    FeGrpcInvoker.invokeAsync(
        request,
        responseObserver,
        req ->
            immediateFuture(
                CheckHostConfigPermissionResponse.newBuilder().setHasPermission(true).build()),
        executor,
        ConfigServiceGrpc.getServiceDescriptor(),
        ConfigServiceGrpc.getCheckHostConfigPermissionMethod());
  }

  @Override
  public void updateHostConfig(
      UpdateHostConfigRequest request, StreamObserver<UpdateHostConfigResponse> responseObserver) {
    FeGrpcInvoker.invokeAsync(
        request,
        responseObserver,
        req -> logic.updateHostConfig(req, Optional.empty()),
        executor,
        ConfigServiceGrpc.getServiceDescriptor(),
        ConfigServiceGrpc.getUpdateHostConfigMethod());
  }

  @Override
  public void unlockHostProperties(
      UnlockHostPropertiesRequest request,
      StreamObserver<UnlockHostPropertiesResponse> responseObserver) {
    FeGrpcInvoker.invokeAsync(
        request,
        responseObserver,
        logic::unlockHostProperties,
        executor,
        ConfigServiceGrpc.getServiceDescriptor(),
        ConfigServiceGrpc.getUnlockHostPropertiesMethod());
  }

  @Override
  public void getBatchConfigOptions(
      GetBatchConfigOptionsRequest request,
      StreamObserver<GetBatchConfigOptionsResponse> responseObserver) {
    FeGrpcInvoker.invokeAsync(
        request,
        responseObserver,
        logic::getBatchConfigOptions,
        executor,
        ConfigServiceGrpc.getServiceDescriptor(),
        ConfigServiceGrpc.getGetBatchConfigOptionsMethod());
  }

  @Override
  public void getBatchConfigDimensionKeySuggestions(
      GetBatchConfigDimensionKeySuggestionsRequest request,
      StreamObserver<GetBatchConfigDimensionKeySuggestionsResponse> responseObserver) {
    FeGrpcInvoker.invokeAsync(
        request,
        responseObserver,
        logic::getBatchConfigDimensionKeySuggestions,
        executor,
        ConfigServiceGrpc.getServiceDescriptor(),
        ConfigServiceGrpc.getGetBatchConfigDimensionKeySuggestionsMethod());
  }

  @Override
  // Retained for zero-downtime migration until Angular switches to GetBatchConfigOptions.
  @SuppressWarnings("deprecation")
  public void getConfigurableDimensions(
      GetConfigurableDimensionsRequest request,
      StreamObserver<GetConfigurableDimensionsResponse> responseObserver) {
    FeGrpcInvoker.invokeAsync(
        request,
        responseObserver,
        logic::getConfigurableDimensions,
        executor,
        ConfigServiceGrpc.getServiceDescriptor(),
        ConfigServiceGrpc.getGetConfigurableDimensionsMethod());
  }

  @Override
  // Retained for zero-downtime migration until Angular switches to
  // GetBatchConfigDimensionKeySuggestions.
  @SuppressWarnings("deprecation")
  public void batchGetConfigurableDimensionKeys(
      BatchGetConfigurableDimensionKeysRequest request,
      StreamObserver<BatchGetConfigurableDimensionKeysResponse> responseObserver) {
    FeGrpcInvoker.invokeAsync(
        request,
        responseObserver,
        logic::batchGetConfigurableDimensionKeys,
        executor,
        ConfigServiceGrpc.getServiceDescriptor(),
        ConfigServiceGrpc.getBatchGetConfigurableDimensionKeysMethod());
  }

  @Override
  public void getDimensionValueSuggestions(
      GetDimensionValueSuggestionsRequest request,
      StreamObserver<GetDimensionValueSuggestionsResponse> responseObserver) {
    FeGrpcInvoker.invokeAsync(
        request,
        responseObserver,
        logic::getDimensionValueSuggestions,
        executor,
        ConfigServiceGrpc.getServiceDescriptor(),
        ConfigServiceGrpc.getGetDimensionValueSuggestionsMethod());
  }

  @Override
  public void batchGetDeviceDimensionConfigs(
      BatchGetDeviceDimensionConfigsRequest request,
      StreamObserver<BatchGetDeviceDimensionConfigsResponse> responseObserver) {
    FeGrpcInvoker.invokeAsync(
        request,
        responseObserver,
        req -> logic.batchGetDeviceDimensionConfigs(req, Optional.empty()),
        executor,
        ConfigServiceGrpc.getServiceDescriptor(),
        ConfigServiceGrpc.getBatchGetDeviceDimensionConfigsMethod());
  }

  @Override
  public void batchUpdateDeviceDimensionConfigs(
      BatchUpdateDeviceDimensionConfigsRequest request,
      StreamObserver<BatchUpdateDeviceDimensionConfigsResponse> responseObserver) {
    FeGrpcInvoker.invokeAsync(
        request,
        responseObserver,
        req -> logic.batchUpdateDeviceDimensionConfigs(req, Optional.empty()),
        executor,
        ConfigServiceGrpc.getServiceDescriptor(),
        ConfigServiceGrpc.getBatchUpdateDeviceDimensionConfigsMethod());
  }

  @Override
  public void getBatchConfigDimensionState(
      GetBatchConfigDimensionStateRequest request,
      StreamObserver<GetBatchConfigDimensionStateResponse> responseObserver) {
    FeGrpcInvoker.invokeAsync(
        request,
        responseObserver,
        req -> logic.getBatchConfigDimensionState(req, Optional.empty()),
        executor,
        ConfigServiceGrpc.getServiceDescriptor(),
        ConfigServiceGrpc.getGetBatchConfigDimensionStateMethod());
  }

  @Override
  public void previewBatchDeviceDimensionConfigUpdate(
      PreviewBatchDeviceDimensionConfigUpdateRequest request,
      StreamObserver<PreviewBatchDeviceDimensionConfigUpdateResponse> responseObserver) {
    FeGrpcInvoker.invokeAsync(
        request,
        responseObserver,
        req -> logic.previewBatchDeviceDimensionConfigUpdate(req, Optional.empty()),
        executor,
        ConfigServiceGrpc.getServiceDescriptor(),
        ConfigServiceGrpc.getPreviewBatchDeviceDimensionConfigUpdateMethod());
  }

  @Override
  public void getWifiSuggestions(
      GetWifiSuggestionsRequest request,
      StreamObserver<GetWifiSuggestionsResponse> responseObserver) {
    FeGrpcInvoker.invokeAsync(
        request,
        responseObserver,
        logic::getWifiSuggestions,
        executor,
        ConfigServiceGrpc.getServiceDescriptor(),
        ConfigServiceGrpc.getGetWifiSuggestionsMethod());
  }

  @Override
  public void batchGetDeviceWifiConfigs(
      BatchGetDeviceWifiConfigsRequest request,
      StreamObserver<BatchGetDeviceWifiConfigsResponse> responseObserver) {
    FeGrpcInvoker.invokeAsync(
        request,
        responseObserver,
        req -> logic.batchGetDeviceWifiConfigs(req, Optional.empty()),
        executor,
        ConfigServiceGrpc.getServiceDescriptor(),
        ConfigServiceGrpc.getBatchGetDeviceWifiConfigsMethod());
  }

  @Override
  public void batchUpdateDeviceWifiConfigs(
      BatchUpdateDeviceWifiConfigsRequest request,
      StreamObserver<BatchUpdateDeviceWifiConfigsResponse> responseObserver) {
    FeGrpcInvoker.invokeAsync(
        request,
        responseObserver,
        req -> logic.batchUpdateDeviceWifiConfigs(req, Optional.empty()),
        executor,
        ConfigServiceGrpc.getServiceDescriptor(),
        ConfigServiceGrpc.getBatchUpdateDeviceWifiConfigsMethod());
  }

  @Override
  public void getDeviceConfigTemplate(
      GetDeviceConfigTemplateRequest request,
      StreamObserver<GetDeviceConfigTemplateResponse> responseObserver) {
    FeGrpcInvoker.invokeAsync(
        request,
        responseObserver,
        logic::getDeviceConfigTemplate,
        executor,
        ConfigServiceGrpc.getServiceDescriptor(),
        ConfigServiceGrpc.getGetDeviceConfigTemplateMethod());
  }

  @Override
  public void updateDeviceConfigTemplate(
      UpdateDeviceConfigTemplateRequest request,
      StreamObserver<UpdateDeviceConfigTemplateResponse> responseObserver) {
    FeGrpcInvoker.invokeAsync(
        request,
        responseObserver,
        logic::updateDeviceConfigTemplate,
        executor,
        ConfigServiceGrpc.getServiceDescriptor(),
        ConfigServiceGrpc.getUpdateDeviceConfigTemplateMethod());
  }

  @Override
  public void getDeviceConfigTemplateDrift(
      GetDeviceConfigTemplateDriftRequest request,
      StreamObserver<GetDeviceConfigTemplateDriftResponse> responseObserver) {
    FeGrpcInvoker.invokeAsync(
        request,
        responseObserver,
        logic::getDeviceConfigTemplateDrift,
        executor,
        ConfigServiceGrpc.getServiceDescriptor(),
        ConfigServiceGrpc.getGetDeviceConfigTemplateDriftMethod());
  }

  @Override
  public void applyDeviceConfigTemplate(
      ApplyDeviceConfigTemplateRequest request,
      StreamObserver<ApplyDeviceConfigTemplateResponse> responseObserver) {
    FeGrpcInvoker.invokeAsync(
        request,
        responseObserver,
        logic::applyDeviceConfigTemplate,
        executor,
        ConfigServiceGrpc.getServiceDescriptor(),
        ConfigServiceGrpc.getApplyDeviceConfigTemplateMethod());
  }

  @Override
  public void getDeviceDimensionConfig(
      GetDeviceDimensionConfigRequest request,
      StreamObserver<GetDeviceDimensionConfigResponse> responseObserver) {
    FeGrpcInvoker.invokeAsync(
        request,
        responseObserver,
        logic::getDeviceDimensionConfig,
        executor,
        ConfigServiceGrpc.getServiceDescriptor(),
        ConfigServiceGrpc.getGetDeviceDimensionConfigMethod());
  }

  @Override
  public void updateDeviceDimensionConfig(
      UpdateDeviceDimensionConfigRequest request,
      StreamObserver<UpdateDeviceDimensionConfigResponse> responseObserver) {
    FeGrpcInvoker.invokeAsync(
        request,
        responseObserver,
        logic::updateDeviceDimensionConfig,
        executor,
        ConfigServiceGrpc.getServiceDescriptor(),
        ConfigServiceGrpc.getUpdateDeviceDimensionConfigMethod());
  }

  @Override
  public void getHostWifiConfig(
      GetHostWifiConfigRequest request,
      StreamObserver<GetHostWifiConfigResponse> responseObserver) {
    FeGrpcInvoker.invokeAsync(
        request,
        responseObserver,
        logic::getHostWifiConfig,
        executor,
        ConfigServiceGrpc.getServiceDescriptor(),
        ConfigServiceGrpc.getGetHostWifiConfigMethod());
  }

  @Override
  public void batchGetHostWifiConfigs(
      BatchGetHostWifiConfigsRequest request,
      StreamObserver<BatchGetHostWifiConfigsResponse> responseObserver) {
    FeGrpcInvoker.invokeAsync(
        request,
        responseObserver,
        logic::batchGetHostWifiConfigs,
        executor,
        ConfigServiceGrpc.getServiceDescriptor(),
        ConfigServiceGrpc.getBatchGetHostWifiConfigsMethod());
  }

  @Override
  public void previewBatchHostWifiConfigUpdate(
      PreviewBatchHostWifiConfigUpdateRequest request,
      StreamObserver<PreviewBatchHostWifiConfigUpdateResponse> responseObserver) {
    FeGrpcInvoker.invokeAsync(
        request,
        responseObserver,
        logic::previewBatchHostWifiConfigUpdate,
        executor,
        ConfigServiceGrpc.getServiceDescriptor(),
        ConfigServiceGrpc.getPreviewBatchHostWifiConfigUpdateMethod());
  }

  @Override
  public void updateHostWifiConfig(
      UpdateHostWifiConfigRequest request,
      StreamObserver<UpdateHostWifiConfigResponse> responseObserver) {
    FeGrpcInvoker.invokeAsync(
        request,
        responseObserver,
        logic::updateHostWifiConfig,
        executor,
        ConfigServiceGrpc.getServiceDescriptor(),
        ConfigServiceGrpc.getUpdateHostWifiConfigMethod());
  }

  @Override
  public void batchUpdateHostWifiConfigs(
      BatchUpdateHostWifiConfigsRequest request,
      StreamObserver<BatchUpdateHostWifiConfigsResponse> responseObserver) {
    FeGrpcInvoker.invokeAsync(
        request,
        responseObserver,
        logic::batchUpdateHostWifiConfigs,
        executor,
        ConfigServiceGrpc.getServiceDescriptor(),
        ConfigServiceGrpc.getBatchUpdateHostWifiConfigsMethod());
  }
}
