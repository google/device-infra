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

import static java.nio.charset.StandardCharsets.UTF_8;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.devtools.mobileharness.infra.ats.console.tradefed.proto.BuildInformation.BuildInfo;
import com.google.devtools.mobileharness.infra.ats.console.tradefed.proto.ConfigurationDescription.Metadata;
import com.google.devtools.mobileharness.infra.ats.console.tradefed.proto.InvocationContext.Context;
import com.google.devtools.mobileharness.infra.ats.console.tradefed.proto.TestRecordProto.TestRecord;
import com.google.devtools.mobileharness.infra.ats.console.tradefed.proto.TestRecordProto.TestStatus;
import com.google.devtools.mobileharness.platform.android.xts.constant.XtsConstants;
import com.google.errorprone.annotations.CanIgnoreReturnValue;
import com.google.protobuf.Any;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/** Shared fixture helpers for {@link ResultListerHelperTest} and {@link ResultListerTest}. */
final class ResultListerTestUtil {

  static final String TEST_FINGERPRINT =
      "google/husky/husky:16/BP2A.250605.031/12999999:user/release-keys";

  static void writeXml(
      Path xmlPath, int pass, int failed, int warning, int modulesDone, int modulesTotal)
      throws IOException {
    writeXml(
        xmlPath,
        /* suitePlan= */ "cts",
        /* devices= */ "dev1",
        /* buildId= */ "BP1A.001",
        /* buildProduct= */ "husky",
        pass,
        failed,
        warning,
        modulesDone,
        modulesTotal);
  }

  static void writeXml(
      Path xmlPath,
      String suitePlan,
      String devices,
      String buildId,
      String buildProduct,
      int pass,
      int failed,
      int warning,
      int modulesDone,
      int modulesTotal)
      throws IOException {
    String xml =
        String.format(
            "<?xml version='1.0' encoding='UTF-8' standalone='no' ?>\n"
                + "<Result suite_plan=\"%s\" devices=\"%s\">\n"
                + "  <Build build_id=\"%s\" build_product=\"%s\""
                + " build_fingerprint=\"%s\" />\n"
                + "  <Summary pass=\"%d\" failed=\"%d\" warning=\"%d\""
                + " modules_done=\"%d\" modules_total=\"%d\" />\n"
                + "</Result>\n",
            suitePlan,
            devices,
            buildId,
            buildProduct,
            TEST_FINGERPRINT,
            pass,
            failed,
            warning,
            modulesDone,
            modulesTotal);
    Files.writeString(xmlPath, xml, UTF_8);
  }

  @CanIgnoreReturnValue
  static Path writeCleanlyClosedStore(
      Path sessionDir, boolean includeFingerprint, String... plannedEntries) throws IOException {
    Path storeDir = Files.createDirectory(sessionDir.resolve("incremental"));
    writeInvocationPb(storeDir, includeFingerprint, plannedEntries);
    writeCleanCompletePb(storeDir);
    return storeDir;
  }

  static void writeInvocationPb(Path storeDir, boolean includeFingerprint, String... plannedEntries)
      throws IOException {
    Metadata.Builder planned = Metadata.newBuilder().setKey(XtsConstants.PLANNED_MODULES_ATTR);
    for (String entry : plannedEntries) {
      planned.addValue(entry);
    }
    ImmutableMap<String, String> buildAttrs =
        includeFingerprint
            ? ImmutableMap.of("cts:build_fingerprint", TEST_FINGERPRINT)
            : ImmutableMap.of();
    writeInvocationPb(storeDir, buildAttrs, ImmutableList.of(planned.build()));
  }

  static void writeInvocationPb(
      Path storeDir, Map<String, String> defaultDeviceBuildAttrs, List<Metadata> metadataEntries)
      throws IOException {
    Context.Builder ctxBuilder = Context.newBuilder().setTestTag("cts");
    if (!defaultDeviceBuildAttrs.isEmpty()) {
      ctxBuilder.putNameBuildInfo(
          "DEFAULT_DEVICE",
          BuildInfo.newBuilder().putAllAttributes(defaultDeviceBuildAttrs).build());
    }
    ctxBuilder.addAllMetadata(metadataEntries);
    writeDelimitedRecord(
        storeDir.resolve(XtsConstants.INCREMENTAL_INVOCATION_FILE_NAME),
        TestRecord.newBuilder()
            .setTestRecordId("inv-test")
            .setDescription(Any.pack(ctxBuilder.build()))
            .build());
  }

  static void writeCleanCompletePb(Path storeDir) throws IOException {
    writeDelimitedRecord(
        storeDir.resolve(XtsConstants.INCREMENTAL_COMPLETE_FILE_NAME),
        TestRecord.newBuilder()
            .setTestRecordId("inv-test")
            .setStatus(TestStatus.PASS)
            .setDescription(Any.pack(Context.newBuilder().setTestTag("cts").build()))
            .build());
  }

  static void writeDelimitedRecord(Path targetFile, TestRecord record) throws IOException {
    try (OutputStream out = Files.newOutputStream(targetFile)) {
      record.writeDelimitedTo(out);
    }
  }

  private ResultListerTestUtil() {}
}
