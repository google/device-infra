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

package com.google.devtools.mobileharness.infra.ats.console.result.incremental;

import static com.google.common.truth.Truth.assertThat;
import static com.google.common.truth.extensions.proto.ProtoTruth.assertThat;
import static org.junit.Assert.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.google.common.collect.ImmutableList;
import com.google.common.truth.TruthJUnit;
import com.google.devtools.mobileharness.infra.ats.common.SessionHandlerHelper;
import com.google.devtools.mobileharness.infra.ats.console.result.proto.IncrementalSessionMetadata;
import com.google.devtools.mobileharness.infra.ats.console.result.proto.IncrementalSessionMetadata.PlannedModule;
import com.google.devtools.mobileharness.infra.ats.console.result.proto.ReportProto.Attribute;
import com.google.devtools.mobileharness.infra.ats.console.result.proto.ReportProto.Module;
import com.google.devtools.mobileharness.infra.ats.console.result.proto.ReportProto.Result;
import com.google.devtools.mobileharness.infra.ats.console.result.xml.XmlConstants;
import com.google.devtools.mobileharness.platform.android.xts.constant.XtsConstants;
import com.google.wireless.qa.mobileharness.shared.model.job.JobInfo;
import com.google.wireless.qa.mobileharness.shared.model.job.out.Properties;
import com.google.wireless.qa.mobileharness.shared.model.job.out.Timing;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.junit.runners.JUnit4;

@RunWith(JUnit4.class)
public final class IncrementalSessionMetadataUtilTest {

  @Rule public final TemporaryFolder tempFolder = new TemporaryFolder();

  @Test
  public void writeIfAbsent_roundTripAndDoesNotOverwriteExisting() throws Exception {
    Path resultDir = tempFolder.newFolder("session_result").toPath();
    Path metadataPath = IncrementalSessionMetadataUtil.sessionMetadataPath(resultDir);
    assertThat(metadataPath)
        .isEqualTo(
            resultDir
                .resolve(XtsConstants.INCREMENTAL_STORE_DIR_NAME)
                .resolve(XtsConstants.INCREMENTAL_SESSION_METADATA_FILE_NAME));

    IncrementalSessionMetadata initial =
        IncrementalSessionMetadata.newBuilder()
            .setCommandLineArgs("cts -m CtsFoo --shard-count 2")
            .setTestPlan("cts")
            .addExpectedTfJobNames(XtsConstants.STATIC_XTS_JOB_NAME)
            .addExpectedNonTfModules(
                PlannedModule.newBuilder().setAbi("arm64-v8a").setName("CtsMoblyMod").build())
            .setHasTfModule(true)
            .setHasNonTfModule(true)
            .addSubplanTfIncludeFilters("arm64-v8a CtsFoo")
            .addSubplanNonTfExcludeFilters("arm64-v8a CtsMoblyMod TestOne#testSkip")
            .build();

    IncrementalSessionMetadataUtil.writeIfAbsent(initial, metadataPath);

    assertThat(Files.isRegularFile(metadataPath)).isTrue();
    assertThat(Files.exists(metadataPath.resolveSibling("session_metadata.pb.tmp"))).isFalse();
    assertThat(IncrementalSessionMetadataUtil.readFromFile(metadataPath)).isEqualTo(initial);

    IncrementalSessionMetadata replacement =
        IncrementalSessionMetadata.newBuilder().setTestPlan("cts-on-gsi").build();
    IncrementalSessionMetadataUtil.writeIfAbsent(replacement, metadataPath);
    assertThat(IncrementalSessionMetadataUtil.readFromFile(metadataPath)).isEqualTo(initial);
  }

  @Test
  public void writeIfAbsent_readOnlyDir_throwsAndLeavesNoTmpFile() throws Exception {
    Path readOnlyDir = tempFolder.newFolder("readonly_dir").toPath();
    try {
      TruthJUnit.assume().that(readOnlyDir.toFile().setWritable(false)).isTrue();
      TruthJUnit.assume().that(Files.isWritable(readOnlyDir)).isFalse();
      Path target = readOnlyDir.resolve(XtsConstants.INCREMENTAL_SESSION_METADATA_FILE_NAME);
      assertThrows(
          IOException.class,
          () ->
              IncrementalSessionMetadataUtil.writeIfAbsent(
                  IncrementalSessionMetadata.getDefaultInstance(), target));
      assertThat(Files.exists(readOnlyDir.resolve("session_metadata.pb.tmp"))).isFalse();
    } finally {
      readOnlyDir.toFile().setWritable(true);
    }
  }

  @Test
  public void readFromFile_missingCorruptOrSymlink_throws() throws Exception {
    Path dir = tempFolder.newFolder("read_edge_cases").toPath();
    assertThrows(
        IOException.class,
        () -> IncrementalSessionMetadataUtil.readFromFile(dir.resolve("missing.pb")));

    Path corrupt = dir.resolve("corrupt.pb");
    Files.write(corrupt, new byte[] {(byte) 0xFF, (byte) 0xFF, 0x01});
    assertThrows(IOException.class, () -> IncrementalSessionMetadataUtil.readFromFile(corrupt));

    Path realFile = dir.resolve("real.pb");
    IncrementalSessionMetadataUtil.writeIfAbsent(
        IncrementalSessionMetadata.newBuilder().setTestPlan("cts").build(), realFile);
    Path symlink = dir.resolve("symlink.pb");
    Files.createSymbolicLink(symlink, realFile);
    assertThrows(IOException.class, () -> IncrementalSessionMetadataUtil.readFromFile(symlink));
  }

  @Test
  public void readFromStoreDirIfPresent_valid_returnsMetadata() throws Exception {
    Path validStore = tempFolder.newFolder("valid_store").toPath();
    IncrementalSessionMetadata metadata =
        IncrementalSessionMetadata.newBuilder().setTestPlan("cts").setHasTfModule(true).build();
    IncrementalSessionMetadataUtil.writeIfAbsent(
        metadata, validStore.resolve(XtsConstants.INCREMENTAL_SESSION_METADATA_FILE_NAME));

    assertThat(IncrementalSessionMetadataUtil.readFromStoreDirIfPresent(validStore))
        .hasValue(metadata);
  }

  @Test
  public void readFromStoreDirIfPresent_absent_returnsEmpty() throws Exception {
    Path missingStore = tempFolder.newFolder("missing_store").toPath();

    assertThat(IncrementalSessionMetadataUtil.readFromStoreDirIfPresent(missingStore)).isEmpty();
  }

  @Test
  public void readFromStoreDirIfPresent_corrupt_returnsEmpty() throws Exception {
    Path corruptStore = tempFolder.newFolder("corrupt_store").toPath();
    Files.write(
        corruptStore.resolve(XtsConstants.INCREMENTAL_SESSION_METADATA_FILE_NAME),
        new byte[] {(byte) 0xFF, (byte) 0xFF, 0x01});

    assertThat(IncrementalSessionMetadataUtil.readFromStoreDirIfPresent(corruptStore)).isEmpty();
  }

  @Test
  public void resolveExpectedTfJobNames_unnamedAndNamedAndDeduplicated() {
    JobInfo unnamedTfJob = mockJobWithProperties();
    JobInfo staticJob =
        mockJobWithProperties(XtsConstants.XTS_JOB_NAME, XtsConstants.STATIC_XTS_JOB_NAME);
    JobInfo mctsJob =
        mockJobWithProperties(XtsConstants.XTS_JOB_NAME, XtsConstants.DYNAMIC_MCTS_JOB_NAME);
    JobInfo secondStaticJob =
        mockJobWithProperties(XtsConstants.XTS_JOB_NAME, XtsConstants.STATIC_XTS_JOB_NAME);

    assertThat(
            IncrementalSessionMetadataUtil.resolveExpectedTfJobNames(
                ImmutableList.of(unnamedTfJob)))
        .containsExactly(XtsConstants.STATIC_XTS_JOB_NAME);
    assertThat(
            IncrementalSessionMetadataUtil.resolveExpectedTfJobNames(
                ImmutableList.of(staticJob, mctsJob, secondStaticJob)))
        .containsExactly(XtsConstants.STATIC_XTS_JOB_NAME, XtsConstants.DYNAMIC_MCTS_JOB_NAME)
        .inOrder();
    assertThat(IncrementalSessionMetadataUtil.resolveExpectedTfJobNames(ImmutableList.of()))
        .isEmpty();
  }

  @Test
  public void resolveExpectedNonTfModules_includesParamsOmitsEmptyAbiAndDeduplicates() {
    JobInfo abiParameterizedMoblyJob =
        mockJobWithProperties(
            SessionHandlerHelper.XTS_MODULE_NAME_PROP,
            "CtsMoblyMod",
            SessionHandlerHelper.XTS_MODULE_ABI_PROP,
            "arm64-v8a",
            SessionHandlerHelper.XTS_MODULE_PARAMETER_PROP,
            "instant");
    JobInfo duplicateAbiParameterizedMoblyJob =
        mockJobWithProperties(
            SessionHandlerHelper.XTS_MODULE_NAME_PROP,
            "CtsMoblyMod",
            SessionHandlerHelper.XTS_MODULE_ABI_PROP,
            "arm64-v8a",
            SessionHandlerHelper.XTS_MODULE_PARAMETER_PROP,
            "instant");
    JobInfo hostMoblyJob =
        mockJobWithProperties(
            SessionHandlerHelper.XTS_MODULE_NAME_PROP,
            "CtsHostMoblyMod",
            SessionHandlerHelper.XTS_MODULE_ABI_PROP,
            "");

    ImmutableList<PlannedModule> resolved =
        IncrementalSessionMetadataUtil.resolveExpectedNonTfModules(
            ImmutableList.of(
                abiParameterizedMoblyJob, hostMoblyJob, duplicateAbiParameterizedMoblyJob));

    assertThat(resolved)
        .containsExactly(
            PlannedModule.newBuilder().setAbi("arm64-v8a").setName("CtsMoblyMod[instant]").build(),
            PlannedModule.newBuilder().setName("CtsHostMoblyMod").build())
        .inOrder();
    assertThat(resolved.get(1).hasAbi()).isFalse();
  }

  @Test
  public void plannedModule_missingModuleName_throwsIllegalArgumentException() {
    JobInfo jobWithoutModuleName =
        mockJobWithProperties(SessionHandlerHelper.XTS_MODULE_PARAMETER_PROP, "instant");

    assertThrows(
        IllegalArgumentException.class,
        () -> IncrementalSessionMetadataUtil.plannedModule(jobWithoutModuleName));
  }

  @Test
  public void applyCommandLineArgs_replacesExistingAttributeAndPreservesOthers() {
    Result report =
        Result.newBuilder()
            .addAttribute(
                Attribute.newBuilder().setKey(XmlConstants.SUITE_PLAN_ATTR).setValue("cts"))
            .addAttribute(
                Attribute.newBuilder()
                    .setKey(XmlConstants.COMMAND_LINE_ARGS)
                    .setValue("old_command"))
            .build();
    IncrementalSessionMetadata metadata =
        IncrementalSessionMetadata.newBuilder().setCommandLineArgs("cts -m CtsFoo").build();

    Result updated = IncrementalSessionMetadataUtil.applyCommandLineArgs(report, metadata);

    assertThat(updated.getAttributeList())
        .containsExactly(
            Attribute.newBuilder().setKey(XmlConstants.SUITE_PLAN_ATTR).setValue("cts").build(),
            Attribute.newBuilder()
                .setKey(XmlConstants.COMMAND_LINE_ARGS)
                .setValue("cts -m CtsFoo")
                .build())
        .inOrder();
  }

  @Test
  public void applyCommandLineArgs_emptyCommandLineArgs_removesExistingAttribute() {
    Result report =
        Result.newBuilder()
            .addAttribute(
                Attribute.newBuilder().setKey(XmlConstants.SUITE_PLAN_ATTR).setValue("cts"))
            .addAttribute(
                Attribute.newBuilder()
                    .setKey(XmlConstants.COMMAND_LINE_ARGS)
                    .setValue("old_command"))
            .build();

    Result updated =
        IncrementalSessionMetadataUtil.applyCommandLineArgs(
            report, IncrementalSessionMetadata.getDefaultInstance());

    assertThat(updated.getAttributeList())
        .containsExactly(
            Attribute.newBuilder().setKey(XmlConstants.SUITE_PLAN_ATTR).setValue("cts").build());
  }

  @Test
  public void
      createUnexecutedNonTfModules_createsMissingWithOptionalAbiAndDeduplicatesByAbiAndName() {
    ImmutableList<Module> existingModules =
        ImmutableList.of(
            Module.newBuilder().setAbi("arm64-v8a").setName("MoblyExecuted").build(),
            Module.newBuilder().setAbi("armeabi-v7a").setName("MoblyMultiAbi").build());
    IncrementalSessionMetadata metadata =
        IncrementalSessionMetadata.newBuilder()
            .addExpectedNonTfModules(
                PlannedModule.newBuilder().setAbi("arm64-v8a").setName("MoblyExecuted"))
            .addExpectedNonTfModules(
                PlannedModule.newBuilder().setAbi("arm64-v8a").setName("MoblyMultiAbi"))
            .addExpectedNonTfModules(
                PlannedModule.newBuilder().setName("MoblyHostPending[instant]"))
            .build();

    ImmutableList<Module> unexecuted =
        IncrementalSessionMetadataUtil.createUnexecutedNonTfModules(existingModules, metadata);

    assertThat(unexecuted)
        .containsExactly(
            Module.newBuilder()
                .setName("MoblyMultiAbi")
                .setAbi("arm64-v8a")
                .setDone(false)
                .setIsNonTfModule(true)
                .setPassed(0)
                .setTotalTests(0)
                .build(),
            Module.newBuilder()
                .setName("MoblyHostPending[instant]")
                .setDone(false)
                .setIsNonTfModule(true)
                .setPassed(0)
                .setTotalTests(0)
                .build())
        .inOrder();
  }

  private static JobInfo mockJobWithProperties(String... keyValues) {
    JobInfo jobInfo = mock(JobInfo.class);
    Properties properties = new Properties(new Timing());
    for (int i = 0; i < keyValues.length; i += 2) {
      properties.add(keyValues[i], keyValues[i + 1]);
    }
    when(jobInfo.properties()).thenReturn(properties);
    return jobInfo;
  }
}
