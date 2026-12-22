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

package com.google.devtools.mobileharness.platform.android.connectivity;

import static com.google.common.truth.Truth.assertThat;
import static org.junit.Assert.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.google.devtools.deviceinfra.platform.android.lightning.internal.sdk.adb.Adb;
import com.google.devtools.mobileharness.api.model.error.AndroidErrorId;
import com.google.devtools.mobileharness.api.model.error.MobileHarnessException;
import com.google.devtools.mobileharness.api.testrunner.device.cache.DeviceCache;
import com.google.devtools.mobileharness.platform.android.sdktool.adb.DeviceConnectionState;
import com.google.devtools.mobileharness.platform.android.systemstate.AndroidSystemStateUtil;
import com.google.devtools.mobileharness.shared.util.network.UsbReverseTetheringHostDetector;
import com.google.devtools.mobileharness.shared.util.time.Sleeper;
import com.google.testing.junit.testparameterinjector.TestParameter;
import com.google.testing.junit.testparameterinjector.TestParameterInjector;
import com.google.wireless.qa.mobileharness.shared.api.device.Device;
import com.google.wireless.qa.mobileharness.shared.model.job.out.Log;
import com.google.wireless.qa.mobileharness.shared.model.job.out.Timing;
import com.google.wireless.qa.mobileharness.shared.util.NetUtil;
import com.google.wireless.qa.mobileharness.shared.util.NetUtil.LocationType;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.MockitoJUnit;
import org.mockito.junit.MockitoRule;

/** Unit tests for {@link UsbReverseTetheringUtil}. */
@RunWith(TestParameterInjector.class)
public class UsbReverseTetheringUtilTest {

  private static final String DEVICE_ID = "44121FDKD00042";
  private static final String USB0_ADDR_OUTPUT =
      """
      1: lo    inet 127.0.0.1/8 scope host lo
      19: usb0    inet 192.168.97.10/24 brd 192.168.97.255 scope global usb0
      """;
  private static final String PING_GOOGLE_OVER_USB0_CMD = "ping -I usb0 -c 1 -w 6 www.google.com";
  private static final String PING_SUCCESS_OUTPUT =
      "64 bytes from 142.250.190.4: icmp_seq=1 ttl=115 time=10.2 ms\n1 packets transmitted, 1"
          + " received, 0% packet loss";
  private static final String PING_FAIL_OUTPUT =
      "1 packets transmitted, 0 received, 100% packet loss";
  private static final String CLEAN_DUMPSYS_USB =
      """
      USB Manager State:
        device_manager={
          handler={
            current_functions=ADB
            screen_unlocked_functions=NONE
          }
        }
      """;

  @Rule public final MockitoRule mocks = MockitoJUnit.rule();

  @Mock private Adb adb;
  @Mock private AndroidSystemStateUtil systemStateUtil;
  @Mock private NetUtil netUtil;
  @Mock private DeviceCache deviceCache;
  @Mock private UsbReverseTetheringHostDetector hostDetector;
  @Mock private Sleeper sleeper;
  @Mock private Clock clock;
  @Mock private Device device;

  private final Log log = new Log(new Timing());
  private final Map<String, String> deviceProperties = new HashMap<>();
  private AtomicReference<Instant> currentInstant;
  private UsbReverseTetheringUtil util;

  @Before
  public void setUp() throws Exception {
    currentInstant = new AtomicReference<>(Instant.parse("2026-11-15T00:00:00Z"));
    when(clock.instant()).thenAnswer(inv -> currentInstant.get());
    when(clock.getZone()).thenReturn(ZoneOffset.UTC);
    doAnswer(inv -> {
          Duration sleepDuration = inv.getArgument(0);
          currentInstant.updateAndGet(now -> now.plus(sleepDuration));
          return null;
        })
        .when(sleeper)
        .sleep(any(Duration.class));

    when(device.getDeviceId()).thenReturn(DEVICE_ID);
    when(device.setProperty(anyString(), any()))
        .thenAnswer(inv -> {
          String key = inv.getArgument(0);
          String val = inv.getArgument(1);
          if (val == null) {
            return deviceProperties.remove(key);
          }
          return deviceProperties.put(key, val);
        });
    when(device.getProperty(anyString()))
        .thenAnswer(inv -> deviceProperties.get(inv.getArgument(0)));
    when(device.getBooleanProperty(anyString()))
        .thenAnswer(inv -> Boolean.parseBoolean(deviceProperties.get(inv.getArgument(0))));

    when(netUtil.getLocalHostLocationType()).thenReturn(LocationType.NOT_IN_CHINA);

    util =
        new UsbReverseTetheringUtil(
            adb, systemStateUtil, netUtil, deviceCache, hostDetector, sleeper, clock);
  }

  @Test
  public void isHostSupported_delegatesToHostDetector() {
    when(hostDetector.isHostSupported()).thenReturn(true);
    assertThat(util.isHostSupported()).isTrue();

    when(hostDetector.isHostSupported()).thenReturn(false);
    assertThat(util.isHostSupported()).isFalse();
  }

  @Test
  public void isDeviceSupported_sentinelAndTransportErrors() throws Exception {
    when(adb.runShell(eq(DEVICE_ID), eq(UsbReverseTetheringUtil.CHECK_DEVICE_SUPPORT_CMD), any()))
        .thenReturn("SUPPORTED\n");
    assertThat(util.isDeviceSupported(DEVICE_ID)).isTrue();

    when(adb.runShell(eq(DEVICE_ID), eq(UsbReverseTetheringUtil.CHECK_DEVICE_SUPPORT_CMD), any()))
        .thenReturn("UNSUPPORTED\n");
    assertThat(util.isDeviceSupported(DEVICE_ID)).isFalse();

    when(adb.runShell(eq(DEVICE_ID), eq(UsbReverseTetheringUtil.CHECK_DEVICE_SUPPORT_CMD), any()))
        .thenReturn("");
    MobileHarnessException unexpectedThrown =
        assertThrows(MobileHarnessException.class, () -> util.isDeviceSupported(DEVICE_ID));
    assertThat(unexpectedThrown.getErrorId())
        .isEqualTo(AndroidErrorId.ANDROID_REVERSE_USB_TETHERING_ENABLE_ERROR);

    MobileHarnessException transportCause =
        new MobileHarnessException(
            AndroidErrorId.ANDROID_ADB_SYNC_CMD_EXECUTION_FAILURE, "device offline");
    when(adb.runShell(eq(DEVICE_ID), eq(UsbReverseTetheringUtil.CHECK_DEVICE_SUPPORT_CMD), any()))
        .thenThrow(transportCause);
    MobileHarnessException transportThrown =
        assertThrows(MobileHarnessException.class, () -> util.isDeviceSupported(DEVICE_ID));
    assertThat(transportThrown.getErrorId())
        .isEqualTo(AndroidErrorId.ANDROID_REVERSE_USB_TETHERING_ENABLE_ERROR);
    assertThat(transportThrown).hasCauseThat().isSameInstanceAs(transportCause);
  }

  @Test
  public void enableAndDisableUsbReverseTethering_persistsPollsAndCleansUp() throws Exception {
    // USB disconnect during svc usb command can throw MobileHarnessException; must be tolerated.
    when(adb.runShell(
            eq(DEVICE_ID),
            eq(UsbReverseTetheringUtil.SET_SCREEN_UNLOCKED_USB_FUNCTIONS_RNDIS_CMD),
            any()))
        .thenThrow(
            new MobileHarnessException(
                AndroidErrorId.ANDROID_ADB_SYNC_CMD_EXECUTION_FAILURE, "protocol fault"));
    when(adb.runShell(eq(DEVICE_ID), eq(UsbReverseTetheringUtil.GET_USB_FUNCTIONS_CMD), any()))
        .thenReturn("rndis\n");
    when(adb.runShell(eq(DEVICE_ID), eq(UsbReverseTetheringUtil.LIST_IPV4_INTERFACES_CMD), any()))
        .thenReturn(USB0_ADDR_OUTPUT);
    when(adb.runShell(eq(DEVICE_ID), eq(PING_GOOGLE_OVER_USB0_CMD), any()))
        .thenReturn(PING_FAIL_OUTPUT, PING_FAIL_OUTPUT, PING_SUCCESS_OUTPUT);
    when(adb.runShell(eq(DEVICE_ID), eq(UsbReverseTetheringUtil.DUMPSYS_USB_CMD), any()))
        .thenReturn(CLEAN_DUMPSYS_USB);

    util.enableUsbReverseTethering(
        device,
        /* persistAcrossReboot= */ true,
        Duration.ofSeconds(30),
        /* customCheckHost= */ null,
        log);

    assertThat(util.isMarkedEnabled(device)).isTrue();
    assertThat(device.getBooleanProperty(UsbReverseTetheringUtil.PROPERTY_PERSIST_ACROSS_REBOOT))
        .isTrue();
    ArgumentCaptor<Duration> cacheDurationCaptor = ArgumentCaptor.forClass(Duration.class);
    InOrder inOrder = inOrder(deviceCache, adb, systemStateUtil, sleeper);
    inOrder.verify(deviceCache).cache(eq(DEVICE_ID), anyString(), cacheDurationCaptor.capture());
    assertThat(cacheDurationCaptor.getValue()).isAtLeast(Duration.ofMinutes(10));
    inOrder
        .verify(adb)
        .runShell(
            eq(DEVICE_ID),
            eq(UsbReverseTetheringUtil.SET_SCREEN_UNLOCKED_USB_FUNCTIONS_RNDIS_CMD),
            any());
    inOrder
        .verify(systemStateUtil)
        .waitForState(
            DEVICE_ID,
            DeviceConnectionState.DISCONNECT,
            UsbReverseTetheringUtil.USB_DISCONNECT_WAIT_TIMEOUT);
    inOrder
        .verify(systemStateUtil)
        .waitForState(
            DEVICE_ID,
            DeviceConnectionState.DEVICE,
            UsbReverseTetheringUtil.USB_RECONNECT_WAIT_TIMEOUT);
    inOrder
        .verify(systemStateUtil)
        .waitUntilReady(DEVICE_ID, UsbReverseTetheringUtil.USB_RECONNECT_WAIT_TIMEOUT);
    inOrder.verify(deviceCache).invalidateCache(DEVICE_ID);
    inOrder.verify(sleeper, times(2)).sleep(UsbReverseTetheringUtil.CONNECTIVITY_POLL_INTERVAL);
    verify(adb, never())
        .runShell(eq(DEVICE_ID), eq(UsbReverseTetheringUtil.SET_USB_FUNCTIONS_RNDIS_CMD), any());

    // Now disable and verify both persisted screen-unlocked functions and active USB functions are
    // cleared in order.
    util.disableUsbReverseTethering(device, log);

    assertThat(util.isMarkedEnabled(device)).isFalse();
    inOrder
        .verify(adb)
        .runShell(
            eq(DEVICE_ID),
            eq(UsbReverseTetheringUtil.CLEAR_SCREEN_UNLOCKED_USB_FUNCTIONS_CMD),
            any());
    inOrder
        .verify(adb)
        .runShell(eq(DEVICE_ID), eq(UsbReverseTetheringUtil.CLEAR_USB_FUNCTIONS_CMD), any());
  }

  @Test
  public void enableUsbReverseTethering_screenLocked_fallsBackToSetFunctions() throws Exception {
    when(adb.runShell(eq(DEVICE_ID), eq(UsbReverseTetheringUtil.GET_USB_FUNCTIONS_CMD), any()))
        .thenReturn("", "rndis");
    when(adb.runShell(eq(DEVICE_ID), eq(UsbReverseTetheringUtil.LIST_IPV4_INTERFACES_CMD), any()))
        .thenReturn(USB0_ADDR_OUTPUT);
    when(adb.runShell(eq(DEVICE_ID), eq(PING_GOOGLE_OVER_USB0_CMD), any()))
        .thenReturn(PING_SUCCESS_OUTPUT);

    util.enableUsbReverseTethering(
        device,
        /* persistAcrossReboot= */ true,
        Duration.ofSeconds(10),
        /* customCheckHost= */ null,
        log);

    verify(adb)
        .runShell(
            eq(DEVICE_ID),
            eq(UsbReverseTetheringUtil.SET_SCREEN_UNLOCKED_USB_FUNCTIONS_RNDIS_CMD),
            any());
    verify(adb)
        .runShell(eq(DEVICE_ID), eq(UsbReverseTetheringUtil.SET_USB_FUNCTIONS_RNDIS_CMD), any());
  }

  @Test
  public void enableUsbReverseTethering_fastReconnect_cachesAndToleratesDisconnectTimeout()
      throws Exception {
    doThrow(
            new MobileHarnessException(
                AndroidErrorId.ANDROID_SYSTEM_STATE_WAIT_FOR_STATE_ERROR, "timeout"))
        .when(systemStateUtil)
        .waitForState(
            DEVICE_ID,
            DeviceConnectionState.DISCONNECT,
            UsbReverseTetheringUtil.USB_DISCONNECT_WAIT_TIMEOUT);
    when(adb.runShell(eq(DEVICE_ID), eq(UsbReverseTetheringUtil.GET_USB_FUNCTIONS_CMD), any()))
        .thenReturn("ncm");
    when(adb.runShell(eq(DEVICE_ID), eq(UsbReverseTetheringUtil.LIST_IPV4_INTERFACES_CMD), any()))
        .thenReturn(USB0_ADDR_OUTPUT);
    when(adb.runShell(eq(DEVICE_ID), eq("ping -I usb0 -c 1 -w 6 8.8.8.8"), any()))
        .thenReturn(PING_SUCCESS_OUTPUT);

    util.enableUsbReverseTethering(
        device,
        /* persistAcrossReboot= */ false,
        Duration.ofSeconds(10),
        /* customCheckHost= */ "8.8.8.8",
        log);

    ArgumentCaptor<Duration> cacheDurationCaptor = ArgumentCaptor.forClass(Duration.class);
    verify(deviceCache).cache(eq(DEVICE_ID), anyString(), cacheDurationCaptor.capture());
    assertThat(cacheDurationCaptor.getValue()).isAtLeast(Duration.ofMinutes(7));
    verify(deviceCache).invalidateCache(DEVICE_ID);
    verify(adb)
        .runShell(eq(DEVICE_ID), eq(UsbReverseTetheringUtil.SET_USB_FUNCTIONS_RNDIS_CMD), any());
    verify(systemStateUtil)
        .waitForState(
            DEVICE_ID,
            DeviceConnectionState.DEVICE,
            UsbReverseTetheringUtil.USB_RECONNECT_WAIT_TIMEOUT);
  }

  @Test
  public void enableUsbReverseTethering_usbFunctionNotActive_cyclesAndThrowsEnableError()
      throws Exception {
    when(adb.runShell(eq(DEVICE_ID), eq(UsbReverseTetheringUtil.GET_USB_FUNCTIONS_CMD), any()))
        .thenReturn("adb");

    MobileHarnessException thrown =
        assertThrows(
            MobileHarnessException.class,
            () ->
                util.enableUsbReverseTethering(
                    device,
                    /* persistAcrossReboot= */ false,
                    Duration.ofSeconds(4),
                    /* customCheckHost= */ null,
                    log));

    assertThat(thrown.getErrorId())
        .isEqualTo(AndroidErrorId.ANDROID_REVERSE_USB_TETHERING_ENABLE_ERROR);
    verify(adb, times(UsbReverseTetheringUtil.MAX_ENABLE_ATTEMPTS))
        .runShell(eq(DEVICE_ID), eq(UsbReverseTetheringUtil.SET_USB_FUNCTIONS_RNDIS_CMD), any());
    verify(adb, times(UsbReverseTetheringUtil.MAX_ENABLE_ATTEMPTS - 1))
        .runShell(eq(DEVICE_ID), eq(UsbReverseTetheringUtil.CLEAR_USB_FUNCTIONS_CMD), any());
    verify(adb, never())
        .runShell(eq(DEVICE_ID), eq(UsbReverseTetheringUtil.LIST_IPV4_INTERFACES_CMD), any());
  }

  @Test
  public void enableUsbReverseTethering_onlyWifiInterfacePresent_neverPingsAndRetries()
      throws Exception {
    when(adb.runShell(eq(DEVICE_ID), eq(UsbReverseTetheringUtil.GET_USB_FUNCTIONS_CMD), any()))
        .thenReturn("rndis");
    when(adb.runShell(eq(DEVICE_ID), eq(UsbReverseTetheringUtil.LIST_IPV4_INTERFACES_CMD), any()))
        .thenReturn(
            """
            1: lo    inet 127.0.0.1/8 scope host lo
            12: wlan0    inet 10.0.0.5/24 brd 10.0.0.255 scope global wlan0
            """);

    MobileHarnessException thrown =
        assertThrows(
            MobileHarnessException.class,
            () ->
                util.enableUsbReverseTethering(
                    device,
                    /* persistAcrossReboot= */ false,
                    Duration.ofSeconds(2),
                    /* customCheckHost= */ null,
                    log));

    assertThat(thrown.getErrorId())
        .isEqualTo(AndroidErrorId.ANDROID_REVERSE_USB_TETHERING_CONNECTIVITY_VERIFICATION_FAILED);
    verify(adb, never()).runShell(eq(DEVICE_ID), eq(PING_GOOGLE_OVER_USB0_CMD), any());
  }

  @Test
  public void enableUsbReverseTethering_invalidCheckHost_preservesPriorEnabledState() {
    deviceProperties.put(UsbReverseTetheringUtil.PROPERTY_ENABLED, "true");

    MobileHarnessException thrown =
        assertThrows(
            MobileHarnessException.class,
            () ->
                util.enableUsbReverseTethering(
                    device,
                    /* persistAcrossReboot= */ true,
                    Duration.ofSeconds(10),
                    /* customCheckHost= */ "bad host;rm",
                    log));

    assertThat(thrown.getErrorId())
        .isEqualTo(AndroidErrorId.ANDROID_REVERSE_USB_TETHERING_ENABLE_ERROR);
    assertThat(util.isMarkedEnabled(device)).isTrue();
  }

  @Test
  public void enableUsbReverseTethering_connectivityTimeoutOnFirstAttempt_cyclesAndRecovers()
      throws Exception {
    when(adb.runShell(eq(DEVICE_ID), eq(UsbReverseTetheringUtil.GET_USB_FUNCTIONS_CMD), any()))
        .thenReturn("rndis");
    when(adb.runShell(eq(DEVICE_ID), eq(UsbReverseTetheringUtil.LIST_IPV4_INTERFACES_CMD), any()))
        .thenReturn(USB0_ADDR_OUTPUT);
    // Attempt 1 fails its poll (timeout=2s -> 1 ping); attempt 2 succeeds after USB cycle.
    when(adb.runShell(eq(DEVICE_ID), eq(PING_GOOGLE_OVER_USB0_CMD), any()))
        .thenReturn(PING_FAIL_OUTPUT, PING_SUCCESS_OUTPUT);

    util.enableUsbReverseTethering(
        device,
        /* persistAcrossReboot= */ true,
        Duration.ofSeconds(2),
        /* customCheckHost= */ null,
        log);

    assertThat(util.isMarkedEnabled(device)).isTrue();
    InOrder inOrder = inOrder(adb);
    inOrder
        .verify(adb)
        .runShell(
            eq(DEVICE_ID),
            eq(UsbReverseTetheringUtil.SET_SCREEN_UNLOCKED_USB_FUNCTIONS_RNDIS_CMD),
            any());
    inOrder
        .verify(adb)
        .runShell(
            eq(DEVICE_ID),
            eq(UsbReverseTetheringUtil.CLEAR_SCREEN_UNLOCKED_USB_FUNCTIONS_CMD),
            any());
    inOrder
        .verify(adb)
        .runShell(eq(DEVICE_ID), eq(UsbReverseTetheringUtil.CLEAR_USB_FUNCTIONS_CMD), any());
    inOrder
        .verify(adb)
        .runShell(
            eq(DEVICE_ID),
            eq(UsbReverseTetheringUtil.SET_SCREEN_UNLOCKED_USB_FUNCTIONS_RNDIS_CMD),
            any());
  }

  @Test
  public void enableUsbReverseTethering_connectivityTimeoutAllAttempts_throwsAndKeepsMarked()
      throws Exception {
    when(adb.runShell(eq(DEVICE_ID), eq(UsbReverseTetheringUtil.GET_USB_FUNCTIONS_CMD), any()))
        .thenReturn("rndis");
    when(adb.runShell(eq(DEVICE_ID), eq(UsbReverseTetheringUtil.LIST_IPV4_INTERFACES_CMD), any()))
        .thenReturn(USB0_ADDR_OUTPUT);
    when(adb.runShell(eq(DEVICE_ID), eq(PING_GOOGLE_OVER_USB0_CMD), any()))
        .thenReturn(PING_FAIL_OUTPUT);

    MobileHarnessException thrown =
        assertThrows(
            MobileHarnessException.class,
            () ->
                util.enableUsbReverseTethering(
                    device,
                    /* persistAcrossReboot= */ true,
                    Duration.ofSeconds(4),
                    /* customCheckHost= */ null,
                    log));

    assertThat(thrown.getErrorId())
        .isEqualTo(AndroidErrorId.ANDROID_REVERSE_USB_TETHERING_CONNECTIVITY_VERIFICATION_FAILED);
    verify(adb, times(UsbReverseTetheringUtil.MAX_ENABLE_ATTEMPTS))
        .runShell(
            eq(DEVICE_ID),
            eq(UsbReverseTetheringUtil.SET_SCREEN_UNLOCKED_USB_FUNCTIONS_RNDIS_CMD),
            any());
    verify(adb, times(UsbReverseTetheringUtil.MAX_ENABLE_ATTEMPTS - 1))
        .runShell(eq(DEVICE_ID), eq(UsbReverseTetheringUtil.CLEAR_USB_FUNCTIONS_CMD), any());
    // USB functions were already mutated, so enabled state must remain marked for postRunTest.
    assertThat(util.isMarkedEnabled(device)).isTrue();
  }

  @Test
  public void disableUsbReverseTethering_failure_keepsMarkedEnabled() throws Exception {
    when(adb.runShell(eq(DEVICE_ID), eq(UsbReverseTetheringUtil.GET_USB_FUNCTIONS_CMD), any()))
        .thenReturn("rndis");
    when(adb.runShell(eq(DEVICE_ID), eq(UsbReverseTetheringUtil.LIST_IPV4_INTERFACES_CMD), any()))
        .thenReturn(USB0_ADDR_OUTPUT);
    when(adb.runShell(eq(DEVICE_ID), eq(PING_GOOGLE_OVER_USB0_CMD), any()))
        .thenReturn(PING_SUCCESS_OUTPUT);
    util.enableUsbReverseTethering(
        device,
        /* persistAcrossReboot= */ true,
        Duration.ofSeconds(10),
        /* customCheckHost= */ null,
        log);

    doThrow(
            new MobileHarnessException(
                AndroidErrorId.ANDROID_SYSTEM_STATE_WAIT_FOR_STATE_ERROR, "device offline"))
        .when(systemStateUtil)
        .waitForState(
            DEVICE_ID,
            DeviceConnectionState.DEVICE,
            UsbReverseTetheringUtil.USB_RECONNECT_WAIT_TIMEOUT);

    assertThrows(MobileHarnessException.class, () -> util.disableUsbReverseTethering(device, log));
    assertThat(util.isMarkedEnabled(device)).isTrue();
  }

  @Test
  public void restoreAfterRebootIfEnabled_osAlreadyAppliedRndis_skipsSetFunctions()
      throws Exception {
    when(adb.runShell(eq(DEVICE_ID), eq(UsbReverseTetheringUtil.GET_USB_FUNCTIONS_CMD), any()))
        .thenReturn("rndis");
    when(adb.runShell(eq(DEVICE_ID), eq(UsbReverseTetheringUtil.LIST_IPV4_INTERFACES_CMD), any()))
        .thenReturn(USB0_ADDR_OUTPUT);
    when(adb.runShell(eq(DEVICE_ID), eq(PING_GOOGLE_OVER_USB0_CMD), any()))
        .thenReturn(PING_SUCCESS_OUTPUT);

    util.enableUsbReverseTethering(
        device,
        /* persistAcrossReboot= */ true,
        Duration.ofSeconds(10),
        /* customCheckHost= */ null,
        log);

    util.restoreAfterRebootIfEnabled(device, log);

    verify(adb, never())
        .runShell(eq(DEVICE_ID), eq(UsbReverseTetheringUtil.SET_USB_FUNCTIONS_RNDIS_CMD), any());
    verify(adb, times(2)).runShell(eq(DEVICE_ID), eq(PING_GOOGLE_OVER_USB0_CMD), any());
  }

  @Test
  public void restoreAfterRebootIfEnabled_rndisNotActive_reAppliesSetFunctions() throws Exception {
    when(adb.runShell(eq(DEVICE_ID), eq(UsbReverseTetheringUtil.GET_USB_FUNCTIONS_CMD), any()))
        .thenReturn("rndis", "", "rndis");
    when(adb.runShell(eq(DEVICE_ID), eq(UsbReverseTetheringUtil.LIST_IPV4_INTERFACES_CMD), any()))
        .thenReturn(USB0_ADDR_OUTPUT);
    when(adb.runShell(eq(DEVICE_ID), eq(PING_GOOGLE_OVER_USB0_CMD), any()))
        .thenReturn(PING_SUCCESS_OUTPUT);

    util.enableUsbReverseTethering(
        device,
        /* persistAcrossReboot= */ true,
        Duration.ofSeconds(10),
        /* customCheckHost= */ null,
        log);

    util.restoreAfterRebootIfEnabled(device, log);

    verify(adb, times(2))
        .runShell(
            eq(DEVICE_ID),
            eq(UsbReverseTetheringUtil.SET_SCREEN_UNLOCKED_USB_FUNCTIONS_RNDIS_CMD),
            any());
  }

  @Test
  public void restoreAfterRebootIfEnabled_rndisActiveButStalled_cyclesAndRecovers()
      throws Exception {
    when(adb.runShell(eq(DEVICE_ID), eq(UsbReverseTetheringUtil.GET_USB_FUNCTIONS_CMD), any()))
        .thenReturn("rndis");
    when(adb.runShell(eq(DEVICE_ID), eq(UsbReverseTetheringUtil.LIST_IPV4_INTERFACES_CMD), any()))
        .thenReturn(USB0_ADDR_OUTPUT);
    // Initial enable succeeds; initial post-reboot poll (timeout=2s -> 1 ping) fails; post-cycle
    // succeeds.
    when(adb.runShell(eq(DEVICE_ID), eq(PING_GOOGLE_OVER_USB0_CMD), any()))
        .thenReturn(PING_SUCCESS_OUTPUT, PING_FAIL_OUTPUT, PING_SUCCESS_OUTPUT);

    util.enableUsbReverseTethering(
        device,
        /* persistAcrossReboot= */ true,
        Duration.ofSeconds(2),
        /* customCheckHost= */ null,
        log);

    util.restoreAfterRebootIfEnabled(device, log);

    assertThat(util.isMarkedEnabled(device)).isTrue();
    verify(adb)
        .runShell(
            eq(DEVICE_ID),
            eq(UsbReverseTetheringUtil.CLEAR_SCREEN_UNLOCKED_USB_FUNCTIONS_CMD),
            any());
    verify(adb).runShell(eq(DEVICE_ID), eq(UsbReverseTetheringUtil.CLEAR_USB_FUNCTIONS_CMD), any());
    verify(adb, times(2))
        .runShell(
            eq(DEVICE_ID),
            eq(UsbReverseTetheringUtil.SET_SCREEN_UNLOCKED_USB_FUNCTIONS_RNDIS_CMD),
            any());
  }

  @Test
  public void restoreAfterRebootIfEnabled_persistFalse_clearsStateWhenClean() throws Exception {
    deviceProperties.put(UsbReverseTetheringUtil.PROPERTY_ENABLED, "true");
    deviceProperties.put(UsbReverseTetheringUtil.PROPERTY_PERSIST_ACROSS_REBOOT, "false");
    when(adb.runShell(eq(DEVICE_ID), eq(UsbReverseTetheringUtil.DUMPSYS_USB_CMD), any()))
        .thenReturn(CLEAN_DUMPSYS_USB);

    util.restoreAfterRebootIfEnabled(device, log);

    assertThat(util.isMarkedEnabled(device)).isFalse();
    verify(adb, never())
        .runShell(eq(DEVICE_ID), eq(UsbReverseTetheringUtil.SET_USB_FUNCTIONS_RNDIS_CMD), any());
  }

  @Test
  public void restoreAfterRebootIfEnabled_persistFalse_keepsMarkedWhenDumpsysUnrecognized()
      throws Exception {
    deviceProperties.put(UsbReverseTetheringUtil.PROPERTY_ENABLED, "true");
    deviceProperties.put(UsbReverseTetheringUtil.PROPERTY_PERSIST_ACROSS_REBOOT, "false");
    when(adb.runShell(eq(DEVICE_ID), eq(UsbReverseTetheringUtil.DUMPSYS_USB_CMD), any()))
        .thenReturn("Can't find service: usb");

    util.restoreAfterRebootIfEnabled(device, log);

    assertThat(util.isMarkedEnabled(device)).isTrue();
  }

  @Test
  public void restoreAfterRebootIfEnabled_connectivityFails_throwsAndKeepsMarked()
      throws Exception {
    when(adb.runShell(eq(DEVICE_ID), eq(UsbReverseTetheringUtil.GET_USB_FUNCTIONS_CMD), any()))
        .thenReturn("rndis");
    when(adb.runShell(eq(DEVICE_ID), eq(UsbReverseTetheringUtil.LIST_IPV4_INTERFACES_CMD), any()))
        .thenReturn(USB0_ADDR_OUTPUT);
    when(adb.runShell(eq(DEVICE_ID), eq(PING_GOOGLE_OVER_USB0_CMD), any()))
        .thenReturn(PING_SUCCESS_OUTPUT, PING_FAIL_OUTPUT);

    util.enableUsbReverseTethering(
        device,
        /* persistAcrossReboot= */ true,
        Duration.ofSeconds(2),
        /* customCheckHost= */ null,
        log);

    MobileHarnessException thrown =
        assertThrows(
            MobileHarnessException.class, () -> util.restoreAfterRebootIfEnabled(device, log));

    assertThat(thrown.getErrorId())
        .isEqualTo(AndroidErrorId.ANDROID_REVERSE_USB_TETHERING_POST_REBOOT_RESTORE_FAILED);
    assertThat(util.isMarkedEnabled(device)).isTrue();
  }

  @Test
  public void reestablishAfterAdbRestartIfEnabled_notEnabled_noOp() throws Exception {
    util.reestablishAfterAdbRestartIfEnabled(device, log);

    verify(adb, never()).runShell(anyString(), anyString(), any());
  }

  @Test
  public void reestablishAfterAdbRestartIfEnabled_recoversAutomatically_skipsUsbCycle()
      throws Exception {
    when(adb.runShell(eq(DEVICE_ID), eq(UsbReverseTetheringUtil.GET_USB_FUNCTIONS_CMD), any()))
        .thenReturn("rndis");
    when(adb.runShell(eq(DEVICE_ID), eq(UsbReverseTetheringUtil.LIST_IPV4_INTERFACES_CMD), any()))
        .thenReturn(USB0_ADDR_OUTPUT);
    when(adb.runShell(eq(DEVICE_ID), eq(PING_GOOGLE_OVER_USB0_CMD), any()))
        .thenReturn(PING_SUCCESS_OUTPUT);
    util.enableUsbReverseTethering(
        device,
        /* persistAcrossReboot= */ false,
        Duration.ofSeconds(2),
        /* customCheckHost= */ null,
        log);

    util.reestablishAfterAdbRestartIfEnabled(device, log);

    verify(adb, never())
        .runShell(eq(DEVICE_ID), eq(UsbReverseTetheringUtil.CLEAR_USB_FUNCTIONS_CMD), any());
    verify(adb, times(1))
        .runShell(eq(DEVICE_ID), eq(UsbReverseTetheringUtil.SET_USB_FUNCTIONS_RNDIS_CMD), any());
  }

  @Test
  public void reestablishAfterAdbRestartIfEnabled_stalledAfterRestart_cyclesAndRecovers()
      throws Exception {
    when(adb.runShell(eq(DEVICE_ID), eq(UsbReverseTetheringUtil.GET_USB_FUNCTIONS_CMD), any()))
        .thenReturn("rndis");
    when(adb.runShell(eq(DEVICE_ID), eq(UsbReverseTetheringUtil.LIST_IPV4_INTERFACES_CMD), any()))
        .thenReturn(USB0_ADDR_OUTPUT);
    // Initial enable passes; automatic post-restart poll (timeout=2s -> 1 ping) fails; post-cycle
    // passes.
    when(adb.runShell(eq(DEVICE_ID), eq(PING_GOOGLE_OVER_USB0_CMD), any()))
        .thenReturn(PING_SUCCESS_OUTPUT, PING_FAIL_OUTPUT, PING_SUCCESS_OUTPUT);
    util.enableUsbReverseTethering(
        device,
        /* persistAcrossReboot= */ false,
        Duration.ofSeconds(2),
        /* customCheckHost= */ null,
        log);

    util.reestablishAfterAdbRestartIfEnabled(device, log);

    assertThat(util.isMarkedEnabled(device)).isTrue();
    verify(adb).runShell(eq(DEVICE_ID), eq(UsbReverseTetheringUtil.CLEAR_USB_FUNCTIONS_CMD), any());
    verify(adb, times(2))
        .runShell(eq(DEVICE_ID), eq(UsbReverseTetheringUtil.SET_USB_FUNCTIONS_RNDIS_CMD), any());
    verify(adb, never())
        .runShell(
            eq(DEVICE_ID),
            eq(UsbReverseTetheringUtil.SET_SCREEN_UNLOCKED_USB_FUNCTIONS_RNDIS_CMD),
            any());
  }

  @Test
  public void clearPersistedFunctionsIfSet_unmarkedOnUnsupportedHost_skipsDumpsysScan()
      throws Exception {
    when(hostDetector.isHostSupported()).thenReturn(false);

    util.clearPersistedFunctionsIfSet(device);

    verify(adb, never()).runShell(anyString(), anyString(), any());
  }

  @Test
  public void clearPersistedFunctionsIfSet_ignoresNonTetheringDumpsys_disablesWhenPersisted()
      throws Exception {
    when(hostDetector.isHostSupported()).thenReturn(true);
    // Clean device or non-tethering default (MTP / 0x4) must not trigger USB reset.
    when(adb.runShell(eq(DEVICE_ID), eq(UsbReverseTetheringUtil.DUMPSYS_USB_CMD), any()))
        .thenReturn(
            """
            USB Manager State:
              device_manager={
                handler={
                  current_functions=ADB
                  screen_unlocked_functions=MTP
                }
              }
              port_manager={
              }
            """);

    util.clearPersistedFunctionsIfSet(device);

    verify(adb, never())
        .runShell(
            eq(DEVICE_ID),
            eq(UsbReverseTetheringUtil.CLEAR_SCREEN_UNLOCKED_USB_FUNCTIONS_CMD),
            any());
    verify(adb, never())
        .runShell(eq(DEVICE_ID), eq(UsbReverseTetheringUtil.CLEAR_USB_FUNCTIONS_CMD), any());

    // Persisted RNDIS, NCM (0x400), numeric RNDIS (0x20), and combined bitmasks (0x401) must match;
    // non-tethering bitmasks (0x4, 0x0) must not match.
    assertThat(
            UsbReverseTetheringUtil.hasTetheringUsbFunctionInDump(
                """
                    handler={
                      screen_unlocked_functions=0x400
                    }
                """))
        .isTrue();
    assertThat(
            UsbReverseTetheringUtil.hasTetheringUsbFunctionInDump(
                """
                    handler={
                      current_functions=0x20
                    }
                """))
        .isTrue();
    assertThat(
            UsbReverseTetheringUtil.hasTetheringUsbFunctionInDump(
                """
                    handler={
                      screen_unlocked_functions=0x401
                    }
                """))
        .isTrue();
    assertThat(
            UsbReverseTetheringUtil.hasTetheringUsbFunctionInDump(
                """
                    handler={
                      current_functions=0x4
                      screen_unlocked_functions=0x0
                    }
                """))
        .isFalse();
    assertThat(
            UsbReverseTetheringUtil.hasTetheringUsbFunctionInDump(
                """
                    handler={
                      current_functions=RNDIS
                      screen_unlocked_functions=NONE
                    }
                """))
        .isTrue();
    // DualDumpOutputStream multi-line bracketed arrays for repeated functions must also match.
    assertThat(
            UsbReverseTetheringUtil.hasTetheringUsbFunctionInDump(
                """
                    handler={
                      current_functions=[
                        RNDIS
                        ADB
                      ]
                      screen_unlocked_functions=[
                        NONE
                      ]
                    }
                """))
        .isTrue();
    assertThat(
            UsbReverseTetheringUtil.hasTetheringUsbFunctionInDump(
                """
                    handler={
                      current_functions=[
                        ADB
                        MTP
                      ]
                      screen_unlocked_functions=[
                        0x400
                      ]
                    }
                """))
        .isTrue();
    assertThat(
            UsbReverseTetheringUtil.hasTetheringUsbFunctionInDump(
                """
                    handler={
                      current_functions=[
                        ADB
                        MTP
                      ]
                    }
                """))
        .isFalse();
    when(adb.runShell(eq(DEVICE_ID), eq(UsbReverseTetheringUtil.DUMPSYS_USB_CMD), any()))
        .thenReturn(
            """
            USB Manager State:
              device_manager={
                handler={
                  current_functions=RNDIS
                  screen_unlocked_functions=RNDIS
                }
              }
            """,
            CLEAN_DUMPSYS_USB);

    util.clearPersistedFunctionsIfSet(device);

    verify(adb)
        .runShell(
            eq(DEVICE_ID),
            eq(UsbReverseTetheringUtil.CLEAR_SCREEN_UNLOCKED_USB_FUNCTIONS_CMD),
            any());
    verify(adb).runShell(eq(DEVICE_ID), eq(UsbReverseTetheringUtil.CLEAR_USB_FUNCTIONS_CMD), any());
  }

  @Test
  public void clearPersistedFunctionsIfSet_markedEnabled_disablesWithoutInitialDumpsysCheck()
      throws Exception {
    deviceProperties.put(UsbReverseTetheringUtil.PROPERTY_ENABLED, "true");
    when(adb.runShell(eq(DEVICE_ID), eq(UsbReverseTetheringUtil.DUMPSYS_USB_CMD), any()))
        .thenReturn(CLEAN_DUMPSYS_USB);

    util.clearPersistedFunctionsIfSet(device);

    assertThat(util.isMarkedEnabled(device)).isFalse();
    // DUMPSYS_USB_CMD is called once post-reset to verify tethering functions were cleared, not
    // before invoking disableUsbReverseTethering.
    verify(adb, times(1))
        .runShell(eq(DEVICE_ID), eq(UsbReverseTetheringUtil.DUMPSYS_USB_CMD), any());
    verify(adb)
        .runShell(
            eq(DEVICE_ID),
            eq(UsbReverseTetheringUtil.CLEAR_SCREEN_UNLOCKED_USB_FUNCTIONS_CMD),
            any());
    verify(adb).runShell(eq(DEVICE_ID), eq(UsbReverseTetheringUtil.CLEAR_USB_FUNCTIONS_CMD), any());
  }

  @Test
  public void disableUsbReverseTethering_unrecognizedDumpsysOutput_throwsAndKeepsMarked(
      @TestParameter({"", "Can't find service: usb"}) String badOutput) throws Exception {
    deviceProperties.put(UsbReverseTetheringUtil.PROPERTY_ENABLED, "true");
    when(adb.runShell(eq(DEVICE_ID), eq(UsbReverseTetheringUtil.DUMPSYS_USB_CMD), any()))
        .thenReturn(badOutput);

    MobileHarnessException thrown =
        assertThrows(
            MobileHarnessException.class, () -> util.disableUsbReverseTethering(device, log));

    assertThat(thrown.getErrorId())
        .isEqualTo(AndroidErrorId.ANDROID_REVERSE_USB_TETHERING_DISABLE_ERROR);
    assertThat(util.isMarkedEnabled(device)).isTrue();
  }

  @Test
  public void disableUsbReverseTethering_functionsRemainActiveAfterReset_throwsAndKeepsMarked()
      throws Exception {
    deviceProperties.put(UsbReverseTetheringUtil.PROPERTY_ENABLED, "true");
    when(adb.runShell(eq(DEVICE_ID), eq(UsbReverseTetheringUtil.DUMPSYS_USB_CMD), any()))
        .thenReturn(
            """
            USB Manager State:
              device_manager={
                handler={
                  current_functions=RNDIS
                  screen_unlocked_functions=NONE
                }
              }
            """);

    MobileHarnessException thrown =
        assertThrows(
            MobileHarnessException.class, () -> util.disableUsbReverseTethering(device, log));

    assertThat(thrown.getErrorId())
        .isEqualTo(AndroidErrorId.ANDROID_REVERSE_USB_TETHERING_DISABLE_ERROR);
    assertThat(util.isMarkedEnabled(device)).isTrue();
  }

  @Test
  public void enableUsbReverseTethering_overTcpDevice_throws() throws Exception {
    when(device.getDeviceId()).thenReturn("192.168.1.2:5555");

    MobileHarnessException thrown =
        assertThrows(
            MobileHarnessException.class,
            () ->
                util.enableUsbReverseTethering(
                    device,
                    /* persistAcrossReboot= */ true,
                    Duration.ofSeconds(10),
                    /* customCheckHost= */ null,
                    log));

    assertThat(thrown.getErrorId())
        .isEqualTo(AndroidErrorId.ANDROID_REVERSE_USB_TETHERING_OVER_TCP_NOT_SUPPORTED);
    verify(adb, never()).runShell(anyString(), anyString(), any());
  }

  @Test
  public void disableUsbReverseTethering_overTcpDevice_throws() throws Exception {
    when(device.getDeviceId()).thenReturn("192.168.1.2:5555");

    MobileHarnessException thrown =
        assertThrows(
            MobileHarnessException.class, () -> util.disableUsbReverseTethering(device, log));

    assertThat(thrown.getErrorId())
        .isEqualTo(AndroidErrorId.ANDROID_REVERSE_USB_TETHERING_OVER_TCP_NOT_SUPPORTED);
    verify(adb, never()).runShell(anyString(), anyString(), any());
  }

  @Test
  public void clearPersistedFunctionsIfSet_overTcpDevice_noOp() throws Exception {
    when(device.getDeviceId()).thenReturn("192.168.1.2:5555");

    util.clearPersistedFunctionsIfSet(device);

    verify(adb, never()).runShell(anyString(), anyString(), any());
    verify(device, never()).setProperty(anyString(), any());
  }

  @Test
  public void parseUsbIpv4Interface_matchesUsbNcmRndisOnly() {
    assertThat(UsbReverseTetheringUtil.parseUsbIpv4Interface(USB0_ADDR_OUTPUT)).hasValue("usb0");
    assertThat(
            UsbReverseTetheringUtil.parseUsbIpv4Interface(
                "21: ncm0    inet 192.168.97.5/24 scope global ncm0"))
        .hasValue("ncm0");
    assertThat(
            UsbReverseTetheringUtil.parseUsbIpv4Interface(
                "22: rndis0    inet 192.168.97.6/24 scope global rndis0"))
        .hasValue("rndis0");
    assertThat(
            UsbReverseTetheringUtil.parseUsbIpv4Interface(
                "12: wlan0    inet 10.0.0.5/24 scope global wlan0"))
        .isEmpty();
  }

  @Test
  public void isValidCheckHost_validHost_returnsTrue(
      @TestParameter({"connectivitycheck.gstatic.com", "a"}) String validHost) {
    boolean isValid = UsbReverseTetheringUtil.isValidCheckHost(validHost);

    assertThat(isValid).isTrue();
  }

  @Test
  public void isValidCheckHost_invalidHost_returnsFalse(
      @TestParameter({"-f", "-", "example.com-", ".example.com", "example.com.", "", "null"})
          String invalidHost) {
    boolean isValid = UsbReverseTetheringUtil.isValidCheckHost(invalidHost);

    assertThat(isValid).isFalse();
  }
}
