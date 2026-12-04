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

package com.google.devtools.mobileharness.shared.util.command;

import static com.google.common.base.Preconditions.checkNotNull;
import static com.google.common.collect.ImmutableList.toImmutableList;

import com.google.common.annotations.Beta;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableSet;
import com.google.common.flogger.FluentLogger;
import com.google.common.util.concurrent.ListenableFuture;
import com.google.common.util.concurrent.SettableFuture;
import com.google.devtools.mobileharness.shared.util.command.LineCallback.Response;
import com.google.devtools.mobileharness.shared.util.command.io.LineCollector;
import java.io.OutputStream;
import java.io.Writer;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Predicate;
import javax.annotation.Nullable;

/**
 * Process of a running command.
 *
 * <p>Use {@link #await()} to wait until the command ends.
 *
 * <p>Use {@link #kill()} to kill the command.
 *
 * <p>Use {@link #stdinStream()}/{@link #stdinWriter()} to write to stdin of the command.
 *
 * @see CommandExecutor#start(Command)
 */
public class CommandProcess {

  /**
   * An opaque snapshot of a command's descendant processes captured at a point in time, for passing
   * to {@link #killForciblyWithDescendants(DescendantSnapshot)}.
   */
  public static final class DescendantSnapshot {
    private static final DescendantSnapshot EMPTY = new DescendantSnapshot(ImmutableList.of());

    private final ImmutableList<ProcessHandle> descendants;

    private DescendantSnapshot(ImmutableList<ProcessHandle> descendants) {
      this.descendants = descendants;
    }

    /** Returns an empty snapshot containing no descendant processes. */
    public static DescendantSnapshot empty() {
      return EMPTY;
    }
  }

  private static final FluentLogger logger = FluentLogger.forEnclosingClass();

  private static final CommandExecutor EXECUTOR = new CommandExecutor();

  private final Command command;

  private final com.google.devtools.mobileharness.shared.util.command.backend.CommandProcess
      backendProcess;
  @Nullable private final LineCollector stdoutCollector;
  @Nullable private final LineCollector stderrCollector;
  private final Duration finalizedTimeout;
  @Nullable private final Duration finalizedStartTimeout;

  private final OutputStream stdinStream;
  private final Writer stdinWriter;

  private final AtomicBoolean isTimeout = new AtomicBoolean();
  private final AtomicBoolean isStopped = new AtomicBoolean();
  private final SettableFuture<Boolean> successfulStartFuture = SettableFuture.create();

  /** Do NOT make it public. */
  CommandProcess(
      Command command,
      com.google.devtools.mobileharness.shared.util.command.backend.CommandProcess backendProcess,
      @Nullable LineCollector stdoutCollector,
      @Nullable LineCollector stderrCollector,
      Duration finalizedTimeout,
      @Nullable Duration finalizedStartTimeout) {
    this.command = command;
    this.backendProcess = backendProcess;
    this.stdoutCollector = stdoutCollector;
    this.stderrCollector = stderrCollector;
    this.finalizedTimeout = finalizedTimeout;
    this.finalizedStartTimeout = finalizedStartTimeout;
    this.stdinStream = backendProcess.stdinStream();
    this.stdinWriter = backendProcess.stdinWriterUtf8();
  }

  /**
   * Blocks until the command ends and all stdout/stderr are handled. It returns the command result
   * if its exit code is in the command's success exit codes ({@code 0} by default), and throws
   * {@link CommandFailureException} otherwise.
   *
   * <p>If this thread is interrupted, an {@link InterruptedException} is thrown, but the <i>process
   * will continue running</i>. If you wish the process to be killed in this case, catch this
   * exception and call {@link CommandProcess#kill} on the running process.
   *
   * @throws CommandFailureException if the result fails the command's success exit codes
   * @throws CommandTimeoutException if the command timeouts
   * @throws InterruptedException if the execution is interrupted
   */
  public CommandResult await()
      throws CommandFailureException, InterruptedException, CommandTimeoutException {
    try {
      int exitCode = backendProcess.await().exitCode();
      String stdout = waitForCollector(stdoutCollector, null);
      String stderr = waitForCollector(stderrCollector, null);
      return getResult(stdout, stderr, exitCode, /* backendFailureException= */ null);
    } catch (
        com.google.devtools.mobileharness.shared.util.command.backend.CommandFailureException e) {
      int exitCode = e.result().exitCode();
      String stdout = waitForCollector(stdoutCollector, null);
      String stderr = waitForCollector(stderrCollector, null);
      return getResult(stdout, stderr, exitCode, e);
    }
  }

  /**
   * Blocks until the command ends and all stdout/stderr are handled or the timeout is reached. It
   * returns the command result if its exit code is in the command's success exit codes ({@code 0}
   * by default), and throws {@link CommandFailureException} otherwise.
   *
   * <p>If this thread is interrupted or {@link TimeoutException} is thrown, the <i>process will
   * continue running</i>. If you wish the process to be killed in this case, catch this exception
   * and call {@link CommandProcess#kill} on the running process.
   *
   * @throws CommandFailureException if the result fails the command's success exit codes
   * @throws CommandTimeoutException if the command timeouts
   * @throws InterruptedException if the execution is interrupted
   * @throws TimeoutException if the waiting time {@code timeout} elapsed before the command
   *     completed
   */
  public CommandResult await(Duration timeout)
      throws CommandFailureException,
          CommandTimeoutException,
          InterruptedException,
          TimeoutException {
    Instant deadline = Clock.systemUTC().instant().plus(timeout);
    try {
      int exitCode =
          backendProcess.await(Duration.between(Clock.systemUTC().instant(), deadline)).exitCode();
      String stdout = waitForCollector(stdoutCollector, timeout);
      String stderr = waitForCollector(stderrCollector, timeout);
      return getResult(stdout, stderr, exitCode, /* backendFailureException= */ null);
    } catch (
        com.google.devtools.mobileharness.shared.util.command.backend.CommandFailureException e) {
      int exitCode = e.result().exitCode();
      String stdout = waitForCollector(stdoutCollector, timeout);
      String stderr = waitForCollector(stderrCollector, timeout);
      return getResult(stdout, stderr, exitCode, e);
    }
  }

  /**
   * Kills the command, hides any {@link CommandFailureException} from its result.
   *
   * <p>If a command is stopped, getting its result by {@link CommandExecutor#run(Command)}, {@link
   * CommandExecutor#exec(Command)} and {@link CommandProcess#await()} will not throw {@link
   * CommandFailureException} no matter if the command successes.
   */
  public void stop() {
    isStopped.set(true);
    kill();
  }

  /**
   * Kills the command.
   *
   * <p>Killing a process that has already exited has no effect.
   */
  public void kill() {
    backendProcess.kill();
  }

  /**
   * Kills the command forcibly.
   *
   * <p>Killing a process that has already exited has no effect.
   *
   * <p><b>NOTE</b>: If the feature is not supported, it will invoke {@link #kill()} instead.
   */
  public void killForcibly() {
    backendProcess.killForcibly();
  }

  /**
   * Captures a snapshot of the command's current recursive descendant processes.
   *
   * <p>Returns an empty snapshot if the command has already exited, has no native process handle,
   * or if capturing descendants fails. Pass the returned snapshot to {@link
   * #killForciblyWithDescendants(DescendantSnapshot)} when sending a graceful signal first so
   * descendants are still terminated if the parent exits before the forcible kill.
   */
  public DescendantSnapshot captureDescendants() {
    return new DescendantSnapshot(snapshotDescendantsBestEffort());
  }

  /**
   * Kills the command and all of its descendant processes forcibly, including any descendants in
   * {@code priorDescendants}.
   *
   * <p>Snapshots the command's live recursive descendants before calling {@link #killForcibly()},
   * then forcibly kills both the newly snapshotted descendants and those in {@code
   * priorDescendants}. Failures while snapshotting descendants are logged and do not prevent {@link
   * #killForcibly()} from running.
   *
   * <p>Even if the command has already exited, any live processes in {@code priorDescendants} are
   * still forcibly killed; killing a process that has already exited has no effect.
   *
   * <p><b>NOTE</b>: If forcible termination is not supported, it will invoke {@link #kill()} on the
   * command instead.
   */
  public void killForciblyWithDescendants(DescendantSnapshot priorDescendants) {
    checkNotNull(priorDescendants);
    ImmutableSet<ProcessHandle> descendants =
        ImmutableSet.<ProcessHandle>builder()
            .addAll(priorDescendants.descendants)
            .addAll(snapshotDescendantsBestEffort())
            .build();
    try {
      killForcibly();
    } finally {
      int killedDescendants = 0;
      for (ProcessHandle descendant : descendants) {
        if (descendant.destroyForcibly()) {
          killedDescendants++;
        }
      }
      if (killedDescendants > 0) {
        logger.atInfo().log(
            "Requested forcible termination of %d descendant(s) of command process",
            killedDescendants);
      }
    }
  }

  /**
   * {@linkplain #kill() Kills} the command, {@linkplain #await(Duration) waits} for its completion,
   * and if the command keeps running for {@code timeout} after being killed, {@linkplain
   * #killForcibly() forcibly kills} the command.
   *
   * <p>Killing a process that has already exited has no effect.
   */
  public void killAndThenKillForcibly(Duration timeout) throws InterruptedException {
    try {
      kill();
      CommandResult ignored = await(timeout);
    } catch (CommandExecutionException e) {
      // The command has exited, does not need to kill it forcibly.
    } catch (TimeoutException e) {
      killForcibly();
    } catch (InterruptedException | RuntimeException | Error e) {
      killForcibly();
      throw e;
    }
  }

  /**
   * {@linkplain #kill() Kills} the command together with all of its descendant processes.
   *
   * <p>Snapshots the command's recursive descendants before calling {@link #kill()}, waits up to
   * {@code killDescendantsDelay} for the command to exit on its own, forcibly kills the snapshotted
   * descendants if the command is still alive, waits up to {@code killForciblyDelay} for the
   * command to exit, and finally {@linkplain #killForcibly() forcibly kills} the command if it is
   * still alive. Any snapshotted descendants still alive when this method finishes are also
   * forcibly killed.
   *
   * <p>Killing a process that has already exited has no effect.
   */
  public void killWithDescendantsAndThenKillForcibly(
      Duration killDescendantsDelay, Duration killForciblyDelay) throws InterruptedException {
    ImmutableList<ProcessHandle> descendants = snapshotDescendants();
    kill();
    try {
      // Lets the process stop its descendants and exit by itself first.
      if (!awaitExit(killDescendantsDelay)) {
        if (!descendants.isEmpty()) {
          logger.atInfo().log(
              "Command process (pid=%d) is still alive %s after being killed, killing its %d"
                  + " descendant(s)",
              getPid(), killDescendantsDelay, descendants.size());
          descendants.forEach(ProcessHandle::destroyForcibly);
        }
        if (!awaitExit(killForciblyDelay)) {
          killForcibly();
        }
      }
    } catch (InterruptedException | RuntimeException | Error e) {
      killForcibly();
      throw e;
    } finally {
      // Also kills any descendants left behind after the process has exited.
      descendants.forEach(ProcessHandle::destroyForcibly);
    }
  }

  /**
   * Kills the command with the given signal.
   *
   * <p><b>*WARNING*</b>: This feature is experimental, and it is only supported on UNIX. Please use
   * {@link #kill()} and {@link #killForcibly()} instead if possible.
   *
   * @param signal the signal for killing the command (e.g., 2 for SIGINT and 3 for SIGQUIT)
   * @throws UnsupportedOperationException if the platform does not support the operation
   * @see <a href="https://ss64.com/bash/kill.html">kill Man Page</a>
   */
  @Beta
  public void killWithSignal(int signal)
      throws UnsupportedOperationException, InterruptedException {
    try {
      long pid = getPid();
      EXECUTOR.run(Command.of("kill", "-" + signal, Long.toString(pid)));
    } catch (CommandException e) {
      throw new UnsupportedOperationException(e);
    }
  }

  /** Returns whether the command process is alive or handling stdout/stderr. */
  public boolean isAlive() {
    boolean stdoutCollectorReading =
        stdoutCollector != null && stdoutCollector.notAllSourceClosed();
    boolean stderrCollectorReading =
        stderrCollector != null && stderrCollector.notAllSourceClosed();
    return backendProcess.isAlive() || stdoutCollectorReading || stderrCollectorReading;
  }

  /**
   * Returns a new {@link OutputStream} connected to the standard input of the process. If the
   * process has exited, writing to it is a noop.
   */
  public OutputStream stdinStream() {
    return stdinStream;
  }

  /**
   * Returns a new {@link Writer} connected to the standard input of the process, using UTF-8
   * encoding. If the process has exited, writing to it is a noop.
   */
  public Writer stdinWriter() {
    return stdinWriter;
  }

  /** Returns the command of the command process. */
  public Command command() {
    return command;
  }

  /**
   * Returns a future which completes when the command <b>starts successfully</b> (the {@linkplain
   * Command#successfulStartCondition successful start condition} of the command is met) (the result
   * will be {@code true}), or the command ends (the result will be {@code false}).
   *
   * @see Command#successfulStartCondition(Predicate)
   */
  public ListenableFuture<Boolean> successfulStartFuture() {
    return successfulStartFuture;
  }

  /**
   * Stop reading further output from stdout/stderr for line callbacks. Output in results/exceptions
   * is not affected (specify them by {@link Command#needStdoutInResult} and {@link
   * Command#needStderrInResult}).
   *
   * @see Response#stopReadingOutput()
   */
  public void stopReadingOutput() {
    if (stdoutCollector != null) {
      stdoutCollector.stopConsumingLines();
    }
    if (stderrCollector != null) {
      stderrCollector.stopConsumingLines();
    }
  }

  /**
   * Marks the command is timeout.
   *
   * <p>If a command is timeout, {@link #await()} on its process will always throw {@link
   * CommandTimeoutException} no matter whether the command successes.
   */
  void setTimeout() {
    isTimeout.set(true);
  }

  void setSuccessfulStart(boolean successfulStart) {
    successfulStartFuture.set(successfulStart);
  }

  /**
   * Returns a snapshot of the process's recursive descendants, or an empty list if the process has
   * already exited or has no native handle.
   *
   * <p>Callers should invoke this before killing the process, since descendants are re-parented
   * once their parent exits.
   */
  private ImmutableList<ProcessHandle> snapshotDescendants() {
    // Use the startup-bound ProcessHandle and check OS-level aliveness on it rather than
    // backendProcess.isAlive() (which stays true while stdout/stderr pumps drain after waitFor()
    // reaps the process) to avoid PID reuse.
    return backendProcess
        .processHandle()
        .filter(ProcessHandle::isAlive)
        .map(process -> process.descendants().collect(toImmutableList()))
        .orElse(ImmutableList.of());
  }

  private ImmutableList<ProcessHandle> snapshotDescendantsBestEffort() {
    try {
      return snapshotDescendants();
    } catch (RuntimeException e) {
      logger.atWarning().withCause(e).log(
          "Failed to snapshot descendant processes; returning empty snapshot");
      return ImmutableList.of();
    }
  }

  /** Waits for the process to exit and returns whether it exits within the timeout. */
  private boolean awaitExit(Duration timeout) throws InterruptedException {
    try {
      CommandResult ignored = await(timeout);
      return true;
    } catch (CommandExecutionException e) {
      return true;
    } catch (TimeoutException e) {
      return false;
    }
  }

  private String waitForCollector(LineCollector collector, @Nullable Duration timeout)
      throws InterruptedException {
    if (collector == null) {
      return "";
    }
    if (timeout == null) {
      return collector.waitForAllLines();
    } else {
      return collector.waitForAllLines(timeout);
    }
  }

  private CommandResult getResult(
      String stdout,
      String stderr,
      int exitCode,
      @Nullable
          com.google.devtools.mobileharness.shared.util.command.backend.CommandFailureException
              backendFailureException)
      throws CommandFailureException, CommandTimeoutException {
    CommandResult result =
        CommandResults.of(stdout, stderr, exitCode, isTimeout.get(), isStopped.get());
    if (result.isTimeout()) {
      throw new CommandTimeoutException(command(), finalizedTimeout, finalizedStartTimeout, result);
    } else if (result.isStopped() || backendFailureException == null) {
      return result;
    } else {
      throw new CommandFailureException(backendFailureException, command(), result);
    }
  }

  /**
   * Gets PID of the process.
   *
   * @throws UnsupportedOperationException if the platform does not support the operation
   */
  public long getPid() {
    return backendProcess.processId();
  }
}
