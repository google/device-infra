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

import static com.google.common.base.Preconditions.checkNotNull;
import static com.google.common.base.Strings.nullToEmpty;
import static com.google.common.collect.ImmutableList.toImmutableList;
import static java.util.Comparator.comparing;
import static java.util.Comparator.comparingInt;
import static java.util.stream.Collectors.groupingBy;
import static java.util.stream.Collectors.mapping;

import com.google.common.collect.Comparators;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableSortedSet;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.ConfigBlockedGroup;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.ConfigBlockedReason;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.DeviceTarget;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Groups and deterministically sorts blocked configuration targets into {@link
 * ConfigBlockedGroup}s.
 */
public final class ConfigBlockedGroups {

  private static final Comparator<DeviceTarget> DEVICE_TARGET_ORDER =
      comparing(DeviceTarget::getDeviceId).thenComparing(DeviceTarget::getHostName);

  private static final Comparator<ConfigBlockedGroup> GROUP_ORDER =
      comparingInt((ConfigBlockedGroup group) -> group.getReason().getNumber())
          .thenComparing(
              comparingInt((ConfigBlockedGroup group) ->
                      group.getDevicesCount() + group.getHostNamesCount())
                  .reversed())
          .thenComparing(ConfigBlockedGroup::getManagingHostName)
          .thenComparing(
              ConfigBlockedGroup::getContactsList,
              Comparators.lexicographical(Comparator.<String>naturalOrder()))
          .thenComparing(ConfigBlockedGroup::getConfigSourceUrl);

  /** A single blocked device target with its unblock metadata. */
  public record BlockedDevice(
      DeviceTarget device,
      ConfigBlockedReason reason,
      ImmutableList<String> contacts,
      String managingHostName,
      String configSourceUrl) {

    public BlockedDevice {
      checkNotNull(device);
      checkNotNull(reason);
      contacts = normalizeContacts(contacts);
      managingHostName = nullToEmpty(managingHostName);
      configSourceUrl = nullToEmpty(configSourceUrl);
    }

    public static BlockedDevice forNoPermission(DeviceTarget device, Collection<String> owners) {
      return new BlockedDevice(
          device,
          ConfigBlockedReason.CONFIG_BLOCKED_REASON_NO_PERMISSION,
          normalizeContacts(owners),
          "",
          "");
    }

    public static BlockedDevice forHostSharedConfig(DeviceTarget device, String managingHostName) {
      return new BlockedDevice(
          device,
          ConfigBlockedReason.CONFIG_BLOCKED_REASON_HOST_SHARED_CONFIG,
          ImmutableList.of(),
          managingHostName,
          "");
    }

    public static BlockedDevice forConfigPusher(
        DeviceTarget device, String managingHostName, String configSourceUrl) {
      return new BlockedDevice(
          device,
          ConfigBlockedReason.CONFIG_BLOCKED_REASON_CONFIG_PUSHER,
          ImmutableList.of(),
          managingHostName,
          configSourceUrl);
    }

    public static BlockedDevice forSameIdOnOtherHost(DeviceTarget device, String managingHostName) {
      return new BlockedDevice(
          device,
          ConfigBlockedReason.CONFIG_BLOCKED_REASON_SAME_ID_ON_OTHER_HOST,
          ImmutableList.of(),
          managingHostName,
          "");
    }

    public static BlockedDevice forVolatileDeviceId(DeviceTarget device, String managingHostName) {
      return new BlockedDevice(
          device,
          ConfigBlockedReason.CONFIG_BLOCKED_REASON_VOLATILE_DEVICE_ID,
          ImmutableList.of(),
          managingHostName,
          "");
    }

    public static BlockedDevice forReason(DeviceTarget device, ConfigBlockedReason reason) {
      return new BlockedDevice(device, reason, ImmutableList.of(), "", "");
    }
  }

  /** A single blocked host target with its unblock metadata. */
  public record BlockedHost(
      String hostName,
      ConfigBlockedReason reason,
      ImmutableList<String> contacts,
      String managingHostName,
      String configSourceUrl) {

    public BlockedHost {
      checkNotNull(hostName);
      checkNotNull(reason);
      contacts = normalizeContacts(contacts);
      managingHostName = nullToEmpty(managingHostName);
      configSourceUrl = nullToEmpty(configSourceUrl);
    }

    public static BlockedHost forNoPermission(String hostName, Collection<String> hostAdmins) {
      return new BlockedHost(
          hostName,
          ConfigBlockedReason.CONFIG_BLOCKED_REASON_NO_PERMISSION,
          normalizeContacts(hostAdmins),
          "",
          "");
    }

    public static BlockedHost forConfigPusher(String hostName, String configSourceUrl) {
      return new BlockedHost(
          hostName,
          ConfigBlockedReason.CONFIG_BLOCKED_REASON_CONFIG_PUSHER,
          ImmutableList.of(),
          hostName,
          configSourceUrl);
    }

    public static BlockedHost forReason(String hostName, ConfigBlockedReason reason) {
      return new BlockedHost(hostName, reason, ImmutableList.of(), "", "");
    }
  }

  private record GroupKey(
      ConfigBlockedReason reason,
      ImmutableList<String> contacts,
      String managingHostName,
      String configSourceUrl) {}

  private ConfigBlockedGroups() {}

  /**
   * Trims, deduplicates, and sorts owner or admin contacts, omitting blank entries and the default
   * unclaimed owner placeholder.
   */
  public static ImmutableList<String> normalizeContacts(Collection<String> owners) {
    return owners.stream()
        .map(String::trim)
        .filter(owner -> !owner.isEmpty())
        .filter(owner ->
            !ConfigUtil.stripPrincipalPrefix(owner).equals(ConfigUtil.DEVICE_DEFAULT_OWNER))
        .sorted()
        .distinct()
        .collect(toImmutableList());
  }

  /**
   * Groups blocked devices by reason and unblock metadata, sorted by reason enum order, then
   * largest group first, then managing host, contacts, and source URL.
   */
  public static ImmutableList<ConfigBlockedGroup> groupDevices(List<BlockedDevice> blockedDevices) {
    Map<GroupKey, ImmutableList<DeviceTarget>> byKey =
        blockedDevices.stream()
            .collect(
                groupingBy(
                    entry ->
                        new GroupKey(
                            entry.reason(),
                            entry.contacts(),
                            entry.managingHostName(),
                            entry.configSourceUrl()),
                    LinkedHashMap::new,
                    mapping(BlockedDevice::device, toImmutableList())));
    return byKey.entrySet().stream()
        .map(entry ->
            newGroupBuilder(entry.getKey())
                .addAllDevices(
                    entry.getValue().stream()
                        .distinct()
                        .sorted(DEVICE_TARGET_ORDER)
                        .collect(toImmutableList()))
                .build())
        .sorted(GROUP_ORDER)
        .collect(toImmutableList());
  }

  /**
   * Groups blocked hosts by reason and unblock metadata, sorted by reason enum order, then largest
   * group first, then managing host, contacts, and source URL.
   */
  public static ImmutableList<ConfigBlockedGroup> groupHosts(List<BlockedHost> blockedHosts) {
    Map<GroupKey, ImmutableList<String>> byKey =
        blockedHosts.stream()
            .collect(
                groupingBy(
                    entry ->
                        new GroupKey(
                            entry.reason(),
                            entry.contacts(),
                            entry.managingHostName(),
                            entry.configSourceUrl()),
                    LinkedHashMap::new,
                    mapping(BlockedHost::hostName, toImmutableList())));
    return byKey.entrySet().stream()
        .map(entry ->
            newGroupBuilder(entry.getKey())
                .addAllHostNames(ImmutableSortedSet.copyOf(entry.getValue()))
                .build())
        .sorted(GROUP_ORDER)
        .collect(toImmutableList());
  }

  private static ConfigBlockedGroup.Builder newGroupBuilder(GroupKey key) {
    return ConfigBlockedGroup.newBuilder()
        .setReason(key.reason())
        .addAllContacts(key.contacts())
        .setManagingHostName(key.managingHostName())
        .setConfigSourceUrl(key.configSourceUrl());
  }
}
