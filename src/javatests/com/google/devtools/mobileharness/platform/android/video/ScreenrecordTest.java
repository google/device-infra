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

package com.google.devtools.mobileharness.platform.android.video;

import static com.google.common.truth.Truth.assertThat;
import static org.junit.Assert.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.google.common.base.Optional;
import com.google.devtools.deviceinfra.platform.android.lightning.internal.sdk.adb.Adb;
import com.google.devtools.mobileharness.api.model.error.AndroidErrorId;
import com.google.devtools.mobileharness.api.model.error.MobileHarnessException;
import com.google.devtools.mobileharness.platform.android.file.AndroidFileUtil;
import com.google.devtools.mobileharness.platform.android.media.AndroidMediaUtil;
import com.google.devtools.mobileharness.platform.android.media.ScreenRecordArgs;
import com.google.devtools.mobileharness.platform.android.systemsetting.AndroidSystemSettingUtil;
import com.google.devtools.mobileharness.platform.android.video.AndroidVideoRecorder.RecordStartResult;
import com.google.devtools.mobileharness.shared.util.command.CommandFailureException;
import com.google.devtools.mobileharness.shared.util.command.CommandProcess;
import com.google.devtools.mobileharness.shared.util.command.testing.FakeCommandResult;
import com.google.wireless.qa.mobileharness.shared.proto.spec.decorator.AndroidVideoDecoratorSpec;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.junit.runners.JUnit4;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.MockitoJUnit;
import org.mockito.junit.MockitoRule;

@RunWith(JUnit4.class)
public final class ScreenrecordTest {

  @Rule public final MockitoRule mocks = MockitoJUnit.rule();
  @Rule public final TemporaryFolder tempFolder = new TemporaryFolder();

  private static final String DEVICE_ID = "device_id";
  private static final String TEST_ID = "test_id";
  private static final String DEVICE_VIDEO_PATH = "/data/local/tmp/mh_screenrecord.mp4";
  private static final String CLEANUP_FORCE_STOP_CMD = Screenrecord.FORCE_STOP_CMD + " || true";

  @Mock private AndroidMediaUtil androidMediaUtil;
  @Mock private AndroidFileUtil androidFileUtil;
  @Mock private AndroidSystemSettingUtil systemSettingUtil;
  @Mock private CommandProcess commandProcess;
  @Mock private Adb adb;
  @Mock private Clock clock;

  @Captor private ArgumentCaptor<ScreenRecordArgs> argsCaptor;

  private Path genDir;
  private Path hostVideoPath;
  private Screenrecord recorder;

  @Before
  public void setUp() throws Exception {
    genDir = tempFolder.getRoot().toPath();
    hostVideoPath = genDir.resolve(Screenrecord.VIDEO_FILE_NAME);
    when(androidMediaUtil.recordScreen(eq(DEVICE_ID), any(ScreenRecordArgs.class), any()))
        .thenReturn(commandProcess);
    // By default, the screenrecord process keeps running after it starts.
    when(commandProcess.await(Screenrecord.STARTUP_CHECK_DURATION))
        .thenThrow(new TimeoutException());
    when(systemSettingUtil.getDeviceSdkVersion(DEVICE_ID)).thenReturn(34);
    when(clock.instant()).thenReturn(Instant.ofEpochSecond(100));
    recorder = new Screenrecord(androidMediaUtil, androidFileUtil, systemSettingUtil, adb, clock);
  }

  @Test
  public void start_defaultSpecOnSdk34_recordsWithDefaultArgsAndNoTimeLimit() throws Exception {
    startWithDefaultSpec();

    verify(androidMediaUtil)
        .recordScreen(eq(DEVICE_ID), argsCaptor.capture(), eq(Screenrecord.MAX_RECORDING_DURATION));
    ScreenRecordArgs args = argsCaptor.getValue();
    assertThat(args.timeLimit()).hasValue(Duration.ZERO);
    assertThat(args.bitRate()).hasValue(Screenrecord.DEFAULT_BIT_RATE);
    assertThat(args.size()).isAbsent();
    assertThat(args.verbose()).isTrue();
  }

  @Test
  public void start_testIdWithSlash_recordsToFixedDevicePath() throws Exception {
    var unused =
        recorder.start(
            DEVICE_ID,
            "root_test_id/device_id",
            genDir,
            AndroidVideoDecoratorSpec.getDefaultInstance());

    ScreenRecordArgs expectedArgs =
        ScreenRecordArgs.builder(DEVICE_VIDEO_PATH)
            .setBitRate(Screenrecord.DEFAULT_BIT_RATE)
            .setVerbose(true)
            .setTimeLimit(Optional.of(Duration.ZERO))
            .build();
    assertThat(captureRecordScreenArgs()).isEqualTo(expectedArgs);
  }

  @Test
  public void start_removesStaleDeviceVideo() throws Exception {
    startWithDefaultSpec();

    InOrder inOrder = inOrder(androidFileUtil, androidMediaUtil);
    inOrder.verify(androidFileUtil).removeFiles(DEVICE_ID, DEVICE_VIDEO_PATH);
    inOrder.verify(androidMediaUtil).recordScreen(eq(DEVICE_ID), any(), any());
  }

  @Test
  public void start_withMaxDuration_usesItAsTimeout() throws Exception {
    Duration maxDuration = Duration.ofMinutes(5);

    var unused =
        recorder.start(
            DEVICE_ID,
            TEST_ID,
            genDir,
            AndroidVideoDecoratorSpec.getDefaultInstance(),
            maxDuration);

    verify(androidMediaUtil)
        .recordScreen(eq(DEVICE_ID), any(ScreenRecordArgs.class), eq(maxDuration));
  }

  @Test
  public void start_sdkBelow34_recordsWithDefaultTimeLimit() throws Exception {
    when(systemSettingUtil.getDeviceSdkVersion(DEVICE_ID)).thenReturn(33);

    startWithDefaultSpec();

    assertThat(captureRecordScreenArgs().timeLimit()).isAbsent();
  }

  @Test
  public void start_getSdkVersionFails_recordsWithDefaultTimeLimit() throws Exception {
    when(systemSettingUtil.getDeviceSdkVersion(DEVICE_ID))
        .thenThrow(
            new MobileHarnessException(
                AndroidErrorId.ANDROID_SYSTEM_SETTING_GET_DEVICE_SDK_ERROR, "error"));

    startWithDefaultSpec();

    assertThat(captureRecordScreenArgs().timeLimit()).isAbsent();
  }

  @Test
  public void start_customConfig_usesBitRateAndResolution() throws Exception {
    var unused =
        recorder.start(
            DEVICE_ID,
            TEST_ID,
            genDir,
            hdScreenRecordSpec(
                AndroidVideoDecoratorSpec.HdScreenRecord.newBuilder()
                    .setBitRate(1_500_000)
                    .setResolution("720x1280")));

    ScreenRecordArgs args = captureRecordScreenArgs();
    assertThat(args.bitRate()).hasValue(1_500_000);
    assertThat(args.size()).hasValue("720x1280");
  }

  @Test
  public void start_bitRateBelowMin_clampsToMin() throws Exception {
    var unused =
        recorder.start(
            DEVICE_ID,
            TEST_ID,
            genDir,
            hdScreenRecordSpec(
                AndroidVideoDecoratorSpec.HdScreenRecord.newBuilder().setBitRate(1)));

    assertThat(captureRecordScreenArgs().bitRate()).hasValue(Screenrecord.MIN_BIT_RATE);
  }

  @Test
  public void start_bitRateAboveMax_clampsToMax() throws Exception {
    var unused =
        recorder.start(
            DEVICE_ID,
            TEST_ID,
            genDir,
            hdScreenRecordSpec(
                AndroidVideoDecoratorSpec.HdScreenRecord.newBuilder()
                    .setBitRate(Screenrecord.MAX_BIT_RATE + 1)));

    assertThat(captureRecordScreenArgs().bitRate()).hasValue(Screenrecord.MAX_BIT_RATE);
  }

  @Test
  public void start_invalidResolution_isIgnored() throws Exception {
    var unused =
        recorder.start(
            DEVICE_ID,
            TEST_ID,
            genDir,
            hdScreenRecordSpec(
                AndroidVideoDecoratorSpec.HdScreenRecord.newBuilder().setResolution("invalid")));

    assertThat(captureRecordScreenArgs().size()).isAbsent();
  }

  @Test
  public void start_fpsSet_isIgnored() throws Exception {
    var unused =
        recorder.start(
            DEVICE_ID,
            TEST_ID,
            genDir,
            hdScreenRecordSpec(AndroidVideoDecoratorSpec.HdScreenRecord.newBuilder().setFps(30)));

    // screenrecord has no frame rate option, so the recording still starts with the defaults.
    ScreenRecordArgs args = captureRecordScreenArgs();
    assertThat(args.bitRate()).hasValue(Screenrecord.DEFAULT_BIT_RATE);
    assertThat(args.size()).isAbsent();
  }

  @Test
  public void start_screenrecordKeepsRunning_awaitsStartupCheck() throws Exception {
    startWithDefaultSpec();

    verify(commandProcess).await(Screenrecord.STARTUP_CHECK_DURATION);
    verify(commandProcess, never()).killForcibly();
    verifyNoInteractions(adb);
  }

  @Test
  public void start_whileRunning_doesNotStartAgain() throws Exception {
    startWithDefaultSpec();
    clearInvocations(androidMediaUtil, androidFileUtil);

    RecordStartResult result =
        recorder.start(DEVICE_ID, TEST_ID, genDir, AndroidVideoDecoratorSpec.getDefaultInstance());

    assertThat(result).isEqualTo(RecordStartResult.alreadyRunning());
    verifyNoInteractions(androidMediaUtil, androidFileUtil);
  }

  @Test
  public void start_screenrecordExitsRightAway_throwsAndCleansUp() throws Exception {
    doReturn(FakeCommandResult.of("encoder error", "", 0))
        .when(commandProcess)
        .await(Screenrecord.STARTUP_CHECK_DURATION);

    MobileHarnessException e =
        assertThrows(MobileHarnessException.class, this::startWithDefaultSpec);

    assertThat(e.getErrorId())
        .isEqualTo(AndroidErrorId.ANDROID_VIDEO_DECORATOR_SCREENRECORD_EXITED_EARLY);
    assertThat(e).hasMessageThat().contains("code=0");
    assertThat(e).hasMessageThat().contains("encoder error");
    assertThat(e).hasCauseThat().isNull();
    InOrder inOrder = inOrder(commandProcess, adb, androidFileUtil);
    inOrder.verify(commandProcess).killForcibly();
    inOrder.verify(adb).runShell(DEVICE_ID, CLEANUP_FORCE_STOP_CMD, Screenrecord.CLEANUP_TIMEOUT);
    inOrder
        .verify(androidFileUtil)
        .removeFiles(DEVICE_ID, DEVICE_VIDEO_PATH, Screenrecord.CLEANUP_TIMEOUT);
    assertThat(recorder.stop()).isEmpty();
  }

  @Test
  public void start_screenrecordFailsRightAway_throwsWithCauseAndCleansUp() throws Exception {
    CommandFailureException failure = mock(CommandFailureException.class);
    when(failure.getMessage()).thenReturn("Failed command with exit_code=255");
    doThrow(failure).when(commandProcess).await(Screenrecord.STARTUP_CHECK_DURATION);

    MobileHarnessException e =
        assertThrows(MobileHarnessException.class, this::startWithDefaultSpec);

    assertThat(e.getErrorId())
        .isEqualTo(AndroidErrorId.ANDROID_VIDEO_DECORATOR_SCREENRECORD_EXITED_EARLY);
    assertThat(e).hasMessageThat().contains("exit_code=255");
    assertThat(e).hasCauseThat().isSameInstanceAs(failure);
    InOrder inOrder = inOrder(commandProcess, adb, androidFileUtil);
    inOrder.verify(commandProcess).killForcibly();
    inOrder.verify(adb).runShell(DEVICE_ID, CLEANUP_FORCE_STOP_CMD, Screenrecord.CLEANUP_TIMEOUT);
    inOrder
        .verify(androidFileUtil)
        .removeFiles(DEVICE_ID, DEVICE_VIDEO_PATH, Screenrecord.CLEANUP_TIMEOUT);
    assertThat(recorder.stop()).isEmpty();
  }

  @Test
  public void start_interruptedWhileCheckingStartup_forceStopsKillsAndRemovesDeviceVideo()
      throws Exception {
    InterruptedException interrupted = new InterruptedException("interrupted");
    doThrow(interrupted).when(commandProcess).await(Screenrecord.STARTUP_CHECK_DURATION);

    InterruptedException e = assertThrows(InterruptedException.class, this::startWithDefaultSpec);

    assertThat(e).isSameInstanceAs(interrupted);
    assertThat(Thread.currentThread().isInterrupted()).isFalse();
    InOrder inOrder = inOrder(commandProcess, adb, androidFileUtil);
    inOrder.verify(commandProcess).killForcibly();
    inOrder.verify(adb).runShell(DEVICE_ID, CLEANUP_FORCE_STOP_CMD, Screenrecord.CLEANUP_TIMEOUT);
    inOrder
        .verify(androidFileUtil)
        .removeFiles(DEVICE_ID, DEVICE_VIDEO_PATH, Screenrecord.CLEANUP_TIMEOUT);
    assertThat(recorder.stop()).isEmpty();
  }

  @Test
  public void start_runtimeExceptionWhileCheckingStartup_forceStopsKillsAndRemovesDeviceVideo()
      throws Exception {
    IllegalStateException runtimeError = new IllegalStateException("await error");
    doThrow(runtimeError).when(commandProcess).await(Screenrecord.STARTUP_CHECK_DURATION);

    IllegalStateException e = assertThrows(IllegalStateException.class, this::startWithDefaultSpec);

    assertThat(e).isSameInstanceAs(runtimeError);
    InOrder inOrder = inOrder(commandProcess, adb, androidFileUtil);
    inOrder.verify(commandProcess).killForcibly();
    inOrder.verify(adb).runShell(DEVICE_ID, CLEANUP_FORCE_STOP_CMD, Screenrecord.CLEANUP_TIMEOUT);
    inOrder
        .verify(androidFileUtil)
        .removeFiles(DEVICE_ID, DEVICE_VIDEO_PATH, Screenrecord.CLEANUP_TIMEOUT);
    assertThat(recorder.stop()).isEmpty();
  }

  @Test
  public void start_failsAndKillThrowsRuntimeException_stillRemovesDeviceVideoAndSuppressesError()
      throws Exception {
    doReturn(FakeCommandResult.of("", "", 0))
        .when(commandProcess)
        .await(Screenrecord.STARTUP_CHECK_DURATION);
    IllegalStateException killError = new IllegalStateException("kill error");
    doThrow(killError).when(commandProcess).killForcibly();

    MobileHarnessException e =
        assertThrows(MobileHarnessException.class, this::startWithDefaultSpec);

    assertThat(e.getErrorId())
        .isEqualTo(AndroidErrorId.ANDROID_VIDEO_DECORATOR_SCREENRECORD_EXITED_EARLY);
    assertThat(e.getSuppressed()).asList().containsExactly(killError);
    verify(adb).runShell(DEVICE_ID, CLEANUP_FORCE_STOP_CMD, Screenrecord.CLEANUP_TIMEOUT);
    verify(androidFileUtil).removeFiles(DEVICE_ID, DEVICE_VIDEO_PATH, Screenrecord.CLEANUP_TIMEOUT);
  }

  @Test
  public void start_failsAndCleanupInterrupted_throwsInterruptedExceptionWithFailureSuppressed()
      throws Exception {
    doReturn(FakeCommandResult.of("", "", 0))
        .when(commandProcess)
        .await(Screenrecord.STARTUP_CHECK_DURATION);
    InterruptedException cleanupInterrupted = new InterruptedException("cleanup interrupted");
    doThrow(cleanupInterrupted)
        .when(androidFileUtil)
        .removeFiles(DEVICE_ID, DEVICE_VIDEO_PATH, Screenrecord.CLEANUP_TIMEOUT);

    InterruptedException e = assertThrows(InterruptedException.class, this::startWithDefaultSpec);

    assertThat(e).isSameInstanceAs(cleanupInterrupted);
    assertThat(Thread.currentThread().isInterrupted()).isFalse();
    assertThat(e.getSuppressed()).hasLength(1);
    assertThat(((MobileHarnessException) e.getSuppressed()[0]).getErrorId())
        .isEqualTo(AndroidErrorId.ANDROID_VIDEO_DECORATOR_SCREENRECORD_EXITED_EARLY);
  }

  @Test
  public void start_failsAndForceStopFailsThenRemoveInterrupted_propagatesInterruption()
      throws Exception {
    doReturn(FakeCommandResult.of("", "", 0))
        .when(commandProcess)
        .await(Screenrecord.STARTUP_CHECK_DURATION);
    MobileHarnessException forceStopError =
        new MobileHarnessException(AndroidErrorId.ANDROID_ADB_SYNC_CMD_EXECUTION_FAILURE, "error");
    when(adb.runShell(DEVICE_ID, CLEANUP_FORCE_STOP_CMD, Screenrecord.CLEANUP_TIMEOUT))
        .thenThrow(forceStopError);
    doThrow(new InterruptedException("cleanup interrupted"))
        .when(androidFileUtil)
        .removeFiles(DEVICE_ID, DEVICE_VIDEO_PATH, Screenrecord.CLEANUP_TIMEOUT);

    InterruptedException e = assertThrows(InterruptedException.class, this::startWithDefaultSpec);

    assertThat(Thread.currentThread().isInterrupted()).isFalse();
    assertThat(e.getSuppressed()).hasLength(1);
    MobileHarnessException suppressedStartError = (MobileHarnessException) e.getSuppressed()[0];
    assertThat(suppressedStartError.getErrorId())
        .isEqualTo(AndroidErrorId.ANDROID_VIDEO_DECORATOR_SCREENRECORD_EXITED_EARLY);
    assertThat(suppressedStartError.getSuppressed()).asList().containsExactly(forceStopError);
  }

  @Test
  public void start_interruptedAndForceStopFailsThenRemoveInterrupted_rethrowsWithClearedFlag()
      throws Exception {
    InterruptedException interrupted = new InterruptedException("startup interrupted");
    doThrow(interrupted).when(commandProcess).await(Screenrecord.STARTUP_CHECK_DURATION);
    MobileHarnessException forceStopError =
        new MobileHarnessException(AndroidErrorId.ANDROID_ADB_SYNC_CMD_EXECUTION_FAILURE, "error");
    when(adb.runShell(DEVICE_ID, CLEANUP_FORCE_STOP_CMD, Screenrecord.CLEANUP_TIMEOUT))
        .thenThrow(forceStopError);
    doThrow(new InterruptedException("cleanup interrupted"))
        .when(androidFileUtil)
        .removeFiles(DEVICE_ID, DEVICE_VIDEO_PATH, Screenrecord.CLEANUP_TIMEOUT);

    InterruptedException e = assertThrows(InterruptedException.class, this::startWithDefaultSpec);

    assertThat(e).isSameInstanceAs(interrupted);
    assertThat(Thread.currentThread().isInterrupted()).isFalse();
    assertThat(e.getSuppressed()).asList().containsExactly(forceStopError);
  }

  @Test
  public void stop_stopsPullsAndRemovesVideo() throws Exception {
    startWithDefaultSpec();
    simulatePulledVideo();

    List<Path> result = recorder.stop();

    InOrder inOrder = inOrder(androidMediaUtil, androidFileUtil);
    inOrder.verify(androidMediaUtil).stopScreenRecord(DEVICE_ID, Screenrecord.STOP_TIMEOUT);
    inOrder.verify(androidFileUtil).pull(DEVICE_ID, DEVICE_VIDEO_PATH, hostVideoPath.toString());
    inOrder.verify(androidFileUtil).removeFiles(DEVICE_ID, DEVICE_VIDEO_PATH);
    verify(adb, never()).runShell(anyString(), anyString());
    verify(commandProcess, never()).killForcibly();
    assertThat(result).containsExactly(hostVideoPath);
  }

  @Test
  public void stop_processStillAlive_killsForcibly() throws Exception {
    when(commandProcess.isAlive()).thenReturn(true);
    startWithDefaultSpec();
    simulatePulledVideo();

    assertThat(recorder.stop()).containsExactly(hostVideoPath);

    verify(commandProcess).killForcibly();
  }

  @Test
  public void stop_gracefulStopFails_forceStopsAndStillPullsVideo() throws Exception {
    stubGracefulStopFails();
    startWithDefaultSpec();
    simulatePulledVideo();

    List<Path> result = recorder.stop();

    verify(adb).runShell(DEVICE_ID, Screenrecord.FORCE_STOP_CMD);
    verify(androidFileUtil).pull(DEVICE_ID, DEVICE_VIDEO_PATH, hostVideoPath.toString());
    assertThat(result).containsExactly(hostVideoPath);
  }

  @Test
  public void stop_forceStopFails_stillPullsVideo() throws Exception {
    stubGracefulStopFails();
    when(adb.runShell(DEVICE_ID, Screenrecord.FORCE_STOP_CMD))
        .thenThrow(
            new MobileHarnessException(
                AndroidErrorId.ANDROID_ADB_SYNC_CMD_EXECUTION_FAILURE, "error"));
    startWithDefaultSpec();
    simulatePulledVideo();

    assertThat(recorder.stop()).containsExactly(hostVideoPath);
  }

  @Test
  public void stop_removeDeviceVideoFails_stillReturnsVideo() throws Exception {
    startWithDefaultSpec();
    simulatePulledVideo();
    doThrow(new MobileHarnessException(AndroidErrorId.ANDROID_FILE_UTIL_REMOVE_FILE_ERROR, "error"))
        .when(androidFileUtil)
        .removeFiles(DEVICE_ID, DEVICE_VIDEO_PATH);

    assertThat(recorder.stop()).containsExactly(hostVideoPath);
  }

  @Test
  public void stop_gracefulStopThrowsRuntimeException_stillKillsHostProcess() throws Exception {
    when(commandProcess.isAlive()).thenReturn(true);
    doThrow(new IllegalStateException("stop error"))
        .when(androidMediaUtil)
        .stopScreenRecord(anyString(), any());
    startWithDefaultSpec();

    assertThrows(IllegalStateException.class, () -> recorder.stop());

    verify(commandProcess).killForcibly();
    // The recorder is reset, so a second stop() is a no-op.
    assertThat(recorder.stop()).isEmpty();
  }

  @Test
  public void stop_pullFails_removesDeviceVideoAndThrows() throws Exception {
    doThrow(new MobileHarnessException(AndroidErrorId.ANDROID_FILE_UTIL_PULL_FILE_ERROR, "error"))
        .when(androidFileUtil)
        .pull(anyString(), anyString(), anyString());
    startWithDefaultSpec();
    clearInvocations(androidFileUtil);

    MobileHarnessException e = assertThrows(MobileHarnessException.class, () -> recorder.stop());

    assertThat(e.getErrorId()).isEqualTo(AndroidErrorId.ANDROID_FILE_UTIL_PULL_FILE_ERROR);
    verify(androidFileUtil).removeFiles(DEVICE_ID, DEVICE_VIDEO_PATH);
  }

  @Test
  public void stop_videoAbsent_throws() throws Exception {
    startWithDefaultSpec();

    MobileHarnessException e = assertThrows(MobileHarnessException.class, () -> recorder.stop());

    assertThat(e.getErrorId())
        .isEqualTo(AndroidErrorId.ANDROID_VIDEO_DECORATOR_SCREENRECORD_FILE_ABSENT);
  }

  @Test
  public void stop_videoEmpty_throws() throws Exception {
    startWithDefaultSpec();
    // Simulates pulling an empty video.
    Files.createFile(hostVideoPath);

    MobileHarnessException e = assertThrows(MobileHarnessException.class, () -> recorder.stop());

    assertThat(e.getErrorId())
        .isEqualTo(AndroidErrorId.ANDROID_VIDEO_DECORATOR_SCREENRECORD_FILE_EMPTY);
  }

  @Test
  public void stop_interruptedDuringGracefulStop_cleansUpDeviceAndRethrows() throws Exception {
    InterruptedException interrupted = new InterruptedException("interrupted");
    doThrow(interrupted)
        .when(androidMediaUtil)
        .stopScreenRecord(DEVICE_ID, Screenrecord.STOP_TIMEOUT);
    startWithDefaultSpec();
    clearInvocations(androidFileUtil);

    InterruptedException thrown = assertThrows(InterruptedException.class, () -> recorder.stop());

    assertThat(thrown).isSameInstanceAs(interrupted);
    assertThat(Thread.currentThread().isInterrupted()).isFalse();
    InOrder inOrder = inOrder(commandProcess, adb, androidFileUtil);
    inOrder.verify(commandProcess).killForcibly();
    inOrder.verify(adb).runShell(DEVICE_ID, CLEANUP_FORCE_STOP_CMD, Screenrecord.CLEANUP_TIMEOUT);
    inOrder
        .verify(androidFileUtil)
        .removeFiles(DEVICE_ID, DEVICE_VIDEO_PATH, Screenrecord.CLEANUP_TIMEOUT);
    verify(androidFileUtil, never()).pull(anyString(), anyString(), anyString());
    assertThat(recorder.stop()).isEmpty();
  }

  @Test
  public void stop_interruptedDuringForceStop_cleansUpDeviceAndRethrows() throws Exception {
    stubGracefulStopFails();
    InterruptedException interrupted = new InterruptedException("interrupted");
    when(adb.runShell(DEVICE_ID, Screenrecord.FORCE_STOP_CMD)).thenThrow(interrupted);
    startWithDefaultSpec();
    clearInvocations(androidFileUtil);

    InterruptedException thrown = assertThrows(InterruptedException.class, () -> recorder.stop());

    assertThat(thrown).isSameInstanceAs(interrupted);
    assertThat(Thread.currentThread().isInterrupted()).isFalse();
    InOrder inOrder = inOrder(commandProcess, adb, androidFileUtil);
    inOrder.verify(commandProcess).killForcibly();
    inOrder.verify(adb).runShell(DEVICE_ID, CLEANUP_FORCE_STOP_CMD, Screenrecord.CLEANUP_TIMEOUT);
    inOrder
        .verify(androidFileUtil)
        .removeFiles(DEVICE_ID, DEVICE_VIDEO_PATH, Screenrecord.CLEANUP_TIMEOUT);
    verify(androidFileUtil, never()).pull(anyString(), anyString(), anyString());
    assertThat(recorder.stop()).isEmpty();
  }

  @Test
  public void discard_killsForceStopsAndRemovesWithoutPulling() throws Exception {
    startWithDefaultSpec();
    clearInvocations(androidFileUtil);

    recorder.discard();

    InOrder inOrder = inOrder(commandProcess, adb, androidFileUtil);
    inOrder.verify(commandProcess).killForcibly();
    inOrder.verify(adb).runShell(DEVICE_ID, CLEANUP_FORCE_STOP_CMD, Screenrecord.CLEANUP_TIMEOUT);
    inOrder
        .verify(androidFileUtil)
        .removeFiles(DEVICE_ID, DEVICE_VIDEO_PATH, Screenrecord.CLEANUP_TIMEOUT);
    verify(androidMediaUtil, never()).stopScreenRecord(anyString(), any());
    verify(androidFileUtil, never()).pull(anyString(), anyString(), anyString());
    assertThat(recorder.stop()).isEmpty();
  }

  @Test
  public void discard_notStarted_doesNothing() throws Exception {
    recorder.discard();

    verify(commandProcess, never()).killForcibly();
    verifyNoInteractions(adb, androidMediaUtil, androidFileUtil);
  }

  @Test
  public void discard_forceStopInterrupted_stillRemovesFileAndRestoresInterrupt() throws Exception {
    when(adb.runShell(DEVICE_ID, CLEANUP_FORCE_STOP_CMD, Screenrecord.CLEANUP_TIMEOUT))
        .thenThrow(new InterruptedException("interrupted"));
    startWithDefaultSpec();
    clearInvocations(androidFileUtil);

    recorder.discard();
    boolean interruptedAfterDiscard = Thread.interrupted();

    assertThat(interruptedAfterDiscard).isTrue();
    verify(androidFileUtil).removeFiles(DEVICE_ID, DEVICE_VIDEO_PATH, Screenrecord.CLEANUP_TIMEOUT);
  }

  @Test
  public void discard_killForceStopAndRemoveThrow_attemptsAllCleanupSteps() throws Exception {
    doThrow(new IllegalStateException("kill error")).when(commandProcess).killForcibly();
    when(adb.runShell(DEVICE_ID, CLEANUP_FORCE_STOP_CMD, Screenrecord.CLEANUP_TIMEOUT))
        .thenThrow(
            new MobileHarnessException(
                AndroidErrorId.ANDROID_ADB_SYNC_CMD_EXECUTION_FAILURE, "force stop error"));
    doThrow(
            new MobileHarnessException(
                AndroidErrorId.ANDROID_FILE_UTIL_REMOVE_FILE_ERROR, "remove error"))
        .when(androidFileUtil)
        .removeFiles(DEVICE_ID, DEVICE_VIDEO_PATH, Screenrecord.CLEANUP_TIMEOUT);
    startWithDefaultSpec();
    clearInvocations(androidFileUtil);

    recorder.discard();

    verify(commandProcess).killForcibly();
    verify(adb).runShell(DEVICE_ID, CLEANUP_FORCE_STOP_CMD, Screenrecord.CLEANUP_TIMEOUT);
    verify(androidFileUtil).removeFiles(DEVICE_ID, DEVICE_VIDEO_PATH, Screenrecord.CLEANUP_TIMEOUT);
    assertThat(recorder.stop()).isEmpty();
  }

  @Test
  public void discard_removeFileInterrupted_restoresInterruptFlag() throws Exception {
    doThrow(new InterruptedException("interrupted"))
        .when(androidFileUtil)
        .removeFiles(DEVICE_ID, DEVICE_VIDEO_PATH, Screenrecord.CLEANUP_TIMEOUT);
    startWithDefaultSpec();
    clearInvocations(androidFileUtil);

    recorder.discard();
    boolean interruptedAfterDiscard = Thread.interrupted();

    assertThat(interruptedAfterDiscard).isTrue();
  }

  @Test
  public void discard_calledOnInterruptedThread_clearsFlagForCleanupAndRestoresIt()
      throws Exception {
    boolean[] interruptedDuringForceStop = {true};
    boolean[] interruptedDuringRemove = {true};
    doAnswer(invocation -> {
          interruptedDuringForceStop[0] = Thread.currentThread().isInterrupted();
          return "";
        })
        .when(adb)
        .runShell(DEVICE_ID, CLEANUP_FORCE_STOP_CMD, Screenrecord.CLEANUP_TIMEOUT);
    doAnswer(invocation -> {
          interruptedDuringRemove[0] = Thread.currentThread().isInterrupted();
          return null;
        })
        .when(androidFileUtil)
        .removeFiles(DEVICE_ID, DEVICE_VIDEO_PATH, Screenrecord.CLEANUP_TIMEOUT);
    startWithDefaultSpec();
    clearInvocations(androidFileUtil);

    boolean interruptedAfterDiscard;
    Thread.currentThread().interrupt();
    try {
      recorder.discard();
    } finally {
      interruptedAfterDiscard = Thread.interrupted();
    }

    assertThat(interruptedDuringForceStop[0]).isFalse();
    assertThat(interruptedDuringRemove[0]).isFalse();
    assertThat(interruptedAfterDiscard).isTrue();
  }

  @Test
  public void stop_notStarted_returnsEmptyList() throws Exception {
    assertThat(recorder.stop()).isEmpty();

    verify(androidMediaUtil, never()).stopScreenRecord(anyString(), any());
    verify(androidFileUtil, never()).pull(anyString(), anyString(), anyString());
  }

  @Test
  public void start_returnsLaunchTimeBeforeStartupCheck() throws Exception {
    Instant launchTime = Instant.ofEpochSecond(100);
    Instant afterStartupCheck = Instant.ofEpochSecond(101);
    AtomicReference<Instant> now = new AtomicReference<>(launchTime);
    when(clock.instant()).thenAnswer(invocation -> now.get());
    doAnswer(invocation -> {
          now.set(afterStartupCheck);
          throw new TimeoutException();
        })
        .when(commandProcess)
        .await(Screenrecord.STARTUP_CHECK_DURATION);

    RecordStartResult result =
        recorder.start(DEVICE_ID, TEST_ID, genDir, AndroidVideoDecoratorSpec.getDefaultInstance());

    assertThat(result).isEqualTo(RecordStartResult.started(launchTime));
  }

  private void startWithDefaultSpec() throws Exception {
    var unused =
        recorder.start(DEVICE_ID, TEST_ID, genDir, AndroidVideoDecoratorSpec.getDefaultInstance());
  }

  private static AndroidVideoDecoratorSpec hdScreenRecordSpec(
      AndroidVideoDecoratorSpec.HdScreenRecord.Builder config) {
    return AndroidVideoDecoratorSpec.newBuilder().setHdScreenRecord(config).build();
  }

  private ScreenRecordArgs captureRecordScreenArgs() throws Exception {
    verify(androidMediaUtil).recordScreen(eq(DEVICE_ID), argsCaptor.capture(), any());
    return argsCaptor.getValue();
  }

  private void stubGracefulStopFails() throws Exception {
    doThrow(
            new MobileHarnessException(
                AndroidErrorId.ANDROID_MEDIA_UTIL_STOP_SCREEN_RECORD_TIMEOUT, "timeout"))
        .when(androidMediaUtil)
        .stopScreenRecord(anyString(), any());
  }

  /** Makes {@code androidFileUtil.pull()} write the host video, like a real pull. */
  private void simulatePulledVideo() throws Exception {
    doAnswer(invocation -> {
          Files.writeString(hostVideoPath, "fake video");
          return "";
        })
        .when(androidFileUtil)
        .pull(DEVICE_ID, DEVICE_VIDEO_PATH, hostVideoPath.toString());
  }
}
