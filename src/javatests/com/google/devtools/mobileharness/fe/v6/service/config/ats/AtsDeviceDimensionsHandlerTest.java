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

package com.google.devtools.mobileharness.fe.v6.service.config.ats;

import static com.google.common.truth.Truth.assertThat;
import static com.google.common.util.concurrent.Futures.immediateFuture;
import static com.google.common.util.concurrent.Futures.immediateVoidFuture;
import static com.google.common.util.concurrent.MoreExecutors.newDirectExecutorService;
import static org.junit.Assert.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.google.common.util.concurrent.ListeningExecutorService;
import com.google.devtools.mobileharness.api.deviceconfig.proto.Basic.BasicDeviceConfig;
import com.google.devtools.mobileharness.api.deviceconfig.proto.Basic.WifiConfig;
import com.google.devtools.mobileharness.api.deviceconfig.proto.Device.DeviceConfig;
import com.google.devtools.mobileharness.api.deviceconfig.proto.Lab.LabConfig;
import com.google.devtools.mobileharness.api.model.proto.Device.DeviceCompositeDimension;
import com.google.devtools.mobileharness.api.model.proto.Device.DeviceDimension;
import com.google.devtools.mobileharness.api.model.proto.Device.DeviceLocator;
import com.google.devtools.mobileharness.api.model.proto.Lab.HostProperties;
import com.google.devtools.mobileharness.api.model.proto.Lab.HostProperty;
import com.google.devtools.mobileharness.api.model.proto.Lab.LabLocator;
import com.google.devtools.mobileharness.api.query.proto.LabQueryProto.DeviceInfo;
import com.google.devtools.mobileharness.api.query.proto.LabQueryProto.DeviceList;
import com.google.devtools.mobileharness.api.query.proto.LabQueryProto.LabData;
import com.google.devtools.mobileharness.api.query.proto.LabQueryProto.LabInfo;
import com.google.devtools.mobileharness.api.query.proto.LabQueryProto.LabQueryResult;
import com.google.devtools.mobileharness.api.query.proto.LabQueryProto.LabQueryResult.LabView;
import com.google.devtools.mobileharness.fe.v6.service.config.handlers.FakeBatchFleet;
import com.google.devtools.mobileharness.fe.v6.service.config.util.BatchDeviceConfigPolicy;
import com.google.devtools.mobileharness.fe.v6.service.config.util.ConfigPusherHelper;
import com.google.devtools.mobileharness.fe.v6.service.config.util.ConfigServiceCapability;
import com.google.devtools.mobileharness.fe.v6.service.config.util.ConfigServiceCapabilityFactory;
import com.google.devtools.mobileharness.fe.v6.service.config.util.NoOpConfigPusherHelper;
import com.google.devtools.mobileharness.fe.v6.service.config.util.OssBatchDeviceConfigPolicy;
import com.google.devtools.mobileharness.fe.v6.service.errors.FeServiceException;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.AtsCandidateDimensionKey;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.AtsDeviceDimension;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.DimensionList;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.GetDeviceDimensionsRequest;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.GetDeviceDimensionsResponse;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.UpdateDeviceDimensionsRequest;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.UpdateDeviceDimensionsResponse;
import com.google.devtools.mobileharness.fe.v6.service.shared.auth.IamPermissionChecker;
import com.google.devtools.mobileharness.fe.v6.service.shared.providers.ConfigurationProvider;
import com.google.devtools.mobileharness.fe.v6.service.shared.providers.LabInfoProvider;
import com.google.devtools.mobileharness.fe.v6.service.util.Environment;
import com.google.devtools.mobileharness.fe.v6.service.util.UniverseScope;
import com.google.devtools.mobileharness.shared.labinfo.proto.LabInfoServiceProto.GetLabInfoResponse;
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
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.MockitoJUnit;
import org.mockito.junit.MockitoRule;

@RunWith(JUnit4.class)
public final class AtsDeviceDimensionsHandlerTest {

  @Rule public final MockitoRule mocks = MockitoJUnit.rule();

  @Bind @Mock private LabInfoProvider labInfoProvider;
  @Bind @Mock private ConfigurationProvider configurationProvider;
  @Bind @Mock private ConfigServiceCapabilityFactory configServiceCapabilityFactory;
  @Bind @Mock private IamPermissionChecker iamPermissionChecker;
  @Bind @Mock private Environment environment;
  @Mock private ConfigServiceCapability configServiceCapability;

  @Bind private final ConfigPusherHelper configPusherHelper = new NoOpConfigPusherHelper();
  @Bind private final BatchDeviceConfigPolicy policy = new OssBatchDeviceConfigPolicy();
  @Bind private final ListeningExecutorService executor = newDirectExecutorService();

  @Inject private AtsDeviceDimensionsHandler handler;

  private FakeBatchFleet fleet;

  @Before
  public void setUp() {
    when(configServiceCapabilityFactory.create(any(UniverseScope.class)))
        .thenReturn(configServiceCapability);
    when(environment.isGoogleInternal()).thenReturn(false);
    when(environment.isAts()).thenReturn(true);
    when(iamPermissionChecker.canConfigDevice(any(), any(), any()))
        .thenReturn(immediateFuture(true));
    when(configurationProvider.updateDeviceConfig(any(), any(), eq(UniverseScope.SELF)))
        .thenReturn(immediateVoidFuture());

    fleet =
        new FakeBatchFleet(
                labInfoProvider, configurationProvider, iamPermissionChecker, UniverseScope.SELF)
            .install();

    Guice.createInjector(BoundFieldModule.of(this)).injectMembers(this);
  }

  @Test
  public void getDeviceDimensions_excludesSubdeviceAndReturnsControllerCandidates()
      throws Exception {
    DeviceConfig dev1 =
        DeviceConfig.newBuilder()
            .setUuid("dev-1")
            .setBasicConfig(
                BasicDeviceConfig.newBuilder()
                    .setCompositeDimension(
                        DeviceCompositeDimension.newBuilder()
                            .addSupportedDimension(dim("skip_suw_app", "app1"))
                            .addSupportedDimension(dim("skip_suw_app", "app2"))
                            .addSupportedDimension(dim("subdevice_dimensions", "hidden"))
                            .addRequiredDimension(dim("pool", "shared"))))
            .build();
    DeviceConfig dev2 =
        DeviceConfig.newBuilder()
            .setUuid("dev-2")
            .setBasicConfig(
                BasicDeviceConfig.newBuilder()
                    .setCompositeDimension(
                        DeviceCompositeDimension.newBuilder()
                            .addRequiredDimension(dim("pool", "special"))))
            .build();
    fleet.addDevice("dev-1", "host-a", Optional.of(dev1));
    fleet.addDevice("dev-2", "host-b", Optional.of(dev2));
    fleet.setFleetQueryResponse(
        labViewResponse(labData("host-a", "dev-1"), labData("host-b", "dev-2")));

    GetDeviceDimensionsResponse response =
        handler
            .getDeviceDimensions(
                GetDeviceDimensionsRequest.newBuilder().setDeviceId("dev-1").build())
            .get();

    assertThat(response.getDeviceId()).isEqualTo("dev-1");
    assertThat(response.getHostName()).isEqualTo("host-a");
    assertThat(response.getDeviceCount()).isEqualTo(2);
    assertThat(response.getDimensionsList())
        .containsExactly(
            AtsDeviceDimension.newBuilder()
                .setName("skip_suw_app")
                .setDimensionList(DimensionList.DIMENSION_LIST_SUPPORTED)
                .addValues("app1")
                .addValues("app2")
                .build(),
            AtsDeviceDimension.newBuilder()
                .setName("pool")
                .setDimensionList(DimensionList.DIMENSION_LIST_REQUIRED)
                .addValues("shared")
                .build())
        .inOrder();
    assertThat(response.getCuratedDimensionsList()).hasSize(4);
    assertThat(response.getSystemDimensionNamesList()).contains("subdevice_dimensions");
    assertThat(response.getCandidateKeysList())
        .containsExactly(
            AtsCandidateDimensionKey.newBuilder()
                .setDimensionName("pool")
                .setDimensionList(DimensionList.DIMENSION_LIST_REQUIRED)
                .setDeviceCount(2)
                .build(),
            AtsCandidateDimensionKey.newBuilder()
                .setDimensionName("skip_suw_app")
                .setDimensionList(DimensionList.DIMENSION_LIST_SUPPORTED)
                .setDeviceCount(1)
                .build())
        .inOrder();
  }

  @Test
  public void getDeviceDimensions_deviceNotFound_returnsNotFound() {
    fleet.setFleetQueryResponse(labViewResponse(labData("host-a", "dev-1")));

    ExecutionException thrown =
        assertThrows(
            ExecutionException.class,
            () ->
                handler
                    .getDeviceDimensions(
                        GetDeviceDimensionsRequest.newBuilder().setDeviceId("missing").build())
                    .get());

    assertThat(((FeServiceException) thrown.getCause()).getCode()).isEqualTo(Status.Code.NOT_FOUND);
  }

  @Test
  // Verifies legacy default_wifi is preserved when updating dimensions.
  @SuppressWarnings("deprecation")
  public void updateDeviceDimensions_preservesSubdeviceDimensionsAndUnrelatedFields()
      throws Exception {
    DeviceConfig existing =
        DeviceConfig.newBuilder()
            .setUuid("dev-1")
            .setBasicConfig(
                BasicDeviceConfig.newBuilder()
                    .addOwner("alice")
                    .setDefaultWifi(WifiConfig.newBuilder().setSsid("LabWifi"))
                    .setCompositeDimension(
                        DeviceCompositeDimension.newBuilder()
                            .addSupportedDimension(dim("subdevice_dimensions", "sub-sup"))
                            .addSupportedDimension(dim("old_key", "old_val"))
                            .addRequiredDimension(dim("subdevice_dimensions", "sub-req"))
                            .addRequiredDimension(dim("pool", "old_pool"))))
            .build();
    fleet.addDevice("dev-1", "host-a", Optional.of(existing));

    UpdateDeviceDimensionsRequest request =
        UpdateDeviceDimensionsRequest.newBuilder()
            .setDeviceId("dev-1")
            .setHostName("host-a")
            .addDimensions(
                AtsDeviceDimension.newBuilder()
                    .setName("recovery")
                    .setDimensionList(DimensionList.DIMENSION_LIST_SUPPORTED)
                    .addValues("test_harness"))
            .addDimensions(
                AtsDeviceDimension.newBuilder()
                    .setName("pool")
                    .setDimensionList(DimensionList.DIMENSION_LIST_REQUIRED)
                    .addValues("shared"))
            .build();

    UpdateDeviceDimensionsResponse response = handler.updateDeviceDimensions(request).get();

    assertThat(response.getDimensionsList()).hasSize(2);
    ArgumentCaptor<DeviceConfig> captor = ArgumentCaptor.forClass(DeviceConfig.class);
    verify(configurationProvider)
        .updateDeviceConfig(eq("dev-1"), captor.capture(), eq(UniverseScope.SELF));
    DeviceConfig written = captor.getValue();
    assertThat(written.getBasicConfig().getOwnerList()).containsExactly("alice");
    assertThat(written.getBasicConfig().getDefaultWifi().getSsid()).isEqualTo("LabWifi");
    assertThat(written.getBasicConfig().getCompositeDimension().getSupportedDimensionList())
        .containsExactly(dim("subdevice_dimensions", "sub-sup"), dim("recovery", "test_harness"))
        .inOrder();
    assertThat(written.getBasicConfig().getCompositeDimension().getRequiredDimensionList())
        .containsExactly(dim("subdevice_dimensions", "sub-req"), dim("pool", "shared"))
        .inOrder();
  }

  @Test
  public void updateDeviceDimensions_notFoundAndHostManaged_mapToCanonicalErrors() {
    fleet.addDevice("dev-shared", "host-shared", Optional.empty());
    fleet.setLabConfig(
        "host-shared",
        LabConfig.newBuilder()
            .setHostName("host-shared")
            .setHostProperties(
                HostProperties.newBuilder()
                    .addHostProperty(
                        HostProperty.newBuilder().setKey("device_config_mode").setValue("host")))
            .build());

    ExecutionException notFound =
        assertThrows(
            ExecutionException.class,
            () ->
                handler
                    .updateDeviceDimensions(
                        UpdateDeviceDimensionsRequest.newBuilder().setDeviceId("missing").build())
                    .get());
    assertThat(((FeServiceException) notFound.getCause()).getCode())
        .isEqualTo(Status.Code.NOT_FOUND);

    ExecutionException hostManaged =
        assertThrows(
            ExecutionException.class,
            () ->
                handler
                    .updateDeviceDimensions(
                        UpdateDeviceDimensionsRequest.newBuilder()
                            .setDeviceId("dev-shared")
                            .setHostName("host-shared")
                            .build())
                    .get());
    assertThat(((FeServiceException) hostManaged.getCause()).getCode())
        .isEqualTo(Status.Code.FAILED_PRECONDITION);
  }

  @Test
  public void getDeviceDimensions_hostNameDisambiguatesCollidingDeviceId() throws Exception {
    fleet.addDevice("dup-dev", "host-a", Optional.empty());
    fleet.addDevice("dup-dev", "host-b", Optional.empty());
    fleet.setFleetQueryResponse(
        labViewResponse(labData("host-a", "dup-dev"), labData("host-b", "dup-dev")));

    GetDeviceDimensionsResponse response =
        handler
            .getDeviceDimensions(
                GetDeviceDimensionsRequest.newBuilder()
                    .setDeviceId("dup-dev")
                    .setHostName("host-b")
                    .build())
            .get();

    assertThat(response.getHostName()).isEqualTo("host-b");
  }

  @Test
  public void updateDeviceDimensions_rejectsInvalidDeviceIdDuplicateKeyAndReservedValue() {
    ExecutionException badId =
        assertThrows(
            ExecutionException.class,
            () ->
                handler
                    .updateDeviceDimensions(
                        UpdateDeviceDimensionsRequest.newBuilder()
                            .setDeviceId("invalid device id")
                            .build())
                    .get());
    assertThat(((FeServiceException) badId.getCause()).getCode())
        .isEqualTo(Status.Code.INVALID_ARGUMENT);

    UpdateDeviceDimensionsRequest duplicateKeyReq =
        UpdateDeviceDimensionsRequest.newBuilder()
            .setDeviceId("dev-1")
            .addDimensions(
                AtsDeviceDimension.newBuilder()
                    .setName("pool")
                    .setDimensionList(DimensionList.DIMENSION_LIST_REQUIRED)
                    .addValues("a"))
            .addDimensions(
                AtsDeviceDimension.newBuilder()
                    .setName("pool")
                    .setDimensionList(DimensionList.DIMENSION_LIST_REQUIRED)
                    .addValues("b"))
            .build();
    ExecutionException dupErr =
        assertThrows(
            ExecutionException.class, () -> handler.updateDeviceDimensions(duplicateKeyReq).get());
    assertThat(((FeServiceException) dupErr.getCause()).getCode())
        .isEqualTo(Status.Code.INVALID_ARGUMENT);

    UpdateDeviceDimensionsRequest excludeValReq =
        UpdateDeviceDimensionsRequest.newBuilder()
            .setDeviceId("dev-1")
            .addDimensions(
                AtsDeviceDimension.newBuilder()
                    .setName("pool")
                    .setDimensionList(DimensionList.DIMENSION_LIST_REQUIRED)
                    .addValues("exclude"))
            .build();
    ExecutionException excludeErr =
        assertThrows(
            ExecutionException.class, () -> handler.updateDeviceDimensions(excludeValReq).get());
    assertThat(((FeServiceException) excludeErr.getCause()).getCode())
        .isEqualTo(Status.Code.INVALID_ARGUMENT);
  }

  private static DeviceDimension dim(String name, String value) {
    return DeviceDimension.newBuilder().setName(name).setValue(value).build();
  }

  private static LabData labData(String hostName, String... deviceIds) {
    DeviceList.Builder devices = DeviceList.newBuilder();
    for (String id : deviceIds) {
      devices.addDeviceInfo(
          DeviceInfo.newBuilder()
              .setDeviceLocator(
                  DeviceLocator.newBuilder()
                      .setId(id)
                      .setLabLocator(LabLocator.newBuilder().setHostName(hostName))));
    }
    return LabData.newBuilder()
        .setLabInfo(
            LabInfo.newBuilder().setLabLocator(LabLocator.newBuilder().setHostName(hostName)))
        .setDeviceList(devices)
        .build();
  }

  private static GetLabInfoResponse labViewResponse(LabData... labs) {
    LabView.Builder view = LabView.newBuilder();
    for (LabData lab : labs) {
      view.addLabData(lab);
    }
    return GetLabInfoResponse.newBuilder()
        .setLabQueryResult(LabQueryResult.newBuilder().setLabView(view))
        .build();
  }
}
