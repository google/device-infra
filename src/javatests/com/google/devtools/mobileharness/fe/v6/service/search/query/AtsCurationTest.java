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

package com.google.devtools.mobileharness.fe.v6.service.search.query;

import static com.google.common.truth.Truth.assertThat;

import com.google.devtools.mobileharness.fe.v6.service.search.schema.AtsDeviceKeys;
import com.google.devtools.mobileharness.fe.v6.service.search.schema.AtsHostKeys;
import com.google.devtools.mobileharness.fe.v6.service.search.schema.DeviceKeys;
import com.google.devtools.mobileharness.fe.v6.service.search.schema.HostKeys;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.JUnit4;

/** Unit tests for {@link AtsCuration}. */
@RunWith(JUnit4.class)
public final class AtsCurationTest {

  private final AtsCuration curation = new AtsCuration();

  @Test
  public void deviceFilterByRow_isAtsList() {
    assertThat(curation.deviceFilterByRow())
        .containsExactly(
            DeviceKeys.UUID,
            DeviceKeys.HOST_NAME,
            DeviceKeys.STATUS,
            DeviceKeys.MODEL,
            DeviceKeys.SDK_VERSION)
        .inOrder();
  }

  @Test
  public void deviceGroupByRow_isAtsList() {
    assertThat(curation.deviceGroupByRow())
        .containsExactly(DeviceKeys.HOST_NAME, AtsDeviceKeys.PRODUCT)
        .inOrder();
  }

  @Test
  public void deviceGroupByCandidates_isAtsList() {
    assertThat(curation.deviceGroupByCandidates())
        .containsExactly(
            DeviceKeys.STATUS,
            DeviceKeys.MODEL,
            AtsDeviceKeys.PRODUCT,
            DeviceKeys.TYPE,
            DeviceKeys.HOST_NAME)
        .inOrder();
  }

  @Test
  public void deviceDefaultColumns_isAtsList() {
    assertThat(curation.deviceDefaultColumns())
        .containsExactly(
            DeviceKeys.UUID,
            DeviceKeys.HOST_NAME,
            DeviceKeys.HEALTH,
            DeviceKeys.TYPE,
            DeviceKeys.STATUS,
            AtsDeviceKeys.PRODUCT,
            AtsDeviceKeys.VARIANT,
            AtsDeviceKeys.BUILD,
            AtsDeviceKeys.SIM_STATE,
            DeviceKeys.BATTERY_LEVEL,
            DeviceKeys.MODEL,
            DeviceKeys.OS)
        .inOrder();
  }

  @Test
  public void deviceDefaultColumns_leavesOutProductName_likeTheLegacyList() {
    assertThat(curation.deviceDefaultColumns()).doesNotContain(AtsDeviceKeys.PRODUCT_NAME);
  }

  @Test
  public void deviceRecommendedColumns_isAtsList() {
    assertThat(curation.deviceRecommendedColumns())
        .containsExactly(
            DeviceKeys.HOST_NAME,
            DeviceKeys.STATUS,
            DeviceKeys.TYPE,
            DeviceKeys.MODEL,
            DeviceKeys.SDK_VERSION,
            DeviceKeys.DEVICE_CLASS_NAME,
            DeviceKeys.MANUFACTURER)
        .inOrder();
  }

  @Test
  public void hostFilterByRow_isAtsList() {
    assertThat(curation.hostFilterByRow())
        .containsExactly(
            HostKeys.HOST_NAME,
            AtsHostKeys.HOST_GROUP,
            HostKeys.CONNECTIVITY,
            HostKeys.DEVICE_COUNT,
            AtsHostKeys.WIFI_SSID)
        .inOrder();
  }

  @Test
  public void hostGroupByRow_isAtsList() {
    assertThat(curation.hostGroupByRow())
        .containsExactly(AtsHostKeys.HOST_GROUP, AtsHostKeys.WIFI_SSID)
        .inOrder();
  }

  @Test
  public void hostGroupByCandidates_isAtsList() {
    assertThat(curation.hostGroupByCandidates())
        .containsExactly(
            AtsHostKeys.HOST_GROUP,
            HostKeys.HOST_NAME,
            HostKeys.CONNECTIVITY,
            HostKeys.DEVICE_COUNT,
            AtsHostKeys.WIFI_SSID)
        .inOrder();
  }

  @Test
  public void hostDefaultColumns_isAtsList() {
    assertThat(curation.hostDefaultColumns())
        .containsExactly(
            HostKeys.HOST_NAME,
            AtsHostKeys.HOST_GROUP,
            HostKeys.CONNECTIVITY,
            AtsHostKeys.RUN_TARGETS,
            AtsHostKeys.POOLS,
            AtsHostKeys.LAB,
            HostKeys.DEVICE_COUNT,
            AtsHostKeys.DEVICE_UTILIZATION,
            HostKeys.HOST_OS,
            AtsHostKeys.WIFI_SSID)
        .inOrder();
  }

  @Test
  public void hostRecommendedColumns_isAtsList() {
    assertThat(curation.hostRecommendedColumns())
        .containsExactly(
            HostKeys.HOST_NAME,
            HostKeys.CONNECTIVITY,
            HostKeys.DEVICE_COUNT,
            HostKeys.HOST_OS,
            AtsHostKeys.WIFI_SSID,
            HostKeys.LAB_SERVER_VERSION,
            HostKeys.HOST_IP)
        .inOrder();
  }

  @Test
  public void keyPriority_isFleetKeyPriority() {
    assertThat(curation.keyPriority()).isSameInstanceAs(FleetKeyPriority.INSTANCE);
    assertThat(curation.keyPriority().devicePriority(DeviceKeys.LABEL)).isEqualTo(1);
    assertThat(curation.keyPriority().devicePriority(DeviceKeys.BATTERY_LEVEL)).isEqualTo(1);
    assertThat(curation.keyPriority().devicePriority(DeviceKeys.BATTERY_TEMPERATURE)).isEqualTo(1);
    assertThat(curation.keyPriority().devicePriority(DeviceKeys.HINGE_ANGLE)).isEqualTo(1);
  }

  @Test
  public void landingEnabled_isFalse() {
    assertThat(curation.landingEnabled()).isFalse();
  }

  @Test
  public void hostTryCategories_isAtsList() {
    assertThat(curation.hostTryCategories())
        .containsExactly(
            ScenarioCuration.tryCategory("a value", "error", "fusion"),
            ScenarioCuration.tryCategory("a key", "lab location"),
            ScenarioCuration.tryCategory("a condition", "lab location is mtv"))
        .inOrder();
  }

  @Test
  public void deviceTryCategories_isAtsList() {
    assertThat(curation.deviceTryCategories())
        .containsExactly(
            ScenarioCuration.tryCategory("a value", "Pixel", "IDLE"),
            ScenarioCuration.tryCategory("a key", "Status", "Model"),
            ScenarioCuration.tryCategory("a condition", "Status is IDLE", "Model is Pixel 8"))
        .inOrder();
  }
}
