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

package com.google.wireless.qa.mobileharness.shared.api.driver;

import static com.google.common.truth.Truth.assertThat;
import static org.junit.Assert.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableSet;
import com.google.devtools.deviceinfra.platform.android.lightning.internal.sdk.adb.Adb;
import com.google.devtools.mobileharness.api.model.error.MobileHarnessException;
import com.google.devtools.mobileharness.api.model.proto.Test.TestResult;
import com.google.devtools.mobileharness.shared.util.command.Command;
import com.google.devtools.mobileharness.shared.util.command.CommandExecutor;
import com.google.devtools.mobileharness.shared.util.command.CommandResult;
import com.google.devtools.mobileharness.shared.util.file.local.LocalFileUtil;
import com.google.devtools.mobileharness.shared.util.system.SystemUtil;
import com.google.wireless.qa.mobileharness.shared.api.device.CompositeDevice;
import com.google.wireless.qa.mobileharness.shared.api.device.Device;
import com.google.wireless.qa.mobileharness.shared.model.job.JobInfo;
import com.google.wireless.qa.mobileharness.shared.model.job.TestInfo;
import com.google.wireless.qa.mobileharness.shared.model.job.TestInfoMocker;
import com.google.wireless.qa.mobileharness.shared.proto.spec.Google3File;
import com.google.wireless.qa.mobileharness.shared.proto.spec.driver.SlateDriverSpec;
import java.nio.file.Path;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.junit.runners.JUnit4;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.MockitoJUnit;
import org.mockito.junit.MockitoRule;

/** Unit tests for {@link SlateDriver}. */
@RunWith(JUnit4.class)
public final class SlateDriverTest {

  private static final String DEVICE_ID = "device_id";
  private static final String SAMPLE_TARGET = "sample_target";
  private static final String SLATE_BINARY_PATH = "slate_binary_path";
  private static final String MH_ADB_PATH = "/path/to/mh/adb";
  private static final String MH_ADB_DIR = "/path/to/mh";
  private static final String SYSTEM_PATH = "/usr/bin:/bin";

  @Rule public final MockitoRule mocks = MockitoJUnit.rule();
  @Rule public final TemporaryFolder tmpFolder = new TemporaryFolder();

  @Mock private Device device;
  @Mock private CompositeDevice compositeDevice;
  @Mock private Device subDevice1;
  @Mock private Device subDevice2;
  @Mock private CommandExecutor cmdExecutor;
  @Mock private LocalFileUtil localFileUtil;
  @Mock private SystemUtil systemUtil;
  @Mock private Adb adb;
  @Mock private CommandResult cmdResult;
  @Mock private JobInfo jobInfo;

  private SlateDriver slateDriver;
  private TestInfo testInfo;
  private SlateDriverSpec spec;

  @Before
  public void setUp() throws Exception {
    testInfo = TestInfoMocker.mockTestInfo();
    when(testInfo.jobInfo()).thenReturn(jobInfo);
    when(testInfo.getGenFileDir())
        .thenReturn(tmpFolder.newFolder("gen_file_dir").getAbsolutePath());
    when(testInfo.getTmpFileDir())
        .thenReturn(tmpFolder.newFolder("tmp_file_dir").getAbsolutePath());

    when(device.getDeviceId()).thenReturn(DEVICE_ID);

    when(cmdResult.exitCode()).thenReturn(0);
    when(cmdExecutor.exec(any(Command.class))).thenReturn(cmdResult);

    when(systemUtil.getEnv("PATH")).thenReturn(SYSTEM_PATH);
    when(adb.getAdbPath()).thenReturn(MH_ADB_PATH);

    spec =
        SlateDriverSpec.newBuilder()
            .addTarget(SAMPLE_TARGET)
            .setSlateBinary(Google3File.newBuilder().addOutput(SLATE_BINARY_PATH))
            .build();
    when(jobInfo.combinedSpec(any())).thenReturn(spec);

    slateDriver = new SlateDriver(device, testInfo, cmdExecutor, localFileUtil, systemUtil, adb);
  }

  @Test
  public void run_setsResultToPass() throws Exception {
    // Act
    slateDriver.run(testInfo);

    // Assert
    assertThat(testInfo.resultWithCause().get().type()).isEqualTo(TestResult.PASS);
  }

  @Test
  public void run_executesCorrectCommand() throws Exception {
    // Act
    slateDriver.run(testInfo);

    // Assert
    ArgumentCaptor<Command> commandCaptor = ArgumentCaptor.forClass(Command.class);
    verify(cmdExecutor).exec(commandCaptor.capture());
    Command command = commandCaptor.getValue();
    assertThat(command.toString()).contains("--target " + SAMPLE_TARGET);
    assertThat(command.toString()).contains("--device " + DEVICE_ID);
    assertThat(command.toString())
        .contains("--output_base_dir " + Path.of(testInfo.getGenFileDir(), "slate_history"));
    assertThat(command.getExtraEnvironment()).containsEntry("PATH", MH_ADB_DIR + ":" + SYSTEM_PATH);
    assertThat(command.getExtraEnvironment())
        .containsEntry("PROTOCOL_BUFFERS_PYTHON_IMPLEMENTATION", "python");
  }

  @Test
  public void run_prependsMhAdbPathToSystemPath() throws Exception {
    // Act
    slateDriver.run(testInfo);

    // Assert
    ArgumentCaptor<Command> commandCaptor = ArgumentCaptor.forClass(Command.class);
    verify(cmdExecutor).exec(commandCaptor.capture());
    Command command = commandCaptor.getValue();
    assertThat(command.getExtraEnvironment()).containsEntry("PATH", MH_ADB_DIR + ":" + SYSTEM_PATH);
  }

  @Test
  public void run_whenAdbPathWithoutParentDir_keepsSystemPath() throws Exception {
    // Arrange
    when(adb.getAdbPath()).thenReturn("adb");

    // Act
    slateDriver.run(testInfo);

    // Assert
    ArgumentCaptor<Command> commandCaptor = ArgumentCaptor.forClass(Command.class);
    verify(cmdExecutor).exec(commandCaptor.capture());
    Command command = commandCaptor.getValue();
    assertThat(command.getExtraEnvironment()).containsEntry("PATH", SYSTEM_PATH);
  }

  @Test
  public void run_whenAdbPathEmpty_keepsSystemPath() throws Exception {
    // Arrange
    when(adb.getAdbPath()).thenReturn("");

    // Act
    slateDriver.run(testInfo);

    // Assert
    ArgumentCaptor<Command> commandCaptor = ArgumentCaptor.forClass(Command.class);
    verify(cmdExecutor).exec(commandCaptor.capture());
    Command command = commandCaptor.getValue();
    assertThat(command.getExtraEnvironment()).containsEntry("PATH", SYSTEM_PATH);
  }

  @Test
  public void run_copiesBinaryToWorkDir() throws Exception {
    // Act
    slateDriver.run(testInfo);

    // Assert
    verify(localFileUtil).copyFileOrDir(eq(SLATE_BINARY_PATH), anyString());
  }

  @Test
  public void run_fail_setsResultToFail() throws Exception {
    // Arrange
    when(cmdResult.exitCode()).thenReturn(1);

    // Act
    slateDriver.run(testInfo);

    // Assert
    assertThat(testInfo.resultWithCause().get().type()).isEqualTo(TestResult.FAIL);
  }

  @Test
  public void run_executesCorrectCommand_multipleTargets() throws Exception {
    // Arrange
    spec =
        SlateDriverSpec.newBuilder()
            .addTarget("target1")
            .addTarget("target2")
            .addTarget("target3")
            .setSlateBinary(Google3File.newBuilder().addOutput(SLATE_BINARY_PATH))
            .build();
    when(jobInfo.combinedSpec(any())).thenReturn(spec);

    // Act
    slateDriver.run(testInfo);

    // Assert
    ArgumentCaptor<Command> commandCaptor = ArgumentCaptor.forClass(Command.class);
    verify(cmdExecutor).exec(commandCaptor.capture());
    Command command = commandCaptor.getValue();
    assertThat(command.toString()).contains("--target target1 target2 target3");
    assertThat(command.toString()).contains("--device " + DEVICE_ID);
  }

  @Test
  public void run_appendsExtraArgs() throws Exception {
    // Arrange
    spec =
        SlateDriverSpec.newBuilder()
            .addTarget(SAMPLE_TARGET)
            .addExtraArgs("--enable_auto_mode")
            .addExtraArgs("--runs")
            .addExtraArgs("2")
            .setSlateBinary(Google3File.newBuilder().addOutput(SLATE_BINARY_PATH))
            .build();
    when(jobInfo.combinedSpec(any())).thenReturn(spec);

    // Act
    slateDriver.run(testInfo);

    // Assert
    ArgumentCaptor<Command> commandCaptor = ArgumentCaptor.forClass(Command.class);
    verify(cmdExecutor).exec(commandCaptor.capture());
    Command command = commandCaptor.getValue();
    assertThat(command.getCommand())
        .containsAtLeast(
            "--output_base_dir",
            Path.of(testInfo.getGenFileDir(), "slate_history").toString(),
            "--enable_auto_mode",
            "--runs",
            "2")
        .inOrder();
  }

  @Test
  public void validateExtraArgs_allowedFlags_returnsArgs() throws Exception {
    assertThat(
            SlateDriver.validateExtraArgs(
                ImmutableList.of(
                    "--enable_auto_mode", "--no-enable_caching", "--runs", "2", "-r=3")))
        .containsExactly("--enable_auto_mode", "--no-enable_caching", "--runs", "2", "-r=3")
        .inOrder();
  }

  @Test
  public void validateExtraArgs_driverSetFlags_throwsException() throws Exception {
    for (String arg :
        ImmutableList.of(
            "--device",
            "--d",
            "--dev",
            "--config",
            "--conf",
            "--output_base_dir",
            "--output",
            "--target",
            "--ta",
            "-t",
            "-tfoo")) {
      assertThrows(
          MobileHarnessException.class,
          () -> SlateDriver.validateExtraArgs(ImmutableList.of(arg, "value")));
    }
  }

  @Test
  public void validateExtraArgs_invalidRunsValue_throwsException() throws Exception {
    assertThrows(
        MobileHarnessException.class,
        () -> SlateDriver.validateExtraArgs(ImmutableList.of("--runs", "abc")));
    assertThrows(
        MobileHarnessException.class,
        () -> SlateDriver.validateExtraArgs(ImmutableList.of("--runs")));
    assertThrows(
        MobileHarnessException.class,
        () -> SlateDriver.validateExtraArgs(ImmutableList.of("--runs=0")));
  }

  @Test
  public void run_disallowedExtraArg_throwsAndDoesNotRunBinary() throws Exception {
    spec =
        SlateDriverSpec.newBuilder()
            .addTarget(SAMPLE_TARGET)
            .addExtraArgs("--dev")
            .addExtraArgs("other_serial")
            .setSlateBinary(Google3File.newBuilder().addOutput(SLATE_BINARY_PATH))
            .build();
    when(jobInfo.combinedSpec(any())).thenReturn(spec);

    assertThrows(MobileHarnessException.class, () -> slateDriver.run(testInfo));
    verify(localFileUtil, never()).prepareDir(anyString());
    verify(localFileUtil, never()).copyFileOrDir(anyString(), anyString());
    verify(cmdExecutor, never()).exec(any(Command.class));
  }

  @Test
  public void run_emptyTargets_throwsException() throws Exception {
    // Arrange
    spec =
        SlateDriverSpec.newBuilder()
            .setSlateBinary(Google3File.newBuilder().addOutput(SLATE_BINARY_PATH))
            .build();
    when(jobInfo.combinedSpec(any())).thenReturn(spec);

    // Act & Assert
    assertThrows(MobileHarnessException.class, () -> slateDriver.run(testInfo));
  }

  @Test
  public void run_executesCorrectCommand_multipleDevices() throws Exception {
    // Arrange
    when(subDevice1.getDeviceId()).thenReturn("sub_device_1");
    when(subDevice2.getDeviceId()).thenReturn("sub_device_2");
    when(compositeDevice.getManagedDevices()).thenReturn(ImmutableSet.of(subDevice1, subDevice2));
    slateDriver =
        new SlateDriver(compositeDevice, testInfo, cmdExecutor, localFileUtil, systemUtil, adb);

    // Act
    slateDriver.run(testInfo);

    // Assert
    ArgumentCaptor<Command> commandCaptor = ArgumentCaptor.forClass(Command.class);
    verify(cmdExecutor).exec(commandCaptor.capture());
    Command command = commandCaptor.getValue();
    assertThat(command.toString()).contains("--device sub_device_1 sub_device_2");
  }
}
