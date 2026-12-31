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
import static java.util.concurrent.TimeUnit.MILLISECONDS;
import static org.junit.Assert.assertThrows;
import static org.mockito.AdditionalMatchers.aryEq;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.google.devtools.deviceinfra.platform.android.lightning.internal.sdk.adb.Adb;
import com.google.devtools.mobileharness.api.model.error.AndroidErrorId;
import com.google.devtools.mobileharness.api.model.error.MobileHarnessException;
import com.google.devtools.mobileharness.platform.android.video.AndroidVideoRecorder.RecordStartResult;
import com.google.devtools.mobileharness.shared.util.time.Sleeper;
import com.google.wireless.qa.mobileharness.shared.proto.spec.decorator.AndroidVideoDecoratorSpec;
import java.io.File;
import java.nio.file.DirectoryNotEmptyException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.Delayed;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.junit.runners.JUnit4;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.Mockito;
import org.mockito.junit.MockitoJUnit;
import org.mockito.junit.MockitoRule;

@RunWith(JUnit4.class)
public final class EmulatorConsoleRecorderTest {

  private static final String[] stopClipArgs = {"emu", "screenrecord", "stop"};

  @Rule public final MockitoRule mocks = MockitoJUnit.rule();
  @Rule public final TemporaryFolder tempFolder = new TemporaryFolder();

  private static final Instant DEFAULT_START_TIME = Instant.ofEpochSecond(100);

  @Mock private Adb adb;
  @Mock private Sleeper sleeper;
  @Mock private Clock clock;
  @Mock private ScheduledExecutorService executorService;

  private final FakeScheduledFuture<Object> rotationFuture = new FakeScheduledFuture<>();

  /** The clip rotation scheduled by the recorder, which only runs when a test runs it. */
  private Runnable rotationTask;

  private EmulatorConsoleRecorder recorder;

  @Before
  public void setUp() throws Exception {
    when(executorService.scheduleAtFixedRate(
            any(Runnable.class), anyLong(), anyLong(), any(TimeUnit.class)))
        .thenAnswer(invocation -> {
          rotationTask = invocation.getArgument(0);
          return rotationFuture;
        });
    when(executorService.awaitTermination(anyLong(), any(TimeUnit.class))).thenReturn(true);
    // Console commands succeed by default. Like real adb commands, they fail on an interrupted
    // thread.
    when(adb.run(anyString(), any(), any(Duration.class)))
        .thenAnswer(invocation -> {
          if (Thread.interrupted()) {
            throw new InterruptedException();
          }
          return "";
        });
    when(clock.instant()).thenReturn(DEFAULT_START_TIME);
    recorder = new EmulatorConsoleRecorder(adb, sleeper, clock, executorService);
  }

  @After
  public void tearDown() {
    // Clears the interrupted status which stop() restores when it is interrupted, so that it does
    // not leak into the next test.
    var unused = Thread.interrupted();
  }

  private static final class FakeScheduledFuture<V> implements ScheduledFuture<V> {
    private boolean cancelled = false;

    @Override
    public long getDelay(TimeUnit unit) {
      return 0;
    }

    @Override
    public int compareTo(Delayed o) {
      return 0;
    }

    @Override
    public boolean cancel(boolean mayInterruptIfRunning) {
      this.cancelled = true;
      return true;
    }

    @Override
    public boolean isCancelled() {
      return cancelled;
    }

    @Override
    public boolean isDone() {
      return cancelled;
    }

    @Override
    public V get() {
      return null;
    }

    @Override
    public V get(long timeout, TimeUnit unit) {
      return null;
    }
  }

  @Test
  public void getEmulatorSerialForConsole_getsPort() throws Exception {
    when(adb.runShell("localhost:12345", "getprop emulator_port")).thenReturn("5554\n");
    AndroidVideoDecoratorSpec spec = AndroidVideoDecoratorSpec.getDefaultInstance();

    var unused = recorder.start("localhost:12345", "test_id", tempFolder.getRoot().toPath(), spec);

    verify(adb).run(eq("emulator-5554"), any(), any(Duration.class));
  }

  @Test
  public void getEmulatorSerialForConsole_fallsBackWhenEmpty() throws Exception {
    when(adb.runShell("localhost:12345", "getprop emulator_port")).thenReturn("");
    AndroidVideoDecoratorSpec spec = AndroidVideoDecoratorSpec.getDefaultInstance();

    var unused = recorder.start("localhost:12345", "test_id", tempFolder.getRoot().toPath(), spec);

    verify(adb).run(eq("localhost:12345"), any(), any(Duration.class));
  }

  @Test
  public void start_propagatesExceptionIfGetPropFails() throws Exception {
    when(adb.runShell(anyString(), anyString()))
        .thenThrow(Mockito.mock(MobileHarnessException.class));
    AndroidVideoDecoratorSpec spec = AndroidVideoDecoratorSpec.getDefaultInstance();

    assertThrows(
        MobileHarnessException.class,
        () -> recorder.start("localhost:12345", "test_id", tempFolder.getRoot().toPath(), spec));
  }

  @Test
  public void start_startsFirstClipBeforeReturning() throws Exception {
    startRecorder();

    // The clip rotation has not run, so the clip is started by start() itself.
    verify(adb)
        .run(
            eq("emulator-5554"),
            aryEq(startClipArgs(genDir().resolve("emulator_video_1.webm"))),
            eq(Duration.ofSeconds(10)));
  }

  @Test
  public void start_schedulesClipRotationEveryFifteenMinutes() throws Exception {
    startRecorder();

    // 15 * 60 * 1000 ms. The first rotation is not due earlier, because start() has already
    // started the first clip.
    verify(executorService)
        .scheduleAtFixedRate(any(Runnable.class), eq(900_000L), eq(900_000L), eq(MILLISECONDS));
  }

  @Test
  public void start_firstClipFails_propagatesException() throws Exception {
    MobileHarnessException startError = adbError("start error");
    failClipStart("emulator_video_1.webm", startError);

    MobileHarnessException thrown = assertThrows(MobileHarnessException.class, this::startRecorder);

    assertThat(thrown).isSameInstanceAs(startError);
  }

  @Test
  public void start_firstClipFails_doesNotScheduleClipRotation() throws Exception {
    failClipStart("emulator_video_1.webm", adbError("start error"));

    assertThrows(MobileHarnessException.class, this::startRecorder);

    verify(executorService, never())
        .scheduleAtFixedRate(any(Runnable.class), anyLong(), anyLong(), any(TimeUnit.class));
  }

  @Test
  public void start_firstClipFails_stopsClip() throws Exception {
    failClipStart("emulator_video_1.webm", adbError("start error"));

    assertThrows(MobileHarnessException.class, this::startRecorder);

    // The emulator may have started recording although the command failed.
    verify(adb).run(eq("emulator-5554"), aryEq(stopClipArgs), any(Duration.class));
  }

  @Test
  public void start_firstClipInterrupted_stopsClip() throws Exception {
    failClipStart("emulator_video_1.webm", new InterruptedException());

    assertThrows(InterruptedException.class, this::startRecorder);

    // The emulator may have started recording although the command was interrupted.
    verify(adb).run(eq("emulator-5554"), aryEq(stopClipArgs), any(Duration.class));
  }

  @Test
  public void start_firstClipFails_removesClipFile() throws Exception {
    // The emulator started recording although the command failed.
    writeClip("emulator_video_1.webm");
    failClipStart("emulator_video_1.webm", adbError("start error"));

    assertThrows(MobileHarnessException.class, this::startRecorder);

    assertThat(Files.exists(genDir().resolve("emulator_video_1.webm"))).isFalse();
  }

  @Test
  public void start_firstClipAndCleanupFail_addsCleanupErrorAsSuppressed() throws Exception {
    MobileHarnessException startError = adbError("start error");
    MobileHarnessException stopError = adbError("stop error");
    failClipStart("emulator_video_1.webm", startError);
    failClipStop(stopError);

    MobileHarnessException thrown = assertThrows(MobileHarnessException.class, this::startRecorder);

    assertThat(thrown).isSameInstanceAs(startError);
    assertThat(thrown.getSuppressed()).asList().containsExactly(stopError);
  }

  @Test
  public void start_firstClipFails_clipFileNotRemovable_addsRemovalErrorAsSuppressed()
      throws Exception {
    // A non-empty directory cannot be removed like a clip file.
    Files.createDirectories(genDir().resolve("emulator_video_1.webm").resolve("sub_dir"));
    MobileHarnessException startError = adbError("start error");
    failClipStart("emulator_video_1.webm", startError);

    MobileHarnessException thrown = assertThrows(MobileHarnessException.class, this::startRecorder);

    assertThat(thrown).isSameInstanceAs(startError);
    Throwable[] suppressed = thrown.getSuppressed();
    assertThat(suppressed).hasLength(1);
    assertThat(suppressed[0]).isInstanceOf(DirectoryNotEmptyException.class);
  }

  @Test
  public void start_interruptedWhileCleaningUp_throwsInterruptedException() throws Exception {
    MobileHarnessException startError = adbError("start error");
    failClipStart("emulator_video_1.webm", startError);
    failClipStop(new InterruptedException());

    InterruptedException thrown = assertThrows(InterruptedException.class, this::startRecorder);

    assertThat(thrown.getSuppressed()).asList().containsExactly(startError);
  }

  @Test
  public void start_interruptedWhileCleaningUp_stillRemovesClipFile() throws Exception {
    // The emulator started recording although the command failed.
    writeClip("emulator_video_1.webm");
    failClipStart("emulator_video_1.webm", adbError("start error"));
    failClipStop(new InterruptedException());

    assertThrows(InterruptedException.class, this::startRecorder);

    assertThat(Files.exists(genDir().resolve("emulator_video_1.webm"))).isFalse();
  }

  @Test
  public void start_afterStop_startsNewRecording() throws Exception {
    // The recorder creates its own executor, which rejects the clip rotation once it is shut down.
    recorder = new EmulatorConsoleRecorder(adb, sleeper, clock);
    startRecorder();
    writeClip("emulator_video_1.webm");
    var unused = recorder.stop();

    startRecorder();
    List<Path> generatedFiles = recorder.stop();

    assertThat(generatedFiles).containsExactly(genDir().resolve("emulator_video_1.webm"));
  }

  @Test
  public void stop_propagatesExceptionIfAdbRunFails() throws Exception {
    when(adb.runShell("localhost:12345", "getprop emulator_port")).thenReturn("5554\n");
    when(adb.run(eq("emulator-5554"), aryEq(stopClipArgs), any(Duration.class)))
        .thenThrow(Mockito.mock(MobileHarnessException.class));
    AndroidVideoDecoratorSpec spec = AndroidVideoDecoratorSpec.getDefaultInstance();

    var unused = recorder.start("localhost:12345", "test_id", tempFolder.getRoot().toPath(), spec);

    assertThrows(MobileHarnessException.class, () -> recorder.stop());
  }

  @Test
  public void stop_throwsExceptionIfGeneratedFilesAbsent() throws Exception {
    when(adb.runShell("localhost:12345", "getprop emulator_port")).thenReturn("5554\n");
    AndroidVideoDecoratorSpec spec = AndroidVideoDecoratorSpec.getDefaultInstance();

    var unused = recorder.start("localhost:12345", "test_id", tempFolder.getRoot().toPath(), spec);

    MobileHarnessException exception =
        assertThrows(MobileHarnessException.class, () -> recorder.stop());
    assertThat(exception.getErrorId())
        .isEqualTo(AndroidErrorId.ANDROID_VIDEO_DECORATOR_EMULATOR_CONSOLE_FILE_ABSENT);
  }

  @Test
  public void stop_throwsExceptionIfGeneratedFilesEmpty() throws Exception {
    Path genDir = tempFolder.getRoot().toPath();
    when(adb.runShell("localhost:12345", "getprop emulator_port")).thenReturn("5554\n");
    AndroidVideoDecoratorSpec spec = AndroidVideoDecoratorSpec.getDefaultInstance();

    var unused = recorder.start("localhost:12345", "test_id", genDir, spec);

    // Create empty file
    File emptyFile = genDir.resolve("emulator_video_1.webm").toFile();
    assertThat(emptyFile.createNewFile()).isTrue();

    MobileHarnessException exception =
        assertThrows(MobileHarnessException.class, () -> recorder.stop());
    assertThat(exception.getErrorId())
        .isEqualTo(AndroidErrorId.ANDROID_VIDEO_DECORATOR_EMULATOR_CONSOLE_FILE_EMPTY);
  }

  @Test
  public void stop_returnsGeneratedFilesIfTheyExistAndAreNotEmpty() throws Exception {
    Path genDir = tempFolder.getRoot().toPath();
    when(adb.runShell("localhost:12345", "getprop emulator_port")).thenReturn("5554\n");
    AndroidVideoDecoratorSpec spec = AndroidVideoDecoratorSpec.getDefaultInstance();

    var unused = recorder.start("localhost:12345", "test_id", genDir, spec);

    // Create non-empty file
    File validFile = genDir.resolve("emulator_video_1.webm").toFile();
    assertThat(validFile.createNewFile()).isTrue();
    Files.write(validFile.toPath(), new byte[] {1, 2, 3});

    List<Path> generatedFiles = recorder.stop();

    assertThat(generatedFiles).hasSize(1);
    assertThat(generatedFiles.get(0).toString()).isEqualTo(validFile.getAbsolutePath());
  }

  @Test
  public void stop_notStarted_returnsNoFiles() throws Exception {
    EmulatorConsoleRecorder notStartedRecorder = new EmulatorConsoleRecorder(adb, sleeper, clock);

    List<Path> generatedFiles = notStartedRecorder.stop();

    assertThat(generatedFiles).isEmpty();
  }

  @Test
  public void stop_waitsForClipRotationBeforeStoppingClip() throws Exception {
    startRecorder();
    writeClip("emulator_video_1.webm");

    var unused = recorder.stop();

    InOrder inOrder = inOrder(executorService, adb);
    inOrder.verify(executorService).shutdown();
    // 10 s for a console command of the clip rotation, plus 5 s for the rest of the rotation.
    inOrder.verify(executorService).awaitTermination(15_000L, MILLISECONDS);
    inOrder.verify(adb).run(eq("emulator-5554"), aryEq(stopClipArgs), eq(Duration.ofSeconds(10)));
  }

  @Test
  public void stop_cancelsClipRotation() throws Exception {
    startRecorder();
    writeClip("emulator_video_1.webm");

    var unused = recorder.stop();

    assertThat(rotationFuture.isCancelled()).isTrue();
  }

  @Test
  public void stop_clipRotationDoesNotFinishInTime_interruptsClipRotation() throws Exception {
    when(executorService.awaitTermination(anyLong(), any(TimeUnit.class))).thenReturn(false);
    startRecorder();
    writeClip("emulator_video_1.webm");

    var unused = recorder.stop();

    verify(executorService).shutdownNow();
  }

  @Test
  public void stop_threadInterrupted_stillReturnsGeneratedFiles() throws Exception {
    startRecorder();
    writeClip("emulator_video_1.webm");
    Thread.currentThread().interrupt();

    List<Path> generatedFiles = recorder.stop();

    assertThat(generatedFiles).containsExactly(genDir().resolve("emulator_video_1.webm"));
  }

  @Test
  public void stop_interruptedWhileWaitingForClipRotation_interruptsClipRotation()
      throws Exception {
    when(executorService.awaitTermination(anyLong(), any(TimeUnit.class)))
        .thenThrow(new InterruptedException());
    startRecorder();
    writeClip("emulator_video_1.webm");

    var unused = recorder.stop();

    verify(executorService).shutdownNow();
  }

  @Test
  public void stop_interruptedWhileWaitingForClipRotation_restoresInterruptedStatus()
      throws Exception {
    when(executorService.awaitTermination(anyLong(), any(TimeUnit.class)))
        .thenThrow(new InterruptedException());
    startRecorder();
    writeClip("emulator_video_1.webm");

    var unused = recorder.stop();

    assertThat(Thread.interrupted()).isTrue();
  }

  @Test
  public void stop_afterClipRotation_returnsAllClips() throws Exception {
    startRecorder();
    writeClip("emulator_video_1.webm");
    writeClip("emulator_video_2.webm");
    rotationTask.run();

    List<Path> generatedFiles = recorder.stop();

    assertThat(generatedFiles)
        .containsExactly(
            genDir().resolve("emulator_video_1.webm"), genDir().resolve("emulator_video_2.webm"))
        .inOrder();
  }

  @Test
  public void stop_afterClipRotationStartFails_returnsOnlyStartedClips() throws Exception {
    startRecorder();
    writeClip("emulator_video_1.webm");
    failClipStart("emulator_video_2.webm", adbError("start error"));
    rotationTask.run();

    List<Path> generatedFiles = recorder.stop();

    assertThat(generatedFiles).containsExactly(genDir().resolve("emulator_video_1.webm"));
  }

  @Test
  public void clipRotation_stopsCurrentClipBeforeStartingNextClip() throws Exception {
    startRecorder();

    rotationTask.run();

    InOrder inOrder = inOrder(adb);
    inOrder.verify(adb).run(eq("emulator-5554"), aryEq(stopClipArgs), any(Duration.class));
    inOrder
        .verify(adb)
        .run(
            eq("emulator-5554"),
            aryEq(startClipArgs(genDir().resolve("emulator_video_2.webm"))),
            any(Duration.class));
  }

  @Test
  public void clipRotation_recorderStopping_doesNotStartNextClip() throws Exception {
    startRecorder();
    // stop() shuts down the executor before it waits for a clip rotation in progress.
    when(executorService.isShutdown()).thenReturn(true);

    rotationTask.run();

    verify(adb, never())
        .run(
            eq("emulator-5554"),
            aryEq(startClipArgs(genDir().resolve("emulator_video_2.webm"))),
            any(Duration.class));
  }

  @Test
  public void clipRotation_stopCommandFails_doesNotThrow() throws Exception {
    startRecorder();
    failClipStop(new IllegalStateException("stop error"));

    // An exception from the rotation would cancel all later rotations.
    rotationTask.run();
  }

  @Test
  public void start_returnsLaunchTimeAfterFirstClip() throws Exception {
    Instant beforeStartClip = Instant.ofEpochSecond(99);
    Instant afterStartClip = Instant.ofEpochSecond(100);
    AtomicReference<Instant> now = new AtomicReference<>(beforeStartClip);
    when(clock.instant()).thenAnswer(invocation -> now.get());
    when(adb.runShell("localhost:12345", "getprop emulator_port")).thenReturn("5554\n");
    when(adb.run(
            eq("emulator-5554"),
            aryEq(startClipArgs(genDir().resolve("emulator_video_1.webm"))),
            eq(Duration.ofSeconds(10))))
        .thenAnswer(invocation -> {
          now.set(afterStartClip);
          return "";
        });

    RecordStartResult result =
        recorder.start(
            "localhost:12345", "test_id", genDir(), AndroidVideoDecoratorSpec.getDefaultInstance());

    assertThat(result).isEqualTo(RecordStartResult.started(afterStartClip));
  }

  private Path genDir() {
    return tempFolder.getRoot().toPath();
  }

  /** Starts the recorder on the emulator whose console serial is {@code emulator-5554}. */
  private void startRecorder() throws Exception {
    when(adb.runShell("localhost:12345", "getprop emulator_port")).thenReturn("5554\n");
    var unused =
        recorder.start(
            "localhost:12345", "test_id", genDir(), AndroidVideoDecoratorSpec.getDefaultInstance());
  }

  /** Returns the console command which starts recording {@code clip} with the default spec. */
  private static String[] startClipArgs(Path clip) {
    return new String[] {
      "emu",
      "screenrecord",
      "start",
      "--bit-rate",
      "100000",
      "--fps",
      "5",
      "--time-limit",
      "900",
      clip.toString()
    };
  }

  /** Makes the console command which starts the given clip fail with {@code error}. */
  private void failClipStart(String clipFileName, Throwable error) throws Exception {
    when(adb.run(
            eq("emulator-5554"),
            aryEq(startClipArgs(genDir().resolve(clipFileName))),
            any(Duration.class)))
        .thenThrow(error);
  }

  /** Makes the console command which stops a clip fail with {@code error}. */
  private void failClipStop(Throwable error) throws Exception {
    when(adb.run(eq("emulator-5554"), aryEq(stopClipArgs), any(Duration.class))).thenThrow(error);
  }

  private static MobileHarnessException adbError(String message) {
    return new MobileHarnessException(
        AndroidErrorId.ANDROID_ADB_SYNC_CMD_EXECUTION_FAILURE, message);
  }

  /** Writes a non-empty clip file to the gen file dir, as the emulator does. */
  private void writeClip(String fileName) throws Exception {
    Files.write(genDir().resolve(fileName), new byte[] {1, 2, 3});
  }
}
