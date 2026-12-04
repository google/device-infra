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

package com.google.devtools.mobileharness.infra.controller.device.faileddevice;

import static com.google.common.base.Preconditions.checkNotNull;
import static com.google.common.collect.ImmutableSet.toImmutableSet;
import static com.google.devtools.mobileharness.shared.util.concurrent.MoreFutures.logFailure;
import static java.util.concurrent.TimeUnit.MILLISECONDS;

import com.google.auto.value.AutoValue;
import com.google.common.annotations.VisibleForTesting;
import com.google.common.collect.ImmutableSet;
import com.google.common.flogger.FluentLogger;
import com.google.common.util.concurrent.ListenableFuture;
import com.google.common.util.concurrent.ListeningScheduledExecutorService;
import com.google.common.util.concurrent.MoreExecutors;
import com.google.common.util.concurrent.ThreadFactoryBuilder;
import com.google.devtools.mobileharness.shared.util.flags.Flags;
import com.google.errorprone.annotations.concurrent.GuardedBy;
import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.logging.Level;

/**
 * Table to record the control ID of all FailedDevices. This table will be the source of truth for
 * which devices should be FailedDevcies.
 */
public class FailedDeviceTable {
  private static final FluentLogger logger = FluentLogger.forEnclosingClass();

  // ENTRY_EXPIRATION_TIME defines the period beyond which previous init failures are forgotten.
  // Must exceed long device setup timeouts (e.g. factory reset during setup) so consecutive slow
  // init failures still accumulate toward maxInitFailuresBeforeFail.
  static final Duration ENTRY_EXPIRATION_TIME = Duration.ofHours(2);
  // INITIAL_TIME_TO_STAY_FAILED defines the base duration a device stays as a FailedDevice.
  // Subsequent consecutive failed retries double this duration up to MAX_TIME_TO_STAY_FAILED.
  static final Duration INITIAL_TIME_TO_STAY_FAILED = Duration.ofMinutes(20);
  // MAX_TIME_TO_STAY_FAILED caps the exponential backoff duration a device stays as a
  // FailedDevice.
  static final Duration MAX_TIME_TO_STAY_FAILED = Duration.ofHours(2);
  // CLEANUP_INTERVAL defines how long expired entries are cleared.
  static final Duration CLEANUP_INTERVAL = Duration.ofMinutes(15);

  private static final FailedDeviceTable INSTANCE = new FailedDeviceTable();

  private final int maxInitFailuresBeforeFail = Flags.maxInitFailuresBeforeFail.getNonNull();

  /** Returns the singleton. */
  public static FailedDeviceTable getInstance() {
    return INSTANCE;
  }

  @AutoValue
  abstract static class FailedDeviceEntryInfo {
    abstract Instant lastFailedTime();

    abstract int failedCount();

    @VisibleForTesting
    static FailedDeviceEntryInfo of(Instant lastFailedTime, int failedCount) {
      return new AutoValue_FailedDeviceTable_FailedDeviceEntryInfo(lastFailedTime, failedCount);
    }
  }

  private final Object lock = new Object();

  /** FailedDevices control IDs -> Infos. */
  @GuardedBy("lock")
  @VisibleForTesting
  final Map<String, FailedDeviceEntryInfo> failedDevices = new HashMap<>();

  private final ListeningScheduledExecutorService threadPool;
  private final InstantSource instantSource;

  @GuardedBy("lock")
  private ListenableFuture<?> cleanUpTaskFuture;

  private FailedDeviceTable() {
    this(
        MoreExecutors.listeningDecorator(
            Executors.newSingleThreadScheduledExecutor(
                new ThreadFactoryBuilder().setNameFormat("failed-device-table-%d").build())),
        InstantSource.system());
  }

  @VisibleForTesting
  FailedDeviceTable(ListeningScheduledExecutorService threadPool) {
    this(threadPool, InstantSource.system());
  }

  @VisibleForTesting
  FailedDeviceTable(ListeningScheduledExecutorService threadPool, InstantSource instantSource) {
    this.threadPool = threadPool;
    this.instantSource = instantSource;
  }

  /**
   * FailedDevices perish after some time to retry initialization, cleanUp() removes the expired
   * entries. cleanUp() only frees the memory. FailedDeviceEntryInfo's validation should not depend
   * on when entries are cleared.
   */
  @VisibleForTesting
  void cleanUp() {
    synchronized (lock) {
      Instant now = instantSource.instant();
      for (Iterator<Map.Entry<String, FailedDeviceEntryInfo>> iterator =
              failedDevices.entrySet().iterator();
          iterator.hasNext(); ) {
        Map.Entry<String, FailedDeviceEntryInfo> entry = iterator.next();
        if (isExpired(entry.getValue(), now)) {
          iterator.remove();
        }
      }
    }
  }

  public ImmutableSet<String> getFailedDeviceIds() {
    cleanUp();
    synchronized (lock) {
      if (failedDevices.keySet().isEmpty()) {
        return ImmutableSet.of();
      }
      Instant now = instantSource.instant();
      return failedDevices.entrySet().stream()
          .filter(entry -> isInFailedCooldown(entry.getValue(), now))
          .map(Map.Entry::getKey)
          .collect(toImmutableSet());
    }
  }

  public boolean has(String deviceControlId) {
    return getFailedDeviceIds().contains(deviceControlId);
  }

  @VisibleForTesting
  Duration getTimeToStayFailed(int failedCount) {
    int backoffSteps = Math.max(0, failedCount - maxInitFailuresBeforeFail);
    Duration duration = INITIAL_TIME_TO_STAY_FAILED;
    for (int i = 0; i < backoffSteps && duration.compareTo(MAX_TIME_TO_STAY_FAILED) < 0; i++) {
      duration = duration.multipliedBy(2);
    }
    return duration.compareTo(MAX_TIME_TO_STAY_FAILED) > 0 ? MAX_TIME_TO_STAY_FAILED : duration;
  }

  private boolean isInFailedCooldown(FailedDeviceEntryInfo entry, Instant now) {
    return entry.failedCount() >= maxInitFailuresBeforeFail
        && entry.lastFailedTime().plus(getTimeToStayFailed(entry.failedCount())).isAfter(now);
  }

  // Exclude the expired entries.
  private boolean isExpired(FailedDeviceEntryInfo entry, Instant now) {
    if (entry.failedCount() >= maxInitFailuresBeforeFail) {
      // Retain the entry for ENTRY_EXPIRATION_TIME after its failed cooldown ends so a retry that
      // fails again continues exponential backoff, while still evicting disconnected devices.
      return entry
          .lastFailedTime()
          .plus(getTimeToStayFailed(entry.failedCount()))
          .plus(ENTRY_EXPIRATION_TIME)
          .isBefore(now);
    }
    return entry.lastFailedTime().plus(ENTRY_EXPIRATION_TIME).isBefore(now);
  }

  public void add(String controlId) {
    checkNotNull(controlId);
    synchronized (lock) {
      Instant now = instantSource.instant();
      FailedDeviceEntryInfo existingEntry = failedDevices.get(controlId);
      if (existingEntry != null && isInFailedCooldown(existingEntry, now)) {
        logger.atInfo().log(
            "Device %s is already in FailedDevice cooldown: %s (stay_failed_duration=%s)",
            controlId, existingEntry, getTimeToStayFailed(existingEntry.failedCount()));
        return;
      }
      FailedDeviceEntryInfo newEntry;
      if (existingEntry != null && !isExpired(existingEntry, now)) {
        newEntry = FailedDeviceEntryInfo.of(now, existingEntry.failedCount() + 1);
        failedDevices.replace(controlId, newEntry);
      } else {
        newEntry = FailedDeviceEntryInfo.of(now, 1);
        failedDevices.put(controlId, newEntry);
      }
      if (newEntry.failedCount() >= maxInitFailuresBeforeFail) {
        logger.atInfo().log(
            "Updated device %s in Failed Device Table: %s (stay_failed_duration=%s)",
            controlId, newEntry, getTimeToStayFailed(newEntry.failedCount()));
      } else {
        logger.atInfo().log("Updated device %s in Failed Device Table: %s", controlId, newEntry);
      }
      if (cleanUpTaskFuture != null) {
        return;
      }
      cleanUpTaskFuture =
          threadPool.scheduleWithFixedDelay(
              this::cleanUp,
              CLEANUP_INTERVAL.toMillis(),
              CLEANUP_INTERVAL.toMillis(),
              MILLISECONDS);
      logFailure(cleanUpTaskFuture, Level.WARNING, "FailedDeviceTable cleanUp task has stopped!");
    }
  }

  public void remove(String controlId) {
    synchronized (lock) {
      failedDevices.remove(controlId);
    }
  }
}
