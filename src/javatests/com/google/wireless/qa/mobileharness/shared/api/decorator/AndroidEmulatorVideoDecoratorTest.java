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

package com.google.wireless.qa.mobileharness.shared.api.decorator;

import static com.google.common.truth.Truth.assertThat;
import static org.junit.Assert.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.google.devtools.deviceinfra.platform.android.lightning.internal.sdk.adb.Adb;
import com.google.devtools.mobileharness.api.model.error.AndroidErrorId;
import com.google.devtools.mobileharness.api.model.error.BasicErrorId;
import com.google.devtools.mobileharness.api.model.error.MobileHarnessException;
import com.google.devtools.mobileharness.api.model.job.out.Result;
import com.google.devtools.mobileharness.api.model.job.out.Result.ResultTypeWithCause;
import com.google.devtools.mobileharness.api.model.proto.Test.TestResult;
import com.google.devtools.mobileharness.shared.util.file.local.LocalFileUtil;
import com.google.devtools.mobileharness.shared.util.time.Sleeper;
import com.google.wireless.qa.mobileharness.shared.api.device.Device;
import com.google.wireless.qa.mobileharness.shared.api.driver.Driver;
import com.google.wireless.qa.mobileharness.shared.constant.PropertyName;
import com.google.wireless.qa.mobileharness.shared.model.job.JobInfo;
import com.google.wireless.qa.mobileharness.shared.model.job.TestInfo;
import com.google.wireless.qa.mobileharness.shared.model.job.TestLocator;
import com.google.wireless.qa.mobileharness.shared.model.job.out.Log;
import com.google.wireless.qa.mobileharness.shared.model.job.out.Properties;
import com.google.wireless.qa.mobileharness.shared.model.job.out.Timing;
import com.google.wireless.qa.mobileharness.shared.proto.spec.decorator.AndroidEmulatorVideoDecoratorSpec;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.junit.runners.JUnit4;
import org.mockito.Mock;
import org.mockito.junit.MockitoJUnit;
import org.mockito.junit.MockitoRule;

/** Unit tests for {@link AndroidEmulatorVideoDecorator} */
@RunWith(JUnit4.class)
public class AndroidEmulatorVideoDecoratorTest {
  private static final Duration STOP_RECORDING_TIMEOUT = Duration.ofSeconds(60);

  @Rule public final MockitoRule mocks = MockitoJUnit.rule();
  @Rule public final TemporaryFolder tmpFolder = new TemporaryFolder();

  @Mock private Device device;
  @Mock private Driver decoratedDriver;
  @Mock private JobInfo jobInfo;
  @Mock private TestInfo testInfo;
  @Mock private TestLocator testLocator;
  @Mock private Adb adb;
  @Mock private Clock clock;
  @Mock private Properties properties;
  @Mock private Result resultWithCause;
  @Mock private LocalFileUtil localFileUtil;

  private AndroidEmulatorVideoDecorator decorator;
  private File genFileDir;

  @Before
  public void setUp() throws Exception {
    when(decoratedDriver.getDevice()).thenReturn(device);
    when(device.getDeviceId()).thenReturn("emulator-5554");
    when(testInfo.jobInfo()).thenReturn(jobInfo);
    when(testInfo.log()).thenReturn(new Log(new Timing()));
    when(testInfo.locator()).thenReturn(testLocator);
    when(testLocator.getId()).thenReturn("test-id");
    when(testInfo.properties()).thenReturn(properties);
    when(clock.instant()).thenReturn(Instant.ofEpochMilli(1));

    genFileDir = tmpFolder.newFolder("gen_files");
    when(testInfo.getGenFileDir()).thenReturn(genFileDir.getAbsolutePath());

    doNothing().when(decoratedDriver).run(testInfo);

    decorator =
        new AndroidEmulatorVideoDecorator(
            decoratedDriver, testInfo, adb, Sleeper.noOpSleeper(), clock, localFileUtil);
  }

  @Test
  public void getIntervalMs_usesSpecValue() throws Exception {
    AndroidEmulatorVideoDecoratorSpec spec =
        AndroidEmulatorVideoDecoratorSpec.newBuilder().setTimeLimitSecs(100).build();
    when(jobInfo.combinedSpec(any())).thenReturn(spec);

    decorator.onStart(testInfo);
    assertThat(decorator.getIntervalMs(testInfo)).isEqualTo(100000L);
  }

  @Test
  public void getIntervalMs_usesDefaultValue() throws Exception {
    AndroidEmulatorVideoDecoratorSpec spec = AndroidEmulatorVideoDecoratorSpec.getDefaultInstance();
    when(jobInfo.combinedSpec(any())).thenReturn(spec);

    decorator.onStart(testInfo);
    assertThat(decorator.getIntervalMs(testInfo)).isEqualTo(900000L); // 15 minutes
  }

  @Test
  public void runTimerTask_startsRecording() throws Exception {
    AndroidEmulatorVideoDecoratorSpec spec =
        AndroidEmulatorVideoDecoratorSpec.newBuilder()
            .setFps(10)
            .setBitRate(500_000)
            .setTimeLimitSecs(60)
            .build();
    when(jobInfo.combinedSpec(any())).thenReturn(spec);
    decorator.onStart(testInfo);

    decorator.runTimerTask(testInfo);

    String expectedPath = Path.of(genFileDir.getAbsolutePath()).resolve("video-1.webm").toString();
    verify(adb)
        .run(
            eq("emulator-5554"),
            eq(
                new String[] {
                  "emu",
                  "screenrecord",
                  "start",
                  "--bit-rate",
                  "500000",
                  "--fps",
                  "10",
                  "--time-limit",
                  "60",
                  expectedPath
                }));
    verify(properties)
        .add(PropertyName.Test.ANDROID_EMULATOR_VIDEO_DECORATOR_VIDEO_START_EPOCH_MS, "1");
  }

  @Test
  public void runTimerTask_usesDefaults() throws Exception {
    AndroidEmulatorVideoDecoratorSpec spec = AndroidEmulatorVideoDecoratorSpec.getDefaultInstance();
    when(jobInfo.combinedSpec(any())).thenReturn(spec);
    decorator.onStart(testInfo);

    decorator.runTimerTask(testInfo);

    String expectedPath = Path.of(genFileDir.getAbsolutePath()).resolve("video-1.webm").toString();
    verify(adb)
        .run(
            eq("emulator-5554"),
            eq(
                new String[] {
                  "emu",
                  "screenrecord",
                  "start",
                  "--bit-rate",
                  "100000", // Default
                  "--fps",
                  "5", // Default
                  "--time-limit",
                  "900", // Default 15 mins
                  expectedPath
                }));
  }

  @Test
  public void runTimerTask_stopsPreviousRecordingIfRunning() throws Exception {
    AndroidEmulatorVideoDecoratorSpec spec = AndroidEmulatorVideoDecoratorSpec.getDefaultInstance();
    when(jobInfo.combinedSpec(any())).thenReturn(spec);
    decorator.onStart(testInfo);

    // First call starts recording
    decorator.runTimerTask(testInfo);

    // Second call should stop previous and start new
    decorator.runTimerTask(testInfo);

    String expectedStopPath =
        Path.of(genFileDir.getAbsolutePath()).resolve("video-1.webm").toString();
    // Verify stop was called
    verify(adb)
        .run(
            eq("emulator-5554"),
            eq(new String[] {"emu", "screenrecord", "stop", expectedStopPath}),
            eq(STOP_RECORDING_TIMEOUT));

    String expectedStartPath1 =
        Path.of(genFileDir.getAbsolutePath()).resolve("video-1.webm").toString();
    verify(adb)
        .run(
            eq("emulator-5554"),
            eq(
                new String[] {
                  "emu",
                  "screenrecord",
                  "start",
                  "--bit-rate",
                  "100000",
                  "--fps",
                  "5",
                  "--time-limit",
                  "900",
                  expectedStartPath1
                }));

    String expectedStartPath2 =
        Path.of(genFileDir.getAbsolutePath()).resolve("video-2.webm").toString();
    verify(adb)
        .run(
            eq("emulator-5554"),
            eq(
                new String[] {
                  "emu",
                  "screenrecord",
                  "start",
                  "--bit-rate",
                  "100000",
                  "--fps",
                  "5",
                  "--time-limit",
                  "900",
                  expectedStartPath2
                }));
  }

  @Test
  public void onEnd_stopsRecordingAndValidatesFiles() throws Exception {
    AndroidEmulatorVideoDecoratorSpec spec = AndroidEmulatorVideoDecoratorSpec.getDefaultInstance();
    when(jobInfo.combinedSpec(any())).thenReturn(spec);
    when(testInfo.resultWithCause()).thenReturn(resultWithCause);
    when(resultWithCause.get()).thenReturn(ResultTypeWithCause.create(TestResult.PASS, null));
    decorator.onStart(testInfo);

    // Start recording so we have generatedFiles populated
    decorator.runTimerTask(testInfo);

    // Create a fake file to simulate success
    File videoFile = new File(genFileDir, "video-1.webm");
    videoFile.createNewFile();
    Files.writeString(videoFile.toPath(), "video data");

    decorator.onEnd(testInfo);

    verify(localFileUtil, never()).removeFileOrDir(any(Path.class));
    String expectedStopPath =
        Path.of(genFileDir.getAbsolutePath()).resolve("video-1.webm").toString();
    verify(adb)
        .run(
            eq("emulator-5554"),
            eq(new String[] {"emu", "screenrecord", "stop", expectedStopPath}),
            eq(STOP_RECORDING_TIMEOUT));
    verify(properties)
        .add(PropertyName.Test.ANDROID_EMULATOR_VIDEO_DECORATOR_VIDEO_STOP_EPOCH_MS, "1");
  }

  @Test
  public void onEnd_missingFiles_throwsException() throws Exception {
    AndroidEmulatorVideoDecoratorSpec spec = AndroidEmulatorVideoDecoratorSpec.getDefaultInstance();
    when(jobInfo.combinedSpec(any())).thenReturn(spec);
    decorator.onStart(testInfo);

    decorator.runTimerTask(testInfo);

    // File "video-1.webm" is NOT created.

    MobileHarnessException e =
        assertThrows(MobileHarnessException.class, () -> decorator.onEnd(testInfo));
    assertThat(e.getErrorId())
        .isEqualTo(AndroidErrorId.ANDROID_EMULATOR_VIDEO_DECORATOR_VIDEO_FILE_ABSENT);
  }

  @Test
  public void onEnd_emptyFiles_throwsException() throws Exception {
    AndroidEmulatorVideoDecoratorSpec spec = AndroidEmulatorVideoDecoratorSpec.getDefaultInstance();
    when(jobInfo.combinedSpec(any())).thenReturn(spec);
    decorator.onStart(testInfo);

    decorator.runTimerTask(testInfo);

    // Create empty file
    File videoFile = new File(genFileDir, "video-1.webm");
    videoFile.createNewFile();

    MobileHarnessException e =
        assertThrows(MobileHarnessException.class, () -> decorator.onEnd(testInfo));
    assertThat(e.getErrorId())
        .isEqualTo(AndroidErrorId.ANDROID_EMULATOR_VIDEO_DECORATOR_VIDEO_FILE_EMPTY);
  }

  @Test
  public void onEnd_videoOnPassFalseAndTestPass_deletesGeneratedFiles() throws Exception {
    AndroidEmulatorVideoDecoratorSpec spec =
        AndroidEmulatorVideoDecoratorSpec.newBuilder().setVideoOnPass(false).build();
    when(jobInfo.combinedSpec(any())).thenReturn(spec);
    when(testInfo.resultWithCause()).thenReturn(resultWithCause);
    when(resultWithCause.get()).thenReturn(ResultTypeWithCause.create(TestResult.PASS, null));
    decorator.onStart(testInfo);

    decorator.runTimerTask(testInfo);
    decorator.runTimerTask(testInfo);

    decorator.onEnd(testInfo);

    verify(localFileUtil)
        .removeFileOrDir(Path.of(genFileDir.getAbsolutePath()).resolve("video-1.webm"));
    verify(localFileUtil)
        .removeFileOrDir(Path.of(genFileDir.getAbsolutePath()).resolve("video-2.webm"));
  }

  @Test
  public void onEnd_videoOnPassFalseAndTestFail_keepsGeneratedFiles() throws Exception {
    AndroidEmulatorVideoDecoratorSpec spec =
        AndroidEmulatorVideoDecoratorSpec.newBuilder().setVideoOnPass(false).build();
    when(jobInfo.combinedSpec(any())).thenReturn(spec);
    when(testInfo.resultWithCause()).thenReturn(resultWithCause);
    when(resultWithCause.get())
        .thenReturn(
            ResultTypeWithCause.create(
                TestResult.FAIL,
                new MobileHarnessException(BasicErrorId.NON_MH_EXCEPTION, "test failed")));
    decorator.onStart(testInfo);

    decorator.runTimerTask(testInfo);

    File videoFile = new File(genFileDir, "video-1.webm");
    Files.writeString(videoFile.toPath(), "video data");

    decorator.onEnd(testInfo);

    verify(localFileUtil, never()).removeFileOrDir(any(Path.class));
  }

  @Test
  public void onEnd_videoOnPassTrueAndTestPass_keepsGeneratedFiles() throws Exception {
    AndroidEmulatorVideoDecoratorSpec spec =
        AndroidEmulatorVideoDecoratorSpec.newBuilder().setVideoOnPass(true).build();
    when(jobInfo.combinedSpec(any())).thenReturn(spec);
    when(testInfo.resultWithCause()).thenReturn(resultWithCause);
    when(resultWithCause.get()).thenReturn(ResultTypeWithCause.create(TestResult.PASS, null));
    decorator.onStart(testInfo);

    decorator.runTimerTask(testInfo);

    File videoFile = new File(genFileDir, "video-1.webm");
    Files.writeString(videoFile.toPath(), "video data");

    decorator.onEnd(testInfo);

    verify(localFileUtil, never()).removeFileOrDir(any(Path.class));
  }

  @Test
  public void onEnd_videoOnPassFalseAndDeleteFails_continuesDeletingRemainingFiles()
      throws Exception {
    AndroidEmulatorVideoDecoratorSpec spec =
        AndroidEmulatorVideoDecoratorSpec.newBuilder().setVideoOnPass(false).build();
    when(jobInfo.combinedSpec(any())).thenReturn(spec);
    when(testInfo.resultWithCause()).thenReturn(resultWithCause);
    when(resultWithCause.get()).thenReturn(ResultTypeWithCause.create(TestResult.PASS, null));
    doThrow(new MobileHarnessException(BasicErrorId.LOCAL_FILE_OR_DIR_REMOVE_ERROR, "rm failed"))
        .when(localFileUtil)
        .removeFileOrDir(any(Path.class));
    decorator.onStart(testInfo);

    decorator.runTimerTask(testInfo);
    decorator.runTimerTask(testInfo);

    decorator.onEnd(testInfo);

    verify(localFileUtil)
        .removeFileOrDir(Path.of(genFileDir.getAbsolutePath()).resolve("video-1.webm"));
    verify(localFileUtil)
        .removeFileOrDir(Path.of(genFileDir.getAbsolutePath()).resolve("video-2.webm"));
  }
}
