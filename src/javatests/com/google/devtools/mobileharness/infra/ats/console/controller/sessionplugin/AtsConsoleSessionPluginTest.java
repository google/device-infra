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

package com.google.devtools.mobileharness.infra.ats.console.controller.sessionplugin;

import static com.google.common.truth.Truth.assertThat;
import static org.junit.Assert.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableListMultimap;
import com.google.common.collect.ImmutableMap;
import com.google.devtools.mobileharness.api.model.error.BasicErrorId;
import com.google.devtools.mobileharness.api.model.error.MobileHarnessException;
import com.google.devtools.mobileharness.infra.ats.common.SessionRequestHandlerUtil;
import com.google.devtools.mobileharness.infra.ats.common.jobcreator.XtsJobCreator;
import com.google.devtools.mobileharness.infra.ats.common.proto.SessionRequestInfo;
import com.google.devtools.mobileharness.infra.ats.common.proto.XtsCommonProto.ShardingMode;
import com.google.devtools.mobileharness.infra.ats.console.controller.proto.SessionPluginProto.AtsSessionCancellation;
import com.google.devtools.mobileharness.infra.ats.console.controller.proto.SessionPluginProto.AtsSessionPluginConfig;
import com.google.devtools.mobileharness.infra.ats.console.controller.proto.SessionPluginProto.AtsSessionPluginNotification;
import com.google.devtools.mobileharness.infra.ats.console.controller.proto.SessionPluginProto.RunCommand;
import com.google.devtools.mobileharness.infra.client.api.controller.allocation.reserver.DeviceReserver;
import com.google.devtools.mobileharness.infra.client.longrunningservice.constant.SessionProperties;
import com.google.devtools.mobileharness.infra.client.longrunningservice.model.SessionEndedEvent;
import com.google.devtools.mobileharness.infra.client.longrunningservice.model.SessionInfo;
import com.google.devtools.mobileharness.infra.client.longrunningservice.model.SessionNotificationEvent;
import com.google.devtools.mobileharness.infra.client.longrunningservice.model.SessionStartedEvent;
import com.google.devtools.mobileharness.infra.client.longrunningservice.model.SessionStartingEvent;
import com.google.devtools.mobileharness.infra.client.longrunningservice.proto.SessionProto.SessionNotification;
import com.google.devtools.mobileharness.infra.client.longrunningservice.proto.SessionProto.SessionPluginExecutionConfig;
import com.google.devtools.mobileharness.infra.client.longrunningservice.util.SessionDeviceCache;
import com.google.devtools.mobileharness.platform.android.xts.constant.XtsConstants;
import com.google.devtools.mobileharness.platform.android.xts.message.proto.TestMessageProto.XtsTradefedRunCancellation;
import com.google.devtools.mobileharness.platform.android.xts.runtime.XtsTradefedRuntimeInfoFileUtil;
import com.google.devtools.mobileharness.shared.util.file.local.LocalFileUtil;
import com.google.inject.Guice;
import com.google.inject.testing.fieldbinder.Bind;
import com.google.inject.testing.fieldbinder.BoundFieldModule;
import com.google.protobuf.Any;
import com.google.protobuf.TextFormat;
import com.google.wireless.qa.mobileharness.client.api.event.JobEndEvent;
import com.google.wireless.qa.mobileharness.shared.api.device.Device;
import com.google.wireless.qa.mobileharness.shared.comm.message.TestMessageUtil;
import com.google.wireless.qa.mobileharness.shared.controller.event.LocalTestStartingEvent;
import com.google.wireless.qa.mobileharness.shared.model.allocation.Allocation;
import com.google.wireless.qa.mobileharness.shared.model.job.JobInfo;
import com.google.wireless.qa.mobileharness.shared.model.job.JobLocator;
import com.google.wireless.qa.mobileharness.shared.model.job.TestInfo;
import com.google.wireless.qa.mobileharness.shared.model.job.TestInfos;
import com.google.wireless.qa.mobileharness.shared.model.job.TestLocator;
import com.google.wireless.qa.mobileharness.shared.model.job.in.SubDeviceSpecs;
import com.google.wireless.qa.mobileharness.shared.model.job.out.Properties;
import com.google.wireless.qa.mobileharness.shared.model.job.out.Timing;
import com.google.wireless.qa.mobileharness.shared.model.lab.DeviceLocator;
import com.google.wireless.qa.mobileharness.shared.model.lab.LabLocator;
import java.util.Optional;
import javax.inject.Inject;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.JUnit4;
import org.mockito.Mock;
import org.mockito.junit.MockitoJUnit;
import org.mockito.junit.MockitoRule;

@RunWith(JUnit4.class)
public final class AtsConsoleSessionPluginTest {

  @Rule public MockitoRule mockito = MockitoJUnit.rule();

  @Bind @Mock private SessionInfo sessionInfo;
  @Bind @Mock private DumpEnvVarCommandHandler dumpEnvVarCommandHandler;
  @Bind @Mock private DumpStackTraceCommandHandler dumpStackCommandHandler;
  @Bind @Mock private DumpUptimeCommandHandler dumpUptimeCommandHandler;
  @Bind @Mock private ListDevicesCommandHandler listDevicesCommandHandler;
  @Bind @Mock private ListModulesCommandHandler listModulesCommandHandler;
  @Bind @Mock private RunCommandHandler runCommandHandler;
  @Bind @Mock private XtsJobCreator xtsJobCreator;
  @Bind @Mock private TestMessageUtil testMessageUtil;
  @Bind @Mock private XtsTradefedRuntimeInfoFileUtil xtsTradefedRuntimeInfoFileUtil;
  @Bind @Mock private LocalFileUtil localFileUtil;
  @Bind @Mock private SessionDeviceCache sessionDeviceCache;
  @Bind @Mock private DeviceReserver deviceReserver;

  @Inject private AtsConsoleSessionPlugin atsConsoleSessionPlugin;

  @Before
  public void setUp() throws Exception {
    AtsConsoleSessionPlugin.nextRunCommandId.set(1);
    when(runCommandHandler.getSessionRequestInfo())
        .thenReturn(SessionRequestInfo.getDefaultInstance());
    when(xtsJobCreator.createXtsSetupJob(any())).thenReturn(Optional.empty());
    when(xtsJobCreator.createXtsTearDownJob(any())).thenReturn(Optional.empty());
    when(xtsJobCreator.createXtsTradefedTestJob(any(), any(), anyBoolean()))
        .thenReturn(ImmutableList.of());
    when(xtsJobCreator.createXtsNonTradefedJobs(any())).thenReturn(ImmutableList.of());
    Guice.createInjector(BoundFieldModule.of(this)).injectMembers(this);
  }

  /**
   * Builds a realistic setup-job {@link TestInfos} with a single test that reports the device has
   * preloaded Mainline modules, so dynamic MCTS jobs are kept (not dropped).
   */
  private static TestInfos setupTestsWithPreloadedModules() {
    Properties properties = new Properties(new Timing());
    properties.add(
        XtsConstants.XTS_DYNAMIC_DOWNLOAD_HAS_PRELOADED_MAINLINE_MODULES_PROPERTY_KEY, "true");
    TestInfo testInfo = mock(TestInfo.class);
    when(testInfo.properties()).thenReturn(properties);
    TestInfos testInfos = mock(TestInfos.class);
    when(testInfos.getAll()).thenReturn(ImmutableListMultimap.of("setup_test_id", testInfo));
    return testInfos;
  }

  @Test
  public void onSessionStarting() throws Exception {
    RunCommand runCommand = RunCommand.getDefaultInstance();
    when(sessionInfo.getSessionPluginExecutionConfig())
        .thenReturn(
            SessionPluginExecutionConfig.newBuilder()
                .setConfig(
                    Any.pack(AtsSessionPluginConfig.newBuilder().setRunCommand(runCommand).build()))
                .build());
    atsConsoleSessionPlugin.onSessionStarting(new SessionStartingEvent(sessionInfo));

    verify(sessionInfo).putSessionProperty(SessionProperties.PROPERTY_KEY_COMMAND_ID, "1");
  }

  @Test
  public void onSessionStarted_tradefedJobCreated_addsTradefedJobToSession() throws Exception {
    RunCommand runCommand = RunCommand.getDefaultInstance();
    when(sessionInfo.getSessionPluginExecutionConfig())
        .thenReturn(
            SessionPluginExecutionConfig.newBuilder()
                .setConfig(
                    Any.pack(AtsSessionPluginConfig.newBuilder().setRunCommand(runCommand).build()))
                .build());
    atsConsoleSessionPlugin.onSessionStarting(new SessionStartingEvent(sessionInfo));

    JobInfo tfJob = mock(JobInfo.class);
    when(tfJob.locator()).thenReturn(new JobLocator("tf_job_id", "tf_job_name"));
    when(xtsJobCreator.createXtsTradefedTestJob(any(), any(), anyBoolean()))
        .thenReturn(ImmutableList.of(tfJob));
    when(xtsJobCreator.createXtsNonTradefedJobs(any())).thenReturn(ImmutableList.of());

    atsConsoleSessionPlugin.onSessionStarted(new SessionStartedEvent(sessionInfo));

    verify(sessionInfo).addJob(tfJob);
  }

  @Test
  public void onSessionStarted_noTradefedJobCreated_fallsBackToAddNonTradefedJob()
      throws Exception {
    RunCommand runCommand = RunCommand.getDefaultInstance();
    when(sessionInfo.getSessionPluginExecutionConfig())
        .thenReturn(
            SessionPluginExecutionConfig.newBuilder()
                .setConfig(
                    Any.pack(AtsSessionPluginConfig.newBuilder().setRunCommand(runCommand).build()))
                .build());
    atsConsoleSessionPlugin.onSessionStarting(new SessionStartingEvent(sessionInfo));

    JobInfo nonTfJob = mock(JobInfo.class);
    when(nonTfJob.locator()).thenReturn(new JobLocator("non_tf_job_id", "non_tf_job_name"));
    Properties properties = new Properties(new Timing());
    when(nonTfJob.properties()).thenReturn(properties);
    when(xtsJobCreator.createXtsTradefedTestJob(any(), any(), anyBoolean()))
        .thenReturn(ImmutableList.of());
    when(xtsJobCreator.createXtsNonTradefedJobs(any())).thenReturn(ImmutableList.of(nonTfJob));

    atsConsoleSessionPlugin.onSessionStarted(new SessionStartedEvent(sessionInfo));

    verify(sessionInfo).addJob(nonTfJob);
  }

  @Test
  public void onJobEnd_callsRunCommandHandler() throws Exception {
    JobInfo jobInfo = mock(JobInfo.class);
    when(jobInfo.locator()).thenReturn(new JobLocator("job_id", "job_name"));
    when(jobInfo.properties()).thenReturn(new Properties(new Timing()));

    JobEndEvent event = new JobEndEvent(jobInfo, /* jobError= */ null);

    atsConsoleSessionPlugin.onJobEnd(event);

    verify(runCommandHandler).handleNonTradefedJobEnd(jobInfo);
  }

  @Test
  public void onSessionNotification_cancellationWithSignal_forwardDirectSignal() throws Exception {
    TestInfo testInfo = mock(TestInfo.class);
    TestLocator locator = mock(TestLocator.class);
    when(testInfo.locator()).thenReturn(locator);
    when(locator.getId()).thenReturn("test_id");
    JobInfo jobInfo = mock(JobInfo.class);
    Properties properties = new Properties(new Timing());
    when(jobInfo.properties()).thenReturn(properties);
    when(testInfo.jobInfo()).thenReturn(jobInfo);

    LocalTestStartingEvent startingEvent = mock(LocalTestStartingEvent.class);
    Allocation allocation = mock(Allocation.class);
    when(startingEvent.getTest()).thenReturn(testInfo);
    when(startingEvent.getAllocation()).thenReturn(allocation);
    when(allocation.getAllDeviceLocators()).thenReturn(ImmutableList.of());
    when(startingEvent.getLocalDevices()).thenReturn(ImmutableMap.of());

    atsConsoleSessionPlugin.onTestStarting(startingEvent);

    AtsSessionPluginNotification notification =
        AtsSessionPluginNotification.newBuilder()
            .setSessionCancellation(
                AtsSessionCancellation.newBuilder()
                    .setReason("Manually stopped.")
                    .setSignal(3) // SIGQUIT
                    .build())
            .build();

    SessionNotificationEvent notificationEvent =
        new SessionNotificationEvent(
            sessionInfo,
            SessionNotification.newBuilder().setNotification(Any.pack(notification)).build(),
            TextFormat.printer());

    atsConsoleSessionPlugin.onSessionNotification(notificationEvent);

    verify(testMessageUtil)
        .sendProtoMessageToTest(
            testInfo,
            XtsTradefedRunCancellation.newBuilder()
                .setKillTradefedSignal(3)
                .setCancelReason("Manually stopped.")
                .build());
  }

  @Test
  public void onSessionNotification_cancellationAggressive_sendsSigterm() throws Exception {
    TestInfo testInfo = mock(TestInfo.class);
    TestLocator locator = mock(TestLocator.class);
    when(testInfo.locator()).thenReturn(locator);
    when(locator.getId()).thenReturn("test_id");
    JobInfo jobInfo = mock(JobInfo.class);
    Properties properties = new Properties(new Timing());
    when(jobInfo.properties()).thenReturn(properties);
    when(testInfo.jobInfo()).thenReturn(jobInfo);

    LocalTestStartingEvent startingEvent = mock(LocalTestStartingEvent.class);
    Allocation allocation = mock(Allocation.class);
    when(startingEvent.getTest()).thenReturn(testInfo);
    when(startingEvent.getAllocation()).thenReturn(allocation);
    when(allocation.getAllDeviceLocators()).thenReturn(ImmutableList.of());
    when(startingEvent.getLocalDevices()).thenReturn(ImmutableMap.of());

    atsConsoleSessionPlugin.onTestStarting(startingEvent);

    AtsSessionPluginNotification notification =
        AtsSessionPluginNotification.newBuilder()
            .setSessionCancellation(
                AtsSessionCancellation.newBuilder()
                    .setReason("Aggressive stop.")
                    .setAggressive(true)
                    .build())
            .build();

    SessionNotificationEvent notificationEvent =
        new SessionNotificationEvent(
            sessionInfo,
            SessionNotification.newBuilder().setNotification(Any.pack(notification)).build(),
            TextFormat.printer());

    atsConsoleSessionPlugin.onSessionNotification(notificationEvent);

    verify(testMessageUtil)
        .sendProtoMessageToTest(
            testInfo,
            XtsTradefedRunCancellation.newBuilder()
                .setKillTradefedSignal(15) // SIGTERM
                .setCancelReason("Aggressive stop.")
                .build());
  }

  @Test
  public void onSessionNotification_cancellationWithoutSignal_fallbackToAggressive()
      throws Exception {
    TestInfo testInfo = mock(TestInfo.class);
    TestLocator locator = mock(TestLocator.class);
    when(testInfo.locator()).thenReturn(locator);
    when(locator.getId()).thenReturn("test_id");
    JobInfo jobInfo = mock(JobInfo.class);
    Properties properties = new Properties(new Timing());
    when(jobInfo.properties()).thenReturn(properties);
    when(testInfo.jobInfo()).thenReturn(jobInfo);

    LocalTestStartingEvent startingEvent = mock(LocalTestStartingEvent.class);
    Allocation allocation = mock(Allocation.class);
    when(startingEvent.getTest()).thenReturn(testInfo);
    when(startingEvent.getAllocation()).thenReturn(allocation);
    when(allocation.getAllDeviceLocators()).thenReturn(ImmutableList.of());
    when(startingEvent.getLocalDevices()).thenReturn(ImmutableMap.of());

    atsConsoleSessionPlugin.onTestStarting(startingEvent);

    AtsSessionPluginNotification notification =
        AtsSessionPluginNotification.newBuilder()
            .setSessionCancellation(
                AtsSessionCancellation.newBuilder()
                    .setReason("Standard stopped.")
                    .setAggressive(false)
                    .build())
            .build();

    SessionNotificationEvent notificationEvent =
        new SessionNotificationEvent(
            sessionInfo,
            SessionNotification.newBuilder().setNotification(Any.pack(notification)).build(),
            TextFormat.printer());

    atsConsoleSessionPlugin.onSessionNotification(notificationEvent);

    verify(testMessageUtil)
        .sendProtoMessageToTest(
            testInfo,
            XtsTradefedRunCancellation.newBuilder()
                .setKillTradefedSignal(20) // SIGTSTP
                .setCancelReason("Standard stopped.")
                .build());
  }

  @Test
  public void onSessionNotification_multipleCancellations_sendMultipleMessages() throws Exception {
    TestInfo testInfo = mock(TestInfo.class);
    TestLocator locator = mock(TestLocator.class);
    when(testInfo.locator()).thenReturn(locator);
    when(locator.getId()).thenReturn("test_id");
    JobInfo jobInfo = mock(JobInfo.class);
    Properties properties = new Properties(new Timing());
    when(jobInfo.properties()).thenReturn(properties);
    when(testInfo.jobInfo()).thenReturn(jobInfo);

    LocalTestStartingEvent startingEvent = mock(LocalTestStartingEvent.class);
    Allocation allocation = mock(Allocation.class);
    when(startingEvent.getTest()).thenReturn(testInfo);
    when(startingEvent.getAllocation()).thenReturn(allocation);
    when(allocation.getAllDeviceLocators()).thenReturn(ImmutableList.of());
    when(startingEvent.getLocalDevices()).thenReturn(ImmutableMap.of());

    atsConsoleSessionPlugin.onTestStarting(startingEvent);

    // First cancellation
    AtsSessionPluginNotification notification1 =
        AtsSessionPluginNotification.newBuilder()
            .setSessionCancellation(
                AtsSessionCancellation.newBuilder().setReason("Reason 1").setSignal(3).build())
            .build();
    SessionNotificationEvent event1 =
        new SessionNotificationEvent(
            sessionInfo,
            SessionNotification.newBuilder().setNotification(Any.pack(notification1)).build(),
            TextFormat.printer());
    atsConsoleSessionPlugin.onSessionNotification(event1);

    // Second cancellation
    AtsSessionPluginNotification notification2 =
        AtsSessionPluginNotification.newBuilder()
            .setSessionCancellation(
                AtsSessionCancellation.newBuilder().setReason("Reason 2").setSignal(9).build())
            .build();
    SessionNotificationEvent event2 =
        new SessionNotificationEvent(
            sessionInfo,
            SessionNotification.newBuilder().setNotification(Any.pack(notification2)).build(),
            TextFormat.printer());
    atsConsoleSessionPlugin.onSessionNotification(event2);

    verify(testMessageUtil)
        .sendProtoMessageToTest(
            testInfo,
            XtsTradefedRunCancellation.newBuilder()
                .setKillTradefedSignal(3)
                .setCancelReason("Reason 1")
                .build());
    verify(testMessageUtil)
        .sendProtoMessageToTest(
            testInfo,
            XtsTradefedRunCancellation.newBuilder()
                .setKillTradefedSignal(9)
                .setCancelReason("Reason 2")
                .build());
  }

  @Test
  public void onSessionStarted_setupJobPresent_scheduledFirstAndMainJobsDeferred()
      throws Exception {
    RunCommand runCommand = RunCommand.getDefaultInstance();
    when(sessionInfo.getSessionPluginExecutionConfig())
        .thenReturn(
            SessionPluginExecutionConfig.newBuilder()
                .setConfig(
                    Any.pack(AtsSessionPluginConfig.newBuilder().setRunCommand(runCommand).build()))
                .build());
    atsConsoleSessionPlugin.onSessionStarting(new SessionStartingEvent(sessionInfo));

    JobInfo setupJob = mock(JobInfo.class);
    when(setupJob.locator())
        .thenReturn(new JobLocator("setup_job_id", XtsConstants.SETUP_JOB_NAME));
    when(setupJob.properties()).thenReturn(new Properties(new Timing()));

    JobInfo tfJob = mock(JobInfo.class);
    when(tfJob.locator()).thenReturn(new JobLocator("tf_job_id", "tf_job"));
    when(tfJob.properties()).thenReturn(new Properties(new Timing()));

    when(xtsJobCreator.createXtsTradefedTestJob(any(), any(), anyBoolean()))
        .thenReturn(ImmutableList.of(tfJob));
    when(xtsJobCreator.createXtsNonTradefedJobs(any())).thenReturn(ImmutableList.of());
    when(xtsJobCreator.createXtsSetupJob(any())).thenReturn(Optional.of(setupJob));

    atsConsoleSessionPlugin.onSessionStarted(new SessionStartedEvent(sessionInfo));

    verify(sessionInfo).addJob(setupJob);
    verify(sessionInfo, never()).addJob(tfJob);
  }

  @Test
  public void onJobEnd_setupJobEnds_schedulesDeferredTradefedJobs() throws Exception {
    RunCommand runCommand = RunCommand.getDefaultInstance();
    when(sessionInfo.getSessionPluginExecutionConfig())
        .thenReturn(
            SessionPluginExecutionConfig.newBuilder()
                .setConfig(
                    Any.pack(AtsSessionPluginConfig.newBuilder().setRunCommand(runCommand).build()))
                .build());
    atsConsoleSessionPlugin.onSessionStarting(new SessionStartingEvent(sessionInfo));

    JobInfo setupJob = mock(JobInfo.class);
    when(setupJob.locator())
        .thenReturn(new JobLocator("setup_job_id", XtsConstants.SETUP_JOB_NAME));
    Properties setupProperties = new Properties(new Timing());
    when(setupJob.properties()).thenReturn(setupProperties);
    TestInfos setupTests = setupTestsWithPreloadedModules();
    when(setupJob.tests()).thenReturn(setupTests);

    JobInfo tfJob = mock(JobInfo.class);
    when(tfJob.locator()).thenReturn(new JobLocator("tf_job_id", "tf_job"));
    when(tfJob.properties()).thenReturn(new Properties(new Timing()));

    when(xtsJobCreator.createXtsTradefedTestJob(any(), any(), anyBoolean()))
        .thenReturn(ImmutableList.of(tfJob));
    when(xtsJobCreator.createXtsNonTradefedJobs(any())).thenReturn(ImmutableList.of());
    when(xtsJobCreator.createXtsSetupJob(any())).thenReturn(Optional.of(setupJob));

    atsConsoleSessionPlugin.onSessionStarted(new SessionStartedEvent(sessionInfo));

    verify(sessionInfo).addJob(setupJob);
    verify(sessionInfo, never()).addJob(tfJob);

    atsConsoleSessionPlugin.onJobEnd(new JobEndEvent(setupJob, /* jobError= */ null));

    verify(sessionInfo).addJob(tfJob);
  }

  @Test
  public void onJobEnd_setupJobEnds_noTradefedJobs_schedulesRemainingNonTradefedJobs()
      throws Exception {
    RunCommand runCommand = RunCommand.getDefaultInstance();
    when(sessionInfo.getSessionPluginExecutionConfig())
        .thenReturn(
            SessionPluginExecutionConfig.newBuilder()
                .setConfig(
                    Any.pack(AtsSessionPluginConfig.newBuilder().setRunCommand(runCommand).build()))
                .build());
    atsConsoleSessionPlugin.onSessionStarting(new SessionStartingEvent(sessionInfo));

    JobInfo setupJob = mock(JobInfo.class);
    when(setupJob.locator())
        .thenReturn(new JobLocator("setup_job_id", XtsConstants.SETUP_JOB_NAME));
    Properties setupProperties = new Properties(new Timing());
    when(setupJob.properties()).thenReturn(setupProperties);
    TestInfos setupTests = setupTestsWithPreloadedModules();
    when(setupJob.tests()).thenReturn(setupTests);

    JobInfo nonTfJob = mock(JobInfo.class);
    when(nonTfJob.locator()).thenReturn(new JobLocator("nontf_job_id", "nontf_job"));
    when(nonTfJob.properties()).thenReturn(new Properties(new Timing()));

    when(xtsJobCreator.createXtsTradefedTestJob(any(), any(), anyBoolean()))
        .thenReturn(ImmutableList.of());
    when(xtsJobCreator.createXtsNonTradefedJobs(any())).thenReturn(ImmutableList.of(nonTfJob));
    when(xtsJobCreator.createXtsSetupJob(any())).thenReturn(Optional.of(setupJob));

    atsConsoleSessionPlugin.onSessionStarted(new SessionStartedEvent(sessionInfo));

    verify(sessionInfo).addJob(setupJob);
    verify(sessionInfo, never()).addJob(nonTfJob);

    atsConsoleSessionPlugin.onJobEnd(new JobEndEvent(setupJob, /* jobError= */ null));

    verify(sessionInfo).addJob(nonTfJob);
  }

  @Test
  public void onSessionStarted_noSetupJobPresent_schedulesMainJobsImmediately() throws Exception {
    RunCommand runCommand = RunCommand.getDefaultInstance();
    when(sessionInfo.getSessionPluginExecutionConfig())
        .thenReturn(
            SessionPluginExecutionConfig.newBuilder()
                .setConfig(
                    Any.pack(AtsSessionPluginConfig.newBuilder().setRunCommand(runCommand).build()))
                .build());
    atsConsoleSessionPlugin.onSessionStarting(new SessionStartingEvent(sessionInfo));

    JobInfo tfJob = mock(JobInfo.class);
    when(tfJob.locator()).thenReturn(new JobLocator("tf_job_id", "tf_job"));
    when(tfJob.properties()).thenReturn(new Properties(new Timing()));
    JobInfo nonTfJob = mock(JobInfo.class);
    when(nonTfJob.locator()).thenReturn(new JobLocator("nontf_job_id", "nontf_job"));
    when(nonTfJob.properties()).thenReturn(new Properties(new Timing()));

    when(xtsJobCreator.createXtsTradefedTestJob(any(), any(), anyBoolean()))
        .thenReturn(ImmutableList.of(tfJob));
    when(xtsJobCreator.createXtsNonTradefedJobs(any())).thenReturn(ImmutableList.of(nonTfJob));
    when(xtsJobCreator.createXtsSetupJob(any())).thenReturn(Optional.empty());

    atsConsoleSessionPlugin.onSessionStarted(new SessionStartedEvent(sessionInfo));

    verify(sessionInfo).addJob(tfJob);
    verify(sessionInfo, never()).addJob(nonTfJob);
  }

  @Test
  public void onJobEnd_allMainJobsCompleted_schedulesTeardownJob() throws Exception {
    RunCommand runCommand = RunCommand.getDefaultInstance();
    when(sessionInfo.getSessionPluginExecutionConfig())
        .thenReturn(
            SessionPluginExecutionConfig.newBuilder()
                .setConfig(
                    Any.pack(AtsSessionPluginConfig.newBuilder().setRunCommand(runCommand).build()))
                .build());
    atsConsoleSessionPlugin.onSessionStarting(new SessionStartingEvent(sessionInfo));

    Properties setupTestProperties = new Properties(new Timing());
    setupTestProperties.add("phase_skippable_decorator_state::device1::decorator1::key1", "val1");
    TestInfo setupTest = mock(TestInfo.class);
    when(setupTest.properties()).thenReturn(setupTestProperties);
    TestInfos setupTests = mock(TestInfos.class);
    when(setupTests.getAll()).thenReturn(ImmutableListMultimap.of("test_id", setupTest));
    JobInfo setupJob = mock(JobInfo.class);
    when(setupJob.locator())
        .thenReturn(new JobLocator("setup_job_id", XtsConstants.SETUP_JOB_NAME));
    when(setupJob.properties()).thenReturn(new Properties(new Timing()));
    when(setupJob.tests()).thenReturn(setupTests);

    JobInfo tfJob = mock(JobInfo.class);
    when(tfJob.locator()).thenReturn(new JobLocator("tf_job_id", "tf_job"));
    when(tfJob.properties()).thenReturn(new Properties(new Timing()));

    JobInfo nonTfJob = mock(JobInfo.class);
    when(nonTfJob.locator()).thenReturn(new JobLocator("nontf_job_id", "nontf_job"));
    when(nonTfJob.properties()).thenReturn(new Properties(new Timing()));

    Properties teardownTestProperties = new Properties(new Timing());
    TestInfo teardownTest = mock(TestInfo.class);
    when(teardownTest.properties()).thenReturn(teardownTestProperties);
    TestInfos teardownTests = mock(TestInfos.class);
    when(teardownTests.getAll()).thenReturn(ImmutableListMultimap.of("test_id", teardownTest));
    JobInfo teardownJob = mock(JobInfo.class);
    when(teardownJob.locator())
        .thenReturn(new JobLocator("teardown_job_id", XtsConstants.TEARDOWN_JOB_NAME));
    when(teardownJob.properties()).thenReturn(new Properties(new Timing()));
    when(teardownJob.tests()).thenReturn(teardownTests);

    when(xtsJobCreator.createXtsTradefedTestJob(any(), any(), anyBoolean()))
        .thenReturn(ImmutableList.of(tfJob));
    when(xtsJobCreator.createXtsNonTradefedJobs(any())).thenReturn(ImmutableList.of(nonTfJob));
    when(xtsJobCreator.createXtsSetupJob(any())).thenReturn(Optional.of(setupJob));
    when(xtsJobCreator.createXtsTearDownJob(any())).thenReturn(Optional.of(teardownJob));

    atsConsoleSessionPlugin.onSessionStarted(new SessionStartedEvent(sessionInfo));

    verify(sessionInfo).addJob(setupJob);
    verify(sessionInfo, never()).addJob(tfJob);
    verify(sessionInfo, never()).addJob(nonTfJob);
    verify(sessionInfo, never()).addJob(teardownJob);

    // Setup job ends -> TF job scheduled
    atsConsoleSessionPlugin.onJobEnd(new JobEndEvent(setupJob, /* jobError= */ null));
    verify(sessionInfo).addJob(tfJob);
    verify(sessionInfo, never()).addJob(nonTfJob);
    verify(sessionInfo, never()).addJob(teardownJob);

    // TF job ends -> Non-TF main job scheduled
    atsConsoleSessionPlugin.onJobEnd(new JobEndEvent(tfJob, /* jobError= */ null));
    verify(sessionInfo).addJob(nonTfJob);
    verify(sessionInfo, never()).addJob(teardownJob);

    // Non-TF job ends -> Teardown job scheduled
    atsConsoleSessionPlugin.onJobEnd(new JobEndEvent(nonTfJob, /* jobError= */ null));
    verify(sessionInfo).addJob(teardownJob);
    assertThat(
            teardownTestProperties.get(
                "phase_skippable_decorator_state::device1::decorator1::key1"))
        .isEqualTo("val1");
  }

  @Test
  public void onJobEnd_multipleMainTradefedJobsCompleted_schedulesTeardownJob() throws Exception {
    RunCommand runCommand = RunCommand.getDefaultInstance();
    when(sessionInfo.getSessionPluginExecutionConfig())
        .thenReturn(
            SessionPluginExecutionConfig.newBuilder()
                .setConfig(
                    Any.pack(AtsSessionPluginConfig.newBuilder().setRunCommand(runCommand).build()))
                .build());
    atsConsoleSessionPlugin.onSessionStarting(new SessionStartingEvent(sessionInfo));

    JobInfo setupJob = mock(JobInfo.class);
    when(setupJob.locator())
        .thenReturn(new JobLocator("setup_job_id", XtsConstants.SETUP_JOB_NAME));
    when(setupJob.properties()).thenReturn(new Properties(new Timing()));
    TestInfos setupTests = setupTestsWithPreloadedModules();
    when(setupJob.tests()).thenReturn(setupTests);

    JobInfo tfJob1 = mock(JobInfo.class);
    when(tfJob1.locator())
        .thenReturn(new JobLocator("tf_job_1", XtsConstants.STATIC_XTS_JOB_NAME + "_1"));
    when(tfJob1.properties()).thenReturn(new Properties(new Timing()));

    JobInfo tfJob2 = mock(JobInfo.class);
    when(tfJob2.locator())
        .thenReturn(new JobLocator("tf_job_2", XtsConstants.STATIC_XTS_JOB_NAME + "_2"));
    when(tfJob2.properties()).thenReturn(new Properties(new Timing()));

    JobInfo teardownJob = mock(JobInfo.class);
    when(teardownJob.locator())
        .thenReturn(new JobLocator("teardown_job_id", XtsConstants.TEARDOWN_JOB_NAME));
    when(teardownJob.properties()).thenReturn(new Properties(new Timing()));
    TestInfos teardownTests = mock(TestInfos.class);
    when(teardownTests.getAll()).thenReturn(ImmutableListMultimap.of());
    when(teardownJob.tests()).thenReturn(teardownTests);

    when(xtsJobCreator.createXtsTradefedTestJob(any(), any(), anyBoolean()))
        .thenReturn(ImmutableList.of(tfJob1, tfJob2));
    when(xtsJobCreator.createXtsNonTradefedJobs(any())).thenReturn(ImmutableList.of());
    when(xtsJobCreator.createXtsSetupJob(any())).thenReturn(Optional.of(setupJob));
    when(xtsJobCreator.createXtsTearDownJob(any())).thenReturn(Optional.of(teardownJob));
    when(runCommandHandler.getSessionRequestInfo())
        .thenReturn(SessionRequestInfo.newBuilder().setShardingMode(ShardingMode.MODULE).build());

    atsConsoleSessionPlugin.onSessionStarted(new SessionStartedEvent(sessionInfo));

    // Setup job ends -> TF jobs scheduled
    atsConsoleSessionPlugin.onJobEnd(new JobEndEvent(setupJob, /* jobError= */ null));
    verify(sessionInfo).addJob(tfJob1);
    verify(sessionInfo).addJob(tfJob2);
    verify(sessionInfo, never()).addJob(teardownJob);

    // TF job 1 ends -> Teardown NOT yet scheduled (TF job 2 still running)
    atsConsoleSessionPlugin.onJobEnd(new JobEndEvent(tfJob1, /* jobError= */ null));
    verify(sessionInfo, never()).addJob(teardownJob);

    // TF job 2 ends -> Teardown scheduled
    atsConsoleSessionPlugin.onJobEnd(new JobEndEvent(tfJob2, /* jobError= */ null));
    verify(sessionInfo).addJob(teardownJob);
  }

  @Test
  public void onJobEnd_moduleShardingWithDynamicMcts_schedulesAllJobsAndThenTeardown()
      throws Exception {
    RunCommand runCommand = RunCommand.getDefaultInstance();
    when(sessionInfo.getSessionPluginExecutionConfig())
        .thenReturn(
            SessionPluginExecutionConfig.newBuilder()
                .setConfig(
                    Any.pack(AtsSessionPluginConfig.newBuilder().setRunCommand(runCommand).build()))
                .build());
    when(runCommandHandler.getSessionRequestInfo())
        .thenReturn(SessionRequestInfo.newBuilder().setShardingMode(ShardingMode.MODULE).build());
    atsConsoleSessionPlugin.onSessionStarting(new SessionStartingEvent(sessionInfo));

    JobInfo setupJob = mock(JobInfo.class);
    when(setupJob.locator())
        .thenReturn(new JobLocator("setup_job_id", XtsConstants.SETUP_JOB_NAME));
    when(setupJob.properties()).thenReturn(new Properties(new Timing()));
    TestInfos setupTests = setupTestsWithPreloadedModules();
    when(setupJob.tests()).thenReturn(setupTests);

    TestInfos testInfos = mock(TestInfos.class);
    when(testInfos.getAll()).thenReturn(ImmutableListMultimap.of());

    JobInfo tfJob1Static = mock(JobInfo.class);
    when(tfJob1Static.locator())
        .thenReturn(
            new JobLocator("tf_job_1_static", "module_1_" + XtsConstants.STATIC_XTS_JOB_NAME));
    when(tfJob1Static.properties()).thenReturn(new Properties(new Timing()));
    when(tfJob1Static.tests()).thenReturn(testInfos);

    JobInfo tfJob2Mcts = mock(JobInfo.class);
    when(tfJob2Mcts.locator())
        .thenReturn(
            new JobLocator("tf_job_2_mcts", "module_2_" + XtsConstants.DYNAMIC_MCTS_JOB_NAME));
    when(tfJob2Mcts.properties()).thenReturn(new Properties(new Timing()));
    when(tfJob2Mcts.tests()).thenReturn(testInfos);
    SubDeviceSpecs subDeviceSpecs2 = mock(SubDeviceSpecs.class);
    when(subDeviceSpecs2.getAllSubDevices()).thenReturn(ImmutableList.of());
    when(tfJob2Mcts.subDeviceSpecs()).thenReturn(subDeviceSpecs2);

    JobInfo teardownJob = mock(JobInfo.class);
    when(teardownJob.locator())
        .thenReturn(new JobLocator("teardown_job_id", XtsConstants.TEARDOWN_JOB_NAME));
    when(teardownJob.properties()).thenReturn(new Properties(new Timing()));
    when(teardownJob.tests()).thenReturn(testInfos);

    when(xtsJobCreator.createXtsTradefedTestJob(any(), any(), anyBoolean()))
        .thenReturn(ImmutableList.of(tfJob1Static, tfJob2Mcts));
    when(xtsJobCreator.createXtsNonTradefedJobs(any())).thenReturn(ImmutableList.of());
    when(xtsJobCreator.createXtsSetupJob(any())).thenReturn(Optional.of(setupJob));
    when(xtsJobCreator.createXtsTearDownJob(any())).thenReturn(Optional.of(teardownJob));

    atsConsoleSessionPlugin.onSessionStarted(new SessionStartedEvent(sessionInfo));

    // Setup job ends -> 1 static job for module 1 and 1 MCTS job for module 2 scheduled
    // concurrently
    atsConsoleSessionPlugin.onJobEnd(new JobEndEvent(setupJob, /* jobError= */ null));
    verify(sessionInfo).addJob(tfJob1Static);
    verify(sessionInfo).addJob(tfJob2Mcts);
    verify(sessionInfo, never()).addJob(teardownJob);

    // TF job 1 ends -> Teardown NOT yet scheduled
    atsConsoleSessionPlugin.onJobEnd(new JobEndEvent(tfJob1Static, /* jobError= */ null));
    verify(sessionInfo, never()).addJob(teardownJob);

    // Last TF job ends -> Teardown scheduled
    atsConsoleSessionPlugin.onJobEnd(new JobEndEvent(tfJob2Mcts, /* jobError= */ null));
    verify(sessionInfo).addJob(teardownJob);
  }

  @Test
  public void onJobEnd_noPreloadedMainlineModules_skipsDynamicMcts() throws Exception {
    RunCommand runCommand = RunCommand.getDefaultInstance();
    when(sessionInfo.getSessionPluginExecutionConfig())
        .thenReturn(
            SessionPluginExecutionConfig.newBuilder()
                .setConfig(
                    Any.pack(AtsSessionPluginConfig.newBuilder().setRunCommand(runCommand).build()))
                .build());
    atsConsoleSessionPlugin.onSessionStarting(new SessionStartingEvent(sessionInfo));

    // Setup job reports the device has NO preloaded Mainline modules (e.g. Auto / AOSP build).
    Properties setupTestProperties = new Properties(new Timing());
    setupTestProperties.add(
        XtsConstants.XTS_DYNAMIC_DOWNLOAD_HAS_PRELOADED_MAINLINE_MODULES_PROPERTY_KEY, "false");
    TestInfo setupTest = mock(TestInfo.class);
    when(setupTest.properties()).thenReturn(setupTestProperties);
    TestInfos setupTests = mock(TestInfos.class);
    when(setupTests.getAll()).thenReturn(ImmutableListMultimap.of("test_id", setupTest));
    JobInfo setupJob = mock(JobInfo.class);
    when(setupJob.locator())
        .thenReturn(new JobLocator("setup_job_id", XtsConstants.SETUP_JOB_NAME));
    when(setupJob.properties()).thenReturn(new Properties(new Timing()));
    when(setupJob.tests()).thenReturn(setupTests);

    Properties staticJobProperties = new Properties(new Timing());
    staticJobProperties.add(XtsConstants.XTS_JOB_NAME, XtsConstants.STATIC_XTS_JOB_NAME);
    JobInfo tfJobStatic = mock(JobInfo.class);
    when(tfJobStatic.locator())
        .thenReturn(new JobLocator("tf_job_static", "tf_job_" + XtsConstants.STATIC_XTS_JOB_NAME));
    when(tfJobStatic.properties()).thenReturn(staticJobProperties);

    Properties mctsJobProperties = new Properties(new Timing());
    mctsJobProperties.add(XtsConstants.XTS_JOB_NAME, XtsConstants.DYNAMIC_MCTS_JOB_NAME);
    JobInfo tfJobMcts = mock(JobInfo.class);
    when(tfJobMcts.locator())
        .thenReturn(new JobLocator("tf_job_mcts", "tf_job_" + XtsConstants.DYNAMIC_MCTS_JOB_NAME));
    when(tfJobMcts.properties()).thenReturn(mctsJobProperties);

    JobInfo teardownJob = mock(JobInfo.class);
    when(teardownJob.locator())
        .thenReturn(new JobLocator("teardown_job_id", XtsConstants.TEARDOWN_JOB_NAME));
    when(teardownJob.properties()).thenReturn(new Properties(new Timing()));

    when(xtsJobCreator.createXtsTradefedTestJob(any(), any(), anyBoolean()))
        .thenReturn(ImmutableList.of(tfJobStatic, tfJobMcts));
    when(xtsJobCreator.createXtsNonTradefedJobs(any())).thenReturn(ImmutableList.of());
    when(xtsJobCreator.createXtsSetupJob(any())).thenReturn(Optional.of(setupJob));
    when(xtsJobCreator.createXtsTearDownJob(any())).thenReturn(Optional.of(teardownJob));

    atsConsoleSessionPlugin.onSessionStarted(new SessionStartedEvent(sessionInfo));

    // Setup job ends -> XtsJobCreator is told the device has no preloaded modules, so it skips the
    // dynamic MCTS job.
    atsConsoleSessionPlugin.onJobEnd(new JobEndEvent(setupJob, /* jobError= */ null));
    verify(xtsJobCreator)
        .createXtsTradefedTestJob(any(), any(), /* skipDynamicMctsJob= */ eq(true));
  }

  @Test
  public void onJobEnd_hasPreloadedMainlineModules_createsDynamicMcts() throws Exception {
    RunCommand runCommand = RunCommand.getDefaultInstance();
    when(sessionInfo.getSessionPluginExecutionConfig())
        .thenReturn(
            SessionPluginExecutionConfig.newBuilder()
                .setConfig(
                    Any.pack(AtsSessionPluginConfig.newBuilder().setRunCommand(runCommand).build()))
                .build());
    atsConsoleSessionPlugin.onSessionStarting(new SessionStartingEvent(sessionInfo));

    // The setup job has a single test that reports the device HAS preloaded Mainline modules.
    TestInfos setupTests = setupTestsWithPreloadedModules();
    JobInfo setupJob = mock(JobInfo.class);
    when(setupJob.locator())
        .thenReturn(new JobLocator("setup_job_id", XtsConstants.SETUP_JOB_NAME));
    when(setupJob.properties()).thenReturn(new Properties(new Timing()));
    when(setupJob.tests()).thenReturn(setupTests);

    TestInfos emptyTests = mock(TestInfos.class);
    when(emptyTests.getAll()).thenReturn(ImmutableListMultimap.of());

    Properties staticJobProperties = new Properties(new Timing());
    staticJobProperties.add(XtsConstants.XTS_JOB_NAME, XtsConstants.STATIC_XTS_JOB_NAME);
    JobInfo tfJobStatic = mock(JobInfo.class);
    when(tfJobStatic.locator())
        .thenReturn(new JobLocator("tf_job_static", "tf_job_" + XtsConstants.STATIC_XTS_JOB_NAME));
    when(tfJobStatic.properties()).thenReturn(staticJobProperties);
    when(tfJobStatic.tests()).thenReturn(emptyTests);

    Properties mctsJobProperties = new Properties(new Timing());
    mctsJobProperties.add(XtsConstants.XTS_JOB_NAME, XtsConstants.DYNAMIC_MCTS_JOB_NAME);
    JobInfo tfJobMcts = mock(JobInfo.class);
    when(tfJobMcts.locator())
        .thenReturn(new JobLocator("tf_job_mcts", "tf_job_" + XtsConstants.DYNAMIC_MCTS_JOB_NAME));
    when(tfJobMcts.properties()).thenReturn(mctsJobProperties);
    when(tfJobMcts.tests()).thenReturn(emptyTests);

    JobInfo teardownJob = mock(JobInfo.class);
    when(teardownJob.locator())
        .thenReturn(new JobLocator("teardown_job_id", XtsConstants.TEARDOWN_JOB_NAME));
    when(teardownJob.properties()).thenReturn(new Properties(new Timing()));

    when(xtsJobCreator.createXtsTradefedTestJob(any(), any(), anyBoolean()))
        .thenReturn(ImmutableList.of(tfJobStatic, tfJobMcts));
    when(xtsJobCreator.createXtsNonTradefedJobs(any())).thenReturn(ImmutableList.of());
    when(xtsJobCreator.createXtsSetupJob(any())).thenReturn(Optional.of(setupJob));
    when(xtsJobCreator.createXtsTearDownJob(any())).thenReturn(Optional.of(teardownJob));

    atsConsoleSessionPlugin.onSessionStarted(new SessionStartedEvent(sessionInfo));

    // Setup job ends -> XtsJobCreator is told the device has preloaded modules, so it creates the
    // dynamic MCTS job.
    atsConsoleSessionPlugin.onJobEnd(new JobEndEvent(setupJob, /* jobError= */ null));
    verify(xtsJobCreator)
        .createXtsTradefedTestJob(any(), any(), /* skipDynamicMctsJob= */ eq(false));
  }

  @Test
  public void onJobEnd_setupJobHasNoTest_skipsDynamicMcts() throws Exception {
    RunCommand runCommand = RunCommand.getDefaultInstance();
    when(sessionInfo.getSessionPluginExecutionConfig())
        .thenReturn(
            SessionPluginExecutionConfig.newBuilder()
                .setConfig(
                    Any.pack(AtsSessionPluginConfig.newBuilder().setRunCommand(runCommand).build()))
                .build());
    atsConsoleSessionPlugin.onSessionStarting(new SessionStartingEvent(sessionInfo));

    // Setup job produced no test at all -> nothing was downloaded, so dynamic MCTS is dropped.
    TestInfos emptySetupTests = mock(TestInfos.class);
    when(emptySetupTests.getAll()).thenReturn(ImmutableListMultimap.of());
    JobInfo setupJob = mock(JobInfo.class);
    when(setupJob.locator())
        .thenReturn(new JobLocator("setup_job_id", XtsConstants.SETUP_JOB_NAME));
    when(setupJob.properties()).thenReturn(new Properties(new Timing()));
    when(setupJob.tests()).thenReturn(emptySetupTests);

    Properties staticJobProperties = new Properties(new Timing());
    staticJobProperties.add(XtsConstants.XTS_JOB_NAME, XtsConstants.STATIC_XTS_JOB_NAME);
    JobInfo tfJobStatic = mock(JobInfo.class);
    when(tfJobStatic.locator())
        .thenReturn(new JobLocator("tf_job_static", "tf_job_" + XtsConstants.STATIC_XTS_JOB_NAME));
    when(tfJobStatic.properties()).thenReturn(staticJobProperties);

    Properties mctsJobProperties = new Properties(new Timing());
    mctsJobProperties.add(XtsConstants.XTS_JOB_NAME, XtsConstants.DYNAMIC_MCTS_JOB_NAME);
    JobInfo tfJobMcts = mock(JobInfo.class);
    when(tfJobMcts.locator())
        .thenReturn(new JobLocator("tf_job_mcts", "tf_job_" + XtsConstants.DYNAMIC_MCTS_JOB_NAME));
    when(tfJobMcts.properties()).thenReturn(mctsJobProperties);

    JobInfo teardownJob = mock(JobInfo.class);
    when(teardownJob.locator())
        .thenReturn(new JobLocator("teardown_job_id", XtsConstants.TEARDOWN_JOB_NAME));
    when(teardownJob.properties()).thenReturn(new Properties(new Timing()));

    when(xtsJobCreator.createXtsTradefedTestJob(any(), any(), anyBoolean()))
        .thenReturn(ImmutableList.of(tfJobStatic, tfJobMcts));
    when(xtsJobCreator.createXtsNonTradefedJobs(any())).thenReturn(ImmutableList.of());
    when(xtsJobCreator.createXtsSetupJob(any())).thenReturn(Optional.of(setupJob));
    when(xtsJobCreator.createXtsTearDownJob(any())).thenReturn(Optional.of(teardownJob));

    atsConsoleSessionPlugin.onSessionStarted(new SessionStartedEvent(sessionInfo));

    // Setup job ends -> no setup test means no signal, so XtsJobCreator is told to skip dynamic
    // MCTS.
    atsConsoleSessionPlugin.onJobEnd(new JobEndEvent(setupJob, /* jobError= */ null));
    verify(xtsJobCreator)
        .createXtsTradefedTestJob(any(), any(), /* skipDynamicMctsJob= */ eq(true));
  }

  @Test
  public void onJobEnd_svrSetupJobEnds_schedulesJobs() throws Exception {
    RunCommand runCommand =
        RunCommand.newBuilder().setTestPlan("cts-svr").setXtsType("cts").build();
    when(sessionInfo.getSessionPluginExecutionConfig())
        .thenReturn(
            SessionPluginExecutionConfig.newBuilder()
                .setConfig(
                    Any.pack(AtsSessionPluginConfig.newBuilder().setRunCommand(runCommand).build()))
                .build());
    atsConsoleSessionPlugin.onSessionStarting(new SessionStartingEvent(sessionInfo));

    JobInfo setupJob = mock(JobInfo.class);
    when(setupJob.locator())
        .thenReturn(new JobLocator("setup_job_id", XtsConstants.SETUP_JOB_NAME));
    when(setupJob.properties()).thenReturn(new Properties(new Timing()));
    TestInfos testInfos = mock(TestInfos.class);
    when(testInfos.getAll()).thenReturn(ImmutableListMultimap.of());
    when(setupJob.tests()).thenReturn(testInfos);

    JobInfo tfJob = mock(JobInfo.class);
    when(tfJob.locator()).thenReturn(new JobLocator("tf_job_id", "tf_job"));
    when(tfJob.properties()).thenReturn(new Properties(new Timing()));

    when(xtsJobCreator.createXtsTradefedTestJob(any(), any(), anyBoolean()))
        .thenReturn(ImmutableList.of(tfJob));
    when(xtsJobCreator.createXtsNonTradefedJobs(any())).thenReturn(ImmutableList.of());
    when(xtsJobCreator.createXtsSetupJob(any())).thenReturn(Optional.of(setupJob));
    when(xtsJobCreator.createXtsTearDownJob(any())).thenReturn(Optional.empty());

    atsConsoleSessionPlugin.onSessionStarted(new SessionStartedEvent(sessionInfo));

    atsConsoleSessionPlugin.onJobEnd(new JobEndEvent(setupJob, /* jobError= */ null));

    verify(sessionInfo).addJob(tfJob);
  }

  @Test
  public void onSessionEnded_whenResultProcessingThrows_stillInvalidatesCachedDevices()
      throws Exception {
    RunCommand runCommand = RunCommand.getDefaultInstance();
    when(sessionInfo.getSessionPluginExecutionConfig())
        .thenReturn(
            SessionPluginExecutionConfig.newBuilder()
                .setConfig(
                    Any.pack(AtsSessionPluginConfig.newBuilder().setRunCommand(runCommand).build()))
                .build());
    atsConsoleSessionPlugin.onSessionStarting(new SessionStartingEvent(sessionInfo));

    TestInfo testInfo = mock(TestInfo.class);
    TestLocator locator = mock(TestLocator.class);
    when(testInfo.locator()).thenReturn(locator);
    when(locator.getId()).thenReturn("test_id");
    JobInfo jobInfo = mock(JobInfo.class);
    when(jobInfo.properties()).thenReturn(new Properties(new Timing()));
    when(testInfo.jobInfo()).thenReturn(jobInfo);

    LocalTestStartingEvent startingEvent = mock(LocalTestStartingEvent.class);
    Allocation allocation = mock(Allocation.class);
    when(startingEvent.getTest()).thenReturn(testInfo);
    when(startingEvent.getAllocation()).thenReturn(allocation);
    when(allocation.getAllDeviceLocators()).thenReturn(ImmutableList.of());
    when(startingEvent.getLocalDevices())
        .thenReturn(ImmutableMap.of("device_control_id_1", mock(Device.class)));

    atsConsoleSessionPlugin.onTestStarting(startingEvent);

    MobileHarnessException expectedException =
        new MobileHarnessException(BasicErrorId.USER_PLUGIN_ERROR, "Result processing failed");
    doThrow(expectedException)
        .when(runCommandHandler)
        .handleResultProcessing(any(), any(), anyBoolean());

    assertThrows(
        MobileHarnessException.class,
        () -> atsConsoleSessionPlugin.onSessionEnded(new SessionEndedEvent(sessionInfo, null)));

    verify(sessionDeviceCache).invalidateCache(any());
  }

  @Test
  public void onTestStarting_setupJob_reservesAllocatedDevicesViaDeviceReserver() throws Exception {
    when(sessionInfo.getSessionId()).thenReturn("session_id");
    RunCommand runCommand = RunCommand.getDefaultInstance();
    when(sessionInfo.getSessionPluginExecutionConfig())
        .thenReturn(
            SessionPluginExecutionConfig.newBuilder()
                .setConfig(
                    Any.pack(AtsSessionPluginConfig.newBuilder().setRunCommand(runCommand).build()))
                .build());
    atsConsoleSessionPlugin.onSessionStarting(new SessionStartingEvent(sessionInfo));

    Properties setupProperties = new Properties(new Timing());
    setupProperties.add(XtsConstants.XTS_JOB_NAME, XtsConstants.SETUP_JOB_NAME);
    JobInfo setupJob = mock(JobInfo.class);
    when(setupJob.properties()).thenReturn(setupProperties);

    TestInfo setupTest = mock(TestInfo.class);
    TestLocator testLocator = mock(TestLocator.class);
    when(testLocator.getId()).thenReturn("setup_test_id");
    when(setupTest.locator()).thenReturn(testLocator);
    when(setupTest.jobInfo()).thenReturn(setupJob);

    DeviceLocator deviceLocator = new DeviceLocator("device_1", LabLocator.LOCALHOST);
    Allocation allocation = mock(Allocation.class);
    when(allocation.getAllDeviceLocators()).thenReturn(ImmutableList.of(deviceLocator));

    LocalTestStartingEvent startingEvent = mock(LocalTestStartingEvent.class);
    when(startingEvent.getTest()).thenReturn(setupTest);
    when(startingEvent.getAllocation()).thenReturn(allocation);
    when(startingEvent.getLocalDevices()).thenReturn(ImmutableMap.of());

    atsConsoleSessionPlugin.onTestStarting(startingEvent);

    verify(deviceReserver)
        .addTempAllocationKeyToDevice(
            deviceLocator, "session_id", SessionRequestHandlerUtil.DEFAULT_TRADEFED_JOB_TIMEOUT);
  }

  @Test
  public void onSessionEnded_passesSessionCancelledStateToRunCommandHandler() throws Exception {
    RunCommand runCommand = RunCommand.getDefaultInstance();
    when(sessionInfo.getSessionPluginExecutionConfig())
        .thenReturn(
            SessionPluginExecutionConfig.newBuilder()
                .setConfig(
                    Any.pack(AtsSessionPluginConfig.newBuilder().setRunCommand(runCommand).build()))
                .build());
    atsConsoleSessionPlugin.onSessionStarting(new SessionStartingEvent(sessionInfo));

    atsConsoleSessionPlugin.onSessionEnded(new SessionEndedEvent(sessionInfo, null));
    verify(runCommandHandler)
        .handleResultProcessing(eq(runCommand), any(), /* sessionCancelled= */ eq(false));

    AtsSessionPluginNotification cancellation =
        AtsSessionPluginNotification.newBuilder()
            .setSessionCancellation(
                AtsSessionCancellation.newBuilder().setReason("Cancelled.").build())
            .build();
    atsConsoleSessionPlugin.onSessionNotification(
        new SessionNotificationEvent(
            sessionInfo,
            SessionNotification.newBuilder().setNotification(Any.pack(cancellation)).build(),
            TextFormat.printer()));

    atsConsoleSessionPlugin.onSessionEnded(new SessionEndedEvent(sessionInfo, null));
    verify(runCommandHandler)
        .handleResultProcessing(eq(runCommand), any(), /* sessionCancelled= */ eq(true));
  }
}
