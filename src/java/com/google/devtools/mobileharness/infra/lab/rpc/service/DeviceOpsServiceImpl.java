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

import static com.google.common.base.Strings.isNullOrEmpty;
import static com.google.devtools.mobileharness.shared.util.command.LineCallback.does;
import static com.google.devtools.mobileharness.shared.util.concurrent.MoreFutures.logFailure;
import static java.util.stream.Collectors.counting;
import static java.util.stream.Collectors.groupingBy;

import com.google.common.annotations.VisibleForTesting;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;
import com.google.common.flogger.FluentLogger;
import com.google.common.util.concurrent.Futures;
import com.google.devtools.deviceinfra.platform.android.lightning.internal.sdk.adb.Adb;
import com.google.devtools.deviceinfra.platform.android.sdk.fastboot.Fastboot;
import com.google.devtools.mobileharness.api.model.error.BasicErrorId;
import com.google.devtools.mobileharness.api.model.error.InfraErrorId;
import com.google.devtools.mobileharness.api.model.error.MobileHarnessException;
import com.google.devtools.mobileharness.infra.controller.device.LocalDeviceManager;
import com.google.devtools.mobileharness.infra.controller.device.LocalDeviceRunner;
import com.google.devtools.mobileharness.infra.lab.controller.DeviceConfigManager;
import com.google.devtools.mobileharness.shared.util.command.Command;
import com.google.devtools.mobileharness.shared.util.command.CommandExecutor;
import com.google.devtools.mobileharness.shared.util.command.CommandResult;
import com.google.devtools.mobileharness.shared.util.concurrent.ThreadPools;
import com.google.devtools.mobileharness.shared.util.system.SystemUtil;
import com.google.devtools.mobileharness.shared.util.time.Sleeper;
import com.google.wireless.qa.mobileharness.lab.proto.DeviceOpsServ.CommandExecutionResult;
import com.google.wireless.qa.mobileharness.lab.proto.DeviceOpsServ.DevicePrepareResult;
import com.google.wireless.qa.mobileharness.lab.proto.DeviceOpsServ.GetDeviceDebugInfoRequest;
import com.google.wireless.qa.mobileharness.lab.proto.DeviceOpsServ.GetDeviceDebugInfoRequest.GetDeviceDebugInfoCommand;
import com.google.wireless.qa.mobileharness.lab.proto.DeviceOpsServ.GetDeviceDebugInfoResponse;
import com.google.wireless.qa.mobileharness.lab.proto.DeviceOpsServ.GetDeviceLogRequest;
import com.google.wireless.qa.mobileharness.lab.proto.DeviceOpsServ.GetDeviceLogResponse;
import com.google.wireless.qa.mobileharness.lab.proto.DeviceOpsServ.PrepareDevicesRequest;
import com.google.wireless.qa.mobileharness.lab.proto.DeviceOpsServ.PrepareDevicesResponse;
import com.google.wireless.qa.mobileharness.lab.proto.DeviceOpsServ.RunTroubleshootScriptRequest;
import com.google.wireless.qa.mobileharness.lab.proto.DeviceOpsServ.RunTroubleshootScriptResponse;
import com.google.wireless.qa.mobileharness.lab.proto.DeviceOpsServ.TakeScreenshotRequest;
import com.google.wireless.qa.mobileharness.lab.proto.DeviceOpsServ.TakeScreenshotResponse;
import com.google.wireless.qa.mobileharness.shared.api.device.Device;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.EnumSet;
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
 * to create RPC services for Stubby and gRPC.
 */
public class DeviceOpsServiceImpl {
  /** Logger for this service. */
  private static final FluentLogger logger = FluentLogger.forEnclosingClass();

  /** For taking screen shot service, the response shouldn't take too long. */
  private static final Duration DEFAULT_COMMAND_TIMEOUT = Duration.ofSeconds(20);

  /** Default image file type for the screen shot result. */
  private static final String DEFAULT_IMAGE_TYPE = "png";

  /**
   * Supported images types for Google Chrome. Reference:
   * https://en.wikipedia.org/wiki/Comparison_of_web_browsers#Image_format_support.
   */
  private static final ImmutableSet<String> CHROME_SUPPORTED_IMAGE_FILE_TYPES =
      ImmutableSet.of(
          "image/png",
          "image/jpeg",
          "image/webp",
          "image/gif",
          "image/pdf",
          "image/2d canvas",
          "image/xbm",
          "image/bmp",
          "image/ico");

  private static final ImmutableMap<GetDeviceDebugInfoCommand, List<String>>
      COMMAND_ENUM_TO_STRING_ARRAY =
          ImmutableMap.<GetDeviceDebugInfoCommand, List<String>>builder()
              .put(GetDeviceDebugInfoCommand.WHICH_ADB, ImmutableList.of("which", "adb"))
              .put(GetDeviceDebugInfoCommand.ADB, ImmutableList.of("adb", "devices", "-l"))
              .put(GetDeviceDebugInfoCommand.FASTBOOT, ImmutableList.of("fastboot", "devices"))
              .put(GetDeviceDebugInfoCommand.LSUSB, ImmutableList.of("lsusb"))
              .put(GetDeviceDebugInfoCommand.NDM, ImmutableList.of("ndm", "devices"))
              .put(GetDeviceDebugInfoCommand.NDM_VERSION, ImmutableList.of("ndm", "-v"))
              .put(
                  GetDeviceDebugInfoCommand.USB_DEVICE_DETECTOR,
                  ImmutableList.of("usb_device_detector", "--gid=", "--uid=", "--minloglevel=2"))
              .put(GetDeviceDebugInfoCommand.IP_LINK_SHOW, ImmutableList.of("ip", "link", "show"))
              .put(
                  GetDeviceDebugInfoCommand.PS,
                  ImmutableList.of(
                      "/bin/sh",
                      "-c",
                      "ps xao pid,ppid,pgid,command | grep -E 'mobileharness|udcluster'"))
              .put(GetDeviceDebugInfoCommand.ARP_SHOW, ImmutableList.of("arp", "-a"))
              .put(GetDeviceDebugInfoCommand.IFCONFIG, ImmutableList.of("ifconfig"))
              .put(
                  GetDeviceDebugInfoCommand.IDEVICEMODECTL_LIST,
                  ImmutableList.of("idevicedevmodectl", "list"))
              .buildOrThrow();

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

  private final CommandExecutor commandExecutor;

  /** Initializes the binary paths once, the first time they are needed. */
  private static class LazyInitializer {
    private static final String ADB_PATH;
    private static final String FASTBOOT_PATH;
    private static final String NDM_PATH;
    private static final String USB_DEVICE_DETECTOR_PATH;
    private static final String IDEVICEBIN_PATH;

    static ImmutableMap<String, String> getBinaryPathMap() {
      return ImmutableMap.of(
          "adb",
          ADB_PATH,
          "fastboot",
          FASTBOOT_PATH,
          "ndm",
          NDM_PATH,
          "usb_device_detector",
          USB_DEVICE_DETECTOR_PATH,
          "idevicedevmodectl",
          // Keeps it empty if the idevice binary directory is unknown, so getBinaryPath() fails.
          IDEVICEBIN_PATH.isEmpty() ? "" : IDEVICEBIN_PATH + "/idevicedevmodectl");
    }

    static {
      ADB_PATH = new Adb().getAdbPath();
      FASTBOOT_PATH = new Fastboot().getFastbootPath();
      NDM_PATH = "";
      USB_DEVICE_DETECTOR_PATH = "";
      IDEVICEBIN_PATH = "";
    }
  }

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
        new CommandExecutor(),
        ThreadPools.createStandardThreadPoolWithMaxSize(
            "prepare-devices-request", /* maximumPoolSize= */ 1),
        Sleeper.defaultSleeper());
  }

  @VisibleForTesting
  DeviceOpsServiceImpl(
      LocalDeviceManager deviceManager,
      @Nullable DeviceConfigManager deviceConfigManager,
      CommandExecutor commandExecutor,
      Executor prepareRequestExecutor,
      Sleeper sleeper) {
    this.deviceManager = deviceManager;
    this.deviceConfigManager = deviceConfigManager;
    this.commandExecutor = commandExecutor;
    this.prepareRequestExecutor = prepareRequestExecutor;
    this.sleeper = sleeper;
  }

  @VisibleForTesting
  String getBinaryPath(String alias) throws MobileHarnessException {
    ImmutableMap<String, String> binaryPathMap = LazyInitializer.getBinaryPathMap();
    if (!binaryPathMap.containsKey(alias)) {
      return alias;
    }
    String binaryPath = binaryPathMap.get(alias);
    if (isNullOrEmpty(binaryPath)) {
      throw new MobileHarnessException(
          BasicErrorId.COMMAND_EXEC_FAIL, "Failed to get binary path of " + alias);
    }
    return binaryPath;
  }

  public GetDeviceDebugInfoResponse getDeviceDebugInfo(GetDeviceDebugInfoRequest req)
      throws MobileHarnessException {
    GetDeviceDebugInfoResponse.Builder responseBuilder = GetDeviceDebugInfoResponse.newBuilder();

    Set<GetDeviceDebugInfoCommand> commandSet;
    if (req.getCommandList().contains(GetDeviceDebugInfoCommand.ALL)) {
      commandSet = EnumSet.allOf(GetDeviceDebugInfoCommand.class);
      commandSet.remove(GetDeviceDebugInfoCommand.ALL);
      commandSet.remove(GetDeviceDebugInfoCommand.UNKNOWN);
    } else {
      commandSet = ImmutableSet.copyOf(req.getCommandList());
    }
    for (GetDeviceDebugInfoCommand commandEnum : commandSet) {
      CommandExecutionResult.Builder resultBuilder = CommandExecutionResult.newBuilder();
      if (!COMMAND_ENUM_TO_STRING_ARRAY.containsKey(commandEnum)) {
        resultBuilder.setStderr("Unimplemented Command: " + commandEnum);
        responseBuilder.addDeviceDebugInfo(resultBuilder);
        continue;
      }
      List<String> commandAndArgs = COMMAND_ENUM_TO_STRING_ARRAY.get(commandEnum);
      resultBuilder.setCommand(String.join(" ", commandAndArgs));
      try {
        String command = getBinaryPath(commandAndArgs.get(0));
        List<String> args =
            commandAndArgs.size() > 1
                ? commandAndArgs.subList(1, commandAndArgs.size())
                : ImmutableList.of();
        CommandResult result =
            this.commandExecutor.exec(Command.of(command, args).timeout(DEFAULT_COMMAND_TIMEOUT));
        resultBuilder.setStdout(result.stdout()).setStderr(result.stderr());
      } catch (MobileHarnessException e) {
        resultBuilder.setStderr(e.toString());
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
        throw new MobileHarnessException(
            BasicErrorId.COMMAND_EXEC_FAIL, "Failed to execute command ", e);
      }
      responseBuilder.addDeviceDebugInfo(resultBuilder);
    }
    return responseBuilder.build();
  }

  public TakeScreenshotResponse takeScreenshot(TakeScreenshotRequest req)
      throws MobileHarnessException {
    // Makes sure the device exists.
    String deviceId = req.getDeviceId();
    LocalDeviceRunner deviceRunner = deviceManager.getLocalDeviceRunner(deviceId);
    if (deviceRunner == null) {
      String errMsg = String.format("Local device runner for device %s does not exist", deviceId);
      logger.atWarning().log("%s", errMsg);
      throw new MobileHarnessException(
          InfraErrorId.LAB_RPC_DEVICE_OPS_TAKE_SCREENSHOT_DEVICE_NOT_FOUND, errMsg);
    }
    Device device = deviceRunner.getDevice();

    // Takes screenshot on the given device.
    String screenShotFilePath;
    try {
      screenShotFilePath = device.takeScreenshot();
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new MobileHarnessException(
          InfraErrorId.LAB_RPC_DEVICE_OPS_TAKE_SCREENSHOT_INTERRUPTED,
          "Interrupted when taking screenshot");
    } catch (MobileHarnessException e) {
      throw new MobileHarnessException(
          InfraErrorId.LAB_RPC_DEVICE_OPS_TAKE_SCREENSHOT_ERROR,
          "Failed to take screenshot of device",
          e);
    }

    try {
      screenShotFilePath = convertImage(screenShotFilePath);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new MobileHarnessException(
          InfraErrorId.LAB_RPC_DEVICE_OPS_TAKE_SCREENSHOT_INTERRUPTED,
          "Interrupted when converting image");
    }

    // Return the absolute file path directly. Callers can use CloudFileTransfer to fetch
    // the file by its local path on this lab server.
    logger.atInfo().log("Takes screen shot on %s, file path: %s", deviceId, screenShotFilePath);
    return TakeScreenshotResponse.newBuilder().addScreenshotUrl(screenShotFilePath).build();
  }

  public GetDeviceLogResponse getDeviceLog(GetDeviceLogRequest getDeviceLogRequest)
      throws MobileHarnessException {
    String deviceId = getDeviceLogRequest.getDeviceId();
    LocalDeviceRunner deviceRunner = deviceManager.getLocalDeviceRunner(deviceId);
    if (deviceRunner == null) {
      String errMsg = String.format("Local device runner for device %s does not exist", deviceId);
      logger.atWarning().log("%s", errMsg);
      throw new MobileHarnessException(
          InfraErrorId.LAB_RPC_DEVICE_OPS_GET_DEVICE_LOG_DEVICE_NOT_FOUND, errMsg);
    }
    try {
      String deviceLogUrl =
          deviceRunner.getDevice().getDeviceLog(getDeviceLogRequest.getDeviceLogType());
      return GetDeviceLogResponse.newBuilder().setDeviceLogUrl(deviceLogUrl).build();
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new MobileHarnessException(
          InfraErrorId.LAB_RPC_DEVICE_OPS_GET_DEVICE_LOG_INTERRUPTED,
          "Interrupted when getting device log");
    } catch (MobileHarnessException e) {
      throw new MobileHarnessException(
          InfraErrorId.LAB_RPC_DEVICE_OPS_GET_DEVICE_LOG_ERROR, "Failed to get device log", e);
    }
  }

  /**
   * Checks the file type for the given image file, if it's not the chrome supported type, will
   * change it to default image type by shell commands in different OS.
   *
   * @throws MobileHarnessException if failed to detect the file type for the given image or execute
   *     the convert command for the file
   * @return the file path of converted image, if there's no need to convert the image, will return
   *     the original one
   */
  private String convertImage(String originalImagePath)
      throws MobileHarnessException, InterruptedException {
    String fileType;
    try {
      fileType = Files.probeContentType(Path.of(originalImagePath));
    } catch (IOException e) {
      throw new MobileHarnessException(
          InfraErrorId.LAB_RPC_DEVICE_OPS_TAKE_SCREENSHOT_UNKNOWN_FORMAT,
          String.format("Failed to get type for file %s", originalImagePath),
          e);
    }

    // If it fails to probe the content type of a .png suffixed file in some corner cases, assumes
    // it's a png file and returns directly.
    if (fileType == null && originalImagePath.endsWith("." + DEFAULT_IMAGE_TYPE)) {
      return originalImagePath;
    }

    if (CHROME_SUPPORTED_IMAGE_FILE_TYPES.contains(fileType)) {
      return originalImagePath;
    }

    // If the type of the screen shot file isn't supported in FE server, tries to use command line
    // tool to convert the file to the supported type {@code DEFAULT_IMAGE_TYPE}.
    String convertFilePath =
        originalImagePath.substring(0, originalImagePath.lastIndexOf("."))
            + "."
            + DEFAULT_IMAGE_TYPE;
    List<String> commandParts = new ArrayList<>();
    if (new SystemUtil().isOnMac()) {
      commandParts.add("sips");
      commandParts.add("-s");
      commandParts.add("format");
      commandParts.add(DEFAULT_IMAGE_TYPE);
      commandParts.add(originalImagePath);
      commandParts.add("--out");
      commandParts.add(convertFilePath);
    } else if (new SystemUtil().isOnLinux()) {
      commandParts.add("mogrify");
      commandParts.add("-format");
      commandParts.add(DEFAULT_IMAGE_TYPE);
      commandParts.add(originalImagePath);
    } else {
      throw new MobileHarnessException(
          InfraErrorId.LAB_RPC_DEVICE_OPS_TAKE_SCREENSHOT_UNSUPPORTED_FORMAT,
          String.format(
              "File type %s for the image file isn't supported by MH FE, failed to "
                  + "convert the file because the unknown os system %s",
              fileType, new SystemUtil().getOsName()));
    }
    try {
      commandExecutor.exec(Command.of(commandParts).timeout(DEFAULT_COMMAND_TIMEOUT));
    } catch (MobileHarnessException e) {
      throw new MobileHarnessException(
          InfraErrorId.LAB_RPC_DEVICE_OPS_TAKE_SCREENSHOT_CONVERTING_ERROR,
          String.format(
              "Failed to convert file %s's type from %s to %s",
              originalImagePath, fileType, DEFAULT_IMAGE_TYPE),
          e);
    }
    return convertFilePath;
  }

  public RunTroubleshootScriptResponse runTroubleshootScript(RunTroubleshootScriptRequest req)
      throws MobileHarnessException, InterruptedException {
    String scriptPath =
        switch (req.getScript()) {
          case RESET_USB_HUB -> prepareResetUsbHubScript();
          default ->
              throw new MobileHarnessException(
                  BasicErrorId.COMMAND_EXEC_FAIL,
                  "Unsupported troubleshoot script: " + req.getScript());
        };

    // Make sure the script is executable
    Path path = Path.of(scriptPath);
    if (!Files.isExecutable(path)) {
      try {
        commandExecutor.exec(Command.of("chmod", "+x", scriptPath));
      } catch (MobileHarnessException e) {
        logger.atWarning().withCause(e).log("Failed to chmod +x on script: %s", scriptPath);
      }
    }

    // Prefix each line so the two logical streams stay separable, and so an operator scanning
    // the lab server log for a specific script can find every line with one grep.
    String tag = "[troubleshoot-script:" + req.getScript().name() + "]";
    try {
      CommandResult result =
          commandExecutor.exec(
              Command.of(scriptPath)
                  .timeout(Duration.ofMinutes(3))
                  .onStdout(does(line -> logger.atInfo().log("%s %s", tag, line)))
                  .onStderr(does(line -> logger.atWarning().log("%s %s", tag, line))));
      return RunTroubleshootScriptResponse.newBuilder()
          .setExitCode(result.exitCode())
          .setStdout(result.stdout())
          .setStderr(result.stderr())
          .build();
    } catch (MobileHarnessException e) {
      throw new MobileHarnessException(
          BasicErrorId.COMMAND_EXEC_FAIL,
          "Failed to execute troubleshoot script: " + req.getScript(),
          e);
    }
  }

  /**
   * Prepares the RESET_USB_HUB script and returns its path. In google3, it checks that no device is
   * busy and extracts the script resource to a file. The open-source build doesn't have the script,
   * so it always throws there.
   *
   * @throws MobileHarnessException if some devices are busy or the script cannot be extracted, or
   *     always in the open-source build
   */
  private String prepareResetUsbHubScript() throws MobileHarnessException, InterruptedException {
    throw new MobileHarnessException(
        InfraErrorId.LAB_RPC_DEVICE_OPS_TROUBLESHOOT_SCRIPT_NOT_SUPPORTED,
        "Troubleshoot script RESET_USB_HUB is not supported in this lab server");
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
