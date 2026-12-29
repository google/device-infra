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

package com.google.devtools.mobileharness.fe.v6.service.config.util;

import static com.google.common.truth.Truth.assertThat;

import com.google.common.collect.ImmutableList;
import com.google.devtools.mobileharness.fe.v6.service.config.util.ConfigBlockedGroups.BlockedDevice;
import com.google.devtools.mobileharness.fe.v6.service.config.util.ConfigBlockedGroups.BlockedHost;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.ConfigBlockedGroup;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.ConfigBlockedReason;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.DeviceTarget;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.JUnit4;

@RunWith(JUnit4.class)
public final class ConfigBlockedGroupsTest {

  @Test
  public void normalizeContacts_trimsSortsDeduplicatesAndDropsDefaultOwner() {
    assertThat(
            ConfigBlockedGroups.normalizeContacts(
                ImmutableList.of(
                    " zeta ",
                    "alpha",
                    "",
                    "  ",
                    "alpha",
                    ConfigUtil.DEVICE_DEFAULT_OWNER,
                    "mdb:" + ConfigUtil.DEVICE_DEFAULT_OWNER,
                    "user:beta")))
        .containsExactly("alpha", "user:beta", "zeta")
        .inOrder();
  }

  @Test
  public void groupDevices_groupsAndSortsDeterministically() {
    ImmutableList<ConfigBlockedGroup> groups =
        ConfigBlockedGroups.groupDevices(
            ImmutableList.of(
                BlockedDevice.forReason(
                    target("dev-load", "host1"),
                    ConfigBlockedReason.CONFIG_BLOCKED_REASON_LOAD_FAILED),
                BlockedDevice.forNoPermission(
                    target("dev-z", "host1"), ImmutableList.of("team-b", "team-a")),
                BlockedDevice.forNoPermission(
                    target("dev-a", "host2"), ImmutableList.of("team-a", "team-b", "team-a")),
                BlockedDevice.forNoPermission(
                    target("dev-a", "host2"), ImmutableList.of("team-a", "team-b")),
                BlockedDevice.forNoPermission(
                    target("dev-solo-b", "host1"), ImmutableList.of("owner-b")),
                BlockedDevice.forNoPermission(
                    target("dev-solo-a", "host1"), ImmutableList.of("owner-a")),
                BlockedDevice.forConfigPusher(
                    target("dev-cp", "host-cp"), "host-cp", "https://example.com/cp"),
                BlockedDevice.forHostSharedConfig(target("dev-sh", "host-sh"), "host-sh"),
                BlockedDevice.forSameIdOnOtherHost(target("dev-dup", "host1"), "host-other"),
                BlockedDevice.forVolatileDeviceId(target("dev-vol", "host-vol"), "host-vol")));

    assertThat(groups)
        .containsExactly(
            ConfigBlockedGroup.newBuilder()
                .setReason(ConfigBlockedReason.CONFIG_BLOCKED_REASON_NO_PERMISSION)
                .addContacts("team-a")
                .addContacts("team-b")
                .addDevices(target("dev-a", "host2"))
                .addDevices(target("dev-z", "host1"))
                .build(),
            ConfigBlockedGroup.newBuilder()
                .setReason(ConfigBlockedReason.CONFIG_BLOCKED_REASON_NO_PERMISSION)
                .addContacts("owner-a")
                .addDevices(target("dev-solo-a", "host1"))
                .build(),
            ConfigBlockedGroup.newBuilder()
                .setReason(ConfigBlockedReason.CONFIG_BLOCKED_REASON_NO_PERMISSION)
                .addContacts("owner-b")
                .addDevices(target("dev-solo-b", "host1"))
                .build(),
            ConfigBlockedGroup.newBuilder()
                .setReason(ConfigBlockedReason.CONFIG_BLOCKED_REASON_HOST_SHARED_CONFIG)
                .setManagingHostName("host-sh")
                .addDevices(target("dev-sh", "host-sh"))
                .build(),
            ConfigBlockedGroup.newBuilder()
                .setReason(ConfigBlockedReason.CONFIG_BLOCKED_REASON_CONFIG_PUSHER)
                .setManagingHostName("host-cp")
                .setConfigSourceUrl("https://example.com/cp")
                .addDevices(target("dev-cp", "host-cp"))
                .build(),
            ConfigBlockedGroup.newBuilder()
                .setReason(ConfigBlockedReason.CONFIG_BLOCKED_REASON_SAME_ID_ON_OTHER_HOST)
                .setManagingHostName("host-other")
                .addDevices(target("dev-dup", "host1"))
                .build(),
            ConfigBlockedGroup.newBuilder()
                .setReason(ConfigBlockedReason.CONFIG_BLOCKED_REASON_LOAD_FAILED)
                .addDevices(target("dev-load", "host1"))
                .build(),
            ConfigBlockedGroup.newBuilder()
                .setReason(ConfigBlockedReason.CONFIG_BLOCKED_REASON_VOLATILE_DEVICE_ID)
                .setManagingHostName("host-vol")
                .addDevices(target("dev-vol", "host-vol"))
                .build())
        .inOrder();
  }

  @Test
  public void groupHosts_groupsByReasonAndSortsHostNames() {
    ImmutableList<ConfigBlockedGroup> groups =
        ConfigBlockedGroups.groupHosts(
            ImmutableList.of(
                BlockedHost.forConfigPusher("host-cp-b", "https://example.com/b"),
                BlockedHost.forConfigPusher("host-cp-a", "https://example.com/a"),
                BlockedHost.forNoPermission("host-2", ImmutableList.of("admin-b", "admin-a")),
                BlockedHost.forNoPermission("host-1", ImmutableList.of("admin-a", "admin-b")),
                BlockedHost.forNoPermission("host-1", ImmutableList.of("admin-a", "admin-b")),
                BlockedHost.forReason(
                    "host-missing", ConfigBlockedReason.CONFIG_BLOCKED_REASON_NOT_REPORTED)));

    assertThat(groups)
        .containsExactly(
            ConfigBlockedGroup.newBuilder()
                .setReason(ConfigBlockedReason.CONFIG_BLOCKED_REASON_NO_PERMISSION)
                .addContacts("admin-a")
                .addContacts("admin-b")
                .addHostNames("host-1")
                .addHostNames("host-2")
                .build(),
            ConfigBlockedGroup.newBuilder()
                .setReason(ConfigBlockedReason.CONFIG_BLOCKED_REASON_CONFIG_PUSHER)
                .setManagingHostName("host-cp-a")
                .setConfigSourceUrl("https://example.com/a")
                .addHostNames("host-cp-a")
                .build(),
            ConfigBlockedGroup.newBuilder()
                .setReason(ConfigBlockedReason.CONFIG_BLOCKED_REASON_CONFIG_PUSHER)
                .setManagingHostName("host-cp-b")
                .setConfigSourceUrl("https://example.com/b")
                .addHostNames("host-cp-b")
                .build(),
            ConfigBlockedGroup.newBuilder()
                .setReason(ConfigBlockedReason.CONFIG_BLOCKED_REASON_NOT_REPORTED)
                .addHostNames("host-missing")
                .build())
        .inOrder();
  }

  private static DeviceTarget target(String deviceId, String hostName) {
    return DeviceTarget.newBuilder().setDeviceId(deviceId).setHostName(hostName).build();
  }
}
