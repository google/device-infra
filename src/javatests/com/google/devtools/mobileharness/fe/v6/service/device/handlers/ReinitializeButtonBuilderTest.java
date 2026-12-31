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

/*
 * Copyright 2026 Google LLC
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

package com.google.devtools.mobileharness.fe.v6.service.device.handlers;

import static com.google.common.truth.Truth.assertThat;
import static com.google.common.truth.extensions.proto.ProtoTruth.assertThat;
import static org.mockito.Mockito.when;

import com.google.devtools.mobileharness.api.model.proto.Device.DeviceCompositeDimension;
import com.google.devtools.mobileharness.api.model.proto.Device.DeviceDimension;
import com.google.devtools.mobileharness.api.model.proto.Device.DeviceFeature;
import com.google.devtools.mobileharness.api.model.proto.Device.DeviceStatus;
import com.google.devtools.mobileharness.api.query.proto.LabQueryProto.DeviceInfo;
import com.google.devtools.mobileharness.fe.v6.service.proto.common.ActionButtonState;
import com.google.devtools.mobileharness.fe.v6.service.proto.device.ReinitializeActionInfo;
import com.google.devtools.mobileharness.fe.v6.service.util.FeatureManager;
import com.google.devtools.mobileharness.fe.v6.service.util.FeatureManagerFactory;
import com.google.devtools.mobileharness.fe.v6.service.util.UniverseScope;
import com.google.testing.junit.testparameterinjector.TestParameter;
import com.google.testing.junit.testparameterinjector.TestParameterInjector;
import java.util.Optional;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.mockito.Mock;
import org.mockito.junit.MockitoJUnit;
import org.mockito.junit.MockitoRule;

@RunWith(TestParameterInjector.class)
public final class ReinitializeButtonBuilderTest {

  private static final UniverseScope UNIVERSE = UniverseScope.SELF;

  @Rule public final MockitoRule mocks = MockitoJUnit.rule();

  @Mock private FeatureManagerFactory featureManagerFactory;
  @Mock private FeatureManager featureManager;

  private ReinitializeButtonBuilder builder;

  @Before
  public void setUp() {
    when(featureManagerFactory.create(UNIVERSE)).thenReturn(featureManager);
    when(featureManager.isDeviceReinitializeFeatureEnabled()).thenReturn(true);
    builder = new ReinitializeButtonBuilder(featureManagerFactory);
  }

  @Test
  public void build_featureDisabled_returnsEmpty() {
    when(featureManager.isDeviceReinitializeFeatureEnabled()).thenReturn(false);

    Optional<ReinitializeActionInfo> result =
        builder.build(DeviceInfo.newBuilder().setDeviceStatus(DeviceStatus.IDLE).build(), UNIVERSE);

    assertThat(result).isEmpty();
  }

  @Test
  public void build_idleDevice_enabledWithoutFactoryReset() {
    DeviceInfo deviceInfo =
        DeviceInfo.newBuilder()
            .setDeviceStatus(DeviceStatus.IDLE)
            .setDeviceFeature(
                DeviceFeature.newBuilder()
                    .addType("AndroidRealDevice")
                    .setCompositeDimension(
                        DeviceCompositeDimension.newBuilder()
                            .addSupportedDimension(dim("omni_mode_usage", "on_premise"))
                            .addSupportedDimension(dim("sdk_version", "34"))))
            .build();

    ReinitializeActionInfo result = builder.build(deviceInfo, UNIVERSE).orElseThrow();

    assertThat(result.getState())
        .isEqualTo(
            ActionButtonState.newBuilder()
                .setVisible(true)
                .setIsReady(true)
                .setEnabled(true)
                .setTooltip("Reinitialize the device with its latest config")
                .build());
    assertThat(result.getFactoryResetOnInitialize()).isFalse();
  }

  @Test
  public void build_busyDevice_enabled() {
    DeviceInfo deviceInfo =
        DeviceInfo.newBuilder()
            .setDeviceStatus(DeviceStatus.BUSY)
            .setDeviceFeature(DeviceFeature.newBuilder().addType("AndroidRealDevice"))
            .build();

    ReinitializeActionInfo result = builder.build(deviceInfo, UNIVERSE).orElseThrow();

    assertThat(result.getState().getVisible()).isTrue();
    assertThat(result.getState().getIsReady()).isTrue();
    assertThat(result.getState().getEnabled()).isTrue();
    assertThat(result.getState().getTooltip())
        .isEqualTo("Reinitialize the device with its latest config");
  }

  @Test
  public void build_missingDevice_disabledWithMissingTooltip() {
    DeviceInfo deviceInfo =
        DeviceInfo.newBuilder()
            .setDeviceStatus(DeviceStatus.MISSING)
            .setDeviceFeature(DeviceFeature.newBuilder().addType("FailedDevice"))
            .build();

    ReinitializeActionInfo result = builder.build(deviceInfo, UNIVERSE).orElseThrow();

    assertThat(result.getState().getVisible()).isTrue();
    assertThat(result.getState().getIsReady()).isTrue();
    assertThat(result.getState().getEnabled()).isFalse();
    assertThat(result.getState().getTooltip())
        .isEqualTo("The device isn't connected to its lab server.");
  }

  @Test
  public void build_failedDevice_disabledWithFailedTooltip() {
    DeviceInfo deviceInfo =
        DeviceInfo.newBuilder()
            .setDeviceStatus(DeviceStatus.LAMEDUCK)
            .setDeviceFeature(DeviceFeature.newBuilder().addType("FailedDevice"))
            .build();

    ReinitializeActionInfo result = builder.build(deviceInfo, UNIVERSE).orElseThrow();

    assertThat(result.getState().getVisible()).isTrue();
    assertThat(result.getState().getEnabled()).isFalse();
    assertThat(result.getState().getTooltip())
        .isEqualTo("The device failed to initialize. The lab server retries it on its own.");
  }

  @Test
  public void build_lameduckDevice_disabledWithDrainingTooltip() {
    DeviceInfo deviceInfo =
        DeviceInfo.newBuilder()
            .setDeviceStatus(DeviceStatus.LAMEDUCK)
            .setDeviceFeature(DeviceFeature.newBuilder().addType("AndroidRealDevice"))
            .build();

    ReinitializeActionInfo result = builder.build(deviceInfo, UNIVERSE).orElseThrow();

    assertThat(result.getState().getVisible()).isTrue();
    assertThat(result.getState().getEnabled()).isFalse();
    assertThat(result.getState().getTooltip())
        .isEqualTo("The lab server is draining and can't reinitialize devices now.");
  }

  @Test
  public void build_factoryResetFlag_trueForDdaPublicAndInternalTestingAndroid10Plus(
      @TestParameter({"dda", "public_testing", "internal_testing"}) String usage) {
    DeviceInfo deviceInfo =
        DeviceInfo.newBuilder()
            .setDeviceStatus(DeviceStatus.IDLE)
            .setDeviceFeature(
                DeviceFeature.newBuilder()
                    .addType("AndroidRealDevice")
                    .setCompositeDimension(
                        DeviceCompositeDimension.newBuilder()
                            .addSupportedDimension(dim("omni_mode_usage", usage))
                            .addSupportedDimension(dim("sdk_version", "29"))))
            .build();

    ReinitializeActionInfo result = builder.build(deviceInfo, UNIVERSE).orElseThrow();
    assertThat(result.getFactoryResetOnInitialize()).isTrue();
  }

  @Test
  public void build_factoryResetFlag_trueWhenSdkVersionMissing() {
    DeviceInfo deviceInfo =
        DeviceInfo.newBuilder()
            .setDeviceStatus(DeviceStatus.IDLE)
            .setDeviceFeature(
                DeviceFeature.newBuilder()
                    .addType("AndroidRealDevice")
                    .setCompositeDimension(
                        DeviceCompositeDimension.newBuilder()
                            .addSupportedDimension(dim("omni_mode_usage", "dda"))))
            .build();

    ReinitializeActionInfo result = builder.build(deviceInfo, UNIVERSE).orElseThrow();

    assertThat(result.getFactoryResetOnInitialize()).isTrue();
  }

  @Test
  public void build_factoryResetFlag_falseWhenSdkVersionBelow29() {
    DeviceInfo deviceInfo =
        DeviceInfo.newBuilder()
            .setDeviceStatus(DeviceStatus.IDLE)
            .setDeviceFeature(
                DeviceFeature.newBuilder()
                    .addType("AndroidRealDevice")
                    .setCompositeDimension(
                        DeviceCompositeDimension.newBuilder()
                            .addSupportedDimension(dim("omni_mode_usage", "dda"))
                            .addSupportedDimension(dim("sdk_version", "28"))))
            .build();

    ReinitializeActionInfo result = builder.build(deviceInfo, UNIVERSE).orElseThrow();

    assertThat(result.getFactoryResetOnInitialize()).isFalse();
  }

  @Test
  public void build_factoryResetFlag_falseForNonAndroidRealDevice() {
    DeviceInfo deviceInfo =
        DeviceInfo.newBuilder()
            .setDeviceStatus(DeviceStatus.IDLE)
            .setDeviceFeature(
                DeviceFeature.newBuilder()
                    .addType("AndroidLocalEmulator")
                    .setCompositeDimension(
                        DeviceCompositeDimension.newBuilder()
                            .addSupportedDimension(dim("omni_mode_usage", "dda"))
                            .addSupportedDimension(dim("sdk_version", "34"))))
            .build();

    ReinitializeActionInfo result = builder.build(deviceInfo, UNIVERSE).orElseThrow();

    assertThat(result.getFactoryResetOnInitialize()).isFalse();
  }

  private static DeviceDimension dim(String name, String value) {
    return DeviceDimension.newBuilder().setName(name).setValue(value).build();
  }
}
