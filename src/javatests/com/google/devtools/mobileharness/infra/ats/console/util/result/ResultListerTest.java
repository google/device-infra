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
import static com.google.devtools.mobileharness.infra.ats.console.util.result.ResultListerTestUtil.writeInvocationPb;
import static com.google.devtools.mobileharness.infra.ats.console.util.result.ResultListerTestUtil.writeXml;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.devtools.mobileharness.infra.ats.console.ConsoleInfo;
import com.google.devtools.mobileharness.infra.ats.console.result.report.CompatibilityReportModule;
import com.google.devtools.mobileharness.infra.ats.console.tradefed.proto.ConfigurationDescription.Metadata;
import com.google.devtools.mobileharness.platform.android.xts.constant.XtsConstants;
import com.google.devtools.mobileharness.shared.util.file.local.LocalFileUtil;
import com.google.inject.AbstractModule;
import com.google.inject.Guice;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public final class ResultListerTest {

  @Rule public final TemporaryFolder tempFolder = new TemporaryFolder();

  @Test
  public void listResults_emptyResultsDir_returnsNoResultsFound() throws Exception {
    Path xtsRootDir = tempFolder.newFolder("xts_root_empty").toPath();
    Files.createDirectories(xtsRootDir.resolve("android-cts/results"));
    ResultLister lister = createResultLister(xtsRootDir);

    String output = lister.listResults("cts");

    assertThat(output).isEqualTo("No results found");
  }

  @Test
  public void listResults_interruptedSessionWithFullMetadata_formatsDashesAndInterruptedStatus()
      throws Exception {
    Path xtsRootDir = tempFolder.newFolder("xts_root_interrupted_full").toPath();
    Path resultsDir = Files.createDirectories(xtsRootDir.resolve("android-cts/results"));

    Path finishedDir = Files.createDirectory(resultsDir.resolve("2026.01.01_00.00.00"));
    writeXml(
        finishedDir.resolve("test_result.xml"),
        /* suitePlan= */ "cts",
        /* devices= */ "dev0",
        /* buildId= */ "BP1A.001",
        /* buildProduct= */ "husky",
        /* pass= */ 10,
        /* failed= */ 1,
        /* warning= */ 0,
        /* modulesDone= */ 1,
        /* modulesTotal= */ 1);

    Path interruptedDir = Files.createDirectory(resultsDir.resolve("2026.01.02_00.00.00"));
    Path storeDir = Files.createDirectory(interruptedDir.resolve("incremental"));
    writeInvocationPb(
        storeDir,
        ImmutableMap.of(
            "cts:build_fingerprint", TEST_FINGERPRINT,
            "cts:build_id", "BP3A.003",
            "cts:build_product", "komodo",
            "cts:build_serial", "devA,devB",
            "SUITE_PLAN", "cts"),
        ImmutableList.of(
            Metadata.newBuilder()
                .setKey(XtsConstants.PLANNED_MODULES_ATTR)
                .addValue("arm64-v8a ModA:1")
                .addValue("arm64-v8a ModB:1")
                .build()));

    ResultLister lister = createResultLister(xtsRootDir);

    String output = lister.listResults("cts");

    assertThat(output)
        .isEqualTo(
            """
            Session  Pass  Fail  Warning  Modules Complete  Result Directory     Test Plan  Device serial(s)  Build ID  Product
            0        10    1     0        1 of 1            2026.01.01_00.00.00  cts        dev0              BP1A.001  husky
            1        --    --    --       INTERRUPTED       2026.01.02_00.00.00  cts        devA, devB        BP3A.003  komodo\
            """);
  }

  @Test
  public void listResults_interruptedEarlyCrashMissingMetadata_rendersUnknownForMissingFields()
      throws Exception {
    Path xtsRootDir = tempFolder.newFolder("xts_root_early_crash").toPath();
    Path resultsDir = Files.createDirectories(xtsRootDir.resolve("android-cts/results"));

    Path earlyCrashDir = Files.createDirectory(resultsDir.resolve("2026.01.01_00.00.00"));
    Path storeDir = Files.createDirectory(earlyCrashDir.resolve("incremental"));
    // Early crash with only planned-modules: suite_plan, build_id, and build_product are absent,
    // and devices is "" -> all four metadata columns consistently render as "unknown".
    writeInvocationPb(
        storeDir,
        ImmutableMap.of(),
        ImmutableList.of(
            Metadata.newBuilder()
                .setKey(XtsConstants.PLANNED_MODULES_ATTR)
                .addValue("arm64-v8a ModA:1")
                .build()));

    ResultLister lister = createResultLister(xtsRootDir);

    String output = lister.listResults("cts");

    assertThat(output)
        .isEqualTo(
            """
            Session  Pass  Fail  Warning  Modules Complete  Result Directory     Test Plan  Device serial(s)  Build ID  Product
            0        --    --    --       INTERRUPTED       2026.01.01_00.00.00  unknown    unknown           unknown   unknown\
            """);
  }

  private static ResultLister createResultLister(Path xtsRootDir) {
    ResultListerHelper helper =
        Guice.createInjector(
                new CompatibilityReportModule(),
                new AbstractModule() {
                  @Override
                  protected void configure() {
                    bind(LocalFileUtil.class).toInstance(new LocalFileUtil());
                  }
                })
            .getInstance(ResultListerHelper.class);
    ConsoleInfo consoleInfo = new ConsoleInfo(ImmutableMap.of("XTS_ROOT", xtsRootDir.toString()));
    return new ResultLister(helper, consoleInfo);
  }
}
