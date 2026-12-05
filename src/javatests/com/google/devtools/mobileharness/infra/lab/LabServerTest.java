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

package com.google.devtools.mobileharness.infra.lab;

import static com.google.common.truth.Truth.assertThat;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.google.devtools.mobileharness.api.model.proto.Lab.HostProperties;
import com.google.devtools.mobileharness.api.model.proto.Lab.HostProperty;
import com.google.devtools.mobileharness.infra.lab.controller.LabDimensionManager;
import com.google.devtools.mobileharness.shared.util.network.UsbReverseTetheringHostDetector;
import com.google.devtools.mobileharness.shared.util.system.SystemUtil;
import com.google.wireless.qa.mobileharness.shared.constant.Dimension.Name;
import com.google.wireless.qa.mobileharness.shared.constant.Dimension.Value;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.JUnit4;
import org.mockito.Mock;
import org.mockito.junit.MockitoJUnit;
import org.mockito.junit.MockitoRule;

/** Unit tests for {@link LabServer} host capability initialization. */
@RunWith(JUnit4.class)
public final class LabServerTest {

  @Rule public final MockitoRule mocks = MockitoJUnit.rule();

  @Mock private SystemUtil systemUtil;
  @Mock private UsbReverseTetheringHostDetector usbReverseTetheringHostDetector;

  private final LabDimensionManager labDimensionManager = LabDimensionManager.getInstance();

  @Before
  public void setUp() {
    labDimensionManager.getSupportedLocalDimensions().remove(Name.USB_REVERSE_TETHERING);
  }

  @After
  public void tearDown() {
    labDimensionManager.getSupportedLocalDimensions().remove(Name.USB_REVERSE_TETHERING);
  }

  @Test
  public void initUsbReverseTethering_linuxSupported_addsDimensionAndHostProperty() {
    when(systemUtil.isOnLinux()).thenReturn(true);
    when(usbReverseTetheringHostDetector.isHostSupported()).thenReturn(true);
    HostProperties.Builder hostProperties = HostProperties.newBuilder();

    LabServer.initUsbReverseTetheringHostDimensionAndProperty(
        systemUtil, usbReverseTetheringHostDetector, labDimensionManager, hostProperties);

    assertThat(labDimensionManager.getSupportedLocalDimensions().get(Name.USB_REVERSE_TETHERING))
        .containsExactly(Value.TRUE);
    assertThat(hostProperties.getHostPropertyList())
        .containsExactly(
            HostProperty.newBuilder().setKey("usb_reverse_tethering").setValue(Value.TRUE).build());
  }

  @Test
  public void initUsbReverseTethering_linuxUnsupported_omitsDimensionAndHostProperty() {
    when(systemUtil.isOnLinux()).thenReturn(true);
    when(usbReverseTetheringHostDetector.isHostSupported()).thenReturn(false);
    HostProperties.Builder hostProperties = HostProperties.newBuilder();

    LabServer.initUsbReverseTetheringHostDimensionAndProperty(
        systemUtil, usbReverseTetheringHostDetector, labDimensionManager, hostProperties);

    assertThat(labDimensionManager.getSupportedLocalDimensions().get(Name.USB_REVERSE_TETHERING))
        .isEmpty();
    assertThat(hostProperties.getHostPropertyList()).isEmpty();
  }

  @Test
  public void initUsbReverseTethering_nonLinux_skipsProbeAndOmitsDimensionAndHostProperty() {
    when(systemUtil.isOnLinux()).thenReturn(false);
    HostProperties.Builder hostProperties = HostProperties.newBuilder();

    LabServer.initUsbReverseTetheringHostDimensionAndProperty(
        systemUtil, usbReverseTetheringHostDetector, labDimensionManager, hostProperties);

    verify(usbReverseTetheringHostDetector, never()).isHostSupported();
    assertThat(labDimensionManager.getSupportedLocalDimensions().get(Name.USB_REVERSE_TETHERING))
        .isEmpty();
    assertThat(hostProperties.getHostPropertyList()).isEmpty();
  }
}
