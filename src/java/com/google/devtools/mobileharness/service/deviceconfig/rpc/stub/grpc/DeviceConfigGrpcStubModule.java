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

package com.google.devtools.mobileharness.service.deviceconfig.rpc.stub.grpc;

import static com.google.common.util.concurrent.MoreExecutors.directExecutor;

import com.google.common.flogger.FluentLogger;
import com.google.devtools.mobileharness.api.deviceconfig.proto.DeviceConfigServiceGrpc;
import com.google.devtools.mobileharness.api.deviceconfig.proto.DeviceConfigServiceGrpc.DeviceConfigServiceBlockingStub;
import com.google.devtools.mobileharness.api.deviceconfig.proto.DeviceConfigServiceGrpc.DeviceConfigServiceFutureStub;
import com.google.devtools.mobileharness.service.deviceconfig.rpc.stub.Annotation;
import com.google.devtools.mobileharness.service.deviceconfig.rpc.stub.DeviceConfigStub;
import com.google.devtools.mobileharness.shared.util.comm.stub.ChannelFactory;
import com.google.devtools.mobileharness.shared.util.comm.stub.GrpcAddressUtil;
import com.google.devtools.mobileharness.shared.util.flags.Flags;
import com.google.inject.AbstractModule;
import com.google.inject.BindingAnnotation;
import com.google.inject.Provides;
import io.grpc.Channel;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import javax.inject.Singleton;

/**
 * Guice module to provide the gRPC stubs for calling an external/OSS device config service.
 *
 * <p>Uses {@code --config_service_grpc_target} to create a shared plaintext gRPC channel without
 * Google-internal authentication interceptors.
 */
public final class DeviceConfigGrpcStubModule extends AbstractModule {
  private static final FluentLogger logger = FluentLogger.forEnclosingClass();

  @BindingAnnotation
  @Retention(RetentionPolicy.RUNTIME)
  private @interface DeviceConfigChannel {}

  private final String configDnsName;

  public DeviceConfigGrpcStubModule() {
    configDnsName = Flags.configServiceGrpcTarget.getNonNull();
    logger.atInfo().log("ConfigDnsName: %s", configDnsName);
  }

  @Override
  protected void configure() {
    bind(DeviceConfigStub.class)
        .annotatedWith(Annotation.DeviceConfigGrpcStub.class)
        .to(DeviceConfigGrpcStub.class)
        .in(Singleton.class);
  }

  @Provides
  @Singleton
  DeviceConfigServiceBlockingStub provideBlockingStub(@DeviceConfigChannel Channel channel) {
    return DeviceConfigServiceGrpc.newBlockingStub(channel);
  }

  @Provides
  @Singleton
  DeviceConfigServiceFutureStub provideFutureStub(@DeviceConfigChannel Channel channel) {
    return DeviceConfigServiceGrpc.newFutureStub(channel);
  }

  @Provides
  @Singleton
  @DeviceConfigChannel
  Channel provideChannel() {
    return ChannelFactory.createChannel(
        GrpcAddressUtil.getGrpcTarget(configDnsName), directExecutor());
  }
}
