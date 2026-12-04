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
import com.google.devtools.mobileharness.fe.v6.service.config.ats.AtsDeviceConfigTemplateHandler;
import com.google.devtools.mobileharness.fe.v6.service.config.ats.AtsDeviceDimensionsHandler;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.ApplyDeviceConfigTemplateRequest;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.ApplyDeviceConfigTemplateResponse;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.GetDeviceConfigTemplateRequest;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.GetDeviceConfigTemplateResponse;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.GetDeviceDimensionsRequest;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.GetDeviceDimensionsResponse;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.PreviewDeviceConfigTemplateApplyRequest;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.PreviewDeviceConfigTemplateApplyResponse;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.UpdateDeviceConfigTemplateRequest;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.UpdateDeviceConfigTemplateResponse;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.UpdateDeviceDimensionsRequest;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.UpdateDeviceDimensionsResponse;
import javax.inject.Inject;
import javax.inject.Singleton;

/** Default implementation of {@link AtsConfigServiceLogic}. */
@Singleton
public final class AtsConfigServiceLogicImpl implements AtsConfigServiceLogic {

  private final AtsDeviceConfigTemplateHandler templateHandler;
  private final AtsDeviceDimensionsHandler deviceDimensionsHandler;

  @Inject
  AtsConfigServiceLogicImpl(
      AtsDeviceConfigTemplateHandler templateHandler,
      AtsDeviceDimensionsHandler deviceDimensionsHandler) {
    this.templateHandler = templateHandler;
    this.deviceDimensionsHandler = deviceDimensionsHandler;
  }

  @Override
  public ListenableFuture<GetDeviceConfigTemplateResponse> getDeviceConfigTemplate(
      GetDeviceConfigTemplateRequest request) {
    return templateHandler.getDeviceConfigTemplate(request);
  }

  @Override
  public ListenableFuture<UpdateDeviceConfigTemplateResponse> updateDeviceConfigTemplate(
      UpdateDeviceConfigTemplateRequest request) {
    return templateHandler.updateDeviceConfigTemplate(request);
  }

  @Override
  public ListenableFuture<PreviewDeviceConfigTemplateApplyResponse>
      previewDeviceConfigTemplateApply(PreviewDeviceConfigTemplateApplyRequest request) {
    return templateHandler.previewDeviceConfigTemplateApply(request);
  }

  @Override
  public ListenableFuture<ApplyDeviceConfigTemplateResponse> applyDeviceConfigTemplate(
      ApplyDeviceConfigTemplateRequest request) {
    return templateHandler.applyDeviceConfigTemplate(request);
  }

  @Override
  public ListenableFuture<GetDeviceDimensionsResponse> getDeviceDimensions(
      GetDeviceDimensionsRequest request) {
    return deviceDimensionsHandler.getDeviceDimensions(request);
  }

  @Override
  public ListenableFuture<UpdateDeviceDimensionsResponse> updateDeviceDimensions(
      UpdateDeviceDimensionsRequest request) {
    return deviceDimensionsHandler.updateDeviceDimensions(request);
  }
}
