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

import com.google.devtools.mobileharness.infra.ats.console.result.proto.IncrementalSessionMetadata;
import com.google.devtools.mobileharness.infra.ats.tradefed.proto.BuildInformation;
import com.google.devtools.mobileharness.infra.ats.tradefed.proto.ConfigurationDescription.Metadata;
import com.google.devtools.mobileharness.infra.ats.tradefed.proto.InvocationContext.Context;
import com.google.devtools.mobileharness.infra.ats.tradefed.proto.TestRecordProto.ChildReference;
import com.google.devtools.mobileharness.infra.ats.tradefed.proto.TestRecordProto.TestRecord;
import com.google.devtools.mobileharness.infra.ats.tradefed.proto.TestRecordProto.TestStatus;
import com.google.devtools.mobileharness.platform.android.xts.constant.XtsConstants;
import com.google.protobuf.Any;
import com.google.protobuf.Timestamp;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import javax.annotation.Nullable;

/** Test-only helpers for writing incremental store protos to disk. */
public final class IncrementalStoreTestHelper {

  private IncrementalStoreTestHelper() {}

  public static void writeSessionMetadata(Path storeDir, IncrementalSessionMetadata metadata)
      throws IOException {
    IncrementalSessionMetadataUtil.writeIfAbsent(
        metadata, storeDir.resolve(XtsConstants.INCREMENTAL_SESSION_METADATA_FILE_NAME));
  }

  public static void writeInvocationPb(
      Path jobStoreDir, @Nullable String buildFingerprint, String... plannedEntries)
      throws IOException {
    Files.createDirectories(jobStoreDir);
    Metadata.Builder planned = Metadata.newBuilder().setKey(XtsConstants.PLANNED_MODULES_ATTR);
    for (String entry : plannedEntries) {
      planned.addValue(entry);
    }
    BuildInformation.BuildInfo.Builder buildInfo =
        BuildInformation.BuildInfo.newBuilder()
            .putAttributes("SUITE_NAME", "CTS")
            .putAttributes("SUITE_PLAN", "cts");
    if (buildFingerprint != null) {
      buildInfo.putAttributes("cts:build_fingerprint", buildFingerprint);
    }
    Context invCtx =
        Context.newBuilder()
            .setTestTag("cts")
            .putNameBuildInfo("DEFAULT_DEVICE", buildInfo.build())
            .addMetadata(planned)
            .build();
    writeDelimitedRecord(
        jobStoreDir.resolve(XtsConstants.INCREMENTAL_INVOCATION_FILE_NAME),
        TestRecord.newBuilder()
            .setTestRecordId("inv-test")
            .setStartTime(Timestamp.newBuilder().setSeconds(100L))
            .setDescription(Any.pack(invCtx))
            .build());
  }

  public static void writeModuleRecord(
      Path jobStoreDir, String abi, String moduleName, Map<String, TestStatus> testStatuses)
      throws IOException {
    Files.createDirectories(jobStoreDir);
    String moduleId = abi + " " + moduleName;
    Context modCtx =
        Context.newBuilder()
            .setTestTag("cts")
            .addMetadata(Metadata.newBuilder().setKey("module-id").addValue(moduleId))
            .addMetadata(Metadata.newBuilder().setKey("module-name").addValue(moduleName))
            .addMetadata(Metadata.newBuilder().setKey("module-abi").addValue(abi))
            .addMetadata(
                Metadata.newBuilder().setKey(XtsConstants.MODULE_UNITS_RUN_ATTR).addValue("1"))
            .build();
    boolean hasFail = testStatuses.containsValue(TestStatus.FAIL);
    TestStatus aggregateStatus = hasFail ? TestStatus.FAIL : TestStatus.PASS;
    TestRecord.Builder runRecord =
        TestRecord.newBuilder()
            .setTestRecordId(moduleId)
            .setParentTestRecordId(moduleId)
            .setNumExpectedChildren(testStatuses.size())
            .setStatus(aggregateStatus)
            .setStartTime(Timestamp.newBuilder().setSeconds(101L))
            .setEndTime(Timestamp.newBuilder().setSeconds(102L));
    for (Map.Entry<String, TestStatus> entry : testStatuses.entrySet()) {
      runRecord.addChildren(
          ChildReference.newBuilder()
              .setInlineTestRecord(
                  TestRecord.newBuilder()
                      .setTestRecordId(entry.getKey())
                      .setStatus(entry.getValue())));
    }
    TestRecord moduleRecord =
        TestRecord.newBuilder()
            .setTestRecordId(moduleId)
            .setStatus(aggregateStatus)
            .setDescription(Any.pack(modCtx))
            .addChildren(ChildReference.newBuilder().setInlineTestRecord(runRecord.build()))
            .build();
    writeDelimitedRecord(jobStoreDir.resolve(abi + "_" + moduleName + "_0.pb"), moduleRecord);
  }

  private static void writeDelimitedRecord(Path targetFile, TestRecord record) throws IOException {
    try (OutputStream out = Files.newOutputStream(targetFile)) {
      record.writeDelimitedTo(out);
    }
  }
}
