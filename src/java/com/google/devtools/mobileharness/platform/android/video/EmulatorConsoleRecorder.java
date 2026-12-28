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

import static com.google.common.collect.ImmutableList.toImmutableList;
import static java.util.concurrent.TimeUnit.MILLISECONDS;

import com.google.common.annotations.VisibleForTesting;
import com.google.common.collect.ImmutableList;
import com.google.common.flogger.FluentLogger;
import com.google.devtools.deviceinfra.platform.android.lightning.internal.sdk.adb.Adb;
import com.google.devtools.mobileharness.api.model.error.AndroidErrorId;
import com.google.devtools.mobileharness.api.model.error.MobileHarnessException;
import com.google.devtools.mobileharness.shared.util.concurrent.Callables;
import com.google.devtools.mobileharness.shared.util.concurrent.MobileHarnessRunnable;
import com.google.devtools.mobileharness.shared.util.time.Sleeper;
import com.google.wireless.qa.mobileharness.shared.proto.spec.decorator.AndroidVideoDecoratorSpec;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import javax.inject.Inject;

/** An {@link AndroidVideoRecorder} that uses emulator console commands to capture video. */
public class EmulatorConsoleRecorder implements AndroidVideoRecorder {
  private static final FluentLogger logger = FluentLogger.forEnclosingClass();
  private static final Duration MAX_EMULATOR_SUPPORTED_VIDEO_DURATION = Duration.ofMinutes(15);
  private static final int DEFAULT_FPS = 5;
  private static final int DEFAULT_BIT_RATE = 100000;

  /**
   * Timeout of each emulator console command. The commands normally return within a second, and an
   * unresponsive console would otherwise stall the test until the default adb command timeout.
   */
  private static final Duration CONSOLE_COMMAND_TIMEOUT = Duration.ofSeconds(10);

  /**
   * Timeout for a clip rotation in progress to finish when the recorder is stopped. It covers one
   * console command and the wait for the clip to be flushed, and a rotation which takes longer is
   * interrupted.
   */
  private static final Duration ROTATION_STOP_TIMEOUT = CONSOLE_COMMAND_TIMEOUT.plusSeconds(5);

  private final Adb adb;
  private final Sleeper sleeper;
  private ScheduledExecutorService executorService;
  private ScheduledFuture<?> rotationFuture;
  private int clipIndex = 0;
  private final List<Path> generatedFiles = new CopyOnWriteArrayList<>();
  private boolean isStarted;

  private String deviceId;
  private String consoleSerial;
  private volatile Instant recordingStartTime;

  @VisibleForTesting
  EmulatorConsoleRecorder(Adb adb, Sleeper sleeper, ScheduledExecutorService executorService) {
    this.adb = adb;
    this.sleeper = sleeper;
    this.executorService = executorService;
  }

  @Inject
  EmulatorConsoleRecorder(Adb adb, Sleeper sleeper) {
    this.adb = adb;
    this.sleeper = sleeper;
  }

  @Override
  public void start(String deviceId, String testId, Path genFileDir, AndroidVideoDecoratorSpec spec)
      throws MobileHarnessException, InterruptedException {
    logger.atInfo().log("Starting emulator console recorder...");
    long intervalMs = MAX_EMULATOR_SUPPORTED_VIDEO_DURATION.toMillis();

    this.deviceId = deviceId;
    isStarted = false;
    recordingStartTime = null;
    generatedFiles.clear();
    clipIndex = 0;
    consoleSerial = getEmulatorSerialForConsole(deviceId);

    // The first clip is started before returning, so that the recording covers the whole test and
    // a failed start command reaches the caller, which can then fall back to another recorder.
    startNewClip(consoleSerial, genFileDir, spec);
    isStarted = true;

    if (executorService == null) {
      executorService = Executors.newSingleThreadScheduledExecutor();
    }
    ScheduledExecutorService executor = executorService;
    rotationFuture =
        executor.scheduleAtFixedRate(
            () -> rotateClip(executor, genFileDir, spec), intervalMs, intervalMs, MILLISECONDS);
  }

  @Override
  public Optional<Instant> getRecordingStartTime() {
    return Optional.ofNullable(recordingStartTime);
  }

  @Override
  public List<Path> stop() throws MobileHarnessException, InterruptedException {
    // The clip rotation is stopped first. Otherwise, a rotation in progress could start a clip
    // after the last clip is stopped, and that clip would keep recording after the test. Both
    // steps run even if the thread is interrupted, e.g., when the test timed out.
    try {
      Callables.runAll((MobileHarnessRunnable) this::stopClipRotation, this::stopLastClip);
    } finally {
      // Clear after stopClipRotation() waits for any in-flight rotation so it cannot repopulate
      // recordingStartTime afterward.
      recordingStartTime = null;
    }

    ImmutableList<Path> missingFiles =
        generatedFiles.stream().filter(path -> !path.toFile().exists()).collect(toImmutableList());
    if (!missingFiles.isEmpty()) {
      throw new MobileHarnessException(
          AndroidErrorId.ANDROID_VIDEO_DECORATOR_EMULATOR_CONSOLE_FILE_ABSENT,
          "Generated video files absent. Expected: " + missingFiles);
    }

    ImmutableList<Path> emptyFiles =
        generatedFiles.stream()
            .filter(path -> path.toFile().length() == 0L)
            .collect(toImmutableList());
    if (!emptyFiles.isEmpty()) {
      throw new MobileHarnessException(
          AndroidErrorId.ANDROID_VIDEO_DECORATOR_EMULATOR_CONSOLE_FILE_EMPTY,
          "Generated video files empty: " + emptyFiles);
    }

    return ImmutableList.copyOf(generatedFiles);
  }

  /** Stops the current clip and starts the next one. */
  private void rotateClip(
      ScheduledExecutorService executor, Path genFileDir, AndroidVideoDecoratorSpec spec) {
    try {
      stopCurrentClip(consoleSerial);
      if (executor.isShutdown()) {
        // stop() is waiting for this rotation, and it would stop a new clip right away.
        return;
      }
      startNewClip(consoleSerial, genFileDir, spec);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      logger.atWarning().withCause(e).log("Interrupted while rotating emulator clip.");
    } catch (MobileHarnessException | RuntimeException e) {
      // Runtime exceptions are caught too. Otherwise, they would silently end the clip rotation for
      // the rest of the test.
      logger.atWarning().withCause(e).log("Failed to rotate emulator clip.");
    }
  }

  /** Cancels the clip rotation and waits for a rotation in progress to finish. */
  private void stopClipRotation() {
    if (rotationFuture != null) {
      rotationFuture.cancel(/* mayInterruptIfRunning= */ false);
    }
    if (executorService == null) {
      return;
    }
    ScheduledExecutorService executor = executorService;
    executorService = null;
    executor.shutdown();
    try {
      if (!executor.awaitTermination(ROTATION_STOP_TIMEOUT.toMillis(), MILLISECONDS)) {
        logger.atWarning().log(
            "Emulator clip rotation did not finish within %s.", ROTATION_STOP_TIMEOUT);
        executor.shutdownNow();
      }
    } catch (InterruptedException e) {
      // stop() still stops the last clip.
      Thread.currentThread().interrupt();
      executor.shutdownNow();
    }
  }

  private void stopLastClip() throws MobileHarnessException, InterruptedException {
    if (isStarted) {
      String serial = consoleSerial != null ? consoleSerial : deviceId;
      stopCurrentClip(serial);
      // NOMUTANTS(SBR): Unit tests cannot observe this wait for the emulator to write the clip.
      sleeper.sleep(Duration.ofSeconds(2));
    }
  }

  private void startNewClip(String serial, Path genFileDir, AndroidVideoDecoratorSpec spec)
      throws MobileHarnessException, InterruptedException {
    Path videoOutputPath = genFileDir.resolve(String.format("emulator_video_%d.webm", ++clipIndex));

    int fps = spec.getEmulatorConsole().hasFps() ? spec.getEmulatorConsole().getFps() : DEFAULT_FPS;
    int bitRate =
        spec.getEmulatorConsole().hasBitRate()
            ? spec.getEmulatorConsole().getBitRate()
            : DEFAULT_BIT_RATE;
    long timeLimitSecs = MAX_EMULATOR_SUPPORTED_VIDEO_DURATION.toSeconds();

    ImmutableList<String> args =
        ImmutableList.of(
            "emu",
            "screenrecord",
            "start",
            "--bit-rate",
            String.valueOf(bitRate),
            "--fps",
            String.valueOf(fps),
            "--time-limit",
            String.valueOf(timeLimitSecs),
            videoOutputPath.toString());

    String output;
    try {
      output = adb.run(serial, args.toArray(new String[0]), CONSOLE_COMMAND_TIMEOUT);
    } catch (MobileHarnessException | RuntimeException | InterruptedException e) {
      cleanUpAfterFailedStart(serial, videoOutputPath, e);
      throw e;
    }
    generatedFiles.add(videoOutputPath);
    if (recordingStartTime == null) {
      recordingStartTime = Instant.now();
    }
    logger.atInfo().log("Started emulator clip: %s", output);
  }

  /**
   * Stops {@code clip} and removes its file after the command that starts it fails.
   *
   * <p>The emulator may have started recording anyway, e.g., if the command timed out. {@link
   * #stop} does not stop the first clip if it failed to start, and it does not report the file of
   * such a clip, which would stay in the gen file directory.
   *
   * <p>Cleanup errors are added to {@code cause} as suppressed. If the cleanup is interrupted, the
   * {@link InterruptedException} is thrown with {@code cause} added as suppressed.
   */
  private void cleanUpAfterFailedStart(String serial, Path clip, Exception cause)
      throws InterruptedException {
    try {
      stopCurrentClip(serial);
    } catch (MobileHarnessException | RuntimeException cleanupError) {
      cause.addSuppressed(cleanupError);
    } catch (InterruptedException cleanupError) {
      cleanupError.addSuppressed(cause);
      throw cleanupError;
    } finally {
      try {
        // Unlike the rm command of LocalFileUtil, this also works on an interrupted thread.
        Files.deleteIfExists(clip);
      } catch (IOException | RuntimeException e) {
        cause.addSuppressed(e);
      }
    }
  }

  private void stopCurrentClip(String deviceId)
      throws MobileHarnessException, InterruptedException {
    String output =
        adb.run(deviceId, new String[] {"emu", "screenrecord", "stop"}, CONSOLE_COMMAND_TIMEOUT);
    logger.atInfo().log("Stopped emulator clip: %s", output);
    // The sleep is necessary for the buffer to flush and write the file to disk.
    sleeper.sleep(Duration.ofSeconds(1));
  }

  private String getEmulatorSerialForConsole(String deviceId)
      throws MobileHarnessException, InterruptedException {
    String consolePort = adb.runShell(deviceId, "getprop emulator_port").trim();
    if (!consolePort.isEmpty()) {
      logger.atInfo().log("Found actual emulator console port: %s", consolePort);
      return "emulator-" + consolePort;
    }
    return deviceId;
  }
}
