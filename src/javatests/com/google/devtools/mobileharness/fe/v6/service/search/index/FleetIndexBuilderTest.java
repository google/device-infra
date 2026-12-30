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

package com.google.devtools.mobileharness.fe.v6.service.search.index;

import static com.google.common.truth.Truth.assertThat;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.devtools.mobileharness.api.model.proto.Device.DeviceCompositeDimension;
import com.google.devtools.mobileharness.api.model.proto.Device.DeviceCondition;
import com.google.devtools.mobileharness.api.model.proto.Device.DeviceDimension;
import com.google.devtools.mobileharness.api.model.proto.Device.DeviceFeature;
import com.google.devtools.mobileharness.api.model.proto.Device.DeviceLocator;
import com.google.devtools.mobileharness.api.model.proto.Device.DeviceStatus;
import com.google.devtools.mobileharness.api.model.proto.Device.HealthCategory;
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
import com.google.devtools.mobileharness.fe.v6.service.host.util.DeviceHealthBreakdowns;
import com.google.devtools.mobileharness.fe.v6.service.proto.host.DeviceHealthBreakdown;
import com.google.devtools.mobileharness.fe.v6.service.search.pull.DimensionOverlayRaw.DeviceKey;
import com.google.devtools.mobileharness.fe.v6.service.search.schema.DeviceInfoSource;
import com.google.devtools.mobileharness.fe.v6.service.search.schema.DeviceKeyDescriptor;
import com.google.devtools.mobileharness.fe.v6.service.search.schema.DeviceKeys;
import com.google.devtools.mobileharness.fe.v6.service.search.schema.KeyDisplay;
import com.google.devtools.mobileharness.fe.v6.service.util.UniverseScope;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.JUnit4;

/** Unit tests for {@link FleetIndexBuilder}. */
@RunWith(JUnit4.class)
public final class FleetIndexBuilderTest {

  private static final Instant BUILD_TIME = Instant.ofEpochSecond(1_700_000_000L);

  private final FleetIndexBuilder builder = new FleetIndexBuilder();

  @Test
  public void build_indexesDevicesHostsAndValues() {
    // Host lab1: two Android devices.
    //   device-0: IDLE, owner alice, dim os=android, dim model=pixel (supported + required).
    //   device-1: BUSY, owner bob, dim os=android.
    // Host lab2: one iOS device.
    //   device-2: IDLE, owner alice, dim os=ios, quarantined.
    LabQueryResult labResult =
        LabQueryResult.newBuilder()
            .setLabView(
                LabQueryResult.LabView.newBuilder()
                    .setLabTotalCount(2)
                    .addLabData(
                        labData(
                            "lab1",
                            "1.1.1.1",
                            LabStatus.LAB_RUNNING,
                            HostProperties.newBuilder()
                                .addHostProperty(prop("location", "mtv"))
                                .addHostProperty(prop("host_version", "v42"))
                                .addHostProperty(prop("host_os", "ubuntu"))
                                .build(),
                            device0(),
                            device1()))
                    .addLabData(
                        labData(
                            "lab2",
                            "2.2.2.2",
                            LabStatus.LAB_MISSING,
                            HostProperties.getDefaultInstance(),
                            device2())))
            .build();

    // device-0 carries a WiFi SSID; device-1 and device-2 carry none. Host lab1 carries enrichment
    // (lab types plus release and daemon attributes); host lab2 carries none.
    CoreFleetRawData raw =
        CoreFleetRawData.builder()
            .setLabData(labResult)
            .setDeviceEnrichments(ImmutableMap.of("device-0", deviceEnrichment("GoogleGuest")))
            .setHostEnrichments(ImmutableMap.of("lab1", lab1Enrichment()))
            .build();

    FleetSnapshot snapshot = builder.build(raw, BUILD_TIME);
    FleetIndex index = snapshot.index();

    // Forward store.
    assertThat(snapshot.buildTime()).isEqualTo(BUILD_TIME);
    assertThat(snapshot.deviceCount()).isEqualTo(3);
    assertThat(snapshot.hostCount()).isEqualTo(2);
    assertThat(snapshot.devices().get(0).deviceId()).isEqualTo("device-0");
    assertThat(snapshot.devices().get(2).values("device_field::quarantined"))
        .containsExactly("Yes");
    assertThat(snapshot.devices().get(0).values("device_field::quarantined")).containsExactly("No");
    // Health is the device page title: device-2 is idle but quarantined.
    assertThat(snapshot.devices().get(0).values("device_field::health"))
        .containsExactly("In Service (Idle)");
    assertThat(snapshot.devices().get(1).values("device_field::health"))
        .containsExactly("In Service (Busy)");
    assertThat(snapshot.devices().get(2).values("device_field::health"))
        .containsExactly("Quarantined");
    assertThat(index.valueCount("device_field::health", "in service (idle)")).isEqualTo(1);
    assertThat(index.valueCount("device_field::health", "quarantined")).isEqualTo(1);
    assertThat(index.valueDisplays("device_field::health"))
        .containsEntry("in service (busy)", "In Service (Busy)");

    // Host records: device count and lab-server version derived from host_version.
    assertThat(snapshot.hosts().get(0).hostName()).isEqualTo("lab1");
    assertThat(snapshot.hosts().get(0).deviceCount()).isEqualTo(2);
    assertThat(snapshot.hosts().get(0).values("host_field::lab_server_version"))
        .containsExactly("v42");
    assertThat(snapshot.hosts().get(1).values("host_field::lab_server_version")).isEmpty();

    // Host records: the host page's device breakdown, whose value is the number of devices not In
    // Service. lab1's idle and busy devices are in service; lab2's only device is quarantined.
    assertThat(snapshot.hosts().get(0).deviceHealthBreakdown())
        .isEqualTo(DeviceHealthBreakdowns.create(ImmutableList.of(device0(), device1())));
    assertThat(snapshot.hosts().get(1).deviceHealthBreakdown())
        .isEqualTo(DeviceHealthBreakdowns.create(ImmutableList.of(device2())));
    assertThat(snapshot.hosts().get(0).values("host_field::device_breakdown")).containsExactly("0");
    assertThat(snapshot.hosts().get(1).values("host_field::device_breakdown")).containsExactly("1");
    // A host-only key, so it is not projected onto the host's devices.
    assertThat(snapshot.devices().get(0).values("host_field::device_breakdown")).isEmpty();
    assertThat(index.keyIds()).doesNotContain("host_field::device_breakdown");
    // Neither host has a device that needs manual repair; the count is host-only too.
    assertThat(snapshot.hosts().get(0).values("host_field::devices_needing_manual_repair"))
        .containsExactly("0");
    assertThat(snapshot.hosts().get(1).values("host_field::devices_needing_manual_repair"))
        .containsExactly("0");
    assertThat(index.keyIds()).doesNotContain("host_field::devices_needing_manual_repair");

    // Value counts are distinct-device counts, keyed by normalized (lowercased) value.
    assertThat(index.valueCount("device_field::status", "idle")).isEqualTo(2);
    assertThat(index.valueCount("device_field::status", "busy")).isEqualTo(1);
    assertThat(index.valueCount("dimension::os", "android")).isEqualTo(2);
    assertThat(index.valueCount("dimension::os", "ios")).isEqualTo(1);
    assertThat(index.valueCount("device_field::owner", "alice")).isEqualTo(2);
    assertThat(index.valueCount("device_field::quarantined", "yes")).isEqualTo(1);
    assertThat(index.valueCount("device_field::quarantined", "no")).isEqualTo(2);
    // Host property indexed for every device on the host.
    assertThat(index.valueCount("host_property::location", "mtv")).isEqualTo(2);

    // Posting lists (via LazyPostings) point at device indices in devices() order.
    LazyPostings postings = new LazyPostings(snapshot.devices());
    assertThat(posting(postings, "device_field::status", "idle")).containsExactly(0, 2).inOrder();
    assertThat(posting(postings, "device_field::status", "busy")).containsExactly(1);
    assertThat(posting(postings, "dimension::os", "android")).containsExactly(0, 1).inOrder();
    assertThat(posting(postings, "host_field::host_name", "lab1")).containsExactly(0, 1).inOrder();

    // A device carrying a dimension in both supported and required is counted once per distinct
    // value in the index and deduplicated in the forward values map, while required-only
    // dimensions are also indexed.
    assertThat(index.valueCount("dimension::model", "pixel")).isEqualTo(1);
    assertThat(posting(postings, "dimension::model", "pixel")).containsExactly(0);
    assertThat(snapshot.devices().get(0).values("dimension::model")).containsExactly("pixel");
    assertThat(snapshot.devices().get(0).values("dimension::req_only")).containsExactly("req_val");
    assertThat(index.valueCount("dimension::req_only", "req_val")).isEqualTo(1);
    assertThat(snapshot.devices().get(0).values("dimension::os").get(0))
        .isSameInstanceAs(snapshot.devices().get(1).values("dimension::os").get(0));

    // Sorted distinct values.
    assertThat(index.sortedValues("dimension::os")).containsExactly("android", "ios").inOrder();
    assertThat(index.sortedValues("device_field::status"))
        .containsExactly("busy", "idle")
        .inOrder();

    // Original casing preserved for display.
    assertThat(index.valueDisplays("device_field::status")).containsEntry("idle", "IDLE");

    // Key catalog: dimension and property keys discovered from data; display names resolved.
    assertThat(index.keyIds())
        .containsAtLeast(
            "device_field::uuid",
            "device_field::status",
            "device_field::health",
            "device_field::owner",
            "device_field::type",
            "dimension::os",
            "dimension::model",
            "device_field::quarantined",
            "host_property::location",
            "host_property::host_version",
            "host_field::host_name",
            "host_field::host_ip");
    // Device enrichment: wifi_ssid is single-valued, indexed under its normalized term with the
    // original casing preserved for display.
    assertThat(snapshot.devices().get(0).values("device_config::wifi_ssid"))
        .containsExactly("GoogleGuest");
    assertThat(index.valueCount("device_config::wifi_ssid", "googleguest")).isEqualTo(1);
    LazyPostings wifiPostings = new LazyPostings(snapshot.devices());
    assertThat(posting(wifiPostings, "device_config::wifi_ssid", "googleguest")).containsExactly(0);
    assertThat(index.valueDisplays("device_config::wifi_ssid"))
        .containsEntry("googleguest", "GoogleGuest");

    // Host enrichment: the lab type host field supplied by the data source is stamped, as given, on
    // every device of the enriched host (device-0 and device-1 on lab1), and absent for devices on
    // an unenriched host (device-2).
    assertThat(index.valueCount("host_field::lab_type", "core lab")).isEqualTo(2);
    assertThat(index.sortedValues("host_field::lab_type")).containsExactly("core lab");
    assertThat(index.valueDisplays("host_field::lab_type")).containsEntry("core lab", "Core Lab");

    // The host keys are stamped onto every device of the host. Host OS defaults
    // to "Unknown" when the property is absent (lab2); connectivity buckets the lab status.
    assertThat(index.valueCount("host_property::host_os", "ubuntu")).isEqualTo(2);
    assertThat(index.valueCount("host_property::host_os", "unknown")).isEqualTo(1);
    assertThat(index.valueCount("host_field::connectivity", "running")).isEqualTo(2);
    assertThat(index.valueCount("host_field::connectivity", "missing")).isEqualTo(1);
    assertThat(index.valueDisplays("host_field::connectivity")).containsEntry("running", "Running");
    assertThat(index.valueCount("host_field::daemon_status", "running")).isEqualTo(2);
    assertThat(index.valueCount("host_field::release_status", "running")).isEqualTo(2);
    assertThat(index.valueCount("host_field::release_type", "shared_lab")).isEqualTo(2);
    assertThat(index.valueCount("host_field::lab_server_version", "v42")).isEqualTo(2);

    // Posting lists resolve the host keys through the device forward store, so filtering by a host
    // attribute selects the devices on matching hosts.
    LazyPostings hostPostings = new LazyPostings(snapshot.devices());
    assertThat(posting(hostPostings, "host_field::lab_type", "core lab"))
        .containsExactly(0, 1)
        .inOrder();
    assertThat(posting(hostPostings, "host_field::connectivity", "missing")).containsExactly(2);
    assertThat(posting(hostPostings, "host_field::daemon_status", "running"))
        .containsExactly(0, 1)
        .inOrder();

    // Host record enrichment fields populated for the enriched host.
    assertThat(snapshot.hosts().get(0).values("host_field::lab_type")).containsExactly("Core Lab");
    assertThat(snapshot.hosts().get(0).values("host_field::release_status"))
        .containsExactly("RUNNING");
    assertThat(snapshot.hosts().get(0).values("host_field::release_type"))
        .containsExactly("SHARED_LAB");
    assertThat(snapshot.hosts().get(0).values("host_field::daemon_status"))
        .containsExactly("RUNNING");
    assertThat(snapshot.hosts().get(0).values("host_field::daemon_server_version"))
        .containsExactly("1.0.0");

    // Data-driven gating: device-2 is on the unenriched host lab2, so the HostInfoService-sourced
    // keys carry no value for it and lab2 has no lab type. Host OS and connectivity, available in
    // every deployment, still carry values for it.
    assertThat(snapshot.devices().get(1).values("device_config::wifi_ssid")).isEmpty();
    assertThat(posting(hostPostings, "host_field::lab_type", "core lab")).doesNotContain(2);
    assertThat(index.valueCount("host_field::daemon_status", "running")).isEqualTo(2);
    assertThat(index.valueCount("host_field::daemon_server_version", "1.0.0")).isEqualTo(2);
    assertThat(snapshot.hosts().get(1).values("host_field::lab_type")).isEmpty();
    assertThat(snapshot.hosts().get(1).values("host_field::release_status")).isEmpty();
    assertThat(snapshot.hosts().get(1).values("host_field::daemon_status")).isEmpty();
    assertThat(snapshot.hosts().get(1).values("host_field::daemon_server_version")).isEmpty();

    // Host record OS and connectivity: sourced from the host_os property (defaulting to "Unknown")
    // and the lab status bucket.
    assertThat(snapshot.hosts().get(0).values("host_property::host_os")).containsExactly("ubuntu");
    assertThat(snapshot.hosts().get(0).values("host_field::connectivity"))
        .containsExactly("Running");
    assertThat(snapshot.hosts().get(1).values("host_property::host_os")).containsExactly("Unknown");
    assertThat(snapshot.hosts().get(1).values("host_field::connectivity"))
        .containsExactly("Missing");

    // Host index: a parallel index over hosts, not devices. Counts are distinct-host counts, so
    // each of the two hosts contributes at most one to any value. The device count is a host-only
    // key stamped as its decimal string.
    FleetIndex hostIndex = snapshot.hostIndex();
    assertThat(hostIndex.valueCount("host_field::device_count", "2")).isEqualTo(1);
    assertThat(hostIndex.valueCount("host_field::device_count", "1")).isEqualTo(1);
    assertThat(hostIndex.valueCount("host_field::device_breakdown", "0")).isEqualTo(1);
    assertThat(hostIndex.valueCount("host_field::device_breakdown", "1")).isEqualTo(1);
    assertThat(hostIndex.valueCount("host_field::host_name", "lab1")).isEqualTo(1);
    assertThat(hostIndex.valueCount("host_field::host_name", "lab2")).isEqualTo(1);
    assertThat(hostIndex.valueCount("host_field::host_ip", "1.1.1.1")).isEqualTo(1);
    assertThat(hostIndex.valueCount("host_field::host_ip", "2.2.2.2")).isEqualTo(1);
    assertThat(hostIndex.valueCount("host_property::host_os", "ubuntu")).isEqualTo(1);
    assertThat(hostIndex.valueCount("host_property::host_os", "unknown")).isEqualTo(1);
    assertThat(hostIndex.valueCount("host_field::connectivity", "running")).isEqualTo(1);
    assertThat(hostIndex.valueCount("host_field::connectivity", "missing")).isEqualTo(1);
    // The HostInfoService-sourced keys and lab type are carried only by the enriched host (lab1).
    assertThat(hostIndex.valueCount("host_field::lab_type", "core lab")).isEqualTo(1);
    assertThat(hostIndex.valueCount("host_field::daemon_status", "running")).isEqualTo(1);
    assertThat(hostIndex.valueCount("host_field::release_status", "running")).isEqualTo(1);
    assertThat(hostIndex.valueCount("host_field::release_type", "shared_lab")).isEqualTo(1);
    assertThat(hostIndex.valueCount("host_field::lab_server_version", "v42")).isEqualTo(1);
    // Host properties are indexed per host, so the location on lab1 counts once (not per device).
    assertThat(hostIndex.valueCount("host_property::location", "mtv")).isEqualTo(1);

    // Host posting lists resolve host keys through the host forward store, keyed by host index in
    // hosts() order.
    LazyPostings hostIndexPostings = LazyPostings.forHosts(snapshot.hosts());
    assertThat(posting(hostIndexPostings, "host_field::device_count", "2")).containsExactly(0);
    assertThat(posting(hostIndexPostings, "host_field::device_count", "1")).containsExactly(1);
    assertThat(posting(hostIndexPostings, "host_field::lab_type", "core lab")).containsExactly(0);
    assertThat(posting(hostIndexPostings, "host_field::connectivity", "missing"))
        .containsExactly(1);
  }

  @Test
  public void build_hostIndex_includesZeroDeviceHost() {
    LabQueryResult labResult =
        LabQueryResult.newBuilder()
            .setLabView(
                LabQueryResult.LabView.newBuilder()
                    .setLabTotalCount(1)
                    .addLabData(
                        labData(
                            "empty-lab",
                            "9.9.9.9",
                            LabStatus.LAB_RUNNING,
                            HostProperties.getDefaultInstance())))
            .build();

    FleetSnapshot snapshot = builder.build(labResult, BUILD_TIME);

    assertThat(snapshot.deviceCount()).isEqualTo(0);
    assertThat(snapshot.hostCount()).isEqualTo(1);

    FleetIndex hostIndex = snapshot.hostIndex();
    assertThat(hostIndex.valueCount("host_field::device_count", "0")).isEqualTo(1);
    assertThat(hostIndex.valueCount("host_field::device_breakdown", "0")).isEqualTo(1);
    assertThat(snapshot.hosts().get(0).deviceHealthBreakdown())
        .isEqualTo(DeviceHealthBreakdown.getDefaultInstance());
    assertThat(hostIndex.valueCount("host_field::host_name", "empty-lab")).isEqualTo(1);
    LazyPostings hostPostings = LazyPostings.forHosts(snapshot.hosts());
    assertThat(posting(hostPostings, "host_field::device_count", "0")).containsExactly(0);

    assertThat(snapshot.index().valueCount("host_field::host_name", "empty-lab")).isEqualTo(0);
  }

  @Test
  public void build_hostFields_indexedAsGivenAndProjectedOntoDevices() {
    LabQueryResult labResult =
        LabQueryResult.newBuilder()
            .setLabView(
                LabQueryResult.LabView.newBuilder()
                    .setLabTotalCount(2)
                    .addLabData(
                        labData(
                            "lab-core",
                            "1.1.1.1",
                            LabStatus.LAB_RUNNING,
                            HostProperties.newBuilder()
                                .addHostProperty(prop("host_os", "debian"))
                                .build(),
                            device0()))
                    .addLabData(
                        labData(
                            "lab-plain",
                            "2.2.2.2",
                            LabStatus.LAB_RUNNING,
                            HostProperties.newBuilder()
                                .addHostProperty(prop("lab_type", "core"))
                                .addHostProperty(prop("dm_type", "fusion"))
                                .build(),
                            device1())))
            .build();

    CoreFleetRawData raw =
        CoreFleetRawData.builder()
            .setLabData(labResult)
            .setHostEnrichments(
                ImmutableMap.of(
                    "lab-core",
                    HostEnrichment.builder()
                        .setHostFields(
                            ImmutableMap.of(
                                "host_field::host_name", ImmutableList.of("colliding-host"),
                                "host_field::lab_type", ImmutableList.of("SLaaS"),
                                "host_field::device_manager_type", ImmutableList.of("Fusion"),
                                "host_field::ate", ImmutableList.of("No")))
                        .build()))
            .build();

    FleetSnapshot snapshot = builder.build(raw, BUILD_TIME);
    FleetIndex index = snapshot.index();

    assertThat(snapshot.hosts().get(0).values("host_field::host_name")).containsExactly("lab-core");
    assertThat(snapshot.hosts().get(0).values("host_field::lab_type")).containsExactly("SLaaS");
    assertThat(snapshot.hosts().get(0).values("host_field::device_manager_type"))
        .containsExactly("Fusion");
    assertThat(snapshot.hosts().get(0).values("host_field::ate")).containsExactly("No");

    assertThat(index.sortedValues("host_field::lab_type")).containsExactly("slaas");
    assertThat(index.valueDisplays("host_field::lab_type")).containsEntry("slaas", "SLaaS");
    assertThat(index.valueDisplays("host_field::device_manager_type"))
        .containsEntry("fusion", "Fusion");
    assertThat(index.valueDisplays("host_field::ate")).containsEntry("no", "No");
    assertThat(index.valueCount("host_field::lab_type", "slaas")).isEqualTo(1);
    assertThat(index.valueCount("host_field::device_manager_type", "fusion")).isEqualTo(1);
    assertThat(index.valueCount("host_field::ate", "no")).isEqualTo(1);

    // The builder derives no host fields itself: lab-plain has lab_type and dm_type host
    // properties but no enrichment, so it carries only the raw host properties.
    LazyPostings postings = new LazyPostings(snapshot.devices());
    assertThat(posting(postings, "host_field::lab_type", "slaas")).containsExactly(0);
    assertThat(snapshot.hosts().get(1).values("host_field::lab_type")).isEmpty();
    assertThat(snapshot.hosts().get(1).values("host_field::device_manager_type")).isEmpty();
    assertThat(snapshot.hosts().get(1).values("host_field::ate")).isEmpty();
    assertThat(snapshot.hosts().get(1).values("host_property::lab_type")).containsExactly("core");

    assertThat(index.valueCount("host_field::daemon_status", "running")).isEqualTo(0);
  }

  @Test
  public void build_hostWifiSsid_indexedOnHostAndNotProjectedOntoDevices() {
    LabQueryResult labResult =
        LabQueryResult.newBuilder()
            .setLabView(
                LabQueryResult.LabView.newBuilder()
                    .setLabTotalCount(2)
                    .addLabData(
                        labData(
                            "lab-wifi",
                            "1.1.1.1",
                            LabStatus.LAB_RUNNING,
                            HostProperties.getDefaultInstance(),
                            device0()))
                    .addLabData(
                        labData(
                            "lab-plain",
                            "2.2.2.2",
                            LabStatus.LAB_RUNNING,
                            HostProperties.getDefaultInstance(),
                            device1())))
            .build();

    CoreFleetRawData raw =
        CoreFleetRawData.builder()
            .setLabData(labResult)
            .setHostEnrichments(
                ImmutableMap.of(
                    "lab-wifi",
                    HostEnrichment.builder()
                        .setHostFields(
                            ImmutableMap.of(
                                "host_config::wifi_ssid",
                                ImmutableList.of("Partner-Guest"),
                                "host_config::custom_setting",
                                ImmutableList.of("enabled")))
                        .build()))
            .build();

    FleetSnapshot snapshot = builder.build(raw, BUILD_TIME);

    assertThat(snapshot.hosts().get(0).values("host_config::wifi_ssid"))
        .containsExactly("Partner-Guest");
    assertThat(snapshot.hosts().get(0).values("host_config::custom_setting"))
        .containsExactly("enabled");
    assertThat(snapshot.hosts().get(1).values("host_config::wifi_ssid")).isEmpty();
    assertThat(snapshot.hostIndex().valueCount("host_config::wifi_ssid", "partner-guest"))
        .isEqualTo(1);
    assertThat(snapshot.hostIndex().valueDisplays("host_config::wifi_ssid"))
        .containsEntry("partner-guest", "Partner-Guest");
    // Host config keys (host_config::*) are host-only and never projected onto devices.
    assertThat(snapshot.devices().get(0).values("host_config::wifi_ssid")).isEmpty();
    assertThat(snapshot.devices().get(0).values("host_config::custom_setting")).isEmpty();
    assertThat(snapshot.index().keyIds()).doesNotContain("host_config::wifi_ssid");
    assertThat(snapshot.index().keyIds()).doesNotContain("host_config::custom_setting");
  }

  @Test
  public void build_atsController_termIsIdDisplayIsFriendly() {
    LabQueryResult labResult =
        LabQueryResult.newBuilder()
            .setLabView(
                LabQueryResult.LabView.newBuilder()
                    .setLabTotalCount(2)
                    .addLabData(
                        labData(
                            "lab1",
                            "1.1.1.1",
                            LabStatus.LAB_RUNNING,
                            HostProperties.getDefaultInstance(),
                            device0()))
                    .addLabData(
                        labData(
                            "lab2",
                            "1.1.1.2",
                            LabStatus.LAB_RUNNING,
                            HostProperties.getDefaultInstance(),
                            device1())))
            .build();

    CoreFleetRawData raw =
        CoreFleetRawData.builder()
            .setLabData(labResult)
            .setHostEnrichments(
                ImmutableMap.of(
                    "lab1", hostAtsControllerEnrichment("xiaomi", "Partner Lab: Xiaomi"),
                    "lab2", hostAtsControllerEnrichment("acme", "acme")))
            .build();

    FleetSnapshot atsSnapshot = builder.build(raw, BUILD_TIME);
    FleetIndex index = atsSnapshot.index();

    assertThat(index.keyIds())
        .containsAtLeast("host_field::ats_controller_id", "host_field::ats_lab_display_name");

    LazyPostings atsPostings = new LazyPostings(atsSnapshot.devices());
    assertThat(posting(atsPostings, "host_field::ats_controller_id", "xiaomi")).containsExactly(0);
    assertThat(posting(atsPostings, "host_field::ats_controller_id", "acme")).containsExactly(1);
    assertThat(posting(atsPostings, "host_field::ats_lab_display_name", "partner lab: xiaomi"))
        .containsExactly(0);
    assertThat(posting(atsPostings, "host_field::ats_lab_display_name", "acme")).containsExactly(1);
  }

  @Test
  public void build_hostAtsController_indexedOnHosts() {
    LabQueryResult lab1Result =
        LabQueryResult.newBuilder()
            .setLabView(
                LabQueryResult.LabView.newBuilder()
                    .setLabTotalCount(1)
                    .addLabData(
                        labData(
                            "lab1",
                            "1.1.1.1",
                            LabStatus.LAB_RUNNING,
                            HostProperties.getDefaultInstance(),
                            device0())))
            .build();
    LabQueryResult lab2Result =
        LabQueryResult.newBuilder()
            .setLabView(
                LabQueryResult.LabView.newBuilder()
                    .setLabTotalCount(1)
                    .addLabData(
                        labData(
                            "lab2",
                            "2.2.2.2",
                            LabStatus.LAB_RUNNING,
                            HostProperties.getDefaultInstance(),
                            device1())))
            .build();

    UniverseScope controllerUniverse = new UniverseScope.RoutedUniverse("ctrl-1");
    CoreFleetRawData raw =
        CoreFleetRawData.builder()
            .setLabDataByUniverse(
                ImmutableMap.of(controllerUniverse, lab1Result, UniverseScope.SELF, lab2Result))
            .setUniverseHostEnrichments(
                ImmutableMap.of(
                    controllerUniverse, hostAtsControllerEnrichment("ctrl-1", "Partner Lab: One")))
            .build();

    FleetSnapshot snapshot = builder.build(raw, BUILD_TIME);
    FleetIndex hostIndex = snapshot.hostIndex();

    assertThat(snapshot.hosts().get(0).values("host_field::ats_controller_id"))
        .containsExactly("ctrl-1");
    assertThat(snapshot.hosts().get(0).values("host_field::ats_lab_display_name"))
        .containsExactly("Partner Lab: One");
    assertThat(snapshot.hosts().get(1).values("host_field::ats_controller_id")).isEmpty();
    assertThat(snapshot.hosts().get(1).values("host_field::ats_lab_display_name")).isEmpty();

    assertThat(hostIndex.keyIds())
        .containsAtLeast("host_field::ats_controller_id", "host_field::ats_lab_display_name");

    LazyPostings hostPostings = LazyPostings.forHosts(snapshot.hosts());
    assertThat(posting(hostPostings, "host_field::ats_controller_id", "ctrl-1")).containsExactly(0);
    assertThat(posting(hostPostings, "host_field::ats_lab_display_name", "partner lab: one"))
        .containsExactly(0);
  }

  @Test
  public void build_partitionsWithIdenticalHostNames_stampsEachUniverseIndependently() {
    LabQueryResult labA =
        LabQueryResult.newBuilder()
            .setLabView(
                LabQueryResult.LabView.newBuilder()
                    .addLabData(
                        labData(
                            "localhost",
                            "10.0.0.1",
                            LabStatus.LAB_RUNNING,
                            HostProperties.getDefaultInstance(),
                            device1())))
            .build();
    LabQueryResult labB =
        LabQueryResult.newBuilder()
            .setLabView(
                LabQueryResult.LabView.newBuilder()
                    .addLabData(
                        labData(
                            "localhost",
                            "10.0.0.2",
                            LabStatus.LAB_RUNNING,
                            HostProperties.getDefaultInstance(),
                            device2())))
            .build();

    UniverseScope universeA = new UniverseScope.RoutedUniverse("universe-a");
    UniverseScope universeB = new UniverseScope.RoutedUniverse("universe-b");
    CoreFleetRawData raw =
        CoreFleetRawData.builder()
            .setLabDataByUniverse(ImmutableMap.of(universeA, labA, universeB, labB))
            .setUniverseHostEnrichments(
                ImmutableMap.of(
                    universeA,
                    hostAtsControllerEnrichment("universe-a", "Lab A"),
                    universeB,
                    hostAtsControllerEnrichment("universe-b", "Lab B")))
            .build();

    FleetSnapshot snapshot = builder.build(raw, BUILD_TIME);

    assertThat(snapshot.universes()).containsExactly(universeA, universeB);
    assertThat(snapshot.hosts()).hasSize(2);
    assertThat(snapshot.hosts().get(0).values("host_field::ats_controller_id"))
        .containsExactly("universe-a");
    assertThat(snapshot.hosts().get(0).values("host_field::ats_lab_display_name"))
        .containsExactly("Lab A");
    assertThat(snapshot.hosts().get(1).values("host_field::ats_controller_id"))
        .containsExactly("universe-b");
    assertThat(snapshot.hosts().get(1).values("host_field::ats_lab_display_name"))
        .containsExactly("Lab B");
    assertThat(snapshot.devices().get(0).values("host_field::ats_controller_id"))
        .containsExactly("universe-a");
    assertThat(snapshot.devices().get(1).values("host_field::ats_controller_id"))
        .containsExactly("universe-b");
    assertThat(snapshot.uuidToIndex())
        .containsExactly(
            new DeviceKey(universeA, "localhost", "device-1"),
            0,
            new DeviceKey(universeA, "", "device-1"),
            0,
            DeviceKey.ofUuid("device-1"),
            0,
            new DeviceKey(universeB, "localhost", "device-2"),
            1,
            new DeviceKey(universeB, "", "device-2"),
            1,
            DeviceKey.ofUuid("device-2"),
            1);
  }

  @Test
  public void
      build_duplicateDeviceIdWithEmptyOrIdenticalHostNameInSameUniverse_dropsAmbiguousKeys() {
    LabQueryResult lab =
        LabQueryResult.newBuilder()
            .setLabView(
                LabQueryResult.LabView.newBuilder()
                    .addLabData(
                        labData(
                            "",
                            "10.0.0.1",
                            LabStatus.LAB_RUNNING,
                            HostProperties.getDefaultInstance(),
                            device1(),
                            device2()))
                    .addLabData(
                        labData(
                            "",
                            "10.0.0.2",
                            LabStatus.LAB_RUNNING,
                            HostProperties.getDefaultInstance(),
                            device1())))
            .build();

    FleetSnapshot snapshot =
        builder.build(
            CoreFleetRawData.builder()
                .setLabDataByUniverse(
                    ImmutableMap.of(new UniverseScope.RoutedUniverse("universe-a"), lab))
                .build(),
            BUILD_TIME);

    assertThat(snapshot.uuidToIndex())
        .containsExactly(
            new DeviceKey(new UniverseScope.RoutedUniverse("universe-a"), "", "device-2"),
            1,
            DeviceKey.ofUuid("device-2"),
            1);
  }

  @Test
  public void build_emptyResult_returnsEmptySnapshot() {
    FleetSnapshot snapshot =
        builder.build(CoreFleetRawData.ofLabData(LabQueryResult.getDefaultInstance()), BUILD_TIME);

    assertThat(snapshot.deviceCount()).isEqualTo(0);
    assertThat(snapshot.hostCount()).isEqualTo(0);
    assertThat(snapshot.index().keyIds()).isEmpty();
    assertThat(snapshot.index().valueCount("device_field::status", "idle")).isEqualTo(0);
    LazyPostings emptyPostings = new LazyPostings(snapshot.devices());
    assertThat(posting(emptyPostings, "device_field::status", "idle")).isEmpty();
  }

  @Test
  public void emptyDimensionValue_notIndexedAsValue() {
    DeviceInfo emptyOs =
        DeviceInfo.newBuilder()
            .setDeviceLocator(DeviceLocator.newBuilder().setId("device-empty"))
            .setDeviceStatus(DeviceStatus.IDLE)
            .setDeviceFeature(
                DeviceFeature.newBuilder()
                    .setCompositeDimension(
                        DeviceCompositeDimension.newBuilder()
                            .addSupportedDimension(dimension("os", ""))))
            .build();
    DeviceInfo realOs =
        DeviceInfo.newBuilder()
            .setDeviceLocator(DeviceLocator.newBuilder().setId("device-real"))
            .setDeviceStatus(DeviceStatus.IDLE)
            .setDeviceFeature(
                DeviceFeature.newBuilder()
                    .setCompositeDimension(
                        DeviceCompositeDimension.newBuilder()
                            .addSupportedDimension(dimension("os", "android"))))
            .build();

    LabQueryResult labResult =
        LabQueryResult.newBuilder()
            .setLabView(
                LabQueryResult.LabView.newBuilder()
                    .setLabTotalCount(1)
                    .addLabData(
                        labData(
                            "lab1",
                            "1.1.1.1",
                            LabStatus.LAB_RUNNING,
                            HostProperties.getDefaultInstance(),
                            emptyOs,
                            realOs)))
            .build();

    FleetSnapshot snapshot = builder.build(labResult, BUILD_TIME);
    FleetIndex index = snapshot.index();

    assertThat(index.sortedValues("dimension::os")).containsExactly("android");
    assertThat(index.sortedValues("dimension::os")).doesNotContain("");

    assertThat(index.valueCount("dimension::os", "android")).isEqualTo(1);
    assertThat(index.valueCount("dimension::os", "")).isEqualTo(0);
  }

  @Test
  public void build_atsHostOnlyKeysInHostFields_indexedOnHostAndNotProjectedOntoDevices() {
    LabQueryResult labResult =
        LabQueryResult.newBuilder()
            .setLabView(
                LabQueryResult.LabView.newBuilder()
                    .setLabTotalCount(2)
                    .addLabData(
                        labData(
                            "lab1",
                            "1.1.1.1",
                            LabStatus.LAB_RUNNING,
                            HostProperties.getDefaultInstance(),
                            device0()))
                    .addLabData(
                        labData(
                            "lab2",
                            "2.2.2.2",
                            LabStatus.LAB_RUNNING,
                            HostProperties.getDefaultInstance(),
                            device1())))
            .build();
    CoreFleetRawData raw =
        CoreFleetRawData.builder()
            .setLabData(labResult)
            .setHostEnrichments(
                ImmutableMap.of(
                    "lab1",
                    HostEnrichment.builder()
                        .setHostFields(
                            ImmutableMap.of(
                                "host_field::ate", ImmutableList.of("Yes"),
                                "host_field::run_targets", ImmutableList.of("corot", "oriole"),
                                "host_field::pools", ImmutableList.of("group-a"),
                                "host_field::device_utilization", ImmutableList.of("17")))
                        .setDeviceUtilization(Optional.of(new DeviceUtilizationCounts(1, 2, 3)))
                        .build()))
            .build();

    FleetSnapshot snapshot = builder.build(raw, BUILD_TIME);

    HostRecord lab1 = snapshot.hosts().get(0);
    assertThat(lab1.values("host_field::ate")).containsExactly("Yes");
    assertThat(lab1.values("host_field::run_targets")).containsExactly("corot", "oriole").inOrder();
    assertThat(lab1.values("host_field::pools")).containsExactly("group-a");
    assertThat(lab1.values("host_field::device_utilization")).containsExactly("17");
    // The counts behind the device utilization are carried as they are, outside the indexed values.
    assertThat(lab1.deviceUtilization()).hasValue(new DeviceUtilizationCounts(1, 2, 3));

    // Regular hostFields are projected onto devices; ATS host-only keys are not.
    DeviceRecord d0 = snapshot.devices().get(0);
    assertThat(d0.values("host_field::ate")).containsExactly("Yes");
    assertThat(d0.values("host_field::run_targets")).isEmpty();
    assertThat(d0.values("host_field::pools")).isEmpty();
    assertThat(d0.values("host_field::device_utilization")).isEmpty();

    // Unenriched hosts get no ATS host fields.
    assertThat(snapshot.hosts().get(1).values("host_field::run_targets")).isEmpty();
    assertThat(snapshot.hosts().get(1).deviceUtilization()).isEmpty();
  }

  @Test
  public void build_computesKeyStatsOnDeviceAndHostIndices() {
    DeviceInfo d0 =
        DeviceInfo.newBuilder()
            .setDeviceLocator(DeviceLocator.newBuilder().setId("d0"))
            .setDeviceStatus(DeviceStatus.IDLE)
            .setDeviceFeature(
                DeviceFeature.newBuilder()
                    .addOwner("Alice")
                    .addOwner("Bob")
                    .setCompositeDimension(
                        DeviceCompositeDimension.newBuilder()
                            .addSupportedDimension(dimension("tag", "X"))
                            .addSupportedDimension(dimension("tag", "x"))
                            .addSupportedDimension(dimension("roles", "primary"))
                            .addSupportedDimension(dimension("roles", "secondary"))
                            .addSupportedDimension(dimension("h1_multi", "solo"))))
            .build();
    DeviceInfo d1 =
        DeviceInfo.newBuilder()
            .setDeviceLocator(DeviceLocator.newBuilder().setId("d1"))
            .setDeviceStatus(DeviceStatus.BUSY)
            .setDeviceFeature(
                DeviceFeature.newBuilder()
                    .addOwner("carol")
                    .setCompositeDimension(
                        DeviceCompositeDimension.newBuilder()
                            .addSupportedDimension(dimension("tag", "x"))
                            .addSupportedDimension(dimension("tag", "y"))
                            .addSupportedDimension(dimension("roles", "Solo"))
                            .addSupportedDimension(dimension("roles", "solo"))))
            .build();
    DeviceInfo d2 =
        DeviceInfo.newBuilder()
            .setDeviceLocator(DeviceLocator.newBuilder().setId("d2"))
            .setDeviceStatus(DeviceStatus.IDLE)
            .setDeviceFeature(
                DeviceFeature.newBuilder()
                    .addOwner("bob")
                    .addOwner("alice")
                    .setCompositeDimension(
                        DeviceCompositeDimension.newBuilder()
                            .addSupportedDimension(dimension("tag", "z"))
                            .addSupportedDimension(dimension("h1_multi", "m1"))
                            .addSupportedDimension(dimension("h1_multi", "m2"))))
            .build();

    LabQueryResult labResult =
        LabQueryResult.newBuilder()
            .setLabView(
                LabQueryResult.LabView.newBuilder()
                    .setLabTotalCount(2)
                    .addLabData(
                        labData(
                            "h0",
                            "1.1.1.1",
                            LabStatus.LAB_RUNNING,
                            HostProperties.newBuilder()
                                .addHostProperty(prop("location", "mtv"))
                                .addHostProperty(prop("empty_only", ""))
                                .build(),
                            d0,
                            d1))
                    .addLabData(
                        labData(
                            "h1",
                            "2.2.2.2",
                            LabStatus.LAB_RUNNING,
                            HostProperties.newBuilder()
                                .addHostProperty(prop("location", "sjc"))
                                .build(),
                            d2)))
            .build();

    CoreFleetRawData raw =
        CoreFleetRawData.builder()
            .setLabData(labResult)
            .setHostEnrichments(
                ImmutableMap.of(
                    "h0",
                    HostEnrichment.builder()
                        .setHostFields(
                            ImmutableMap.of(
                                "host_field::empty_list", ImmutableList.of(),
                                "host_field::empty_multi", ImmutableList.of("", "")))
                        .build()))
            .build();

    FleetSnapshot snapshot = builder.build(raw, BUILD_TIME);
    FleetIndex deviceIndex = snapshot.index();
    assertThat(deviceIndex.keyStats("device_field::status")).isEqualTo(new KeyStats(3, 2, false));
    // d0 carries {alice, bob}.
    assertThat(deviceIndex.keyStats("device_field::owner")).isEqualTo(new KeyStats(3, 2, true));
    // d0's "X" and "x" collapse to one value, but d1 carries {x, y}.
    assertThat(deviceIndex.keyStats("dimension::tag")).isEqualTo(new KeyStats(3, 3, true));
    assertThat(deviceIndex.keyStats("dimension::roles")).isEqualTo(new KeyStats(2, 2, true));
    assertThat(deviceIndex.keyStats("dimension::h1_multi")).isEqualTo(new KeyStats(2, 2, true));
    assertThat(deviceIndex.keyStats("host_property::empty_only")).isEqualTo(KeyStats.EMPTY);
    assertThat(deviceIndex.keyStats("host_field::empty_list")).isEqualTo(KeyStats.EMPTY);
    assertThat(deviceIndex.keyStats("host_field::empty_multi")).isEqualTo(KeyStats.EMPTY);
    assertThat(deviceIndex.keyStats("dimension::absent")).isEqualTo(KeyStats.EMPTY);

    FleetIndex hostIndex = snapshot.hostIndex();
    assertThat(hostIndex.keyStats("host_property::location")).isEqualTo(new KeyStats(2, 2, false));
    assertThat(hostIndex.keyStats("host_property::empty_only")).isEqualTo(KeyStats.EMPTY);
    assertThat(hostIndex.keyStats("host_field::empty_list")).isEqualTo(KeyStats.EMPTY);
    assertThat(hostIndex.keyStats("host_field::empty_multi")).isEqualTo(KeyStats.EMPTY);
    assertThat(hostIndex.keyStats("host_property::absent")).isEqualTo(KeyStats.EMPTY);
  }

  @Test
  public void
      accumulatorMergeFrom_reconcilesSingleAndMultiValueCombinationsAcrossNonEmptyAccumulators() {
    FleetIndexBuilder.Accumulator first = new FleetIndexBuilder.Accumulator();
    // "dimension::multi_in_first" is multi-valued in `first` and single-valued in `second`.
    first.addKeyValues("dimension::multi_in_first", ImmutableList.of("a", "b"));
    first.addKeyValues("dimension::multi_in_first", ImmutableList.of("c"));
    // "dimension::multi_in_second" is single-valued in `first` and multi-valued in `second`.
    first.addKeyValues("dimension::multi_in_second", ImmutableList.of("x"));
    // "dimension::single_only" is single-valued in both accumulators.
    first.addKeyValues("dimension::single_only", ImmutableList.of("s1"));

    FleetIndexBuilder.Accumulator second = new FleetIndexBuilder.Accumulator();
    second.addKeyValues("dimension::multi_in_first", ImmutableList.of("a"));
    second.addKeyValues("dimension::multi_in_second", ImmutableList.of("y", "z"));
    second.addKeyValues("dimension::multi_in_second", ImmutableList.of("y"));
    second.addKeyValues("dimension::single_only", ImmutableList.of("s2"));

    first.mergeFrom(second);
    FleetIndex mergedIndex = first.toIndex();

    // combinations for multi_in_first: {"a", "b"}, {"c"}, {"a"} -> 3 combinations across 3 records.
    assertThat(mergedIndex.keyStats("dimension::multi_in_first"))
        .isEqualTo(new KeyStats(3, 3, true));
    // combinations for multi_in_second: {"x"}, {"y", "z"}, {"y"} -> 3 combinations across 3
    // records.
    assertThat(mergedIndex.keyStats("dimension::multi_in_second"))
        .isEqualTo(new KeyStats(3, 3, true));
    // combinations for single_only: {"s1"}, {"s2"} -> 2 combinations across 2 records.
    assertThat(mergedIndex.keyStats("dimension::single_only")).isEqualTo(new KeyStats(2, 2, false));
  }

  @Test
  public void build_version_prefersReleaseVersionAndFallsBackToSoftwareVersion() {
    DeviceInfo androidDevice =
        DeviceInfo.newBuilder()
            .setDeviceLocator(DeviceLocator.newBuilder().setId("dev-android"))
            .setDeviceStatus(DeviceStatus.IDLE)
            .setDeviceFeature(
                DeviceFeature.newBuilder()
                    .setCompositeDimension(
                        DeviceCompositeDimension.newBuilder()
                            .addSupportedDimension(dimension("release_version", "16"))
                            .addSupportedDimension(dimension("sdk_version", "36"))
                            .addSupportedDimension(dimension("software_version", "BP2A.250605"))))
            .build();
    DeviceInfo iosDevice =
        DeviceInfo.newBuilder()
            .setDeviceLocator(DeviceLocator.newBuilder().setId("dev-ios"))
            .setDeviceStatus(DeviceStatus.IDLE)
            .setDeviceFeature(
                DeviceFeature.newBuilder()
                    .setCompositeDimension(
                        DeviceCompositeDimension.newBuilder()
                            .addSupportedDimension(dimension("software_version", "18.1"))))
            .build();
    DeviceInfo emptyReleaseDevice =
        DeviceInfo.newBuilder()
            .setDeviceLocator(DeviceLocator.newBuilder().setId("dev-empty-release"))
            .setDeviceStatus(DeviceStatus.IDLE)
            .setDeviceFeature(
                DeviceFeature.newBuilder()
                    .setCompositeDimension(
                        DeviceCompositeDimension.newBuilder()
                            .addSupportedDimension(dimension("release_version", ""))
                            .addRequiredDimension(dimension("software_version", "2.5"))))
            .build();
    DeviceInfo noVersionDevice =
        DeviceInfo.newBuilder()
            .setDeviceLocator(DeviceLocator.newBuilder().setId("dev-no-version"))
            .setDeviceStatus(DeviceStatus.IDLE)
            .setDeviceFeature(
                DeviceFeature.newBuilder()
                    .setCompositeDimension(
                        DeviceCompositeDimension.newBuilder()
                            .addSupportedDimension(dimension("sdk_version", "34"))))
            .build();
    LabQueryResult labResult =
        LabQueryResult.newBuilder()
            .setLabView(
                LabQueryResult.LabView.newBuilder()
                    .setLabTotalCount(1)
                    .addLabData(
                        labData(
                            "lab-version",
                            "10.0.0.2",
                            LabStatus.LAB_RUNNING,
                            HostProperties.getDefaultInstance(),
                            androidDevice,
                            iosDevice,
                            emptyReleaseDevice,
                            noVersionDevice)))
            .build();

    FleetSnapshot snapshot = builder.build(labResult, BUILD_TIME);

    // release_version wins over software_version, and the SDK level is never the version.
    assertThat(snapshot.devices().get(0).values("device_field::version")).containsExactly("16");
    assertThat(snapshot.devices().get(1).values("device_field::version")).containsExactly("18.1");
    // An empty release_version does not count; a required software_version does.
    assertThat(snapshot.devices().get(2).values("device_field::version")).containsExactly("2.5");
    assertThat(snapshot.devices().get(3).values()).doesNotContainKey("device_field::version");
    assertThat(snapshot.index().valueCount("device_field::version", "16")).isEqualTo(1);
    assertThat(snapshot.index().valueCount("device_field::version", "36")).isEqualTo(0);
  }

  @Test
  public void build_health_prefersUpstreamCategoryAndFallsBackToStatusAndTypes() {
    // Looks healthy by status and type, but Master reports that it needs manual repair.
    DeviceInfo upstreamRepair =
        DeviceInfo.newBuilder()
            .setDeviceLocator(DeviceLocator.newBuilder().setId("dev-upstream-repair"))
            .setDeviceStatus(DeviceStatus.IDLE)
            .setDeviceFeature(DeviceFeature.newBuilder().addType("AndroidRealDevice"))
            .setHealthCategory(HealthCategory.HEALTH_CATEGORY_NEED_MANUAL_REPAIR)
            .build();
    DeviceInfo noType =
        DeviceInfo.newBuilder()
            .setDeviceLocator(DeviceLocator.newBuilder().setId("dev-no-type"))
            .setDeviceStatus(DeviceStatus.IDLE)
            .build();
    DeviceInfo cleaningUp =
        DeviceInfo.newBuilder()
            .setDeviceLocator(DeviceLocator.newBuilder().setId("dev-dirty"))
            .setDeviceStatus(DeviceStatus.DIRTY)
            .setDeviceFeature(DeviceFeature.newBuilder().addType("AndroidRealDevice"))
            .build();
    DeviceInfo recovering =
        DeviceInfo.newBuilder()
            .setDeviceLocator(DeviceLocator.newBuilder().setId("dev-recovering"))
            .setDeviceStatus(DeviceStatus.BUSY)
            .setDeviceFeature(DeviceFeature.newBuilder().addType("FailedDevice"))
            .build();
    LabQueryResult labResult =
        LabQueryResult.newBuilder()
            .setLabView(
                LabQueryResult.LabView.newBuilder()
                    .setLabTotalCount(1)
                    .addLabData(
                        labData(
                            "lab-health",
                            "10.0.0.3",
                            LabStatus.LAB_RUNNING,
                            HostProperties.getDefaultInstance(),
                            upstreamRepair,
                            noType,
                            cleaningUp,
                            recovering)))
            .build();

    FleetSnapshot snapshot = builder.build(labResult, BUILD_TIME);

    assertThat(snapshot.devices().get(0).values("device_field::health"))
        .containsExactly("Needs Manual Repair");
    assertThat(snapshot.devices().get(1).values("device_field::health"))
        .containsExactly("Needs Manual Repair");
    assertThat(snapshot.devices().get(2).values("device_field::health"))
        .containsExactly("In Transition (Cleanup)");
    assertThat(snapshot.devices().get(3).values("device_field::health"))
        .containsExactly("In Auto Recovery");
    assertThat(snapshot.index().valueCount("device_field::health", "needs manual repair"))
        .isEqualTo(2);
  }

  @Test
  public void build_derivedDeviceKeys_combinesAndDeduplicatesSourcesAndSkipsEmpty() {
    DeviceKeyDescriptor ownerOrExecutor =
        DeviceKeyDescriptor.builder()
            .setId(DeviceKeys.PREFIX_DEVICE_FIELD + "owner_or_executor")
            .setDeviceInfoSources(
                ImmutableList.of(
                    DeviceInfoSource.field(
                        "device_feature.owner",
                        d ->
                            d.getDeviceFeature().getOwnerList().isEmpty()
                                ? ImmutableList.of("anyone")
                                : ImmutableList.copyOf(d.getDeviceFeature().getOwnerList())),
                    DeviceInfoSource.field(
                        "device_feature.executor",
                        d -> ImmutableList.copyOf(d.getDeviceFeature().getExecutorList()))))
            .setDisplay(KeyDisplay.plural("Owners or Executors"))
            .build();
    DeviceKeyDescriptor rawOwnerOrExecutor =
        DeviceKeyDescriptor.builder()
            .setId(DeviceKeys.PREFIX_DEVICE_FIELD + "raw_owner_or_executor")
            .setDeviceInfoSources(
                ImmutableList.of(
                    DeviceInfoSource.field(
                        "device_feature.owner",
                        d -> ImmutableList.copyOf(d.getDeviceFeature().getOwnerList())),
                    DeviceInfoSource.field(
                        "device_feature.executor",
                        d -> ImmutableList.copyOf(d.getDeviceFeature().getExecutorList()))))
            .setDisplay(KeyDisplay.plural("Raw Owners or Executors"))
            .build();

    DeviceInfo ownerAndExecutor =
        DeviceInfo.newBuilder()
            .setDeviceLocator(DeviceLocator.newBuilder().setId("d-both"))
            .setDeviceStatus(DeviceStatus.IDLE)
            .setDeviceFeature(
                DeviceFeature.newBuilder()
                    .addOwner("alice")
                    .addOwner("Team-A")
                    .addExecutor("team-a")
                    .addExecutor("bob"))
            .build();
    DeviceInfo executorOnly =
        DeviceInfo.newBuilder()
            .setDeviceLocator(DeviceLocator.newBuilder().setId("d-exec"))
            .setDeviceStatus(DeviceStatus.IDLE)
            .setDeviceFeature(DeviceFeature.newBuilder().addExecutor("carol"))
            .build();
    DeviceInfo publicDevice =
        DeviceInfo.newBuilder()
            .setDeviceLocator(DeviceLocator.newBuilder().setId("d-public"))
            .setDeviceStatus(DeviceStatus.IDLE)
            .build();

    LabQueryResult labResult =
        LabQueryResult.newBuilder()
            .setLabView(
                LabQueryResult.LabView.newBuilder()
                    .setLabTotalCount(1)
                    .addLabData(
                        labData(
                            "lab-access",
                            "10.0.0.2",
                            LabStatus.LAB_RUNNING,
                            HostProperties.getDefaultInstance(),
                            ownerAndExecutor,
                            executorOnly,
                            publicDevice)))
            .build();

    FleetSnapshot snapshot =
        builder.build(
            CoreFleetRawData.builder()
                .setLabData(labResult)
                .setDerivedDeviceKeys(
                    ImmutableList.of(ownerOrExecutor, ownerOrExecutor, rawOwnerOrExecutor))
                .build(),
            BUILD_TIME);

    assertThat(snapshot.devices().get(0).values("device_field::owner_or_executor"))
        .containsExactly("alice", "Team-A", "bob")
        .inOrder();
    assertThat(snapshot.devices().get(1).values("device_field::owner_or_executor"))
        .containsExactly("anyone", "carol")
        .inOrder();
    assertThat(snapshot.devices().get(2).values("device_field::owner_or_executor"))
        .containsExactly("anyone");
    assertThat(snapshot.devices().get(2).values())
        .doesNotContainKey("device_field::raw_owner_or_executor");
    assertThat(snapshot.index().valueCount("device_field::owner_or_executor", "team-a"))
        .isEqualTo(1);
    assertThat(snapshot.index().valueCount("device_field::owner_or_executor", "carol"))
        .isEqualTo(1);
    assertThat(snapshot.index().valueCount("device_field::owner_or_executor", "anyone"))
        .isEqualTo(2);
    assertThat(snapshot.index().keyStats("device_field::owner_or_executor").entityCount())
        .isEqualTo(3);
    assertThat(snapshot.index().keyStats("device_field::owner_or_executor").hasMissing(3))
        .isFalse();
    assertThat(snapshot.index().keyStats("device_field::raw_owner_or_executor").entityCount())
        .isEqualTo(2);
    assertThat(snapshot.index().keyStats("device_field::raw_owner_or_executor").hasMissing(3))
        .isTrue();
  }

  private static LabData labData(
      String hostName,
      String ip,
      LabStatus labStatus,
      HostProperties hostProperties,
      DeviceInfo... devices) {
    DeviceList.Builder deviceList = DeviceList.newBuilder().setDeviceTotalCount(devices.length);
    for (DeviceInfo device : devices) {
      deviceList.addDeviceInfo(device);
    }
    return LabData.newBuilder()
        .setLabInfo(
            LabInfo.newBuilder()
                .setLabLocator(LabLocator.newBuilder().setHostName(hostName).setIp(ip))
                .setLabStatus(labStatus)
                .setLabServerFeature(
                    LabServerFeature.newBuilder().setHostProperties(hostProperties)))
        .setDeviceList(deviceList)
        .build();
  }

  private static HostProperty prop(String key, String value) {
    return HostProperty.newBuilder().setKey(key).setValue(value).build();
  }

  private static DeviceEnrichment deviceEnrichment(String wifiSsid) {
    return DeviceEnrichment.builder()
        .setDeviceFields(ImmutableMap.of("device_config::wifi_ssid", ImmutableList.of(wifiSsid)))
        .build();
  }

  private static HostEnrichment hostAtsControllerEnrichment(String controllerId, String labName) {
    return HostEnrichment.builder()
        .setAtsControllerId(Optional.of(controllerId))
        .setAtsLabDisplayName(Optional.of(labName))
        .build();
  }

  private static HostEnrichment lab1Enrichment() {
    return HostEnrichment.builder()
        .setReleaseStatus(Optional.of("RUNNING"))
        .setReleaseType(Optional.of("SHARED_LAB"))
        .setDaemonStatus(Optional.of("RUNNING"))
        .setDaemonServerVersion(Optional.of("1.0.0"))
        .setHostFields(ImmutableMap.of("host_field::lab_type", ImmutableList.of("Core Lab")))
        .build();
  }

  private static DeviceInfo device0() {
    return DeviceInfo.newBuilder()
        .setDeviceLocator(DeviceLocator.newBuilder().setId("device-0"))
        .setDeviceStatus(DeviceStatus.IDLE)
        .setDeviceFeature(
            DeviceFeature.newBuilder()
                .addType("AndroidRealDevice")
                .addOwner("alice")
                .setCompositeDimension(
                    DeviceCompositeDimension.newBuilder()
                        .addSupportedDimension(dimension("os", "android"))
                        .addSupportedDimension(dimension("model", "pixel"))
                        .addRequiredDimension(dimension("model", "pixel"))
                        .addRequiredDimension(dimension("req_only", "req_val"))))
        .build();
  }

  private static DeviceInfo device1() {
    return DeviceInfo.newBuilder()
        .setDeviceLocator(DeviceLocator.newBuilder().setId("device-1"))
        .setDeviceStatus(DeviceStatus.BUSY)
        .setDeviceFeature(
            DeviceFeature.newBuilder()
                .addType("AndroidRealDevice")
                .addOwner("bob")
                .setCompositeDimension(
                    DeviceCompositeDimension.newBuilder()
                        .addSupportedDimension(dimension("os", "android"))))
        .build();
  }

  private static DeviceInfo device2() {
    return DeviceInfo.newBuilder()
        .setDeviceLocator(DeviceLocator.newBuilder().setId("device-2"))
        .setDeviceStatus(DeviceStatus.IDLE)
        .setDeviceFeature(
            DeviceFeature.newBuilder()
                .addType("IosRealDevice")
                .addOwner("alice")
                .setCompositeDimension(
                    DeviceCompositeDimension.newBuilder()
                        .addSupportedDimension(dimension("os", "ios"))))
        .setDeviceCondition(
            DeviceCondition.newBuilder()
                .addTempDimension(
                    TempDimension.newBuilder().setDimension(dimension("quarantined", "true"))))
        .build();
  }

  private static DeviceDimension dimension(String name, String value) {
    return DeviceDimension.newBuilder().setName(name).setValue(value).build();
  }

  private static List<Integer> posting(LazyPostings postings, String keyId, String value) {
    int[] arr = postings.get(keyId, value);
    List<Integer> result = new ArrayList<>(arr.length);
    for (int idx : arr) {
      result.add(idx);
    }
    return result;
  }
}
