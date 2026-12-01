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

/** Core business logic interface for the OSS-only {@code AtsConfigService}. */
public interface AtsConfigServiceLogic {

  ListenableFuture<GetDeviceConfigTemplateResponse> getDeviceConfigTemplate(
      GetDeviceConfigTemplateRequest request);

  ListenableFuture<UpdateDeviceConfigTemplateResponse> updateDeviceConfigTemplate(
      UpdateDeviceConfigTemplateRequest request);

  ListenableFuture<PreviewDeviceConfigTemplateApplyResponse> previewDeviceConfigTemplateApply(
      PreviewDeviceConfigTemplateApplyRequest request);

  ListenableFuture<ApplyDeviceConfigTemplateResponse> applyDeviceConfigTemplate(
      ApplyDeviceConfigTemplateRequest request);

  ListenableFuture<GetDeviceDimensionsResponse> getDeviceDimensions(
      GetDeviceDimensionsRequest request);

  ListenableFuture<UpdateDeviceDimensionsResponse> updateDeviceDimensions(
      UpdateDeviceDimensionsRequest request);

  ListenableFuture<GetHostWifiSuggestionsResponse> getHostWifiSuggestions(
      GetHostWifiSuggestionsRequest request);

  ListenableFuture<BatchGetHostWifiResponse> batchGetHostWifi(BatchGetHostWifiRequest request);

  ListenableFuture<BatchUpdateHostWifiResponse> batchUpdateHostWifi(
      BatchUpdateHostWifiRequest request);
}
