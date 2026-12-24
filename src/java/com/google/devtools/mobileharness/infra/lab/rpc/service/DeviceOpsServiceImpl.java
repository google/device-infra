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

package com.google.devtools.mobileharness.infra.lab.rpc.service;

import static com.google.devtools.mobileharness.shared.util.concurrent.MoreFutures.logFailure;
import static java.util.stream.Collectors.counting;
import static java.util.stream.Collectors.groupingBy;

import com.google.common.annotations.VisibleForTesting;
import com.google.common.collect.ImmutableSet;
import com.google.common.flogger.FluentLogger;
import com.google.common.util.concurrent.Futures;
import com.google.devtools.mobileharness.api.model.error.InfraErrorId;
import com.google.devtools.mobileharness.api.model.error.MobileHarnessException;
import com.google.devtools.mobileharness.infra.controller.device.LocalDeviceManager;
import com.google.devtools.mobileharness.infra.controller.device.LocalDeviceRunner;
import com.google.devtools.mobileharness.infra.lab.controller.DeviceConfigManager;
import com.google.devtools.mobileharness.shared.util.concurrent.ThreadPools;
import com.google.devtools.mobileharness.shared.util.time.Sleeper;
import com.google.wireless.qa.mobileharness.lab.proto.DeviceOpsServ.DevicePrepareResult;
import com.google.wireless.qa.mobileharness.lab.proto.DeviceOpsServ.PrepareDevicesRequest;
import com.google.wireless.qa.mobileharness.lab.proto.DeviceOpsServ.PrepareDevicesResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Executor;
import java.util.logging.Level;
import javax.annotation.Nullable;
import javax.annotation.concurrent.GuardedBy;

/**
 * The service logic class for operations on the devices of a lab, e.g., taking screenshots, getting
 * device logs and debug info, running troubleshoot scripts and preparing devices again. It is used
 * to create RPC services for Stubby and gRPC. The open-source build has only {@link
 * #prepareDevices}.
 */
public class DeviceOpsServiceImpl {
  /** Logger for this service. */
  private static final FluentLogger logger = FluentLogger.forEnclosingClass();

  /**
   * Attempts to refresh configs in one background prepare task before the task gives up. Giving up
   * drops the devices of all the requests that the task serves.
   */
  private static final int MAX_REFRESH_CONFIG_ATTEMPTS = 3;

  /** Wait time before the first retry of refreshing configs; doubled for each later retry. */
  private static final Duration INITIAL_REFRESH_CONFIG_BACKOFF = Duration.ofSeconds(2);

  /** Device manager for managing and controlling all devices. */
  private final LocalDeviceManager deviceManager;

  /**
   * Pulls configs before preparing devices on request. Null on lab servers that don't pull device
   * configs: when {@code --enable_device_config_manager} is false, and on shared labs and labs on
   * Borg that set neither {@code --api_config} nor {@code --lab_device_config}. {@link
   * #prepareDevices} fails on those lab servers.
   */
  @Nullable private final DeviceConfigManager deviceConfigManager;

  /**
   * Runs the background prepare tasks one at a time. It normally holds at most one waiting task;
   * see {@link #schedulePrepareDevices}.
   */
  private final Executor prepareRequestExecutor;

  private final Object prepareRequestLock = new Object();

  /** Accepted devices that the next background prepare task will prepare. */
  @GuardedBy("prepareRequestLock")
  private final Set<String> pendingPrepareDeviceIds = new LinkedHashSet<>();

  /**
   * Whether a background prepare task has been submitted but has not started yet. It can be false
   * while a task is still queued if submitting that task failed after queuing it.
   */
  @GuardedBy("prepareRequestLock")
  private boolean prepareTaskWaiting;

  private final Sleeper sleeper;

  /**
   * @param deviceConfigManager pulls configs before preparing devices on request; null on lab
   *     servers that don't pull device configs (when {@code --enable_device_config_manager} is
   *     false, and on shared labs and labs on Borg that set neither {@code --api_config} nor {@code
   *     --lab_device_config}), in which case {@link #prepareDevices} fails
   */
  public DeviceOpsServiceImpl(
      LocalDeviceManager deviceManager, @Nullable DeviceConfigManager deviceConfigManager) {
    this(
        deviceManager,
        deviceConfigManager,
        ThreadPools.createStandardThreadPoolWithMaxSize(
            "prepare-devices-request", /* maximumPoolSize= */ 1),
        Sleeper.defaultSleeper());
  }

  @VisibleForTesting
  DeviceOpsServiceImpl(
      LocalDeviceManager deviceManager,
      @Nullable DeviceConfigManager deviceConfigManager,
      Executor prepareRequestExecutor,
      Sleeper sleeper) {
    this.deviceManager = deviceManager;
    this.deviceConfigManager = deviceConfigManager;
    this.prepareRequestExecutor = prepareRequestExecutor;
    this.sleeper = sleeper;
  }

  /**
   * Accepts a request to prepare the given devices again with the latest config.
   *
   * <p>It returns right after looking up the devices. The accepted devices are prepared later by a
   * background task, which first pulls the latest config and then asks their runners to prepare.
   * Requests that arrive before a task starts share that task. Requests that arrive after it has
   * started (while it pulls the config or asks the runners to prepare) share one more task after
   * it, which pulls the config again. {@link LocalDeviceRunner#requestPrepare()} merges repeated
   * requests for the same device.
   *
   * <p>If the background task cannot be submitted, the unchecked exception from the executor is
   * rethrown. The accepted devices stay pending and are prepared by the task of a later request.
   *
   * @throws MobileHarnessException if the request has no device ID or has a blank device ID, or
   *     this lab server doesn't pull device configs (see the constructor)
   */
  public PrepareDevicesResponse prepareDevices(PrepareDevicesRequest req)
      throws MobileHarnessException {
    // Validates the request and the lab server.
    if (req.getDeviceIdsList().isEmpty()
        || req.getDeviceIdsList().stream().anyMatch(String::isBlank)) {
      throw new MobileHarnessException(
          InfraErrorId.LAB_RPC_DEVICE_OPS_PREPARE_DEVICES_INVALID_ARGUMENT,
          "device_ids must not be empty or contain blank IDs");
    }
    if (deviceConfigManager == null) {
      throw new MobileHarnessException(
          InfraErrorId.LAB_RPC_DEVICE_OPS_PREPARE_DEVICES_PRECONDITION_FAILED,
          "Cannot prepare devices on request: this lab server doesn't pull device configs"
              + " (--enable_device_config_manager is false, or it is a shared lab or a lab on Borg"
              + " that sets neither --api_config nor --lab_device_config)");
    }

    // Decides the result of each distinct device.
    boolean draining = deviceManager.isInDrainingMode();
    PrepareDevicesResponse.Builder response = PrepareDevicesResponse.newBuilder();
    List<String> acceptedIds = new ArrayList<>();
    for (String deviceId : ImmutableSet.copyOf(req.getDeviceIdsList())) {
      DevicePrepareResult.Builder result = DevicePrepareResult.newBuilder().setDeviceId(deviceId);
      LocalDeviceRunner runner = deviceManager.getLocalDeviceRunner(deviceId);
      if (runner == null) {
        result
            .setStatus(DevicePrepareResult.Status.NOT_FOUND)
            .setMessage("Device not found on this lab");
      } else if (LocalDeviceManager.isFailedDevice(runner.getDevice())) {
        result
            .setStatus(DevicePrepareResult.Status.SKIPPED)
            .setMessage("A FailedDevice cannot be prepared on request");
      } else if (draining) {
        result
            .setStatus(DevicePrepareResult.Status.SKIPPED)
            .setMessage("The lab server is draining");
      } else {
        result.setStatus(DevicePrepareResult.Status.ACCEPTED);
        acceptedIds.add(deviceId);
      }
      response.addResults(result);
    }

    // Prepares the accepted devices in the background.
    if (!acceptedIds.isEmpty()) {
      schedulePrepareDevices(acceptedIds);
    }

    // Logs a summary rather than every result, which the caller gets in the response. Logs only
    // after the task is submitted, because a failed submission fails the request.
    Map<DevicePrepareResult.Status, Long> resultCounts =
        response.getResultsList().stream()
            .collect(
                groupingBy(
                    DevicePrepareResult::getStatus,
                    () -> new EnumMap<>(DevicePrepareResult.Status.class),
                    counting()));
    logger.atInfo().log(
        "PrepareDevices request: devices %s will be prepared in the background, result counts %s",
        acceptedIds, resultCounts);
    return response.build();
  }

  /**
   * Adds the devices to the next background prepare task, and submits that task if none is waiting.
   *
   * <p>So at most one task runs and normally at most one waits, however many requests arrive. If
   * the executor throws after it has queued the task, one extra task may wait; it finds no pending
   * devices and returns.
   */
  private void schedulePrepareDevices(List<String> deviceIds) {
    synchronized (prepareRequestLock) {
      pendingPrepareDeviceIds.addAll(deviceIds);
      if (prepareTaskWaiting) {
        return;
      }
      prepareTaskWaiting = true;
      // Submits under the lock, so no other request joins a task whose submission then fails.
      // Submitting doesn't wait for the task, which takes the lock on its own thread.
      try {
        // Logs unexpected failures of the task instead of passing them to the thread.
        logFailure(
            Futures.submit(this::prepareDevicesInBackground, prepareRequestExecutor),
            Level.SEVERE,
            "Failed to prepare devices on request");
      } catch (RuntimeException | Error e) {
        // Lets a later request submit the task again; otherwise no task would ever run again. The
        // devices stay pending, so that task prepares them too.
        prepareTaskWaiting = false;
        throw e;
      }
    }
  }

  /**
   * Takes the pending devices, pulls the latest config, then asks their runners to prepare. Does
   * nothing if the lab has started draining since the devices were accepted.
   */
  private void prepareDevicesInBackground() {
    ImmutableSet<String> deviceIds;
    synchronized (prepareRequestLock) {
      // Takes the devices and clears the flag before pulling the config. So a request that arrives
      // after this point submits another task, whose pull starts after that request arrived and
      // sees the config changes made before the request.
      deviceIds = ImmutableSet.copyOf(pendingPrepareDeviceIds);
      pendingPrepareDeviceIds.clear();
      prepareTaskWaiting = false;
    }
    if (deviceIds.isEmpty()) {
      // Another task has taken the devices. This happens only if the executor threw after it had
      // queued a task, so a later request submitted one more, and two tasks were waiting.
      return;
    }
    if (deviceManager.isInDrainingMode()) {
      // Runners drop prepare requests while the lab is draining, so don't pull the config.
      logger.atInfo().log(
          "Skipped the prepare request for devices %s: the lab started draining", deviceIds);
      return;
    }
    try {
      refreshConfigsWithRetry();
    } catch (MobileHarnessException | RuntimeException e) {
      logger.atSevere().withCause(e).log(
          "Failed to refresh configs; devices %s are not prepared on request", deviceIds);
      return;
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      logger.atWarning().log(
          "Interrupted when refreshing configs; devices %s are not prepared on request", deviceIds);
      return;
    }
    ImmutableSet<String> skippedIds = deviceManager.requestPrepareDevices(deviceIds);
    logger.atInfo().log(
        "Requested devices %s to prepare with the latest config; skipped: %s",
        deviceIds, skippedIds);
  }

  private void refreshConfigsWithRetry() throws MobileHarnessException, InterruptedException {
    DeviceConfigManager configManager = deviceConfigManager;
    Duration backoff = INITIAL_REFRESH_CONFIG_BACKOFF;
    for (int attempt = 1; ; attempt++) {
      try {
        configManager.refreshNow();
        return;
      } catch (MobileHarnessException e) {
        if (attempt >= MAX_REFRESH_CONFIG_ATTEMPTS) {
          throw e;
        }
        logger.atWarning().withCause(e).log(
            "Failed to refresh configs (attempt %d of %d), retrying in %s",
            attempt, MAX_REFRESH_CONFIG_ATTEMPTS, backoff);
        sleeper.sleep(backoff);
        backoff = backoff.multipliedBy(2);
      }
    }
  }
}
