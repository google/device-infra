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

package com.google.devtools.mobileharness.infra.ats.server;

import static com.google.common.truth.Truth.assertThat;
import static com.google.devtools.mobileharness.shared.util.time.TimeUtils.toProtoDuration;
import static java.nio.charset.StandardCharsets.UTF_8;
import static java.util.concurrent.TimeUnit.SECONDS;
import static org.junit.Assert.assertThrows;

import com.google.common.collect.ImmutableMap;
import com.google.devtools.mobileharness.infra.ats.server.AtsServerModule.Config;
import com.google.devtools.mobileharness.infra.ats.server.controller.settings.DefaultFileCleanerSettings;
import com.google.devtools.mobileharness.infra.ats.server.proto.AtsSettingsServiceGrpc;
import com.google.devtools.mobileharness.infra.ats.server.proto.CreateDeviceActionRequest;
import com.google.devtools.mobileharness.infra.ats.server.proto.CreateTestRequest;
import com.google.devtools.mobileharness.infra.ats.server.proto.DeleteDeviceActionRequest;
import com.google.devtools.mobileharness.infra.ats.server.proto.DeleteDeviceActionResponse;
import com.google.devtools.mobileharness.infra.ats.server.proto.DeleteTestRequest;
import com.google.devtools.mobileharness.infra.ats.server.proto.DeleteTestResponse;
import com.google.devtools.mobileharness.infra.ats.server.proto.DeviceAction;
import com.google.devtools.mobileharness.infra.ats.server.proto.FileCleanerConfig;
import com.google.devtools.mobileharness.infra.ats.server.proto.FileCleanerCriterion;
import com.google.devtools.mobileharness.infra.ats.server.proto.FileCleanerCriterion.LastModifiedTimeCriterion;
import com.google.devtools.mobileharness.infra.ats.server.proto.FileCleanerOperation;
import com.google.devtools.mobileharness.infra.ats.server.proto.FileCleanerOperation.DeleteOperation;
import com.google.devtools.mobileharness.infra.ats.server.proto.FileCleanerPolicy;
import com.google.devtools.mobileharness.infra.ats.server.proto.FileCleanerPolicy.Target;
import com.google.devtools.mobileharness.infra.ats.server.proto.FileCleanerSettings;
import com.google.devtools.mobileharness.infra.ats.server.proto.GetDeviceActionRequest;
import com.google.devtools.mobileharness.infra.ats.server.proto.GetFileCleanerSettingsRequest;
import com.google.devtools.mobileharness.infra.ats.server.proto.GetNodeConfigRequest;
import com.google.devtools.mobileharness.infra.ats.server.proto.GetTestRequest;
import com.google.devtools.mobileharness.infra.ats.server.proto.ListDeviceActionsRequest;
import com.google.devtools.mobileharness.infra.ats.server.proto.ListTestsRequest;
import com.google.devtools.mobileharness.infra.ats.server.proto.NodeConfig;
import com.google.devtools.mobileharness.infra.ats.server.proto.ResetFileCleanerSettingsRequest;
import com.google.devtools.mobileharness.infra.ats.server.proto.TestDefinition;
import com.google.devtools.mobileharness.infra.ats.server.proto.TestResourceDef;
import com.google.devtools.mobileharness.infra.ats.server.proto.TestResourceType;
import com.google.devtools.mobileharness.infra.ats.server.proto.TestRunParameters;
import com.google.devtools.mobileharness.infra.ats.server.proto.TradefedConfigObject;
import com.google.devtools.mobileharness.infra.ats.server.proto.TradefedOptionValues;
import com.google.devtools.mobileharness.infra.ats.server.proto.UpdateDeviceActionRequest;
import com.google.devtools.mobileharness.infra.ats.server.proto.UpdateFileCleanerSettingsRequest;
import com.google.devtools.mobileharness.infra.ats.server.proto.UpdateNodeConfigRequest;
import com.google.devtools.mobileharness.infra.ats.server.proto.UpdateTestRequest;
import com.google.devtools.mobileharness.infra.ats.server.storage.Annotations.AtsDatabaseConnections;
import com.google.devtools.mobileharness.infra.ats.server.storage.AtsSettingsStore;
import com.google.devtools.mobileharness.shared.util.database.DatabaseConnections;
import com.google.inject.Guice;
import com.google.inject.Injector;
import com.google.inject.Key;
import com.google.inject.ProvisionException;
import com.google.inject.Stage;
import io.grpc.CallOptions;
import io.grpc.ClientCall;
import io.grpc.ClientCall.Listener;
import io.grpc.ManagedChannel;
import io.grpc.ManagedChannelBuilder;
import io.grpc.Metadata;
import io.grpc.MethodDescriptor;
import io.grpc.MethodDescriptor.Marshaller;
import io.grpc.MethodDescriptor.MethodType;
import io.grpc.Status;
import io.grpc.Status.Code;
import io.grpc.StatusRuntimeException;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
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
        ManagedChannelBuilder.forAddress(
                InetAddress.getLoopbackAddress().getHostAddress(), server.getPublicPort())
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

  @Test
  public void atsServer_servesGrpcReflectionV1() throws Exception {
    Marshaller<byte[]> rawMarshaller =
        new Marshaller<>() {
          @Override
          public InputStream stream(byte[] value) {
            return new ByteArrayInputStream(value);
          }

          @Override
          public byte[] parse(InputStream stream) {
            try {
              return stream.readAllBytes();
            } catch (IOException e) {
              throw new IllegalStateException(e);
            }
          }
        };
    MethodDescriptor<byte[], byte[]> reflectionMethod =
        MethodDescriptor.<byte[], byte[]>newBuilder()
            .setType(MethodType.BIDI_STREAMING)
            .setFullMethodName("grpc.reflection.v1.ServerReflection/ServerReflectionInfo")
            .setRequestMarshaller(rawMarshaller)
            .setResponseMarshaller(rawMarshaller)
            .build();
    CompletableFuture<byte[]> response = new CompletableFuture<>();
    CompletableFuture<Status> status = new CompletableFuture<>();
    ClientCall<byte[], byte[]> call = channel.newCall(reflectionMethod, CallOptions.DEFAULT);
    call.start(
        new Listener<>() {
          @Override
          public void onMessage(byte[] message) {
            response.complete(message);
          }

          @Override
          public void onClose(Status closeStatus, Metadata trailers) {
            status.complete(closeStatus);
          }
        },
        new Metadata());
    call.request(2);
    // ServerReflectionRequest { list_services = "" } (field 7, length-delimited, empty string).
    call.sendMessage(new byte[] {0x3a, 0x00});
    call.halfClose();

    assertThat(status.get(5, SECONDS).isOk()).isTrue();
    assertThat(new String(response.get(5, SECONDS), UTF_8))
        .contains(AtsSettingsServiceGrpc.SERVICE_NAME);
  }

  @Test
  public void atsServerModule_stageProductionInMemory_doesNotBindOrInitializeDatabase() {
    Injector injector =
        Guice.createInjector(
            Stage.PRODUCTION,
            new AtsServerModule(new Config(/* useInMemoryStore= */ true, "", ImmutableMap.of())));

    assertThat(injector.getInstance(AtsSettingsStore.class)).isNotNull();
    assertThat(injector.getExistingBinding(Key.get(DatabaseConnections.class))).isNull();
    assertThat(
            injector.getExistingBinding(
                Key.get(DatabaseConnections.class, AtsDatabaseConnections.class)))
        .isNull();
  }

  @Test
  public void atsServerModule_jdbcMode_usesQualifiedBindingAndFailsOnInvalidUrl() {
    Injector injector =
        Guice.createInjector(
            new AtsServerModule(
                new Config(
                    /* useInMemoryStore= */ false, "jdbc:invalid://test", ImmutableMap.of())));

    assertThat(injector.getExistingBinding(Key.get(DatabaseConnections.class))).isNull();
    assertThat(
            injector.getExistingBinding(
                Key.get(DatabaseConnections.class, AtsDatabaseConnections.class)))
        .isNotNull();
    ProvisionException e =
        assertThrows(ProvisionException.class, () -> injector.getInstance(AtsSettingsStore.class));
    assertThat(e).hasCauseThat().isInstanceOf(IllegalStateException.class);
    assertThat(e)
        .hasCauseThat()
        .hasMessageThat()
        .contains("Failed initializing ATS MySQL connection pool");
  }

  @Test
  public void config_rejectsNullFields() {
    ImmutableMap<String, String> emptyProps = ImmutableMap.of();
    assertThrows(
        NullPointerException.class,
        () -> new Config(/* useInMemoryStore= */ true, /* jdbcUrl= */ null, emptyProps));
    assertThrows(
        NullPointerException.class,
        () -> new Config(/* useInMemoryStore= */ true, "", /* jdbcProperties= */ null));
  }

  @Test
  public void atsServer_lifecycleGuardsDoubleStartAndIsIdempotentOnClose() throws Exception {
    try (AtsServer lifecycleServer =
        AtsServer.create(new Config(/* useInMemoryStore= */ true, "", ImmutableMap.of()))) {
      assertThat(lifecycleServer.getPublicPort()).isEqualTo(-1);

      lifecycleServer.start(/* publicPort= */ 0);
      assertThat(lifecycleServer.getPublicPort()).isGreaterThan(0);
      assertThrows(IllegalStateException.class, () -> lifecycleServer.start(/* publicPort= */ 0));

      lifecycleServer.close();
      lifecycleServer.close();
      assertThat(lifecycleServer.getPublicPort()).isEqualTo(-1);
      assertThrows(IllegalStateException.class, () -> lifecycleServer.start(/* publicPort= */ 0));
    }
  }

  @Test
  public void atsServer_closeBeforeStart_isNoOpAndPreventsStart() {
    AtsServer lifecycleServer =
        AtsServer.create(new Config(/* useInMemoryStore= */ true, "", ImmutableMap.of()));
    lifecycleServer.close();
    lifecycleServer.close();
    assertThat(lifecycleServer.getPublicPort()).isEqualTo(-1);
    assertThrows(IllegalStateException.class, () -> lifecycleServer.start(/* publicPort= */ 0));
  }

  @Test
  public void atsServer_servesTestDefinitionCrudOverGrpc() {
    TestDefinition created =
        settingsStub.createTest(
            CreateTestRequest.newBuilder()
                .setTest(
                    TestDefinition.newBuilder()
                        .setId("cts")
                        .setName("CTS")
                        .setCommand("cts-suite")
                        .setDefaultTestRunParameters(
                            TestRunParameters.newBuilder()
                                .setInvocationTimeout(toProtoDuration(Duration.ofHours(2))))
                        .addTestResourceDefs(
                            TestResourceDef.newBuilder()
                                .setName("android-cts.zip")
                                .setTestResourceType(TestResourceType.TEST_PACKAGE)
                                .setPassword("archive-secret")))
                .build());
    assertThat(created.getId()).isEqualTo("cts");
    assertThat(created.getTestResourceDefs(0).getPassword()).isEqualTo("archive-secret");

    GetTestRequest getCtsRequest = GetTestRequest.newBuilder().setTestId("cts").build();
    assertThat(settingsStub.getTest(getCtsRequest)).isEqualTo(created);
    assertThat(settingsStub.listTests(ListTestsRequest.getDefaultInstance()).getTestsList())
        .containsExactly(created);

    TestDefinition updated =
        settingsStub.updateTest(
            UpdateTestRequest.newBuilder()
                .setTestId("cts")
                .setTest(created.toBuilder().setName("CTS v2"))
                .build());
    assertThat(updated.getName()).isEqualTo("CTS v2");
    assertThat(updated.getTestResourceDefs(0).getPassword()).isEqualTo("archive-secret");

    assertThat(settingsStub.deleteTest(DeleteTestRequest.newBuilder().setTestId("cts").build()))
        .isEqualTo(DeleteTestResponse.getDefaultInstance());
    StatusRuntimeException notFound =
        assertThrows(StatusRuntimeException.class, () -> settingsStub.getTest(getCtsRequest));
    assertThat(notFound.getStatus().getCode()).isEqualTo(Code.NOT_FOUND);
  }

  @Test
  public void atsServer_servesDeviceActionCrudOverGrpc() {
    DeviceAction created =
        settingsStub.createDeviceAction(
            CreateDeviceActionRequest.newBuilder()
                .setDeviceAction(
                    DeviceAction.newBuilder()
                        .setId("flash")
                        .setName("Flash Device")
                        .addTradefedTargetPreparers(
                            TradefedConfigObject.newBuilder()
                                .setClassName("com.android.tradefed.targetprep.DeviceFlashPreparer")
                                .putOptionValues(
                                    "wipe",
                                    TradefedOptionValues.newBuilder().addValues("true").build()))
                        .addTestResourceDefs(
                            TestResourceDef.newBuilder()
                                .setName("device-img.zip")
                                .setTestResourceType(TestResourceType.DEVICE_IMAGE)
                                .setPassword("flash-secret")))
                .build());
    assertThat(created.getId()).isEqualTo("flash");
    assertThat(created.getTestResourceDefs(0).getPassword()).isEqualTo("flash-secret");

    GetDeviceActionRequest getRequest =
        GetDeviceActionRequest.newBuilder().setDeviceActionId("flash").build();
    assertThat(settingsStub.getDeviceAction(getRequest)).isEqualTo(created);
    assertThat(
            settingsStub
                .listDeviceActions(ListDeviceActionsRequest.getDefaultInstance())
                .getDeviceActionsList())
        .containsExactly(created);

    DeviceAction updated =
        settingsStub.updateDeviceAction(
            UpdateDeviceActionRequest.newBuilder()
                .setDeviceActionId("flash")
                .setDeviceAction(created.toBuilder().setName("Flash Device v2"))
                .build());
    assertThat(updated.getName()).isEqualTo("Flash Device v2");
    assertThat(updated.getTestResourceDefs(0).getPassword()).isEqualTo("flash-secret");

    assertThat(
            settingsStub.deleteDeviceAction(
                DeleteDeviceActionRequest.newBuilder().setDeviceActionId("flash").build()))
        .isEqualTo(DeleteDeviceActionResponse.getDefaultInstance());
    StatusRuntimeException notFound =
        assertThrows(StatusRuntimeException.class, () -> settingsStub.getDeviceAction(getRequest));
    assertThat(notFound.getStatus().getCode()).isEqualTo(Code.NOT_FOUND);
  }

  @Test
  public void atsServer_servesNodeConfigGetAndUpdateOverGrpc() {
    assertThat(settingsStub.getNodeConfig(GetNodeConfigRequest.getDefaultInstance()))
        .isEqualTo(NodeConfig.getDefaultInstance());

    NodeConfig config =
        NodeConfig.newBuilder()
            .putEnvVars("WIFI_SSID", "lab-wifi")
            .putTestResourceDefaultDownloadUrls("cts.zip", "file:///cts.zip")
            .build();
    NodeConfig updated =
        settingsStub.updateNodeConfig(
            UpdateNodeConfigRequest.newBuilder().setNodeConfig(config).build());
    assertThat(updated).isEqualTo(config);
    assertThat(settingsStub.getNodeConfig(GetNodeConfigRequest.getDefaultInstance()))
        .isEqualTo(config);
  }
}
