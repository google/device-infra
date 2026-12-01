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

package com.google.devtools.mobileharness.infra.ats.server.backend;

import static com.google.common.truth.Truth.assertThat;
import static com.google.devtools.mobileharness.shared.util.time.TimeUtils.toProtoDuration;

import com.google.common.collect.ImmutableMap;
import com.google.devtools.mobileharness.infra.ats.server.backend.AtsBackendModule.Config;
import com.google.devtools.mobileharness.infra.ats.server.backend.proto.AtsSettingsServiceGrpc;
import com.google.devtools.mobileharness.infra.ats.server.backend.proto.FileCleanerConfig;
import com.google.devtools.mobileharness.infra.ats.server.backend.proto.FileCleanerCriterion;
import com.google.devtools.mobileharness.infra.ats.server.backend.proto.FileCleanerCriterion.LastModifiedTimeCriterion;
import com.google.devtools.mobileharness.infra.ats.server.backend.proto.FileCleanerOperation;
import com.google.devtools.mobileharness.infra.ats.server.backend.proto.FileCleanerOperation.DeleteOperation;
import com.google.devtools.mobileharness.infra.ats.server.backend.proto.FileCleanerPolicy;
import com.google.devtools.mobileharness.infra.ats.server.backend.proto.FileCleanerPolicy.Target;
import com.google.devtools.mobileharness.infra.ats.server.backend.proto.FileCleanerSettings;
import com.google.devtools.mobileharness.infra.ats.server.backend.proto.GetFileCleanerSettingsRequest;
import com.google.devtools.mobileharness.infra.ats.server.backend.proto.ResetFileCleanerSettingsRequest;
import com.google.devtools.mobileharness.infra.ats.server.backend.proto.UpdateFileCleanerSettingsRequest;
import com.google.devtools.mobileharness.infra.ats.server.backend.settings.DefaultFileCleanerSettings;
import io.grpc.ManagedChannel;
import io.grpc.ManagedChannelBuilder;
import java.time.Duration;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.JUnit4;

@RunWith(JUnit4.class)
public final class AtsServerIntegrationTest {

  private AtsServer server;
  private ManagedChannel channel;
  private AtsSettingsServiceGrpc.AtsSettingsServiceBlockingStub settingsStub;

  @Before
  public void setUp() throws Exception {
    server = AtsServer.create(new Config(/* useInMemoryStore= */ true, "", ImmutableMap.of()));
    server.start(/* publicPort= */ 0);
    channel =
        ManagedChannelBuilder.forAddress("127.0.0.1", server.getPublicPort())
            .usePlaintext()
            .build();
    settingsStub = AtsSettingsServiceGrpc.newBlockingStub(channel);
  }

  @After
  public void tearDown() {
    if (channel != null) {
      channel.shutdownNow();
    }
    if (server != null) {
      server.close();
    }
  }

  @Test
  public void atsServer_servesFileCleanerSettingsCrudOverGrpc() {
    assertThat(server.getPublicPort()).isGreaterThan(0);
    assertThat(
            settingsStub.getFileCleanerSettings(GetFileCleanerSettingsRequest.getDefaultInstance()))
        .isEqualTo(DefaultFileCleanerSettings.getDefault());

    FileCleanerSettings custom =
        FileCleanerSettings.newBuilder()
            .addPolicies(
                FileCleanerPolicy.newBuilder()
                    .setName("CleanTmp")
                    .setTarget(Target.FILE)
                    .setOperation(
                        FileCleanerOperation.newBuilder()
                            .setDeleteOperation(DeleteOperation.getDefaultInstance()))
                    .addCriteria(
                        FileCleanerCriterion.newBuilder()
                            .setLastModifiedTime(
                                LastModifiedTimeCriterion.newBuilder()
                                    .setTtl(toProtoDuration(Duration.ofHours(6))))))
            .addConfigs(
                FileCleanerConfig.newBuilder()
                    .setName("TmpCfg")
                    .addDirectories("/data/tmp")
                    .addPolicyNames("CleanTmp"))
            .build();
    assertThat(
            settingsStub.updateFileCleanerSettings(
                UpdateFileCleanerSettingsRequest.newBuilder().setSettings(custom).build()))
        .isEqualTo(custom);
    assertThat(
            settingsStub.getFileCleanerSettings(GetFileCleanerSettingsRequest.getDefaultInstance()))
        .isEqualTo(custom);
    assertThat(
            settingsStub.resetFileCleanerSettings(
                ResetFileCleanerSettingsRequest.getDefaultInstance()))
        .isEqualTo(DefaultFileCleanerSettings.getDefault());
  }
}
