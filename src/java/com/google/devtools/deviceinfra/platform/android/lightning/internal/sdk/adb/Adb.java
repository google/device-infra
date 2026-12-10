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

package com.google.devtools.deviceinfra.platform.android.lightning.internal.sdk.adb;

import static com.google.common.base.Preconditions.checkArgument;
import static com.google.common.base.StandardSystemProperty.JAVA_IO_TMPDIR;

import com.google.common.annotations.VisibleForTesting;
import com.google.common.base.CharMatcher;
import com.google.common.base.Joiner;
import com.google.common.base.Strings;
import com.google.common.base.Suppliers;
import com.google.common.base.Utf8;
import com.google.common.collect.ImmutableSet;
import com.google.common.flogger.FluentLogger;
import com.google.devtools.deviceinfra.platform.android.lightning.internal.sdk.adb.initializer.AdbInitializer;
import com.google.devtools.mobileharness.api.model.error.AndroidErrorId;
import com.google.devtools.mobileharness.api.model.error.MobileHarnessException;
import com.google.devtools.mobileharness.platform.android.sdktool.proto.Adb.AdbParam;
import com.google.devtools.mobileharness.shared.util.base.StrUtil;
import com.google.devtools.mobileharness.shared.util.command.Command;
import com.google.devtools.mobileharness.shared.util.command.CommandException;
import com.google.devtools.mobileharness.shared.util.command.CommandExecutor;
import com.google.devtools.mobileharness.shared.util.command.CommandFailureException;
import com.google.devtools.mobileharness.shared.util.command.CommandProcess;
import com.google.devtools.mobileharness.shared.util.command.CommandResult;
import com.google.devtools.mobileharness.shared.util.command.CommandStartException;
import com.google.devtools.mobileharness.shared.util.command.CommandTimeoutException;
import com.google.devtools.mobileharness.shared.util.command.LineCallback;
import com.google.devtools.mobileharness.shared.util.command.Timeout;
import com.google.devtools.mobileharness.shared.util.concurrent.MobileHarnessCallable;
import com.google.devtools.mobileharness.shared.util.file.local.LocalFileUtil;
import com.google.devtools.mobileharness.shared.util.flags.Flags;
import com.google.devtools.mobileharness.shared.util.path.PathUtil;
import com.google.devtools.mobileharness.shared.util.time.Sleeper;
import com.google.errorprone.annotations.CanIgnoreReturnValue;
import java.io.File;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Arrays;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.annotation.Nullable;
import org.apache.commons.lang3.ArrayUtils;

/**
 * Executor for invoking ADB command line tools from Android SDK.
 *
 * <p>For command output, Adb uses "\r\n" as line separator on SDK<=23, while uses "\n" as line
 * separator on SDK>23. It's callers' responsibility to parse it correctly.
 */
public class Adb {

  private static final FluentLogger logger = FluentLogger.forEnclosingClass();

  private static final AdbInitializer ADB_INITIALIZER = new AdbInitializer();

  /** Default timeout of running commands. */
  private static final Duration DEFAULT_ADB_COMMAND_TIMEOUT = Constants.DEFAULT_ADB_COMMAND_TIMEOUT;

  /** Default success exit code for adb command. */
  @VisibleForTesting static final int DEFAULT_ADB_SUCCESS_EXIT_CODE = 0;

  /** Default max attempt times if requiring retry. */
  @VisibleForTesting
  static final int DEFAULT_RETRY_ATTEMPTS = Flags.adbCommandRetryAttempts.getNonNull();

  @VisibleForTesting
  static final Duration RETRY_INTERVAL = Flags.adbCommandRetryInterval.getNonNull();

  @VisibleForTesting final Sleeper sleeper = Sleeper.defaultSleeper();

  /**
   * Max length of a command that can be run directly via adb shell without script-file fallback
   * (4096 - 6 UTF-8 bytes for the {@code shell:<command>} protocol prefix on API below 24).
   */
  public static final int MAX_ADB_SHELL_COMMAND_SIZE = 4090;

  private static final CharMatcher INVALID_SENSITIVE_STDIN_CHARS = CharMatcher.anyOf("\n\r\0");

  /** Shell binary on Android device. */
  private static final String SHELL_BINARY = "/system/bin/sh";

  /** The prefix of the temporary script file on the device. */
  private static final String DEVICE_SCRIPT_PREFIX = "adb_shell_command_";

  /** The directory to store the temporary script file on the device. */
  private static final String DEVICE_TEMP_DIR = "/data/local/tmp/";

  private static final Pattern ADB_VERSION_PATTERN = Pattern.compile("Version\\s+([^\\s]+)");

  /**
   * Returns whether {@code stdinInput} is valid for {@link #runShellWithSensitiveStdin} (contains
   * no newline ({@code \n}), carriage return ({@code \r}), or NUL ({@code \0}) characters).
   */
  public static boolean isValidSensitiveStdin(String stdinInput) {
    return INVALID_SENSITIVE_STDIN_CHARS.matchesNoneOf(stdinInput);
  }

  private final Supplier<AdbParam> adbParamSupplier;

  private final Supplier<CommandExecutor> commandExecutorSupplier;

  /**
   * The default {@link LineCallback} to use in {@link Adb}'s various run() methods, when one is not
   * provided.
   */
  private volatile OutputCallbackImpl defaultOutputCallback;

  public Adb() {
    this(ADB_INITIALIZER::initializeAdbEnvironment, new CommandExecutor());
  }

  private Adb(Supplier<AdbParam> adbParamSupplier, CommandExecutor commandExecutor) {
    this(
        adbParamSupplier,
        Suppliers.memoize(() -> {
          commandExecutor.setBaseEnvironment(adbParamSupplier.get().getCmdBaseEnvVarsMap());
          return commandExecutor;
        }));
  }

  @VisibleForTesting
  Adb(Supplier<AdbParam> adbParamSupplier, Supplier<CommandExecutor> commandExecutorSupplier) {
    this.adbParamSupplier = adbParamSupplier;
    this.commandExecutorSupplier = commandExecutorSupplier;
  }

  public String getAdbPath() {
    return adbParamSupplier.get().getAdbPath();
  }

  public String getAdbKeyPath() {
    return adbParamSupplier.get().getAdbKeyPath();
  }

  public int getAdbServerPort() {
    return adbParamSupplier.get().getAdbServerPort();
  }

  public String getAdbServerHost() {
    return adbParamSupplier.get().getAdbServerHost();
  }

  public Command getAdbCommand() {
    return Command.of(getAdbPath())
        .timeout(DEFAULT_ADB_COMMAND_TIMEOUT)
        .redirectStderr(Flags.defaultAdbCommandRedirectStderr.getNonNull())
        .successExitCodes(ImmutableSet.of(DEFAULT_ADB_SUCCESS_EXIT_CODE));
  }

  /** StockAdbPath is the native Adb binary path from {@code AdbParam}. */
  public String getStockAdbPath() {
    return adbParamSupplier.get().getStockAdbPath();
  }

  /**
   * Enables adb command output to be logged to the class logger. Note that this is done via a
   * {@link LineCallback}, so if a callback is passed explicitly into a run() or runWithRetry()
   * method, this logging will not take effect
   *
   * <p>WARNING: This will log ALL command output for this instance of Adb. Take caution to make
   * sure this won't unintentionally spam your log.
   */
  public void enableCommandOutputLogging() {
    defaultOutputCallback = new OutputCallbackImpl();
  }

  /**
   * Gets the adb version.
   *
   * @throws InterruptedException if the thread execution is interrupted
   */
  public Optional<String> getVersion() throws InterruptedException {
    try {
      String output = run(new String[] {"version"});
      // Example output 1:
      // Android Debug Bridge version 1.0.41
      // Version 34.0.4-10411341
      // Installed as /usr/bin/adb
      // Example output 2:
      // Command 'adb' not found, but can be installed with:
      // sudo apt install adb
      Matcher matcher = ADB_VERSION_PATTERN.matcher(output);
      if (matcher.find()) {
        return Optional.of(matcher.group(1));
      }
      return Optional.empty();
    } catch (MobileHarnessException e) {
      logger.atWarning().log("Failed to get adb version: %s", e.getMessage());
      return Optional.empty();
    }
  }

  /**
   * Runs ADB command with default timeout.
   *
   * @param args adb command line arguments
   * @return command adb command std output
   * @throws MobileHarnessException if fails to execute the command or timeout
   * @throws InterruptedException if the thread executing the command is interrupted
   */
  public String run(String[] args) throws MobileHarnessException, InterruptedException {
    return run(args, /* timeout= */ null, /* lineCallback= */ null);
  }

  /**
   * Runs ADB command with a given timeout.
   *
   * @param args adb command line arguments
   * @param timeout time to wait for the command to complete, or null for default timeout
   * @return command adb command std output
   * @throws MobileHarnessException if fails to execute the command or timeout
   * @throws InterruptedException if the thread executing the command is interrupted
   */
  public String run(String[] args, @Nullable Duration timeout)
      throws MobileHarnessException, InterruptedException {
    return run(args, timeout, /* lineCallback= */ null);
  }

  /**
   * Runs ADB command with a given timeout and {@link LineCallback}.
   *
   * @param args adb command line arguments
   * @param timeout time to wait for the command to complete, or null for default timeout
   * @param lineCallback callback for each line of std/err output
   * @return command adb command std output
   * @throws MobileHarnessException if fails to execute the command or timeout
   * @throws InterruptedException if the thread executing the command is interrupted
   */
  public String run(String[] args, @Nullable Duration timeout, @Nullable LineCallback lineCallback)
      throws MobileHarnessException, InterruptedException {
    return runInternal(args, timeout, lineCallback, /* redirectStderr= */ null);
  }

  /**
   * Runs ADB command with a given timeout and stderr redirection setting.
   *
   * @param args adb command line arguments
   * @param timeout time to wait for the command to complete, or null for default timeout
   * @param redirectStderr whether to redirect stderr into stdout
   * @return command adb command std output
   * @throws MobileHarnessException if fails to execute the command or timeout
   * @throws InterruptedException if the thread executing the command is interrupted
   */
  public String run(String[] args, @Nullable Duration timeout, boolean redirectStderr)
      throws MobileHarnessException, InterruptedException {
    return runInternal(args, timeout, /* lineCallback= */ null, redirectStderr);
  }

  /**
   * Runs ADB command line tools against a specific device.
   *
   * @param serial device serial number
   * @param args ADB command line arguments
   * @return command std output
   * @throws MobileHarnessException if fails to execute the command or timeout
   * @throws InterruptedException if the thread executing the command is interrupted
   */
  public String run(String serial, String[] args)
      throws MobileHarnessException, InterruptedException {
    return run(serial, args, /* timeout= */ null, /* lineCallback= */ null);
  }

  /**
   * Runs ADB command line tools against a specific device within the specified time.
   *
   * @param serial device serial number
   * @param args ADB command line arguments
   * @param timeout max execution time
   * @return command std output
   * @throws MobileHarnessException if fails to execute the command or timeout
   * @throws InterruptedException if the thread executing the command is interrupted
   */
  public String run(String serial, String[] args, @Nullable Duration timeout)
      throws MobileHarnessException, InterruptedException {
    return run(serial, args, timeout, /* lineCallback= */ null);
  }

  /**
   * Runs ADB command line tools against a specific device within the specified time.
   *
   * @param serial device serial number
   * @param args ADB command line arguments
   * @param timeout max execution time
   * @param lineCallback callback for each line of std/err output
   * @return command std output
   * @throws MobileHarnessException if fails to execute the command or timeout
   * @throws InterruptedException if the thread executing the command is interrupted
   */
  public String run(
      String serial, String[] args, @Nullable Duration timeout, @Nullable LineCallback lineCallback)
      throws MobileHarnessException, InterruptedException {
    return run(ArrayUtils.addAll(new String[] {"-s", serial}, args), timeout, lineCallback);
  }

  /**
   * Run {@link Command} with executable as {@link #getAdbPath()}. This method is for advance usage
   * of Adb.
   *
   * @param command the {@link Command} to be executed
   * @throws MobileHarnessException if fails to execute the commands or timeout
   * @throws InterruptedException if the thread executing the commands is interrupted
   */
  public CommandResult run(Command command) throws MobileHarnessException, InterruptedException {
    // Override the executable to default adb.
    command = command.executable(getAdbPath());
    return syncCommand(command);
  }

  /**
   * Runs ADB command with retry.
   *
   * @param args adb command line arguments
   * @return command std output
   * @throws MobileHarnessException if fails to execute the command or timeout
   * @throws InterruptedException if the thread executing the command is interrupted
   */
  public String runWithRetry(String[] args) throws MobileHarnessException, InterruptedException {
    return runWithRetry(args, /* timeout= */ null);
  }

  /**
   * Runs ADB command with retry.
   *
   * @param args adb command line arguments
   * @param timeout max execution time for each attempt
   * @return command std output
   * @throws MobileHarnessException if fails to execute the command or timeout
   * @throws InterruptedException if the thread executing the command is interrupted
   */
  public String runWithRetry(String[] args, @Nullable Duration timeout)
      throws MobileHarnessException, InterruptedException {
    MobileHarnessException error = null;
    for (int i = 0; i < DEFAULT_RETRY_ATTEMPTS; i++) {
      try {
        String output = run(args, timeout);
        if (error != null) {
          logger.atWarning().log(
              "%s",
              String.format(
                  "adb command succeed after retry %s times, last error:%n%s",
                  i, error.getMessage()));
        }
        return output;
      } catch (MobileHarnessException e) {
        error = e;
      }
      sleeper.sleep(RETRY_INTERVAL);
    }
    throw new MobileHarnessException(
        AndroidErrorId.ANDROID_ADB_CMD_RETRY_ERROR,
        String.format(
            "Abort adb command after attempting %d times:%n%s",
            DEFAULT_RETRY_ATTEMPTS, error.getMessage()),
        error);
  }

  /**
   * Runs ADB command with retry against a specific device.
   *
   * @param serial device serial number
   * @param args adb command line arguments
   * @return command std output
   * @throws MobileHarnessException if fails to execute the command or timeout
   * @throws InterruptedException if the thread executing the command is interrupted
   */
  public String runWithRetry(String serial, String[] args)
      throws MobileHarnessException, InterruptedException {
    return runWithRetry(serial, args, /* timeout= */ null, /* lineCallback= */ null);
  }

  /**
   * Runs ADB command with retry against a specific device.
   *
   * @param serial device serial number
   * @param args adb command line arguments
   * @param timeout max execution time for each attempt
   * @return command std output
   * @throws MobileHarnessException if fails to execute the command or timeout
   * @throws InterruptedException if the thread executing the command is interrupted
   */
  public String runWithRetry(String serial, String[] args, @Nullable Duration timeout)
      throws MobileHarnessException, InterruptedException {
    return runWithRetry(serial, args, timeout, /* lineCallback= */ null);
  }

  /**
   * Runs ADB command with retry against a specific device.
   *
   * @param serial device serial number
   * @param args adb command line arguments
   * @param timeout max execution time for each attempt
   * @param lineCallback callback for each line of std/err output
   * @return command std output
   * @throws MobileHarnessException if fails to execute the command or timeout
   * @throws InterruptedException if the thread executing the command is interrupted
   */
  public String runWithRetry(
      String serial, String[] args, @Nullable Duration timeout, @Nullable LineCallback lineCallback)
      throws MobileHarnessException, InterruptedException {
    MobileHarnessException error = null;
    for (int i = 0; i < DEFAULT_RETRY_ATTEMPTS; i++) {
      try {
        String output = run(serial, args, timeout, lineCallback);
        if (error != null) {
          logger.atWarning().log(
              "%s",
              String.format(
                  "adb command succeed after retry %s times, last error:%n%s",
                  i, error.getMessage()));
        }
        return output;
      } catch (MobileHarnessException e) {
        error = e;
      }
      sleeper.sleep(RETRY_INTERVAL);
    }
    throw new MobileHarnessException(
        AndroidErrorId.ANDROID_ADB_CMD_RETRY_ERROR,
        String.format(
            "Abort adb command after attempting %d times:%n%s",
            DEFAULT_RETRY_ATTEMPTS, error.getMessage()),
        error);
  }

  /**
   * Runs an adb shell command. The method will return empty string if you pass in a null or empty
   * command.
   *
   * @param serial device serial number
   * @param command the shell command
   * @return command std output
   * @throws MobileHarnessException if fails to execute the commands or timeout
   * @throws InterruptedException if the thread executing the commands is interrupted
   */
  public String runShell(String serial, String command)
      throws MobileHarnessException, InterruptedException {
    return runShell(serial, command, /* timeout= */ null, /* lineCallback= */ null);
  }

  /**
   * Runs an adb shell command. The method will return empty string if you pass in a null or empty
   * command.
   *
   * @param serial device serial number
   * @param command the shell command
   * @param timeout max execution time
   * @throws MobileHarnessException if fails to execute the commands or timeout
   * @throws InterruptedException if the thread executing the commands is interrupted
   */
  public String runShell(String serial, String command, @Nullable Duration timeout)
      throws MobileHarnessException, InterruptedException {
    return runShell(serial, command, timeout, /* lineCallback= */ null);
  }

  /**
   * Runs an adb shell command. The method will return empty string if you pass in a null or empty
   * command.
   *
   * @param serial device serial number
   * @param command the shell command
   * @param timeout max execution time
   * @param lineCallback callback for each line of std/err output
   * @return command std output
   * @throws MobileHarnessException if fails to execute the commands or timeout
   * @throws InterruptedException if the thread executing the commands is interrupted
   */
  @CanIgnoreReturnValue
  public String runShell(
      String serial,
      String command,
      @Nullable Duration timeout,
      @Nullable LineCallback lineCallback)
      throws MobileHarnessException, InterruptedException {
    if (StrUtil.isEmptyOrWhitespace(command)) {
      return "";
    }

    return runShell(serial, new String[] {command}, timeout, lineCallback);
  }

  /**
   * Runs an adb shell command. ADB shell remote exit code can be disabled thru this method as
   * historical behavior (Android API < 23).
   *
   * @param serial device serial number
   * @param command the shell command
   * @param disableRemoteExitCode disable shell remote exit codes and always return 0
   * @param timeout max execution time
   * @param lineCallback callback for each line of std/err output
   * @throws MobileHarnessException if fails to execute the commands or timeout
   * @throws InterruptedException if the thread executing the commands is interrupted
   */
  public String runShell(
      String serial,
      String command,
      boolean disableRemoteExitCode,
      @Nullable Duration timeout,
      @Nullable LineCallback lineCallback)
      throws MobileHarnessException, InterruptedException {
    if (StrUtil.isEmptyOrWhitespace(command)) {
      return "";
    }

    return runShell(
        serial,
        disableRemoteExitCode ? new String[] {"-x", command} : new String[] {command},
        timeout,
        lineCallback);
  }

  /**
   * Runs an adb shell command. The method will return empty string if you pass in a null or empty
   * command.
   *
   * @param serial device serial number
   * @param command the shell command as a String array
   * @param timeout max execution time
   * @param lineCallback callback for each line of std/err output
   * @return command std output
   * @throws MobileHarnessException if fails to execute the commands or timeout
   * @throws InterruptedException if the thread executing the commands is interrupted
   */
  public String runShell(
      String serial,
      String[] command,
      @Nullable Duration timeout,
      @Nullable LineCallback lineCallback)
      throws MobileHarnessException, InterruptedException {
    if (command == null || command.length == 0) {
      return "";
    }

    long commandUtf8Length = getCommandUtf8Length(command);
    if (commandUtf8Length <= MAX_ADB_SHELL_COMMAND_SIZE) {
      return run(serial, ArrayUtils.addAll(new String[] {"shell"}, command), timeout, lineCallback);
    }

    // If the command is longer than MAX_ADB_SHELL_COMMAND_SIZE, we need to put the command in a
    // script file on the device and execute the script file.
    logger.atInfo().log(
        "Command length %d exceeds the limit %d, using a script file.",
        commandUtf8Length, MAX_ADB_SHELL_COMMAND_SIZE);

    return runShellWithScript(serial, command, timeout, lineCallback);
  }

  /**
   * Runs an adb shell command asynchronously.
   *
   * @param serial device serial number
   * @param command the shell command
   * @param timeout the shell command timeout
   * @return a {@link CommandProcess} representing pending completion of the command
   * @throws MobileHarnessException if fails to execute the commands or timeout
   * @throws InterruptedException if the thread executing the commands is interrupted
   */
  public CommandProcess runShellAsync(String serial, String command, Duration timeout)
      throws MobileHarnessException, InterruptedException {
    return runShellAsync(serial, new String[] {command}, timeout);
  }

  /**
   * Runs an adb shell command asynchronously.
   *
   * @param serial device serial number
   * @param command the shell command
   * @param timeout the shell command timeout
   * @param lineCallback callback for each line of std/err output
   * @return a {@link CommandProcess} representing pending completion of the command
   * @throws MobileHarnessException if fails to execute the commands or timeout
   * @throws InterruptedException if the thread executing the commands is interrupted
   */
  public CommandProcess runShellAsync(
      String serial, String command, Duration timeout, LineCallback lineCallback)
      throws MobileHarnessException, InterruptedException {
    return runShellAsync(serial, new String[] {command}, timeout, lineCallback);
  }

  /**
   * Runs an adb shell command asynchronously.
   *
   * @param serial device serial number
   * @param command the shell command
   * @param timeout the shell command timeout
   * @return a {@link CommandProcess} representing pending completion of the command
   * @throws MobileHarnessException if fails to execute the commands or timeout
   * @throws InterruptedException if the thread executing the commands is interrupted
   */
  public CommandProcess runShellAsync(String serial, String[] command, Duration timeout)
      throws MobileHarnessException, InterruptedException {
    return runShellAsync(serial, command, timeout, /* lineCallback= */ null);
  }

  /**
   * Runs an adb shell command asynchronously.
   *
   * @param serial device serial number
   * @param command the shell command
   * @param timeout the shell command timeout
   * @param lineCallback callback for each line of std/err output
   * @return a {@link CommandProcess} representing pending completion of the command
   * @throws MobileHarnessException if fails to execute the commands or timeout
   * @throws InterruptedException if the thread executing the commands is interrupted
   */
  public CommandProcess runShellAsync(
      String serial, String[] command, Duration timeout, @Nullable LineCallback lineCallback)
      throws MobileHarnessException, InterruptedException {
    ImmutableSet<Integer> successExitCodes = ImmutableSet.of(DEFAULT_ADB_SUCCESS_EXIT_CODE);
    String commandStr = String.join(" ", command);

    Consumer<CommandResult> exitCallback =
        commandResult -> {
          int exitCode = commandResult.exitCode();
          if (successExitCodes.contains(exitCode)) {
            logger.atInfo().log(
                "Background command [%s] on device %s finished.", commandStr, serial);
          } else if (exitCode == 143) {
            // The command is killed.
            logger.atInfo().log("Background command [%s] on device %s killed.", commandStr, serial);
          } else {
            logger.atWarning().log("Error from background command: %s", commandResult);
          }
        };

    Runnable timeoutCallback =
        () ->
            logger.atWarning().log(
                "Background command [%s] on device %s timeout.", commandStr, serial);

    LineCallback defaultOutputCallback =
        new OutputCallbackImpl(String.format("Command [%s] output:", commandStr));

    Command newCommand =
        getAdbCommand()
            .args(ArrayUtils.addAll(new String[] {"-s", serial, "shell"}, command))
            .timeout(timeout)
            .onTimeout(timeoutCallback)
            .onStdout(lineCallback != null ? lineCallback : defaultOutputCallback)
            .onExit(exitCallback);

    return asyncCommand(newCommand);
  }

  /**
   * Runs an adb shell command with retry. The method will return empty string if you pass in a null
   * or empty command.
   *
   * @param serial device serial number
   * @param command the shell command
   * @throws MobileHarnessException if fails to execute the commands or timeout
   * @throws InterruptedException if the thread executing the commands is interrupted
   */
  @CanIgnoreReturnValue
  public String runShellWithRetry(String serial, String command)
      throws MobileHarnessException, InterruptedException {
    return runShellWithRetry(serial, command, /* timeout= */ null, /* lineCallback= */ null);
  }

  /**
   * Runs an adb shell command with retry. The method will return empty string if you pass in a null
   * or empty command.
   *
   * @param serial device serial number
   * @param command the shell command
   * @param timeout max execution time for each attempt
   * @throws MobileHarnessException if fails to execute the commands or timeout
   * @throws InterruptedException if the thread executing the commands is interrupted
   */
  public String runShellWithRetry(String serial, String command, @Nullable Duration timeout)
      throws MobileHarnessException, InterruptedException {
    return runShellWithRetry(serial, command, timeout, /* lineCallback= */ null);
  }

  /**
   * Runs an adb shell command with retry. The method will return empty string if you pass in a null
   * or empty command.
   *
   * @param serial device serial number
   * @param command the shell command
   * @param timeout max execution time for each attempt
   * @param lineCallback callback for each line of std/err output
   * @throws MobileHarnessException if fails to execute the commands or timeout
   * @throws InterruptedException if the thread executing the commands is interrupted
   */
  public String runShellWithRetry(
      String serial,
      String command,
      @Nullable Duration timeout,
      @Nullable LineCallback lineCallback)
      throws MobileHarnessException, InterruptedException {
    return runShellWithRetry(serial, new String[] {command}, timeout, lineCallback);
  }

  /**
   * Runs an adb shell command with retry. The method will return empty string if you pass in a null
   * or empty command.
   *
   * @param serial device serial number
   * @param command the shell command as a String array
   * @param timeout max execution time in milliseconds of each attempt
   * @param lineCallback callback for each line of std/err output
   * @throws MobileHarnessException if fails to execute the commands or timeout
   * @throws InterruptedException if the thread executing the commands is interrupted
   */
  public String runShellWithRetry(
      String serial,
      String[] command,
      @Nullable Duration timeout,
      @Nullable LineCallback lineCallback)
      throws MobileHarnessException, InterruptedException {
    return runShellCommandWithRetry(() -> runShell(serial, command, timeout, lineCallback));
  }

  /**
   * Runs an adb shell command, piping {@code stdinInput} as a single sensitive line to standard
   * input and closing stdin immediately afterward so sensitive values do not appear in command
   * arguments or stdin failure logs.
   *
   * <p>The command length must not exceed 4090 UTF-8 bytes (script file fallback is not supported),
   * and {@code stdinInput} must not contain newline or NUL characters.
   *
   * @param serial device serial number
   * @param command the shell command
   * @param stdinInput single-line sensitive input piped to the shell command's standard input
   * @param timeout max execution time, or null for default timeout
   * @return command std output
   * @throws MobileHarnessException if fails to execute the command or timeout
   * @throws InterruptedException if the thread executing the command is interrupted
   */
  @CanIgnoreReturnValue
  public String runShellWithSensitiveStdin(
      String serial, String command, String stdinInput, @Nullable Duration timeout)
      throws MobileHarnessException, InterruptedException {
    checkArgument(
        isValidSensitiveStdin(stdinInput), "stdinInput must not contain newline or NUL characters");
    if (StrUtil.isEmptyOrWhitespace(command)) {
      return "";
    }
    checkArgument(
        Utf8.encodedLength(command) <= MAX_ADB_SHELL_COMMAND_SIZE,
        "Command length exceeds limit %s UTF-8 bytes",
        MAX_ADB_SHELL_COMMAND_SIZE);
    Command adbCommand =
        getAdbCommand()
            .args("-s", serial, "shell", command)
            .sensitiveInputLn(stdinInput)
            .closeStdinAfterInput();
    if (timeout != null) {
      adbCommand = adbCommand.timeout(timeout);
    }
    return syncCommand(adbCommand).stdoutWithoutTrailingLineTerminator();
  }

  /**
   * Runs an adb shell command with retry, piping {@code stdinInput} as a single sensitive line to
   * standard input and closing stdin immediately afterward so sensitive values do not appear in
   * command arguments or stdin failure logs.
   *
   * <p>The command length must not exceed 4090 UTF-8 bytes (script file fallback is not supported),
   * and {@code stdinInput} must not contain newline or NUL characters.
   *
   * @param serial device serial number
   * @param command the shell command
   * @param stdinInput single-line sensitive input piped to the shell command's standard input
   * @return command std output
   * @throws MobileHarnessException if fails to execute the command or timeout
   * @throws InterruptedException if the thread executing the command is interrupted
   */
  @CanIgnoreReturnValue
  public String runShellWithSensitiveStdinWithRetry(
      String serial, String command, String stdinInput)
      throws MobileHarnessException, InterruptedException {
    return runShellCommandWithRetry(
        () -> runShellWithSensitiveStdin(serial, command, stdinInput, /* timeout= */ null));
  }

  private String runShellCommandWithRetry(MobileHarnessCallable<String> command)
      throws MobileHarnessException, InterruptedException {
    MobileHarnessException error = null;
    for (int i = 0; i < DEFAULT_RETRY_ATTEMPTS; i++) {
      try {
        String output = command.call();
        if (error != null) {
          logger.atWarning().log(
              "adb shell command succeed after retry %s times, last error:%n%s",
              i, error.getMessage());
        }
        return output;
      } catch (MobileHarnessException e) {
        error = e;
      }
      sleeper.sleep(RETRY_INTERVAL);
    }
    throw new MobileHarnessException(
        AndroidErrorId.ANDROID_ADB_CMD_RETRY_ERROR,
        String.format(
            "Abort adb shell command after attempting %d times:%n%s",
            DEFAULT_RETRY_ATTEMPTS, error.getMessage()),
        error);
  }

  /**
   * Run {@link Command} in async way with executable as {@link #getAdbPath()}. This method is for
   * advance usage of Adb.
   *
   * @param command the {@link Command} to be executed
   * @throws MobileHarnessException if fails to execute the commands or timeout
   */
  public CommandProcess runAsync(Command command) throws MobileHarnessException {
    // Override the executable to default adb.
    command = command.executable(getAdbPath());
    return asyncCommand(command);
  }

  private CommandResult syncCommand(Command command)
      throws MobileHarnessException, InterruptedException {
    if (command.getStdoutLineCallback().isEmpty() && defaultOutputCallback != null) {
      command = command.onStdout(defaultOutputCallback);
    }

    // Adds extra ADB command timeout.
    command = command.timeout(addExtraAdbCommandTimeout(command.getTimeout().orElse(null)));

    try {
      return commandExecutorSupplier.get().exec(command);
    } catch (CommandException e) {
      if (e instanceof CommandStartException) {
        throw new MobileHarnessException(
            AndroidErrorId.ANDROID_ADB_SYNC_CMD_START_ERROR, e.getMessage(), e);
      }
      if (e instanceof CommandFailureException commandFailureException) {
        // Exit code 134 means the program received SIGABRT, as a result of a failed assertion.
        if (commandFailureException.result() != null
            && commandFailureException.result().exitCode() == 134) {
          throw new MobileHarnessException(
              AndroidErrorId.ANDROID_ADB_SYNC_CMD_EXECUTION_ASSERTION_FAILURE, e.getMessage(), e);
        } else {
          throw new MobileHarnessException(
              AndroidErrorId.ANDROID_ADB_SYNC_CMD_EXECUTION_FAILURE, e.getMessage(), e);
        }
      }
      if (e instanceof CommandTimeoutException) {
        throw new MobileHarnessException(
            AndroidErrorId.ANDROID_ADB_SYNC_CMD_EXECUTION_TIMEOUT, e.getMessage(), e);
      } else {
        throw new MobileHarnessException(
            AndroidErrorId.ANDROID_ADB_SYNC_CMD_EXECUTION_ERROR, e.getMessage(), e);
      }
    }
  }

  private CommandProcess asyncCommand(Command command) throws MobileHarnessException {
    if (command.getStdoutLineCallback().isEmpty() && defaultOutputCallback != null) {
      command = command.onStdout(defaultOutputCallback);
    }

    // Adds extra ADB command timeout.
    command = command.timeout(addExtraAdbCommandTimeout(command.getTimeout().orElse(null)));

    try {
      return commandExecutorSupplier.get().start(command);
    } catch (CommandStartException e) {
      throw new MobileHarnessException(
          AndroidErrorId.ANDROID_ADB_ASYNC_CMD_START_ERROR, e.getMessage(), e);
    }
  }

  private String runInternal(
      String[] args,
      @Nullable Duration timeout,
      @Nullable LineCallback lineCallback,
      @Nullable Boolean redirectStderr)
      throws MobileHarnessException, InterruptedException {
    Command command = getAdbCommand().args(args);
    if (timeout != null) {
      command = command.timeout(timeout);
    }

    if (lineCallback != null) {
      command = command.onStdout(lineCallback);
    }

    if (redirectStderr != null) {
      command = command.redirectStderr(redirectStderr);
    }

    return syncCommand(command).stdoutWithoutTrailingLineTerminator();
  }

  /**
   * Adds {@linkplain Flags#extraAdbCommandTimeout extra ADB command timeout} to a command timeout.
   *
   * <p>If the original timeout is {@code null}, the {@linkplain CommandExecutor#getDefaultTimeout()
   * default timeout} of the command executor will be used as the original timeout.
   *
   * <p>If the {@linkplain Timeout#getPeriod() period} of the original timeout is empty, returns the
   * original timeout directly. Otherwise, returns a timeout whose period is the original period
   * <b>plus</b> the extra ADB command timeout.
   */
  private Timeout addExtraAdbCommandTimeout(@Nullable Timeout originalTimeout) {
    if (originalTimeout == null) {
      originalTimeout = commandExecutorSupplier.get().getDefaultTimeout();
    }
    Optional<Duration> originalPeriod = originalTimeout.getPeriod();
    if (originalPeriod.isEmpty()) {
      return originalTimeout;
    }
    Duration newPeriod = originalPeriod.get().plus(Flags.extraAdbCommandTimeout.getNonNull());
    return originalTimeout.withFixed(newPeriod);
  }

  /** Output callback to log to {@link Adb}'s class logger. */
  private static class OutputCallbackImpl implements LineCallback {
    private final String tag;

    /** Creates a callback to print to the ADB logger. */
    OutputCallbackImpl() {
      this("");
    }

    /** Creates a callback to print to the ADB logger with the given tag. */
    OutputCallbackImpl(String tag) {
      this.tag = Strings.isNullOrEmpty(tag) ? "" : String.format("%s ", tag);
    }

    @Override
    public LineCallback.Response onLine(String line) {
      Adb.logger.atInfo().log("%s%s", tag, line);
      return LineCallback.Response.empty();
    }
  }

  private String runShellWithScript(
      String serial,
      String[] command,
      @Nullable Duration timeout,
      @Nullable LineCallback lineCallback)
      throws MobileHarnessException, InterruptedException {

    String[] shellArgs;
    String[] commandForScript = command;
    if (command.length > 0 && command[0].equals("-x")) {
      commandForScript = Arrays.copyOfRange(command, 1, command.length);
      shellArgs = new String[] {"shell", "-x"};
    } else {
      shellArgs = new String[] {"shell"};
    }

    String deviceScriptPath = pushCommandAsScript(serial, commandForScript);
    try {
      return run(
          serial,
          ArrayUtils.addAll(shellArgs, SHELL_BINARY, deviceScriptPath),
          timeout,
          lineCallback);
    } finally {
      try {
        var unused = run(serial, new String[] {"shell", "rm", deviceScriptPath});
      } catch (MobileHarnessException e) {
        logger.atWarning().withCause(e).log(
            "Failed to remove temporary script file %s on device %s", deviceScriptPath, serial);
      }
    }
  }

  private long getCommandUtf8Length(String[] command) {
    long commandUtf8Length = Math.max(0, command.length - 1);
    for (String element : command) {
      commandUtf8Length += Utf8.encodedLength(element);
    }
    return commandUtf8Length;
  }

  private String pushCommandAsScript(String serial, String[] command)
      throws MobileHarnessException, InterruptedException {
    String deviceScriptPath = null;
    // Assume that the command args are quoted properly.
    String fullCommand = Joiner.on(" ").join(command);
    LocalFileUtil localFileUtil = new LocalFileUtil();
    String localScriptPath =
        localFileUtil
            .createTempFile(Path.of(JAVA_IO_TMPDIR.value()), DEVICE_SCRIPT_PREFIX, ".sh")
            .toString();
    try {
      localFileUtil.writeToFile(localScriptPath, fullCommand);
      deviceScriptPath = PathUtil.join(DEVICE_TEMP_DIR, new File(localScriptPath).getName());
      String unused = run(serial, new String[] {"push", localScriptPath, deviceScriptPath});
      return deviceScriptPath;
    } finally {
      localFileUtil.removeFileOrDir(localScriptPath);
    }
  }
}
