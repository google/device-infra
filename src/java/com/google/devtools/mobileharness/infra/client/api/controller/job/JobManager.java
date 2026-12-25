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

package com.google.devtools.mobileharness.infra.client.api.controller.job;

import static com.google.common.base.Preconditions.checkArgument;
import static com.google.common.base.Preconditions.checkNotNull;
import static com.google.devtools.mobileharness.api.model.error.MobileHarnessExceptionFactory.createExceptionWithoutStackTrace;
import static com.google.devtools.mobileharness.shared.util.base.ProtoTextFormat.shortDebugString;
import static com.google.devtools.mobileharness.shared.util.concurrent.Callables.threadRenaming;

import com.google.auto.value.AutoValue;
import com.google.common.annotations.VisibleForTesting;
import com.google.common.base.Joiner;
import com.google.common.base.Stopwatch;
import com.google.common.base.Ticker;
import com.google.common.collect.Comparators;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableSet;
import com.google.common.eventbus.EventBus;
import com.google.common.eventbus.Subscribe;
import com.google.common.flogger.FluentLogger;
import com.google.common.util.concurrent.ListeningExecutorService;
import com.google.devtools.mobileharness.api.messaging.MessageDestinationNotFoundException;
import com.google.devtools.mobileharness.api.messaging.proto.MessagingProto.MessageSend;
import com.google.devtools.mobileharness.api.model.error.InfraErrorId;
import com.google.devtools.mobileharness.api.model.error.MobileHarnessException;
import com.google.devtools.mobileharness.api.model.proto.Test.TestResult;
import com.google.devtools.mobileharness.infra.client.api.controller.allocation.allocator.DeviceAllocator;
import com.google.devtools.mobileharness.infra.client.api.controller.job.JobRunner.EventScope;
import com.google.devtools.mobileharness.infra.client.api.mode.ExecMode;
import com.google.devtools.mobileharness.infra.client.api.plugin.TestRetryHandler;
import com.google.devtools.mobileharness.infra.controller.messaging.MessageSender;
import com.google.devtools.mobileharness.infra.controller.messaging.MessageSenderFinder;
import com.google.devtools.mobileharness.infra.controller.test.event.TestExecutionEndedEvent;
import com.google.devtools.mobileharness.shared.util.comm.messaging.poster.TestMessagePoster;
import com.google.devtools.mobileharness.shared.util.error.MoreThrowables;
import com.google.devtools.mobileharness.shared.util.time.Sleeper;
import com.google.errorprone.annotations.CanIgnoreReturnValue;
import com.google.wireless.qa.mobileharness.shared.constant.PropertyName;
import com.google.wireless.qa.mobileharness.shared.model.job.JobInfo;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Map.Entry;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.Future;
import javax.annotation.Nullable;
import javax.annotation.concurrent.GuardedBy;

/** Job manager which manages all the running jobs. It can start and kill a job. */
public class JobManager implements Runnable, MessageSenderFinder {

  private static final FluentLogger logger = FluentLogger.forEnclosingClass();

  /** Interval of checking the current active jobs. */
  private static final Duration CHECK_JOB_INTERVAL = Duration.ofMinutes(1L);

  /** Interval of waiting jobs. */
  private static final Duration WAIT_JOB_INTERVAL = Duration.ofSeconds(2L);

  /** Interval of polling killed jobs to check whether they have finished. */
  private static final Duration KILL_JOB_POLL_INTERVAL = Duration.ofMillis(100L);

  /** Job runner thread pool. */
  private final ListeningExecutorService jobThreadPool;

  /** Event bus for global Mobile Harness framework logic. */
  private final EventBus globalInternalBus;

  /** Some special internal plugins which needs to be executed before API/JAR plugins. */
  private final ImmutableList<Object> internalPlugins;

  @GuardedBy("itself")
  private final Map<String, JobRunnerAndFuture> jobRunners;

  private final Ticker ticker;

  private final Sleeper sleeper;

  public JobManager(
      ListeningExecutorService jobThreadPool,
      EventBus globalInternalEventBus,
      List<Object> internalPlugins) {
    this(
        jobThreadPool,
        globalInternalEventBus,
        internalPlugins,
        new HashMap<>(),
        Ticker.systemTicker(),
        Sleeper.defaultSleeper());
  }

  @VisibleForTesting
  JobManager(
      ListeningExecutorService jobThreadPool,
      EventBus globalInternalEventBus,
      List<Object> internalPlugins,
      Map<String, JobRunnerAndFuture> jobRunners) {
    this(
        jobThreadPool,
        globalInternalEventBus,
        internalPlugins,
        jobRunners,
        Ticker.systemTicker(),
        Sleeper.defaultSleeper());
  }

  @VisibleForTesting
  JobManager(
      ListeningExecutorService jobThreadPool,
      EventBus globalInternalEventBus,
      List<Object> internalPlugins,
      Map<String, JobRunnerAndFuture> jobRunners,
      Ticker ticker,
      Sleeper sleeper) {
    this.jobThreadPool = jobThreadPool;
    this.globalInternalBus = globalInternalEventBus;
    this.internalPlugins = ImmutableList.copyOf(internalPlugins);
    this.jobRunners = jobRunners;
    this.ticker = checkNotNull(ticker);
    this.sleeper = checkNotNull(sleeper);
  }

  /**
   * Starts a job runner to execute a job.
   *
   * @throws MobileHarnessException if the job is already started, or failed to start the new thread
   */
  public void startJob(JobInfo jobInfo, ExecMode execMode, @Nullable Collection<Object> jobPlugins)
      throws InterruptedException, MobileHarnessException {
    synchronized (jobRunners) {
      String jobId = jobInfo.locator().getId();
      JobRunnerAndFuture runnerFuture = jobRunners.get(jobId);
      if (runnerFuture != null) {
        JobRunner runner = runnerFuture.jobRunner();
        Future<?> future = runnerFuture.jobRunnerFuture();
        if (runner.isRunning() || !future.isDone()) {
          throw createExceptionWithoutStackTrace(
              InfraErrorId.CLIENT_JR_JOB_START_DUPLICATED_ID,
              "Job " + jobId + " is already running");
        }
      }
      DeviceAllocator deviceAllocator = execMode.createDeviceAllocator(jobInfo, globalInternalBus);
      JobRunner jobRunner = new JobRunner(jobInfo, deviceAllocator, execMode, globalInternalBus);

      // Loads internal plugins.
      for (Object internalPlugin : internalPlugins) {
        jobRunner.registerEventHandler(internalPlugin, EventScope.INTERNAL_PLUGIN);
        jobInfo
            .log()
            .atInfo()
            .alsoTo(logger)
            .log("Loaded internal plugin: %s", internalPlugin.getClass().getCanonicalName());
      }

      // Loads job plugins.
      if (jobPlugins != null) {
        for (Object jobEventHandler : jobPlugins) {
          jobRunner.registerEventHandler(jobEventHandler, EventScope.API_PLUGIN);
          jobInfo
              .log()
              .atInfo()
              .alsoTo(logger)
              .log("Loaded API plugin: %s", jobEventHandler.getClass().getCanonicalName());
        }
      }

      // Registers retry handler.
      jobRunner.registerEventHandler(new TestRetryHandler(deviceAllocator), EventScope.API_PLUGIN);

      registerPlugins(jobRunner, jobInfo, deviceAllocator);

      jobRunners.put(
          jobId,
          JobRunnerAndFuture.of(
              jobRunner,
              jobThreadPool.submit(threadRenaming(jobRunner, () -> "job-runner-" + jobId))));

      jobInfo.log().atInfo().alsoTo(logger).log("Started job %s", jobId);
    }
  }

  /**
   * Kills a job if the job exists and is running.
   *
   * @param isManuallyAborted whether the kill signal is due to manual abortion.
   * @param abortReason the reason for the manual abort.
   */
  @SuppressWarnings("Interruption")
  public void killJob(String jobId, boolean isManuallyAborted, @Nullable String abortReason) {
    synchronized (jobRunners) {
      JobRunnerAndFuture runnerFuture = jobRunners.get(jobId);
      if (runnerFuture != null) {
        JobRunner runner = runnerFuture.jobRunner();
        Future<?> future = runnerFuture.jobRunnerFuture();
        JobInfo jobInfo = runner.getJobInfo();
        if (runner.isRunning() || !future.isDone()) {
          if (isManuallyAborted) {
            jobInfo.properties().add(PropertyName.Job.MANUALLY_ABORTED, "true");
          }
          if (abortReason != null) {
            jobInfo.properties().add(PropertyName.Job.JOB_ABORT_REASON, abortReason);
          }
          // Interrupts test runner thread.
          try {
            runner.killAllTests();
          } catch (RuntimeException | Error e) {
            logger.atWarning().withCause(e).log(
                "Failed to kill tests of job %s", jobInfo.locator());
          }

          // Interrupts job runner thread.
          future.cancel(true);
          logger.atInfo().log(
              "Call stack for killJob: %s",
              MoreThrowables.shortDebugCurrentStackTrace(/* maxLength= */ 0));
          jobInfo.log().atInfo().alsoTo(logger).log("Kill job %s", jobId);
        } else {
          jobRunners.remove(jobId);
          jobInfo.log().atInfo().alsoTo(logger).log("Job %s has already stopped", jobId);
        }
      } else {
        logger.atInfo().log("Job %s not found", jobId);
      }
    }
  }

  /**
   * Kills the given jobs on a best-effort basis and waits up to {@code timeout} for all killed
   * jobs' runners to stop (as reported by {@link #isJobDone(String)}).
   *
   * <p>Matches {@link #waitForJob(String)} job-runner completion semantics: does not wait for any
   * test threads that continue unwinding asynchronously after {@link JobRunner} stops.
   *
   * <p>Attempts to invoke {@link #killJob(String, boolean, String)} (with {@code isManuallyAborted
   * = false} and {@code abortReason = null}) once for every distinct job ID in {@code jobIds}, even
   * if an earlier kill throws a {@link RuntimeException} or {@link Error} or the current thread is
   * already interrupted. Any {@link Error} thrown during the kill loop is rethrown after attempting
   * to kill all remaining jobs (restoring the thread's interrupt status if interrupted).
   *
   * <p>If {@code jobIds} is empty, returns {@code true} immediately without checking or clearing
   * the current thread's interrupt status.
   *
   * <p>If {@code timeout} is {@link Duration#ZERO}, checks {@link #isJobDone(String)} once without
   * sleeping.
   *
   * @param jobIds job IDs to kill (must be non-null and contain no null elements)
   * @param timeout maximum duration to wait for killed jobs to report done (must be non-null and
   *     non-negative)
   * @return {@code true} if all requested jobs were killed without {@link RuntimeException} and
   *     reported done by {@link #isJobDone(String)} within {@code timeout}; {@code false} if
   *     killing, checking status, or sleeping threw a {@link RuntimeException}, or any killed job
   *     did not report done before {@code timeout} elapsed
   * @throws InterruptedException if interrupted while killing or waiting for the jobs; all distinct
   *     job IDs are still attempted before throwing, and the thread's interrupt status is cleared
   */
  @CanIgnoreReturnValue
  public boolean killJobsAndWait(Collection<String> jobIds, Duration timeout)
      throws InterruptedException {
    ImmutableSet<String> uniqueJobIds = ImmutableSet.copyOf(jobIds);
    checkNotNull(timeout, "timeout");
    checkArgument(!timeout.isNegative(), "timeout must be non-negative: %s", timeout);
    if (uniqueJobIds.isEmpty()) {
      return true;
    }

    boolean threadInterrupted = false;
    Error firstError = null;
    boolean hasFailure = false;
    Set<String> remainingJobIds = new LinkedHashSet<>();
    for (String jobId : uniqueJobIds) {
      threadInterrupted |= Thread.interrupted();
      try {
        killJob(jobId, /* isManuallyAborted= */ false, /* abortReason= */ null);
        remainingJobIds.add(jobId);
      } catch (RuntimeException e) {
        hasFailure = true;
        threadInterrupted |= Thread.interrupted();
        firstError =
            logWarningAndRecordError(
                firstError,
                e,
                () ->
                    logger.atWarning().withCause(e).log(
                        "Failed to kill job %s during cleanup", jobId));
      } catch (Error e) {
        firstError = recordError(firstError, e);
        threadInterrupted |= Thread.interrupted();
        MoreThrowables.runAndSuppressException(
            firstError,
            () ->
                logger.atWarning().withCause(e).log("Failed to kill job %s during cleanup", jobId));
      }
    }

    threadInterrupted |= Thread.interrupted();
    if (firstError != null) {
      if (threadInterrupted) {
        Thread.currentThread().interrupt();
      }
      throw firstError;
    }
    if (threadInterrupted) {
      throw new InterruptedException("Interrupted while killing jobs: " + uniqueJobIds);
    }
    if (remainingJobIds.isEmpty()) {
      return !hasFailure;
    }
    return waitForKilledJobsToFinish(remainingJobIds, timeout) && !hasFailure;
  }

  /** Checks whether the job is done. */
  public boolean isJobDone(String jobId) {
    synchronized (jobRunners) {
      JobRunnerAndFuture runnerFuture = jobRunners.get(jobId);
      if (runnerFuture != null) {
        JobRunner runner = runnerFuture.jobRunner();
        Future<?> future = runnerFuture.jobRunnerFuture();
        if (runner.isRunning() || !future.isDone()) {
          return false;
        } else {
          jobRunners.remove(jobId);
        }
      }
      return true;
    }
  }

  /**
   * Waits until the job is finished or timeout.
   *
   * @return whether this job is done.
   */
  public boolean waitForJob(String jobId) {
    try {
      while (!Thread.currentThread().isInterrupted() && !isJobDone(jobId)) {
        sleeper.sleep(WAIT_JOB_INTERVAL);
      }
    } catch (InterruptedException e) {
      logger.atWarning().log("Interrupted: %s", e.getMessage());
      Thread.currentThread().interrupt();
    }
    return isJobDone(jobId);
  }

  @Override
  public void run() {
    logger.atInfo().log("JobManager is started");
    while (!Thread.currentThread().isInterrupted()) {
      try {
        sleeper.sleep(CHECK_JOB_INTERVAL);
        synchronized (jobRunners) {
          List<String> deadJobIds = new ArrayList<>();
          for (Entry<String, JobRunnerAndFuture> entry : jobRunners.entrySet()) {
            String jobId = entry.getKey();
            JobRunner runner = entry.getValue().jobRunner();
            Future<?> future = entry.getValue().jobRunnerFuture();
            if (!runner.isRunning() && future.isDone()) {
              deadJobIds.add(jobId);
            }
          }
          for (String jobId : deadJobIds) {
            logger.atInfo().log("Remove stopped job: %s", jobId);
            jobRunners.remove(jobId);
          }
          if (!jobRunners.isEmpty()) {
            logger.atInfo().log(
                "(%d) Job Ids: %s", jobRunners.size(), Joiner.on(", ").join(jobRunners.keySet()));
          }
        }
      } catch (InterruptedException e) {
        logger.atWarning().log("Interrupted: %s", e.getMessage());
        Thread.currentThread().interrupt();
        break;
      } catch (RuntimeException e) {
        // Catches all the other runtime exceptions to keep this JobManager thread running.
        logger.atSevere().withCause(e).log("FATAL ERROR");
      }
    }
    logger.atInfo().log("JobManager is stopped!");
  }

  /** Gets the test message poster by the test id. */
  public Optional<TestMessagePoster> getTestMessagePoster(String testId) {
    synchronized (jobRunners) {
      // Tries to get the test message poster in each job runners and stops when
      // it finds the first result, or returns an empty if the test message poster is not found.
      return jobRunners.values().stream()
          .map(runnerFuture -> runnerFuture.jobRunner().getTestMessagePoster(testId))
          .filter(Optional::isPresent)
          .findFirst()
          .orElse(Optional.empty());
    }
  }

  /** Gets a message sender. */
  public Optional<MessageSender> getMessageSender(MessageSend messageSend) {
    synchronized (jobRunners) {
      return jobRunners.values().stream()
          .map(runnerFuture -> runnerFuture.jobRunner().getMessageSender(messageSend))
          .filter(Optional::isPresent)
          .findFirst()
          .orElse(Optional.empty());
    }
  }

  @Override
  public MessageSender findMessageSender(MessageSend messageSend)
      throws MessageDestinationNotFoundException {
    synchronized (jobRunners) {
      Optional<MessageSender> messageSender = getMessageSender(messageSend);
      if (messageSender.isPresent()) {
        return messageSender.get();
      } else {
        throw new MessageDestinationNotFoundException(
            String.format(
                "Message destination is not found, message_send=[%s], current_jobs=%s",
                shortDebugString(messageSend), jobRunners.keySet()));
      }
    }
  }

  /** Registers job level builtin plugins. */
  @VisibleForTesting
  void registerPlugins(JobRunner jobRunner, JobInfo jobInfo, DeviceAllocator deviceAllocator)
      throws MobileHarnessException {}

  /** Core logic to handle the test execution ended event in job manager. */
  @Subscribe
  @VisibleForTesting
  void onTestExecutionEnded(TestExecutionEndedEvent event)
      throws MobileHarnessException, InterruptedException {
    String jobId = event.getAllocation().getTest().jobLocator().id();
    JobRunnerAndFuture jobRunnerFuture;
    synchronized (jobRunners) {
      jobRunnerFuture = jobRunners.get(jobId);
    }
    if (jobRunnerFuture != null) {
      logger.atInfo().log(
          "Release allocation %s, result=%s, device_dirty=%b",
          event.getAllocation(), event.getTestResult(), event.needReboot());
      DeviceAllocator deviceAllocator = jobRunnerFuture.jobRunner().getDeviceAllocator();
      deviceAllocator.releaseAllocation(
          event.getAllocation(),
          TestResult.valueOf(event.getTestResult().name()),
          event.needReboot());
    } else {
      logger.atWarning().log(
          "Test %s execution ends after job runner %s stops",
          event.getAllocation().getTest().id(), jobId);
    }
  }

  private boolean waitForKilledJobsToFinish(Set<String> remainingJobIds, Duration timeout)
      throws InterruptedException {
    boolean hasFailure = false;
    Stopwatch stopwatch = Stopwatch.createStarted(ticker);
    while (true) {
      if (removeFinishedJobsAndReportFailure(remainingJobIds)) {
        hasFailure = true;
      }
      if (remainingJobIds.isEmpty()) {
        return !hasFailure;
      }
      Duration remaining = timeout.minus(stopwatch.elapsed());
      if (remaining.isZero() || remaining.isNegative()) {
        logWarningSafely(
            /* cause= */ null,
            () ->
                logger.atWarning().log(
                    "Timed out after %s waiting for %d killed job(s) to stop: %s",
                    timeout, remainingJobIds.size(), remainingJobIds));
        return false;
      }
      Duration sleepDuration = Comparators.min(remaining, KILL_JOB_POLL_INTERVAL);
      try {
        sleeper.sleep(sleepDuration);
      } catch (RuntimeException e) {
        logWarningSafely(
            e,
            () ->
                logger.atWarning().withCause(e).log(
                    "Failed to sleep while waiting for killed jobs to stop: %s", remainingJobIds));
        if (Thread.interrupted()) {
          throw new InterruptedException(
              "Interrupted while waiting for killed jobs to stop: " + remainingJobIds);
        }
        return false;
      }
      if (Thread.interrupted()) {
        throw new InterruptedException(
            "Interrupted while waiting for killed jobs to stop: " + remainingJobIds);
      }
    }
  }

  /**
   * Polls {@link #isJobDone(String)} on each job in {@code remainingJobIds}, removing jobs that are
   * done or whose status check threw a {@link RuntimeException}.
   *
   * @return {@code true} if checking any job threw a {@link RuntimeException}
   */
  private boolean removeFinishedJobsAndReportFailure(Set<String> remainingJobIds)
      throws InterruptedException {
    boolean hasFailure = false;
    Iterator<String> iterator = remainingJobIds.iterator();
    while (iterator.hasNext()) {
      String jobId = iterator.next();
      try {
        if (isJobDone(jobId)) {
          iterator.remove();
        }
      } catch (RuntimeException e) {
        hasFailure = true;
        iterator.remove();
        logWarningSafely(
            e,
            () ->
                logger.atWarning().withCause(e).log(
                    "Failed to check status of killed job %s during cleanup", jobId));
      }
      if (Thread.interrupted()) {
        throw new InterruptedException(
            "Interrupted while waiting for killed jobs to stop: " + remainingJobIds);
      }
    }
    return hasFailure;
  }

  private static Error recordError(@Nullable Error firstError, Error nextError) {
    if (firstError == null) {
      return nextError;
    }
    MoreThrowables.addSuppressed(firstError, nextError);
    return firstError;
  }

  private static void logWarningSafely(@Nullable RuntimeException cause, Runnable logAction) {
    try {
      logAction.run();
    } catch (RuntimeException ignored) {
      // Preserve cleanup progress and outcome if logging fails (e.g., LoggingException).
    } catch (Error logError) {
      if (cause != null) {
        MoreThrowables.addSuppressed(logError, cause);
      }
      throw logError;
    }
  }

  @Nullable
  private static Error logWarningAndRecordError(
      @Nullable Error firstError, RuntimeException cause, Runnable logAction) {
    try {
      logWarningSafely(cause, logAction);
      return firstError;
    } catch (Error logError) {
      return recordError(firstError, logError);
    }
  }

  /** Job runner and the future of its thread. */
  @AutoValue
  public abstract static class JobRunnerAndFuture {

    abstract JobRunner jobRunner();

    abstract Future<?> jobRunnerFuture();

    public static JobRunnerAndFuture of(JobRunner jobRunner, Future<?> jobRunnerFuture) {
      return new AutoValue_JobManager_JobRunnerAndFuture(jobRunner, jobRunnerFuture);
    }
  }
}
