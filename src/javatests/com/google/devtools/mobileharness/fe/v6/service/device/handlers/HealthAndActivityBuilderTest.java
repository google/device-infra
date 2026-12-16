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

package com.google.devtools.mobileharness.fe.v6.service.device.handlers;

import static com.google.common.truth.Truth.assertThat;
import static com.google.common.truth.Truth.assertWithMessage;
import static com.google.common.truth.extensions.proto.ProtoTruth.assertThat;
import static com.google.common.util.concurrent.Futures.immediateFailedFuture;
import static com.google.common.util.concurrent.Futures.immediateFuture;
import static com.google.common.util.concurrent.MoreExecutors.directExecutor;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.google.common.collect.ImmutableList;
import com.google.common.util.concurrent.ListenableFuture;
import com.google.common.util.concurrent.SettableFuture;
import com.google.devtools.mobileharness.api.model.proto.Device.DeviceCondition;
import com.google.devtools.mobileharness.api.model.proto.Device.DeviceDimension;
import com.google.devtools.mobileharness.api.model.proto.Device.DeviceFeature;
import com.google.devtools.mobileharness.api.model.proto.Device.DeviceLocator;
import com.google.devtools.mobileharness.api.model.proto.Device.DeviceStatus;
import com.google.devtools.mobileharness.api.model.proto.Device.HealthCategory;
import com.google.devtools.mobileharness.api.model.proto.Device.TempDimension;
import com.google.devtools.mobileharness.api.query.proto.LabQueryProto.DeviceInfo;
import com.google.devtools.mobileharness.fe.v6.service.device.provider.RunningTestInfoProvider;
import com.google.devtools.mobileharness.fe.v6.service.device.provider.RunningTestInfoProvider.RunningTestInfo;
import com.google.devtools.mobileharness.fe.v6.service.device.util.DeviceHealth;
import com.google.devtools.mobileharness.fe.v6.service.proto.device.HealthAndActivityInfo;
import com.google.devtools.mobileharness.fe.v6.service.proto.device.UiState;
import com.google.devtools.mobileharness.fe.v6.service.shared.ManualScheduledExecutor;
import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.JUnit4;
import org.mockito.Mock;
import org.mockito.junit.MockitoJUnit;
import org.mockito.junit.MockitoRule;

@RunWith(JUnit4.class)
public final class HealthAndActivityBuilderTest {

  @Rule public final MockitoRule mockito = MockitoJUnit.rule();

  @Mock private RunningTestInfoProvider runningTestInfoProvider;

  private ManualScheduledExecutor scheduledExecutor;
  private HealthAndActivityBuilder builder;

  @Before
  public void setUp() {
    when(runningTestInfoProvider.getRunningTest(anyString(), anyString()))
        .thenReturn(immediateFuture(Optional.empty()));
    scheduledExecutor = new ManualScheduledExecutor();
    builder = new HealthAndActivityBuilder(scheduledExecutor);
  }

  private record Case(DeviceInfo device, String title, UiState uiState) {}

  @Test
  public void title_isTheDeviceHealthTitleForEveryState() {
    ImmutableList<Case> cases =
        ImmutableList.of(
            new Case(
                quarantined(device(DeviceStatus.IDLE, "AndroidRealDevice")),
                "Quarantined",
                UiState.BLOCKED),
            new Case(
                device(DeviceStatus.IDLE, "AndroidRealDevice"),
                "In Service (Idle)",
                UiState.HEALTHY),
            new Case(
                device(DeviceStatus.BUSY, "AndroidRealDevice"), "In Service (Busy)", UiState.BUSY),
            new Case(
                device(DeviceStatus.DIRTY, "AndroidRealDevice"),
                "In Transition (Cleanup)",
                UiState.TRANSITIONING),
            new Case(
                device(DeviceStatus.BUSY, "FailedDevice"), "In Auto Recovery", UiState.RECOVERING),
            new Case(
                device(DeviceStatus.IDLE, "AndroidRealDevice").toBuilder()
                    .setHealthCategory(HealthCategory.HEALTH_CATEGORY_NEED_MANUAL_REPAIR)
                    .build(),
                "Needs Manual Repair",
                UiState.ERROR),
            new Case(
                device(DeviceStatus.IDLE, "AndroidRealDevice").toBuilder()
                    .setDeviceStatusValue(999)
                    .build(),
                "Unknown",
                UiState.UI_STATE_UNSPECIFIED));

    for (Case c : cases) {
      HealthAndActivityInfo info = builder.buildHealthAndActivityInfoWithoutRunningTest(c.device());

      assertWithMessage("device %s", c.device()).that(info.getTitle()).isEqualTo(c.title());
      assertWithMessage("device %s", c.device())
          .that(info.getTitle())
          .isEqualTo(DeviceHealth.of(c.device()).title());
      assertWithMessage("device %s", c.device()).that(info.getUiState()).isEqualTo(c.uiState());
    }
  }

  @Test
  public void deviceTypes_markAbnormalTypes() {
    HealthAndActivityInfo info =
        builder.buildHealthAndActivityInfoWithoutRunningTest(
            device(DeviceStatus.IDLE, "AndroidRealDevice", "DisconnectedDevice"));

    assertThat(info.getDeviceTypesList()).hasSize(2);
    assertThat(info.getDeviceTypes(0).getIsAbnormal()).isFalse();
    assertThat(info.getDeviceTypes(1).getIsAbnormal()).isTrue();
    assertThat(info.getTitle()).isEqualTo("Needs Manual Repair");
    assertThat(info.getDeviceStatus().getIsCritical()).isTrue();
  }

  @Test
  public void busyRecoveringDevice_reportsARecoveryTask() throws Exception {
    DeviceInfo recoveringDevice = device(DeviceStatus.BUSY, "FailedDevice");
    HealthAndActivityInfo base =
        builder.buildHealthAndActivityInfoWithoutRunningTest(recoveringDevice);

    boolean isRecovering = HealthAndActivityBuilder.isAutoRecovering(recoveringDevice);
    HealthAndActivityInfo info =
        builder
            .populateRunningTestAsync(
                base,
                "device-1",
                "lab-host-1",
                isRecovering,
                runningTestInfoProvider,
                directExecutor())
            .get();

    assertThat(isRecovering).isTrue();
    assertThat(info.getCurrentTask().getType()).isEqualTo("Recovery Task");
  }

  @Test
  public void busyHealthyDevice_reportsATest() throws Exception {
    DeviceInfo healthyDevice = device(DeviceStatus.BUSY, "AndroidRealDevice");
    HealthAndActivityInfo base =
        builder.buildHealthAndActivityInfoWithoutRunningTest(healthyDevice);

    boolean isRecovering = HealthAndActivityBuilder.isAutoRecovering(healthyDevice);
    HealthAndActivityInfo info =
        builder
            .populateRunningTestAsync(
                base,
                "device-1",
                "lab-host-1",
                isRecovering,
                runningTestInfoProvider,
                directExecutor())
            .get();

    assertThat(isRecovering).isFalse();
    assertThat(info.getCurrentTask().getType()).isEqualTo("Test");
  }

  @Test
  public void buildHealthAndActivityInfoWithoutRunningTest_busyDevices_skipsRunningTestLookup() {
    HealthAndActivityInfo busyHealthy =
        builder.buildHealthAndActivityInfoWithoutRunningTest(
            device(DeviceStatus.BUSY, "AndroidRealDevice"));
    HealthAndActivityInfo busyRecovering =
        builder.buildHealthAndActivityInfoWithoutRunningTest(
            device(DeviceStatus.BUSY, "FailedDevice"));

    assertThat(busyHealthy.getTitle()).isEqualTo("In Service (Busy)");
    assertThat(busyHealthy.getUiState()).isEqualTo(UiState.BUSY);
    assertThat(busyHealthy.getDeviceStatus().getStatus()).isEqualTo("BUSY");
    assertThat(busyHealthy.hasCurrentTask()).isFalse();

    assertThat(busyRecovering.getTitle()).isEqualTo("In Auto Recovery");
    assertThat(busyRecovering.getUiState()).isEqualTo(UiState.RECOVERING);
    assertThat(busyRecovering.getDeviceStatus().getStatus()).isEqualTo("BUSY");
    assertThat(busyRecovering.hasCurrentTask()).isFalse();

    verifyNoInteractions(runningTestInfoProvider);
  }

  @Test
  public void populateRunningTestAsync_idleDevice_returnsUnchangedWithoutLookup() throws Exception {
    HealthAndActivityInfo idle =
        builder.buildHealthAndActivityInfoWithoutRunningTest(
            device(DeviceStatus.IDLE, "AndroidRealDevice"));

    HealthAndActivityInfo result =
        builder
            .populateRunningTestAsync(
                idle,
                "device-1",
                "lab-host-1",
                /* isRecovering= */ false,
                runningTestInfoProvider,
                directExecutor())
            .get();

    assertThat(result).isEqualTo(idle);
    verifyNoInteractions(runningTestInfoProvider);
  }

  @Test
  public void populateRunningTestAsync_busyDevice_attachesTaskAndJobIds() throws Exception {
    HealthAndActivityInfo busyHealthy =
        builder.buildHealthAndActivityInfoWithoutRunningTest(
            device(DeviceStatus.BUSY, "AndroidRealDevice"));
    HealthAndActivityInfo busyRecovering =
        builder.buildHealthAndActivityInfoWithoutRunningTest(
            device(DeviceStatus.BUSY, "FailedDevice"));
    when(runningTestInfoProvider.getRunningTest("device-1", "lab-host-1"))
        .thenReturn(immediateFuture(Optional.of(new RunningTestInfo("test-1", "job-1"))));

    HealthAndActivityInfo healthyResult =
        builder
            .populateRunningTestAsync(
                busyHealthy,
                "device-1",
                "lab-host-1",
                /* isRecovering= */ false,
                runningTestInfoProvider,
                directExecutor())
            .get();
    HealthAndActivityInfo recoveringResult =
        builder
            .populateRunningTestAsync(
                busyRecovering,
                "device-1",
                "lab-host-1",
                /* isRecovering= */ true,
                runningTestInfoProvider,
                directExecutor())
            .get();

    assertThat(healthyResult.getCurrentTask().getType()).isEqualTo("Test");
    assertThat(healthyResult.getCurrentTask().getTaskId()).isEqualTo("test-1");
    assertThat(healthyResult.getCurrentTask().getJobId()).isEqualTo("job-1");
    assertThat(recoveringResult.getCurrentTask().getType()).isEqualTo("Recovery Task");
    assertThat(recoveringResult.getCurrentTask().getTaskId()).isEqualTo("test-1");
    assertThat(recoveringResult.getCurrentTask().getJobId()).isEqualTo("job-1");
  }

  @Test
  public void populateRunningTestAsync_busyDevice_looksUpTheRunningTestOnTheGivenHost()
      throws Exception {
    HealthAndActivityInfo busyHealthy =
        builder.buildHealthAndActivityInfoWithoutRunningTest(
            device(DeviceStatus.BUSY, "AndroidRealDevice"));
    when(runningTestInfoProvider.getRunningTest("device-1", "lab-host-2"))
        .thenReturn(immediateFuture(Optional.of(new RunningTestInfo("test-2", "job-2"))));

    HealthAndActivityInfo result =
        builder
            .populateRunningTestAsync(
                busyHealthy,
                "device-1",
                "lab-host-2",
                /* isRecovering= */ false,
                runningTestInfoProvider,
                directExecutor())
            .get();

    verify(runningTestInfoProvider).getRunningTest("device-1", "lab-host-2");
    assertThat(result.getCurrentTask().getTaskId()).isEqualTo("test-2");
    assertThat(result.getCurrentTask().getJobId()).isEqualTo("job-2");
  }

  @Test
  public void populateRunningTestAsync_asyncLookupFailure_returnsCurrentTaskWithoutIds()
      throws Exception {
    HealthAndActivityInfo busyHealthy =
        builder.buildHealthAndActivityInfoWithoutRunningTest(
            device(DeviceStatus.BUSY, "AndroidRealDevice"));
    when(runningTestInfoProvider.getRunningTest("device-1", "lab-host-1"))
        .thenReturn(immediateFailedFuture(new RuntimeException("async failure")));

    HealthAndActivityInfo result =
        builder
            .populateRunningTestAsync(
                busyHealthy,
                "device-1",
                "lab-host-1",
                /* isRecovering= */ false,
                runningTestInfoProvider,
                directExecutor())
            .get();

    assertThat(result.getCurrentTask().getType()).isEqualTo("Test");
    assertThat(result.getCurrentTask().getTaskId()).isEmpty();
    assertThat(result.getCurrentTask().getJobId()).isEmpty();
  }

  @Test
  public void populateRunningTestAsync_syncLookupException_returnsCurrentTaskWithoutIds()
      throws Exception {
    HealthAndActivityInfo busyHealthy =
        builder.buildHealthAndActivityInfoWithoutRunningTest(
            device(DeviceStatus.BUSY, "AndroidRealDevice"));
    when(runningTestInfoProvider.getRunningTest("device-1", "lab-host-1"))
        .thenThrow(new IllegalStateException("sync failure"));

    HealthAndActivityInfo result =
        builder
            .populateRunningTestAsync(
                busyHealthy,
                "device-1",
                "lab-host-1",
                /* isRecovering= */ false,
                runningTestInfoProvider,
                directExecutor())
            .get();

    assertThat(result.getCurrentTask().getType()).isEqualTo("Test");
    assertThat(result.getCurrentTask().getTaskId()).isEmpty();
    assertThat(result.getCurrentTask().getJobId()).isEmpty();
  }

  @Test
  public void populateRunningTestAsync_lookupTimesOut_returnsCurrentTaskWithoutIdsAndCancelsLookup()
      throws Exception {
    HealthAndActivityInfo busyHealthy =
        builder.buildHealthAndActivityInfoWithoutRunningTest(
            device(DeviceStatus.BUSY, "AndroidRealDevice"));
    SettableFuture<Optional<RunningTestInfo>> pendingLookup = SettableFuture.create();
    when(runningTestInfoProvider.getRunningTest("device-1", "lab-host-1"))
        .thenReturn(pendingLookup);
    AtomicInteger continuationRuns = new AtomicInteger();
    Executor continuationExecutor =
        command -> {
          continuationRuns.incrementAndGet();
          command.run();
        };

    ListenableFuture<HealthAndActivityInfo> resultFuture =
        builder.populateRunningTestAsync(
            busyHealthy,
            "device-1",
            "lab-host-1",
            /* isRecovering= */ false,
            runningTestInfoProvider,
            continuationExecutor);

    assertThat(resultFuture.isDone()).isFalse();
    assertThat(scheduledExecutor.scheduledDelays()).containsExactly(Duration.ofSeconds(5));

    scheduledExecutor.fireMatching(Duration.ofSeconds(5));
    HealthAndActivityInfo result = resultFuture.get();

    assertThat(pendingLookup.isCancelled()).isTrue();
    assertThat(continuationRuns.get()).isGreaterThan(0);
    assertThat(result.getCurrentTask().getType()).isEqualTo("Test");
    assertThat(result.getCurrentTask().getTaskId()).isEmpty();
    assertThat(result.getCurrentTask().getJobId()).isEmpty();
  }

  private static DeviceInfo device(DeviceStatus status, String... types) {
    DeviceFeature.Builder feature = DeviceFeature.newBuilder();
    for (String type : types) {
      feature.addType(type);
    }
    return DeviceInfo.newBuilder()
        .setDeviceLocator(DeviceLocator.newBuilder().setId("device-1"))
        .setDeviceStatus(status)
        .setDeviceFeature(feature)
        .build();
  }

  private static DeviceInfo quarantined(DeviceInfo deviceInfo) {
    return deviceInfo.toBuilder()
        .setDeviceCondition(
            DeviceCondition.newBuilder()
                .addTempDimension(
                    TempDimension.newBuilder()
                        .setDimension(
                            DeviceDimension.newBuilder().setName("quarantined").setValue("true"))))
        .build();
  }
}
