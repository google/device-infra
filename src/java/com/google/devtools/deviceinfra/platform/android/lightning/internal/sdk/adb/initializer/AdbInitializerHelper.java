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

package com.google.devtools.deviceinfra.platform.android.lightning.internal.sdk.adb.initializer;

import static com.google.common.base.Strings.isNullOrEmpty;

import com.google.common.base.CharMatcher;
import com.google.common.base.Splitter;
import com.google.common.collect.ImmutableSet;
import com.google.common.flogger.FluentLogger;
import com.google.devtools.mobileharness.api.model.error.MobileHarnessException;
import com.google.devtools.mobileharness.shared.util.command.Command;
import com.google.devtools.mobileharness.shared.util.command.CommandExecutor;
import com.google.devtools.mobileharness.shared.util.command.CommandResult;
import com.google.devtools.mobileharness.shared.util.error.MoreThrowables;
import com.google.devtools.mobileharness.shared.util.file.local.LocalFileUtil;
import com.google.devtools.mobileharness.shared.util.system.SystemUtil;
import com.google.devtools.mobileharness.shared.util.system.SystemUtil.KillSignal;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;

/** Helper util class for adb initialization. */
public final class AdbInitializerHelper {

  private static final FluentLogger logger = FluentLogger.forEnclosingClass();

  private static final int MIN_TCP_PORT = 1;
  private static final int MAX_TCP_PORT = 65535;
  private static final int PS_PID_INDEX = 1;
  private static final int PS_COMMAND_INDEX = 10;
  private static final String LOCAL_ADB_SERVER_HOST = "localhost";
  private static final String TCP_SOCKET_PREFIX = "tcp:";
  private static final String ACCEPTFD_SOCKET_PREFIX = "acceptfd:";
  private static final String ADB_SERVER_SOCKET_ENV_VAR = "ADB_SERVER_SOCKET";
  private static final String ANDROID_ADB_SERVER_ADDRESS_ENV_VAR = "ANDROID_ADB_SERVER_ADDRESS";
  private static final String ANDROID_ADB_SERVER_PORT_ENV_VAR = "ANDROID_ADB_SERVER_PORT";
  private static final ImmutableSet<String> ADB_OPTIONS_WITH_VALUE =
      ImmutableSet.of("-s", "-t", "--one-device", "--reply-fd");
  private static final ImmutableSet<String> ADB_STANDALONE_MODIFIERS =
      ImmutableSet.of("nodaemon", "-a", "-d", "-e", "--exit-on-write-error");
  private static final Splitter LINE_SPLITTER = Splitter.on('\n').omitEmptyStrings();
  private static final Splitter WHITESPACE_SPLITTER =
      Splitter.on(CharMatcher.whitespace()).omitEmptyStrings();

  /** Kills the local adb server listening on {@code adbServerPort}. */
  public static void killAdbServer(
      String adbPath, int adbServerPort, CommandExecutor commandExecutor, SystemUtil systemUtil) {
    if (!isValidTcpPort(adbServerPort)) {
      logger.atWarning().log(
          "Skip killing adb server because port %d is outside valid TCP range [%d, %d].",
          adbServerPort, MIN_TCP_PORT, MAX_TCP_PORT);
      return;
    }

    boolean adbKillServerCommandFailed = false;
    boolean needRefresh = false;
    ImmutableSet<Integer> pidsToKill = ImmutableSet.of();
    try {
      AdbServerProcesses adbProcesses = findAdbServerProcesses(adbPath, systemUtil, adbServerPort);
      if (adbProcesses.isEmpty()) {
        logger.atInfo().log(
            "No adb server processes found on port %d, skip killing adb server.", adbServerPort);
        return;
      }
      // Pass -H localhost explicitly so an inherited ANDROID_ADB_SERVER_ADDRESS cannot redirect
      // kill-server to a remote host when -P suppresses ADB_SERVER_SOCKET.
      CommandResult result =
          commandExecutor.exec(
              Command.of(
                      adbPath,
                      "-H",
                      LOCAL_ADB_SERVER_HOST,
                      "-P",
                      String.valueOf(adbServerPort),
                      "kill-server")
                  .timeout(Duration.ofMinutes(4)));
      logger.atInfo().log("The result of adb kill-server: %s", result);

      AdbServerProcesses adbProcessesAfterKill =
          findAdbServerProcesses(adbPath, systemUtil, adbServerPort);
      if (!adbProcessesAfterKill.matchingPortPids().isEmpty()) {
        adbKillServerCommandFailed = true;
        pidsToKill = adbProcessesAfterKill.matchingPortPids();
      }
    } catch (MobileHarnessException e) {
      adbKillServerCommandFailed = true;
      needRefresh = true;
      logger.atWarning().log("%s", MoreThrowables.shortDebugString(e));
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      logger.atWarning().log(
          "Interrupted when killing adb server: %s", MoreThrowables.shortDebugString(e));
      return;
    }

    if (!adbKillServerCommandFailed) {
      return;
    }

    boolean refreshFailed = false;
    if (needRefresh) {
      try {
        pidsToKill = findAdbServerProcesses(adbPath, systemUtil, adbServerPort).matchingPortPids();
      } catch (MobileHarnessException e) {
        refreshFailed = true;
        logger.atWarning().log(
            "Failed to refresh adb server processes on port %d; skipping SIGKILL: %s",
            adbServerPort, MoreThrowables.shortDebugString(e));
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
        logger.atWarning().log(
            "Interrupted when refreshing adb server processes on port %d: %s",
            adbServerPort, MoreThrowables.shortDebugString(e));
        return;
      }
    }

    if (pidsToKill.isEmpty()) {
      if (!refreshFailed) {
        logger.atWarning().log(
            "Failed to kill adb server process on port %d as no matching processes remain.",
            adbServerPort);
      }
    } else {
      for (int pid : pidsToKill) {
        if (pid <= 0) {
          continue;
        }
        try {
          systemUtil.killProcess(pid, KillSignal.SIGKILL);
          logger.atInfo().log(
              "Killed adb server process %d on port %d with SIGKILL.", pid, adbServerPort);
        } catch (MobileHarnessException e) {
          logger.atWarning().log("%s", MoreThrowables.shortDebugString(e));
        } catch (InterruptedException e) {
          Thread.currentThread().interrupt();
          logger.atWarning().log(
              "Interrupted when killing adb server process %d: %s",
              pid, MoreThrowables.shortDebugString(e));
          return;
        }
      }
    }
    try {
      String processes = systemUtil.getProcessesByKeywords("adb");
      logger.atInfo().log("All processes that has the keyword adb:\n%s", processes);
    } catch (MobileHarnessException e) {
      logger.atWarning().log("%s", MoreThrowables.shortDebugString(e));
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      logger.atWarning().log(
          "Interrupted when get adb processes: %s", MoreThrowables.shortDebugString(e));
    }
  }

  /**
   * Manages adb server in the adb initialization process.
   *
   * @param adbPath adb binary path
   * @param adbServerPort TCP port of the adb server to manage
   * @param commandExecutor command executor used to execute "adb kill-server" command
   * @param localFileUtil local file util
   * @param systemUtil system util
   * @param ifKillAdbServer whether kill adb server
   */
  public static void manageAdbServer(
      String adbPath,
      int adbServerPort,
      CommandExecutor commandExecutor,
      LocalFileUtil localFileUtil,
      SystemUtil systemUtil,
      boolean ifKillAdbServer) {
    if (!localFileUtil.isFileExistInPath(adbPath)) {
      logger.atInfo().log("Skip managing ADB server because ADB path [%s] is invalid", adbPath);
      return;
    }
    if (!ifKillAdbServer) {
      return;
    }

    OptionalInt resolvedPort = resolveLocalTargetPort(adbServerPort, systemUtil);
    if (resolvedPort.isEmpty()) {
      return;
    }
    int targetPort = resolvedPort.getAsInt();
    if (targetPort != adbServerPort) {
      commandExecutor.updateBaseEnvironment(
          ANDROID_ADB_SERVER_PORT_ENV_VAR, String.valueOf(targetPort));
    }

    // Stops the old adb server and touches the adb binary. This can help to recover some
    // offline devices.
    killAdbServer(adbPath, targetPort, commandExecutor, systemUtil);
    logger.atInfo().log("Old adb server killed if any");
    try {
      localFileUtil.touchFileOrDir(adbPath, false);
      logger.atInfo().log("adb binary touched");
    } catch (MobileHarnessException e) {
      logger.atWarning().log(
          "Failed to kill old adb server: %s", MoreThrowables.shortDebugString(e));
    }

    Runtime.getRuntime()
        .addShutdownHook(
            new Thread(() -> {
              try {
                killAdbServer(adbPath, targetPort, commandExecutor, systemUtil);
              } catch (Throwable e) {
                logger.atInfo().log(
                    "Failed to stop ADB server: %s", MoreThrowables.shortDebugString(e));
              }
            }));
  }

  private static OptionalInt resolveLocalTargetPort(int adbServerPort, SystemUtil systemUtil) {
    // adb gives ADB_SERVER_SOCKET precedence over ANDROID_ADB_SERVER_ADDRESS and
    // ANDROID_ADB_SERVER_PORT when invoked without -H, -P, or -L.
    String serverSocket = systemUtil.getEnv(ADB_SERVER_SOCKET_ENV_VAR);
    if (!isNullOrEmpty(serverSocket)) {
      OptionalInt socketPort = parseLocalTcpSocketPort(serverSocket);
      if (socketPort.isEmpty()) {
        logger.atInfo().log(
            "Skip managing local ADB server because %s does not specify a local TCP port.",
            ADB_SERVER_SOCKET_ENV_VAR);
        return OptionalInt.empty();
      }
      if (socketPort.getAsInt() != adbServerPort) {
        logger.atInfo().log(
            "Using local ADB server port %d from %s instead of %d.",
            socketPort.getAsInt(), ADB_SERVER_SOCKET_ENV_VAR, adbServerPort);
      }
      return socketPort;
    }

    String serverAddress = systemUtil.getEnv(ANDROID_ADB_SERVER_ADDRESS_ENV_VAR);
    if (!isNullOrEmpty(serverAddress) && !serverAddress.equals(LOCAL_ADB_SERVER_HOST)) {
      logger.atInfo().log(
          "Skip managing local ADB server because %s points to a non-local host.",
          ANDROID_ADB_SERVER_ADDRESS_ENV_VAR);
      return OptionalInt.empty();
    }

    if (!isValidTcpPort(adbServerPort)) {
      logger.atWarning().log(
          "Skip managing ADB server because port %d is outside valid TCP range [%d, %d].",
          adbServerPort, MIN_TCP_PORT, MAX_TCP_PORT);
      return OptionalInt.empty();
    }
    return OptionalInt.of(adbServerPort);
  }

  private static OptionalInt parseLocalTcpSocketPort(String spec) {
    if (!spec.startsWith(TCP_SOCKET_PREFIX)) {
      return OptionalInt.empty();
    }
    String address = spec.substring(TCP_SOCKET_PREFIX.length());
    int lastColon = address.lastIndexOf(':');
    if (lastColon < 0) {
      return parsePort(address);
    }
    // Match adb's tcp_host_is_local, which treats only an omitted host or "localhost" as local.
    String host = address.substring(0, lastColon);
    if (!host.equals(LOCAL_ADB_SERVER_HOST)) {
      return OptionalInt.empty();
    }
    return parsePort(address.substring(lastColon + 1));
  }

  private static AdbServerProcesses findAdbServerProcesses(
      String adbPath, SystemUtil systemUtil, int adbServerPort)
      throws MobileHarnessException, InterruptedException {
    // Read PIDs and command lines from a single ps snapshot. SystemUtil.getProcessesByPort is
    // skipped because lsof -i includes non-LISTEN and UDP sockets and cannot distinguish an adb
    // server socket from an adb forward listener.
    String psOutput = systemUtil.getProcessesByKeywords("adb", "fork-server");
    if (psOutput.isEmpty()) {
      return AdbServerProcesses.EMPTY;
    }

    Map<Integer, ParsedAdbServer> parsedByPid = new LinkedHashMap<>();
    boolean hasUnknownPortProcess = false;
    for (String line : LINE_SPLITTER.split(psOutput)) {
      List<String> tokens = WHITESPACE_SPLITTER.splitToList(line);
      if (tokens.isEmpty()) {
        continue;
      }
      if (tokens.size() <= PS_COMMAND_INDEX) {
        hasUnknownPortProcess = true;
        continue;
      }
      int pid;
      try {
        pid = Integer.parseInt(tokens.get(PS_PID_INDEX));
      } catch (NumberFormatException e) {
        hasUnknownPortProcess = true;
        continue;
      }
      if (pid <= 0) {
        hasUnknownPortProcess = true;
        continue;
      }
      ParsedAdbServer parsed = parseAdbServerCommand(tokens, adbPath);
      parsedByPid.merge(
          pid,
          parsed,
          (existing, incoming) -> existing.equals(incoming) ? existing : ParsedAdbServer.UNKNOWN);
    }

    ImmutableSet.Builder<Integer> matchingPortPids = ImmutableSet.builder();
    for (Map.Entry<Integer, ParsedAdbServer> entry : parsedByPid.entrySet()) {
      ParsedAdbServer parsed = entry.getValue();
      switch (parsed.kind()) {
        case NOT_ADB_SERVER, NON_TCP -> {}
        case TCP -> {
          if (parsed.port() == adbServerPort) {
            matchingPortPids.add(entry.getKey());
          }
        }
        case UNKNOWN -> hasUnknownPortProcess = true;
      }
    }
    return new AdbServerProcesses(matchingPortPids.build(), hasUnknownPortProcess);
  }

  private static ParsedAdbServer parseAdbServerCommand(List<String> tokens, String adbPath) {
    String executable = tokens.get(PS_COMMAND_INDEX);
    if (!executable.equals("adb") && !executable.endsWith("/adb") && !executable.equals(adbPath)) {
      return ParsedAdbServer.NOT_ADB_SERVER;
    }
    boolean sawForkServer = false;
    boolean sawServer = false;
    boolean sawListenSocket = false;
    boolean sawHostOrPort = false;
    ParsedAdbServer parsed = ParsedAdbServer.UNKNOWN;
    for (int i = PS_COMMAND_INDEX + 1; i < tokens.size(); i++) {
      String token = tokens.get(i);
      if (token.equals("fork-server")) {
        sawForkServer = true;
      } else if (token.equals("server")) {
        sawServer = true;
      } else if (token.equals("-L")) {
        if (i + 1 >= tokens.size()) {
          return ParsedAdbServer.NOT_ADB_SERVER;
        }
        sawListenSocket = true;
        parsed = parseListenSocket(tokens.get(++i));
      } else if (token.equals("-P")) {
        if (i + 1 >= tokens.size()) {
          return ParsedAdbServer.NOT_ADB_SERVER;
        }
        sawHostOrPort = true;
        parsed = parsePortFlag(tokens.get(++i));
      } else if (token.startsWith("-P")) {
        sawHostOrPort = true;
        parsed = parsePortFlag(token.substring(2));
      } else if (token.equals("-H")) {
        if (i + 1 >= tokens.size()) {
          return ParsedAdbServer.NOT_ADB_SERVER;
        }
        sawHostOrPort = true;
        i++;
      } else if (token.startsWith("-H")) {
        sawHostOrPort = true;
      } else if (ADB_OPTIONS_WITH_VALUE.contains(token)) {
        if (i + 1 >= tokens.size()) {
          return ParsedAdbServer.NOT_ADB_SERVER;
        }
        i++;
      } else if (!ADB_STANDALONE_MODIFIERS.contains(token) && !isInlineDigitOption(token)) {
        return token.startsWith("-") && sawForkServer && sawServer
            ? ParsedAdbServer.UNKNOWN
            : ParsedAdbServer.NOT_ADB_SERVER;
      }
    }
    if (!sawForkServer || !sawServer || (sawListenSocket && sawHostOrPort)) {
      return ParsedAdbServer.NOT_ADB_SERVER;
    }
    return parsed;
  }

  private static boolean isInlineDigitOption(String token) {
    if (token.length() <= 2 || (!token.startsWith("-s") && !token.startsWith("-t"))) {
      return false;
    }
    char third = token.charAt(2);
    return third >= '0' && third <= '9';
  }

  private static ParsedAdbServer parseListenSocket(String spec) {
    if (spec.startsWith(ACCEPTFD_SOCKET_PREFIX)) {
      return ParsedAdbServer.UNKNOWN;
    }
    if (!spec.startsWith(TCP_SOCKET_PREFIX)) {
      return ParsedAdbServer.NON_TCP;
    }
    int lastColon = spec.lastIndexOf(':');
    return parsePortFlag(spec.substring(lastColon + 1));
  }

  private static ParsedAdbServer parsePortFlag(String value) {
    OptionalInt port = parsePort(value);
    return port.isPresent() ? ParsedAdbServer.tcp(port.getAsInt()) : ParsedAdbServer.UNKNOWN;
  }

  private static OptionalInt parsePort(String value) {
    int radix = 10;
    String digits = value;
    if (value.startsWith("0x") || value.startsWith("0X")) {
      radix = 16;
      digits = value.substring(2);
    }
    if (digits.isEmpty()
        || digits.charAt(0) == '+'
        || digits.charAt(0) == '-'
        || !CharMatcher.ascii().matchesAllOf(digits)) {
      return OptionalInt.empty();
    }
    try {
      int port = Integer.parseInt(digits, radix);
      return isValidTcpPort(port) ? OptionalInt.of(port) : OptionalInt.empty();
    } catch (NumberFormatException e) {
      return OptionalInt.empty();
    }
  }

  private static boolean isValidTcpPort(int port) {
    return port >= MIN_TCP_PORT && port <= MAX_TCP_PORT;
  }

  private enum SocketKind {
    TCP,
    NON_TCP,
    UNKNOWN,
    NOT_ADB_SERVER
  }

  private record ParsedAdbServer(SocketKind kind, int port) {
    static final ParsedAdbServer NON_TCP = new ParsedAdbServer(SocketKind.NON_TCP, 0);
    static final ParsedAdbServer UNKNOWN = new ParsedAdbServer(SocketKind.UNKNOWN, 0);
    static final ParsedAdbServer NOT_ADB_SERVER = new ParsedAdbServer(SocketKind.NOT_ADB_SERVER, 0);

    static ParsedAdbServer tcp(int port) {
      return new ParsedAdbServer(SocketKind.TCP, port);
    }
  }

  private record AdbServerProcesses(
      ImmutableSet<Integer> matchingPortPids, boolean hasUnknownPortProcess) {
    static final AdbServerProcesses EMPTY = new AdbServerProcesses(ImmutableSet.of(), false);

    boolean isEmpty() {
      return matchingPortPids.isEmpty() && !hasUnknownPortProcess;
    }
  }

  private AdbInitializerHelper() {}
}
