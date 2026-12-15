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

import static com.google.common.base.Preconditions.checkArgument;
import static com.google.common.base.Preconditions.checkNotNull;
import static com.google.common.collect.ImmutableList.toImmutableList;

import com.google.auto.value.AutoValue;
import com.google.common.annotations.Beta;
import com.google.common.collect.ImmutableCollection;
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
import java.util.HashSet;
import java.util.Optional;
import java.util.Set;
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

  /** Options for {@link #killWithDescendantsAndThenKillForcibly(KillOptions)}. */
  @AutoValue
  public abstract static class KillOptions {

    /**
     * Positive POSIX signal number to send first via {@link #killWithSignal(int)} (e.g., {@code 2}
     * for SIGINT), or empty to call {@link #kill()} instead.
     */
    public abstract Optional<Integer> initialSignal();

    /**
     * How long to wait after the initial signal before forcibly killing descendants; non-positive
     * values skip waiting.
     */
    public abstract Duration killDescendantsDelay();

    /**
     * How long to wait after forcibly killing descendants before calling {@link #killForcibly()} on
     * the command; non-positive values skip waiting and forcibly kill the command before its
     * descendants.
     */
    public abstract Duration killForciblyDelay();

    /**
     * Whether to forcibly kill still-live snapshotted descendants even if the command exits on its
     * own within {@link #killDescendantsDelay()}, regardless of exit code.
     */
    public abstract boolean killDescendantsAfterCleanExit();

    /**
     * Returns a builder for {@link KillOptions}.
     *
     * <p>{@link #killDescendantsDelay()} is required and has no default. Defaults for optional
     * properties: {@link #initialSignal()} = empty (uses {@link #kill()}), {@link
     * #killForciblyDelay()} = {@link Duration#ZERO}, and {@link #killDescendantsAfterCleanExit()} =
     * {@code true}.
     */
    public static Builder builder() {
      return new AutoValue_CommandProcess_KillOptions.Builder()
          .setKillForciblyDelay(Duration.ZERO)
          .setKillDescendantsAfterCleanExit(true);
    }

    /** Builder for {@link KillOptions}. */
    @AutoValue.Builder
    public abstract static class Builder {

      public abstract Builder setInitialSignal(int signal);

      public abstract Builder setKillDescendantsDelay(Duration killDescendantsDelay);

      public abstract Builder setKillForciblyDelay(Duration killForciblyDelay);

      public abstract Builder setKillDescendantsAfterCleanExit(
          boolean killDescendantsAfterCleanExit);

      abstract KillOptions autoBuild();

      public KillOptions build() {
        KillOptions options = autoBuild();
        options
            .initialSignal()
            .ifPresent(signal ->
                checkArgument(signal > 0, "initialSignal must be positive, got: %s", signal));
        return options;
      }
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
   * <p>Equivalent to {@link #killWithDescendantsAndThenKillForcibly(KillOptions)} with the default
   * {@link #kill()} signal, the given delays, and {@code killDescendantsAfterCleanExit = true}.
   */
  public void killWithDescendantsAndThenKillForcibly(
      Duration killDescendantsDelay, Duration killForciblyDelay) throws InterruptedException {
    killWithDescendantsAndThenKillForcibly(
        KillOptions.builder()
            .setKillDescendantsDelay(killDescendantsDelay)
            .setKillForciblyDelay(killForciblyDelay)
            .build());
  }

  /**
   * Kills the command together with its recursive descendant processes according to {@code
   * options}.
   *
   * <p>Execution sequence:
   *
   * <ol>
   *   <li>Snapshots current recursive descendants (best-effort; failures are logged and never
   *       prevent killing the command).
   *   <li>Sends {@link KillOptions#initialSignal()} via {@link #killWithSignal(int)} if present, or
   *       calls {@link #kill()} otherwise. If {@link #killWithSignal(int)} throws {@link
   *       UnsupportedOperationException}, logs a warning and falls back immediately to forcible
   *       termination.
   *   <li>Waits up to {@link KillOptions#killDescendantsDelay()} for the command to exit
   *       (non-positive delays skip waiting).
   *   <li>If the command exited on its own (regardless of exit code), forcibly kills all known
   *       descendants plus the current descendants of any still-alive known descendant when {@link
   *       KillOptions#killDescendantsAfterCleanExit()} is {@code true}; otherwise leaves them
   *       alone.
   *   <li>If the command is still alive (or signaling failed), re-snapshots descendants of the
   *       command and of any still-alive re-parented prior descendants (merged with the pre-signal
   *       snapshot) and forcibly terminates both the command and all descendants:
   *       <ul>
   *         <li>When {@link KillOptions#killForciblyDelay()} is positive (and signaling succeeded),
   *             forcibly kills descendants first, waits up to {@code killForciblyDelay} for the
   *             command to exit, and re-snapshots and calls {@link #killForcibly()} with all known
   *             descendants if still alive.
   *         <li>When {@link KillOptions#killForciblyDelay()} is zero or negative (or signaling
   *             failed), calls {@link #killForcibly()} before forcibly killing all descendants.
   *       </ul>
   * </ol>
   *
   * <p>If waiting or signaling is interrupted, both the command and all known descendants are
   * forcibly killed before {@link InterruptedException} is rethrown.
   *
   * <p>Killing a process that has already exited has no effect.
   */
  public void killWithDescendantsAndThenKillForcibly(KillOptions options)
      throws InterruptedException {
    checkNotNull(options);
    if (!isAlive()) {
      return;
    }
    ImmutableCollection<ProcessHandle> knownDescendants = snapshotDescendants();
    try {
      if (!sendInitialSignal(options)) {
        knownDescendants = mergeWithCurrentDescendants(knownDescendants);
        forciblyKillCommandAndDescendants(knownDescendants);
        return;
      }

      if (awaitExit(options.killDescendantsDelay())) {
        if (options.killDescendantsAfterCleanExit()) {
          destroyForciblyAll(mergeWithCurrentDescendants(knownDescendants));
        }
        return;
      }

      knownDescendants = mergeWithCurrentDescendants(knownDescendants);
      if (options.killForciblyDelay().isZero() || options.killForciblyDelay().isNegative()) {
        // Without a post-descendant wait, kill the command before its descendants so a live parent
        // cannot spawn new children during descendant teardown.
        forciblyKillCommandAndDescendants(knownDescendants);
        return;
      }

      // With a positive killForciblyDelay, kill descendants first so the command has a chance to
      // notice their exit and terminate cleanly before killForcibly() is invoked.
      destroyForciblyAll(knownDescendants);
      if (!awaitExit(options.killForciblyDelay())) {
        knownDescendants = mergeWithCurrentDescendants(knownDescendants);
        forciblyKillCommandAndDescendants(knownDescendants);
      }
    } catch (InterruptedException | RuntimeException | Error e) {
      forciblyKillCommandAndDescendants(mergeWithCurrentDescendants(knownDescendants));
      throw e;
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
   * Sends the initial graceful signal specified by {@code options}. Returns {@code true} if the
   * signal was sent, or {@code false} if {@link #killWithSignal(int)} threw {@link
   * UnsupportedOperationException}.
   */
  private boolean sendInitialSignal(KillOptions options) throws InterruptedException {
    if (options.initialSignal().isPresent()) {
      int signal = options.initialSignal().get();
      logger.atInfo().log("Sending signal %d to command process", signal);
      try {
        killWithSignal(signal);
        return true;
      } catch (UnsupportedOperationException e) {
        logger.atWarning().withCause(e).log(
            "Failed to send signal %d to command process; falling back to forcible kill", signal);
        return false;
      }
    }
    kill();
    return true;
  }

  /**
   * Returns a snapshot of the process's recursive descendants, or an empty list if the process has
   * already exited, has no native handle, or snapshotting fails.
   *
   * <p>Callers should invoke this before killing the process, since descendants are re-parented
   * once their parent exits.
   */
  private ImmutableList<ProcessHandle> snapshotDescendants() {
    // Use the startup-bound ProcessHandle and check OS-level aliveness on it rather than
    // backendProcess.isAlive() (which stays true while stdout/stderr pumps drain after waitFor()
    // reaps the process) to avoid PID reuse.
    try {
      return backendProcess
          .processHandle()
          .filter(ProcessHandle::isAlive)
          .map(process -> process.descendants().collect(toImmutableList()))
          .orElse(ImmutableList.of());
    } catch (RuntimeException e) {
      logger.atWarning().withCause(e).log(
          "Failed to snapshot descendant processes; returning empty snapshot");
      return ImmutableList.of();
    }
  }

  private ImmutableSet<ProcessHandle> mergeWithCurrentDescendants(
      ImmutableCollection<ProcessHandle> priorDescendants) {
    ImmutableSet<ProcessHandle> currentRootDescendants = ImmutableSet.copyOf(snapshotDescendants());
    ImmutableSet.Builder<ProcessHandle> merged = ImmutableSet.builder();
    merged.addAll(priorDescendants);
    merged.addAll(currentRootDescendants);

    // Also follow still-alive prior handles not covered by the root snapshot (e.g., after the root
    // or an intermediate parent exited and re-parented them).
    ImmutableSet.Builder<ProcessHandle> uncoveredLiveBuilder = ImmutableSet.builder();
    for (ProcessHandle prior : priorDescendants) {
      if (!currentRootDescendants.contains(prior) && isAliveBestEffort(prior)) {
        uncoveredLiveBuilder.add(prior);
      }
    }
    ImmutableSet<ProcessHandle> uncoveredLive = uncoveredLiveBuilder.build();

    // Skip handles already returned by an earlier expansion, since that expansion covers their
    // descendants too.
    Set<ProcessHandle> covered = new HashSet<>();
    for (ProcessHandle handle : uncoveredLive) {
      if (covered.contains(handle)) {
        continue;
      }
      ImmutableList<ProcessHandle> found = descendantsOfBestEffort(handle);
      merged.addAll(found);
      covered.addAll(found);
    }
    return merged.build();
  }

  private static boolean isAliveBestEffort(ProcessHandle handle) {
    try {
      return handle.isAlive();
    } catch (RuntimeException e) {
      logger.atWarning().withCause(e).log("Failed to check aliveness of descendant process");
      return false;
    }
  }

  private static ImmutableList<ProcessHandle> descendantsOfBestEffort(ProcessHandle handle) {
    try {
      return handle.isAlive()
          ? handle.descendants().collect(toImmutableList())
          : ImmutableList.of();
    } catch (RuntimeException e) {
      logger.atWarning().withCause(e).log(
          "Failed to snapshot descendants of surviving descendant process; skipping");
      return ImmutableList.of();
    }
  }

  private void forciblyKillCommandAndDescendants(ImmutableCollection<ProcessHandle> descendants) {
    try {
      logger.atInfo().log("Forcibly killing command process");
      killForcibly();
    } finally {
      destroyForciblyAll(descendants);
    }
  }

  private static void destroyForciblyAll(ImmutableCollection<ProcessHandle> descendants) {
    int requestedCount = 0;
    for (ProcessHandle descendant : descendants) {
      if (descendant.destroyForcibly()) {
        requestedCount++;
      }
    }
    if (requestedCount > 0) {
      logger.atInfo().log(
          "Requested forcible termination of %d descendant(s) of command process", requestedCount);
    }
  }

  /**
   * Waits for the process to exit and returns whether it exits within the timeout. Non-positive
   * timeouts skip waiting and return {@code false}.
   */
  private boolean awaitExit(Duration timeout) throws InterruptedException {
    // Skip waiting on non-positive timeouts so Duration.ZERO never blocks or throws
    // InterruptedException from await() when the calling thread is already interrupted.
    if (timeout.isZero() || timeout.isNegative()) {
      return false;
    }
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
