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

package com.google.devtools.mobileharness.fe.v6.service.search.schema;

import static com.google.common.truth.Truth.assertThat;
import static com.google.common.truth.Truth.assertWithMessage;
import static org.junit.Assert.assertThrows;

import com.google.common.collect.ImmutableList;
import com.google.devtools.mobileharness.api.query.proto.LabQueryProto.LabInfo;
import com.google.devtools.mobileharness.api.query.proto.LabQueryProto.LabQuery.Mask.LabInfoMask;
import com.google.protobuf.util.FieldMaskUtil;
import java.util.Optional;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.JUnit4;

@RunWith(JUnit4.class)
public final class HostKeyRegistryTest {

  private final AtsHostKeyRegistry registry = new AtsHostKeyRegistry();

  @Test
  public void containsCommonHostKeys() {
    assertThat(registry.getKey("host_field::host_name")).isPresent();
    assertThat(registry.getKey("host_field::host_ip")).isPresent();
    assertThat(registry.getKey("host_field::connectivity")).isPresent();
    assertThat(registry.getKey("host_property::host_os")).isPresent();
    assertThat(registry.getKey("host_field::lab_server_version")).isPresent();
    assertThat(registry.getKey("host_field::device_count")).isPresent();
    assertThat(registry.getKey("host_config::wifi_ssid")).isPresent();
    assertThat(registry.getKey("host_config::wifi_ssid").get().isLongTail()).isFalse();
    assertThat(registry.getKey("host_config::wifi_ssid").get().isHostProperty()).isFalse();
    assertThat(registry.getKey("host_config::wifi_ssid").get().isHostField()).isTrue();
    assertThat(registry.displayName("host_config::wifi_ssid")).hasValue("Configured Wi-Fi SSID");
    assertThat(HostKeys.DEVICE_COUNT.isIntComparable()).isTrue();
    assertThat(HostKeys.HOST_NAME.isIntComparable()).isFalse();
    assertThat(registry.getKey("host_property::rack").get().isIntComparable()).isFalse();
  }

  @Test
  public void deviceBreakdown_isAColumnOnlyCommonHostField() {
    assertThat(registry.getKey("host_field::device_breakdown")).hasValue(HostKeys.DEVICE_BREAKDOWN);
    assertThat(registry.displayName("host_field::device_breakdown")).hasValue("Device Breakdown");
    assertThat(HostKeys.DEVICE_BREAKDOWN.isHostField()).isTrue();
    // Host search sorts by it but never offers it as a filter or group-by key.
    assertThat(HostKeys.DEVICE_BREAKDOWN.isColumnOnly()).isTrue();
    // It is synthesized from the device list, so it asks GetLabInfo for no host field.
    assertThat(HostKeys.DEVICE_BREAKDOWN.labInfoSources()).isEmpty();
  }

  @Test
  public void devicesNeedingManualRepair_isACommonHostFieldComparedAsAnInteger() {
    assertThat(registry.getKey("host_field::devices_needing_manual_repair"))
        .hasValue(HostKeys.DEVICES_NEEDING_MANUAL_REPAIR);
    assertThat(registry.displayName("host_field::devices_needing_manual_repair"))
        .hasValue("Devices Needing Manual Repair");
    // A user can filter on it, so > 0 finds the hosts with such a device.
    assertThat(HostKeys.DEVICES_NEEDING_MANUAL_REPAIR.isIntComparable()).isTrue();
    assertThat(HostKeys.DEVICES_NEEDING_MANUAL_REPAIR.isColumnOnly()).isFalse();
    // It is synthesized from the device list, so it asks GetLabInfo for no host field.
    assertThat(HostKeys.DEVICES_NEEDING_MANUAL_REPAIR.labInfoSources()).isEmpty();
  }

  @Test
  public void excludesOnePAndPartnerKeys() {
    assertThat(registry.getKey("host_field::release_status")).isEmpty();
    assertThat(registry.getKey("host_field::lab_type")).isEmpty();
    assertThat(registry.getKey("host_field::ats_controller")).isEmpty();
    // A device key is not a host key.
    assertThat(registry.getKey("device_field::uuid")).isEmpty();
  }

  @Test
  public void displayNamesUseHostSearchLabels() {
    assertThat(registry.displayName("host_field::host_name")).hasValue("Host Name");
    // Host search shows the bare label, not the "Host ..." device-search form.
    assertThat(registry.displayName("host_field::connectivity"))
        .hasValue("Lab Server Connectivity");
  }

  @Test
  public void atsDeviceAggregates_areBuiltInHostFields() {
    assertThat(registry.getKey("host_field::run_targets")).hasValue(AtsHostKeys.RUN_TARGETS);
    assertThat(registry.getKey("host_field::device_utilization"))
        .hasValue(AtsHostKeys.DEVICE_UTILIZATION);
    assertThat(registry.displayName("host_field::run_targets")).hasValue("Run Targets");
    // The name of the summary page's device utilization.
    assertThat(registry.displayName("host_field::device_utilization"))
        .hasValue("Device Utilization");
    assertThat(AtsHostKeys.RUN_TARGETS.isIntComparable()).isFalse();
    // The device utilization compares by its busy percentage.
    assertThat(AtsHostKeys.DEVICE_UTILIZATION.isIntComparable()).isTrue();
  }

  @Test
  public void atsLegacyHostListProperties_areBuiltInKeysWithLegacyNames() {
    assertThat(registry.hostPropertyKey("host_group")).hasValue(AtsHostKeys.HOST_GROUP);
    assertThat(registry.hostPropertyKey("lab_location")).hasValue(AtsHostKeys.LAB);
    assertThat(AtsHostKeys.HOST_GROUP.isLongTail()).isFalse();
    assertThat(AtsHostKeys.LAB.isLongTail()).isFalse();
    assertThat(registry.displayName("host_property::host_group")).hasValue("Host Group");
    assertThat(registry.displayName("host_property::lab_location")).hasValue("Lab");
    // The pools are a synthesized host field.
    assertThat(registry.getKey("host_field::pools")).hasValue(AtsHostKeys.POOLS);
    assertThat(registry.displayName("host_field::pools")).hasValue("Pools");
  }

  @Test
  public void mintsLongTailHostProperty() {
    Optional<HostKeyDescriptor> prop = registry.getKey("host_property::rack");
    assertThat(prop).isPresent();
    assertThat(prop.get().isLongTail()).isTrue();
    assertThat(prop.get().display().name()).isEqualTo("rack");

    assertThat(registry.createLongTailHostPropertyKey("rack")).isPresent();
    assertThat(registry.createLongTailHostPropertyKey("rack").get().isLongTail()).isTrue();

    // Rejects bare prefixes and empty/blank/null values gracefully.
    assertThat(registry.getKey("host_property::")).isEmpty();
    assertThat(registry.getKey("host_property::   ")).isEmpty();
    assertThat(registry.createLongTailHostPropertyKey("")).isEmpty();
    assertThat(registry.createLongTailHostPropertyKey("  ")).isEmpty();
    assertThat(registry.createLongTailHostPropertyKey(null)).isEmpty();

    // A host_field:: or host_config:: id that is not built in cannot be minted.
    assertThat(registry.getKey("host_field::bogus")).isEmpty();
    assertThat(registry.getKey("host_config::bogus")).isEmpty();
  }

  @Test
  public void deriveLabInfoMask_unionsHostSources() {
    LabInfoMask mask = registry.deriveLabInfoMask();
    assertThat(mask.getFieldMask().getPathsList())
        .containsAtLeast(
            "lab_locator.host_name",
            "lab_locator.ip",
            "lab_status",
            "lab_server_feature.host_properties");
    for (String path : mask.getFieldMask().getPathsList()) {
      assertWithMessage("%s is not a field path of LabInfo", path)
          .that(FieldMaskUtil.isValid(LabInfo.getDescriptor(), path))
          .isTrue();
    }
  }

  @Test
  public void constructor_rejectsDevicePrefixedId() {
    HostKeyDescriptor bad =
        HostKeyDescriptor.builder()
            .setId("device_field::bogus")
            .setDisplay(KeyDisplay.of("Bogus"))
            .build();
    assertThrows(
        IllegalArgumentException.class, () -> new HostKeyRegistry(ImmutableList.of(bad)) {});
  }
}
