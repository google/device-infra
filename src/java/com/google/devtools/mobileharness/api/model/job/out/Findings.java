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

package com.google.devtools.mobileharness.api.model.job.out;

import static com.google.common.collect.ImmutableList.toImmutableList;

import com.google.common.annotations.VisibleForTesting;
import com.google.common.collect.ImmutableList;
import com.google.common.flogger.FluentLogger;
import com.google.devtools.common.metrics.stability.converter.ErrorModelConverter;
import com.google.devtools.common.metrics.stability.model.ErrorId;
import com.google.devtools.common.metrics.stability.model.proto.ErrorIdProto;
import com.google.devtools.common.metrics.stability.model.proto.ExceptionProto.ExceptionDetail;
import com.google.devtools.common.metrics.stability.model.proto.ExceptionProto.FlattenedExceptionDetail;
import com.google.devtools.common.metrics.stability.util.ErrorIdComparator;
import com.google.devtools.mobileharness.api.model.error.MobileHarnessException;
import com.google.devtools.mobileharness.api.model.proto.Diagnostic;
import com.google.devtools.mobileharness.api.model.proto.Diagnostic.Finding.Severity;
import com.google.errorprone.annotations.CanIgnoreReturnValue;
import com.google.wireless.qa.mobileharness.shared.log.LogCollector;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.logging.Level;
import javax.annotation.Nullable;
import javax.annotation.concurrent.GuardedBy;

/**
 * Findings of the job/test occur during the execution.
 *
 * <p>Findings are sent in RPCs and persisted with the job/test, so their size and their number,
 * both per error ID and severity and in total, are limited. Surplus findings are dropped: the
 * {@code add} methods still return them, so that callers can add metadata as usual, but they aren't
 * part of the job/test.
 *
 * <p>TODO: This class doesn't integrate with {@code TouchableTiming}. We should either integrate
 * with it or remove TouchableTiming(preferred).
 */
public class Findings {

  /**
   * Maximum number of findings with the same error ID and severity. Much smaller than {@link
   * #MAX_FINDINGS} so that a noisy error can't crowd out the others. Counted per severity so that a
   * SEVERE finding isn't dropped because of earlier warnings. Also keeps the findings of one error
   * ID and severity under 1 MiB, the most that some clients store for a test.
   */
  private static final int MAX_FINDINGS_PER_ERROR_ID = 10;

  /**
   * Keeps the record of a job/test under 10 MiB, the usual size limit of a database cell. A {@link
   * Finding} takes up to about 88 KiB there, or 200 KiB if it is a WARNING, which is stored both as
   * a finding and as a warning.
   */
  private static final int MAX_FINDINGS = 50;

  /** Part of {@link #MAX_FINDINGS}, so that a SEVERE finding isn't dropped for coming late. */
  private static final int RESERVED_FOR_SEVERE = 10;

  /** Limits the size of the job/test log, which is persisted together with the findings. */
  private static final int MAX_LOGGED_DROPPED_ERROR_IDS = 50;

  /** Job/Test findings. */
  private final ConcurrentLinkedDeque<Finding> findings = new ConcurrentLinkedDeque<>();

  /** The log of the job/test. */
  private final LogCollector<?> log;

  /** Error IDs whose drop has been logged. Null, to save memory, until a finding is dropped. */
  @GuardedBy("this")
  @Nullable
  private Set<ErrorIdProto.ErrorId> droppedErrorIds;

  /** Creates the findings segment of a job/test. */
  public Findings(LogCollector<?> log) {
    this.log = log;
  }

  /**
   * Creates the findings segment of a job/test by the given collection of {@link Findings}s.
   *
   * <p>Note: please don't make this public at any time.
   */
  Findings(LogCollector<?> log, Collection<Finding> findings) {
    this.log = log;
    this.findings.addAll(findings);
  }

  /**
   * Records a finding.
   *
   * @return the finding
   */
  @CanIgnoreReturnValue
  @VisibleForTesting
  Finding add(Finding finding) {
    synchronized (this) {
      if (!isLimitReached(finding.getSeverity(), finding.getErrorId())) {
        findings.add(finding);
        return finding;
      }
    }
    logDropped(finding.getErrorId());
    return finding;
  }

  /**
   * Records the finding.
   *
   * @return the finding
   */
  @CanIgnoreReturnValue
  public Finding add(Diagnostic.Finding findingProto) {
    return add(new Finding(findingProto));
  }

  /**
   * Records the exception as a finding.
   *
   * @return the finding
   */
  @CanIgnoreReturnValue
  public Finding add(Severity severity, FlattenedExceptionDetail flattenedExceptionDetail) {
    return add(new Finding(severity, flattenedExceptionDetail));
  }

  /**
   * Records the exception as a finding.
   *
   * @return the finding
   */
  @CanIgnoreReturnValue
  public Finding add(Severity severity, ExceptionDetail exceptionDetail) {
    return add(new Finding(severity, exceptionDetail));
  }

  /**
   * Records the exception as a finding.
   *
   * @return the finding
   */
  @CanIgnoreReturnValue
  public Finding add(Severity severity, MobileHarnessException e) {
    return add(severity, ErrorModelConverter.toExceptionDetail(e));
  }

  /**
   * Records a finding with the given {@link
   * com.google.devtools.mobileharness.api.model.error.ErrorId} and message.
   *
   * @return the finding
   */
  @CanIgnoreReturnValue
  public Finding add(
      Severity severity,
      com.google.devtools.mobileharness.api.model.error.ErrorId errorId,
      String errorMessage) {
    return add(severity, errorId, errorMessage, /* cause= */ null);
  }

  /**
   * Records a finding with the given {@link
   * com.google.devtools.mobileharness.api.model.error.ErrorId}, message and cause exception.
   *
   * @return the finding
   */
  @CanIgnoreReturnValue
  public Finding add(
      Severity severity,
      com.google.devtools.mobileharness.api.model.error.ErrorId errorId,
      String errorMessage,
      @Nullable Throwable cause) {
    return add(
        severity,
        ErrorModelConverter.toExceptionDetail(
            new MobileHarnessException(errorId, errorMessage, cause)));
  }

  /** Records all the findings. */
  @CanIgnoreReturnValue
  public Findings addAll(Severity severity, Collection<ExceptionDetail> exceptionInfos) {
    for (ExceptionDetail exceptionDetail : exceptionInfos) {
      add(severity, exceptionDetail);
    }
    return this;
  }

  /** Records the finding. Also logs the finding to the log buffer. */
  @CanIgnoreReturnValue
  public Findings addAndLog(Severity severity, ExceptionDetail exceptionDetail) {
    return addAndLog(severity, exceptionDetail, null);
  }

  /** Records the finding. Also logs the finding to the logger. */
  @CanIgnoreReturnValue
  public Findings addAndLog(
      Severity severity, ExceptionDetail exceptionDetail, @Nullable FluentLogger logger) {
    add(severity, exceptionDetail);
    log(severity, ErrorModelConverter.toDeserializedException(exceptionDetail), logger);
    return this;
  }

  /** Records the finding. Also logs the finding to the log buffer. */
  @CanIgnoreReturnValue
  public Findings addAndLog(Severity severity, MobileHarnessException e) {
    return addAndLog(severity, e, null);
  }

  /** Records the finding. Also logs the finding to the logger. */
  @CanIgnoreReturnValue
  public Findings addAndLog(
      Severity severity, MobileHarnessException e, @Nullable FluentLogger logger) {
    add(severity, ErrorModelConverter.toExceptionDetail(e));
    log(severity, e, logger);
    return this;
  }

  /** Saves and logs the finding. */
  @CanIgnoreReturnValue
  public Findings addAndLog(
      Severity severity,
      com.google.devtools.mobileharness.api.model.error.ErrorId errorId,
      String errorMessage) {
    return addAndLog(severity, new MobileHarnessException(errorId, errorMessage));
  }

  /** Saves and logs the finding. */
  @CanIgnoreReturnValue
  public Findings addAndLog(
      Severity severity,
      com.google.devtools.mobileharness.api.model.error.ErrorId errorId,
      String errorMessage,
      @Nullable Throwable cause) {
    return addAndLog(severity, new MobileHarnessException(errorId, errorMessage, cause));
  }

  /** Saves and logs the finding. */
  @CanIgnoreReturnValue
  public Findings addAndLog(
      Severity severity,
      com.google.devtools.mobileharness.api.model.error.ErrorId errorId,
      String errorMessage,
      @Nullable FluentLogger logger) {
    return addAndLog(severity, new MobileHarnessException(errorId, errorMessage), logger);
  }

  /** Saves and logs the finding. */
  @CanIgnoreReturnValue
  public Findings addAndLog(
      Severity severity,
      com.google.devtools.mobileharness.api.model.error.ErrorId errorId,
      String errorMessage,
      @Nullable Throwable cause,
      @Nullable FluentLogger logger) {
    return addAndLog(severity, new MobileHarnessException(errorId, errorMessage, cause), logger);
  }

  /** Returns all findings. */
  public ImmutableList<Finding> getAll() {
    return ImmutableList.copyOf(findings);
  }

  /** Returns all findings with the given severity. */
  public List<Finding> getAll(Severity severity) {
    return findings.stream()
        .filter(finding -> finding.getSeverity().equals(severity))
        .collect(toImmutableList());
  }

  /** Returns the findings with the given error ID. */
  public List<Finding> get(ErrorId errorId) {
    return findings.stream()
        .filter(finding ->
            ErrorIdComparator.equal(finding.getDetail().getSummary().getErrorId(), errorId))
        .collect(toImmutableList());
  }

  /** Cleans up all findings. */
  @CanIgnoreReturnValue
  public Findings clear() {
    findings.clear();
    return this;
  }

  /** Cleans up all findings with the given severity. */
  @CanIgnoreReturnValue
  public Findings clear(Severity severity) {
    findings.removeIf(finding -> finding.getSeverity().equals(severity));
    return this;
  }

  /** Returns the size of the finding list. */
  public int size() {
    return findings.size();
  }

  /** Returns the size of the finding list with the given severity. */
  public int size(Severity severity) {
    return (int)
        findings.stream().filter(finding -> finding.getSeverity().equals(severity)).count();
  }

  /** Returns whether the finding list is empty. */
  public boolean isEmpty() {
    return findings.isEmpty();
  }

  /** Returns whether the finding list with the given severity is empty. */
  public boolean isEmpty(Severity severity) {
    return findings.stream().noneMatch(finding -> finding.getSeverity().equals(severity));
  }

  /** Returns whether a finding with the given severity and error ID would exceed a limit. */
  private boolean isLimitReached(Severity severity, ErrorIdProto.ErrorId errorId) {
    int maxFindings =
        severity == Severity.SEVERE ? MAX_FINDINGS : MAX_FINDINGS - RESERVED_FOR_SEVERE;
    // Counting each time is cheap since there are at most MAX_FINDINGS findings, and leaves no
    // counters to keep in sync when findings are cleared.
    return findings.size() >= maxFindings
        || findings.stream()
                .filter(finding ->
                    finding.getSeverity().equals(severity)
                        && ErrorIdComparator.equal(finding.getErrorId(), errorId))
                .count()
            >= MAX_FINDINGS_PER_ERROR_ID;
  }

  /**
   * Logs that findings with the given error ID are dropped, once per error ID and for at most
   * {@link #MAX_LOGGED_DROPPED_ERROR_IDS} error IDs.
   */
  private void logDropped(ErrorIdProto.ErrorId errorId) {
    synchronized (this) {
      if (droppedErrorIds == null) {
        droppedErrorIds = new HashSet<>();
      }
      if (droppedErrorIds.size() >= MAX_LOGGED_DROPPED_ERROR_IDS || !droppedErrorIds.add(errorId)) {
        return;
      }
    }
    log.atWarning().log(
        "Dropping findings with error ID %s: at most %d findings per error ID and severity and %d"
            + " in total are kept, the last %d of them only for SEVERE ones. Only the first %d"
            + " dropped error IDs are logged.",
        errorId.getName(),
        MAX_FINDINGS_PER_ERROR_ID,
        MAX_FINDINGS,
        RESERVED_FOR_SEVERE,
        MAX_LOGGED_DROPPED_ERROR_IDS);
  }

  private void log(Severity severity, Throwable throwable, @Nullable FluentLogger logger) {
    Level logLevel =
        switch (severity) {
          case INFO -> Level.INFO;
          case SEVERE -> Level.SEVERE;
          case WARNING, SEVERITY_UNSPECIFIED, UNRECOGNIZED -> Level.WARNING;
        };
    log.at(logLevel).alsoTo(logger).withCauseStack().withCause(throwable).log(null);
  }
}
