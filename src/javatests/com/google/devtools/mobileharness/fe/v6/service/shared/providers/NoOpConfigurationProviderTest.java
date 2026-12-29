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

package com.google.devtools.mobileharness.fe.v6.service.shared.providers;

import static com.google.common.truth.Truth.assertThat;
import static org.junit.Assert.assertThrows;

import com.google.common.collect.ImmutableMap;
import com.google.common.util.concurrent.ListenableFuture;
import com.google.devtools.mobileharness.api.deviceconfig.proto.Device.DeviceConfig;
import com.google.devtools.mobileharness.api.deviceconfig.proto.GlobalConfig;
import com.google.devtools.mobileharness.api.deviceconfig.proto.Lab.LabConfig;
import com.google.devtools.mobileharness.fe.v6.service.util.UniverseScope;
import com.google.protobuf.FieldMask;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.JUnit4;

@RunWith(JUnit4.class)
public class NoOpConfigurationProviderTest {

  private NoOpConfigurationProvider provider;

  @Before
  public void setUp() {
    provider = new NoOpConfigurationProvider();
  }

  @Test
  public void getDeviceConfig_returnUnavailable() throws Exception {
    ConfigResult<DeviceConfig> result =
        provider.getDeviceConfig("device_id", new UniverseScope.SelfUniverse()).get();
    assertThat(result.isAvailable()).isFalse();
  }

  @Test
  public void getLabConfig_returnUnavailable() throws Exception {
    ConfigResult<LabConfig> result =
        provider.getLabConfig("host_name", new UniverseScope.SelfUniverse()).get();
    assertThat(result.isAvailable()).isFalse();
  }

  @Test
  public void updateDeviceConfig_throwUnsupported() {
    ListenableFuture<Void> future =
        provider.updateDeviceConfig(
            "device_id", DeviceConfig.getDefaultInstance(), new UniverseScope.SelfUniverse());
    ExecutionException thrown = assertThrows(ExecutionException.class, future::get);
    assertThat(thrown).hasCauseThat().isInstanceOf(UnsupportedOperationException.class);
  }

  @Test
  public void updateLabConfig_throwUnsupported() {
    ListenableFuture<Void> future =
        provider.updateLabConfig(
            "host_name", LabConfig.getDefaultInstance(), new UniverseScope.SelfUniverse());
    ExecutionException thrown = assertThrows(ExecutionException.class, future::get);
    assertThat(thrown).hasCauseThat().isInstanceOf(UnsupportedOperationException.class);
  }

  @Test
  public void updateDeviceConfigs_throwUnsupported() {
    ListenableFuture<Map<String, String>> future =
        provider.updateDeviceConfigs(
            ImmutableMap.of("device_id", DeviceConfig.getDefaultInstance()),
            new UniverseScope.SelfUniverse());
    ExecutionException thrown = assertThrows(ExecutionException.class, future::get);
    assertThat(thrown).hasCauseThat().isInstanceOf(UnsupportedOperationException.class);
  }

  @Test
  public void updateLabConfigs_throwUnsupported() {
    ListenableFuture<Map<String, String>> future =
        provider.updateLabConfigs(
            ImmutableMap.of("host_name", LabConfig.getDefaultInstance()),
            FieldMask.getDefaultInstance(),
            new UniverseScope.SelfUniverse());
    ExecutionException thrown = assertThrows(ExecutionException.class, future::get);
    assertThat(thrown).hasCauseThat().isInstanceOf(UnsupportedOperationException.class);
  }

  @Test
  public void defaultBatchUpdateMethods_returnFailedFutureInsteadOfThrowing() {
    ConfigurationProvider withoutBatchWrite =
        new ConfigurationProvider() {
          @Override
          public ListenableFuture<ConfigResult<DeviceConfig>> getDeviceConfig(
              String deviceId, UniverseScope universe) {
            return provider.getDeviceConfig(deviceId, universe);
          }

          @Override
          public ListenableFuture<List<DeviceConfig>> getDeviceConfigs(
              List<String> deviceIds, UniverseScope universe) {
            return provider.getDeviceConfigs(deviceIds, universe);
          }

          @Override
          public ListenableFuture<ConfigResult<LabConfig>> getLabConfig(
              String hostName, UniverseScope universe) {
            return provider.getLabConfig(hostName, universe);
          }

          @Override
          public ListenableFuture<Void> updateDeviceConfig(
              String deviceId, DeviceConfig deviceConfig, UniverseScope universe) {
            return provider.updateDeviceConfig(deviceId, deviceConfig, universe);
          }

          @Override
          public ListenableFuture<Void> updateLabConfig(
              String hostName, LabConfig labConfig, UniverseScope universe) {
            return provider.updateLabConfig(hostName, labConfig, universe);
          }
        };

    ListenableFuture<Map<String, String>> future =
        withoutBatchWrite.updateDeviceConfigs(
            ImmutableMap.of("device_id", DeviceConfig.getDefaultInstance()),
            new UniverseScope.SelfUniverse());

    ExecutionException thrown = assertThrows(ExecutionException.class, future::get);
    assertThat(thrown).hasCauseThat().isInstanceOf(UnsupportedOperationException.class);

    ListenableFuture<Map<String, String>> labFuture =
        withoutBatchWrite.updateLabConfigs(
            ImmutableMap.of("host_name", LabConfig.getDefaultInstance()),
            FieldMask.getDefaultInstance(),
            new UniverseScope.SelfUniverse());

    ExecutionException labThrown = assertThrows(ExecutionException.class, labFuture::get);
    assertThat(labThrown).hasCauseThat().isInstanceOf(UnsupportedOperationException.class);
  }

  @Test
  public void globalConfigMethods_returnUnavailableOrUnsupported() throws Exception {
    ConfigResult<GlobalConfig> result =
        provider.getGlobalConfig(new UniverseScope.SelfUniverse()).get();
    assertThat(result.isAvailable()).isFalse();

    ExecutionException updateThrown =
        assertThrows(
            ExecutionException.class,
            () ->
                provider
                    .updateGlobalConfig(
                        GlobalConfig.getDefaultInstance(), new UniverseScope.SelfUniverse())
                    .get());
    assertThat(updateThrown).hasCauseThat().isInstanceOf(UnsupportedOperationException.class);

    ExecutionException deleteThrown =
        assertThrows(
            ExecutionException.class,
            () -> provider.deleteGlobalConfig(new UniverseScope.SelfUniverse()).get());
    assertThat(deleteThrown).hasCauseThat().isInstanceOf(UnsupportedOperationException.class);
  }
}
