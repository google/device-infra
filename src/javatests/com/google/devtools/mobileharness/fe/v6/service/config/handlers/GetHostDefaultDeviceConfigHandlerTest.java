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

import static com.google.common.truth.Truth.assertThat;
import static com.google.common.util.concurrent.Futures.immediateFuture;
import static com.google.common.util.concurrent.MoreExecutors.newDirectExecutorService;
import static org.junit.Assert.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.when;

import com.google.common.util.concurrent.ListeningExecutorService;
import com.google.devtools.mobileharness.api.deviceconfig.proto.Basic.BasicDeviceConfig;
import com.google.devtools.mobileharness.api.deviceconfig.proto.Lab.LabConfig;
import com.google.devtools.mobileharness.fe.v6.service.config.util.ConfigServiceCapability;
import com.google.devtools.mobileharness.fe.v6.service.config.util.ConfigServiceCapabilityFactory;
import com.google.devtools.mobileharness.fe.v6.service.errors.FeServiceException;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.DeviceConfig;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.GetHostDefaultDeviceConfigRequest;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.GetHostDefaultDeviceConfigResponse;
import com.google.devtools.mobileharness.fe.v6.service.shared.providers.ConfigResult;
import com.google.devtools.mobileharness.fe.v6.service.shared.providers.ConfigurationProvider;
import com.google.devtools.mobileharness.fe.v6.service.util.UniverseScope;
import com.google.inject.Guice;
import com.google.inject.testing.fieldbinder.Bind;
import com.google.inject.testing.fieldbinder.BoundFieldModule;
import io.grpc.Status;
import java.util.Optional;
import java.util.concurrent.ExecutionException;
import javax.inject.Inject;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.JUnit4;
import org.mockito.Mock;
import org.mockito.junit.MockitoJUnit;
import org.mockito.junit.MockitoRule;

@RunWith(JUnit4.class)
public final class GetHostDefaultDeviceConfigHandlerTest {

  private static final UniverseScope SELF_UNIVERSE = new UniverseScope.SelfUniverse();

  @Rule public final MockitoRule mocks = MockitoJUnit.rule();

  @Bind @Mock private ConfigurationProvider configurationProvider;
  @Mock private ConfigServiceCapability configServiceCapability;
  @Bind @Mock private ConfigServiceCapabilityFactory configServiceCapabilityFactory;
  @Bind private ListeningExecutorService executorService = newDirectExecutorService();

  @Inject private GetHostDefaultDeviceConfigHandler getHostDefaultDeviceConfigHandler;

  @Before
  public void setUp() {
    Guice.createInjector(BoundFieldModule.of(this)).injectMembers(this);
    when(configServiceCapabilityFactory.create(any(UniverseScope.class)))
        .thenReturn(configServiceCapability);
  }

  @Test
  public void getHostDefaultDeviceConfig_empty() throws Exception {
    when(configurationProvider.getLabConfig(anyString(), any(UniverseScope.class)))
        .thenReturn(immediateFuture(ConfigResult.available(Optional.empty())));

    GetHostDefaultDeviceConfigRequest request =
        GetHostDefaultDeviceConfigRequest.newBuilder().setHostName("host").build();
    assertThat(
            getHostDefaultDeviceConfigHandler
                .getHostDefaultDeviceConfig(request, SELF_UNIVERSE)
                .get())
        .isEqualTo(GetHostDefaultDeviceConfigResponse.getDefaultInstance());
  }

  @Test
  public void getHostDefaultDeviceConfig_unavailable_throwsUnavailable() {
    when(configurationProvider.getLabConfig(anyString(), any(UniverseScope.class)))
        .thenReturn(immediateFuture(ConfigResult.unavailable()));

    GetHostDefaultDeviceConfigRequest request =
        GetHostDefaultDeviceConfigRequest.newBuilder().setHostName("host").build();
    ExecutionException thrown =
        assertThrows(
            ExecutionException.class,
            () ->
                getHostDefaultDeviceConfigHandler
                    .getHostDefaultDeviceConfig(request, SELF_UNIVERSE)
                    .get());

    assertThat(thrown).hasCauseThat().isInstanceOf(FeServiceException.class);
    FeServiceException cause = (FeServiceException) thrown.getCause();
    assertThat(cause.getCode()).isEqualTo(Status.Code.UNAVAILABLE);
    assertThat(cause).hasMessageThat().contains("host");
  }

  @Test
  public void getHostDefaultDeviceConfig_unsupportedUniverse_throwsException() throws Exception {
    doThrow(new UnsupportedOperationException("Unsupported"))
        .when(configServiceCapability)
        .checkConfigServiceAvailability();

    GetHostDefaultDeviceConfigRequest request =
        GetHostDefaultDeviceConfigRequest.newBuilder()
            .setHostName("host")
            .setUniverse("unsupported")
            .build();

    assertThrows(
        ExecutionException.class,
        () ->
            getHostDefaultDeviceConfigHandler
                .getHostDefaultDeviceConfig(request, SELF_UNIVERSE)
                .get());
  }

  @Test
  public void getHostDefaultDeviceConfig_success() throws Exception {
    LabConfig labConfig =
        LabConfig.newBuilder()
            .setHostName("host")
            .setDefaultDeviceConfig(BasicDeviceConfig.newBuilder().addOwner("owner").build())
            .build();
    when(configurationProvider.getLabConfig("host", SELF_UNIVERSE))
        .thenReturn(immediateFuture(ConfigResult.available(Optional.of(labConfig))));

    GetHostDefaultDeviceConfigRequest request =
        GetHostDefaultDeviceConfigRequest.newBuilder()
            .setHostName("host")
            .setUniverse("universe")
            .build();

    GetHostDefaultDeviceConfigResponse response =
        getHostDefaultDeviceConfigHandler.getHostDefaultDeviceConfig(request, SELF_UNIVERSE).get();

    assertThat(response.getDeviceConfig().getPermissions().getOwnersList())
        .containsExactly("owner");
  }

  @Test
  public void getHostDefaultDeviceConfig_success_noDefault() throws Exception {
    LabConfig labConfig = LabConfig.newBuilder().setHostName("host").build();
    when(configurationProvider.getLabConfig("host", SELF_UNIVERSE))
        .thenReturn(immediateFuture(ConfigResult.available(Optional.of(labConfig))));

    GetHostDefaultDeviceConfigRequest request =
        GetHostDefaultDeviceConfigRequest.newBuilder()
            .setHostName("host")
            .setUniverse("universe")
            .build();

    GetHostDefaultDeviceConfigResponse response =
        getHostDefaultDeviceConfigHandler.getHostDefaultDeviceConfig(request, SELF_UNIVERSE).get();

    assertThat(response.getDeviceConfig()).isEqualTo(DeviceConfig.getDefaultInstance());
  }
}
