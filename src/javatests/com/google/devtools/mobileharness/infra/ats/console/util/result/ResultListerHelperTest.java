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

import static com.google.common.truth.Truth.assertThat;
import static com.google.devtools.mobileharness.infra.ats.console.util.result.ResultListerTestUtil.TEST_FINGERPRINT;
import static com.google.devtools.mobileharness.infra.ats.console.util.result.ResultListerTestUtil.writeCleanCompletePb;
import static com.google.devtools.mobileharness.infra.ats.console.util.result.ResultListerTestUtil.writeCleanlyClosedStore;
import static com.google.devtools.mobileharness.infra.ats.console.util.result.ResultListerTestUtil.writeDelimitedRecord;
import static com.google.devtools.mobileharness.infra.ats.console.util.result.ResultListerTestUtil.writeInvocationPb;
import static com.google.devtools.mobileharness.infra.ats.console.util.result.ResultListerTestUtil.writeXml;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;

import com.google.common.collect.ImmutableList;
import com.google.devtools.mobileharness.api.model.error.ExtErrorId;
import com.google.devtools.mobileharness.api.model.error.MobileHarnessException;
import com.google.devtools.mobileharness.infra.ats.console.result.incremental.IncrementalResultConverter;
import com.google.devtools.mobileharness.infra.ats.console.result.proto.ReportProto.Summary;
import com.google.devtools.mobileharness.infra.ats.console.result.report.CompatibilityReportModule;
import com.google.devtools.mobileharness.infra.ats.console.tradefed.proto.TestRecordProto.TestRecord;
import com.google.devtools.mobileharness.infra.ats.console.util.result.ResultListerHelper.ResultBundle;
import com.google.devtools.mobileharness.platform.android.xts.constant.XtsConstants;
import com.google.devtools.mobileharness.shared.util.file.local.LocalFileUtil;
import com.google.inject.AbstractModule;
import com.google.inject.Guice;
import com.google.testing.junit.testparameterinjector.TestParameter;
import com.google.testing.junit.testparameterinjector.TestParameterInjector;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;

@RunWith(TestParameterInjector.class)
public final class ResultListerHelperTest {

  @Rule public final TemporaryFolder tempFolder = new TemporaryFolder();

  private enum NonActiveStoreLayout {
    ABSENT,
    EMPTY_DIR,
  }

  @Test
  public void listResults_mixedSessionsAndLatestSymlink_excludesLatestOrdersByNameAndAlignsDirs()
      throws Exception {
    Path resultsDir = tempFolder.newFolder("results").toPath();
    // Create out of lexicographical order to verify ascending directory-name sorting.
    Path cleanlyClosedDir = Files.createDirectory(resultsDir.resolve("2026.01.02_00.00.00"));
    writeCleanlyClosedStore(cleanlyClosedDir, /* includeFingerprint= */ true, "arm64-v8a ModA:1");
    writeXml(
        cleanlyClosedDir.resolve("test_result.xml"),
        /* pass= */ 20,
        /* failed= */ 1,
        /* warning= */ 0,
        /* modulesDone= */ 1,
        /* modulesTotal= */ 1);

    Path interruptedDir = Files.createDirectory(resultsDir.resolve("2026.01.03_00.00.00"));
    Path interruptedStore = Files.createDirectory(interruptedDir.resolve("incremental"));
    writeInvocationPb(interruptedStore, /* includeFingerprint= */ false, "arm64-v8a ModB:1");

    Path legacyDir = Files.createDirectory(resultsDir.resolve("2026.01.01_00.00.00"));
    writeXml(
        legacyDir.resolve("test_result.xml"),
        /* pass= */ 10,
        /* failed= */ 0,
        /* warning= */ 2,
        /* modulesDone= */ 2,
        /* modulesTotal= */ 2);

    Files.createSymbolicLink(resultsDir.resolve("latest"), cleanlyClosedDir);

    ResultListerHelper helper = createResultListerHelper();
    ImmutableList<ResultBundle> bundles = helper.listResults(resultsDir.toString());
    ImmutableList<File> orderedDirs = helper.listResultDirsInOrder(resultsDir.toString());

    assertThat(bundles).hasSize(3);
    assertThat(bundles.get(0).resultDir()).isEqualTo(legacyDir.toFile());
    assertThat(bundles.get(0).interrupted()).isFalse();
    assertThat(bundles.get(1).resultDir()).isEqualTo(cleanlyClosedDir.toFile());
    assertThat(bundles.get(1).interrupted()).isFalse();
    assertThat(bundles.get(2).resultDir()).isEqualTo(interruptedDir.toFile());
    assertThat(bundles.get(2).interrupted()).isTrue();
    assertThat(orderedDirs)
        .containsExactly(legacyDir.toFile(), cleanlyClosedDir.toFile(), interruptedDir.toFile())
        .inOrder();
  }

  @Test
  public void listResults_absentOrEmptyStoreWithLegacyNestedXml_listsFinishedSession(
      @TestParameter NonActiveStoreLayout layout) throws Exception {
    Path resultsDir = tempFolder.newFolder("results_legacy_" + layout.name()).toPath();
    String sessionName = "2026.01.01_00.00.00";
    Path sessionDir = Files.createDirectory(resultsDir.resolve(sessionName));
    prepareNonActiveStoreLayout(sessionDir, layout);
    Path nestedDir = Files.createDirectory(sessionDir.resolve(sessionName));
    writeXml(
        nestedDir.resolve("test_result.xml"),
        /* pass= */ 9,
        /* failed= */ 1,
        /* warning= */ 0,
        /* modulesDone= */ 1,
        /* modulesTotal= */ 1);

    ResultListerHelper helper = createResultListerHelper();
    ImmutableList<ResultBundle> bundles = helper.listResults(resultsDir.toString());

    assertThat(bundles).hasSize(1);
    assertThat(bundles.get(0).resultDir()).isEqualTo(sessionDir.toFile());
    assertThat(bundles.get(0).interrupted()).isFalse();
    assertThat(bundles.get(0).result().getSummary().getPassed()).isEqualTo(9L);
  }

  @Test
  public void listResults_absentOrEmptyStoreWithoutXml_omitsDirWithoutShiftingSiblingIndices(
      @TestParameter NonActiveStoreLayout layout) throws Exception {
    Path resultsDir = tempFolder.newFolder("results_no_xml_" + layout.name()).toPath();
    Path emptySessionDir = Files.createDirectory(resultsDir.resolve("2026.01.01_00.00.00"));
    prepareNonActiveStoreLayout(emptySessionDir, layout);
    Path validSessionDir = Files.createDirectory(resultsDir.resolve("2026.01.02_00.00.00"));
    writeXml(
        validSessionDir.resolve("test_result.xml"),
        /* pass= */ 4,
        /* failed= */ 0,
        /* warning= */ 0,
        /* modulesDone= */ 1,
        /* modulesTotal= */ 1);

    ResultListerHelper helper = createResultListerHelper();
    ImmutableList<ResultBundle> bundles = helper.listResults(resultsDir.toString());
    ImmutableList<File> orderedDirs = helper.listResultDirsInOrder(resultsDir.toString());

    assertThat(bundles).hasSize(1);
    assertThat(bundles.get(0).resultDir()).isEqualTo(validSessionDir.toFile());
    assertThat(bundles.get(0).interrupted()).isFalse();
    assertThat(orderedDirs).containsExactly(validSessionDir.toFile());
  }

  @Test
  public void listResults_cleanlyClosedWithXml_usesXmlFastPathWithoutConvertingAndNotInterrupted()
      throws Exception {
    Path resultsDir = tempFolder.newFolder("results_clean_xml").toPath();
    Path sessionDir = Files.createDirectory(resultsDir.resolve("2026.01.01_00.00.00"));
    // Deliberately omit planned-modules in invocation.pb so convert() would return empty if called,
    // while inspectStoreState() still sees invocation.pb + clean complete.pb -> CLEANLY_CLOSED.
    Path storeDir = Files.createDirectory(sessionDir.resolve("incremental"));
    writeDelimitedRecord(
        storeDir.resolve(XtsConstants.INCREMENTAL_INVOCATION_FILE_NAME),
        TestRecord.newBuilder().setTestRecordId("inv-no-plan").build());
    writeCleanCompletePb(storeDir);
    writeXml(
        sessionDir.resolve("test_result.xml"),
        /* pass= */ 12,
        /* failed= */ 3,
        /* warning= */ 1,
        /* modulesDone= */ 1,
        /* modulesTotal= */ 3);
    IncrementalResultConverter converterSpy = createConverterSpy();

    ResultListerHelper helper = createResultListerHelper(converterSpy);
    ImmutableList<ResultBundle> bundles = helper.listResults(resultsDir.toString());

    verify(converterSpy, never()).convert(any(), anyBoolean());
    verify(converterSpy, never()).convert(any());
    verify(converterSpy, never()).convertInvocationMetadata(any());
    assertThat(bundles).hasSize(1);
    assertThat(bundles.get(0).interrupted()).isFalse();
    Summary summary = bundles.get(0).result().getSummary();
    assertThat(summary.getPassed()).isEqualTo(12L);
    assertThat(summary.getModulesDone()).isEqualTo(1);
    assertThat(summary.getModulesTotal()).isEqualTo(3);
  }

  @Test
  public void listResults_cleanlyClosedWithoutXmlAndMissingFingerprint_degradesToInterrupted()
      throws Exception {
    Path resultsDir = tempFolder.newFolder("results_clean_no_xml").toPath();
    Path sessionDir = Files.createDirectory(resultsDir.resolve("2026.01.01_00.00.00"));
    Path storeDir =
        writeCleanlyClosedStore(
            sessionDir, /* includeFingerprint= */ false, "arm64-v8a ModA:1", "arm64-v8a ModB:1");
    // Corrupt module .pb must not be opened when degrading XML-less CLEANLY_CLOSED to INTERRUPTED.
    Files.write(storeDir.resolve("arm64-v8a_ModA_0.pb"), new byte[] {0x0A, 0x05, 0x01});
    IncrementalResultConverter converterSpy = createConverterSpy();

    ResultListerHelper helper = createResultListerHelper(converterSpy);
    ImmutableList<ResultBundle> bundles = helper.listResults(resultsDir.toString());

    verify(converterSpy, never()).convert(any(), anyBoolean());
    verify(converterSpy, never()).convert(any());
    verify(converterSpy).convertInvocationMetadata(storeDir);
    assertThat(bundles).hasSize(1);
    assertThat(bundles.get(0).interrupted()).isTrue();
    assertThat(bundles.get(0).result().hasSummary()).isFalse();
    assertThat(bundles.get(0).result().getModuleInfoList()).isEmpty();
  }

  @Test
  public void listResults_incompleteStoreWithXml_usesXmlFastPathWithoutConvertingAndInterrupted()
      throws Exception {
    Path resultsDir = tempFolder.newFolder("results_incomplete_all_done_with_xml").toPath();
    Path sessionDir = Files.createDirectory(resultsDir.resolve("2026.01.01_00.00.00"));
    Path storeDir = Files.createDirectory(sessionDir.resolve("incremental"));
    writeInvocationPb(storeDir, /* includeFingerprint= */ true, "arm64-v8a ModA:1");
    // XML has distinct pass=77 to verify XML is preferred without invoking the converter.
    writeXml(
        sessionDir.resolve("test_result.xml"),
        /* pass= */ 77,
        /* failed= */ 0,
        /* warning= */ 0,
        /* modulesDone= */ 1,
        /* modulesTotal= */ 1);
    IncrementalResultConverter converterSpy = createConverterSpy();

    ResultListerHelper helper = createResultListerHelper(converterSpy);
    ImmutableList<ResultBundle> bundles = helper.listResults(resultsDir.toString());

    verify(converterSpy, never()).convert(any(), anyBoolean());
    verify(converterSpy, never()).convert(any());
    verify(converterSpy, never()).convertInvocationMetadata(any());
    assertThat(bundles).hasSize(1);
    assertThat(bundles.get(0).interrupted()).isTrue();
    assertThat(bundles.get(0).result().getSummary().getPassed()).isEqualTo(77L);
  }

  @Test
  public void listResults_incompleteStoreWithoutXml_readsOnlyInvocationMetadataWithoutModules()
      throws Exception {
    Path resultsDir = tempFolder.newFolder("results_incomplete_no_xml_lightweight").toPath();
    Path sessionDir = Files.createDirectory(resultsDir.resolve("2026.01.01_00.00.00"));
    Path storeDir = Files.createDirectory(sessionDir.resolve("incremental"));
    // Early crash: missing build fingerprint and an unreadable/corrupt module .pb that must not be
    // opened on the INCOMPLETE listing path.
    writeInvocationPb(
        storeDir, /* includeFingerprint= */ false, "arm64-v8a ModA:1", "arm64-v8a ModB:1");
    Files.write(storeDir.resolve("arm64-v8a_ModA_0.pb"), new byte[] {0x0A, 0x05, 0x01});
    IncrementalResultConverter converterSpy = createConverterSpy();

    ResultListerHelper helper = createResultListerHelper(converterSpy);
    ImmutableList<ResultBundle> bundles = helper.listResults(resultsDir.toString());

    verify(converterSpy, never()).convert(any(), anyBoolean());
    verify(converterSpy, never()).convert(any());
    verify(converterSpy).convertInvocationMetadata(storeDir);
    assertThat(bundles).hasSize(1);
    assertThat(bundles.get(0).interrupted()).isTrue();
    assertThat(bundles.get(0).result().hasSummary()).isFalse();
    assertThat(bundles.get(0).result().getModuleInfoList()).isEmpty();
  }

  @Test
  public void listResults_corruptInvocationPbWithoutXml_skipsCorruptDirAndListsSibling()
      throws Exception {
    Path resultsDir = tempFolder.newFolder("results_corrupt_inv").toPath();
    Path corruptDir = Files.createDirectory(resultsDir.resolve("2026.01.01_00.00.00"));
    Path corruptStore = Files.createDirectory(corruptDir.resolve("incremental"));
    Files.write(
        corruptStore.resolve(XtsConstants.INCREMENTAL_INVOCATION_FILE_NAME),
        new byte[] {0x0A, 0x05, 0x01});

    Path validDir = Files.createDirectory(resultsDir.resolve("2026.01.02_00.00.00"));
    writeXml(
        validDir.resolve("test_result.xml"),
        /* pass= */ 6,
        /* failed= */ 0,
        /* warning= */ 0,
        /* modulesDone= */ 1,
        /* modulesTotal= */ 1);

    ResultListerHelper helper = createResultListerHelper();
    ImmutableList<ResultBundle> bundles = helper.listResults(resultsDir.toString());

    assertThat(bundles).hasSize(1);
    assertThat(bundles.get(0).resultDir()).isEqualTo(validDir.toFile());
    assertThat(bundles.get(0).interrupted()).isFalse();
  }

  @Test
  public void listResults_inspectStoreStateThrowsWithValidXml_degradesToInterruptedXmlFallback()
      throws Exception {
    Path resultsDir = tempFolder.newFolder("results_inspect_throws").toPath();
    Path failingWithXmlDir = Files.createDirectory(resultsDir.resolve("2026.01.01_00.00.00"));
    Files.createDirectory(failingWithXmlDir.resolve("incremental"));
    writeXml(
        failingWithXmlDir.resolve("test_result.xml"),
        /* pass= */ 18,
        /* failed= */ 1,
        /* warning= */ 0,
        /* modulesDone= */ 2,
        /* modulesTotal= */ 2);

    Path failingWithoutXmlDir = Files.createDirectory(resultsDir.resolve("2026.01.02_00.00.00"));
    Files.createDirectory(failingWithoutXmlDir.resolve("incremental"));

    Path healthyDir = Files.createDirectory(resultsDir.resolve("2026.01.03_00.00.00"));
    writeXml(
        healthyDir.resolve("test_result.xml"),
        /* pass= */ 9,
        /* failed= */ 0,
        /* warning= */ 0,
        /* modulesDone= */ 1,
        /* modulesTotal= */ 1);

    IncrementalResultConverter faultInjectingConverter = createConverterSpy();
    MobileHarnessException simulatedIoError =
        new MobileHarnessException(
            ExtErrorId.TEST_RECORD_READ_PROTO_FILE_ERROR, "Simulated store I/O error");
    doThrow(simulatedIoError)
        .when(faultInjectingConverter)
        .inspectStoreState(failingWithXmlDir.resolve("incremental"));
    doThrow(simulatedIoError)
        .when(faultInjectingConverter)
        .inspectStoreState(failingWithoutXmlDir.resolve("incremental"));

    ResultListerHelper helper = createResultListerHelper(faultInjectingConverter);
    ImmutableList<ResultBundle> bundles = helper.listResults(resultsDir.toString());

    assertThat(bundles).hasSize(2);
    assertThat(bundles.get(0).resultDir()).isEqualTo(failingWithXmlDir.toFile());
    assertThat(bundles.get(0).interrupted()).isTrue();
    assertThat(bundles.get(0).result().getSummary().getPassed()).isEqualTo(18L);
    assertThat(bundles.get(1).resultDir()).isEqualTo(healthyDir.toFile());
    assertThat(bundles.get(1).interrupted()).isFalse();
  }

  @Test
  public void listResults_converterThrowsWithoutXml_skipsFailingDirsAndListsSibling()
      throws Exception {
    Path resultsDir = tempFolder.newFolder("results_convert_throws").toPath();
    Path failingIncompleteDir = Files.createDirectory(resultsDir.resolve("2026.01.01_00.00.00"));
    Path incompleteStoreDir = Files.createDirectory(failingIncompleteDir.resolve("incremental"));
    writeInvocationPb(incompleteStoreDir, /* includeFingerprint= */ true, "arm64-v8a ModA:1");

    Path failingCleanDir = Files.createDirectory(resultsDir.resolve("2026.01.02_00.00.00"));
    Path cleanStoreDir =
        writeCleanlyClosedStore(
            failingCleanDir, /* includeFingerprint= */ true, "arm64-v8a ModB:1");

    Path healthyDir = Files.createDirectory(resultsDir.resolve("2026.01.03_00.00.00"));
    writeXml(
        healthyDir.resolve("test_result.xml"),
        /* pass= */ 7,
        /* failed= */ 0,
        /* warning= */ 0,
        /* modulesDone= */ 1,
        /* modulesTotal= */ 1);

    IncrementalResultConverter faultInjectingConverter = createConverterSpy();
    MobileHarnessException simulatedConvertError =
        new MobileHarnessException(
            ExtErrorId.TEST_RECORD_READ_PROTO_FILE_ERROR, "Simulated convert I/O error");
    doThrow(simulatedConvertError)
        .when(faultInjectingConverter)
        .convertInvocationMetadata(incompleteStoreDir);
    doThrow(simulatedConvertError)
        .when(faultInjectingConverter)
        .convertInvocationMetadata(cleanStoreDir);

    ResultListerHelper helper = createResultListerHelper(faultInjectingConverter);
    ImmutableList<ResultBundle> bundles = helper.listResults(resultsDir.toString());

    assertThat(bundles).hasSize(1);
    assertThat(bundles.get(0).resultDir()).isEqualTo(healthyDir.toFile());
    assertThat(bundles.get(0).interrupted()).isFalse();
  }

  @Test
  public void listResults_corruptXmlOnAbsentStore_skipsOnlyCorruptDirAndListsSiblings()
      throws Exception {
    Path resultsDir = tempFolder.newFolder("results_corrupt_xml_absent").toPath();
    Path firstValidDir = Files.createDirectory(resultsDir.resolve("2026.01.01_00.00.00"));
    writeXml(
        firstValidDir.resolve("test_result.xml"),
        /* pass= */ 3,
        /* failed= */ 0,
        /* warning= */ 0,
        /* modulesDone= */ 1,
        /* modulesTotal= */ 1);

    Path corruptXmlDir = Files.createDirectory(resultsDir.resolve("2026.01.02_00.00.00"));
    Files.writeString(corruptXmlDir.resolve("test_result.xml"), "<Result><unclosed", UTF_8);

    Path secondValidDir = Files.createDirectory(resultsDir.resolve("2026.01.03_00.00.00"));
    writeXml(
        secondValidDir.resolve("test_result.xml"),
        /* pass= */ 11,
        /* failed= */ 0,
        /* warning= */ 0,
        /* modulesDone= */ 1,
        /* modulesTotal= */ 1);

    ResultListerHelper helper = createResultListerHelper();
    ImmutableList<ResultBundle> bundles = helper.listResults(resultsDir.toString());

    assertThat(bundles).hasSize(2);
    assertThat(bundles.get(0).resultDir()).isEqualTo(firstValidDir.toFile());
    assertThat(bundles.get(0).interrupted()).isFalse();
    assertThat(bundles.get(1).resultDir()).isEqualTo(secondValidDir.toFile());
    assertThat(bundles.get(1).interrupted()).isFalse();
  }

  @Test
  public void
      listResults_xmlThrowingNumberFormatException_fallsBackToConverterOrSkipsOnlyCorruptDir()
          throws Exception {
    Path resultsDir = tempFolder.newFolder("results_xml_number_format_exception").toPath();
    String nonNumericSummaryXml =
        """
        <?xml version='1.0' encoding='UTF-8' standalone='no' ?>
        <Result suite_name="CTS">
          <Summary pass="not_a_number" failed="0" modules_done="1" modules_total="1"/>
        </Result>
        """;

    // Session 1: CLEANLY_CLOSED store + malformed XML -> degrades to INTERRUPTED metadata.
    Path cleanDir = Files.createDirectory(resultsDir.resolve("2026.01.01_00.00.00"));
    writeCleanlyClosedStore(cleanDir, /* includeFingerprint= */ true, "arm64-v8a ModA:1");
    Files.writeString(cleanDir.resolve("test_result.xml"), nonNumericSummaryXml, UTF_8);

    // Session 2: INCOMPLETE store + malformed XML -> falls back to INTERRUPTED metadata.
    Path incompleteDir = Files.createDirectory(resultsDir.resolve("2026.01.02_00.00.00"));
    Path incompleteStore = Files.createDirectory(incompleteDir.resolve("incremental"));
    writeInvocationPb(incompleteStore, /* includeFingerprint= */ true, "arm64-v8a ModB:1");
    Files.writeString(incompleteDir.resolve("test_result.xml"), nonNumericSummaryXml, UTF_8);

    // Session 3: ABSENT store + malformed XML -> skipped without aborting siblings.
    Path absentCorruptDir = Files.createDirectory(resultsDir.resolve("2026.01.03_00.00.00"));
    Files.writeString(absentCorruptDir.resolve("test_result.xml"), nonNumericSummaryXml, UTF_8);

    // Session 4: Healthy legacy sibling -> still listed.
    Path healthyDir = Files.createDirectory(resultsDir.resolve("2026.01.04_00.00.00"));
    writeXml(
        healthyDir.resolve("test_result.xml"),
        /* pass= */ 14,
        /* failed= */ 0,
        /* warning= */ 0,
        /* modulesDone= */ 1,
        /* modulesTotal= */ 1);

    IncrementalResultConverter converterSpy = createConverterSpy();
    ResultListerHelper helper = createResultListerHelper(converterSpy);
    ImmutableList<ResultBundle> bundles = helper.listResults(resultsDir.toString());

    verify(converterSpy, never()).convert(any(), anyBoolean());
    verify(converterSpy, never()).convert(any());
    assertThat(bundles).hasSize(3);
    assertThat(bundles.get(0).resultDir()).isEqualTo(cleanDir.toFile());
    assertThat(bundles.get(0).interrupted()).isTrue();
    assertThat(bundles.get(0).result().hasSummary()).isFalse();
    assertThat(bundles.get(0).result().getBuild().getBuildFingerprint())
        .isEqualTo(TEST_FINGERPRINT);

    assertThat(bundles.get(1).resultDir()).isEqualTo(incompleteDir.toFile());
    assertThat(bundles.get(1).interrupted()).isTrue();
    assertThat(bundles.get(1).result().hasSummary()).isFalse();
    assertThat(bundles.get(1).result().getBuild().getBuildFingerprint())
        .isEqualTo(TEST_FINGERPRINT);

    assertThat(bundles.get(2).resultDir()).isEqualTo(healthyDir.toFile());
    assertThat(bundles.get(2).interrupted()).isFalse();
    assertThat(bundles.get(2).result().getSummary().getPassed()).isEqualTo(14L);
  }

  private static IncrementalResultConverter createConverterSpy() {
    return spy(Guice.createInjector().getInstance(IncrementalResultConverter.class));
  }

  private static ResultListerHelper createResultListerHelper() {
    return Guice.createInjector(
            new CompatibilityReportModule(),
            new AbstractModule() {
              @Override
              protected void configure() {
                bind(LocalFileUtil.class).toInstance(new LocalFileUtil());
              }
            })
        .getInstance(ResultListerHelper.class);
  }

  private static ResultListerHelper createResultListerHelper(
      IncrementalResultConverter incrementalResultConverter) {
    return Guice.createInjector(
            new CompatibilityReportModule(),
            new AbstractModule() {
              @Override
              protected void configure() {
                bind(LocalFileUtil.class).toInstance(new LocalFileUtil());
                bind(IncrementalResultConverter.class).toInstance(incrementalResultConverter);
              }
            })
        .getInstance(ResultListerHelper.class);
  }

  private static void prepareNonActiveStoreLayout(Path sessionDir, NonActiveStoreLayout layout)
      throws IOException {
    switch (layout) {
      case ABSENT -> {}
      case EMPTY_DIR -> Files.createDirectory(sessionDir.resolve("incremental"));
    }
  }
}
