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
import com.google.common.collect.ImmutableCollection;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableSet;
import com.google.common.flogger.FluentLogger;
import java.time.Duration;
import java.util.HashSet;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.TimeoutException;

/**
 * Killer for killing a {@link CommandProcess} together with its descendant processes.
 *
 * <p>To kill only the command itself, use {@link CommandProcess#kill()}, {@link
 * CommandProcess#killForcibly()} or {@link CommandProcess#killAndThenKillForcibly(Duration)}.
 */
public class CommandProcessKiller {

  /** Options for {@link #killWithDescendants(CommandProcess, KillOptions)}. */
  @AutoValue
  public abstract static class KillOptions {

    /**
     * Positive POSIX signal number to send first via {@link CommandProcess#killWithSignal(int)}
     * (e.g., {@code 2} for SIGINT), or empty to call {@link CommandProcess#kill()} instead.
     */
    public abstract Optional<Integer> initialSignal();

    /**
     * How long to wait after the initial signal before forcibly killing descendants; non-positive
     * values skip waiting.
     */
    public abstract Duration killDescendantsDelay();

    /**
     * How long to wait after forcibly killing descendants before calling {@link
     * CommandProcess#killForcibly()} on the command; non-positive values skip waiting and forcibly
     * kill the command before its descendants.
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
     * properties: {@link #initialSignal()} = empty (uses {@link CommandProcess#kill()}), {@link
     * #killForciblyDelay()} = {@link Duration#ZERO}, and {@link #killDescendantsAfterCleanExit()} =
     * {@code true}.
     */
    public static Builder builder() {
      return new AutoValue_CommandProcessKiller_KillOptions.Builder()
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

  public CommandProcessKiller() {}

  /**
   * Kills the command together with its recursive descendant processes according to {@code
   * options}.
   *
   * <p>Execution sequence:
   *
   * <ol>
   *   <li>Snapshots current recursive descendants (best-effort; failures are logged and never
   *       prevent killing the command).
   *   <li>Sends {@link KillOptions#initialSignal()} via {@link CommandProcess#killWithSignal(int)}
   *       if present, or calls {@link CommandProcess#kill()} otherwise. If {@link
   *       CommandProcess#killWithSignal(int)} throws {@link UnsupportedOperationException}, logs a
   *       warning and falls back immediately to forcible termination.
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
   *             command to exit, and re-snapshots and calls {@link CommandProcess#killForcibly()}
   *             with all known descendants if still alive.
   *         <li>When {@link KillOptions#killForciblyDelay()} is zero or negative (or signaling
   *             failed), calls {@link CommandProcess#killForcibly()} before forcibly killing all
   *             descendants.
   *       </ul>
   * </ol>
   *
   * <p>If waiting or signaling is interrupted, both the command and all known descendants are
   * forcibly killed before {@link InterruptedException} is rethrown.
   *
   * <p>Killing a process that has already exited has no effect.
   */
  public void killWithDescendants(CommandProcess process, KillOptions options)
      throws InterruptedException {
    checkNotNull(process);
    checkNotNull(options);
    if (!process.isAlive()) {
      return;
    }
    ImmutableCollection<ProcessHandle> knownDescendants = snapshotDescendants(process);
    try {
      if (!sendInitialSignal(process, options)) {
        knownDescendants = mergeWithCurrentDescendants(process, knownDescendants);
        forciblyKillCommandAndDescendants(process, knownDescendants);
        return;
      }

      if (awaitExit(process, options.killDescendantsDelay())) {
        if (options.killDescendantsAfterCleanExit()) {
          destroyForciblyAll(mergeWithCurrentDescendants(process, knownDescendants));
        }
        return;
      }

      knownDescendants = mergeWithCurrentDescendants(process, knownDescendants);
      if (options.killForciblyDelay().isZero() || options.killForciblyDelay().isNegative()) {
        // Without a post-descendant wait, kill the command before its descendants so a live parent
        // cannot spawn new children during descendant teardown.
        forciblyKillCommandAndDescendants(process, knownDescendants);
        return;
      }

      // With a positive killForciblyDelay, kill descendants first so the command has a chance to
      // notice their exit and terminate cleanly before killForcibly() is invoked.
      destroyForciblyAll(knownDescendants);
      if (!awaitExit(process, options.killForciblyDelay())) {
        knownDescendants = mergeWithCurrentDescendants(process, knownDescendants);
        forciblyKillCommandAndDescendants(process, knownDescendants);
      }
    } catch (InterruptedException | RuntimeException | Error e) {
      forciblyKillCommandAndDescendants(
          process, mergeWithCurrentDescendants(process, knownDescendants));
      throw e;
    }
  }

  /**
   * Sends the initial graceful signal specified by {@code options}. Returns {@code true} if the
   * signal was sent, or {@code false} if {@link CommandProcess#killWithSignal(int)} threw {@link
   * UnsupportedOperationException}.
   */
  private static boolean sendInitialSignal(CommandProcess process, KillOptions options)
      throws InterruptedException {
    if (options.initialSignal().isPresent()) {
      int signal = options.initialSignal().get();
      logger.atInfo().log("Sending signal %d to command process", signal);
      try {
        process.killWithSignal(signal);
        return true;
      } catch (UnsupportedOperationException e) {
        logger.atWarning().withCause(e).log(
            "Failed to send signal %d to command process; falling back to forcible kill", signal);
        return false;
      }
    }
    process.kill();
    return true;
  }

  /**
   * Returns a snapshot of the process's recursive descendants, or an empty list if the process has
   * already exited, has no native handle, or snapshotting fails.
   *
   * <p>Callers should invoke this before killing the process, since descendants are re-parented
   * once their parent exits.
   */
  private static ImmutableList<ProcessHandle> snapshotDescendants(CommandProcess process) {
    // Use the startup-bound ProcessHandle and check OS-level aliveness on it rather than
    // CommandProcess.isAlive() (which stays true while stdout/stderr pumps drain after waitFor()
    // reaps the process) to avoid PID reuse.
    try {
      return process
          .processHandle()
          .filter(ProcessHandle::isAlive)
          .map(handle -> handle.descendants().collect(toImmutableList()))
          .orElse(ImmutableList.of());
    } catch (RuntimeException e) {
      logger.atWarning().withCause(e).log(
          "Failed to snapshot descendant processes; returning empty snapshot");
      return ImmutableList.of();
    }
  }

  private static ImmutableSet<ProcessHandle> mergeWithCurrentDescendants(
      CommandProcess process, ImmutableCollection<ProcessHandle> priorDescendants) {
    ImmutableSet<ProcessHandle> currentRootDescendants =
        ImmutableSet.copyOf(snapshotDescendants(process));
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

  private static void forciblyKillCommandAndDescendants(
      CommandProcess process, ImmutableCollection<ProcessHandle> descendants) {
    try {
      logger.atInfo().log("Forcibly killing command process");
      process.killForcibly();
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
  private static boolean awaitExit(CommandProcess process, Duration timeout)
      throws InterruptedException {
    // Skip waiting on non-positive timeouts so Duration.ZERO never blocks or throws
    // InterruptedException from await() when the calling thread is already interrupted.
    if (timeout.isZero() || timeout.isNegative()) {
      return false;
    }
    try {
      CommandResult ignored = process.await(timeout);
      return true;
    } catch (CommandExecutionException e) {
      return true;
    } catch (TimeoutException e) {
      return false;
    }
  }
}
