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

package com.google.devtools.mobileharness.infra.controller.device;

import static com.google.common.base.Preconditions.checkArgument;
import static com.google.devtools.mobileharness.api.model.error.MobileHarnessExceptions.check;
import static com.google.devtools.mobileharness.shared.util.error.MoreThrowables.shortDebugStackTrace;
import static java.util.concurrent.TimeUnit.MINUTES;
import static java.util.concurrent.TimeUnit.SECONDS;

import com.google.common.annotations.VisibleForTesting;
import com.google.common.base.Joiner;
import com.google.common.eventbus.EventBus;
import com.google.common.flogger.FluentLogger;
import com.google.devtools.common.metrics.stability.converter.ErrorModelConverter;
import com.google.devtools.common.metrics.stability.model.proto.ExceptionProto.ExceptionDetail;
import com.google.devtools.mobileharness.api.model.allocation.Allocation;
import com.google.devtools.mobileharness.api.model.constant.DeviceProperty;
import com.google.devtools.mobileharness.api.model.error.InfraErrorId;
import com.google.devtools.mobileharness.api.model.error.MobileHarnessException;
import com.google.devtools.mobileharness.api.model.lab.DeviceId;
import com.google.devtools.mobileharness.api.model.proto.Device.DeviceStatus;
import com.google.devtools.mobileharness.api.model.proto.Device.DeviceStatusWithTimestamp;
import com.google.devtools.mobileharness.api.model.proto.Device.PostTestDeviceOp;
import com.google.devtools.mobileharness.api.model.proto.Test.TestResult;
import com.google.devtools.mobileharness.api.testrunner.device.cache.ContainerDeviceCache;
import com.google.devtools.mobileharness.api.testrunner.device.cache.DeviceCacheManager;
import com.google.devtools.mobileharness.infra.controller.device.config.ApiConfig;
import com.google.devtools.mobileharness.infra.controller.device.external.ExternalDeviceManager;
import com.google.devtools.mobileharness.infra.controller.device.external.ExternalDeviceManager.DeviceReservation;
import com.google.devtools.mobileharness.infra.controller.device.faileddevice.FailedDeviceTable;
import com.google.devtools.mobileharness.infra.controller.device.util.DeviceIdUtil;
import com.google.devtools.mobileharness.infra.controller.device.util.DeviceRebootUtil;
import com.google.devtools.mobileharness.infra.controller.test.event.TestExecutionEndedEvent;
import com.google.devtools.mobileharness.infra.controller.test.model.TestExecutionResult;
import com.google.devtools.mobileharness.shared.util.error.MoreThrowables;
import com.google.devtools.mobileharness.shared.util.flags.Flags;
import com.google.devtools.mobileharness.shared.util.logging.MobileHarnessLogTag;
import com.google.devtools.mobileharness.shared.util.message.StrPairUtil;
import com.google.devtools.mobileharness.shared.util.time.Sleeper;
import com.google.wireless.qa.mobileharness.shared.api.annotation.RetainDeviceInfoAnnotation;
import com.google.wireless.qa.mobileharness.shared.api.device.Device;
import com.google.wireless.qa.mobileharness.shared.api.device.DeviceFactory;
import com.google.wireless.qa.mobileharness.shared.constant.Dimension;
import com.google.wireless.qa.mobileharness.shared.controller.event.LocalDeviceChangeEvent;
import com.google.wireless.qa.mobileharness.shared.controller.event.LocalDeviceErrorEvent;
import com.google.wireless.qa.mobileharness.shared.controller.stat.DeviceStat;
import com.google.wireless.qa.mobileharness.shared.proto.Common.StrPair;
import com.google.wireless.qa.mobileharness.shared.util.DeviceUtil;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import javax.annotation.Nullable;
import javax.annotation.concurrent.GuardedBy;

/** A runnable class representing the life cycle of a device. */
public class LocalDeviceRunner implements TestExecutor, Runnable {

  private static final FluentLogger logger = FluentLogger.forEnclosingClass();

  /** Total instance number of this class. */
  private static final AtomicInteger runnerCount = new AtomicInteger(0);

  /** Returns the thread number of the instances of this class. */
  public static int getRunnerCount() {
    return runnerCount.get();
  }

  /** Ask the DeviceInfoManager to keep the device info for this long. */
  public static final Duration DEVICE_INFO_REMOVE_DELAY = Duration.ofMinutes(5L);

  /** Expire time of the runner. Will kill it if any operation(except running test) exceeds this. */
  @VisibleForTesting static final Duration RUNNER_EXPIRE = Duration.ofMinutes(5);

  /** Will interrupt the runner repeatedly by the interval if it was canceled. */
  @VisibleForTesting static final Duration RUNNER_INTERRUPT_INTERVAL = Duration.ofMinutes(20);

  /**
   * Expire time of the tear down process. Will kill the tear down process if any operation(except
   * running test) exceeds this. Deadline of postDeviceChangeEvent before device tear down is 1 min,
   * and extend another 2 mins to make sure device tear down and reboot complete. b/32101092
   */
  private static final Duration TEAR_DOWN_EXPIRE = Duration.ofMinutes(3);

  private static final Duration WAIT_IDLE_IN_EXTERNAL_DEVICE_MANAGER_EXPIRE =
      Duration.ofSeconds(10);

  /** Wait interval when the runner is idle. */
  private static final Duration WAIT_INTERVAL = Duration.ofSeconds(10);

  /** The device property to store reservation id. */
  private static final String DEVICE_PROPERTY_RESERVATION_ID = "reservation_id";

  /** The device controlled by this runner. */
  private final Device device;

  /** Device stat statistic data. */
  private final DeviceStat deviceStat;

  /** Config read from file. */
  private final ApiConfig apiConfig;

  private final DeviceRebootUtil deviceRebootUtil;

  // TODO: Reduces the boolean fields and use a DeviceStatus enum field instead.
  /** Whether the device is ready. */
  private volatile boolean initialized = false;

  /** Whether the current thread is running. */
  private volatile boolean running = false;

  /** Whether the current thread is canceled, which means it should stop as quickly as possible. */
  private volatile boolean cancelled = false;

  /** Whether the current thread is tearing down. */
  private volatile boolean tearingDown = false;

  /** The end time for the latest allocation, or null if the device is not allocated. */
  private volatile Instant allocationEndTime = null;

  /**
   * Whether the device is under checking ({@code checkDevice} or {@code preAllocationCheckDevice})
   * or being prepared on request.
   */
  private final AtomicBoolean checking = new AtomicBoolean(false);

  /** Whether an external request asked this runner to re-prepare the device. */
  private volatile boolean prepareRequested = false;

  /** The running test on this device. */
  @Nullable private volatile LocalDeviceTestExecutor test = null;

  /** Expire time of this running. */
  private volatile Instant expireTime;

  /** The last time when the device status is check. */
  private volatile Instant lastCheckDeviceTime;

  /** clock for getting the current system time. */
  private final Clock clock;

  private final Sleeper sleeper;

  /**
   * Wait interval when the runner is idle. It is at least 1 ms, because it is passed to {@link
   * Object#wait(long)} in milliseconds and {@code wait(0)} waits forever.
   */
  private final Duration waitInterval;

  /** Multiple event buses to handle events in different scopes with different handlers. */
  private final EventBus globalInternalBus;

  /**
   * Guards test reservation, remote allocation and the start of a prepare on request, and wakes up
   * the idle runner thread when a test is reserved.
   *
   * <p>It is private, unlike the monitor of this runner, so that other classes cannot hold it or
   * wait on it.
   */
  private final Object stateLock = new Object();

  private final Object interruptLock = new Object();

  @GuardedBy("interruptLock")
  @Nullable
  private Thread runningThread;

  @GuardedBy("interruptLock")
  @Nullable
  private Instant lastInterruptTime;

  private final ExternalDeviceManager externalDeviceManager;
  private final ContainerDeviceCache containerDeviceCache;

  /** Whether the lab is draining, in which case requests to prepare the device are dropped. */
  private final BooleanSupplier labDraining;

  /**
   * Creates a new device runner.
   *
   * @param deviceId The ID of the device
   * @param type device type, which should be a sub-class of {@code BaseDevice}
   * @param globalInternalBus eventBus to receive device events
   * @param stat statistic module for collecting device statistic
   * @param externalDeviceManager the external device manager that the runner reserves the device
   *     from
   * @param labDraining whether the lab is draining. The runner calls it each time it has a pending
   *     prepare request, from its own thread, so it must be cheap, thread-safe and non-blocking
   * @throws com.google.devtools.mobileharness.api.model.error.MobileHarnessException if fails to
   *     create the runner
   */
  public LocalDeviceRunner(
      DeviceId deviceId,
      Class<? extends Device> type,
      EventBus globalInternalBus,
      DeviceStat stat,
      ExternalDeviceManager externalDeviceManager,
      BooleanSupplier labDraining)
      throws MobileHarnessException {
    apiConfig = ApiConfig.getInstance();

    DeviceInfoManager.getInstance()
        .add(deviceId, apiConfig, type.isAnnotationPresent(RetainDeviceInfoAnnotation.class));

    this.device = new DeviceFactory().createDevice(type, deviceId.controlId());
    DeviceIdUtil.addDeviceIdAndClassNameToDimension(deviceId, this.device);
    this.deviceStat = stat;
    deviceStat.onShowUp();
    clock = Clock.systemUTC();
    sleeper = Sleeper.defaultSleeper();
    waitInterval = WAIT_INTERVAL;
    extendExpireTime();
    this.globalInternalBus = globalInternalBus;
    this.deviceRebootUtil = new DeviceRebootUtil();
    this.externalDeviceManager = externalDeviceManager;
    this.containerDeviceCache = ContainerDeviceCache.getInstance();
    this.labDraining = labDraining;
  }

  /** Creates a new device runner. For test only. */
  @VisibleForTesting
  LocalDeviceRunner(
      DeviceId deviceId,
      Device device,
      DeviceStat stat,
      ApiConfig apiConfig,
      Clock clock,
      Sleeper sleeper,
      Thread runningThread,
      ExternalDeviceManager externalDeviceManager,
      ContainerDeviceCache containerDeviceCache,
      Duration waitInterval,
      EventBus globalInternalBus,
      BooleanSupplier labDraining) {
    checkArgument(waitInterval.toMillis() > 0, "waitInterval must be at least 1ms");
    this.device = device;
    DeviceIdUtil.addDeviceIdAndClassNameToDimension(deviceId, this.device);
    this.deviceStat = stat;
    this.apiConfig = apiConfig;
    this.clock = clock;
    this.sleeper = sleeper;
    this.waitInterval = waitInterval;
    this.runningThread = runningThread;

    running = true;
    initialized = true;
    extendExpireTime();

    this.globalInternalBus = globalInternalBus;
    this.deviceRebootUtil = new DeviceRebootUtil();
    this.externalDeviceManager = externalDeviceManager;
    this.containerDeviceCache = containerDeviceCache;
    this.labDraining = labDraining;
  }

  @Override
  public final void run() {
    running = true; // Must be the first line of run().
    synchronized (interruptLock) {
      runningThread = Thread.currentThread();
    }

    MobileHarnessLogTag.addTag(MobileHarnessLogTag.DEVICE_ID, device.getDeviceId());

    boolean needReboot = false;

    runnerCount.incrementAndGet();
    DeviceReservation deviceReservation = null;
    try {

      logger.atInfo().log("Started");
      boolean isDeviceConfigSynced =
          apiConfig.waitUntilDeviceConfigSynced(device.getDeviceId(), Duration.ofMinutes(5));
      if (isDeviceConfigSynced) {
        logger.atInfo().log("Device config is synced");
      } else {
        logger.atWarning().log("Device config is not synced");
      }
      extendExpireTime(Duration.ofDays(1));
      try {
        deviceReservation =
            externalDeviceManager.reserveDevice(
                device.getDeviceId(),
                device.getClass().getSimpleName(),
                device.getDeviceTypes(),
                Duration.ofDays(1).minusMinutes(1));
      } catch (MobileHarnessException e) {
        if (e.getErrorId() == InfraErrorId.LAB_EXTERNAL_DEVICE_MANAGER_DEVICE_UNAVAILABLE_IN_TF
            || e.getErrorId()
                == InfraErrorId.LAB_EXTERNAL_DEVICE_MANAGER_RESERVE_RPC_DEADLINE_EXCEEDED) {
          transformToFailedDevice();
        }
        throw e;
      }
      prepareDevice();
      // Release the reservation if it can be successfully initialized.
      if (deviceReservation != null) {
        deviceReservation.close();
        deviceReservation = null;
      }

      // Keeps running until interrupted.
      while (isReady()) {
        extendExpireTime();
        try {
          try {
            // Try to reserve device for 5 seconds. Even it failed, we can try in another iteration.
            deviceReservation =
                externalDeviceManager.reserveDevice(
                    device.getDeviceId(),
                    device.getClass().getSimpleName(),
                    device.getDeviceTypes(),
                    Duration.ofSeconds(5));
          } catch (MobileHarnessException e) {
            if (e.getErrorId() == InfraErrorId.LAB_EXTERNAL_DEVICE_MANAGER_DEVICE_UNAVAILABLE_IN_TF
                || e.getErrorId()
                    == InfraErrorId.LAB_EXTERNAL_DEVICE_MANAGER_RESERVE_RPC_DEADLINE_EXCEEDED
                || e.getErrorId()
                    == InfraErrorId.LAB_EXTERNAL_DEVICE_MANAGER_RESERVE_FAIL_WHEN_DRAIN) {
              // Need to quit the loop for fatal errors or when it's draining.
              throw e;
            }
            // Otherwise, just log the warning and retry the reservation in the next iteration.
            logger.atWarning().withCause(e).log(
                "Failed to reserve device %s.", device.getDeviceId());
          }
          if (deviceReservation != null) {
            if (!deviceReservation.getReservationId().isEmpty()) {
              device
                  .info()
                  .properties()
                  .put(DEVICE_PROPERTY_RESERVATION_ID, deviceReservation.getReservationId());
            }

            // Check if the device is allocated before checking the device state. This will prevent
            // devices allocated for remote use from cleaning up or interfering with the remote
            // usage.
            if (!isAllocated()) {
              // Core step 1 of the loop: the periodical device check. It runs Device.checkDevice()
              // once check_device_interval has passed since the last check, and returns immediately
              // otherwise.
              boolean deviceChanged = checkDevice();

              if (deviceChanged) {
                postDeviceChangeEvent("changed detected");
              }
            }

            boolean testRan = test != null;
            if (testRan) {
              deviceReservation.markRunningTest();

              // Core step 2 of the loop: runs the test reserved on this device. It blocks until the
              // test finishes, so this single call is where the runner spends the whole test.
              boolean needRebootAfterTest = checkNRunTest();

              if (needRebootAfterTest) {
                needReboot = true;
              }
            }

            // Core step 3 of the loop: prepares the device at most once in this iteration, after
            // the test if one has run, or on request if the device is idle. `testRan` is recorded
            // before the test because checkNRunTest() clears `test` when the test finishes.
            mayPrepareDevice(testRan, needReboot);
          }
        } finally {
          device.info().properties().remove(DEVICE_PROPERTY_RESERVATION_ID);
        }
        if (!isReady()) {
          break;
        }
        // Release the reservation if there's another round of iteration.
        if (deviceReservation != null) {
          deviceReservation.close();
          deviceReservation = null;
        }
        extendExpireTime();
        synchronized (stateLock) {
          stateLock.wait(waitInterval.toMillis());
        }
      }
    } catch (InterruptedException e) {
      if (test != null) {
        logger.atInfo().withCause(e).log(
            "Need to reboot the device(if applicable) "
                + "because the device is interrupted when running test");
        needReboot = true;
      } else {
        // Does not print stack trace of InterruptedException since we don't want to print error
        // when normally exiting a server.
        logger.atInfo().log("Device interrupted. No test running at the moment.");
      }
    } catch (Throwable e) {
      logger.atSevere().withCause(e).log("FATAL ERROR");
      needReboot = true;
    } finally {
      // It is for avoiding the thread interrupted when the device is still tear down or reboot.
      // b/30105986.
      tearingDown = true;
      extendExpireTime(TEAR_DOWN_EXPIRE);
      // In case the execution of the latter logic takes too long, sets cancelled to let
      // LocalDeviceManager know the device is down.
      cancelled = true;

      postDeviceChangeEvent("dying");

      // It is safe to tear down the device now.
      // Create a device reservation if there is no existing deviceReservation.
      try (DeviceReservation ignored =
          deviceReservation != null
              ? deviceReservation
              : externalDeviceManager.reserveDevice(
                  device.getDeviceId(),
                  device.getClass().getSimpleName(),
                  device.getDeviceTypes(),
                  Duration.between(clock.instant(), expireTime))) {
        device.tearDown();

        needReboot = needReboot && !disableDeviceReboot();

        try {
          if ((forceDeviceRebootAfterTest() || needReboot) && device.canReboot()) {
            // Reboots the device, tries to recovery.
            logger.atInfo().log("Rebooting device");
            device.reboot();
            deviceStat.onReboot();
            logger.atInfo().log("Rebooted");
          }
        } catch (Exception e) {
          // Catches all exceptions to make sure we will decrease the runnerCount.
          logger.atWarning().withCause(e).log("Failed to reboot device");
          if (MoreThrowables.isInterruption(e)) {
            Thread.currentThread().interrupt();
          }
        }
      } catch (Exception e) {
        postDeviceErrorEvent(e);
        // Catches all exceptions to make sure we will decrease the runnerCount.
        logger.atWarning().withCause(e).log("Failed to stop device");
        if (MoreThrowables.isInterruption(e)) {
          Thread.currentThread().interrupt();
        }
      }
      tearingDown = false;
      runnerCount.decrementAndGet();
      running = false;
      deviceStat.onDie();

      // Another runner for the same device might be created, delay the removal so that other
      // runners have the opportunity to get device properties.
      DeviceInfoManager.getInstance().removeDelayed(device.getDeviceId(), DEVICE_INFO_REMOVE_DELAY);

      logger.atInfo().log("Stopped");

      synchronized (interruptLock) {
        runningThread = null;
      }
    }
  }

  /** Returns whether this device is available for running new test. */
  public boolean isAvailable() {
    boolean isAvailable = isReady() && test == null && !isPrepping() && !isAllocated();
    if (!isAvailable) {
      logger.atInfo().atMostEvery(10, SECONDS).log(
          "Device %s is NOT available: isReady=%s, test=%s, isPrepping=%s, isAllocated=%s",
          device.getDeviceId(),
          isReady(),
          test == null ? "null" : test.getTestRunner().getTestExecutionUnit().locator(),
          isPrepping(),
          isAllocated());
    }
    return isAvailable;
  }

  /**
   * Returns whether the device is available in the external device manager (e.g., Tradefed).
   *
   * <p>Both {@link ExternalDeviceManager.DeviceStatus#IDLE} and {@link
   * ExternalDeviceManager.DeviceStatus#RESERVED_BY_MH} indicate that the device is available in
   * external DM from MobileHarness's perspective:
   *
   * <ul>
   *   <li>{@code IDLE}: The device is completely unallocated in the external DM and ready for MH to
   *       reserve.
   *   <li>{@code RESERVED_BY_MH}: The external DM has already allocated or reserved this device
   *       specifically for MobileHarness (either during an active test, across reservations, or
   *       during the transition period after reservation release). From the external DM's
   *       perspective, MobileHarness owns and has permission to use this device.
   * </ul>
   *
   * <p>When the external DM reports {@code RELEASING_BY_MH}, {@code RESERVED_BY_EXTERNAL_DM},
   * {@code UNAVAILABLE}, or {@code UNKNOWN}, the device is considered unavailable/prepping in
   * external DM.
   */
  private boolean isAvailableOrReservedByMhInExternalDeviceManager(boolean realtimeQuery) {
    ExternalDeviceManager.DeviceStatus deviceStatus =
        externalDeviceManager.getDeviceStatus(
            device.getDeviceId(),
            device.getClass().getSimpleName(),
            device.getDeviceTypes(),
            realtimeQuery);
    boolean isAvailableOrReservedByMh =
        deviceStatus.equals(ExternalDeviceManager.DeviceStatus.IDLE)
            || deviceStatus.equals(ExternalDeviceManager.DeviceStatus.RESERVED_BY_MH);
    if (!isAvailableOrReservedByMh) {
      logger.atInfo().atMostEvery(10, SECONDS).log(
          "Device %s is NOT available or reserved by MH in external device manager:"
              + " deviceStatus=%s, realtimeQuery=%s",
          device.getDeviceId(), deviceStatus, realtimeQuery);
    }
    return isAvailableOrReservedByMh;
  }

  /**
   * Waits for the device to be available in the external device manager.
   *
   * <p>We allow the {@code RESERVED_BY_MH} state due to a race condition: MH's background runner
   * loop periodically reserves the device in the external DM. If a test allocation occurs
   * simultaneously, the device state might still be cached as {@code RESERVED_BY_MH}. Since
   * MobileHarness itself owns the reservation, it is safe to proceed.
   *
   * <p>The cached status may lag behind the real-time status in the external DM (e.g., Tradefed's
   * bulk device status is refreshed every 60 seconds), so a non-available cached status is verified
   * with a real-time query before waiting for the next check.
   *
   * @return whether the device is IDLE or RESERVED_BY_MH in external device manager
   */
  private boolean waitIdleInExternalDeviceManager(Duration timeout) {
    Instant expireTime = clock.instant().plus(timeout);
    while (clock.instant().isBefore(expireTime)) {
      if (isAvailableOrReservedByMhInExternalDeviceManager(/* realtimeQuery= */ false)
          || isAvailableOrReservedByMhInExternalDeviceManager(/* realtimeQuery= */ true)) {
        return true;
      }
      try {
        sleeper.sleep(Duration.ofSeconds(1));
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
        return false;
      }
    }
    return false;
  }

  /** Returns whether the current device is still alive. */
  @Override
  public boolean isAlive() {
    boolean isAlive =
        running
            && !cancelled
            && expireTime.isAfter(clock.instant())
            && !Thread.currentThread().isInterrupted();
    if (!isAlive) {
      logger.atInfo().atMostEvery(10, SECONDS).log(
          "Device %s is NOT alive: running=%s, cancelled=%s, expireTime=%s, isInterrupted=%s",
          device.getDeviceId(),
          running,
          cancelled,
          expireTime,
          Thread.currentThread().isInterrupted());
    }
    return isAlive;
  }

  /** Returns whether this device is ready. */
  public boolean isReady() {
    boolean isAlive = isAlive();
    boolean isReady = initialized && isAlive;
    if (!isReady) {
      logger.atInfo().atMostEvery(10, SECONDS).log(
          "Device %s is NOT ready: initialized=%s, isAlive=%s",
          device.getDeviceId(), initialized, isAlive);
    }
    return isReady;
  }

  /** Returns whether this device is preparing. */
  public boolean isPrepping() {
    boolean isPrepping =
        device.isPrepping()
            || !device.getDimension(Dimension.Name.ALERT_LAB_DISK_USABLE_SIZE).isEmpty()
            || !device.getDimension(Dimension.Name.CLOUDRPC_FAILURE).isEmpty()
            || !device.getDimension(Dimension.Name.GCS_FAILURE).isEmpty()
            || !device.getDimension(Dimension.Name.LAB_FILE_SYSTEM_IO_ERROR).isEmpty()
            || !isAvailableOrReservedByMhInExternalDeviceManager(/* realtimeQuery= */ false);
    if (isPrepping) {
      logger.atInfo().atMostEvery(10, SECONDS).log(
          "Device %s is PREPPING: Device.isPrepping=%s,"
              + " isAvailableOrReservedByMhInExternalDeviceManager=%s,"
              + " alert_lab_disk_usable_size=%s, cloudrpc_failure=%s, gcs_failure=%s,"
              + " lab_file_system_io_error=%s",
          device.getDeviceId(),
          device.isPrepping(),
          isAvailableOrReservedByMhInExternalDeviceManager(/* realtimeQuery= */ false),
          device.getDimension(Dimension.Name.ALERT_LAB_DISK_USABLE_SIZE),
          device.getDimension(Dimension.Name.CLOUDRPC_FAILURE),
          device.getDimension(Dimension.Name.GCS_FAILURE),
          device.getDimension(Dimension.Name.LAB_FILE_SYSTEM_IO_ERROR));
    }
    return isPrepping;
  }

  /** Returns whether the current thread is stopped. */
  public boolean isStopped() {
    return !running;
  }

  /** Returns whether the current runner thread is canceled. */
  public boolean isCancelled() {
    return cancelled;
  }

  /** Returns whether the device is in tear down process. */
  public boolean isTearingDown() {
    return tearingDown && expireTime.isAfter(clock.instant());
  }

  @SuppressWarnings("Interruption")
  /* Tries to stop the current device runner. It will be stopped as quickly as possible. */
  public void cancel() {
    synchronized (interruptLock) {
      if (!cancelled) {
        logger.atInfo().log("Stopping device runner...");
        cancelled = true;
      }
      if (!isTearingDown()) {
        if (lastInterruptTime == null) {
          lastInterruptTime = clock.instant();
        } else if (lastInterruptTime.isBefore(clock.instant().minus(RUNNER_INTERRUPT_INTERVAL))
            && runningThread != null) {
          logger.atInfo().log(
              "The device runner %s was not killed after being canceled for %s minutes, try to"
                  + " interrupt it again. stack_trace=%s",
              runningThread.getName(),
              RUNNER_INTERRUPT_INTERVAL.toMinutes(),
              shortDebugStackTrace(runningThread, /* maxLength= */ 0));
          // b/191837695 to try to interrupt a timeout thread repeatedly to prevent some logic from
          // eating the InterruptException.
          runningThread.interrupt();
          lastInterruptTime = clock.instant();
        }
      }
    }
  }

  @Override
  public void cancel(LocalDeviceTestExecutor test) {
    synchronized (stateLock) {
      if (this.test != test) {
        logger.atWarning().log(
            "Current device is not running test %s, skip canceling",
            test.getTestRunner().getTestExecutionUnit().locator());
      } else {
        logger.atInfo().log(
            "Stopping device runner with test %s...",
            test.getTestRunner().getTestExecutionUnit().locator());
        cancelled = true;
      }
    }
  }

  /** Returns the device which is associated with this runner. */
  @Override
  public Device getDevice() {
    return device;
  }

  /** Gets status of a device. */
  public DeviceStatus getDeviceStatus() {
    DeviceStatus status = DeviceStatus.DYING;
    if (isAlive()) {
      if (!isReady()) {
        status = DeviceStatus.INIT;
      } else if (isAvailable()) {
        status = DeviceStatus.IDLE;
      } else if (isPrepping()) {
        status = DeviceStatus.PREPPING;
      } else {
        status = DeviceStatus.BUSY;
      }
    }
    return status;
  }

  /** Gets status of a device. Will also record the timestamp of the status. */
  public DeviceStatusWithTimestamp getDeviceStatusWithTimestamp() {
    return DeviceStatusWithTimestamp.newBuilder()
        .setStatus(getDeviceStatus())
        .setTimestampMs(clock.instant().toEpochMilli())
        .build();
  }

  @Override
  public void reserve(LocalDeviceTestExecutor test) throws MobileHarnessException {
    synchronized (stateLock) {
      // Check under lock, as tryAcquireForPrepareRequest() marks the device as not ready, so a test
      // cannot be reserved on a device that is being prepared on request.
      check(isReady(), InfraErrorId.DM_RESERVE_NON_READY_DEVICE, () -> "Device is not ready");
      if (!waitIdleInExternalDeviceManager(WAIT_IDLE_IN_EXTERNAL_DEVICE_MANAGER_EXPIRE)) {
        throw new MobileHarnessException(
            InfraErrorId.DM_RESERVE_NON_DUAL_STACK_READY_DEVICE,
            String.format("Device %s is not idle in the dual stack DM", device.getDeviceId()));
      }
      if (this.test == null) {
        this.test = test;
      } else {
        throw new MobileHarnessException(
            InfraErrorId.DM_RESERVE_BUSY_DEVICE,
            String.format(
                "Device is not available with test %s, can not add new test %s",
                this.test.getTestRunner().getTestExecutionUnit().locator(),
                test.getTestRunner().getTestExecutionUnit().locator()));
      }

      if (Flags.enableCachingReservedDevice.getNonNull()) {
        containerDeviceCache.cache(
            device.getDeviceControlId(),
            device.getClass().getSimpleName(),
            ChronoUnit.YEARS.getDuration());
      }

      logger.atInfo().log(
          "Reserved to test %s", test.getTestRunner().getTestExecutionUnit().locator());
      stateLock.notifyAll();
    }
  }

  /**
   * Sets the end time of the current allocation.
   *
   * <p>A time in the future will reserve the device. Set to {@link Instant#EPOCH} to immediately
   * deallocate.
   *
   * <p>An allocation checks that the device is ready and sets the end time under {@link
   * #stateLock}, so it may wait while {@link #reserve(LocalDeviceTestExecutor)} holds the lock. If
   * the device is not ready, e.g., because it is being prepared on request, it throws {@code
   * DM_ALLOCATE_NON_READY_DEVICE} and doesn't set the end time. A deallocation doesn't take the
   * lock and always succeeds.
   *
   * @throws InterruptedException if the current thread is interrupted. If it is interrupted before
   *     the device is checked, e.g., while it waits for the lock, the end time is not set
   */
  public void reserve(Instant allocationEndTime)
      throws InterruptedException, MobileHarnessException {
    if (allocationEndTime.equals(Instant.EPOCH)) {
      // It's deallocated. A prepare request deferred by the allocation runs in a later iteration.
      this.allocationEndTime = allocationEndTime;
      postDeviceChangeEvent("Deallocated.");
      return;
    }
    synchronized (stateLock) {
      // isReady() is also false on an interrupted thread, which must stay an interrupt instead of
      // becoming DM_ALLOCATE_NON_READY_DEVICE. Check it under lock, as entering the lock can't be
      // interrupted.
      if (Thread.interrupted()) {
        throw new InterruptedException("Interrupted while allocating the device");
      }
      // Check and set under lock, as tryAcquireForPrepareRequest() does, so an allocation cannot
      // succeed on a device that is being prepared on request.
      check(
          isReady(),
          InfraErrorId.DM_ALLOCATE_NON_READY_DEVICE,
          () -> "Device is not ready, cannot allocate it");
      this.allocationEndTime = allocationEndTime;
    }
    if (checking.compareAndSet(false, true)) {
      try {
        logger.atInfo().log("Start preAllocationCheck");
        device.preAllocationCheckDevice();
        logger.atInfo().log("Finished preAllocationCheck");
      } finally {
        checking.set(false);
      }
    } else {
      // Usually a periodical checkDevice(). A prepare on request also holds the flag, but the
      // isReady() check above rejects allocations during it, so it can only be the short window
      // after the prepare has finished and before the flag is released. The allocation still takes
      // effect.
      logger.atInfo().log(
          "The device is being checked or prepared on request, skip preAllocationCheck");
    }
  }

  /**
   * Requests the runner to prepare the device again.
   *
   * <p>This method only records the request and returns. It does not wait for the prepare, and it
   * does not report when the prepare starts or finishes. It does not wake up the runner either: the
   * runner thread checks the request in its next loop iteration and prepares the device once the
   * device is idle, i.e., it is ready, has no test, is not remotely allocated and is not being
   * pre-allocation checked. Until then the request stays pending. The request is lost if the runner
   * stops first, and it is dropped if the lab is draining.
   *
   * <p>The request is cleared when a prepare starts. So any number of requests made before a
   * prepare starts are served by that one prepare, which may also be a prepare after a test. A
   * request made while a prepare is running leads to one more prepare.
   *
   * <p>This method can be called from any thread and doesn't block.
   *
   * <p>It doesn't check the device type. Callers should use {@code
   * LocalDeviceManager#requestPrepareDevices}, which skips devices that must not be prepared on
   * request, such as a {@code FailedDevice}.
   */
  public void requestPrepare() {
    prepareRequested = true;
  }

  /** Gets the current running test. */
  @Nullable
  @Override
  public LocalDeviceTestExecutor getTest() {
    return test;
  }

  /** Initializes the device. If fails, will set {@link #initialized} to false. */
  @VisibleForTesting
  @SuppressWarnings("LogAndThrow")
  void prepareDevice() throws InterruptedException, MobileHarnessException {
    // Clear at the start so requests arriving during prepare() trigger another prepare afterwards.
    prepareRequested = false;
    // Initializes the device.
    logger.atInfo().log("Initializing...");
    try {
      extendExpireTime(device.getPrepareTimeout());
      device.prepare();
      updateExtraDimensions();
    } catch (MobileHarnessException | InterruptedException e) {
      logger.atWarning().withCause(e).log("Failed to initialize device");
      initialized = false;
      postDeviceErrorEvent(e);
      transformToFailedDevice();
      throw e;
    }
    initialized = true;
    lastCheckDeviceTime = clock.instant();
    deviceStat.onReady();
    extendExpireTime();
    // Sort dimensions for easier manual scanning.
    List<StrPair> dimensions = new ArrayList<>(device.getDimensions());
    StrPairUtil.sort(dimensions);
    logger.atInfo().log(
        "Initialized:"
            + "\n---------- Owners ----------\n%s"
            + "\n---------- Executors ----------\n%s"
            + "\n---------- Dimensions ----------\n%s"
            + "\n---------- Types ----------\n%s"
            + "\n---------- Drivers ----------\n%s"
            + "\n---------- Decorators ----------\n%s",
        Joiner.on("\n").join(apiConfig.getOwners(device.getDeviceControlId())),
        Joiner.on("\n").join(apiConfig.getExecutors(device.getDeviceControlId())),
        StrPairUtil.convertCollectionToString(dimensions, ": ", "\n"),
        Joiner.on("\n").join(device.getDeviceTypes()),
        Joiner.on("\n").join(device.getDriverTypes()),
        Joiner.on("\n").join(device.getDecoratorTypes()));
    extendExpireTime();
    recordBecomeIdleTime();
    postDeviceChangeEvent("initialized");
  }

  /** Turn this device into a FailedDevice waiting for recovery job. */
  void transformToFailedDevice() {
    if (DeviceUtil.isFailedDeviceCreationEnabled()) {
      // After adding the device id to the FailedDeviceTable, this runner will be soon killed by the
      // manager and be replaced by another runner with a new FailedDevice.
      FailedDeviceTable.getInstance().add(device.getDeviceControlId());
    }
  }

  /** Updates the device status and billing statistic. */
  public void updateStatusStat() {
    DeviceStatus status;
    synchronized (stateLock) {
      status = getDeviceStatus();
    }

    // Counts the status.
    deviceStat.countStatus(status);
  }

  /**
   * Checks whether there is test waiting for execution, runs the test if any. Note this method will
   * swallow any exception except {@code InterruptedException}, to make sure this thread can keep
   * running until interrupted or the device is stopped.
   *
   * @return whether the device needs to be rebooted due to test results
   * @throws InterruptedException the current thread is interrupted
   */
  @VisibleForTesting
  boolean checkNRunTest() throws MobileHarnessException, InterruptedException {
    boolean needReboot = false;
    if (test == null || !isAlive()) {
      return needReboot;
    }
    logger.atInfo().log("Found test %s", test.getTestRunner().getTestExecutionUnit().locator());
    Duration testRemainingTime = null;
    try {
      testRemainingTime = test.getTestRunner().getTestExecutionUnit().timer().remainingTimeJava();
    } catch (MobileHarnessException e) {
      logger.atInfo().log("Test %s expired", test.getTestRunner().getTestExecutionUnit().locator());
    }
    if (testRemainingTime != null) {
      extendExpireTime(testRemainingTime);
    }
    try {
      deviceStat.addNewTest();
      TestExecutionResult testExecutionResult =
          TestExecutionResult.create(TestResult.UNKNOWN, PostTestDeviceOp.REBOOT);
      try {
        logger.atInfo().log("Running test");
        postDeviceChangeEvent("Device is allocated to run tests");
        testExecutionResult = test.executeTest();
      } finally {
        device.info().properties().remove(DEVICE_PROPERTY_RESERVATION_ID);
        deviceStat.addFinishedTest(testExecutionResult.testResult());
        // Invalidate device cache after test is finished.
        DeviceCacheManager.getInstance()
            .invalidateGeneralAndContainerCaches(device.getDeviceControlId());
        needReboot =
            deviceRebootUtil.needRebootUponTestResults(
                getDevice(), deviceStat, apiConfig, testExecutionResult);
        postTestExecutionEndedEvent(
            test.getTestRunner().getAllocation(), testExecutionResult.testResult(), needReboot);
        if (forceDeviceRebootAfterTest() || (needReboot && !disableDeviceReboot())) {
          // If the device needs to reboot based on the test results, the runner needs to be
          // cancelled.  This will only set a flag that marks this runner as cancelled.  Calling
          // code that checks isAlive() and isCancelled() would then interrupt our thread.
          cancel();
        }
      }
    } finally {
      test = null;
      if (!needReboot) {
        recordBecomeIdleTime();
      }
    }
    return needReboot;
  }

  private void extendExpireTime() {
    expireTime = clock.instant().plus(RUNNER_EXPIRE);
  }

  private void extendExpireTime(Duration duration) {
    expireTime = clock.instant().plus(duration);
  }

  /**
   * Checks the update of the device. Reboots the device if exception caught during checking.
   *
   * @return whether the device is changed, to notify the device management framework
   */
  @VisibleForTesting
  boolean checkDevice() throws InterruptedException, MobileHarnessException {
    if (clock
        .instant()
        .minus(Flags.checkDeviceInterval.getNonNull())
        .isBefore(lastCheckDeviceTime)) {
      return false;
    }
    if (!checking.compareAndSet(false, true)) {
      logger.atInfo().log("The device is being pre-allocation checked.");
      return false;
    }

    try {
      logger.atInfo().log("Start periodical check");
      lastCheckDeviceTime = clock.instant();
      updateExtraDimensions();
      return device.checkDevice();
    } catch (MobileHarnessException | RuntimeException | Error e) {
      if (Flags.ignoreCheckDeviceFailure.getNonNull()) {
        logger.atWarning().withCause(e).log("Ignored failure during checking device");
        // We don't want to trigger an update with partial device state changes.
        return false;
      } else {
        if (e instanceof MobileHarnessException mobileHarnessException) {
          postDeviceErrorEvent(mobileHarnessException);
        }
        throw e;
      }
    } finally {
      checking.set(false);
      logger.atInfo().log("Finish periodical check");
    }
  }

  /**
   * Updates device extra dimensions.
   *
   * <p>If values exists, upsert the dimension with the new value; If the value is empty, the
   * dimension will be removed.
   */
  private void updateExtraDimensions() {
    Map<Dimension.Name, Optional<String>> extraDimensions =
        externalDeviceManager.getExtraDimensions(device.getDeviceId());
    for (Map.Entry<Dimension.Name, Optional<String>> entry : extraDimensions.entrySet()) {
      if (entry.getValue().isPresent()) {
        device.updateDimension(entry.getKey(), entry.getValue().get());
      } else {
        // removes the dimension.
        device.updateDimension(entry.getKey());
      }
    }
  }

  private boolean isAllocated() {
    return allocationEndTime != null && clock.instant().isBefore(allocationEndTime);
  }

  /** Posts {@link LocalDeviceChangeEvent} to signal the device status/dimension change. */
  private void postDeviceChangeEvent(String info) {
    logger.atInfo().log("Post LocalDeviceChangeEvent: %s", info);
    globalInternalBus.post(
        new LocalDeviceChangeEvent(
            device.getDeviceControlId(),
            device.getDeviceUuid(),
            device.getClass().getSimpleName()));
  }

  /**
   * Posts {@link LocalDeviceErrorEvent} to signal the device error occurs. When the exception is
   * null, post a default instance of {@link ExceptionDetail} to clear existing errors.
   */
  private void postDeviceErrorEvent(Exception e) {
    ExceptionDetail exceptionDetail = ErrorModelConverter.toExceptionDetail(e);
    logger.atInfo().log("Post LocalDeviceErrorEvent");
    globalInternalBus.post(
        new LocalDeviceErrorEvent(
            device.getDeviceControlId(),
            device.getDeviceUuid(),
            device.getClass().getSimpleName(),
            exceptionDetail));
  }

  private void postTestExecutionEndedEvent(
      Allocation allocation, TestResult testResult, boolean needReboot) {
    logger.atInfo().log(
        "Posting TestExecutionEndedEvent, allocation=%s, result=%s, need_reboot=%s",
        allocation, testResult, needReboot);
    globalInternalBus.post(new TestExecutionEndedEvent(allocation, testResult, needReboot));
    logger.atInfo().log("TestExecutionEndedEvent posted");
  }

  /**
   * Records the time to device property about when this device become IDLE. So Client can compare
   * it with the test start time to calculate the allocation latency. See b/71722259.
   */
  private void recordBecomeIdleTime() {
    Instant now = clock.instant();
    logger.atInfo().atMostEvery(10, MINUTES).log(
        "Update device %s last IDLE time: %s", device.getDeviceId(), now);
    getDevice()
        .setProperty(
            DeviceProperty.Name.BECOME_IDLE_EPOCH_MS.name().toLowerCase(Locale.ROOT),
            String.valueOf(now.toEpochMilli()));
  }

  /**
   * Prepares the device at most once in this iteration of the main loop.
   *
   * <p>If a test has run in this iteration, it prepares the device after the test with {@code
   * --prepare_device_after_test}. Without the flag, it prepares the device on request if a prepare
   * request is pending, instead of posting the "device is idle" event, so Master doesn't see the
   * device IDLE right before it becomes INIT; if no request is pending, it posts the event. It does
   * nothing if the device needs a reboot or the runner is about to leave the main loop, e.g., it is
   * no longer alive because it has been cancelled to force a reboot after test. Such a runner posts
   * the "dying" event when it exits, and the next runner prepares the device anyway. A pending
   * request then waits for a later iteration.
   *
   * <p>If no test has run, the device is prepared on request if a prepare request is pending and
   * the device is idle. This is the only place where an idle device without tests serves the
   * request.
   *
   * <p>A request that arrives while the device is being prepared here is served in a later
   * iteration, not by a second prepare in this one.
   *
   * @param testRan whether a test has run in this iteration
   * @param needReboot whether the device needs a reboot, in which case nothing is prepared after a
   *     test
   */
  @VisibleForTesting
  void mayPrepareDevice(boolean testRan, boolean needReboot)
      throws MobileHarnessException, InterruptedException {
    if (testRan) {
      if (needReboot || !isReady()) {
        return;
      }
      if (prepareDeviceAfterTest()) {
        logger.atWarning().log("Prepare the device after test.");
        initialized = false;
        reprepareDevice("prepare the device after test");
        return;
      }
    }

    // Prepare the device on request if a prepare request is pending and the device is idle. Also
    // runs when no test has run, so it serves an idle device without tests.
    if (tryAcquireForPrepareRequest()) {
      try {
        logger.atInfo().log("Prepare the device on request.");
        reprepareDevice("prepare the device on request");
      } finally {
        checking.set(false);
      }
      return;
    }

    if (testRan) {
      // Post device status to sync the device status manually if no need to reboot.
      postDeviceChangeEvent("Test finished, Device is idle");
    }
  }

  /** Clears the device info, notifies Master that the device is INIT and prepares it again. */
  private void reprepareDevice(String reason) throws MobileHarnessException, InterruptedException {
    // Clear the device info.
    device.info().clearAll();
    // Post the event to notify Master it's INIT
    postDeviceChangeEvent(reason);
    DeviceIdUtil.addDeviceIdAndClassNameToDimension(device.info().deviceId(), device);
    prepareDevice();
  }

  /**
   * Tries to start a prepare on request in this iteration. If the device is idle, it takes the
   * {@link #checking} flag, which also keeps {@link #reserve(Instant)} from running a
   * pre-allocation check during the prepare, and marks the device as not ready. Returns true only
   * if it did both; the caller must then prepare the device and release {@link #checking}, as
   * {@link #mayPrepareDevice} does.
   *
   * <p>The check and the mark happen under {@link #stateLock}, which {@link
   * #reserve(LocalDeviceTestExecutor)} and {@link #reserve(Instant)} also take. So a test or an
   * allocation that arrives at the same time either gets the device first, in which case this
   * method returns false, or fails because the device is not ready.
   *
   * <p>Drops the pending request if the lab is draining. Otherwise returns false and keeps it for a
   * later iteration if the device is not ready, has a test, is allocated, or is being
   * pre-allocation checked.
   */
  private boolean tryAcquireForPrepareRequest() {
    if (!prepareRequested) {
      return false;
    }
    if (labDraining.getAsBoolean()) {
      prepareRequested = false;
      logger.atInfo().log("Dropped the prepare request because the lab is draining");
      return false;
    }
    synchronized (stateLock) {
      // The device is idle: ready, has no test and is not remotely allocated. Taking `checking`
      // also fails while checkDevice() or preAllocationCheckDevice() runs.
      if (!isReady() || test != null || isAllocated() || !checking.compareAndSet(false, true)) {
        return false;
      }
      initialized = false;
      return true;
    }
  }

  private static boolean disableDeviceReboot() {
    return Flags.disableDeviceReboot.getNonNull();
  }

  private static boolean forceDeviceRebootAfterTest() {
    return Flags.forceDeviceRebootAfterTest.getNonNull();
  }

  private static boolean prepareDeviceAfterTest() {
    return Flags.prepareDeviceAfterTest.getNonNull();
  }
}
