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

package com.google.devtools.mobileharness.fe.v6.service.shared.remotecontrol;

import static com.google.common.util.concurrent.Futures.immediateFuture;
import static com.google.common.util.concurrent.MoreExecutors.directExecutor;

import com.google.common.base.Ascii;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableMultimap;
import com.google.common.collect.ImmutableSet;
import com.google.common.util.concurrent.Futures;
import com.google.common.util.concurrent.ListenableFuture;
import com.google.devtools.mobileharness.api.model.proto.Device.DeviceStatus;
import com.google.devtools.mobileharness.fe.v6.service.proto.host.DeviceProxyType;
import com.google.devtools.mobileharness.fe.v6.service.proto.host.IneligibilityReasonCode;
import com.google.devtools.mobileharness.fe.v6.service.proto.host.RunAsCandidate;
import com.google.devtools.mobileharness.fe.v6.service.shared.auth.DeviceAccessResolver;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import javax.inject.Inject;
import javax.inject.Singleton;

/**
 * Checker for remote control eligibility.
 *
 * <p>Consolidates business rules for checking whether a device (physical or sub-device) is eligible
 * for remote control.
 */
@Singleton
public class RemoteControlEligibilityChecker {

  private final DeviceAccessResolver deviceAccessResolver;

  @Inject
  RemoteControlEligibilityChecker(DeviceAccessResolver deviceAccessResolver) {
    this.deviceAccessResolver = deviceAccessResolver;
  }

  private static final int ACID_MIN_SDK_VERSION = 21;

  // Device Types
  private static final String TYPE_NEST_FCT_DEVICE = "NestFctDevice";
  private static final String TYPE_USB_DEVICE = "UsbDevice";
  private static final String TYPE_EMBEDDED_LINUX_DEVICE = "EmbeddedLinuxDevice";
  private static final String TYPE_ANDROID_REAL_DEVICE = "AndroidRealDevice";
  private static final String TYPE_ANDROID_LOCAL_EMULATOR = "AndroidLocalEmulator";
  private static final String TYPE_ANDROID_FASTBOOT_DEVICE = "AndroidFastbootDevice";
  private static final String TYPE_VIDEO_DEVICE = "VideoDevice";
  private static final String TYPE_TESTBED_DEVICE = "TestbedDevice";
  private static final String TYPE_ABNORMAL_TESTBED_DEVICE = "AbnormalTestbedDevice";
  private static final String TYPE_FAILED_DEVICE = "FailedDevice";

  // Drivers and Dimensions
  private static final String DRIVER_ACID_REMOTE_DRIVER = "AcidRemoteDriver";
  private static final String DIMENSION_COMMUNICATION_TYPE = "communication_type";
  private static final String DIMENSION_SDK_VERSION = "sdk_version";
  private static final String DIMENSION_DEVICE_SUPPORTS_MORETO = "device_supports_moreto";

  // Run as candidates
  private static final String GROUP_TOOLTIP_SUFFIX = " (MDB group)";

  /** Static mapping for device types to their default supported proxy types. */
  private static final ImmutableMultimap<String, DeviceProxyType> TYPE_TO_PROXIES =
      ImmutableMultimap.<String, DeviceProxyType>builder()
          .putAll(TYPE_NEST_FCT_DEVICE, DeviceProxyType.ADB_ONLY, DeviceProxyType.USB_IP)
          .put(TYPE_USB_DEVICE, DeviceProxyType.USB_IP)
          .put(TYPE_ANDROID_FASTBOOT_DEVICE, DeviceProxyType.USB_IP)
          .put(TYPE_EMBEDDED_LINUX_DEVICE, DeviceProxyType.SSH)
          .putAll(TYPE_ANDROID_REAL_DEVICE, DeviceProxyType.ADB_ONLY, DeviceProxyType.USB_IP)
          .putAll(
              TYPE_ANDROID_LOCAL_EMULATOR, DeviceProxyType.ADB_AND_VIDEO, DeviceProxyType.ADB_ONLY)
          .put(TYPE_VIDEO_DEVICE, DeviceProxyType.VIDEO)
          .build();

  /**
   * Runs technical eligibility checks and, if eligible, resolves supported proxy types and async
   * Run as candidates for {@code context.username()}.
   */
  public ListenableFuture<RemoteControlEligibilityResult> checkEligibility(
      RemoteControlEligibilityContext context) {
    RemoteControlEligibilityResult technicalResult = checkTechnicalEligibility(context);
    if (!technicalResult.isEligible()) {
      return immediateFuture(technicalResult);
    }

    ImmutableList<DeviceProxyType> supportedProxies =
        calculateSupportedProxies(context.types(), context.dimensions());
    String username = context.username();
    // Candidates are populated as hints/suggestions for the caller. If no candidates
    // match, the device remains eligible and downstream (e.g. XCID / MH Lab Server)
    // performs final lease authorization.
    return Futures.transform(
        deviceAccessResolver.calculateRunAsCandidates(username, context.ownersAndExecutors()),
        names ->
            RemoteControlEligibilityResult.builder()
                .setIsEligible(true)
                .setSupportedProxyTypes(supportedProxies)
                .setRunAsCandidates(describeRunAsCandidates(names, username))
                .build(),
        directExecutor());
  }

  /**
   * Runs synchronous technical eligibility checks only (status, AcidRemoteDriver, unsupported
   * device types, and Acid dimensions) without resolving proxies or Run as candidates.
   */
  public RemoteControlEligibilityResult checkTechnicalEligibility(
      RemoteControlEligibilityContext context) {
    RemoteControlEligibilityResult.Builder resultBuilder =
        RemoteControlEligibilityResult.builder().setIsEligible(true);

    // 1. Check Device (or Parent) Status.
    if (context.deviceStatus() != DeviceStatus.IDLE) {
      return resultBuilder
          .setIsEligible(false)
          .setReasonCode(IneligibilityReasonCode.DEVICE_NOT_IDLE)
          .setReasonMessage("Not IDLE")
          .build();
    }

    // 2. Check AcidRemoteDriver.
    if (!context.drivers().contains(DRIVER_ACID_REMOTE_DRIVER)) {
      return resultBuilder
          .setIsEligible(false)
          .setReasonCode(IneligibilityReasonCode.ACID_NOT_SUPPORTED)
          .setReasonMessage("No AcidRemoteDriver")
          .build();
    }

    ImmutableSet<String> types = context.types();

    // 3. Ineligible types check.
    if (types.contains(TYPE_ABNORMAL_TESTBED_DEVICE) || types.contains(TYPE_FAILED_DEVICE)) {
      return resultBuilder
          .setIsEligible(false)
          .setReasonCode(IneligibilityReasonCode.DEVICE_TYPE_NOT_SUPPORTED)
          .setReasonMessage("Device type not supported")
          .build();
    }

    // 4. Generic Acid support check.
    if (!hasEligibleAcidDimension(context)) {
      return resultBuilder
          .setIsEligible(false)
          .setReasonCode(IneligibilityReasonCode.ACID_NOT_SUPPORTED)
          .setReasonMessage("No eligible Acid dimension")
          .build();
    }

    return resultBuilder.build();
  }

  private static boolean hasEligibleAcidDimension(RemoteControlEligibilityContext context) {
    ImmutableSet<String> types = context.types();
    ImmutableMap<String, String> dimensions = context.dimensions();

    // For sub-device, check communication_type dimension or device_supports_moreto dimension.
    if (context.isSubDevice()) {
      return dimensions.containsKey(DIMENSION_COMMUNICATION_TYPE)
          || Ascii.equalsIgnoreCase(
              dimensions.getOrDefault(DIMENSION_DEVICE_SUPPORTS_MORETO, "false"), "true");
    }

    // For testbed device, check communication_type and sub-device communication_type dimension.
    if (types.contains(TYPE_TESTBED_DEVICE)) {
      return dimensions.containsKey(DIMENSION_COMMUNICATION_TYPE) || context.hasCommSubDevice();
    }

    return dimensions.containsKey(DIMENSION_COMMUNICATION_TYPE);
  }

  private static ImmutableList<DeviceProxyType> calculateSupportedProxies(
      ImmutableSet<String> deviceTypes, Map<String, String> dimensions) {
    EnumSet<DeviceProxyType> proxies = EnumSet.noneOf(DeviceProxyType.class);

    // 1. Process Device Types using the lookup table (Functional style).
    deviceTypes.stream().map(TYPE_TO_PROXIES::get).forEach(proxies::addAll);

    // 2. sdk_version dimension check.
    boolean sdkSupported = isSdkVersionSupported(dimensions);
    if (sdkSupported && deviceTypes.contains(TYPE_ANDROID_REAL_DEVICE)) {
      proxies.add(DeviceProxyType.ADB_AND_VIDEO);
    }

    String commType = Ascii.toUpperCase(dimensions.getOrDefault(DIMENSION_COMMUNICATION_TYPE, ""));

    // 3. Communication type dimension check.
    if (commType.contains("ADB")) {
      proxies.addAll(ImmutableList.of(DeviceProxyType.ADB_AND_VIDEO, DeviceProxyType.ADB_ONLY));
    }
    if (commType.contains("USB")) {
      proxies.add(DeviceProxyType.USB_IP);
    }
    if (commType.contains("SSH")) {
      proxies.add(DeviceProxyType.SSH);
    }

    if (proxies.isEmpty() && deviceTypes.contains(TYPE_TESTBED_DEVICE)) {
      return ImmutableList.of(DeviceProxyType.DEVICE_PROXY_TYPE_UNSPECIFIED);
    }

    return ImmutableList.copyOf(proxies);
  }

  private static boolean isSdkVersionSupported(Map<String, String> dimensions) {
    String sdkVersionStr = dimensions.get(DIMENSION_SDK_VERSION);
    if (sdkVersionStr == null) {
      return false;
    }
    try {
      return Integer.parseInt(sdkVersionStr) >= ACID_MIN_SDK_VERSION;
    } catch (NumberFormatException e) {
      return false;
    }
  }

  /**
   * Describes the Run as candidates, so that the frontend only displays them.
   *
   * <p>The caller comes first. Every other candidate is a group that the caller belongs to, and
   * keeps its place among the other groups.
   *
   * @param names the names of the candidates, without duplicates
   * @param username the caller
   */
  private static ImmutableList<RunAsCandidate> describeRunAsCandidates(
      List<String> names, String username) {
    ImmutableList.Builder<RunAsCandidate> candidates = ImmutableList.builder();
    if (names.contains(username)) {
      candidates.add(
          RunAsCandidate.newBuilder()
              .setName(username)
              .setTooltip(username)
              .setType(RunAsCandidate.Type.USER)
              .build());
    }
    names.stream()
        .filter(name -> !name.equals(username))
        .map(name ->
            RunAsCandidate.newBuilder()
                .setName(name)
                .setTooltip(name + GROUP_TOOLTIP_SUFFIX)
                .setType(RunAsCandidate.Type.GROUP)
                .build())
        .forEach(candidates::add);
    return candidates.build();
  }
}
