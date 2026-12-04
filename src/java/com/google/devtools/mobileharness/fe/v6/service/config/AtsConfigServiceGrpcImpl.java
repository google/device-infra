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

import com.google.common.util.concurrent.ListeningExecutorService;
import com.google.devtools.mobileharness.fe.v6.service.grpc.FeGrpcInvoker;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.ApplyDeviceConfigTemplateRequest;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.ApplyDeviceConfigTemplateResponse;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.AtsConfigServiceGrpc;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.BatchGetHostWifiRequest;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.BatchGetHostWifiResponse;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.BatchUpdateHostWifiRequest;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.BatchUpdateHostWifiResponse;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.GetDeviceConfigTemplateRequest;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.GetDeviceConfigTemplateResponse;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.GetDeviceDimensionsRequest;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.GetDeviceDimensionsResponse;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.GetHostWifiSuggestionsRequest;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.GetHostWifiSuggestionsResponse;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.PreviewDeviceConfigTemplateApplyRequest;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.PreviewDeviceConfigTemplateApplyResponse;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.UpdateDeviceConfigTemplateRequest;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.UpdateDeviceConfigTemplateResponse;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.UpdateDeviceDimensionsRequest;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.UpdateDeviceDimensionsResponse;
import io.grpc.stub.StreamObserver;
import javax.inject.Inject;

/** gRPC binding for the OSS-only {@code AtsConfigService}. */
public final class AtsConfigServiceGrpcImpl extends AtsConfigServiceGrpc.AtsConfigServiceImplBase {

  private final AtsConfigServiceLogic logic;
  private final ListeningExecutorService executor;

  @Inject
  AtsConfigServiceGrpcImpl(AtsConfigServiceLogic logic, ListeningExecutorService executor) {
    this.logic = logic;
    this.executor = executor;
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
        AtsConfigServiceGrpc.getServiceDescriptor(),
        AtsConfigServiceGrpc.getGetDeviceConfigTemplateMethod());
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
        AtsConfigServiceGrpc.getServiceDescriptor(),
        AtsConfigServiceGrpc.getUpdateDeviceConfigTemplateMethod());
  }

  @Override
  public void previewDeviceConfigTemplateApply(
      PreviewDeviceConfigTemplateApplyRequest request,
      StreamObserver<PreviewDeviceConfigTemplateApplyResponse> responseObserver) {
    FeGrpcInvoker.invokeAsync(
        request,
        responseObserver,
        logic::previewDeviceConfigTemplateApply,
        executor,
        AtsConfigServiceGrpc.getServiceDescriptor(),
        AtsConfigServiceGrpc.getPreviewDeviceConfigTemplateApplyMethod());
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
        AtsConfigServiceGrpc.getServiceDescriptor(),
        AtsConfigServiceGrpc.getApplyDeviceConfigTemplateMethod());
  }

  @Override
  public void getDeviceDimensions(
      GetDeviceDimensionsRequest request,
      StreamObserver<GetDeviceDimensionsResponse> responseObserver) {
    FeGrpcInvoker.invokeAsync(
        request,
        responseObserver,
        logic::getDeviceDimensions,
        executor,
        AtsConfigServiceGrpc.getServiceDescriptor(),
        AtsConfigServiceGrpc.getGetDeviceDimensionsMethod());
  }

  @Override
  public void updateDeviceDimensions(
      UpdateDeviceDimensionsRequest request,
      StreamObserver<UpdateDeviceDimensionsResponse> responseObserver) {
    FeGrpcInvoker.invokeAsync(
        request,
        responseObserver,
        logic::updateDeviceDimensions,
        executor,
        AtsConfigServiceGrpc.getServiceDescriptor(),
        AtsConfigServiceGrpc.getUpdateDeviceDimensionsMethod());
  }

  @Override
  public void getHostWifiSuggestions(
      GetHostWifiSuggestionsRequest request,
      StreamObserver<GetHostWifiSuggestionsResponse> responseObserver) {
    FeGrpcInvoker.invokeAsync(
        request,
        responseObserver,
        logic::getHostWifiSuggestions,
        executor,
        AtsConfigServiceGrpc.getServiceDescriptor(),
        AtsConfigServiceGrpc.getGetHostWifiSuggestionsMethod());
  }

  @Override
  public void batchGetHostWifi(
      BatchGetHostWifiRequest request, StreamObserver<BatchGetHostWifiResponse> responseObserver) {
    FeGrpcInvoker.invokeAsync(
        request,
        responseObserver,
        logic::batchGetHostWifi,
        executor,
        AtsConfigServiceGrpc.getServiceDescriptor(),
        AtsConfigServiceGrpc.getBatchGetHostWifiMethod());
  }

  @Override
  public void batchUpdateHostWifi(
      BatchUpdateHostWifiRequest request,
      StreamObserver<BatchUpdateHostWifiResponse> responseObserver) {
    FeGrpcInvoker.invokeAsync(
        request,
        responseObserver,
        logic::batchUpdateHostWifi,
        executor,
        AtsConfigServiceGrpc.getServiceDescriptor(),
        AtsConfigServiceGrpc.getBatchUpdateHostWifiMethod());
  }
}
