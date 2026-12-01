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
import static com.google.common.util.concurrent.Futures.immediateFailedFuture;
import static com.google.common.util.concurrent.Futures.immediateVoidFuture;
import static com.google.common.util.concurrent.MoreExecutors.newDirectExecutorService;
import static org.junit.Assert.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.google.common.util.concurrent.ListeningExecutorService;
import com.google.devtools.mobileharness.api.deviceconfig.proto.Basic.BasicDeviceConfig;
import com.google.devtools.mobileharness.api.deviceconfig.proto.Basic.WifiConfig;
import com.google.devtools.mobileharness.api.deviceconfig.proto.Lab.LabConfig;
import com.google.devtools.mobileharness.api.model.proto.Lab.LabLocator;
import com.google.devtools.mobileharness.api.query.proto.LabQueryProto.LabData;
import com.google.devtools.mobileharness.api.query.proto.LabQueryProto.LabInfo;
import com.google.devtools.mobileharness.api.query.proto.LabQueryProto.LabQueryResult;
import com.google.devtools.mobileharness.api.query.proto.LabQueryProto.LabQueryResult.LabView;
import com.google.devtools.mobileharness.fe.v6.service.config.handlers.FakeBatchFleet;
import com.google.devtools.mobileharness.fe.v6.service.config.util.ConfigPusherHelper;
import com.google.devtools.mobileharness.fe.v6.service.config.util.ConfigServiceCapability;
import com.google.devtools.mobileharness.fe.v6.service.config.util.ConfigServiceCapabilityFactory;
import com.google.devtools.mobileharness.fe.v6.service.config.util.NoOpConfigPusherHelper;
import com.google.devtools.mobileharness.fe.v6.service.errors.FeServiceException;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.AtsCandidateHostWifi;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.AtsHostWifiEntry;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.BatchGetHostWifiRequest;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.BatchGetHostWifiResponse;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.BatchUpdateHostWifiRequest;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.BatchUpdateHostWifiResponse;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.ClearDeviceWifi;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.DeviceConfigChangeStatus;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.DeviceWifi;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.GetHostWifiSuggestionsRequest;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.GetHostWifiSuggestionsResponse;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.TargetDeviceWifi;
import com.google.devtools.mobileharness.fe.v6.service.shared.auth.IamPermissionChecker;
import com.google.devtools.mobileharness.fe.v6.service.shared.providers.ConfigurationProvider;
import com.google.devtools.mobileharness.fe.v6.service.shared.providers.LabInfoProvider;
import com.google.devtools.mobileharness.fe.v6.service.util.UniverseScope;
import com.google.devtools.mobileharness.shared.labinfo.proto.LabInfoServiceProto.GetLabInfoResponse;
import com.google.inject.Guice;
import com.google.inject.testing.fieldbinder.Bind;
import com.google.inject.testing.fieldbinder.BoundFieldModule;
import io.grpc.Status;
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
public final class AtsHostWifiHandlerTest {

  @Rule public final MockitoRule mocks = MockitoJUnit.rule();

  @Bind @Mock private LabInfoProvider labInfoProvider;
  @Bind @Mock private ConfigurationProvider configurationProvider;
  @Bind @Mock private ConfigServiceCapabilityFactory configServiceCapabilityFactory;
  @Bind @Mock private IamPermissionChecker iamPermissionChecker;
  @Mock private ConfigServiceCapability configServiceCapability;

  @Bind private final ConfigPusherHelper configPusherHelper = new NoOpConfigPusherHelper();
  @Bind private final ListeningExecutorService executor = newDirectExecutorService();

  @Inject private AtsHostWifiHandler handler;

  private FakeBatchFleet fleet;

  @Before
  public void setUp() {
    when(configServiceCapabilityFactory.create(any(UniverseScope.class)))
        .thenReturn(configServiceCapability);
    when(configurationProvider.updateLabConfig(any(), any(), eq(UniverseScope.SELF)))
        .thenReturn(immediateVoidFuture());

    fleet =
        new FakeBatchFleet(
                labInfoProvider, configurationProvider, iamPermissionChecker, UniverseScope.SELF)
            .install();

    Guice.createInjector(BoundFieldModule.of(this)).injectMembers(this);
  }

  @Test
  public void getHostWifiSuggestions_aggregatesLabWifiConfigAndRespectsExcludeHost()
      throws Exception {
    fleet.setFleetQueryResponse(
        labViewResponse("host-1", "host-2", "host-3", "host-4", "host-fail"));
    fleet.setLabConfig(
        "host-1",
        LabConfig.newBuilder()
            .setHostName("host-1")
            .setWifiConfig(WifiConfig.newBuilder().setSsid("LabA").setPsk("p1"))
            .build());
    fleet.setLabConfig(
        "host-2",
        LabConfig.newBuilder()
            .setHostName("host-2")
            .setWifiConfig(WifiConfig.newBuilder().setSsid("LabA").setPsk("p1"))
            .build());
    fleet.setLabConfig(
        "host-3",
        LabConfig.newBuilder()
            .setHostName("host-3")
            .setWifiConfig(WifiConfig.newBuilder().setSsid("LabB").setScanSsid(true))
            .build());
    // host-4 has only legacy default_device_config.default_wifi, NOT LabConfig.wifi_config
    fleet.setLabConfig(
        "host-4",
        LabConfig.newBuilder()
            .setHostName("host-4")
            .setDefaultDeviceConfig(
                BasicDeviceConfig.newBuilder()
                    .setDefaultWifi(WifiConfig.newBuilder().setSsid("LegacyOnly")))
            .build());
    fleet.failLabConfig("host-fail");

    GetHostWifiSuggestionsResponse allHosts =
        handler.getHostWifiSuggestions(GetHostWifiSuggestionsRequest.getDefaultInstance()).get();
    assertThat(allHosts.getCandidateWifisList())
        .containsExactly(
            AtsCandidateHostWifi.newBuilder()
                .setWifi(DeviceWifi.newBuilder().setSsid("LabA").setPsk("p1"))
                .setHostCount(2)
                .build(),
            AtsCandidateHostWifi.newBuilder()
                .setWifi(DeviceWifi.newBuilder().setSsid("LabB").setScanSsid(true))
                .setHostCount(1)
                .build())
        .inOrder();

    GetHostWifiSuggestionsResponse excludingHost1 =
        handler
            .getHostWifiSuggestions(
                GetHostWifiSuggestionsRequest.newBuilder().setExcludeHostName("host-1").build())
            .get();
    assertThat(excludingHost1.getCandidateWifisList())
        .containsExactly(
            AtsCandidateHostWifi.newBuilder()
                .setWifi(DeviceWifi.newBuilder().setSsid("LabA").setPsk("p1"))
                .setHostCount(1)
                .build(),
            AtsCandidateHostWifi.newBuilder()
                .setWifi(DeviceWifi.newBuilder().setSsid("LabB").setScanSsid(true))
                .setHostCount(1)
                .build())
        .inOrder();
  }

  @Test
  public void batchGetHostWifi_classifiesWritableWillUpdateAlreadyMatchesAndReadOnly()
      throws Exception {
    fleet.setFleetQueryResponse(labViewResponse("host-1", "host-2", "host-3"));
    fleet.setLabConfig(
        "host-1",
        LabConfig.newBuilder()
            .setHostName("host-1")
            .setWifiConfig(WifiConfig.newBuilder().setSsid("LabA").setPsk("p1"))
            .build());
    fleet.setLabConfig("host-2", LabConfig.newBuilder().setHostName("host-2").build());
    fleet.failLabConfig("host-3");

    // Without target -> writable hosts return WRITABLE
    BatchGetHostWifiResponse noTarget =
        handler
            .batchGetHostWifi(
                BatchGetHostWifiRequest.newBuilder()
                    .addHostNames("host-1")
                    .addHostNames("host-missing")
                    .build())
            .get();
    assertThat(noTarget.getEntriesList())
        .containsExactly(
            AtsHostWifiEntry.newBuilder()
                .setHostName("host-1")
                .setCurrentWifi(DeviceWifi.newBuilder().setSsid("LabA").setPsk("p1"))
                .setStatus(DeviceConfigChangeStatus.DEVICE_CONFIG_CHANGE_STATUS_WRITABLE)
                .build(),
            AtsHostWifiEntry.newBuilder()
                .setHostName("host-missing")
                .setCurrentWifi(DeviceWifi.getDefaultInstance())
                .setStatus(DeviceConfigChangeStatus.DEVICE_CONFIG_CHANGE_STATUS_READ_ONLY)
                .setReadOnlyReason("Host not found")
                .build())
        .inOrder();

    // With WIFI target
    BatchGetHostWifiResponse withWifiTarget =
        handler
            .batchGetHostWifi(
                BatchGetHostWifiRequest.newBuilder()
                    .addHostNames("host-1")
                    .addHostNames("host-2")
                    .addHostNames("host-3")
                    .setTarget(
                        TargetDeviceWifi.newBuilder()
                            .setWifi(DeviceWifi.newBuilder().setSsid("LabA").setPsk("p1")))
                    .build())
            .get();
    assertThat(withWifiTarget.getEntries(0).getStatus())
        .isEqualTo(DeviceConfigChangeStatus.DEVICE_CONFIG_CHANGE_STATUS_ALREADY_MATCHES);
    assertThat(withWifiTarget.getEntries(1).getStatus())
        .isEqualTo(DeviceConfigChangeStatus.DEVICE_CONFIG_CHANGE_STATUS_WILL_UPDATE);
    assertThat(withWifiTarget.getEntries(2).getStatus())
        .isEqualTo(DeviceConfigChangeStatus.DEVICE_CONFIG_CHANGE_STATUS_READ_ONLY);

    // With CLEAR_WIFI target
    BatchGetHostWifiResponse withClearTarget =
        handler
            .batchGetHostWifi(
                BatchGetHostWifiRequest.newBuilder()
                    .addHostNames("host-1")
                    .addHostNames("host-2")
                    .setTarget(
                        TargetDeviceWifi.newBuilder()
                            .setClearWifi(ClearDeviceWifi.getDefaultInstance()))
                    .build())
            .get();
    assertThat(withClearTarget.getEntries(0).getStatus())
        .isEqualTo(DeviceConfigChangeStatus.DEVICE_CONFIG_CHANGE_STATUS_WILL_UPDATE);
    assertThat(withClearTarget.getEntries(1).getStatus())
        .isEqualTo(DeviceConfigChangeStatus.DEVICE_CONFIG_CHANGE_STATUS_ALREADY_MATCHES);
  }

  @Test
  // Verifies legacy default_wifi is preserved when updating LabConfig.wifi_config.
  @SuppressWarnings("deprecation")
  public void batchUpdateHostWifi_setsAndClearsLabWifiConfigWhilePreservingOtherFields()
      throws Exception {
    fleet.setFleetQueryResponse(labViewResponse("host-1", "host-2"));
    fleet.setLabConfig(
        "host-1",
        LabConfig.newBuilder()
            .setHostName("host-1")
            .addOverTcpIp("10.0.0.1")
            .setDefaultDeviceConfig(
                BasicDeviceConfig.newBuilder()
                    .setDefaultWifi(WifiConfig.newBuilder().setSsid("LegacyDeviceDefault")))
            .build());
    fleet.setLabConfig(
        "host-2",
        LabConfig.newBuilder()
            .setHostName("host-2")
            .setWifiConfig(WifiConfig.newBuilder().setSsid("OldNet"))
            .build());
    when(configurationProvider.updateLabConfig(eq("host-2"), any(), eq(UniverseScope.SELF)))
        .thenReturn(immediateFailedFuture(new RuntimeException("disk full")));

    BatchUpdateHostWifiResponse setResp =
        handler
            .batchUpdateHostWifi(
                BatchUpdateHostWifiRequest.newBuilder()
                    .addHostNames("host-1")
                    .addHostNames("host-2")
                    .addHostNames("unknown-host")
                    .setTarget(
                        TargetDeviceWifi.newBuilder()
                            .setWifi(
                                DeviceWifi.newBuilder()
                                    .setSsid("NewLabWifi")
                                    .setPsk("secret")
                                    .setScanSsid(true)))
                    .build())
            .get();

    assertThat(setResp.getErrorsMap().keySet()).containsExactly("host-2", "unknown-host");
    assertThat(setResp.getErrorsMap().get("host-2").getMessage()).isEqualTo("disk full");

    ArgumentCaptor<LabConfig> captor = ArgumentCaptor.forClass(LabConfig.class);
    verify(configurationProvider)
        .updateLabConfig(eq("host-1"), captor.capture(), eq(UniverseScope.SELF));
    LabConfig written = captor.getValue();
    assertThat(written.getOverTcpIpList()).containsExactly("10.0.0.1");
    assertThat(written.getDefaultDeviceConfig().getDefaultWifi().getSsid())
        .isEqualTo("LegacyDeviceDefault");
    assertThat(written.getWifiConfig())
        .isEqualTo(
            WifiConfig.newBuilder()
                .setSsid("NewLabWifi")
                .setPsk("secret")
                .setScanSsid(true)
                .build());

    // Now test clearing wifi_config on host-1
    fleet.setLabConfig("host-1", written);
    BatchUpdateHostWifiResponse clearResp =
        handler
            .batchUpdateHostWifi(
                BatchUpdateHostWifiRequest.newBuilder()
                    .addHostNames("host-1")
                    .setTarget(
                        TargetDeviceWifi.newBuilder()
                            .setClearWifi(ClearDeviceWifi.getDefaultInstance()))
                    .build())
            .get();
    assertThat(clearResp.getErrorsMap()).isEmpty();
    ArgumentCaptor<LabConfig> clearCaptor = ArgumentCaptor.forClass(LabConfig.class);
    verify(configurationProvider, times(2))
        .updateLabConfig(eq("host-1"), clearCaptor.capture(), eq(UniverseScope.SELF));
    assertThat(clearCaptor.getValue().hasWifiConfig()).isFalse();
    assertThat(clearCaptor.getValue().getOverTcpIpList()).containsExactly("10.0.0.1");
  }

  @Test
  public void batchUpdateHostWifi_rejectsUnsetOrBlankTargetAndUnavailableService() {
    ExecutionException unsetErr =
        assertThrows(
            ExecutionException.class,
            () ->
                handler
                    .batchUpdateHostWifi(
                        BatchUpdateHostWifiRequest.newBuilder().addHostNames("host-1").build())
                    .get());
    assertThat(((FeServiceException) unsetErr.getCause()).getCode())
        .isEqualTo(Status.Code.INVALID_ARGUMENT);

    ExecutionException blankSsidErr =
        assertThrows(
            ExecutionException.class,
            () ->
                handler
                    .batchUpdateHostWifi(
                        BatchUpdateHostWifiRequest.newBuilder()
                            .addHostNames("host-1")
                            .setTarget(
                                TargetDeviceWifi.newBuilder()
                                    .setWifi(DeviceWifi.newBuilder().setSsid("   ")))
                            .build())
                    .get());
    assertThat(((FeServiceException) blankSsidErr.getCause()).getCode())
        .isEqualTo(Status.Code.INVALID_ARGUMENT);

    doThrow(new UnsupportedOperationException("Config unavailable"))
        .when(configServiceCapability)
        .checkConfigServiceAvailability();
    ExecutionException unavailableErr =
        assertThrows(
            ExecutionException.class,
            () ->
                handler
                    .getHostWifiSuggestions(GetHostWifiSuggestionsRequest.getDefaultInstance())
                    .get());
    assertThat(((FeServiceException) unavailableErr.getCause()).getCode())
        .isEqualTo(Status.Code.FAILED_PRECONDITION);
    verify(configurationProvider, never()).updateLabConfig(any(), any(), any());
  }

  private static GetLabInfoResponse labViewResponse(String... hostNames) {
    LabView.Builder view = LabView.newBuilder();
    for (String host : hostNames) {
      view.addLabData(
          LabData.newBuilder()
              .setLabInfo(
                  LabInfo.newBuilder().setLabLocator(LabLocator.newBuilder().setHostName(host))));
    }
    return GetLabInfoResponse.newBuilder()
        .setLabQueryResult(LabQueryResult.newBuilder().setLabView(view))
        .build();
  }
}
