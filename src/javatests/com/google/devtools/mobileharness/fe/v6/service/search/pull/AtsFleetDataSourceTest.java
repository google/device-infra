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

package com.google.devtools.mobileharness.fe.v6.service.search.pull;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static com.google.common.collect.Iterables.getOnlyElement;
import static com.google.common.truth.Truth.assertThat;
import static com.google.common.util.concurrent.Futures.immediateFailedFuture;
import static com.google.common.util.concurrent.Futures.immediateFuture;
import static com.google.common.util.concurrent.MoreExecutors.newDirectExecutorService;
import static java.util.concurrent.TimeUnit.NANOSECONDS;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;
import com.google.common.util.concurrent.ForwardingListenableFuture;
import com.google.common.util.concurrent.ForwardingListeningExecutorService;
import com.google.common.util.concurrent.ListenableFuture;
import com.google.common.util.concurrent.ListenableScheduledFuture;
import com.google.common.util.concurrent.ListeningExecutorService;
import com.google.common.util.concurrent.ListeningScheduledExecutorService;
import com.google.common.util.concurrent.SettableFuture;
import com.google.devtools.mobileharness.api.deviceconfig.proto.Basic.BasicDeviceConfig;
import com.google.devtools.mobileharness.api.deviceconfig.proto.Basic.WifiConfig;
import com.google.devtools.mobileharness.api.deviceconfig.proto.Device.DeviceConfig;
import com.google.devtools.mobileharness.api.deviceconfig.proto.Lab.LabConfig;
import com.google.devtools.mobileharness.api.model.proto.Device.DeviceCompositeDimension;
import com.google.devtools.mobileharness.api.model.proto.Device.DeviceCondition;
import com.google.devtools.mobileharness.api.model.proto.Device.DeviceDimension;
import com.google.devtools.mobileharness.api.model.proto.Device.DeviceFeature;
import com.google.devtools.mobileharness.api.model.proto.Device.DeviceLocator;
import com.google.devtools.mobileharness.api.model.proto.Device.DeviceStatus;
import com.google.devtools.mobileharness.api.model.proto.Device.TempDimension;
import com.google.devtools.mobileharness.api.model.proto.Lab.HostProperties;
import com.google.devtools.mobileharness.api.model.proto.Lab.HostProperty;
import com.google.devtools.mobileharness.api.model.proto.Lab.LabLocator;
import com.google.devtools.mobileharness.api.model.proto.Lab.LabServerFeature;
import com.google.devtools.mobileharness.api.model.proto.Lab.LabStatus;
import com.google.devtools.mobileharness.api.query.proto.LabQueryProto.DeviceInfo;
import com.google.devtools.mobileharness.api.query.proto.LabQueryProto.DeviceList;
import com.google.devtools.mobileharness.api.query.proto.LabQueryProto.LabData;
import com.google.devtools.mobileharness.api.query.proto.LabQueryProto.LabInfo;
import com.google.devtools.mobileharness.api.query.proto.LabQueryProto.LabQueryResult;
import com.google.devtools.mobileharness.fe.v6.service.proto.search.Fleet;
import com.google.devtools.mobileharness.fe.v6.service.search.index.CoreFleetRawData;
import com.google.devtools.mobileharness.fe.v6.service.search.index.DeviceUtilizationCounts;
import com.google.devtools.mobileharness.fe.v6.service.search.index.FleetIndexBuilder;
import com.google.devtools.mobileharness.fe.v6.service.search.index.FleetSnapshot;
import com.google.devtools.mobileharness.fe.v6.service.search.index.HostEnrichment;
import com.google.devtools.mobileharness.fe.v6.service.search.index.HostRecord;
import com.google.devtools.mobileharness.fe.v6.service.search.schema.AtsDeviceKeyRegistry;
import com.google.devtools.mobileharness.fe.v6.service.search.schema.AtsHostKeyRegistry;
import com.google.devtools.mobileharness.fe.v6.service.search.schema.AtsHostKeys;
import com.google.devtools.mobileharness.fe.v6.service.search.schema.DeviceKeyDescriptor;
import com.google.devtools.mobileharness.fe.v6.service.shared.providers.ConfigResult;
import com.google.devtools.mobileharness.fe.v6.service.shared.providers.ConfigurationProvider;
import com.google.devtools.mobileharness.fe.v6.service.shared.providers.LabInfoProvider;
import com.google.devtools.mobileharness.fe.v6.service.util.UniverseScope;
import com.google.devtools.mobileharness.shared.labinfo.proto.LabInfoServiceProto.DeviceDimensionSummary;
import com.google.devtools.mobileharness.shared.labinfo.proto.LabInfoServiceProto.GetAllDeviceDimensionsRequest;
import com.google.devtools.mobileharness.shared.labinfo.proto.LabInfoServiceProto.GetAllDeviceDimensionsResponse;
import com.google.devtools.mobileharness.shared.labinfo.proto.LabInfoServiceProto.GetLabInfoRequest;
import com.google.devtools.mobileharness.shared.labinfo.proto.LabInfoServiceProto.GetLabInfoResponse;
import com.google.inject.Guice;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.Callable;
import java.util.concurrent.Delayed;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.JUnit4;

/** Unit tests for {@link AtsFleetDataSource}. */
@RunWith(JUnit4.class)
public final class AtsFleetDataSourceTest {

  private static final LabQueryResult TWO_HOST_RESULT = labQueryResult("host-0", "host-1");

  private static final ImmutableList<String> ANDROID =
      ImmutableList.of("AndroidRealDevice", "AndroidDevice");

  private static final Instant BUILD_TIME = Instant.ofEpochSecond(1_700_000_000L);

  private final FakeLabInfoProvider labInfoProvider = new FakeLabInfoProvider();
  private final FakeConfigurationProvider configurationProvider = new FakeConfigurationProvider();
  private final ManualScheduledExecutor scheduledExecutor = new ManualScheduledExecutor();
  private final AtsFleetDataSource source =
      new AtsFleetDataSource(
          new LabInfoFleetPuller(labInfoProvider),
          new AtsDeviceKeyRegistry(),
          new AtsHostKeyRegistry(),
          configurationProvider,
          newDirectExecutorService(),
          scheduledExecutor,
          new DeviceUtilizationCountsBuilder());

  @Test
  public void fleet_isSelf() {
    assertThat(source.fleet()).isEqualTo(Fleet.FLEET_SELF);
  }

  @Test
  public void pull_populatesWifiSsidFromLabConfigs() throws Exception {
    labInfoProvider.setResult(TWO_HOST_RESULT);
    configurationProvider.putLabConfig("host-0", labConfigWithWifi("host-0", "guest-net"));
    configurationProvider.putLabConfig("host-1", labConfigWithWifi("host-1", "lab-net"));

    CoreFleetRawData rawData = source.pull().get();

    assertThat(rawData.labData()).isEqualTo(TWO_HOST_RESULT);
    assertThat(rawData.deviceEnrichments()).isEmpty();
    assertThat(wifiSsids(rawData)).containsExactly("host-0", "guest-net", "host-1", "lab-net");
  }

  @Test
  public void pull_dropsLabConfigWithNoHostWifiSsid() throws Exception {
    labInfoProvider.setResult(TWO_HOST_RESULT);
    configurationProvider.putLabConfig("host-0", labConfigWithWifi("host-0", "guest-net"));
    // host-1 only has deprecated default_device_config.default_wifi, not LabConfig.wifi_config.
    configurationProvider.putLabConfig(
        "host-1",
        LabConfig.newBuilder()
            .setHostName("host-1")
            .setDefaultDeviceConfig(
                BasicDeviceConfig.newBuilder()
                    .setDefaultWifi(WifiConfig.newBuilder().setSsid("legacy-net")))
            .build());

    CoreFleetRawData rawData = source.pull().get();

    assertThat(wifiSsids(rawData).keySet()).containsExactly("host-0");
  }

  @Test
  public void pull_configUnavailable_returnsLabDataWithNoWifiEnrichment() throws Exception {
    labInfoProvider.setResult(TWO_HOST_RESULT);
    configurationProvider.setAvailable(false);

    CoreFleetRawData rawData = source.pull().get();

    assertThat(rawData.labData()).isEqualTo(TWO_HOST_RESULT);
    assertThat(wifiSsids(rawData)).isEmpty();
    // The standalone ATS host fields come from the lab data alone.
    assertThat(rawData.hostEnrichments().keySet()).containsExactly("host-0", "host-1");
    assertThat(rawData.deviceEnrichments()).isEmpty();
  }

  @Test
  public void pull_failedHostLookup_omitsFailedHostAndKeepsOthers() throws Exception {
    labInfoProvider.setResult(TWO_HOST_RESULT);
    configurationProvider.putLabConfig("host-0", labConfigWithWifi("host-0", "guest-net"));
    configurationProvider.failHost("host-1", new IllegalStateException("transient error"));

    CoreFleetRawData rawData = source.pull().get();

    assertThat(wifiSsids(rawData)).containsExactly("host-0", "guest-net");
  }

  @Test
  public void pull_synchronousThrowFromGetLabConfig_omitsFailedHostAndKeepsOthers()
      throws Exception {
    labInfoProvider.setResult(TWO_HOST_RESULT);
    configurationProvider.putLabConfig("host-0", labConfigWithWifi("host-0", "guest-net"));
    configurationProvider.throwSynchronouslyForHost(
        "host-1", new IllegalStateException("sync call setup failure"));

    CoreFleetRawData rawData = source.pull().get();

    assertThat(rawData.labData()).isEqualTo(TWO_HOST_RESULT);
    assertThat(wifiSsids(rawData)).containsExactly("host-0", "guest-net");
  }

  @Test
  public void pull_timedOutHostLookup_omitsTimedOutHostAndKeepsOthers() throws Exception {
    labInfoProvider.setResult(TWO_HOST_RESULT);
    configurationProvider.putLabConfig("host-0", labConfigWithWifi("host-0", "guest-net"));
    SettableFuture<ConfigResult<LabConfig>> pendingHost1 = configurationProvider.hangHost("host-1");

    ListenableFuture<CoreFleetRawData> pullFuture = source.pull();
    assertThat(pullFuture.isDone()).isFalse();
    assertThat(scheduledExecutor.scheduledDelays())
        .containsExactly(
            AtsFleetDataSource.PER_HOST_CONFIG_TIMEOUT,
            AtsFleetDataSource.OVERALL_WIFI_ENRICHMENT_TIMEOUT);

    scheduledExecutor.fireMatching(AtsFleetDataSource.PER_HOST_CONFIG_TIMEOUT);
    CoreFleetRawData rawData = pullFuture.get();

    assertThat(rawData.labData()).isEqualTo(TWO_HOST_RESULT);
    assertThat(wifiSsids(rawData)).containsExactly("host-0", "guest-net");
    assertThat(pendingHost1.isCancelled()).isTrue();
  }

  @Test
  public void pull_overallWifiEnrichmentTimeout_returnsLabDataWithoutWifiEnrichment()
      throws Exception {
    labInfoProvider.setResult(TWO_HOST_RESULT);
    configurationProvider.putLabConfig("host-0", labConfigWithWifi("host-0", "guest-net"));
    SettableFuture<ConfigResult<LabConfig>> pendingHost1 = configurationProvider.hangHost("host-1");

    ListenableFuture<CoreFleetRawData> pullFuture = source.pull();
    assertThat(pullFuture.isDone()).isFalse();

    scheduledExecutor.fireMatching(AtsFleetDataSource.OVERALL_WIFI_ENRICHMENT_TIMEOUT);
    CoreFleetRawData rawData = pullFuture.get();

    assertThat(rawData.labData()).isEqualTo(TWO_HOST_RESULT);
    assertThat(wifiSsids(rawData)).isEmpty();
    assertThat(pendingHost1.isCancelled()).isTrue();
  }

  @Test
  public void pull_overallWifiEnrichmentTimeoutMidway_preservesCompletedWaves() throws Exception {
    String[] hosts = IntStream.range(0, 18).mapToObj(i -> "host-" + i).toArray(String[]::new);
    LabQueryResult multiWaveResult = labQueryResult(hosts);
    labInfoProvider.setResult(multiWaveResult);
    for (int i = 0; i < 17; i++) {
      configurationProvider.putLabConfig(hosts[i], labConfigWithWifi(hosts[i], "wifi-" + i));
    }
    // Wave 1 (hosts 0..15) finishes immediately; wave 2 hangs on host-17 until the overall timeout.
    SettableFuture<ConfigResult<LabConfig>> pendingHost17 =
        configurationProvider.hangHost("host-17");

    ListenableFuture<CoreFleetRawData> pullFuture = source.pull();
    assertThat(pullFuture.isDone()).isFalse();

    scheduledExecutor.fireMatching(AtsFleetDataSource.OVERALL_WIFI_ENRICHMENT_TIMEOUT);
    CoreFleetRawData rawData = pullFuture.get();

    assertThat(rawData.labData()).isEqualTo(multiWaveResult);
    assertThat(wifiSsids(rawData)).hasSize(16);
    assertThat(wifiSsids(rawData)).containsEntry("host-0", "wifi-0");
    assertThat(wifiSsids(rawData)).containsEntry("host-15", "wifi-15");
    assertThat(wifiSsids(rawData)).doesNotContainKey("host-16");
    assertThat(wifiSsids(rawData)).doesNotContainKey("host-17");
    assertThat(pendingHost17.isCancelled()).isTrue();
  }

  @Test
  public void pull_emptyLabData_returnsNoEnrichmentsAndMakesNoConfigCalls() throws Exception {
    labInfoProvider.setResult(LabQueryResult.getDefaultInstance());

    CoreFleetRawData rawData = source.pull().get();

    assertThat(rawData.hostEnrichments()).isEmpty();
    assertThat(configurationProvider.requestedHosts()).isEmpty();
    assertThat(scheduledExecutor.scheduledDelays()).isEmpty();
  }

  @Test
  public void pull_multipleWaves_enrichesAllHosts() throws Exception {
    String[] hosts = IntStream.range(0, 20).mapToObj(i -> "host-" + i).toArray(String[]::new);
    labInfoProvider.setResult(labQueryResult(hosts));
    for (int i = 0; i < hosts.length; i++) {
      configurationProvider.putLabConfig(hosts[i], labConfigWithWifi(hosts[i], "wifi-" + i));
    }

    CoreFleetRawData rawData = source.pull().get();

    assertThat(wifiSsids(rawData)).hasSize(20);
    assertThat(wifiSsids(rawData)).containsEntry("host-0", "wifi-0");
    assertThat(wifiSsids(rawData)).containsEntry("host-19", "wifi-19");
  }

  @Test
  public void pullDimensionCounts_delegatesToLabInfoFleetPuller() throws Exception {
    labInfoProvider.setDimensionsResponse(
        GetAllDeviceDimensionsResponse.newBuilder()
            .addDimensions(DeviceDimensionSummary.newBuilder().setName("model").setDeviceCount(12))
            .addDimensions(DeviceDimensionSummary.newBuilder().setName("pool").setDeviceCount(8))
            .build());

    assertThat(source.pullDimensionCounts().get()).containsExactly("model", 12, "pool", 8);
  }

  @Test
  public void pullDimensions_delegatesBatchAndSingleDimensionPulls() throws Exception {
    labInfoProvider.setResult(
        LabQueryResult.newBuilder()
            .setLabView(
                LabQueryResult.LabView.newBuilder()
                    .addLabData(
                        LabData.newBuilder()
                            .setDeviceList(
                                DeviceList.newBuilder()
                                    .addDeviceInfo(
                                        DeviceInfo.newBuilder()
                                            .setDeviceLocator(
                                                DeviceLocator.newBuilder().setId("device-0"))
                                            .setDeviceFeature(
                                                DeviceFeature.newBuilder()
                                                    .setCompositeDimension(
                                                        DeviceCompositeDimension.newBuilder()
                                                            .addSupportedDimension(
                                                                DeviceDimension.newBuilder()
                                                                    .setName("carrier")
                                                                    .setValue("Verizon"))
                                                            .addSupportedDimension(
                                                                DeviceDimension.newBuilder()
                                                                    .setName("os_version")
                                                                    .setValue("16"))))))))
            .build());
    AtsDeviceKeyRegistry registry = new AtsDeviceKeyRegistry();
    DeviceKeyDescriptor carrierKey = registry.createLongTailDimensionKey("carrier").get();
    DeviceKeyDescriptor osVersionKey = registry.createLongTailDimensionKey("os_version").get();

    assertThat(source.pullDimension(carrierKey).get().uuidToValues())
        .containsExactly("device-0", ImmutableList.of("Verizon"));
    ImmutableMap<String, DimensionOverlayRaw> batch =
        source.pullDimensions(ImmutableSet.of(carrierKey, osVersionKey)).get();
    assertThat(batch.get("dimension::carrier").uuidToValues())
        .containsExactly("device-0", ImmutableList.of("Verizon"));
    assertThat(batch.get("dimension::os_version").uuidToValues())
        .containsExactly("device-0", ImmutableList.of("16"));
  }

  @Test
  public void pull_populatesAtsHostFields_bucketsDevicesByHealthAndMirrorsHostGroup()
      throws Exception {
    DeviceInfo quarantined =
        deviceWithStatus("quarantined", DeviceStatus.IDLE, ANDROID).toBuilder()
            .setDeviceCondition(
                DeviceCondition.newBuilder()
                    .addTempDimension(
                        TempDimension.newBuilder()
                            .setDimension(
                                DeviceDimension.newBuilder()
                                    .setName("quarantined")
                                    .setValue("true"))))
            .build();
    ImmutableList<DeviceInfo> devices =
        ImmutableList.of(
            // In service: idle, and busy.
            deviceWithStatus("idle", DeviceStatus.IDLE, ANDROID, "corot"),
            deviceWithStatus("busy", DeviceStatus.BUSY, ANDROID, "Corot", "oriole"),
            // Out of service: in transition, missing, failed, in auto recovery, quarantined, or
            // with no type.
            deviceWithStatus("dirty", DeviceStatus.DIRTY, ANDROID),
            deviceWithStatus("init", DeviceStatus.INIT, ANDROID),
            deviceWithStatus("missing", DeviceStatus.MISSING, ANDROID),
            deviceWithStatus("failed", DeviceStatus.IDLE, ImmutableList.of("FailedDevice")),
            deviceWithStatus(
                "recovering",
                DeviceStatus.BUSY,
                ImmutableList.of("AndroidRealDevice", "DisconnectedDevice")),
            quarantined,
            deviceWithStatus("untyped", DeviceStatus.IDLE, ImmutableList.of()));
    labInfoProvider.setResult(
        LabQueryResult.newBuilder()
            .setLabView(
                LabQueryResult.LabView.newBuilder()
                    .setLabTotalCount(2)
                    .addLabData(
                        labData(
                            "lab1",
                            HostProperties.newBuilder()
                                .addHostProperty(
                                    HostProperty.newBuilder()
                                        .setKey("host_group")
                                        .setValue("group-a"))
                                .build(),
                            devices.toArray(new DeviceInfo[0])))
                    .addLabData(labData("lab2", HostProperties.getDefaultInstance())))
            .build());
    configurationProvider.putLabConfig("lab1", labConfigWithWifi("lab1", "lab-net"));

    CoreFleetRawData rawData = source.pull().get();

    // Added to the host's WiFi enrichment, if any.
    HostEnrichment lab1Enrichment = rawData.hostEnrichments().get("lab1");
    assertThat(lab1Enrichment.hostFields())
        .containsExactly(
            "host_config::wifi_ssid", ImmutableList.of("lab-net"),
            "host_field::run_targets", ImmutableList.of("corot", "oriole"),
            "host_field::device_utilization", ImmutableList.of("11"),
            "host_field::pools", ImmutableList.of("group-a"));
    assertThat(lab1Enrichment.deviceUtilization())
        .hasValue(new DeviceUtilizationCounts(/* busy= */ 1, /* idle= */ 1, /* others= */ 7));
    HostEnrichment lab2Enrichment = rawData.hostEnrichments().get("lab2");
    assertThat(lab2Enrichment.hostFields())
        .containsExactly("host_field::device_utilization", ImmutableList.of("0"));
    assertThat(lab2Enrichment.deviceUtilization()).hasValue(new DeviceUtilizationCounts(0, 0, 0));

    // End-to-end with FleetIndexBuilder: indexed on the host and not projected onto its devices.
    FleetSnapshot snapshot =
        Guice.createInjector().getInstance(FleetIndexBuilder.class).build(rawData, BUILD_TIME);
    HostRecord lab1 = snapshot.hosts().get(0);
    assertThat(lab1.values("host_field::run_targets")).containsExactly("corot", "oriole").inOrder();
    // 1 of 9 devices busy is 11.1%.
    assertThat(lab1.values("host_field::device_utilization")).containsExactly("11");
    assertThat(lab1.values("host_field::pools")).containsExactly("group-a");
    assertThat(lab1.deviceUtilization()).hasValue(new DeviceUtilizationCounts(1, 1, 7));
    assertThat(snapshot.devices().get(0).values("host_field::run_targets")).isEmpty();
    assertThat(snapshot.devices().get(0).values("host_field::device_utilization")).isEmpty();
    assertThat(snapshot.devices().get(0).values("host_field::pools")).isEmpty();
  }

  /** The WiFi SSID that the pull enriched each host with, by host name. */
  private static ImmutableMap<String, String> wifiSsids(CoreFleetRawData rawData) {
    ImmutableMap.Builder<String, String> wifiSsids = ImmutableMap.builder();
    for (Map.Entry<String, HostEnrichment> host : rawData.hostEnrichments().entrySet()) {
      ImmutableList<String> ssids = host.getValue().hostFields().get(AtsHostKeys.WIFI_SSID.id());
      if (ssids != null) {
        wifiSsids.put(host.getKey(), getOnlyElement(ssids));
      }
    }
    return wifiSsids.buildOrThrow();
  }

  private static DeviceInfo deviceWithStatus(
      String id, DeviceStatus status, ImmutableList<String> types, String... productBoards) {
    DeviceCompositeDimension.Builder dimensions = DeviceCompositeDimension.newBuilder();
    for (String productBoard : productBoards) {
      dimensions.addSupportedDimension(
          DeviceDimension.newBuilder().setName("product_board").setValue(productBoard));
    }
    return DeviceInfo.newBuilder()
        .setDeviceLocator(DeviceLocator.newBuilder().setId(id))
        .setDeviceStatus(status)
        .setDeviceFeature(
            DeviceFeature.newBuilder().addAllType(types).setCompositeDimension(dimensions))
        .build();
  }

  private static LabData labData(
      String hostName, HostProperties hostProperties, DeviceInfo... devices) {
    DeviceList.Builder deviceList = DeviceList.newBuilder().setDeviceTotalCount(devices.length);
    for (DeviceInfo device : devices) {
      deviceList.addDeviceInfo(device);
    }
    return LabData.newBuilder()
        .setLabInfo(
            LabInfo.newBuilder()
                .setLabLocator(LabLocator.newBuilder().setHostName(hostName))
                .setLabStatus(LabStatus.LAB_RUNNING)
                .setLabServerFeature(
                    LabServerFeature.newBuilder().setHostProperties(hostProperties)))
        .setDeviceList(deviceList)
        .build();
  }

  private static LabConfig labConfigWithWifi(String hostName, String ssid) {
    return LabConfig.newBuilder()
        .setHostName(hostName)
        .setWifiConfig(WifiConfig.newBuilder().setSsid(ssid))
        .build();
  }

  private static LabQueryResult labQueryResult(String... hostNames) {
    LabQueryResult.LabView.Builder labView = LabQueryResult.LabView.newBuilder();
    for (String hostName : hostNames) {
      labView.addLabData(
          LabData.newBuilder()
              .setLabInfo(
                  LabInfo.newBuilder()
                      .setLabLocator(LabLocator.newBuilder().setHostName(hostName))));
    }
    return LabQueryResult.newBuilder().setLabView(labView).build();
  }

  /** In-memory {@link LabInfoProvider} that returns a configured result. */
  private static final class FakeLabInfoProvider implements LabInfoProvider {
    private LabQueryResult result = LabQueryResult.getDefaultInstance();
    private GetAllDeviceDimensionsResponse dimensionsResponse =
        GetAllDeviceDimensionsResponse.getDefaultInstance();

    void setResult(LabQueryResult result) {
      this.result = result;
    }

    void setDimensionsResponse(GetAllDeviceDimensionsResponse dimensionsResponse) {
      this.dimensionsResponse = dimensionsResponse;
    }

    @Override
    public ListenableFuture<GetLabInfoResponse> getLabInfoAsync(
        GetLabInfoRequest request, UniverseScope universe) {
      return immediateFuture(GetLabInfoResponse.newBuilder().setLabQueryResult(result).build());
    }

    @Override
    public ListenableFuture<GetAllDeviceDimensionsResponse> getAllDeviceDimensionsAsync(
        GetAllDeviceDimensionsRequest request, UniverseScope universe) {
      return immediateFuture(dimensionsResponse);
    }
  }

  /** In-memory {@link ConfigurationProvider} that serves configured lab configs. */
  private static final class FakeConfigurationProvider implements ConfigurationProvider {
    private final Map<String, LabConfig> labConfigs = new HashMap<>();
    private final Map<String, Throwable> hostFailures = new HashMap<>();
    private final Map<String, RuntimeException> syncHostFailures = new HashMap<>();
    private final Map<String, SettableFuture<ConfigResult<LabConfig>>> hangingHosts =
        new HashMap<>();
    private final List<String> requestedHosts = new ArrayList<>();
    private boolean available = true;

    void putLabConfig(String hostName, LabConfig config) {
      labConfigs.put(hostName, config);
    }

    void failHost(String hostName, Throwable error) {
      hostFailures.put(hostName, error);
    }

    void throwSynchronouslyForHost(String hostName, RuntimeException error) {
      syncHostFailures.put(hostName, error);
    }

    SettableFuture<ConfigResult<LabConfig>> hangHost(String hostName) {
      SettableFuture<ConfigResult<LabConfig>> pending = SettableFuture.create();
      hangingHosts.put(hostName, pending);
      return pending;
    }

    ImmutableList<String> requestedHosts() {
      return ImmutableList.copyOf(requestedHosts);
    }

    void setAvailable(boolean available) {
      this.available = available;
    }

    @Override
    public ListenableFuture<List<DeviceConfig>> getDeviceConfigs(
        List<String> deviceIds, UniverseScope universe) {
      throw new UnsupportedOperationException();
    }

    @Override
    public ListenableFuture<ConfigResult<DeviceConfig>> getDeviceConfig(
        String deviceId, UniverseScope universe) {
      throw new UnsupportedOperationException();
    }

    @Override
    public ListenableFuture<ConfigResult<LabConfig>> getLabConfig(
        String hostName, UniverseScope universe) {
      requestedHosts.add(hostName);
      if (syncHostFailures.containsKey(hostName)) {
        throw syncHostFailures.get(hostName);
      }
      if (!available) {
        return immediateFuture(ConfigResult.unavailable());
      }
      if (hangingHosts.containsKey(hostName)) {
        return hangingHosts.get(hostName);
      }
      if (hostFailures.containsKey(hostName)) {
        return immediateFailedFuture(hostFailures.get(hostName));
      }
      return immediateFuture(ConfigResult.available(Optional.ofNullable(labConfigs.get(hostName))));
    }

    @Override
    public ListenableFuture<Void> updateDeviceConfig(
        String deviceId, DeviceConfig deviceConfig, UniverseScope universe) {
      throw new UnsupportedOperationException();
    }

    @Override
    public ListenableFuture<Void> updateLabConfig(
        String hostName, LabConfig labConfig, UniverseScope universe) {
      throw new UnsupportedOperationException();
    }
  }

  /**
   * Deterministic {@link ListeningScheduledExecutorService} that captures scheduled timeout tasks
   * so tests can fire per-RPC and overall timeouts independently without sleeping.
   */
  private static final class ManualScheduledExecutor extends ForwardingListeningExecutorService
      implements ListeningScheduledExecutorService {
    private final ListeningExecutorService delegate = newDirectExecutorService();
    private final List<ScheduledTask> scheduledTasks = new ArrayList<>();

    private record ScheduledTask(Runnable command, Duration delay, SettableFuture<Void> future) {}

    @Override
    protected ListeningExecutorService delegate() {
      return delegate;
    }

    ImmutableList<Duration> scheduledDelays() {
      return scheduledTasks.stream().map(ScheduledTask::delay).collect(toImmutableList());
    }

    void fireMatching(Duration delay) {
      ImmutableList<ScheduledTask> matching =
          scheduledTasks.stream()
              .filter(task -> task.delay().equals(delay) && !task.future().isCancelled())
              .collect(toImmutableList());
      for (ScheduledTask task : matching) {
        task.command().run();
        task.future().set(null);
      }
    }

    @Override
    public ListenableScheduledFuture<?> schedule(Runnable command, long delay, TimeUnit unit) {
      Duration duration = Duration.ofNanos(unit.toNanos(delay));
      SettableFuture<Void> future = SettableFuture.create();
      scheduledTasks.add(new ScheduledTask(command, duration, future));
      return new ManualScheduledFuture(future, duration);
    }

    @Override
    public <V> ListenableScheduledFuture<V> schedule(
        Callable<V> callable, long delay, TimeUnit unit) {
      throw new UnsupportedOperationException();
    }

    @Override
    public ListenableScheduledFuture<?> scheduleAtFixedRate(
        Runnable command, long initialDelay, long period, TimeUnit unit) {
      throw new UnsupportedOperationException();
    }

    @Override
    public ListenableScheduledFuture<?> scheduleWithFixedDelay(
        Runnable command, long initialDelay, long delay, TimeUnit unit) {
      throw new UnsupportedOperationException();
    }
  }

  private static final class ManualScheduledFuture
      extends ForwardingListenableFuture.SimpleForwardingListenableFuture<Void>
      implements ListenableScheduledFuture<Void> {
    private final Duration delay;

    ManualScheduledFuture(SettableFuture<Void> delegate, Duration delay) {
      super(delegate);
      this.delay = delay;
    }

    @Override
    public long getDelay(TimeUnit unit) {
      return unit.convert(delay);
    }

    @Override
    public int compareTo(Delayed other) {
      return Long.compare(getDelay(NANOSECONDS), other.getDelay(NANOSECONDS));
    }
  }
}
