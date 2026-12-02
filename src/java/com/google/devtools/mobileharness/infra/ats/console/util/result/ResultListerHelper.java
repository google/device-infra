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

package com.google.devtools.mobileharness.infra.ats.console.util.result;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static com.google.devtools.mobileharness.shared.constant.LogRecordImportance.IMPORTANCE;
import static com.google.devtools.mobileharness.shared.constant.LogRecordImportance.Importance.IMPORTANT;
import static java.util.Arrays.stream;
import static java.util.Comparator.comparing;

import com.google.auto.value.AutoValue;
import com.google.common.collect.ImmutableList;
import com.google.common.flogger.FluentLogger;
import com.google.devtools.mobileharness.api.model.error.MobileHarnessException;
import com.google.devtools.mobileharness.infra.ats.console.result.incremental.IncrementalResultConverter;
import com.google.devtools.mobileharness.infra.ats.console.result.incremental.IncrementalResultConverter.StoreState;
import com.google.devtools.mobileharness.infra.ats.console.result.proto.ReportProto.Result;
import com.google.devtools.mobileharness.infra.ats.console.result.report.CompatibilityReportParser;
import com.google.devtools.mobileharness.platform.android.xts.constant.XtsConstants;
import com.google.devtools.mobileharness.shared.util.file.local.LocalFileUtil;
import java.io.File;
import java.nio.file.Path;
import java.util.Optional;
import javax.inject.Inject;

/** Helper for listing results. */
public class ResultListerHelper {

  private static final FluentLogger logger = FluentLogger.forEnclosingClass();

  private final CompatibilityReportParser compatibilityReportParser;
  private final LocalFileUtil localFileUtil;
  private final IncrementalResultConverter incrementalResultConverter;

  @Inject
  ResultListerHelper(
      CompatibilityReportParser compatibilityReportParser,
      LocalFileUtil localFileUtil,
      IncrementalResultConverter incrementalResultConverter) {
    this.compatibilityReportParser = compatibilityReportParser;
    this.localFileUtil = localFileUtil;
    this.incrementalResultConverter = incrementalResultConverter;
  }

  /**
   * Lists all the results and their directories directly in the "results" dir, ordered by dir name.
   *
   * @param resultsDir the directory to list results from.
   */
  public ImmutableList<ResultBundle> listResults(String resultsDir) throws MobileHarnessException {
    ImmutableList.Builder<ResultBundle> resultsBuilder = ImmutableList.builder();
    // Lists all dirs under XTS_ROOT_DIR/android-cts/results and sorts by dir name.
    ImmutableList<File> resultDirs =
        stream(localFileUtil.listDirs(resultsDir))
            .sorted(comparing(File::getName))
            .collect(toImmutableList());

    for (File resultDir : resultDirs) {
      if (resultDir.getName().equals("latest")) {
        continue;
      }
      loadResultBundle(resultDir).ifPresent(resultsBuilder::add);
    }
    return resultsBuilder.build();
  }

  /** Lists all the result directories directly in the "results" dir, ordered by dir name. */
  public ImmutableList<File> listResultDirsInOrder(String resultsDir)
      throws MobileHarnessException {
    return listResults(resultsDir).stream().map(ResultBundle::resultDir).collect(toImmutableList());
  }

  private Optional<ResultBundle> loadResultBundle(File resultDir) {
    Path storeDir = resultDir.toPath().resolve(XtsConstants.INCREMENTAL_STORE_DIR_NAME);
    Optional<StoreState> storeStateOpt = tryInspectStoreState(storeDir);
    if (storeStateOpt.isEmpty()) {
      // Fail-safe when the incremental store could not be inspected: treat any top-level XML as
      // interrupted rather than risking rendering partial counts as finished.
      return tryParseXml(resultDir, /* allowLegacyFallback= */ false)
          .map(result -> ResultBundle.of(resultDir, result, /* interrupted= */ true));
    }

    return switch (storeStateOpt.get()) {
      case ABSENT, EMPTY ->
          // Legacy nested XML (<dir>/<dir>/test_result.xml) only exists for non-incremental runs.
          tryParseXml(resultDir, /* allowLegacyFallback= */ true)
              .map(result -> ResultBundle.of(resultDir, result, /* interrupted= */ false));
      case CLEANLY_CLOSED ->
          // Prefer shallow XML as a finished session; if XML is absent or unreadable, report
          // generation did not finish (and full store conversion would omit retry baseline merges),
          // so degrade to INTERRUPTED using invocation-only metadata.
          tryParseXml(resultDir, /* allowLegacyFallback= */ false)
              .map(result -> ResultBundle.of(resultDir, result, /* interrupted= */ false))
              .or(() ->
                  tryConvertInvocationMetadata(storeDir)
                      .map(result -> ResultBundle.of(resultDir, result, /* interrupted= */ true)));
      case INCOMPLETE ->
          // Any store without a clean complete.pb renders as INTERRUPTED; prefer shallow XML if
          // present and fall back to invocation-only metadata conversion otherwise so module
          // records are not deserialized just to render "-- / INTERRUPTED".
          tryParseXml(resultDir, /* allowLegacyFallback= */ false)
              .or(() -> tryConvertInvocationMetadata(storeDir))
              .map(result -> ResultBundle.of(resultDir, result, /* interrupted= */ true));
    };
  }

  private Optional<StoreState> tryInspectStoreState(Path storeDir) {
    try {
      return Optional.of(incrementalResultConverter.inspectStoreState(storeDir));
    } catch (MobileHarnessException e) {
      logger
          .atWarning()
          .with(IMPORTANCE, IMPORTANT)
          .withCause(e)
          .log("Failed to inspect incremental result store: %s", storeDir);
      return Optional.empty();
    }
  }

  private Optional<Result> tryParseXml(File resultDir, boolean allowLegacyFallback) {
    File resultFile = new File(resultDir, "test_result.xml");
    File fileBeingParsed = resultFile;
    try {
      Optional<Result> result =
          compatibilityReportParser.parse(resultFile.toPath(), /* shallow= */ true);
      if (result.isEmpty() && allowLegacyFallback) {
        // TODO: Remove the legacy result support.
        // Legacy result xml file locates at resultsDir/sessionId/sessionId/test_result.xml.
        fileBeingParsed =
            new File(resultDir, String.format("%s/test_result.xml", resultDir.getName()));
        result = compatibilityReportParser.parse(fileBeingParsed.toPath(), /* shallow= */ true);
      }
      return result;
    } catch (MobileHarnessException | NumberFormatException e) {
      logger
          .atWarning()
          .with(IMPORTANCE, IMPORTANT)
          .withCause(e)
          .log("Failed to parse result file: %s", fileBeingParsed.getAbsolutePath());
      return Optional.empty();
    }
  }

  private Optional<Result> tryConvertInvocationMetadata(Path storeDir) {
    try {
      return incrementalResultConverter.convertInvocationMetadata(storeDir);
    } catch (MobileHarnessException e) {
      logger
          .atWarning()
          .with(IMPORTANCE, IMPORTANT)
          .withCause(e)
          .log("Failed to read incremental invocation metadata: %s", storeDir);
      return Optional.empty();
    }
  }

  /** A bundle of the result directory, parsed result proto, and interruption status. */
  @AutoValue
  public abstract static class ResultBundle {

    /** Creates a finished (non-interrupted) {@link ResultBundle}. */
    public static ResultBundle of(File resultDir, Result result) {
      return of(resultDir, result, /* interrupted= */ false);
    }

    /** Creates a {@link ResultBundle}. */
    public static ResultBundle of(File resultDir, Result result, boolean interrupted) {
      return new AutoValue_ResultListerHelper_ResultBundle(resultDir, result, interrupted);
    }

    /** The result directory. */
    public abstract File resultDir();

    /** The parsed result proto. */
    public abstract Result result();

    /** Whether the session was interrupted or is still in progress. */
    public abstract boolean interrupted();
  }
}
