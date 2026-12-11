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

package com.google.devtools.mobileharness.shared.util.network;

import static java.util.concurrent.TimeUnit.MINUTES;

import com.google.common.annotations.VisibleForTesting;
import com.google.common.base.CharMatcher;
import com.google.common.base.Splitter;
import com.google.common.base.StandardSystemProperty;
import com.google.common.collect.ImmutableList;
import com.google.common.flogger.FluentLogger;
import java.io.IOException;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.List;
import java.util.function.BooleanSupplier;
import javax.annotation.Nullable;

/**
 * Detects whether the local Linux host is configured to support USB reverse tethering (Reverse NCM)
 * via Cuttlefish host networking ({@code cvd-ebr} bridge, IPv4 forwarding, and DHCP on UDP port
 * 67).
 *
 * <p>All checks inspect kernel network-namespace state ({@code /sys/class/net}, {@code /proc/sys},
 * {@code /proc/net}), so detection works identically on bare-metal Linux hosts and inside Docker
 * containers launched with {@code --network host}.
 */
public class UsbReverseTetheringHostDetector {

  private static final FluentLogger logger = FluentLogger.forEnclosingClass();

  @VisibleForTesting static final String CVD_EBR_INTERFACE = "cvd-ebr";

  private static final Splitter WHITESPACE_SPLITTER =
      Splitter.on(CharMatcher.whitespace()).omitEmptyStrings();

  private final BooleanSupplier isLinux;

  @VisibleForTesting
  @FunctionalInterface
  interface InetAddressLookup {
    ImmutableList<InetAddress> lookupInetAddresses(String interfaceName) throws IOException;
  }

  public UsbReverseTetheringHostDetector() {
    this(() -> isLinuxOs(StandardSystemProperty.OS_NAME.value()));
  }

  @VisibleForTesting
  UsbReverseTetheringHostDetector(BooleanSupplier isLinux) {
    this.isLinux = isLinux;
  }

  /** Returns whether the local host is configured to support USB reverse tethering. */
  public boolean isHostSupported() {
    if (!isLinux.getAsBoolean()) {
      return false;
    }
    Path netDir = Path.of("/sys/class/net", CVD_EBR_INTERFACE);
    return checkHostSupport(
        netDir.resolve("bridge"),
        netDir.resolve("flags"),
        Path.of("/proc/sys/net/ipv4/ip_forward"),
        Path.of("/proc/net/udp"),
        () -> hasIpv4Address(CVD_EBR_INTERFACE));
  }

  @VisibleForTesting
  static boolean isLinuxOs(@Nullable String osName) {
    return osName != null && osName.startsWith("Linux");
  }

  @VisibleForTesting
  boolean checkHostSupport(
      Path bridgeDir,
      Path flagsPath,
      Path ipForwardPath,
      Path procNetUdpPath,
      BooleanSupplier hasInterfaceIpv4) {
    try {
      if (!Files.isDirectory(bridgeDir)) {
        logger.atFine().log(
            "Host USB reverse tethering unsupported: bridge directory %s not found.", bridgeDir);
        return false;
      }
      int flags = Integer.decode(Files.readString(flagsPath).trim());
      if ((flags & 0x1) == 0) {
        logger.atInfo().atMostEvery(5, MINUTES).log(
            "Host USB reverse tethering unsupported: %s is not IFF_UP (flags=0x%x).",
            CVD_EBR_INTERFACE, flags);
        return false;
      }
      if (!hasInterfaceIpv4.getAsBoolean()) {
        logger.atInfo().atMostEvery(5, MINUTES).log(
            "Host USB reverse tethering unsupported: %s has no IPv4 address.", CVD_EBR_INTERFACE);
        return false;
      }
      if (!Files.readString(ipForwardPath).trim().equals("1")) {
        logger.atInfo().atMostEvery(5, MINUTES).log(
            "Host USB reverse tethering unsupported: net.ipv4.ip_forward is not 1.");
        return false;
      }
      boolean dhcpListening = false;
      for (String line : Files.readAllLines(procNetUdpPath)) {
        List<String> tokens = WHITESPACE_SPLITTER.splitToList(line);
        if (tokens.size() > 1 && tokens.get(1).endsWith(":0043")) {
          dhcpListening = true;
          break;
        }
      }
      if (!dhcpListening) {
        logger.atInfo().atMostEvery(5, MINUTES).log(
            "Host USB reverse tethering unsupported: no DHCP server listening on UDP port 67.");
        return false;
      }
      return true;
    } catch (IOException | NumberFormatException e) {
      logger.atInfo().atMostEvery(5, MINUTES).withCause(e).log(
          "Failed to verify host USB reverse tethering support.");
      return false;
    }
  }

  @VisibleForTesting
  static boolean hasIpv4Address(String interfaceName) {
    return hasIpv4Address(
        interfaceName, UsbReverseTetheringHostDetector::lookupSystemInetAddresses);
  }

  @VisibleForTesting
  static boolean hasIpv4Address(String interfaceName, InetAddressLookup inetAddressLookup) {
    try {
      return inetAddressLookup.lookupInetAddresses(interfaceName).stream()
          .anyMatch(addr -> addr instanceof Inet4Address);
    } catch (IOException e) {
      logger.atFine().withCause(e).log("Failed to inspect network interface %s.", interfaceName);
      return false;
    }
  }

  private static ImmutableList<InetAddress> lookupSystemInetAddresses(String interfaceName)
      throws IOException {
    NetworkInterface netIf = NetworkInterface.getByName(interfaceName);
    if (netIf == null) {
      return ImmutableList.of();
    }
    return ImmutableList.copyOf(Collections.list(netIf.getInetAddresses()));
  }
}
