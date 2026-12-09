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

package com.google.devtools.mobileharness.fe.v6.service.config.handlers;

import static com.google.common.util.concurrent.Futures.immediateFuture;
import static com.google.common.util.concurrent.MoreExecutors.directExecutor;

import com.google.common.flogger.FluentLogger;
import com.google.common.util.concurrent.Futures;
import com.google.common.util.concurrent.ListenableFuture;
import com.google.devtools.mobileharness.fe.v6.service.config.util.BatchDeviceConfigPolicy;
import com.google.devtools.mobileharness.fe.v6.service.config.util.ConfigServiceCapabilityFactory;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.GetBatchConfigOptionsRequest;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.GetBatchConfigOptionsResponse;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.GetConfigurableDimensionsRequest;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.GetConfigurableDimensionsResponse;
import com.google.devtools.mobileharness.fe.v6.service.util.UniverseScope;
import javax.inject.Inject;
import javax.inject.Singleton;

/** Handler for the GetBatchConfigOptions and deprecated GetConfigurableDimensions RPCs. */
@Singleton
public final class GetConfigurableDimensionsHandler {
  private static final FluentLogger logger = FluentLogger.forEnclosingClass();

  private final ConfigServiceCapabilityFactory configServiceCapabilityFactory;
  private final BatchDeviceConfigPolicy policy;

  @Inject
  GetConfigurableDimensionsHandler(
      ConfigServiceCapabilityFactory configServiceCapabilityFactory,
      BatchDeviceConfigPolicy policy) {
    this.configServiceCapabilityFactory = configServiceCapabilityFactory;
    this.policy = policy;
  }

  public ListenableFuture<GetBatchConfigOptionsResponse> getBatchConfigOptions(
      GetBatchConfigOptionsRequest request) {
    logger.atInfo().log("GetBatchConfigOptionsRequest: %s", request);
    return resolveBatchConfigOptions();
  }

  public ListenableFuture<GetConfigurableDimensionsResponse> getConfigurableDimensions(
      GetConfigurableDimensionsRequest request) {
    logger.atInfo().log("GetConfigurableDimensionsRequest: %s", request);
    return Futures.transform(
        resolveBatchConfigOptions(),
        options ->
            GetConfigurableDimensionsResponse.newBuilder()
                .setEnabled(options.getEnabled())
                .addAllDimensions(options.getDimensionsList())
                .setAllowCustomDimensions(options.getAllowCustomDimensions())
                .build(),
        directExecutor());
  }

  private ListenableFuture<GetBatchConfigOptionsResponse> resolveBatchConfigOptions() {
    if (!configServiceCapabilityFactory.create(UniverseScope.SELF).isConfigServiceAvailable()) {
      return immediateFuture(
          GetBatchConfigOptionsResponse.newBuilder()
              .setEnabled(false)
              .setAllowCustomDimensions(false)
              .build());
    }

    return immediateFuture(
        GetBatchConfigOptionsResponse.newBuilder()
            .setEnabled(true)
            .addAllDimensions(policy.getCuratedDimensions())
            .setAllowCustomDimensions(policy.allowCustomDimensions())
            .build());
  }
}
