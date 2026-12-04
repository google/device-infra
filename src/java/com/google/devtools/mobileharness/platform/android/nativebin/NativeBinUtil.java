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

package com.google.devtools.mobileharness.platform.android.nativebin;

import com.google.common.annotations.VisibleForTesting;
import com.google.common.flogger.FluentLogger;
import com.google.devtools.deviceinfra.platform.android.lightning.internal.sdk.adb.Adb;
import com.google.devtools.mobileharness.api.model.error.AndroidErrorId;
import com.google.devtools.mobileharness.api.model.error.MobileHarnessException;
import com.google.devtools.mobileharness.platform.android.file.AndroidFileUtil;
import com.google.devtools.mobileharness.shared.util.command.Command;
import com.google.devtools.mobileharness.shared.util.command.CommandResult;
import com.google.devtools.mobileharness.shared.util.path.PathUtil;
import com.google.errorprone.annotations.CanIgnoreReturnValue;

/**
 * Util class for running native bin on Android devices/emulators.
 *
 * <p>Please keep all methods in this class sorted in alphabetical order by name.
 */
public class NativeBinUtil {

  private static final FluentLogger logger = FluentLogger.forEnclosingClass();

  private final Adb adb;

  private final AndroidFileUtil androidFileUtil;

  public NativeBinUtil() {
    this(new Adb(), new AndroidFileUtil());
  }

  @VisibleForTesting
  NativeBinUtil(Adb adb, AndroidFileUtil androidFileUtil) {
    this.adb = adb;
    this.androidFileUtil = androidFileUtil;
  }

  /**
   * Runs native binary test.
   *
   * @param serial serial number of the device
   * @param nativeBinArgs arguments wrapper for running native binary test
   * @return command stdout output
   * @throws MobileHarnessException if fails to execute the commands or timeout
   * @throws InterruptedException if the thread executing the commands is interrupted
   */
  @CanIgnoreReturnValue
  public CommandResult runNativeBin(String serial, NativeBinArgs nativeBinArgs)
      throws MobileHarnessException, InterruptedException {
    String runDir = nativeBinArgs.runDirectory();
    String bin = nativeBinArgs.binary();
    String runAs = nativeBinArgs.runAs().orElse("").trim();
    String runEnvironment = nativeBinArgs.runEnvironment().orElse("").trim();
    String options = nativeBinArgs.options().orElse("").trim();
    String cpuAffinity = nativeBinArgs.cpuAffinity().orElse("").trim();

    androidFileUtil.makeFileExecutable(serial, PathUtil.join(runDir, bin));

    StringBuilder cmdBuilder = new StringBuilder(String.format("cd %s && ", runDir));
    if (!runAs.isEmpty()) {
      cmdBuilder.append(String.format("su %s ", runAs));
    }
    if (!runEnvironment.isEmpty()) {
      cmdBuilder.append(String.format("%s ", runEnvironment));
    }
    if (!cpuAffinity.isEmpty()) {
      cmdBuilder.append(String.format("taskset %s ", cpuAffinity));
    }
    cmdBuilder.append(String.format("./%s", bin));

    if (!options.isEmpty()) {
      cmdBuilder.append(" ").append(options);
    }

    Command cmd =
        adb.getAdbCommand()
            .args("-s", serial, "shell", cmdBuilder.toString())
            .timeout(nativeBinArgs.commandTimeout())
            .redirectStderr(nativeBinArgs.redirectStderr().orElse(true));
    if (nativeBinArgs.stdoutLineCallback().isPresent()) {
      cmd = cmd.onStdout(nativeBinArgs.stdoutLineCallback().get());
    }
    if (nativeBinArgs.stderrLineCallback().isPresent()) {
      cmd = cmd.onStderr(nativeBinArgs.stderrLineCallback().get());
    }

    logger.atInfo().log(
        "Running native bin on device %s with command %s", serial, cmd.getCommand());
    CommandResult commandResult = null;
    try {
      commandResult = adb.run(cmd);
    } catch (MobileHarnessException e) {
      if (e.getErrorId() == AndroidErrorId.ANDROID_ADB_SYNC_CMD_EXECUTION_TIMEOUT) {
        throw new MobileHarnessException(
            AndroidErrorId.NATIVE_BIN_UTIL_RUN_NATIVE_BIN_TIMEOUT, e.getMessage(), e);
      } else if (e.getErrorId() == AndroidErrorId.ANDROID_ADB_SYNC_CMD_EXECUTION_FAILURE) {
        throw new MobileHarnessException(
            AndroidErrorId.ANDROID_RUN_NATIVE_BIN_FAILURE, e.getMessage(), e);
      }
      throw e;
    }

    if (commandResult == null) {
      throw new MobileHarnessException(
          AndroidErrorId.NATIVE_BIN_UTIL_RUN_NATIVE_BIN_NULL_COMMAND_RESULT_ERROR,
          "Command result should not be null.");
    }

    return commandResult;
  }
}
