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

package com.google.devtools.mobileharness.fe.v6.service.host.handlers;

import static com.google.common.truth.Truth.assertThat;
import static com.google.common.truth.extensions.proto.ProtoTruth.assertThat;
import static com.google.common.util.concurrent.Futures.immediateFuture;
import static com.google.common.util.concurrent.MoreExecutors.newDirectExecutorService;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.google.common.collect.ImmutableList;
import com.google.common.util.concurrent.ListeningExecutorService;
import com.google.devtools.mobileharness.api.model.proto.Device.DeviceCompositeDimension;
import com.google.devtools.mobileharness.api.model.proto.Device.DeviceCondition;
import com.google.devtools.mobileharness.api.model.proto.Device.DeviceDimension;
import com.google.devtools.mobileharness.api.model.proto.Device.DeviceFeature;
import com.google.devtools.mobileharness.api.model.proto.Device.DeviceLocator;
import com.google.devtools.mobileharness.api.model.proto.Device.DeviceStatus;
import com.google.devtools.mobileharness.api.model.proto.Device.HealthCategory;
import com.google.devtools.mobileharness.api.query.proto.LabQueryProto.DeviceInfo;
import com.google.devtools.mobileharness.api.query.proto.LabQueryProto.DeviceList;
import com.google.devtools.mobileharness.api.query.proto.LabQueryProto.LabData;
import com.google.devtools.mobileharness.api.query.proto.LabQueryProto.LabQuery;
import com.google.devtools.mobileharness.api.query.proto.LabQueryProto.LabQueryResult;
import com.google.devtools.mobileharness.api.query.proto.LabQueryProto.LabQueryResult.LabView;
import com.google.devtools.mobileharness.fe.v6.service.device.handlers.DeviceActionsBuilder;
import com.google.devtools.mobileharness.fe.v6.service.device.provider.RunningTestInfoProvider;
import com.google.devtools.mobileharness.fe.v6.service.proto.common.ActionButtonState;
import com.google.devtools.mobileharness.fe.v6.service.proto.device.DeviceActions;
import com.google.devtools.mobileharness.fe.v6.service.proto.device.DeviceType;
import com.google.devtools.mobileharness.fe.v6.service.proto.device.FlashActionInfo;
import com.google.devtools.mobileharness.fe.v6.service.proto.device.HealthAndActivityInfo;
import com.google.devtools.mobileharness.fe.v6.service.proto.device.HealthState;
import com.google.devtools.mobileharness.fe.v6.service.proto.host.DeviceHealthState;
import com.google.devtools.mobileharness.fe.v6.service.proto.host.DeviceSummary;
import com.google.devtools.mobileharness.fe.v6.service.proto.host.GetHostDeviceSummariesRequest;
import com.google.devtools.mobileharness.fe.v6.service.proto.host.GetHostDeviceSummariesResponse;
import com.google.devtools.mobileharness.fe.v6.service.shared.auth.GroupMembershipProvider;
import com.google.devtools.mobileharness.fe.v6.service.shared.providers.LabInfoProvider;
import com.google.devtools.mobileharness.fe.v6.service.shared.remotecontrol.RemoteControlEligibilityChecker;
import com.google.devtools.mobileharness.fe.v6.service.shared.remotecontrol.RemoteControlEligibilityResult;
import com.google.devtools.mobileharness.fe.v6.service.util.UniverseScope;
import com.google.devtools.mobileharness.shared.labinfo.proto.LabInfoServiceProto.GetLabInfoRequest;
import com.google.devtools.mobileharness.shared.labinfo.proto.LabInfoServiceProto.GetLabInfoResponse;
import com.google.inject.Guice;
import com.google.inject.testing.fieldbinder.Bind;
import com.google.inject.testing.fieldbinder.BoundFieldModule;
import com.google.wireless.qa.mobileharness.shared.api.spec.TestbedDeviceSpec;
import com.google.wireless.qa.mobileharness.shared.proto.Common.StrPair;
import com.google.wireless.qa.mobileharness.shared.proto.Device.SubDeviceDimensions;
import java.time.Instant;
import java.time.InstantSource;
import java.util.Base64;
import javax.inject.Inject;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.JUnit4;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.MockitoJUnit;
import org.mockito.junit.MockitoRule;

@RunWith(JUnit4.class)
public final class GetHostDeviceSummariesHandlerTest {

  private static final String HOST_NAME = "test.host";
  private static final String DEVICE_ID = "device_id";
  private static final GetHostDeviceSummariesRequest REQUEST =
      GetHostDeviceSummariesRequest.newBuilder().setHostName(HOST_NAME).build();
  private static final Instant NOW = Instant.parse("2025-11-21T10:00:00Z");
  private static final UniverseScope UNIVERSE = new UniverseScope.SelfUniverse();
  private static final DeviceActions MOCKED_ACTIONS =
      DeviceActions.newBuilder()
          .setScreenshot(ActionButtonState.newBuilder().setIsReady(true).build())
          .setRemoteControl(ActionButtonState.newBuilder().setIsReady(true).build())
          .setFlash(
              FlashActionInfo.newBuilder()
                  .setState(ActionButtonState.newBuilder().setIsReady(true).build())
                  .build())
          .setConfiguration(ActionButtonState.newBuilder().setIsReady(true).build())
          .setDecommission(ActionButtonState.newBuilder().setIsReady(true).build())
          .build();

  private static final DeviceInfo DEVICE_INFO =
      DeviceInfo.newBuilder()
          .setDeviceLocator(DeviceLocator.newBuilder().setId(DEVICE_ID))
          .setDeviceStatus(DeviceStatus.IDLE)
          .setDeviceFeature(
              DeviceFeature.newBuilder()
                  .addType("AndroidRealDevice")
                  .setCompositeDimension(
                      DeviceCompositeDimension.newBuilder()
                          .addSupportedDimension(
                              DeviceDimension.newBuilder().setName("model").setValue("pixel 6"))
                          .addRequiredDimension(
                              DeviceDimension.newBuilder().setName("pool").setValue("shared"))))
          .build();

  private static final GetLabInfoResponse LAB_INFO_RESPONSE =
      GetLabInfoResponse.newBuilder()
          .setLabQueryResult(
              LabQueryResult.newBuilder()
                  .setLabView(
                      LabView.newBuilder()
                          .addLabData(
                              LabData.newBuilder()
                                  .setDeviceList(
                                      DeviceList.newBuilder().addDeviceInfo(DEVICE_INFO)))))
          .build();

  @Rule public final MockitoRule mocks = MockitoJUnit.rule();

  @Bind @Mock private LabInfoProvider labInfoProvider;

  @Bind @Mock private GroupMembershipProvider groupMembershipProvider;
  @Bind private ListeningExecutorService executorService = newDirectExecutorService();

  @Bind @Mock private RemoteControlEligibilityChecker remoteControlEligibilityChecker;
  @Bind @Mock private DeviceActionsBuilder deviceActionsBuilder;
  @Bind @Mock private DeviceSummaryCustomizer deviceSummaryCustomizer;
  @Bind @Mock private RunningTestInfoProvider runningTestInfoProvider;
  @Bind private InstantSource instantSource = InstantSource.fixed(NOW);

  @Inject private GetHostDeviceSummariesHandler getHostDeviceSummariesHandler;

  @Before
  public void setUp() {
    Guice.createInjector(BoundFieldModule.of(this)).injectMembers(this);
    when(remoteControlEligibilityChecker.checkTechnicalEligibility(any()))
        .thenReturn(RemoteControlEligibilityResult.builder().setIsEligible(true).build());
    when(deviceActionsBuilder.buildDeviceActions(any(), any())).thenReturn(MOCKED_ACTIONS);
  }

  @Test
  public void getHostDeviceSummaries_success() throws Exception {
    when(labInfoProvider.getLabInfoAsync(any(), any(UniverseScope.class)))
        .thenReturn(immediateFuture(LAB_INFO_RESPONSE));

    GetHostDeviceSummariesResponse response =
        getHostDeviceSummariesHandler.getHostDeviceSummaries(REQUEST, UNIVERSE).get();

    assertThat(response.getDeviceSummariesList()).hasSize(1);
    DeviceActions expectedActions = MOCKED_ACTIONS;
    DeviceSummary expectedDeviceSummary =
        DeviceSummary.newBuilder()
            .setId(DEVICE_ID)
            .setHealthState(
                DeviceHealthState.newBuilder()
                    .setHealth(HealthState.IN_SERVICE_IDLE)
                    .setTitle("In Service (Idle)")
                    .setTooltip("The device is healthy and ready for new tasks."))
            .addTypes(DeviceType.newBuilder().setType("AndroidRealDevice").setIsAbnormal(false))
            .setDeviceStatus(
                HealthAndActivityInfo.DeviceStatus.newBuilder()
                    .setStatus("IDLE")
                    .setIsCritical(false))
            .setRequiredDims("pool:shared")
            .setModel("pixel 6")
            .setActions(expectedActions)
            .build();
    assertThat(response.getDeviceSummaries(0)).isEqualTo(expectedDeviceSummary);
  }

  @Test
  public void getHostDeviceSummaries_withDeviceError_populatesHasDeviceError() throws Exception {
    DeviceInfo failedDeviceInfo =
        DeviceInfo.newBuilder()
            .setDeviceLocator(DeviceLocator.newBuilder().setId("failed_device"))
            .setDeviceStatus(DeviceStatus.FAILED)
            .setDeviceFeature(DeviceFeature.newBuilder().addType("AndroidRealDevice"))
            .setHealthCategory(HealthCategory.HEALTH_CATEGORY_NEED_MANUAL_REPAIR)
            .setDeviceCondition(DeviceCondition.newBuilder().setHasDeviceError(true))
            .build();

    when(labInfoProvider.getLabInfoAsync(any(), any(UniverseScope.class)))
        .thenReturn(
            immediateFuture(
                GetLabInfoResponse.newBuilder()
                    .setLabQueryResult(
                        LabQueryResult.newBuilder()
                            .setLabView(
                                LabView.newBuilder()
                                    .addLabData(
                                        LabData.newBuilder()
                                            .setDeviceList(
                                                DeviceList.newBuilder()
                                                    .addDeviceInfo(failedDeviceInfo)))))
                    .build()));

    GetHostDeviceSummariesResponse response =
        getHostDeviceSummariesHandler.getHostDeviceSummaries(REQUEST, UNIVERSE).get();

    assertThat(response.getDeviceSummariesList()).hasSize(1);
    assertThat(response.getDeviceSummaries(0).getHasDeviceError()).isTrue();
  }

  @Test
  public void getHostDeviceSummaries_noDevices_returnsEmpty() throws Exception {
    when(labInfoProvider.getLabInfoAsync(any(), any(UniverseScope.class)))
        .thenReturn(immediateFuture(GetLabInfoResponse.getDefaultInstance()));

    GetHostDeviceSummariesResponse response =
        getHostDeviceSummariesHandler.getHostDeviceSummaries(REQUEST, UNIVERSE).get();

    assertThat(response.getDeviceSummariesList()).isEmpty();
    // An empty breakdown is still present, so the page shows that the host has no devices.
    assertThat(response.hasHealthBreakdown()).isTrue();
    assertThat(response.getHealthBreakdown()).isEqualToDefaultInstance();
  }

  @Test
  public void getHostDeviceSummaries_multipleDevicesAndDimensions_success() throws Exception {
    DeviceInfo deviceInfoBusy =
        DeviceInfo.newBuilder()
            .setDeviceLocator(DeviceLocator.newBuilder().setId("device_id_2"))
            .setDeviceStatus(DeviceStatus.BUSY)
            .setDeviceFeature(
                DeviceFeature.newBuilder()
                    .addType("IosRealDevice")
                    .setCompositeDimension(
                        DeviceCompositeDimension.newBuilder()
                            .addSupportedDimension(
                                DeviceDimension.newBuilder().setName("model").setValue("iphone10"))
                            .addSupportedDimension(
                                DeviceDimension.newBuilder()
                                    .setName("software_version")
                                    .setValue("15"))))
            .build();
    GetLabInfoResponse labInfoResponseMultiple =
        GetLabInfoResponse.newBuilder()
            .setLabQueryResult(
                LabQueryResult.newBuilder()
                    .setLabView(
                        LabView.newBuilder()
                            .addLabData(
                                LabData.newBuilder()
                                    .setDeviceList(
                                        DeviceList.newBuilder()
                                            .addDeviceInfo(DEVICE_INFO)
                                            .addDeviceInfo(deviceInfoBusy)))))
            .build();
    when(labInfoProvider.getLabInfoAsync(any(), any(UniverseScope.class)))
        .thenReturn(immediateFuture(labInfoResponseMultiple));

    GetHostDeviceSummariesResponse response =
        getHostDeviceSummariesHandler.getHostDeviceSummaries(REQUEST, UNIVERSE).get();

    assertThat(response.getDeviceSummariesList()).hasSize(2);
    assertThat(response.getDeviceSummaries(0).getId()).isEqualTo(DEVICE_ID);
    assertThat(response.getDeviceSummaries(1).getId()).isEqualTo("device_id_2");
    assertThat(response.getDeviceSummaries(1).getHealthState().getHealth())
        .isEqualTo(HealthState.IN_SERVICE_BUSY);
    assertThat(response.getDeviceSummaries(1).getLabel()).isEmpty();
    assertThat(response.getDeviceSummaries(1).getRequiredDims()).isEmpty();
    assertThat(response.getDeviceSummaries(1).getModel()).isEqualTo("iphone10");
    assertThat(response.getDeviceSummaries(1).getVersion()).isEqualTo("15");
    verifyNoInteractions(runningTestInfoProvider);
    assertThat(response.getHealthBreakdown())
        .isEqualTo(
            new DeviceHealthBreakdownBuilder()
                .build(ImmutableList.of(DEVICE_INFO, deviceInfoBusy)));
  }

  @Test
  public void getHostDeviceSummaries_busyDevices_skipsRunningTestLookup() throws Exception {
    DeviceInfo busyHealthyDevice =
        DeviceInfo.newBuilder()
            .setDeviceLocator(DeviceLocator.newBuilder().setId("busy_healthy"))
            .setDeviceStatus(DeviceStatus.BUSY)
            .setDeviceFeature(DeviceFeature.newBuilder().addType("AndroidRealDevice"))
            .build();
    DeviceInfo busyRecoveringDevice =
        DeviceInfo.newBuilder()
            .setDeviceLocator(DeviceLocator.newBuilder().setId("busy_recovering"))
            .setDeviceStatus(DeviceStatus.BUSY)
            .setDeviceFeature(DeviceFeature.newBuilder().addType("FailedDevice"))
            .build();
    when(labInfoProvider.getLabInfoAsync(any(), any(UniverseScope.class)))
        .thenReturn(
            immediateFuture(
                GetLabInfoResponse.newBuilder()
                    .setLabQueryResult(
                        LabQueryResult.newBuilder()
                            .setLabView(
                                LabView.newBuilder()
                                    .addLabData(
                                        LabData.newBuilder()
                                            .setDeviceList(
                                                DeviceList.newBuilder()
                                                    .addDeviceInfo(busyHealthyDevice)
                                                    .addDeviceInfo(busyRecoveringDevice)))))
                    .build()));

    GetHostDeviceSummariesResponse response =
        getHostDeviceSummariesHandler.getHostDeviceSummaries(REQUEST, UNIVERSE).get();

    assertThat(response.getDeviceSummariesList()).hasSize(2);
    assertThat(response.getDeviceSummaries(0).getHealthState().getHealth())
        .isEqualTo(HealthState.IN_SERVICE_BUSY);
    assertThat(response.getDeviceSummaries(0).getHealthState().getTitle())
        .isEqualTo("In Service (Busy)");
    assertThat(response.getDeviceSummaries(1).getHealthState().getHealth())
        .isEqualTo(HealthState.OUT_OF_SERVICE_RECOVERING);
    assertThat(response.getDeviceSummaries(1).getHealthState().getTitle())
        .isEqualTo("In Auto Recovery");
    verifyNoInteractions(runningTestInfoProvider);
  }

  @Test
  public void getHostDeviceSummaries_withTestbedDevice_populatesSubDevices() throws Exception {
    SubDeviceDimensions subDeviceDimensions =
        SubDeviceDimensions.newBuilder()
            .addSubDeviceDimension(
                SubDeviceDimensions.SubDeviceDimension.newBuilder()
                    .setDeviceId("sub_device_1")
                    .addDeviceDimension(
                        StrPair.newBuilder()
                            .setName(TestbedDeviceSpec.MH_DEVICE_TYPE_KEY)
                            .setValue("AndroidRealDevice"))
                    .addDeviceDimension(
                        StrPair.newBuilder().setName("model").setValue("pixel 5").build()))
            .build();
    String encodedSubDeviceDimensions =
        Base64.getEncoder().encodeToString(subDeviceDimensions.toByteArray());
    DeviceInfo testbedDeviceInfo =
        DeviceInfo.newBuilder()
            .setDeviceLocator(DeviceLocator.newBuilder().setId("testbed_device"))
            .setDeviceStatus(DeviceStatus.IDLE)
            .setDeviceFeature(
                DeviceFeature.newBuilder()
                    .addType("TestbedDevice")
                    .setCompositeDimension(
                        DeviceCompositeDimension.newBuilder()
                            .addSupportedDimension(
                                DeviceDimension.newBuilder()
                                    .setName(TestbedDeviceSpec.SUBDEVICE_DIMENSIONS_KEY)
                                    .setValue(encodedSubDeviceDimensions))))
            .build();
    when(labInfoProvider.getLabInfoAsync(any(), any(UniverseScope.class)))
        .thenReturn(
            immediateFuture(
                GetLabInfoResponse.newBuilder()
                    .setLabQueryResult(
                        LabQueryResult.newBuilder()
                            .setLabView(
                                LabView.newBuilder()
                                    .addLabData(
                                        LabData.newBuilder()
                                            .setDeviceList(
                                                DeviceList.newBuilder()
                                                    .addDeviceInfo(testbedDeviceInfo)))))
                    .build()));

    GetHostDeviceSummariesResponse response =
        getHostDeviceSummariesHandler.getHostDeviceSummaries(REQUEST, UNIVERSE).get();

    assertThat(response.getDeviceSummaries(0).getId()).isEqualTo("testbed_device");
    assertThat(response.getDeviceSummaries(0).getSubDevicesList()).hasSize(1);
  }

  @Test
  public void getHostDeviceSummaries_withDuplicateSubDeviceDimensions_success() throws Exception {
    SubDeviceDimensions subDeviceDimensions =
        SubDeviceDimensions.newBuilder()
            .addSubDeviceDimension(
                SubDeviceDimensions.SubDeviceDimension.newBuilder()
                    .setDeviceId("sub_device_1")
                    .addDeviceDimension(StrPair.newBuilder().setName("dim1").setValue("val1"))
                    .addDeviceDimension(StrPair.newBuilder().setName("dim1").setValue("val2")))
            .build();
    String encodedSubDeviceDimensions =
        Base64.getEncoder().encodeToString(subDeviceDimensions.toByteArray());
    DeviceInfo testbedDeviceInfo =
        DeviceInfo.newBuilder()
            .setDeviceLocator(DeviceLocator.newBuilder().setId("testbed_device"))
            .setDeviceStatus(DeviceStatus.IDLE)
            .setDeviceFeature(
                DeviceFeature.newBuilder()
                    .addType("TestbedDevice")
                    .setCompositeDimension(
                        DeviceCompositeDimension.newBuilder()
                            .addSupportedDimension(
                                DeviceDimension.newBuilder()
                                    .setName(TestbedDeviceSpec.SUBDEVICE_DIMENSIONS_KEY)
                                    .setValue(encodedSubDeviceDimensions))))
            .build();
    when(labInfoProvider.getLabInfoAsync(any(), any(UniverseScope.class)))
        .thenReturn(
            immediateFuture(
                GetLabInfoResponse.newBuilder()
                    .setLabQueryResult(
                        LabQueryResult.newBuilder()
                            .setLabView(
                                LabView.newBuilder()
                                    .addLabData(
                                        LabData.newBuilder()
                                            .setDeviceList(
                                                DeviceList.newBuilder()
                                                    .addDeviceInfo(testbedDeviceInfo)))))
                    .build()));

    GetHostDeviceSummariesResponse response =
        getHostDeviceSummariesHandler.getHostDeviceSummaries(REQUEST, UNIVERSE).get();

    assertThat(response.getDeviceSummariesList()).hasSize(1);
    assertThat(response.getDeviceSummaries(0).getSubDevicesCount()).isEqualTo(1);
    // The merge function (v1, v2) -> v1 should keep "val1"
    assertThat(response.getDeviceSummaries(0).getSubDevices(0).getDimensionsList())
        .contains(
            com.google.devtools.mobileharness.fe.v6.service.proto.common.DeviceDimension
                .newBuilder()
                .setName("dim1")
                .setValue("val1")
                .build());
  }

  @Test
  public void getHostDeviceSummaries_masksOutLabInfoInLabQuery() throws Exception {
    when(labInfoProvider.getLabInfoAsync(any(), any(UniverseScope.class)))
        .thenReturn(immediateFuture(LAB_INFO_RESPONSE));

    getHostDeviceSummariesHandler.getHostDeviceSummaries(REQUEST, UNIVERSE).get();

    ArgumentCaptor<GetLabInfoRequest> requestCaptor =
        ArgumentCaptor.forClass(GetLabInfoRequest.class);
    verify(labInfoProvider).getLabInfoAsync(requestCaptor.capture(), eq(UNIVERSE));

    LabQuery labQuery = requestCaptor.getValue().getLabQuery();
    assertThat(labQuery.hasMask()).isTrue();
    assertThat(labQuery.getMask().hasLabInfoMask()).isTrue();
    assertThat(labQuery.getMask().getLabInfoMask().hasFieldMask()).isTrue();
    assertThat(labQuery.getMask().getLabInfoMask().getFieldMask().getPathsList()).isEmpty();
    assertThat(labQuery.getMask().hasDeviceInfoMask()).isFalse();
  }

  @Test
  public void getHostDeviceSummaries_appliesTheDeploymentCustomizer() throws Exception {
    doAnswer(invocation -> {
          DeviceSummary.Builder deviceSummary = invocation.getArgument(1);
          deviceSummary.setRunTarget("corot");
          return null;
        })
        .when(deviceSummaryCustomizer)
        .customize(any(), any());
    when(labInfoProvider.getLabInfoAsync(any(), any(UniverseScope.class)))
        .thenReturn(immediateFuture(LAB_INFO_RESPONSE));

    GetHostDeviceSummariesResponse response =
        getHostDeviceSummariesHandler.getHostDeviceSummaries(REQUEST, UNIVERSE).get();

    verify(deviceSummaryCustomizer).customize(eq(DEVICE_INFO), any());
    assertThat(response.getDeviceSummaries(0).getRunTarget()).isEqualTo("corot");
  }
}
