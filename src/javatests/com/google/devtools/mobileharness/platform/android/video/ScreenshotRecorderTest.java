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
import static java.nio.charset.StandardCharsets.UTF_8;
import static java.util.concurrent.TimeUnit.MILLISECONDS;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.google.common.base.Ticker;
import com.google.common.primitives.Bytes;
import com.google.devtools.deviceinfra.platform.android.lightning.internal.sdk.adb.Adb;
import com.google.devtools.mobileharness.api.model.error.MobileHarnessException;
import com.google.devtools.mobileharness.platform.android.video.AndroidVideoRecorder.RecordStartResult;
import com.google.devtools.mobileharness.shared.util.command.Command;
import com.google.devtools.mobileharness.shared.util.command.CommandResult;
import com.google.devtools.mobileharness.shared.util.command.Timeout;
import com.google.devtools.mobileharness.shared.util.file.local.LocalFileUtil;
import com.google.wireless.qa.mobileharness.shared.proto.spec.decorator.AndroidVideoDecoratorSpec;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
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
import java.util.concurrent.atomic.AtomicLong;
import javax.imageio.ImageIO;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.junit.runners.JUnit4;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.junit.MockitoJUnit;
import org.mockito.junit.MockitoRule;

@RunWith(JUnit4.class)
public final class ScreenshotRecorderTest {

  private static final AndroidVideoDecoratorSpec SPEC =
      AndroidVideoDecoratorSpec.getDefaultInstance();
  private static final Instant START_TIME = Instant.ofEpochSecond(100);

  @Rule public final MockitoRule mocks = MockitoJUnit.rule();
  @Rule public final TemporaryFolder tempFolder = new TemporaryFolder();

  @Mock private Adb adb;
  @Mock private Clock clock;
  @Mock private ScheduledExecutorService executorService;

  @Captor private ArgumentCaptor<Command> commandCaptor;
  @Captor private ArgumentCaptor<Runnable> runnableCaptor;

  private final LocalFileUtil localFileUtil = new LocalFileUtil();
  private final FakeTicker fakeTicker = new FakeTicker();
  private final FakeScheduledFuture<Object> scheduledFuture = new FakeScheduledFuture<>();
  private Path genDir;
  private Path screenshotsDir;
  private ScreenshotRecorder recorder;

  @Before
  public void setUp() throws Exception {
    genDir = tempFolder.getRoot().toPath();
    screenshotsDir = genDir.resolve("screenshots");
    when(executorService.schedule(any(Runnable.class), anyLong(), any(TimeUnit.class)))
        .thenAnswer(invocation -> scheduledFuture);
    when(executorService.awaitTermination(anyLong(), any(TimeUnit.class))).thenReturn(true);
    when(clock.instant()).thenReturn(START_TIME);
    recorder =
        ScreenshotRecorder.createForTesting(adb, localFileUtil, fakeTicker, clock, executorService);
  }

  private static final class FakeTicker extends Ticker {
    private final AtomicLong nanos = new AtomicLong();

    void advance(Duration duration) {
      nanos.addAndGet(duration.toNanos());
    }

    @Override
    public long read() {
      return nanos.get();
    }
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

  private static byte[] createPngBytes(int width, int height, Color color) throws IOException {
    BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
    Graphics2D g2d = image.createGraphics();
    try {
      g2d.setColor(color);
      g2d.fillRect(0, 0, width, height);
    } finally {
      g2d.dispose();
    }
    ByteArrayOutputStream baos = new ByteArrayOutputStream();
    ImageIO.write(image, "png", baos);
    return baos.toByteArray();
  }

  private void stubAdbScreencapBytes(byte[] output) throws Exception {
    stubAdbScreencapBytes(output, /* latency= */ Duration.ZERO);
  }

  /** Stubs screencap to output the given bytes, advancing the fake ticker by the given latency. */
  private void stubAdbScreencapBytes(byte[] output, Duration latency) throws Exception {
    doAnswer(invocation -> {
          fakeTicker.advance(latency);
          Command cmd = invocation.getArgument(0);
          Path stdoutPath = cmd.getStdoutPath().orElseThrow();
          Files.write(stdoutPath, output);
          return mock(CommandResult.class);
        })
        .when(adb)
        .run(any(Command.class));
  }

  /** Runs the most recently scheduled screenshot capture. */
  private void runScheduledCapture() {
    verify(executorService, atLeastOnce())
        .schedule(runnableCaptor.capture(), anyLong(), any(TimeUnit.class));
    runnableCaptor.getValue().run();
  }

  @Test
  public void start_preparesHostDirectoryAndSchedulesFirstCaptureImmediately() throws Exception {
    var unused = recorder.start("localhost:12345", "fake-test-id", genDir, SPEC);

    assertThat(Files.isDirectory(screenshotsDir)).isTrue();
    verify(executorService).schedule(any(Runnable.class), eq(0L), eq(MILLISECONDS));
  }

  @Test
  public void capture_streamsScreenshotFromDevice() throws Exception {
    var unused = recorder.start("localhost:12345", "fake-test-id", genDir, SPEC);
    stubAdbScreencapBytes(createPngBytes(100, 200, Color.RED));

    runScheduledCapture();

    verify(adb).run(commandCaptor.capture());
    Command cmd = commandCaptor.getValue();
    assertThat(cmd.getCommand())
        .containsExactly("adb", "-s", "localhost:12345", "exec-out", "screencap", "-p")
        .inOrder();
    assertThat(cmd.getRedirectStderr()).hasValue(false);
    assertThat(cmd.getStdoutPath()).hasValue(screenshotsDir.resolve(".raw_capture.png"));
    assertThat(cmd.getTimeout().flatMap(Timeout::getPeriod))
        .hasValue(ScreenshotRecorder.CAPTURE_TIMEOUT);
  }

  @Test
  public void capture_warningBeforePng_recordsFrame() throws Exception {
    var unused = recorder.start("device_id", "test_id", genDir, SPEC);
    // On devices with multiple displays, screencap prints a warning before the PNG data.
    stubAdbScreencapBytes(
        Bytes.concat(
            "[Warning] Multiple displays were found, but no display id was specified!\n"
                .getBytes(UTF_8),
            createPngBytes(200, 400, Color.RED)));

    runScheduledCapture();
    fakeTicker.advance(Duration.ofSeconds(1));

    assertThat(recorder.stop())
        .containsExactly(
            screenshotsDir.resolve("ffconcat.txt"),
            screenshotsDir.resolve("screenshot_00000001.jpg"))
        .inOrder();
  }

  @Test
  public void capture_fasterThanMinInterval_waitsForRestOfInterval() throws Exception {
    var unused = recorder.start("device_id", "test_id", genDir, SPEC);
    stubAdbScreencapBytes(createPngBytes(100, 200, Color.RED), Duration.ofMillis(50));

    runScheduledCapture();

    // The next screenshot starts MIN_CAPTURE_INTERVAL after this one started.
    verify(executorService)
        .schedule(
            any(Runnable.class),
            eq(ScreenshotRecorder.MIN_CAPTURE_INTERVAL.minusMillis(50).toMillis()),
            eq(MILLISECONDS));
  }

  @Test
  public void capture_slowerThanMinInterval_schedulesNextCaptureImmediately() throws Exception {
    var unused = recorder.start("device_id", "test_id", genDir, SPEC);
    stubAdbScreencapBytes(
        createPngBytes(100, 200, Color.RED),
        ScreenshotRecorder.MIN_CAPTURE_INTERVAL.plusMillis(100));

    runScheduledCapture();

    // Both the first screenshot and the one after the slow screenshot are scheduled immediately.
    verify(executorService, times(2)).schedule(any(Runnable.class), eq(0L), eq(MILLISECONDS));
  }

  @Test
  public void capture_failure_backsOffBeforeNextCapture() throws Exception {
    doThrow(mock(MobileHarnessException.class)).when(adb).run(any(Command.class));
    var unused = recorder.start("device_id", "test_id", genDir, SPEC);

    runScheduledCapture();

    verify(executorService)
        .schedule(
            any(Runnable.class),
            eq(ScreenshotRecorder.FAILURE_BACKOFF.toMillis()),
            eq(MILLISECONDS));
  }

  @Test
  public void capture_runtimeException_keepsRecording() throws Exception {
    var unused = recorder.start("device_id", "test_id", genDir, SPEC);
    doThrow(new IllegalStateException("unexpected")).when(adb).run(any(Command.class));
    runScheduledCapture();

    // The next screenshot is recorded normally.
    stubAdbScreencapBytes(createPngBytes(200, 400, Color.RED));
    runScheduledCapture();
    fakeTicker.advance(Duration.ofSeconds(1));

    assertThat(recorder.stop())
        .containsExactly(
            screenshotsDir.resolve("ffconcat.txt"),
            screenshotsDir.resolve("screenshot_00000001.jpg"))
        .inOrder();
  }

  @Test
  public void captureAndStop_deduplicatesIdenticalFramesAndWritesFfconcat() throws Exception {
    var unused = recorder.start("device_id", "test_id", genDir, SPEC);
    byte[] redPng = createPngBytes(200, 400, Color.RED);
    byte[] bluePng = createPngBytes(200, 400, Color.BLUE);

    // Frame 1 at t = 0.0s (RED).
    stubAdbScreencapBytes(redPng);
    runScheduledCapture();
    // t = 0.3s: identical RED screenshot, dropped.
    fakeTicker.advance(Duration.ofMillis(300));
    runScheduledCapture();
    // Frame 2 at t = 1.8s (BLUE).
    fakeTicker.advance(Duration.ofMillis(1500));
    stubAdbScreencapBytes(bluePng);
    runScheduledCapture();
    // Stop at t = 2.5s.
    fakeTicker.advance(Duration.ofMillis(700));
    List<Path> result = recorder.stop();

    assertThat(result)
        .containsExactly(
            screenshotsDir.resolve("ffconcat.txt"),
            screenshotsDir.resolve("screenshot_00000001.jpg"),
            screenshotsDir.resolve("screenshot_00000002.jpg"))
        .inOrder();
    assertThat(Files.readString(screenshotsDir.resolve("ffconcat.txt")))
        .isEqualTo(
            """
            ffconcat version 1.0
            file 'screenshot_00000001.jpg'
            duration 1.800000
            file 'screenshot_00000002.jpg'
            duration 0.700000
            file 'screenshot_00000002.jpg'
            """);
    assertThat(Files.exists(screenshotsDir.resolve(".raw_capture.png"))).isFalse();
  }

  @Test
  public void stop_cancelsPendingCaptureAndShutsDownExecutor() throws Exception {
    var unusedStart = recorder.start("device_id", "test_id", genDir, SPEC);

    var unusedStop = recorder.stop();

    assertThat(scheduledFuture.isCancelled()).isTrue();
    verify(executorService).shutdownNow();
  }

  @Test
  public void stop_whenInterrupted_stillFinalizesFfconcat() throws Exception {
    when(executorService.awaitTermination(anyLong(), any(TimeUnit.class)))
        .thenThrow(new InterruptedException());
    var unused = recorder.start("device_id", "test_id", genDir, SPEC);
    stubAdbScreencapBytes(createPngBytes(200, 400, Color.RED));
    runScheduledCapture();
    fakeTicker.advance(Duration.ofSeconds(1));

    List<Path> result = recorder.stop();

    // Thread.interrupted() also clears the restored interrupt flag before reading files below.
    assertThat(Thread.interrupted()).isTrue();
    assertThat(result)
        .containsExactly(
            screenshotsDir.resolve("ffconcat.txt"),
            screenshotsDir.resolve("screenshot_00000001.jpg"))
        .inOrder();
    assertThat(Files.readString(screenshotsDir.resolve("ffconcat.txt")))
        .isEqualTo(
            """
            ffconcat version 1.0
            file 'screenshot_00000001.jpg'
            duration 1.000000
            file 'screenshot_00000001.jpg'
            """);
  }

  @Test
  public void stop_showsLastFrameForAtLeastMinimumDuration() throws Exception {
    var unused = recorder.start("device_id", "test_id", genDir, SPEC);
    stubAdbScreencapBytes(createPngBytes(200, 400, Color.RED));
    runScheduledCapture();
    fakeTicker.advance(Duration.ofMillis(100));

    List<Path> result = recorder.stop();

    assertThat(result).hasSize(2);
    assertThat(Files.readString(screenshotsDir.resolve("ffconcat.txt")))
        .isEqualTo(
            """
            ffconcat version 1.0
            file 'screenshot_00000001.jpg'
            duration 0.500000
            file 'screenshot_00000001.jpg'
            """);
  }

  @Test
  public void captureAndStop_writesDurationsWithMicrosecondPrecision() throws Exception {
    var unused = recorder.start("device_id", "test_id", genDir, SPEC);
    stubAdbScreencapBytes(createPngBytes(200, 400, Color.RED));
    runScheduledCapture();
    fakeTicker.advance(Duration.ofNanos(333_333_333));
    stubAdbScreencapBytes(createPngBytes(200, 400, Color.BLUE));
    runScheduledCapture();
    fakeTicker.advance(Duration.ofSeconds(1));

    List<Path> result = recorder.stop();

    assertThat(result).hasSize(3);
    assertThat(Files.readString(screenshotsDir.resolve("ffconcat.txt")))
        .contains("duration 0.333333\n");
  }

  @Test
  public void capture_afterStop_isDroppedAndNotRescheduled() throws Exception {
    var unused = recorder.start("device_id", "test_id", genDir, SPEC);
    verify(executorService).schedule(runnableCaptor.capture(), anyLong(), any(TimeUnit.class));
    Runnable pendingCapture = runnableCaptor.getValue();
    assertThat(recorder.stop()).isEmpty();
    stubAdbScreencapBytes(createPngBytes(200, 400, Color.RED));

    pendingCapture.run();

    verify(executorService).schedule(any(Runnable.class), anyLong(), any(TimeUnit.class));
    assertThat(Files.exists(screenshotsDir.resolve("screenshot_00000001.jpg"))).isFalse();
    assertThat(Files.exists(screenshotsDir.resolve("ffconcat.txt"))).isFalse();
  }

  @Test
  public void captureAndStop_downscalesLargeAndOddDimensionImagesToEvenJpeg() throws Exception {
    var unused = recorder.start("device_id", "test_id", genDir, SPEC);

    // 1441x2561 RGBA image exceeds max dimension 1280 and has odd dimensions.
    stubAdbScreencapBytes(createPngBytes(1441, 2561, Color.GREEN));
    runScheduledCapture();
    fakeTicker.advance(Duration.ofSeconds(1));
    List<Path> result = recorder.stop();
    assertThat(result).hasSize(2);

    Path jpegPath = screenshotsDir.resolve("screenshot_00000001.jpg");
    assertThat(Files.exists(jpegPath)).isTrue();
    BufferedImage decoded = ImageIO.read(jpegPath.toFile());
    assertThat(decoded).isNotNull();
    assertThat(decoded.getWidth()).isEqualTo(720);
    assertThat(decoded.getHeight()).isEqualTo(1280);
  }

  @Test
  public void captureAndStop_portraitThenLandscapeThenPortrait_letterboxesLandscapeFrame()
      throws Exception {
    var unused = recorder.start("device_id", "test_id", genDir, SPEC);

    stubAdbScreencapBytes(createPngBytes(200, 400, Color.RED));
    runScheduledCapture();
    fakeTicker.advance(Duration.ofSeconds(1));
    stubAdbScreencapBytes(createPngBytes(400, 200, Color.WHITE));
    runScheduledCapture();
    fakeTicker.advance(Duration.ofSeconds(1));
    stubAdbScreencapBytes(createPngBytes(200, 400, Color.GREEN));
    runScheduledCapture();
    fakeTicker.advance(Duration.ofSeconds(1));
    assertThat(recorder.stop()).hasSize(4);

    BufferedImage frame1 = ImageIO.read(screenshotsDir.resolve("screenshot_00000001.jpg").toFile());
    BufferedImage frame2 = ImageIO.read(screenshotsDir.resolve("screenshot_00000002.jpg").toFile());
    BufferedImage frame3 = ImageIO.read(screenshotsDir.resolve("screenshot_00000003.jpg").toFile());
    assertThat(frame1.getWidth()).isEqualTo(200);
    assertThat(frame1.getHeight()).isEqualTo(400);
    assertThat(frame2.getWidth()).isEqualTo(200);
    assertThat(frame2.getHeight()).isEqualTo(400);
    assertThat(frame3.getWidth()).isEqualTo(200);
    assertThat(frame3.getHeight()).isEqualTo(400);

    // 400x200 scaled into 200x400 fills y in [150, 250) with centered top/bottom black bars.
    assertNearBlack(frame2, 100, 75);
    assertNearBlack(frame2, 100, 140);
    assertNearWhite(frame2, 100, 160);
    assertNearWhite(frame2, 100, 200);
    assertNearWhite(frame2, 100, 240);
    assertNearBlack(frame2, 100, 260);
    assertNearBlack(frame2, 100, 325);

    // Rotating back to portrait fills the canvas with zero black bars.
    assertNearGreen(frame3, 0, 0);
    assertNearGreen(frame3, 100, 200);
    assertNearGreen(frame3, 199, 399);
  }

  @Test
  public void captureAndStop_largeSingleAxisPortraitThenLandscape_downscalesAndLetterboxes()
      throws Exception {
    var unused = recorder.start("device_id", "test_id", genDir, SPEC);

    // 1080x2400 exceeds MAX_DIMENSION (1280) on height only -> locked canvas is 576x1280.
    stubAdbScreencapBytes(createPngBytes(1080, 2400, Color.RED));
    runScheduledCapture();
    fakeTicker.advance(Duration.ofSeconds(1));
    // 2400x1080 rotated -> scaled to 576x259 centered at y in [510, 769).
    stubAdbScreencapBytes(createPngBytes(2400, 1080, Color.WHITE));
    runScheduledCapture();
    fakeTicker.advance(Duration.ofSeconds(1));
    assertThat(recorder.stop()).hasSize(3);

    BufferedImage frame1 = ImageIO.read(screenshotsDir.resolve("screenshot_00000001.jpg").toFile());
    BufferedImage frame2 = ImageIO.read(screenshotsDir.resolve("screenshot_00000002.jpg").toFile());
    assertThat(frame1.getWidth()).isEqualTo(576);
    assertThat(frame1.getHeight()).isEqualTo(1280);
    assertThat(frame2.getWidth()).isEqualTo(576);
    assertThat(frame2.getHeight()).isEqualTo(1280);
    assertNearBlack(frame2, 288, 500);
    assertNearWhite(frame2, 288, 520);
    assertNearWhite(frame2, 288, 760);
    assertNearBlack(frame2, 288, 780);
  }

  @Test
  public void captureAndStop_landscapeThenPortrait_pillarboxesPortraitFrame() throws Exception {
    var unused = recorder.start("device_id", "test_id", genDir, SPEC);

    stubAdbScreencapBytes(createPngBytes(400, 200, Color.RED));
    runScheduledCapture();
    fakeTicker.advance(Duration.ofSeconds(1));
    stubAdbScreencapBytes(createPngBytes(200, 400, Color.WHITE));
    runScheduledCapture();
    fakeTicker.advance(Duration.ofSeconds(1));
    assertThat(recorder.stop()).hasSize(3);

    BufferedImage frame2 = ImageIO.read(screenshotsDir.resolve("screenshot_00000002.jpg").toFile());
    assertThat(frame2.getWidth()).isEqualTo(400);
    assertThat(frame2.getHeight()).isEqualTo(200);

    // 200x400 scaled into 400x200 fills x in [150, 250) with centered left/right black bars.
    assertNearBlack(frame2, 75, 100);
    assertNearBlack(frame2, 140, 100);
    assertNearWhite(frame2, 160, 100);
    assertNearWhite(frame2, 200, 10);
    assertNearWhite(frame2, 200, 190);
    assertNearWhite(frame2, 240, 100);
    assertNearBlack(frame2, 260, 100);
    assertNearBlack(frame2, 325, 100);
  }

  @Test
  public void captureAndStop_foldableResize_letterboxesWiderFrameOnLockedCanvas() throws Exception {
    var unused = recorder.start("device_id", "test_id", genDir, SPEC);

    stubAdbScreencapBytes(createPngBytes(200, 400, Color.RED));
    runScheduledCapture();
    fakeTicker.advance(Duration.ofSeconds(1));
    // Same height (400), wider width (400) -> scaled to 200x200 centered at y in [100, 300).
    stubAdbScreencapBytes(createPngBytes(400, 400, Color.WHITE));
    runScheduledCapture();
    fakeTicker.advance(Duration.ofSeconds(1));
    assertThat(recorder.stop()).hasSize(3);

    BufferedImage frame2 = ImageIO.read(screenshotsDir.resolve("screenshot_00000002.jpg").toFile());
    assertThat(frame2.getWidth()).isEqualTo(200);
    assertThat(frame2.getHeight()).isEqualTo(400);
    assertNearBlack(frame2, 100, 90);
    assertNearWhite(frame2, 100, 110);
    assertNearWhite(frame2, 100, 290);
    assertNearBlack(frame2, 100, 310);
  }

  @Test
  public void captureAndStop_sameOddDimensions_fillsCanvasWithoutBlackBars() throws Exception {
    var unused = recorder.start("device_id", "test_id", genDir, SPEC);

    // 5x101 rounds both odd axes down to 4x100; filling avoids black bars from 4/5 scaling.
    stubAdbScreencapBytes(createPngBytes(5, 101, Color.WHITE));
    runScheduledCapture();
    fakeTicker.advance(Duration.ofSeconds(1));
    stubAdbScreencapBytes(createPngBytes(5, 101, Color.GREEN));
    runScheduledCapture();
    fakeTicker.advance(Duration.ofSeconds(1));
    assertThat(recorder.stop()).hasSize(3);

    BufferedImage frame1 = ImageIO.read(screenshotsDir.resolve("screenshot_00000001.jpg").toFile());
    BufferedImage frame2 = ImageIO.read(screenshotsDir.resolve("screenshot_00000002.jpg").toFile());
    assertThat(frame1.getWidth()).isEqualTo(4);
    assertThat(frame1.getHeight()).isEqualTo(100);
    assertNearWhite(frame1, 0, 0);
    assertNearWhite(frame1, 3, 99);
    assertThat(frame2.getWidth()).isEqualTo(4);
    assertThat(frame2.getHeight()).isEqualTo(100);
    assertNearGreen(frame2, 0, 0);
    assertNearGreen(frame2, 3, 99);
  }

  @Test
  public void captureAndStop_minOddDimensions_clampsCanvasToTwoByTwo() throws Exception {
    var unused = recorder.start("device_id", "test_id", genDir, SPEC);

    stubAdbScreencapBytes(createPngBytes(1, 1, Color.WHITE));
    runScheduledCapture();
    fakeTicker.advance(Duration.ofSeconds(1));
    assertThat(recorder.stop()).hasSize(2);

    BufferedImage frame1 = ImageIO.read(screenshotsDir.resolve("screenshot_00000001.jpg").toFile());
    assertThat(frame1.getWidth()).isEqualTo(2);
    assertThat(frame1.getHeight()).isEqualTo(2);
  }

  @Test
  public void captureAndStop_extremeAspectRatioAfterFirstFrame_clampsDrawnDimensionsToAtLeastOne()
      throws Exception {
    var unused = recorder.start("device_id", "test_id", genDir, SPEC);

    stubAdbScreencapBytes(createPngBytes(200, 200, Color.BLUE));
    runScheduledCapture();
    fakeTicker.advance(Duration.ofSeconds(1));
    // Scaled height rounds to 0 (2 * 200/2000 = 0.2) and must clamp to 1px at y = 99.
    stubAdbScreencapBytes(createPngBytes(2000, 2, Color.WHITE));
    runScheduledCapture();
    fakeTicker.advance(Duration.ofSeconds(1));
    // Scaled width rounds to 0 (2 * 200/2000 = 0.2) and must clamp to 1px at x = 99.
    stubAdbScreencapBytes(createPngBytes(2, 2000, Color.WHITE));
    runScheduledCapture();
    fakeTicker.advance(Duration.ofSeconds(1));
    assertThat(recorder.stop()).hasSize(4);

    BufferedImage frame2 = ImageIO.read(screenshotsDir.resolve("screenshot_00000002.jpg").toFile());
    BufferedImage frame3 = ImageIO.read(screenshotsDir.resolve("screenshot_00000003.jpg").toFile());
    assertThat(frame2.getWidth()).isEqualTo(200);
    assertThat(frame2.getHeight()).isEqualTo(200);
    assertNearBlack(frame2, 100, 10);
    assertThat(new Color(frame2.getRGB(100, 99)).getRed()).isGreaterThan(20);
    assertThat(frame3.getWidth()).isEqualTo(200);
    assertThat(frame3.getHeight()).isEqualTo(200);
    assertNearBlack(frame3, 10, 100);
    assertThat(new Color(frame3.getRGB(99, 100)).getRed()).isGreaterThan(20);
  }

  @Test
  public void start_afterStop_resetsLockedCanvasDimensions() throws Exception {
    var unusedFirstStart = recorder.start("device_id", "test_id_1", genDir, SPEC);
    stubAdbScreencapBytes(createPngBytes(200, 400, Color.RED));
    runScheduledCapture();
    fakeTicker.advance(Duration.ofSeconds(1));
    assertThat(recorder.stop()).hasSize(2);

    Path secondGenDir = tempFolder.newFolder("second_run").toPath();
    var unusedSecondStart = recorder.start("device_id", "test_id_2", secondGenDir, SPEC);
    stubAdbScreencapBytes(createPngBytes(400, 200, Color.BLUE));
    runScheduledCapture();
    fakeTicker.advance(Duration.ofSeconds(1));
    assertThat(recorder.stop()).hasSize(2);

    BufferedImage secondRunFrame =
        ImageIO.read(secondGenDir.resolve("screenshots/screenshot_00000001.jpg").toFile());
    assertThat(secondRunFrame.getWidth()).isEqualTo(400);
    assertThat(secondRunFrame.getHeight()).isEqualTo(200);
  }

  @Test
  public void captureAndStop_firstFrameWriteFfconcatFails_secondFrameLocksCanvas()
      throws Exception {
    var unused = recorder.start("device_id", "test_id", genDir, SPEC);

    // Block ffconcat.txt creation so Frame 1 fails during commit after JPEG encoding succeeds.
    Path ffconcatPath = screenshotsDir.resolve("ffconcat.txt");
    Files.createDirectory(ffconcatPath);
    stubAdbScreencapBytes(createPngBytes(200, 400, Color.RED));
    runScheduledCapture();
    Files.delete(ffconcatPath);

    fakeTicker.advance(Duration.ofSeconds(1));
    stubAdbScreencapBytes(createPngBytes(400, 200, Color.RED));
    runScheduledCapture();
    fakeTicker.advance(Duration.ofSeconds(1));
    stubAdbScreencapBytes(createPngBytes(200, 400, Color.WHITE));
    runScheduledCapture();
    fakeTicker.advance(Duration.ofSeconds(1));
    assertThat(recorder.stop()).hasSize(3);

    BufferedImage frame1 = ImageIO.read(screenshotsDir.resolve("screenshot_00000001.jpg").toFile());
    BufferedImage frame2 = ImageIO.read(screenshotsDir.resolve("screenshot_00000002.jpg").toFile());
    assertThat(frame1.getWidth()).isEqualTo(400);
    assertThat(frame1.getHeight()).isEqualTo(200);
    assertThat(frame2.getWidth()).isEqualTo(400);
    assertThat(frame2.getHeight()).isEqualTo(200);
  }

  @Test
  public void stop_whenCaptureFails_returnsEmptyList() throws Exception {
    doThrow(mock(MobileHarnessException.class)).when(adb).run(any(Command.class));
    var unused = recorder.start("device_id", "test_id", genDir, SPEC);
    runScheduledCapture();

    List<Path> result = recorder.stop();

    assertThat(result).isEmpty();
    assertThat(Files.exists(screenshotsDir.resolve("ffconcat.txt"))).isFalse();
  }

  @Test
  public void start_returnsClockInstant() throws Exception {
    RecordStartResult result = recorder.start("device_id", "test_id", genDir, SPEC);

    assertThat(result).isEqualTo(RecordStartResult.started(START_TIME));
  }

  @Test
  public void stop_whenNotStarted_returnsEmptyList() throws Exception {
    assertThat(recorder.stop()).isEmpty();
  }

  private static void assertNearBlack(BufferedImage image, int x, int y) {
    Color pixel = new Color(image.getRGB(x, y));
    assertThat(pixel.getRed()).isLessThan(20);
    assertThat(pixel.getGreen()).isLessThan(20);
    assertThat(pixel.getBlue()).isLessThan(20);
  }

  private static void assertNearWhite(BufferedImage image, int x, int y) {
    Color pixel = new Color(image.getRGB(x, y));
    assertThat(pixel.getRed()).isGreaterThan(200);
    assertThat(pixel.getGreen()).isGreaterThan(200);
    assertThat(pixel.getBlue()).isGreaterThan(200);
  }

  private static void assertNearGreen(BufferedImage image, int x, int y) {
    Color pixel = new Color(image.getRGB(x, y));
    assertThat(pixel.getRed()).isLessThan(40);
    assertThat(pixel.getGreen()).isGreaterThan(200);
    assertThat(pixel.getBlue()).isLessThan(40);
  }
}
