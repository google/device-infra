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

import static com.google.common.collect.ImmutableList.toImmutableList;
import static com.google.common.truth.Truth.assertThat;
import static com.google.common.truth.extensions.proto.ProtoTruth.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.google.common.collect.ImmutableList;
import com.google.common.util.concurrent.Futures;
import com.google.common.util.concurrent.ListeningExecutorService;
import com.google.common.util.concurrent.MoreExecutors;
import com.google.devtools.mobileharness.api.model.proto.Device.DeviceCompositeDimension;
import com.google.devtools.mobileharness.api.model.proto.Device.DeviceFeature;
import com.google.devtools.mobileharness.api.model.proto.Device.DeviceLocator;
import com.google.devtools.mobileharness.api.model.proto.Device.DeviceStatus;
import com.google.devtools.mobileharness.api.query.proto.LabQueryProto;
import com.google.devtools.mobileharness.api.query.proto.LabQueryProto.DeviceInfo;
import com.google.devtools.mobileharness.api.query.proto.LabQueryProto.DeviceList;
import com.google.devtools.mobileharness.api.query.proto.LabQueryProto.LabData;
import com.google.devtools.mobileharness.api.query.proto.LabQueryProto.LabQueryResult.LabView;
import com.google.devtools.mobileharness.fe.v6.service.proto.common.DeviceDimension;
import com.google.devtools.mobileharness.fe.v6.service.proto.device.DeviceType;
import com.google.devtools.mobileharness.fe.v6.service.proto.device.SubDeviceInfo;
import com.google.devtools.mobileharness.fe.v6.service.proto.host.CheckRemoteControlEligibilityRequest;
import com.google.devtools.mobileharness.fe.v6.service.proto.host.CheckRemoteControlEligibilityResponse;
import com.google.devtools.mobileharness.fe.v6.service.proto.host.DeviceEligibilityResult;
import com.google.devtools.mobileharness.fe.v6.service.proto.host.DeviceProxyType;
import com.google.devtools.mobileharness.fe.v6.service.proto.host.EligibilityStatus;
import com.google.devtools.mobileharness.fe.v6.service.proto.host.IneligibilityReasonCode;
import com.google.devtools.mobileharness.fe.v6.service.proto.host.RunAsCandidate;
import com.google.devtools.mobileharness.fe.v6.service.shared.SubDeviceInfoListFactory;
import com.google.devtools.mobileharness.fe.v6.service.shared.providers.LabInfoProvider;
import com.google.devtools.mobileharness.fe.v6.service.shared.remotecontrol.RemoteControlEligibilityChecker;
import com.google.devtools.mobileharness.fe.v6.service.shared.remotecontrol.RemoteControlEligibilityContext;
import com.google.devtools.mobileharness.fe.v6.service.shared.remotecontrol.RemoteControlEligibilityResult;
import com.google.devtools.mobileharness.fe.v6.service.util.UniverseScope;
import com.google.devtools.mobileharness.shared.labinfo.proto.LabInfoServiceProto.GetLabInfoResponse;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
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
public final class CheckRemoteControlEligibilityHandlerTest {

  @Rule public final MockitoRule mocks = MockitoJUnit.rule();
  private CheckRemoteControlEligibilityHandler handler;
  private static final UniverseScope UNIVERSE = new UniverseScope.SelfUniverse();
  private static final String DEVICE_ID_1 = "device_id_1";
  private static final String DEVICE_ID_2 = "device_id_2";
  private static final DeviceInfo DEVICE_INFO_1 =
      DeviceInfo.newBuilder()
          .setDeviceLocator(DeviceLocator.newBuilder().setId(DEVICE_ID_1))
          .setDeviceStatus(DeviceStatus.IDLE)
          .build();
  private static final DeviceInfo DEVICE_INFO_2 =
      DeviceInfo.newBuilder()
          .setDeviceLocator(DeviceLocator.newBuilder().setId(DEVICE_ID_2))
          .setDeviceStatus(DeviceStatus.IDLE)
          .build();

  @Mock private LabInfoProvider labInfoProvider;
  @Mock private SubDeviceInfoListFactory subDeviceInfoListFactory;
  @Mock private RemoteControlEligibilityChecker remoteControlEligibilityChecker;
  private final ListeningExecutorService executor = MoreExecutors.newDirectExecutorService();

  @Before
  public void setUp() {
    handler =
        new CheckRemoteControlEligibilityHandler(
            labInfoProvider, remoteControlEligibilityChecker, subDeviceInfoListFactory, executor);
    when(subDeviceInfoListFactory.create(any())).thenReturn(ImmutableList.of());
  }

  @Test
  public void checkRemoteControlEligibility_noTargets_returnsDefaultInstance() throws Exception {
    CheckRemoteControlEligibilityRequest request =
        CheckRemoteControlEligibilityRequest.newBuilder().setHostName("test_host").build();

    when(labInfoProvider.getLabInfoAsync(any(), any(UniverseScope.class)))
        .thenReturn(Futures.immediateFuture(GetLabInfoResponse.getDefaultInstance()));

    CheckRemoteControlEligibilityResponse response =
        handler.checkRemoteControlEligibility(request, Optional.of("user"), UNIVERSE).get();

    assertThat(response).isEqualToDefaultInstance();
    verify(labInfoProvider, never()).getLabInfoAsync(any(), any(UniverseScope.class));
  }

  @Test
  public void checkRemoteControlEligibility_noUsername_returnsPermissionDenied() throws Exception {
    CheckRemoteControlEligibilityRequest request =
        CheckRemoteControlEligibilityRequest.newBuilder()
            .setHostName("test_host")
            .addTargets(
                CheckRemoteControlEligibilityRequest.DeviceTarget.newBuilder()
                    .setDeviceId(DEVICE_ID_1))
            .build();

    CheckRemoteControlEligibilityResponse response =
        handler.checkRemoteControlEligibility(request, Optional.empty(), UNIVERSE).get();

    assertThat(response)
        .isEqualTo(
            CheckRemoteControlEligibilityResponse.newBuilder()
                .setStatus(EligibilityStatus.BLOCK_ALL_PERMISSION_DENIED)
                .build());
  }

  @Test
  public void checkRemoteControlEligibility_emptyUsername_returnsPermissionDenied()
      throws Exception {
    CheckRemoteControlEligibilityRequest request =
        CheckRemoteControlEligibilityRequest.newBuilder()
            .setHostName("test_host")
            .addTargets(
                CheckRemoteControlEligibilityRequest.DeviceTarget.newBuilder()
                    .setDeviceId(DEVICE_ID_1))
            .build();

    CheckRemoteControlEligibilityResponse response =
        handler.checkRemoteControlEligibility(request, Optional.of(""), UNIVERSE).get();

    assertThat(response)
        .isEqualTo(
            CheckRemoteControlEligibilityResponse.newBuilder()
                .setStatus(EligibilityStatus.BLOCK_ALL_PERMISSION_DENIED)
                .build());
    verify(labInfoProvider, never()).getLabInfoAsync(any(), any(UniverseScope.class));
  }

  @Test
  public void checkRemoteControlEligibility_deviceNotFound() throws Exception {
    CheckRemoteControlEligibilityRequest request =
        CheckRemoteControlEligibilityRequest.newBuilder()
            .setHostName("test_host")
            .addTargets(
                CheckRemoteControlEligibilityRequest.DeviceTarget.newBuilder()
                    .setDeviceId(DEVICE_ID_1))
            .build();
    setUpLabInfoResponse(ImmutableList.of());
    CheckRemoteControlEligibilityResponse response =
        handler.checkRemoteControlEligibility(request, Optional.of("user"), UNIVERSE).get();

    assertThat(response.getResultsList()).hasSize(1);
    assertThat(response.getResults(0).getIsEligible()).isFalse();
    assertThat(response.getResults(0).getIneligibilityReason().getCode())
        .isEqualTo(IneligibilityReasonCode.DEVICE_NOT_FOUND);
    assertThat(response.getStatus()).isEqualTo(EligibilityStatus.BLOCK_DEVICES_INELIGIBLE);
  }

  @Test
  public void checkRemoteControlEligibility_subDeviceEligible() throws Exception {
    String subDeviceId = "sub_device_id";
    when(subDeviceInfoListFactory.create(any()))
        .thenReturn(ImmutableList.of(SubDeviceInfo.newBuilder().setId(subDeviceId).build()));
    CheckRemoteControlEligibilityRequest request =
        CheckRemoteControlEligibilityRequest.newBuilder()
            .setHostName("test_host")
            .addTargets(
                CheckRemoteControlEligibilityRequest.DeviceTarget.newBuilder()
                    .setDeviceId(DEVICE_ID_1)
                    .setSubDeviceId(subDeviceId))
            .build();
    setUpLabInfoResponse(ImmutableList.of(DEVICE_INFO_1));
    setUpEligibilityChecker(
        RemoteControlEligibilityResult.builder()
            .setIsEligible(true)
            .setRunAsCandidates(ImmutableList.of(userCandidate("user")))
            .setSupportedProxyTypes(ImmutableList.of(DeviceProxyType.ADB_ONLY))
            .build());

    CheckRemoteControlEligibilityResponse response =
        handler.checkRemoteControlEligibility(request, Optional.of("user"), UNIVERSE).get();

    assertThat(response.getResultsList()).hasSize(1);
    assertThat(response.getResults(0).getIsEligible()).isTrue();
    assertThat(response.getResults(0).getDeviceId()).isEqualTo(subDeviceId);
    ArgumentCaptor<RemoteControlEligibilityContext> captor =
        ArgumentCaptor.forClass(RemoteControlEligibilityContext.class);
    verify(remoteControlEligibilityChecker).enrichEligibleResult(captor.capture());
    assertThat(captor.getValue().isSubDevice()).isTrue();
  }

  @Test
  public void checkRemoteControlEligibility_subDeviceNotFound() throws Exception {
    String subDeviceId = "sub_device_id";
    CheckRemoteControlEligibilityRequest request =
        CheckRemoteControlEligibilityRequest.newBuilder()
            .setHostName("test_host")
            .addTargets(
                CheckRemoteControlEligibilityRequest.DeviceTarget.newBuilder()
                    .setDeviceId(DEVICE_ID_1)
                    .setSubDeviceId(subDeviceId))
            .build();
    setUpLabInfoResponse(ImmutableList.of(DEVICE_INFO_1));

    CheckRemoteControlEligibilityResponse response =
        handler.checkRemoteControlEligibility(request, Optional.of("user"), UNIVERSE).get();

    assertThat(response.getResultsList()).hasSize(1);
    assertThat(response.getResults(0).getIsEligible()).isFalse();
    assertThat(response.getResults(0).getIneligibilityReason().getCode())
        .isEqualTo(IneligibilityReasonCode.DEVICE_NOT_FOUND);
    assertThat(response.getResults(0).getIneligibilityReason().getMessage())
        .contains("SubDevice sub_device_id of device device_id_1 not found");
  }

  @Test
  public void
      checkRemoteControlEligibility_testbedDeviceWithCommSubDevice_setsHasCommSubDeviceTrue()
          throws Exception {
    String subDeviceId = "sub_device_id";
    SubDeviceInfo subDeviceInfo =
        SubDeviceInfo.newBuilder()
            .setId(subDeviceId)
            .addDimensions(
                DeviceDimension.newBuilder().setName("communication_type").setValue("ADB"))
            .build();
    when(subDeviceInfoListFactory.create(any())).thenReturn(ImmutableList.of(subDeviceInfo));

    DeviceInfo testbedDevice =
        DEVICE_INFO_1.toBuilder()
            .setDeviceFeature(DeviceFeature.newBuilder().addType("TestbedDevice"))
            .build();

    CheckRemoteControlEligibilityRequest request =
        CheckRemoteControlEligibilityRequest.newBuilder()
            .setHostName("test_host")
            .addTargets(
                CheckRemoteControlEligibilityRequest.DeviceTarget.newBuilder()
                    .setDeviceId(DEVICE_ID_1))
            .build();
    setUpLabInfoResponse(ImmutableList.of(testbedDevice));
    setUpEligibilityChecker(
        RemoteControlEligibilityResult.builder()
            .setIsEligible(true)
            .setRunAsCandidates(ImmutableList.of(userCandidate("user")))
            .build());

    handler.checkRemoteControlEligibility(request, Optional.of("user"), UNIVERSE).get();

    ArgumentCaptor<RemoteControlEligibilityContext> captor =
        ArgumentCaptor.forClass(RemoteControlEligibilityContext.class);
    verify(remoteControlEligibilityChecker).enrichEligibleResult(captor.capture());

    List<RemoteControlEligibilityContext> contexts = captor.getAllValues();
    Optional<RemoteControlEligibilityContext> testbedContext =
        contexts.stream().filter(c -> !c.isSubDevice()).findFirst();

    assertThat(testbedContext.isPresent()).isTrue();
    assertThat(testbedContext.get().hasCommSubDevice()).isTrue();
  }

  @Test
  public void
      checkRemoteControlEligibility_testbedDeviceWithoutCommSubDevice_setsHasCommSubDeviceFalse()
          throws Exception {
    String subDeviceId = "sub_device_id";
    SubDeviceInfo subDeviceInfo = SubDeviceInfo.newBuilder().setId(subDeviceId).build();
    when(subDeviceInfoListFactory.create(any())).thenReturn(ImmutableList.of(subDeviceInfo));

    DeviceInfo testbedDevice =
        DEVICE_INFO_1.toBuilder()
            .setDeviceFeature(DeviceFeature.newBuilder().addType("TestbedDevice"))
            .build();

    CheckRemoteControlEligibilityRequest request =
        CheckRemoteControlEligibilityRequest.newBuilder()
            .setHostName("test_host")
            .addTargets(
                CheckRemoteControlEligibilityRequest.DeviceTarget.newBuilder()
                    .setDeviceId(DEVICE_ID_1))
            .build();
    setUpLabInfoResponse(ImmutableList.of(testbedDevice));
    setUpEligibilityChecker(
        RemoteControlEligibilityResult.builder()
            .setIsEligible(true)
            .setRunAsCandidates(ImmutableList.of(userCandidate("user")))
            .build());

    handler.checkRemoteControlEligibility(request, Optional.of("user"), UNIVERSE).get();

    ArgumentCaptor<RemoteControlEligibilityContext> captor =
        ArgumentCaptor.forClass(RemoteControlEligibilityContext.class);
    verify(remoteControlEligibilityChecker).enrichEligibleResult(captor.capture());

    List<RemoteControlEligibilityContext> contexts = captor.getAllValues();
    Optional<RemoteControlEligibilityContext> testbedContext =
        contexts.stream().filter(c -> !c.isSubDevice()).findFirst();

    assertThat(testbedContext.isPresent()).isTrue();
    assertThat(testbedContext.get().hasCommSubDevice()).isFalse();
  }

  @Test
  public void checkRemoteControlEligibility_nonTestbedDevice_setsHasCommSubDeviceFalse()
      throws Exception {
    DeviceInfo androidDevice =
        DEVICE_INFO_1.toBuilder()
            .setDeviceFeature(DeviceFeature.newBuilder().addType("AndroidRealDevice"))
            .build();

    CheckRemoteControlEligibilityRequest request =
        CheckRemoteControlEligibilityRequest.newBuilder()
            .setHostName("test_host")
            .addTargets(
                CheckRemoteControlEligibilityRequest.DeviceTarget.newBuilder()
                    .setDeviceId(DEVICE_ID_1))
            .build();
    setUpLabInfoResponse(ImmutableList.of(androidDevice));
    setUpEligibilityChecker(
        RemoteControlEligibilityResult.builder()
            .setIsEligible(true)
            .setRunAsCandidates(ImmutableList.of(userCandidate("user")))
            .build());

    handler.checkRemoteControlEligibility(request, Optional.of("user"), UNIVERSE).get();

    ArgumentCaptor<RemoteControlEligibilityContext> captor =
        ArgumentCaptor.forClass(RemoteControlEligibilityContext.class);
    verify(remoteControlEligibilityChecker).enrichEligibleResult(captor.capture());

    List<RemoteControlEligibilityContext> contexts = captor.getAllValues();
    Optional<RemoteControlEligibilityContext> deviceContext =
        contexts.stream().filter(c -> c.types().contains("AndroidRealDevice")).findFirst();

    assertThat(deviceContext.isPresent()).isTrue();
    assertThat(deviceContext.get().hasCommSubDevice()).isFalse();
  }

  @Test
  public void checkRemoteControlEligibility_testbedDeviceEligible_returnsSubDeviceResults()
      throws Exception {
    when(subDeviceInfoListFactory.create(any()))
        .thenReturn(ImmutableList.of(SubDeviceInfo.newBuilder().setId("sub1").build()));
    DeviceInfo testbedDevice =
        DEVICE_INFO_1.toBuilder()
            .setDeviceFeature(DeviceFeature.newBuilder().addType("TestbedDevice"))
            .build();
    CheckRemoteControlEligibilityRequest request =
        CheckRemoteControlEligibilityRequest.newBuilder()
            .setHostName("test_host")
            .addTargets(
                CheckRemoteControlEligibilityRequest.DeviceTarget.newBuilder()
                    .setDeviceId(DEVICE_ID_1))
            .build();
    setUpLabInfoResponse(ImmutableList.of(testbedDevice));
    RemoteControlEligibilityResult eligibleResult =
        RemoteControlEligibilityResult.builder()
            .setIsEligible(true)
            .setRunAsCandidates(ImmutableList.of(userCandidate("user")))
            .build();

    setUpEligibilityChecker(eligibleResult);

    CheckRemoteControlEligibilityResponse response =
        handler.checkRemoteControlEligibility(request, Optional.of("user"), UNIVERSE).get();

    assertThat(response.getResultsList()).hasSize(1);
    assertThat(response.getResults(0).getIsEligible()).isTrue();
    assertThat(response.getResults(0).getSubDeviceResultsList()).hasSize(1);
    assertThat(response.getResults(0).getSubDeviceResults(0).getDeviceId()).isEqualTo("sub1");
    verify(subDeviceInfoListFactory).create(any());
    verify(remoteControlEligibilityChecker)
        .checkTechnicalEligibility(argThat(c -> c != null && c.isSubDevice()));
    verify(remoteControlEligibilityChecker, never())
        .enrichEligibleResult(argThat(c -> c != null && c.isSubDevice()));
  }

  @Test
  public void checkRemoteControlEligibility_testbedDeviceIneligible_doesNotReturnSubDeviceResults()
      throws Exception {
    when(subDeviceInfoListFactory.create(any()))
        .thenReturn(ImmutableList.of(SubDeviceInfo.newBuilder().setId("sub1").build()));
    DeviceInfo testbedDevice =
        DEVICE_INFO_1.toBuilder()
            .setDeviceFeature(DeviceFeature.newBuilder().addType("TestbedDevice"))
            .build();
    CheckRemoteControlEligibilityRequest request =
        CheckRemoteControlEligibilityRequest.newBuilder()
            .setHostName("test_host")
            .addTargets(
                CheckRemoteControlEligibilityRequest.DeviceTarget.newBuilder()
                    .setDeviceId(DEVICE_ID_1))
            .build();
    setUpLabInfoResponse(ImmutableList.of(testbedDevice));
    setUpEligibilityChecker(
        RemoteControlEligibilityResult.builder()
            .setIsEligible(false)
            .setReasonCode(IneligibilityReasonCode.ACID_NOT_SUPPORTED)
            .build());

    CheckRemoteControlEligibilityResponse response =
        handler.checkRemoteControlEligibility(request, Optional.of("user"), UNIVERSE).get();

    assertThat(response.getResultsList()).hasSize(1);
    assertThat(response.getResults(0).getIsEligible()).isFalse();
    assertThat(response.getResults(0).getSubDeviceResultsList()).isEmpty();
  }

  @Test
  public void checkRemoteControlEligibility_testbedDeviceWithNonAndroidSubDevice_subDeviceEligible()
      throws Exception {
    SubDeviceInfo subDeviceInfo =
        SubDeviceInfo.newBuilder()
            .setId("sub1")
            .addTypes(DeviceType.newBuilder().setType("UsbDevice"))
            .build();
    when(subDeviceInfoListFactory.create(any())).thenReturn(ImmutableList.of(subDeviceInfo));
    DeviceInfo testbedDevice =
        DEVICE_INFO_1.toBuilder()
            .setDeviceFeature(DeviceFeature.newBuilder().addType("TestbedDevice"))
            .build();
    CheckRemoteControlEligibilityRequest request =
        CheckRemoteControlEligibilityRequest.newBuilder()
            .setHostName("test_host")
            .addTargets(
                CheckRemoteControlEligibilityRequest.DeviceTarget.newBuilder()
                    .setDeviceId(DEVICE_ID_1))
            .build();
    setUpLabInfoResponse(ImmutableList.of(testbedDevice));

    RemoteControlEligibilityResult eligibleResult =
        RemoteControlEligibilityResult.builder()
            .setIsEligible(true)
            .setRunAsCandidates(ImmutableList.of(userCandidate("user")))
            .build();

    setUpEligibilityChecker(eligibleResult);

    CheckRemoteControlEligibilityResponse response =
        handler.checkRemoteControlEligibility(request, Optional.of("user"), UNIVERSE).get();

    assertThat(response.getResultsList()).hasSize(1);
    assertThat(response.getResults(0).getSubDeviceResultsList()).hasSize(1);
    assertThat(response.getResults(0).getSubDeviceResults(0).getIsEligible()).isTrue();
  }

  @Test
  public void checkRemoteControlEligibility_ineligibleDevice_returnsIneligibilityReason()
      throws Exception {
    CheckRemoteControlEligibilityRequest request =
        CheckRemoteControlEligibilityRequest.newBuilder()
            .setHostName("test_host")
            .addTargets(
                CheckRemoteControlEligibilityRequest.DeviceTarget.newBuilder()
                    .setDeviceId(DEVICE_ID_1))
            .build();
    setUpLabInfoResponse(ImmutableList.of(DEVICE_INFO_1));
    setUpEligibilityChecker(
        RemoteControlEligibilityResult.builder()
            .setIsEligible(false)
            .setReasonCode(IneligibilityReasonCode.ACID_NOT_SUPPORTED)
            .setReasonMessage("No AcidRemoteDriver")
            .build());

    CheckRemoteControlEligibilityResponse response =
        handler.checkRemoteControlEligibility(request, Optional.of("user"), UNIVERSE).get();

    assertThat(response.getResultsList()).hasSize(1);
    assertThat(response.getResults(0).getIsEligible()).isFalse();
    assertThat(response.getResults(0).getIneligibilityReason().getCode())
        .isEqualTo(IneligibilityReasonCode.ACID_NOT_SUPPORTED);
    assertThat(response.getResults(0).getIneligibilityReason().getMessage())
        .isEqualTo("No AcidRemoteDriver");
  }

  @Test
  public void checkRemoteControlEligibility_eligibleDevice_doesNotReturnIneligibilityReason()
      throws Exception {
    CheckRemoteControlEligibilityRequest request =
        CheckRemoteControlEligibilityRequest.newBuilder()
            .setHostName("test_host")
            .addTargets(
                CheckRemoteControlEligibilityRequest.DeviceTarget.newBuilder()
                    .setDeviceId(DEVICE_ID_1))
            .build();
    setUpLabInfoResponse(ImmutableList.of(DEVICE_INFO_1));
    setUpEligibilityChecker(
        RemoteControlEligibilityResult.builder()
            .setIsEligible(true)
            .setRunAsCandidates(ImmutableList.of(userCandidate("user")))
            .build());

    CheckRemoteControlEligibilityResponse response =
        handler.checkRemoteControlEligibility(request, Optional.of("user"), UNIVERSE).get();

    assertThat(response.getResultsList()).hasSize(1);
    assertThat(response.getResults(0).getIsEligible()).isTrue();
    assertThat(response.getResults(0).hasIneligibilityReason()).isFalse();
  }

  @Test
  public void
      checkRemoteControlEligibility_testbedDeviceWithIneligibleSubDevice_returnsSubDeviceIneligibilityReason()
          throws Exception {
    SubDeviceInfo subDeviceInfo = SubDeviceInfo.newBuilder().setId("sub1").build();
    when(subDeviceInfoListFactory.create(any())).thenReturn(ImmutableList.of(subDeviceInfo));
    DeviceInfo testbedDevice =
        DEVICE_INFO_1.toBuilder()
            .setDeviceFeature(DeviceFeature.newBuilder().addType("TestbedDevice"))
            .build();
    CheckRemoteControlEligibilityRequest request =
        CheckRemoteControlEligibilityRequest.newBuilder()
            .setHostName("test_host")
            .addTargets(
                CheckRemoteControlEligibilityRequest.DeviceTarget.newBuilder()
                    .setDeviceId(DEVICE_ID_1))
            .build();
    setUpLabInfoResponse(ImmutableList.of(testbedDevice));

    RemoteControlEligibilityResult eligibleResult =
        RemoteControlEligibilityResult.builder()
            .setIsEligible(true)
            .setRunAsCandidates(ImmutableList.of(userCandidate("user")))
            .build();

    RemoteControlEligibilityResult ineligibleResult =
        RemoteControlEligibilityResult.builder()
            .setIsEligible(false)
            .setReasonCode(IneligibilityReasonCode.ACID_NOT_SUPPORTED)
            .setReasonMessage("No AcidRemoteDriver")
            .build();

    when(remoteControlEligibilityChecker.checkTechnicalEligibility(
            argThat(c -> c != null && !c.isSubDevice())))
        .thenReturn(eligibleResult);
    when(remoteControlEligibilityChecker.enrichEligibleResult(
            argThat(c -> c != null && !c.isSubDevice())))
        .thenReturn(Futures.immediateFuture(eligibleResult));

    when(remoteControlEligibilityChecker.checkTechnicalEligibility(
            argThat(c -> c != null && c.isSubDevice())))
        .thenReturn(ineligibleResult);

    CheckRemoteControlEligibilityResponse response =
        handler.checkRemoteControlEligibility(request, Optional.of("user"), UNIVERSE).get();

    assertThat(response.getResultsList()).hasSize(1);
    assertThat(response.getResults(0).getSubDeviceResultsList()).hasSize(1);
    assertThat(response.getResults(0).getSubDeviceResults(0).getIsEligible()).isFalse();
    assertThat(response.getResults(0).getSubDeviceResults(0).getIneligibilityReason().getCode())
        .isEqualTo(IneligibilityReasonCode.ACID_NOT_SUPPORTED);
    assertThat(response.getResults(0).getSubDeviceResults(0).getIneligibilityReason().getMessage())
        .isEqualTo("No AcidRemoteDriver");
  }

  @Test
  public void checkRemoteControlEligibility_noCommonProxies_returnsBlockNoCommonProxy()
      throws Exception {
    CheckRemoteControlEligibilityRequest request =
        CheckRemoteControlEligibilityRequest.newBuilder()
            .setHostName("test_host")
            .addTargets(
                CheckRemoteControlEligibilityRequest.DeviceTarget.newBuilder()
                    .setDeviceId(DEVICE_ID_1))
            .addTargets(
                CheckRemoteControlEligibilityRequest.DeviceTarget.newBuilder()
                    .setDeviceId(DEVICE_ID_2))
            .build();

    com.google.devtools.mobileharness.api.model.proto.Device.DeviceDimension idDim1 =
        com.google.devtools.mobileharness.api.model.proto.Device.DeviceDimension.newBuilder()
            .setName("id")
            .setValue(DEVICE_ID_1)
            .build();
    DeviceInfo deviceInfo1 =
        DEVICE_INFO_1.toBuilder()
            .setDeviceFeature(
                DeviceFeature.newBuilder()
                    .setCompositeDimension(
                        DeviceCompositeDimension.newBuilder().addSupportedDimension(idDim1)))
            .build();

    com.google.devtools.mobileharness.api.model.proto.Device.DeviceDimension idDim2 =
        com.google.devtools.mobileharness.api.model.proto.Device.DeviceDimension.newBuilder()
            .setName("id")
            .setValue(DEVICE_ID_2)
            .build();
    DeviceInfo deviceInfo2 =
        DEVICE_INFO_2.toBuilder()
            .setDeviceFeature(
                DeviceFeature.newBuilder()
                    .setCompositeDimension(
                        DeviceCompositeDimension.newBuilder().addSupportedDimension(idDim2)))
            .build();

    // Several devices start together only when they are AndroidRealDevice.
    setUpLabInfoResponse(
        ImmutableList.of(
            withTypes(deviceInfo1, "AndroidRealDevice"),
            withTypes(deviceInfo2, "AndroidRealDevice")));

    RemoteControlEligibilityResult result1 =
        RemoteControlEligibilityResult.builder()
            .setIsEligible(true)
            .setSupportedProxyTypes(ImmutableList.of(DeviceProxyType.ADB_ONLY))
            .build();

    RemoteControlEligibilityResult result2 =
        RemoteControlEligibilityResult.builder()
            .setIsEligible(true)
            .setSupportedProxyTypes(ImmutableList.of(DeviceProxyType.VIDEO))
            .build();

    setUpEligibilityChecker(DEVICE_ID_1, result1);
    setUpEligibilityChecker(DEVICE_ID_2, result2);

    CheckRemoteControlEligibilityResponse response =
        handler.checkRemoteControlEligibility(request, Optional.of("user"), UNIVERSE).get();

    assertThat(response.getStatus()).isEqualTo(EligibilityStatus.BLOCK_NO_COMMON_PROXY);
  }

  @Test
  public void
      checkRemoteControlEligibility_multipleDevicesEligible_returnsReadyWithIntersectedRunAsCandidates()
          throws Exception {
    CheckRemoteControlEligibilityRequest request =
        CheckRemoteControlEligibilityRequest.newBuilder()
            .setHostName("test_host")
            .addTargets(
                CheckRemoteControlEligibilityRequest.DeviceTarget.newBuilder()
                    .setDeviceId(DEVICE_ID_1))
            .addTargets(
                CheckRemoteControlEligibilityRequest.DeviceTarget.newBuilder()
                    .setDeviceId(DEVICE_ID_2))
            .build();

    com.google.devtools.mobileharness.api.model.proto.Device.DeviceDimension idDim1 =
        com.google.devtools.mobileharness.api.model.proto.Device.DeviceDimension.newBuilder()
            .setName("id")
            .setValue(DEVICE_ID_1)
            .build();
    DeviceInfo deviceInfo1 =
        DEVICE_INFO_1.toBuilder()
            .setDeviceFeature(
                DeviceFeature.newBuilder()
                    .setCompositeDimension(
                        DeviceCompositeDimension.newBuilder().addSupportedDimension(idDim1)))
            .build();

    com.google.devtools.mobileharness.api.model.proto.Device.DeviceDimension idDim2 =
        com.google.devtools.mobileharness.api.model.proto.Device.DeviceDimension.newBuilder()
            .setName("id")
            .setValue(DEVICE_ID_2)
            .build();
    DeviceInfo deviceInfo2 =
        DEVICE_INFO_2.toBuilder()
            .setDeviceFeature(
                DeviceFeature.newBuilder()
                    .setCompositeDimension(
                        DeviceCompositeDimension.newBuilder().addSupportedDimension(idDim2)))
            .build();

    // Several devices start together only when they are AndroidRealDevice.
    setUpLabInfoResponse(
        ImmutableList.of(
            withTypes(deviceInfo1, "AndroidRealDevice"),
            withTypes(deviceInfo2, "AndroidRealDevice")));

    RemoteControlEligibilityResult result1 =
        RemoteControlEligibilityResult.builder()
            .setIsEligible(true)
            .setRunAsCandidates(groupCandidates("user1", "user2", "user3"))
            .setSupportedProxyTypes(ImmutableList.of(DeviceProxyType.ADB_ONLY))
            .build();

    RemoteControlEligibilityResult result2 =
        RemoteControlEligibilityResult.builder()
            .setIsEligible(true)
            .setRunAsCandidates(groupCandidates("user2", "user3", "user4"))
            .setSupportedProxyTypes(ImmutableList.of(DeviceProxyType.ADB_ONLY))
            .build();

    setUpEligibilityChecker(DEVICE_ID_1, result1);
    setUpEligibilityChecker(DEVICE_ID_2, result2);

    CheckRemoteControlEligibilityResponse response =
        handler.checkRemoteControlEligibility(request, Optional.of("user"), UNIVERSE).get();

    assertThat(response.getStatus()).isEqualTo(EligibilityStatus.READY);
    assertThat(response.getSessionOptions().getCommonRunAsOptionsList())
        .containsExactly(groupCandidate("user2"), groupCandidate("user3"));
  }

  @Test
  public void
      checkRemoteControlEligibility_mixOfEligibleAndIneligible_populatesSessionOptionsFromEligibleOnly()
          throws Exception {
    CheckRemoteControlEligibilityRequest request =
        CheckRemoteControlEligibilityRequest.newBuilder()
            .setHostName("test_host")
            .addTargets(
                CheckRemoteControlEligibilityRequest.DeviceTarget.newBuilder()
                    .setDeviceId(DEVICE_ID_1))
            .addTargets(
                CheckRemoteControlEligibilityRequest.DeviceTarget.newBuilder()
                    .setDeviceId(DEVICE_ID_2))
            .build();

    com.google.devtools.mobileharness.api.model.proto.Device.DeviceDimension idDim1 =
        com.google.devtools.mobileharness.api.model.proto.Device.DeviceDimension.newBuilder()
            .setName("id")
            .setValue(DEVICE_ID_1)
            .build();
    com.google.devtools.mobileharness.api.model.proto.Device.DeviceDimension poolDim1 =
        com.google.devtools.mobileharness.api.model.proto.Device.DeviceDimension.newBuilder()
            .setName("pool")
            .setValue("dedicated")
            .build();
    DeviceInfo deviceInfo1 =
        DEVICE_INFO_1.toBuilder()
            .setDeviceFeature(
                DeviceFeature.newBuilder()
                    .setCompositeDimension(
                        DeviceCompositeDimension.newBuilder()
                            .addSupportedDimension(idDim1)
                            .addSupportedDimension(poolDim1)))
            .build();

    com.google.devtools.mobileharness.api.model.proto.Device.DeviceDimension idDim2 =
        com.google.devtools.mobileharness.api.model.proto.Device.DeviceDimension.newBuilder()
            .setName("id")
            .setValue(DEVICE_ID_2)
            .build();
    com.google.devtools.mobileharness.api.model.proto.Device.DeviceDimension poolDim2 =
        com.google.devtools.mobileharness.api.model.proto.Device.DeviceDimension.newBuilder()
            .setName("pool")
            .setValue("shared")
            .build();
    DeviceInfo deviceInfo2 =
        DEVICE_INFO_2.toBuilder()
            .setDeviceFeature(
                DeviceFeature.newBuilder()
                    .setCompositeDimension(
                        DeviceCompositeDimension.newBuilder()
                            .addSupportedDimension(idDim2)
                            .addSupportedDimension(poolDim2)))
            .build();

    setUpLabInfoResponse(ImmutableList.of(deviceInfo1, deviceInfo2));

    RemoteControlEligibilityResult result1 =
        RemoteControlEligibilityResult.builder()
            .setIsEligible(true)
            .setRunAsCandidates(groupCandidates("user1"))
            .setSupportedProxyTypes(ImmutableList.of(DeviceProxyType.ADB_ONLY))
            .build();

    RemoteControlEligibilityResult result2 =
        RemoteControlEligibilityResult.builder()
            .setIsEligible(false)
            .setReasonCode(IneligibilityReasonCode.DEVICE_NOT_IDLE)
            .setReasonMessage("Device is busy")
            .build();

    setUpEligibilityChecker(DEVICE_ID_1, result1);
    setUpEligibilityChecker(DEVICE_ID_2, result2);

    CheckRemoteControlEligibilityResponse response =
        handler.checkRemoteControlEligibility(request, Optional.of("user"), UNIVERSE).get();

    // Partial eligibility returns READY with session_options computed strictly from eligible
    // devices (maxDurationHours=12, not 3 from the skipped shared-pool device).
    assertThat(response.getStatus()).isEqualTo(EligibilityStatus.READY);
    assertThat(response.hasSessionOptions()).isTrue();
    assertThat(response.getSessionOptions().getCommonProxyTypesList())
        .containsExactly(DeviceProxyType.ADB_ONLY);
    assertThat(response.getSessionOptions().getCommonRunAsOptionsList())
        .containsExactly(groupCandidate("user1"));
    assertThat(response.getSessionOptions().getMaxDurationHours()).isEqualTo(12);
    // The skipped device stays in the results with its reason, for the dialog to show.
    assertThat(response.getResultsList()).hasSize(2);
    assertThat(response.getResults(0).getIsEligible()).isTrue();
    assertThat(response.getResults(1).getDeviceId()).isEqualTo(DEVICE_ID_2);
    assertThat(response.getResults(1).getIsEligible()).isFalse();
    assertThat(response.getResults(1).getIneligibilityReason().getCode())
        .isEqualTo(IneligibilityReasonCode.DEVICE_NOT_IDLE);
    assertThat(response.getResults(1).getIneligibilityReason().getMessage())
        .isEqualTo("Device is busy");
  }

  @Test
  public void checkRemoteControlEligibility_eligibleSharedPoolDevice_setsMaxDurationToThreeHours()
      throws Exception {
    CheckRemoteControlEligibilityRequest request =
        CheckRemoteControlEligibilityRequest.newBuilder()
            .setHostName("test_host")
            .addTargets(
                CheckRemoteControlEligibilityRequest.DeviceTarget.newBuilder()
                    .setDeviceId(DEVICE_ID_1))
            .addTargets(
                CheckRemoteControlEligibilityRequest.DeviceTarget.newBuilder()
                    .setDeviceId(DEVICE_ID_2))
            .build();

    com.google.devtools.mobileharness.api.model.proto.Device.DeviceDimension idDim1 =
        com.google.devtools.mobileharness.api.model.proto.Device.DeviceDimension.newBuilder()
            .setName("id")
            .setValue(DEVICE_ID_1)
            .build();
    com.google.devtools.mobileharness.api.model.proto.Device.DeviceDimension poolDim1 =
        com.google.devtools.mobileharness.api.model.proto.Device.DeviceDimension.newBuilder()
            .setName("pool")
            .setValue("shared")
            .build();
    DeviceInfo deviceInfo1 =
        DEVICE_INFO_1.toBuilder()
            .setDeviceFeature(
                DeviceFeature.newBuilder()
                    .setCompositeDimension(
                        DeviceCompositeDimension.newBuilder()
                            .addSupportedDimension(idDim1)
                            .addSupportedDimension(poolDim1)))
            .build();

    com.google.devtools.mobileharness.api.model.proto.Device.DeviceDimension idDim2 =
        com.google.devtools.mobileharness.api.model.proto.Device.DeviceDimension.newBuilder()
            .setName("id")
            .setValue(DEVICE_ID_2)
            .build();
    DeviceInfo deviceInfo2 =
        DEVICE_INFO_2.toBuilder()
            .setDeviceFeature(
                DeviceFeature.newBuilder()
                    .setCompositeDimension(
                        DeviceCompositeDimension.newBuilder().addSupportedDimension(idDim2)))
            .build();

    setUpLabInfoResponse(ImmutableList.of(deviceInfo1, deviceInfo2));

    RemoteControlEligibilityResult result1 =
        RemoteControlEligibilityResult.builder()
            .setIsEligible(true)
            .setRunAsCandidates(groupCandidates("user1"))
            .setSupportedProxyTypes(ImmutableList.of(DeviceProxyType.ADB_ONLY))
            .build();

    RemoteControlEligibilityResult result2 =
        RemoteControlEligibilityResult.builder()
            .setIsEligible(false)
            .setReasonCode(IneligibilityReasonCode.DEVICE_NOT_IDLE)
            .build();

    setUpEligibilityChecker(DEVICE_ID_1, result1);
    setUpEligibilityChecker(DEVICE_ID_2, result2);

    CheckRemoteControlEligibilityResponse response =
        handler.checkRemoteControlEligibility(request, Optional.of("user"), UNIVERSE).get();

    assertThat(response.getStatus()).isEqualTo(EligibilityStatus.READY);
    assertThat(response.hasSessionOptions()).isTrue();
    assertThat(response.getSessionOptions().getMaxDurationHours()).isEqualTo(3);
  }

  @Test
  public void
      checkRemoteControlEligibility_partialEligibilityWithNoCommonProxy_returnsBlockNoCommonProxy()
          throws Exception {
    String deviceId3 = "device_id_3";
    CheckRemoteControlEligibilityRequest request =
        CheckRemoteControlEligibilityRequest.newBuilder()
            .setHostName("test_host")
            .addTargets(
                CheckRemoteControlEligibilityRequest.DeviceTarget.newBuilder()
                    .setDeviceId(DEVICE_ID_1))
            .addTargets(
                CheckRemoteControlEligibilityRequest.DeviceTarget.newBuilder()
                    .setDeviceId(DEVICE_ID_2))
            .addTargets(
                CheckRemoteControlEligibilityRequest.DeviceTarget.newBuilder()
                    .setDeviceId(deviceId3))
            .build();

    DeviceInfo deviceInfo1 =
        DEVICE_INFO_1.toBuilder()
            .setDeviceFeature(
                DeviceFeature.newBuilder()
                    .setCompositeDimension(
                        DeviceCompositeDimension.newBuilder()
                            .addSupportedDimension(
                                com.google.devtools.mobileharness.api.model.proto.Device
                                    .DeviceDimension.newBuilder()
                                    .setName("id")
                                    .setValue(DEVICE_ID_1))))
            .build();
    DeviceInfo deviceInfo2 =
        DEVICE_INFO_2.toBuilder()
            .setDeviceFeature(
                DeviceFeature.newBuilder()
                    .setCompositeDimension(
                        DeviceCompositeDimension.newBuilder()
                            .addSupportedDimension(
                                com.google.devtools.mobileharness.api.model.proto.Device
                                    .DeviceDimension.newBuilder()
                                    .setName("id")
                                    .setValue(DEVICE_ID_2))))
            .build();
    DeviceInfo deviceInfo3 =
        DeviceInfo.newBuilder()
            .setDeviceLocator(DeviceLocator.newBuilder().setId(deviceId3))
            .setDeviceStatus(DeviceStatus.BUSY)
            .setDeviceFeature(
                DeviceFeature.newBuilder()
                    .setCompositeDimension(
                        DeviceCompositeDimension.newBuilder()
                            .addSupportedDimension(
                                com.google.devtools.mobileharness.api.model.proto.Device
                                    .DeviceDimension.newBuilder()
                                    .setName("id")
                                    .setValue(deviceId3))))
            .build();

    // Several devices start together only when they are AndroidRealDevice.
    setUpLabInfoResponse(
        ImmutableList.of(
            withTypes(deviceInfo1, "AndroidRealDevice"),
            withTypes(deviceInfo2, "AndroidRealDevice"),
            deviceInfo3));

    setUpEligibilityChecker(
        DEVICE_ID_1,
        RemoteControlEligibilityResult.builder()
            .setIsEligible(true)
            .setSupportedProxyTypes(ImmutableList.of(DeviceProxyType.ADB_ONLY))
            .build());
    setUpEligibilityChecker(
        DEVICE_ID_2,
        RemoteControlEligibilityResult.builder()
            .setIsEligible(true)
            .setSupportedProxyTypes(ImmutableList.of(DeviceProxyType.SSH))
            .build());
    setUpEligibilityChecker(
        deviceId3,
        RemoteControlEligibilityResult.builder()
            .setIsEligible(false)
            .setReasonCode(IneligibilityReasonCode.DEVICE_NOT_IDLE)
            .build());

    CheckRemoteControlEligibilityResponse response =
        handler.checkRemoteControlEligibility(request, Optional.of("user"), UNIVERSE).get();

    assertThat(response.getStatus()).isEqualTo(EligibilityStatus.BLOCK_NO_COMMON_PROXY);
    assertThat(response.hasSessionOptions()).isFalse();
  }

  @Test
  public void checkRemoteControlEligibility_deviceNotFoundAndEligibleDevice_returnsReady()
      throws Exception {
    String missingDeviceId = "missing_device_id";
    CheckRemoteControlEligibilityRequest request =
        requestForDevices(DEVICE_ID_1, missingDeviceId).build();
    setUpLabInfoResponse(ImmutableList.of(deviceInPool(DEVICE_ID_1, "dedicated")));
    setUpEligibilityChecker(DEVICE_ID_1, eligibleResult());

    CheckRemoteControlEligibilityResponse response =
        handler.checkRemoteControlEligibility(request, Optional.of("user"), UNIVERSE).get();

    assertThat(response.getStatus()).isEqualTo(EligibilityStatus.READY);
    assertThat(response.getSessionOptions().getCommonProxyTypesList())
        .containsExactly(DeviceProxyType.ADB_ONLY);
    // The candidates of the only eligible device are also the common ones.
    assertThat(response.getSessionOptions().getCommonRunAsOptionsList())
        .containsExactly(groupCandidate("user1"));
    assertThat(response.getResults(0).getRunAsOptionsList())
        .containsExactly(groupCandidate("user1"));
    assertThat(response.getResults(1).getDeviceId()).isEqualTo(missingDeviceId);
    assertThat(response.getResults(1).getIneligibilityReason().getCode())
        .isEqualTo(IneligibilityReasonCode.DEVICE_NOT_FOUND);
  }

  @Test
  public void checkRemoteControlEligibility_eligibleDevice_returnsRunAsCandidates()
      throws Exception {
    CheckRemoteControlEligibilityRequest request = requestForDevices(DEVICE_ID_1).build();
    setUpLabInfoResponse(ImmutableList.of(phone(DEVICE_ID_1)));
    setUpEligibilityChecker(
        DEVICE_ID_1,
        eligibleResult(userCandidate("user"), groupCandidate("team-a"), groupCandidate("team-b")));

    CheckRemoteControlEligibilityResponse response =
        handler.checkRemoteControlEligibility(request, Optional.of("user"), UNIVERSE).get();

    assertThat(response.getResults(0).getRunAsOptionsList())
        .containsExactly(userCandidate("user"), groupCandidate("team-a"), groupCandidate("team-b"))
        .inOrder();
  }

  @Test
  public void checkRemoteControlEligibility_oneEligibleDevice_commonRunAsCandidatesAreItsOwn()
      throws Exception {
    CheckRemoteControlEligibilityRequest request = requestForDevices(DEVICE_ID_1).build();
    setUpLabInfoResponse(ImmutableList.of(phone(DEVICE_ID_1)));
    setUpEligibilityChecker(
        DEVICE_ID_1,
        eligibleResult(userCandidate("user"), groupCandidate("team-a"), groupCandidate("team-b")));

    CheckRemoteControlEligibilityResponse response =
        handler.checkRemoteControlEligibility(request, Optional.of("user"), UNIVERSE).get();

    assertThat(response.getStatus()).isEqualTo(EligibilityStatus.READY);
    assertThat(response.getSessionOptions().getCommonRunAsOptionsList())
        .containsExactly(userCandidate("user"), groupCandidate("team-a"), groupCandidate("team-b"))
        .inOrder();
  }

  @Test
  public void checkRemoteControlEligibility_oneOfTwoDevicesEligible_commonRunAsCandidatesAreItsOwn()
      throws Exception {
    CheckRemoteControlEligibilityRequest request =
        requestForDevices(DEVICE_ID_1, DEVICE_ID_2).build();
    setUpLabInfoResponse(ImmutableList.of(phone(DEVICE_ID_1), phone(DEVICE_ID_2)));
    setUpEligibilityChecker(
        DEVICE_ID_1, ineligibleResult(IneligibilityReasonCode.DEVICE_NOT_IDLE, "Not IDLE"));
    setUpEligibilityChecker(
        DEVICE_ID_2,
        eligibleResult(userCandidate("user"), groupCandidate("team-a"), groupCandidate("team-b")));

    CheckRemoteControlEligibilityResponse response =
        handler.checkRemoteControlEligibility(request, Optional.of("user"), UNIVERSE).get();

    // The ineligible device has no candidates, and it does not take part in the intersection.
    assertThat(response.getStatus()).isEqualTo(EligibilityStatus.READY);
    assertThat(response.getResults(0).getRunAsOptionsList()).isEmpty();
    assertThat(response.getSessionOptions().getCommonRunAsOptionsList())
        .containsExactly(userCandidate("user"), groupCandidate("team-a"), groupCandidate("team-b"))
        .inOrder();
  }

  @Test
  public void checkRemoteControlEligibility_twoEligibleDevices_intersectsRunAsCandidatesByName()
      throws Exception {
    CheckRemoteControlEligibilityRequest request =
        requestForDevices(DEVICE_ID_1, DEVICE_ID_2).build();
    setUpLabInfoResponse(ImmutableList.of(phone(DEVICE_ID_1), phone(DEVICE_ID_2)));
    setUpEligibilityChecker(
        DEVICE_ID_1,
        eligibleResult(
            userCandidate("user"),
            groupCandidate("team-a"),
            groupCandidate("team-b"),
            groupCandidate("team-c")));
    setUpEligibilityChecker(
        DEVICE_ID_2,
        eligibleResult(userCandidate("user"), groupCandidate("team-c"), groupCandidate("team-b")));

    CheckRemoteControlEligibilityResponse response =
        handler.checkRemoteControlEligibility(request, Optional.of("user"), UNIVERSE).get();

    // The common candidates keep the order of the first eligible device.
    assertThat(response.getStatus()).isEqualTo(EligibilityStatus.READY);
    assertThat(response.getSessionOptions().getCommonRunAsOptionsList())
        .containsExactly(userCandidate("user"), groupCandidate("team-b"), groupCandidate("team-c"))
        .inOrder();
  }

  @Test
  public void checkRemoteControlEligibility_ineligibleDevice_hasNoRunAsCandidates()
      throws Exception {
    CheckRemoteControlEligibilityRequest request = requestForDevices(DEVICE_ID_1).build();
    setUpLabInfoResponse(ImmutableList.of(phone(DEVICE_ID_1)));
    setUpEligibilityChecker(
        DEVICE_ID_1, ineligibleResult(IneligibilityReasonCode.DEVICE_NOT_IDLE, "Not IDLE"));

    CheckRemoteControlEligibilityResponse response =
        handler.checkRemoteControlEligibility(request, Optional.of("user"), UNIVERSE).get();

    assertThat(response.getResults(0).getIsEligible()).isFalse();
    assertThat(response.getResults(0).getRunAsOptionsList()).isEmpty();
  }

  @Test
  public void
      checkRemoteControlEligibility_eligibleSubDeviceOfSharedPoolDevice_setsMaxDurationToThreeHours()
          throws Exception {
    // The result of a sub-device target carries the sub-device ID, while the pool is a dimension
    // of the parent device.
    String subDeviceId = "sub_device_id";
    when(subDeviceInfoListFactory.create(any()))
        .thenReturn(ImmutableList.of(SubDeviceInfo.newBuilder().setId(subDeviceId).build()));
    CheckRemoteControlEligibilityRequest request =
        CheckRemoteControlEligibilityRequest.newBuilder()
            .setHostName("test_host")
            .addTargets(
                CheckRemoteControlEligibilityRequest.DeviceTarget.newBuilder()
                    .setDeviceId(DEVICE_ID_1)
                    .setSubDeviceId(subDeviceId))
            .build();
    setUpLabInfoResponse(ImmutableList.of(deviceInPool(DEVICE_ID_1, "shared")));
    setUpEligibilityChecker(eligibleResult());

    CheckRemoteControlEligibilityResponse response =
        handler.checkRemoteControlEligibility(request, Optional.of("user"), UNIVERSE).get();

    assertThat(response.getStatus()).isEqualTo(EligibilityStatus.READY);
    assertThat(response.getResults(0).getDeviceId()).isEqualTo(subDeviceId);
    assertThat(response.getSessionOptions().getMaxDurationHours()).isEqualTo(3);
  }

  @Test
  public void checkRemoteControlEligibility_testbedAndIneligiblePhone_testbedStaysEligible()
      throws Exception {
    CheckRemoteControlEligibilityRequest request =
        requestForDevices(DEVICE_ID_1, DEVICE_ID_2).build();
    setUpLabInfoResponse(ImmutableList.of(testbed(DEVICE_ID_1), phone(DEVICE_ID_2)));
    setUpEligibilityChecker(DEVICE_ID_1, eligibleResult());
    setUpEligibilityChecker(
        DEVICE_ID_2, ineligibleResult(IneligibilityReasonCode.DEVICE_NOT_IDLE, "Not IDLE"));

    CheckRemoteControlEligibilityResponse response =
        handler.checkRemoteControlEligibility(request, Optional.of("user"), UNIVERSE).get();

    // Only one target can start, so the testbed is controlled alone.
    assertThat(response.getStatus()).isEqualTo(EligibilityStatus.READY);
    assertThat(response.getResults(0).getIsEligible()).isTrue();
    assertThat(response.getResults(1).getIsEligible()).isFalse();
    assertThat(response.getResults(1).getIneligibilityReason().getCode())
        .isEqualTo(IneligibilityReasonCode.DEVICE_NOT_IDLE);
    assertThat(response.getResults(1).getIneligibilityReason().getMessage()).isEqualTo("Not IDLE");
  }

  @Test
  public void checkRemoteControlEligibility_testbedAndEligiblePhones_skipsTestbed()
      throws Exception {
    String testbedId = "testbed_id";
    when(subDeviceInfoListFactory.create(any()))
        .thenReturn(ImmutableList.of(SubDeviceInfo.newBuilder().setId("sub1").build()));
    CheckRemoteControlEligibilityRequest request =
        requestForDevices(DEVICE_ID_1, testbedId, DEVICE_ID_2).build();
    setUpLabInfoResponse(
        ImmutableList.of(phone(DEVICE_ID_1), testbed(testbedId), phone(DEVICE_ID_2)));
    setUpEligibilityChecker(DEVICE_ID_1, eligibleResult());
    setUpEligibilityChecker(testbedId, eligibleResult());
    setUpEligibilityChecker(DEVICE_ID_2, eligibleResult());
    setUpSubDeviceEligibilityChecker(eligibleResult());

    CheckRemoteControlEligibilityResponse response =
        handler.checkRemoteControlEligibility(request, Optional.of("user"), UNIVERSE).get();

    assertThat(response.getStatus()).isEqualTo(EligibilityStatus.READY);
    assertThat(response.getResults(0).getIsEligible()).isTrue();
    // The skipped testbed has no proxy types, Run as candidates or sub-device results.
    assertThat(response.getResults(1)).isEqualTo(skippedResult(testbedId, "Testbed runs alone"));
    assertThat(response.getResults(2).getIsEligible()).isTrue();
    // Downgraded testbed must not trigger async eligibility (MDB group) RPCs.
    verify(remoteControlEligibilityChecker, never())
        .enrichEligibleResult(
            argThat(c -> c != null && Objects.equals(c.dimensions().get("id"), testbedId)));
  }

  @Test
  public void checkRemoteControlEligibility_twoEligibleTestbeds_blocksBoth() throws Exception {
    when(subDeviceInfoListFactory.create(any()))
        .thenReturn(ImmutableList.of(SubDeviceInfo.newBuilder().setId("sub1").build()));
    CheckRemoteControlEligibilityRequest request =
        requestForDevices(DEVICE_ID_1, DEVICE_ID_2).build();
    setUpLabInfoResponse(ImmutableList.of(testbed(DEVICE_ID_1), testbed(DEVICE_ID_2)));
    setUpEligibilityChecker(DEVICE_ID_1, eligibleResult());
    setUpEligibilityChecker(DEVICE_ID_2, eligibleResult());
    setUpSubDeviceEligibilityChecker(eligibleResult());

    CheckRemoteControlEligibilityResponse response =
        handler.checkRemoteControlEligibility(request, Optional.of("user"), UNIVERSE).get();

    // No testbed is picked for the user, and zero async eligibility RPCs are issued.
    assertThat(response.getStatus()).isEqualTo(EligibilityStatus.BLOCK_DEVICES_INELIGIBLE);
    assertThat(response.hasSessionOptions()).isFalse();
    assertThat(response.getResults(0)).isEqualTo(skippedResult(DEVICE_ID_1, "Testbed runs alone"));
    assertThat(response.getResults(1)).isEqualTo(skippedResult(DEVICE_ID_2, "Testbed runs alone"));
    verify(remoteControlEligibilityChecker, never()).enrichEligibleResult(any());
  }

  @Test
  public void checkRemoteControlEligibility_twoTestbedsAndEligiblePhone_skipsTestbeds()
      throws Exception {
    String phoneId = "phone_id";
    CheckRemoteControlEligibilityRequest request =
        requestForDevices(DEVICE_ID_1, DEVICE_ID_2, phoneId).build();
    setUpLabInfoResponse(
        ImmutableList.of(testbed(DEVICE_ID_1), testbed(DEVICE_ID_2), phone(phoneId)));
    setUpEligibilityChecker(DEVICE_ID_1, eligibleResult());
    setUpEligibilityChecker(DEVICE_ID_2, eligibleResult());
    setUpEligibilityChecker(phoneId, eligibleResult());

    CheckRemoteControlEligibilityResponse response =
        handler.checkRemoteControlEligibility(request, Optional.of("user"), UNIVERSE).get();

    assertThat(response.getStatus()).isEqualTo(EligibilityStatus.READY);
    assertThat(response.getResults(0)).isEqualTo(skippedResult(DEVICE_ID_1, "Testbed runs alone"));
    assertThat(response.getResults(1)).isEqualTo(skippedResult(DEVICE_ID_2, "Testbed runs alone"));
    assertThat(response.getResults(2).getIsEligible()).isTrue();
  }

  @Test
  public void checkRemoteControlEligibility_nonAndroidDeviceAndPhone_skipsNonAndroidDevice()
      throws Exception {
    CheckRemoteControlEligibilityRequest request =
        requestForDevices(DEVICE_ID_1, DEVICE_ID_2).build();
    setUpLabInfoResponse(
        ImmutableList.of(
            withTypes(deviceInPool(DEVICE_ID_1, "dedicated"), "UsbDevice"), phone(DEVICE_ID_2)));
    setUpEligibilityChecker(DEVICE_ID_1, eligibleResult());
    setUpEligibilityChecker(DEVICE_ID_2, eligibleResult());

    CheckRemoteControlEligibilityResponse response =
        handler.checkRemoteControlEligibility(request, Optional.of("user"), UNIVERSE).get();

    assertThat(response.getStatus()).isEqualTo(EligibilityStatus.READY);
    assertThat(response.getResults(0))
        .isEqualTo(skippedResult(DEVICE_ID_1, "Not AndroidRealDevice"));
    assertThat(response.getResults(1).getIsEligible()).isTrue();
  }

  @Test
  public void checkRemoteControlEligibility_twoEligibleNonAndroidDevices_blocksBoth()
      throws Exception {
    CheckRemoteControlEligibilityRequest request =
        requestForDevices(DEVICE_ID_1, DEVICE_ID_2).build();
    setUpLabInfoResponse(
        ImmutableList.of(
            withTypes(deviceInPool(DEVICE_ID_1, "dedicated"), "UsbDevice"),
            withTypes(deviceInPool(DEVICE_ID_2, "dedicated"), "UsbDevice")));
    setUpEligibilityChecker(DEVICE_ID_1, eligibleResult());
    setUpEligibilityChecker(DEVICE_ID_2, eligibleResult());

    CheckRemoteControlEligibilityResponse response =
        handler.checkRemoteControlEligibility(request, Optional.of("user"), UNIVERSE).get();

    // No device is picked for the user.
    assertThat(response.getStatus()).isEqualTo(EligibilityStatus.BLOCK_DEVICES_INELIGIBLE);
    assertThat(response.hasSessionOptions()).isFalse();
    assertThat(response.getResults(0))
        .isEqualTo(skippedResult(DEVICE_ID_1, "Not AndroidRealDevice"));
    assertThat(response.getResults(1))
        .isEqualTo(skippedResult(DEVICE_ID_2, "Not AndroidRealDevice"));
  }

  @Test
  public void checkRemoteControlEligibility_nonAndroidDeviceAndTestbed_blocksBoth()
      throws Exception {
    CheckRemoteControlEligibilityRequest request =
        requestForDevices(DEVICE_ID_1, DEVICE_ID_2).build();
    setUpLabInfoResponse(
        ImmutableList.of(
            withTypes(deviceInPool(DEVICE_ID_1, "dedicated"), "UsbDevice"), testbed(DEVICE_ID_2)));
    setUpEligibilityChecker(DEVICE_ID_1, eligibleResult());
    setUpEligibilityChecker(DEVICE_ID_2, eligibleResult());

    CheckRemoteControlEligibilityResponse response =
        handler.checkRemoteControlEligibility(request, Optional.of("user"), UNIVERSE).get();

    assertThat(response.getStatus()).isEqualTo(EligibilityStatus.BLOCK_DEVICES_INELIGIBLE);
    assertThat(response.hasSessionOptions()).isFalse();
    assertThat(response.getResults(0))
        .isEqualTo(skippedResult(DEVICE_ID_1, "Not AndroidRealDevice"));
    assertThat(response.getResults(1)).isEqualTo(skippedResult(DEVICE_ID_2, "Testbed runs alone"));
  }

  @Test
  public void checkRemoteControlEligibility_testbedSubDeviceAndPhone_skipsSubDevice()
      throws Exception {
    String testbedId = "testbed_id";
    String subDeviceId = "sub_device_id";
    when(subDeviceInfoListFactory.create(any()))
        .thenReturn(ImmutableList.of(SubDeviceInfo.newBuilder().setId(subDeviceId).build()));
    CheckRemoteControlEligibilityRequest request =
        requestForDevices(DEVICE_ID_1)
            .addTargets(
                CheckRemoteControlEligibilityRequest.DeviceTarget.newBuilder()
                    .setDeviceId(testbedId)
                    .setSubDeviceId(subDeviceId))
            .build();
    setUpLabInfoResponse(ImmutableList.of(phone(DEVICE_ID_1), testbed(testbedId)));
    setUpEligibilityChecker(DEVICE_ID_1, eligibleResult());
    setUpSubDeviceEligibilityChecker(eligibleResult());

    CheckRemoteControlEligibilityResponse response =
        handler.checkRemoteControlEligibility(request, Optional.of("user"), UNIVERSE).get();

    assertThat(response.getStatus()).isEqualTo(EligibilityStatus.READY);
    assertThat(response.getResults(0).getIsEligible()).isTrue();
    // A sub-device target of a testbed counts as a testbed, and keeps the sub-device ID.
    assertThat(response.getResults(1)).isEqualTo(skippedResult(subDeviceId, "Testbed runs alone"));
  }

  @Test
  public void checkRemoteControlEligibility_skippedSharedPoolTestbed_doesNotShortenMaxDuration()
      throws Exception {
    String testbedId = "testbed_id";
    CheckRemoteControlEligibilityRequest request =
        requestForDevices(testbedId, DEVICE_ID_1, DEVICE_ID_2).build();
    setUpLabInfoResponse(
        ImmutableList.of(
            withTypes(deviceInPool(testbedId, "shared"), "TestbedDevice"),
            phone(DEVICE_ID_1),
            phone(DEVICE_ID_2)));
    setUpEligibilityChecker(testbedId, eligibleResult());
    setUpEligibilityChecker(DEVICE_ID_1, eligibleResult());
    setUpEligibilityChecker(DEVICE_ID_2, eligibleResult());

    CheckRemoteControlEligibilityResponse response =
        handler.checkRemoteControlEligibility(request, Optional.of("user"), UNIVERSE).get();

    assertThat(response.getStatus()).isEqualTo(EligibilityStatus.READY);
    assertThat(response.getResults(0).getIsEligible()).isFalse();
    assertThat(response.getSessionOptions().getMaxDurationHours()).isEqualTo(12);
  }

  @Test
  public void checkRemoteControlEligibility_allIneligibleOnTheirOwn_keepsReasons()
      throws Exception {
    CheckRemoteControlEligibilityRequest request =
        requestForDevices(DEVICE_ID_1, DEVICE_ID_2).build();
    setUpLabInfoResponse(ImmutableList.of(testbed(DEVICE_ID_1), phone(DEVICE_ID_2)));
    setUpEligibilityChecker(
        DEVICE_ID_1,
        ineligibleResult(IneligibilityReasonCode.ACID_NOT_SUPPORTED, "No AcidRemoteDriver"));
    setUpEligibilityChecker(
        DEVICE_ID_2, ineligibleResult(IneligibilityReasonCode.DEVICE_NOT_IDLE, "Not IDLE"));

    CheckRemoteControlEligibilityResponse response =
        handler.checkRemoteControlEligibility(request, Optional.of("user"), UNIVERSE).get();

    assertThat(response.getStatus()).isEqualTo(EligibilityStatus.BLOCK_DEVICES_INELIGIBLE);
    assertThat(response.getResults(0).getIneligibilityReason().getCode())
        .isEqualTo(IneligibilityReasonCode.ACID_NOT_SUPPORTED);
    assertThat(response.getResults(0).getIneligibilityReason().getMessage())
        .isEqualTo("No AcidRemoteDriver");
    assertThat(response.getResults(1).getIneligibilityReason().getCode())
        .isEqualTo(IneligibilityReasonCode.DEVICE_NOT_IDLE);
    assertThat(response.getResults(1).getIneligibilityReason().getMessage()).isEqualTo("Not IDLE");
  }

  private static CheckRemoteControlEligibilityRequest.Builder requestForDevices(
      String... deviceIds) {
    CheckRemoteControlEligibilityRequest.Builder request =
        CheckRemoteControlEligibilityRequest.newBuilder().setHostName("test_host");
    for (String deviceId : deviceIds) {
      request.addTargets(
          CheckRemoteControlEligibilityRequest.DeviceTarget.newBuilder().setDeviceId(deviceId));
    }
    return request;
  }

  /** Returns an idle device whose supported dimensions are its ID and the given pool. */
  private static DeviceInfo deviceInPool(String deviceId, String pool) {
    return DeviceInfo.newBuilder()
        .setDeviceLocator(DeviceLocator.newBuilder().setId(deviceId))
        .setDeviceStatus(DeviceStatus.IDLE)
        .setDeviceFeature(
            DeviceFeature.newBuilder()
                .setCompositeDimension(
                    DeviceCompositeDimension.newBuilder()
                        .addSupportedDimension(supportedDimension("id", deviceId))
                        .addSupportedDimension(supportedDimension("pool", pool))))
        .build();
  }

  private static com.google.devtools.mobileharness.api.model.proto.Device.DeviceDimension
      supportedDimension(String name, String value) {
    return com.google.devtools.mobileharness.api.model.proto.Device.DeviceDimension.newBuilder()
        .setName(name)
        .setValue(value)
        .build();
  }

  /** Returns an idle AndroidRealDevice in a dedicated pool. */
  private static DeviceInfo phone(String deviceId) {
    return withTypes(deviceInPool(deviceId, "dedicated"), "AndroidRealDevice");
  }

  /** Returns an idle TestbedDevice in a dedicated pool. */
  private static DeviceInfo testbed(String deviceId) {
    return withTypes(deviceInPool(deviceId, "dedicated"), "TestbedDevice");
  }

  /** Returns a copy of the device with the given device types added. */
  private static DeviceInfo withTypes(DeviceInfo device, String... types) {
    DeviceInfo.Builder builder = device.toBuilder();
    builder.getDeviceFeatureBuilder().addAllType(ImmutableList.copyOf(types));
    return builder.build();
  }

  private static RemoteControlEligibilityResult eligibleResult() {
    return eligibleResult(groupCandidate("user1"));
  }

  /** Returns an eligible result with the given Run as candidates. */
  private static RemoteControlEligibilityResult eligibleResult(RunAsCandidate... candidates) {
    return RemoteControlEligibilityResult.builder()
        .setIsEligible(true)
        .setRunAsCandidates(ImmutableList.copyOf(candidates))
        .setSupportedProxyTypes(ImmutableList.of(DeviceProxyType.ADB_ONLY))
        .build();
  }

  /** Returns the candidate for the caller's own account. */
  private static RunAsCandidate userCandidate(String name) {
    return RunAsCandidate.newBuilder()
        .setName(name)
        .setTooltip(name)
        .setType(RunAsCandidate.Type.USER)
        .build();
  }

  /** Returns the candidate for a group that the caller belongs to. */
  private static RunAsCandidate groupCandidate(String name) {
    return RunAsCandidate.newBuilder()
        .setName(name)
        .setTooltip(name + " (MDB group)")
        .setType(RunAsCandidate.Type.GROUP)
        .build();
  }

  private static ImmutableList<RunAsCandidate> groupCandidates(String... names) {
    return Arrays.stream(names)
        .map(CheckRemoteControlEligibilityHandlerTest::groupCandidate)
        .collect(toImmutableList());
  }

  private static RemoteControlEligibilityResult ineligibleResult(
      IneligibilityReasonCode code, String message) {
    return RemoteControlEligibilityResult.builder()
        .setIsEligible(false)
        .setReasonCode(code)
        .setReasonMessage(message)
        .build();
  }

  /**
   * Returns the result of a target that is eligible on its own but cannot start with the others.
   */
  private static DeviceEligibilityResult skippedResult(String deviceId, String message) {
    return DeviceEligibilityResult.newBuilder()
        .setDeviceId(deviceId)
        .setIsEligible(false)
        .setIneligibilityReason(
            DeviceEligibilityResult.IneligibilityReason.newBuilder()
                .setCode(IneligibilityReasonCode.DEVICE_TYPE_NOT_SUPPORTED)
                .setMessage(message))
        .build();
  }

  /** Makes the checker return {@code result} for the device with the given ID. */
  private void setUpEligibilityChecker(String deviceId, RemoteControlEligibilityResult result) {
    when(remoteControlEligibilityChecker.checkTechnicalEligibility(
            argThat(c -> c != null && Objects.equals(c.dimensions().get("id"), deviceId))))
        .thenReturn(result);
    when(remoteControlEligibilityChecker.enrichEligibleResult(
            argThat(c -> c != null && Objects.equals(c.dimensions().get("id"), deviceId))))
        .thenReturn(Futures.immediateFuture(result));
  }

  private void setUpEligibilityChecker(RemoteControlEligibilityResult result) {
    when(remoteControlEligibilityChecker.enrichEligibleResult(any()))
        .thenReturn(Futures.immediateFuture(result));
    when(remoteControlEligibilityChecker.checkTechnicalEligibility(any())).thenReturn(result);
  }

  /** Makes the checker return {@code result} for every sub-device. */
  private void setUpSubDeviceEligibilityChecker(RemoteControlEligibilityResult result) {
    when(remoteControlEligibilityChecker.enrichEligibleResult(
            argThat(c -> c != null && c.isSubDevice())))
        .thenReturn(Futures.immediateFuture(result));
    when(remoteControlEligibilityChecker.checkTechnicalEligibility(
            argThat(c -> c != null && c.isSubDevice())))
        .thenReturn(result);
  }

  private void setUpLabInfoResponse(ImmutableList<DeviceInfo> deviceInfos) {
    when(labInfoProvider.getLabInfoAsync(any(), any(UniverseScope.class)))
        .thenReturn(
            Futures.immediateFuture(
                GetLabInfoResponse.newBuilder()
                    .setLabQueryResult(
                        LabQueryProto.LabQueryResult.newBuilder()
                            .setLabView(
                                LabView.newBuilder()
                                    .addLabData(
                                        LabData.newBuilder()
                                            .setDeviceList(
                                                DeviceList.newBuilder()
                                                    .addAllDeviceInfo(deviceInfos)))))
                    .build()));
  }
}
