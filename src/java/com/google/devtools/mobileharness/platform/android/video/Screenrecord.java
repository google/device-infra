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

import com.google.common.annotations.VisibleForTesting;
import com.google.common.base.Optional;
import com.google.common.collect.ImmutableList;
import com.google.common.flogger.FluentLogger;
import com.google.devtools.deviceinfra.platform.android.lightning.internal.sdk.adb.Adb;
import com.google.devtools.mobileharness.api.model.error.AndroidErrorId;
import com.google.devtools.mobileharness.api.model.error.MobileHarnessException;
import com.google.devtools.mobileharness.platform.android.file.AndroidFileUtil;
import com.google.devtools.mobileharness.platform.android.media.AndroidMediaUtil;
import com.google.devtools.mobileharness.platform.android.media.ScreenRecordArgs;
import com.google.devtools.mobileharness.platform.android.systemsetting.AndroidSystemSettingUtil;
import com.google.devtools.mobileharness.shared.util.command.CommandException;
import com.google.devtools.mobileharness.shared.util.command.CommandProcess;
import com.google.devtools.mobileharness.shared.util.command.CommandResult;
import com.google.devtools.mobileharness.shared.util.concurrent.Callables;
import com.google.devtools.mobileharness.shared.util.concurrent.MobileHarnessRunnable;
import com.google.wireless.qa.mobileharness.shared.proto.spec.decorator.AndroidVideoDecoratorSpec;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.TimeoutException;
import java.util.regex.Pattern;
import javax.inject.Inject;

/**
 * An {@link AndroidVideoRecorder} that uses the native Android {@code screenrecord} command.
 *
 * <p>Intended for real devices with SDK >= {@link #MIN_SDK_VERSION_FOR_UNLIMITED_RECORDING}, where
 * {@code screenrecord} supports recording without the default 180 seconds time limit. The video is
 * recorded to a single MP4 file on the device, which is pulled to the host and removed from the
 * device when the recording is stopped.
 */
public class Screenrecord implements AndroidVideoRecorder {
  private static final FluentLogger logger = FluentLogger.forEnclosingClass();

  /** The minimum SDK version where {@code screenrecord --time-limit 0} (no limit) is supported. */
  public static final int MIN_SDK_VERSION_FOR_UNLIMITED_RECORDING = 34;

  /** File name of the video pulled to the host gen file directory. */
  public static final String VIDEO_FILE_NAME = "screenrecord_video.mp4";

  @VisibleForTesting static final int DEFAULT_BIT_RATE = 2_000_000;
  @VisibleForTesting static final int MIN_BIT_RATE = 100_000;
  @VisibleForTesting static final int MAX_BIT_RATE = 100_000_000;

  /**
   * How long {@link #start} waits to make sure the screenrecord process does not exit right away
   * (e.g., because the device rejects the encoder or the resolution).
   */
  @VisibleForTesting static final Duration STARTUP_CHECK_DURATION = Duration.ofSeconds(1);

  /** Timeout for the screenrecord process to finish encoding after receiving SIGINT. */
  @VisibleForTesting static final Duration STOP_TIMEOUT = Duration.ofSeconds(10);

  /** Timeout for each ADB command during failed-start cleanup. */
  @VisibleForTesting static final Duration CLEANUP_TIMEOUT = Duration.ofSeconds(10);

  /**
   * Default upper bound of the async screenrecord shell command, used when the caller does not
   * provide a max duration. The recording is normally stopped in stop().
   */
  @VisibleForTesting static final Duration MAX_RECORDING_DURATION = Duration.ofHours(24);

  /** Shell command to SIGKILL screenrecord on the device if it does not stop gracefully. */
  @VisibleForTesting static final String FORCE_STOP_CMD = "pkill -9 screenrecord";

  /**
   * Video path on the device. It does not contain the test ID: a device records one test at a time,
   * and a test ID may contain "/" (e.g., the ID of a sub-device test of {@code
   * MoblyDecoratorAdapter}), which would point the path into a directory that does not exist.
   */
  private static final String DEVICE_VIDEO_PATH = "/data/local/tmp/mh_screenrecord.mp4";

  private static final Pattern SIZE_PATTERN = Pattern.compile("\\d+x\\d+");

  private final AndroidMediaUtil androidMediaUtil;
  private final AndroidFileUtil androidFileUtil;
  private final AndroidSystemSettingUtil systemSettingUtil;
  private final Adb adb;
  private final Clock clock;

  private String deviceId;
  private Path hostVideoPath;
  private CommandProcess process;

  @Inject
  Screenrecord(
      AndroidMediaUtil androidMediaUtil,
      AndroidFileUtil androidFileUtil,
      AndroidSystemSettingUtil systemSettingUtil,
      Adb adb,
      Clock clock) {
    this.androidMediaUtil = androidMediaUtil;
    this.androidFileUtil = androidFileUtil;
    this.systemSettingUtil = systemSettingUtil;
    this.adb = adb;
    this.clock = clock;
  }

  @Override
  public RecordStartResult start(
      String deviceId, String testId, Path genFileDir, AndroidVideoDecoratorSpec spec)
      throws MobileHarnessException, InterruptedException {
    return start(deviceId, testId, genFileDir, spec, MAX_RECORDING_DURATION);
  }

  @Override
  public RecordStartResult start(
      String deviceId,
      String testId,
      Path genFileDir,
      AndroidVideoDecoratorSpec spec,
      Duration maxDuration)
      throws MobileHarnessException, InterruptedException {
    if (process != null) {
      logger.atWarning().log("Screenrecord recording is already running, skip starting.");
      return RecordStartResult.alreadyRunning();
    }
    logger.atInfo().log("Starting screenrecord recorder...");

    AndroidVideoDecoratorSpec.HdScreenRecord config = spec.getHdScreenRecord();
    int bitRate =
        Math.min(
            MAX_BIT_RATE,
            Math.max(MIN_BIT_RATE, config.hasBitRate() ? config.getBitRate() : DEFAULT_BIT_RATE));
    ScreenRecordArgs.Builder args =
        ScreenRecordArgs.builder(DEVICE_VIDEO_PATH).setBitRate(bitRate).setVerbose(true);

    if (config.hasResolution()) {
      if (SIZE_PATTERN.matcher(config.getResolution()).matches()) {
        args.setSize(config.getResolution());
      } else {
        logger.atWarning().log(
            "Ignoring invalid screenrecord resolution [%s], expected format WIDTHxHEIGHT.",
            config.getResolution());
      }
    }
    if (config.hasFps()) {
      logger.atWarning().log(
          "Ignoring screenrecord fps [%d]: Android screenrecord command does not support setting"
              + " frame rate.",
          config.getFps());
    }

    if (getSdkVersion(deviceId) >= MIN_SDK_VERSION_FOR_UNLIMITED_RECORDING) {
      // A time limit of 0 removes the default 180 seconds limit.
      args.setTimeLimit(Optional.of(Duration.ZERO));
    } else {
      logger.atWarning().log(
          "Device %s SDK < %d, screenrecord will stop after its default time limit (180s).",
          deviceId, MIN_SDK_VERSION_FOR_UNLIMITED_RECORDING);
    }

    // Removes the stale video file (if any) left by a previous run.
    removeDeviceVideoFile(deviceId);
    CommandProcess startedProcess =
        androidMediaUtil.recordScreen(deviceId, args.build(), maxDuration);
    // Captured before the startup check because recording has already begun; capturing it after
    // would make start_time late by STARTUP_CHECK_DURATION.
    Instant startedAt = clock.instant();
    try {
      checkScreenrecordStillRunning(deviceId, startedProcess);
    } catch (MobileHarnessException | RuntimeException | InterruptedException e) {
      cleanUpAfterFailedStart(deviceId, startedProcess, e);
      throw e;
    }
    this.deviceId = deviceId;
    hostVideoPath = genFileDir.resolve(VIDEO_FILE_NAME);
    process = startedProcess;
    return RecordStartResult.started(startedAt);
  }

  @Override
  public List<Path> stop() throws MobileHarnessException, InterruptedException {
    if (process == null) {
      logger.atInfo().log("Screenrecord recorder is not started, skip stopping.");
      return ImmutableList.of();
    }
    logger.atInfo().log("Stopping screenrecord recorder and pulling the video...");
    try {
      try {
        // Sends SIGINT and waits for the screenrecord process to finish writing the video file.
        androidMediaUtil.stopScreenRecord(deviceId, STOP_TIMEOUT);
      } catch (MobileHarnessException e) {
        logger.atWarning().withCause(e).log(
            "Failed to gracefully stop screenrecord on device %s, force stop...", deviceId);
        // Killing the host adb process below does not stop the screenrecord process on the device.
        forceStopDeviceScreenrecord();
      }
    } catch (InterruptedException e) {
      CommandProcess activeProcess = process;
      process = null;
      cleanUpAfterFailedStart(deviceId, activeProcess, e);
      throw e;
    } finally {
      // Always kills the host adb process, even if stopping it on the device throws.
      if (process != null && process.isAlive()) {
        process.killForcibly();
      }
      process = null;
    }

    try {
      androidFileUtil.pull(deviceId, DEVICE_VIDEO_PATH, hostVideoPath.toString());
    } finally {
      removeDeviceVideoFile(deviceId);
    }

    if (!hostVideoPath.toFile().exists()) {
      throw new MobileHarnessException(
          AndroidErrorId.ANDROID_VIDEO_DECORATOR_SCREENRECORD_FILE_ABSENT,
          "Screenrecord video file absent: " + hostVideoPath);
    }
    if (hostVideoPath.toFile().length() == 0L) {
      throw new MobileHarnessException(
          AndroidErrorId.ANDROID_VIDEO_DECORATOR_SCREENRECORD_FILE_EMPTY,
          "Screenrecord video file empty: " + hostVideoPath);
    }
    return ImmutableList.of(hostVideoPath);
  }

  /**
   * Stops the running screenrecord process and removes the temporary video file on the device
   * without pulling it to the host.
   *
   * <p>Cleanup is best-effort and restores the thread interrupt status if interrupted. Applies a
   * 10-second timeout per ADB command attempt (file removal retries, so cleanup can wait longer
   * than 10 seconds total).
   */
  public void discard() {
    if (process == null) {
      logger.atInfo().log("Screenrecord recorder is not started, skip discarding.");
      return;
    }
    logger.atInfo().log("Discarding screenrecord recording on device %s...", deviceId);
    CommandProcess activeProcess = process;
    String activeDeviceId = deviceId;
    process = null;
    // Stopping and removing on the device fails on an interrupted thread.
    boolean interrupted = Thread.interrupted();
    try {
      try {
        activeProcess.killForcibly();
      } catch (RuntimeException e) {
        logger.atWarning().withCause(e).log(
            "Failed to kill host screenrecord process on device %s.", activeDeviceId);
      }
      try {
        // "|| true" ignores pkill exit code 1 when screenrecord has already exited.
        var unused = adb.runShell(activeDeviceId, FORCE_STOP_CMD + " || true", CLEANUP_TIMEOUT);
      } catch (MobileHarnessException | RuntimeException e) {
        logger.atWarning().withCause(e).log(
            "Failed to force stop screenrecord on device %s.", activeDeviceId);
      } catch (InterruptedException e) {
        interrupted = true;
        logger.atWarning().withCause(e).log(
            "Interrupted force stopping screenrecord on device %s.", activeDeviceId);
      }
      try {
        androidFileUtil.removeFiles(activeDeviceId, DEVICE_VIDEO_PATH, CLEANUP_TIMEOUT);
      } catch (MobileHarnessException | RuntimeException e) {
        logger.atWarning().withCause(e).log(
            "Failed to remove screenrecord video %s on device %s.",
            DEVICE_VIDEO_PATH, activeDeviceId);
      } catch (InterruptedException e) {
        interrupted = true;
        logger.atWarning().withCause(e).log(
            "Interrupted removing screenrecord video %s on device %s.",
            DEVICE_VIDEO_PATH, activeDeviceId);
      }
    } finally {
      if (interrupted) {
        Thread.currentThread().interrupt();
      }
    }
  }

  /**
   * Verifies that the screenrecord process does not exit within {@link #STARTUP_CHECK_DURATION}.
   *
   * <p>The host {@code adb} process starts successfully even if screenrecord exits right away on
   * the device (e.g., because the device rejects the encoder or the resolution), in which case
   * {@link #start} would otherwise succeed and the failure would only be detected in {@link #stop}.
   *
   * <p>A later failure is still only detected in {@link #stop}.
   */
  private void checkScreenrecordStillRunning(String deviceId, CommandProcess startedProcess)
      throws MobileHarnessException, InterruptedException {
    String exitDetail;
    CommandException cause = null;
    try {
      CommandResult result = startedProcess.await(STARTUP_CHECK_DURATION);
      exitDetail = result.toString();
    } catch (TimeoutException e) {
      // Still running.
      return;
    } catch (CommandException e) {
      exitDetail = e.getMessage();
      cause = e;
    }
    throw new MobileHarnessException(
        AndroidErrorId.ANDROID_VIDEO_DECORATOR_SCREENRECORD_EXITED_EARLY,
        String.format(
            "Screenrecord exited right after it started on device %s (%s).", deviceId, exitDetail),
        cause);
  }

  /**
   * Cleans up the started screenrecord process and device video file after a failed start.
   *
   * <p>Cleanup errors are added to {@code cause} as suppressed. If a cleanup step throws {@link
   * InterruptedException}, it is rethrown with {@code cause} suppressed. If cleanup is otherwise
   * interrupted and {@code cause} is not an {@link InterruptedException}, a new {@link
   * InterruptedException} with {@code cause} suppressed is thrown.
   */
  private void cleanUpAfterFailedStart(
      String deviceId, CommandProcess startedProcess, Exception cause) throws InterruptedException {
    try {
      Callables.runAll(
          (MobileHarnessRunnable) startedProcess::killForcibly,
          () -> {
            // Killing the host adb process does not stop screenrecord on the device. "|| true"
            // ignores pkill exit code 1 when screenrecord has already exited.
            var unused = adb.runShell(deviceId, FORCE_STOP_CMD + " || true", CLEANUP_TIMEOUT);
          },
          () -> androidFileUtil.removeFiles(deviceId, DEVICE_VIDEO_PATH, CLEANUP_TIMEOUT));
    } catch (MobileHarnessException | RuntimeException cleanupError) {
      cause.addSuppressed(cleanupError);
    } catch (InterruptedException cleanupError) {
      cleanupError.addSuppressed(cause);
      throw cleanupError;
    }
    // Callables.runAll restores the thread interrupt status if an interruption occurs after an
    // earlier cleanup step fails (or while steps succeed). Clear it so start() never throws
    // InterruptedException with the interrupt flag still set, and propagate interruption instead of
    // letting a non-interruption failure swallow cancellation.
    if (Thread.interrupted() && !(cause instanceof InterruptedException)) {
      InterruptedException interrupted =
          new InterruptedException("Interrupted while cleaning up after failed screenrecord start");
      interrupted.addSuppressed(cause);
      throw interrupted;
    }
  }

  private int getSdkVersion(String deviceId) throws InterruptedException {
    try {
      return systemSettingUtil.getDeviceSdkVersion(deviceId);
    } catch (MobileHarnessException e) {
      logger.atWarning().withCause(e).log("Failed to get SDK version of device %s.", deviceId);
      return 0;
    }
  }

  private void removeDeviceVideoFile(String deviceId) throws InterruptedException {
    try {
      androidFileUtil.removeFiles(deviceId, DEVICE_VIDEO_PATH);
    } catch (MobileHarnessException e) {
      logger.atWarning().withCause(e).log(
          "Failed to remove screenrecord video %s on device %s.", DEVICE_VIDEO_PATH, deviceId);
    }
  }

  private void forceStopDeviceScreenrecord() throws InterruptedException {
    try {
      var unused = adb.runShell(deviceId, FORCE_STOP_CMD);
    } catch (MobileHarnessException e) {
      logger.atWarning().withCause(e).log(
          "Failed to force stop screenrecord on device %s.", deviceId);
    }
  }
}
