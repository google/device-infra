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

import static com.google.common.truth.Truth.assertThat;

import com.google.common.collect.ImmutableList;
import java.io.IOException;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Objects;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.junit.runners.JUnit4;

/** Unit tests for {@link UsbReverseTetheringHostDetector}. */
@RunWith(JUnit4.class)
public final class UsbReverseTetheringHostDetectorTest {

  private static final String PROC_NET_UDP_WITH_DHCP =
      "  sl  local_address rem_address   st tx_queue rx_queue tr tm->when retrnsmt   uid  timeout"
          + " inode ref pointer drops\n"
          + " 123: 00000000:0043 00000000:0000 07 00000000:00000000 00:00000000 00000000     0"
          + "        0 12345 2 0000000000000000 0\n";

  private static final String PROC_NET_UDP_WITHOUT_DHCP =
      "  sl  local_address rem_address   st tx_queue rx_queue tr tm->when retrnsmt   uid  timeout"
          + " inode ref pointer drops\n"
          + " 123: 00000000:0035 00000000:0000 07 00000000:00000000 00:00000000 00000000     0"
          + "        0 12345 2 0000000000000000 0\n";

  @Rule public final TemporaryFolder tempFolder = new TemporaryFolder();

  private UsbReverseTetheringHostDetector detector;
  private Path bridgeDir;
  private Path flagsPath;
  private Path ipForwardPath;
  private Path procNetUdpPath;

  @Before
  public void setUp() throws Exception {
    detector = new UsbReverseTetheringHostDetector();
    Path root = tempFolder.getRoot().toPath();
    bridgeDir = Files.createDirectory(root.resolve("bridge"));
    flagsPath = Files.writeString(root.resolve("flags"), "0x1003\n");
    ipForwardPath = Files.writeString(root.resolve("ip_forward"), "1\n");
    procNetUdpPath = Files.writeString(root.resolve("udp"), PROC_NET_UDP_WITH_DHCP);
  }

  @Test
  public void checkHostSupport_allChecksPass_returnsTrue() {
    assertThat(
            detector.checkHostSupport(
                bridgeDir,
                flagsPath,
                ipForwardPath,
                procNetUdpPath,
                /* hasInterfaceIpv4= */ () -> true))
        .isTrue();
  }

  @Test
  public void checkHostSupport_missingBridgeDir_returnsFalse() {
    assertThat(
            detector.checkHostSupport(
                tempFolder.getRoot().toPath().resolve("missing_bridge"),
                flagsPath,
                ipForwardPath,
                procNetUdpPath,
                /* hasInterfaceIpv4= */ () -> true))
        .isFalse();
  }

  @Test
  public void checkHostSupport_bridgeNotUp_returnsFalse() throws Exception {
    Files.writeString(flagsPath, "0x1002\n");

    assertThat(
            detector.checkHostSupport(
                bridgeDir,
                flagsPath,
                ipForwardPath,
                procNetUdpPath,
                /* hasInterfaceIpv4= */ () -> true))
        .isFalse();
  }

  @Test
  public void checkHostSupport_invalidFlagsFormat_returnsFalse() throws Exception {
    Files.writeString(flagsPath, "not_a_number\n");

    assertThat(
            detector.checkHostSupport(
                bridgeDir,
                flagsPath,
                ipForwardPath,
                procNetUdpPath,
                /* hasInterfaceIpv4= */ () -> true))
        .isFalse();
  }

  @Test
  public void checkHostSupport_missingIpv4Address_returnsFalse() {
    assertThat(
            detector.checkHostSupport(
                bridgeDir,
                flagsPath,
                ipForwardPath,
                procNetUdpPath,
                /* hasInterfaceIpv4= */ () -> false))
        .isFalse();
  }

  @Test
  public void checkHostSupport_ipForwardDisabled_returnsFalse() throws Exception {
    Files.writeString(ipForwardPath, "0\n");

    assertThat(
            detector.checkHostSupport(
                bridgeDir,
                flagsPath,
                ipForwardPath,
                procNetUdpPath,
                /* hasInterfaceIpv4= */ () -> true))
        .isFalse();
  }

  @Test
  public void checkHostSupport_missingDhcpListener_returnsFalse() throws Exception {
    Files.writeString(procNetUdpPath, PROC_NET_UDP_WITHOUT_DHCP);

    assertThat(
            detector.checkHostSupport(
                bridgeDir,
                flagsPath,
                ipForwardPath,
                procNetUdpPath,
                /* hasInterfaceIpv4= */ () -> true))
        .isFalse();
  }

  @Test
  public void checkHostSupport_remotePort0043Only_returnsFalse() throws Exception {
    Files.writeString(procNetUdpPath, " 123: 0100007F:0035 0162A8C0:0043 07\n");

    assertThat(
            detector.checkHostSupport(
                bridgeDir,
                flagsPath,
                ipForwardPath,
                procNetUdpPath,
                /* hasInterfaceIpv4= */ () -> true))
        .isFalse();
  }

  @Test
  public void checkHostSupport_specificBindAddressWithDhcpPort_returnsTrue() throws Exception {
    Files.writeString(procNetUdpPath, " 123: 0100007f:0043 00000000:0000 07\n");

    assertThat(
            detector.checkHostSupport(
                bridgeDir,
                flagsPath,
                ipForwardPath,
                procNetUdpPath,
                /* hasInterfaceIpv4= */ () -> true))
        .isTrue();
  }

  @Test
  public void checkHostSupport_missingFlagsFile_returnsFalse() {
    assertThat(
            detector.checkHostSupport(
                bridgeDir,
                tempFolder.getRoot().toPath().resolve("missing_flags"),
                ipForwardPath,
                procNetUdpPath,
                /* hasInterfaceIpv4= */ () -> true))
        .isFalse();
  }

  @Test
  public void hasIpv4Address_ipv4Present_returnsTrue() throws Exception {
    InetAddress ipv4 = InetAddress.getByAddress(new byte[] {127, 0, 0, 1});

    assertThat(
            UsbReverseTetheringHostDetector.hasIpv4Address(
                UsbReverseTetheringHostDetector.CVD_EBR_INTERFACE,
                interfaceName -> ImmutableList.of(ipv4)))
        .isTrue();
  }

  @Test
  public void hasIpv4Address_ipv6Only_returnsFalse() throws Exception {
    InetAddress ipv6 = InetAddress.getByAddress(new byte[16]);

    assertThat(
            UsbReverseTetheringHostDetector.hasIpv4Address(
                UsbReverseTetheringHostDetector.CVD_EBR_INTERFACE,
                interfaceName -> ImmutableList.of(ipv6)))
        .isFalse();
  }

  @Test
  public void hasIpv4Address_noAddresses_returnsFalse() {
    assertThat(
            UsbReverseTetheringHostDetector.hasIpv4Address(
                UsbReverseTetheringHostDetector.CVD_EBR_INTERFACE,
                interfaceName -> ImmutableList.of()))
        .isFalse();
  }

  @Test
  public void hasIpv4Address_ioException_returnsFalse() {
    assertThat(
            UsbReverseTetheringHostDetector.hasIpv4Address(
                UsbReverseTetheringHostDetector.CVD_EBR_INTERFACE,
                interfaceName -> {
                  throw new IOException("netlink error");
                }))
        .isFalse();
  }

  @Test
  public void hasIpv4Address_nonExistentSystemInterface_returnsFalse() {
    assertThat(UsbReverseTetheringHostDetector.hasIpv4Address("nonexistent-usb-tether-if-0"))
        .isFalse();
  }

  @Test
  public void hasIpv4Address_loopbackSystemInterface_returnsTrue() throws Exception {
    NetworkInterface loopback =
        Objects.requireNonNull(
            NetworkInterface.getByInetAddress(InetAddress.getByAddress(new byte[] {127, 0, 0, 1})),
            "Expected loopback interface for 127.0.0.1 to exist");

    assertThat(UsbReverseTetheringHostDetector.hasIpv4Address(loopback.getName())).isTrue();
  }

  @Test
  public void isHostSupported_nonLinux_returnsFalse() {
    UsbReverseTetheringHostDetector nonLinuxDetector =
        new UsbReverseTetheringHostDetector(/* isLinux= */ () -> false);

    assertThat(nonLinuxDetector.isHostSupported()).isFalse();
  }

  @Test
  public void isLinuxOs_linuxAndNonLinuxNames() {
    assertThat(UsbReverseTetheringHostDetector.isLinuxOs("Linux")).isTrue();
    assertThat(UsbReverseTetheringHostDetector.isLinuxOs("Mac OS X")).isFalse();
    assertThat(UsbReverseTetheringHostDetector.isLinuxOs(null)).isFalse();
  }
}
