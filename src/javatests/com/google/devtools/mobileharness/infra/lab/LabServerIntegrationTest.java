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

package com.google.devtools.mobileharness.infra.lab;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static com.google.common.truth.Truth.assertThat;
import static com.google.common.truth.Truth.assertWithMessage;
import static com.google.common.truth.extensions.proto.ProtoTruth.assertThat;
import static com.google.common.util.concurrent.MoreExecutors.directExecutor;
import static com.google.devtools.mobileharness.shared.util.command.LineCallback.does;
import static java.util.Objects.requireNonNull;
import static java.util.concurrent.TimeUnit.SECONDS;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.common.flogger.FluentLogger;
import com.google.common.truth.Correspondence;
import com.google.common.util.concurrent.ListeningExecutorService;
import com.google.devtools.common.metrics.stability.converter.ErrorModelConverter;
import com.google.devtools.common.metrics.stability.model.proto.ExceptionProto.ExceptionDetail;
import com.google.devtools.mobileharness.api.model.allocation.Allocation;
import com.google.devtools.mobileharness.api.model.error.MobileHarnessException;
import com.google.devtools.mobileharness.api.model.proto.Job.JobUser;
import com.google.devtools.mobileharness.api.model.proto.Lab.PortType;
import com.google.devtools.mobileharness.infra.ats.common.constant.BuiltinFlags;
import com.google.devtools.mobileharness.infra.client.api.controller.allocation.allocator.AllocationWithStats;
import com.google.devtools.mobileharness.infra.client.api.controller.allocation.allocator.DeviceAllocator;
import com.google.devtools.mobileharness.infra.client.api.mode.ats.AtsMode;
import com.google.devtools.mobileharness.infra.client.api.mode.ats.AtsModeModule;
import com.google.devtools.mobileharness.infra.client.longrunningservice.Annotations.OlcServicesForWorker;
import com.google.devtools.mobileharness.infra.lab.rpc.stub.grpc.DeviceOpsGrpcStub;
import com.google.devtools.mobileharness.shared.usmf.UsmfBinary;
import com.google.devtools.mobileharness.shared.usmf.UsmfEnvironment;
import com.google.devtools.mobileharness.shared.usmf.builtin.adb.MockAdbController;
import com.google.devtools.mobileharness.shared.usmf.builtin.adb.MockAndroidDevice;
import com.google.devtools.mobileharness.shared.util.base.StackTraceExtractor;
import com.google.devtools.mobileharness.shared.util.comm.stub.ChannelFactory;
import com.google.devtools.mobileharness.shared.util.command.Command;
import com.google.devtools.mobileharness.shared.util.command.CommandExecutor;
import com.google.devtools.mobileharness.shared.util.command.CommandProcess;
import com.google.devtools.mobileharness.shared.util.inject.CommonModule;
import com.google.devtools.mobileharness.shared.util.junit.rule.MonitoredStringBuilders;
import com.google.devtools.mobileharness.shared.util.junit.rule.PrintTestName;
import com.google.devtools.mobileharness.shared.util.port.PortProber;
import com.google.devtools.mobileharness.shared.util.runfiles.RunfilesUtil;
import com.google.devtools.mobileharness.shared.util.system.SystemUtil;
import com.google.devtools.mobileharness.shared.util.time.Sleeper;
import com.google.devtools.mobileharness.shared.version.Version;
import com.google.devtools.mobileharness.shared.version.proto.VersionServiceProto.GetVersionRequest;
import com.google.devtools.mobileharness.shared.version.proto.VersionServiceProto.GetVersionResponse;
import com.google.devtools.mobileharness.shared.version.rpc.stub.grpc.VersionGrpcStub;
import com.google.inject.Guice;
import com.google.wireless.qa.mobileharness.lab.proto.DeviceOpsServ.CommandExecutionResult;
import com.google.wireless.qa.mobileharness.lab.proto.DeviceOpsServ.DevicePrepareResult;
import com.google.wireless.qa.mobileharness.lab.proto.DeviceOpsServ.GetDeviceDebugInfoRequest;
import com.google.wireless.qa.mobileharness.lab.proto.DeviceOpsServ.GetDeviceDebugInfoRequest.GetDeviceDebugInfoCommand;
import com.google.wireless.qa.mobileharness.lab.proto.DeviceOpsServ.GetDeviceDebugInfoResponse;
import com.google.wireless.qa.mobileharness.lab.proto.DeviceOpsServ.PrepareDevicesRequest;
import com.google.wireless.qa.mobileharness.lab.proto.DeviceOpsServ.PrepareDevicesResponse;
import com.google.wireless.qa.mobileharness.shared.model.job.JobInfo;
import com.google.wireless.qa.mobileharness.shared.model.job.JobLocator;
import com.google.wireless.qa.mobileharness.shared.proto.Job.JobType;
import io.grpc.BindableService;
import io.grpc.ManagedChannel;
import io.grpc.Server;
import io.grpc.netty.NettyServerBuilder;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;
import java.util.stream.Stream;
import javax.inject.Inject;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.junit.runners.JUnit4;

@RunWith(JUnit4.class)
public class LabServerIntegrationTest {

  private static final FluentLogger logger = FluentLogger.forEnclosingClass();

  @Rule public final TemporaryFolder tmpFolder = new TemporaryFolder();
  @Rule public final PrintTestName printTestName = new PrintTestName();
  @Rule public final MonitoredStringBuilders stringBuilders = new MonitoredStringBuilders();
  @Rule public final UsmfEnvironment usmfEnvironment = new UsmfEnvironment();

  private static final String LAB_SERVER_FILE_PATH =
      RunfilesUtil.getRunfilesLocation(
          "java/com/google/devtools/mobileharness/infra/lab/lab_server_oss_deploy.jar");
  private static final String API_CONFIG_FILE_PATH =
      RunfilesUtil.getRunfilesLocation(
          "javatests/com/google/devtools/mobileharness/infra/lab/api_config.textproto");

  /** Name of the lab server log dir under the public dir. See DirUtil.getDefaultLogDir(). */
  private static final String LAB_SERVER_LOG_DIR_NAME = "mh_lab_log";

  /** Serial of the mock Android device. */
  private static final String DEVICE_SERIAL = "HT8420M00155";

  private CountDownLatch labServerFoundDevice;

  private int masterPort;
  private int labServerGrpcPort;
  private int labServerRpcPort;
  private int labServerSocketPort;
  private Command labServerCommand;
  private Path labServerLogDirPath;

  private CommandProcess labServerProcess;
  private ManagedChannel labServerChannel;
  private MockAdbController mockAdb;
  private Server masterServer;

  @Inject private ListeningExecutorService threadPool;
  @Inject private AtsMode atsMode;
  @Inject @OlcServicesForWorker private Set<BindableService> workerServices;

  @Before
  public void setUp() throws Exception {
    System.setProperty("mobileharness.force_to_use_grpc", "true");

    Guice.createInjector(
            new AtsModeModule(),
            new CommonModule(ImmutableList.of(), ImmutableMap.of(), ImmutableMap.of()))
        .injectMembers(this);

    masterPort = PortProber.pickUnusedPort();
    labServerGrpcPort = PortProber.pickUnusedPort();
    labServerRpcPort = PortProber.pickUnusedPort();
    labServerSocketPort = PortProber.pickUnusedPort();

    String labServerPublicDirPath = tmpFolder.newFolder("lab_server_public_dir").toString();
    labServerLogDirPath = Path.of(labServerPublicDirPath, LAB_SERVER_LOG_DIR_NAME);
    String labServerTmpDirPath = tmpFolder.newFolder("lab_server_tmp_dir").toString();

    StringBuilder labServerStdout = stringBuilders.getOrCreate("lab_server_stdout");
    StringBuilder labServerStderr = stringBuilders.getOrCreate("lab_server_stderr");

    labServerFoundDevice = new CountDownLatch(1);

    mockAdb =
        MockAdbController.builder(usmfEnvironment)
            .addDevice(MockAndroidDevice.pixel7(DEVICE_SERIAL))
            .buildAndDeploy();

    UsmfBinary mockAapt = usmfEnvironment.createBinary("aapt").buildAndDeploy();

    labServerCommand =
        Command.of(
                new SystemUtil()
                    .getJavaCommandCreator()
                    .createJavaCommand(
                        LAB_SERVER_FILE_PATH,
                        ImmutableList.of(
                            "--aapt=" + mockAapt.getPath(),
                            "--adb=" + mockAdb.getAdbPath(),
                            "--api_config=" + API_CONFIG_FILE_PATH,
                            "--check_device_interval=0",
                            "--detect_adb_device=true",
                            "--detect_device_interval_sec=0",
                            "--dispatch_device_interval_sec=0",
                            "--enable_control_service=false",
                            "--enable_file_cleaner=false",
                            "--enable_rdh=false",
                            "--enable_stubby_rpc_server=false",
                            "--enable_trace_span_processor=false",
                            "--enable_wrangler_device_syncer=false",
                            "--external_adb_initializer_template=true",
                            "--grpc_port=" + labServerGrpcPort,
                            "--master_grpc_target=localhost:" + masterPort,
                            "--no_op_device_num=0",
                            "--public_dir=" + labServerPublicDirPath,
                            "--publish_device_await_startup=true",
                            "--rpc_port=" + labServerRpcPort,
                            "--socket_port=" + labServerSocketPort,
                            "--tmp_dir_root=" + labServerTmpDirPath),
                        ImmutableList.of(
                            "-D" + BuiltinFlags.ATS_LAB_SERVER_TYPE_PROPERTY_KEY + "=on-prem")))
            .onStdout(
                does(stdout -> {
                  System.out.printf("lab_server_stdout %s\n", stdout);
                  labServerStdout.append(stdout).append('\n');
                }))
            .onStderr(
                does(stderr -> {
                  System.err.printf("lab_server_stderr %s\n", stderr);
                  labServerStderr.append(stderr).append('\n');

                  if (stderr.contains("New device " + DEVICE_SERIAL)) {
                    labServerFoundDevice.countDown();
                  }
                }))
            .successfulStartCondition(line -> line.contains("Lab server successfully started"))
            .redirectStderr(false)
            .needStdoutInResult(false)
            .needStderrInResult(false);

    labServerChannel = ChannelFactory.createLocalChannel(labServerGrpcPort, directExecutor());
  }

  @After
  public void tearDown() {
    System.clearProperty("mobileharness.force_to_use_grpc");

    if (labServerProcess != null) {
      labServerProcess.kill();
    }
    if (labServerChannel != null) {
      labServerChannel.shutdown();
    }
    if (masterServer != null) {
      masterServer.shutdown();
    }
  }

  @Test
  public void runLabServerLifecycle() throws Exception {
    startServersAndWaitUntilReady(/* extraLabServerFlags= */ ImmutableList.of());

    checkGetVersion();

    checkPrepareDevices();

    checkGetDeviceDebugInfo();

    checkAllocateDevice();

    checkLabServerLog();

    assertWithMessage("Lab server should write logs to local files by default")
        .that(getLabServerLogFileNames())
        .contains("log0.txt");
  }

  @Test
  public void runLabServerLifecycle_fileLogDisabled() throws Exception {
    startServersAndWaitUntilReady(
        /* extraLabServerFlags= */ ImmutableList.of("--enable_lab_server_file_log=false"));

    checkGetVersion();

    checkLabServerLog();

    assertWithMessage(
            "Lab server should not write logs to local files if --enable_lab_server_file_log=false")
        .that(getLabServerLogFileNames())
        .isEmpty();
  }

  private void checkGetVersion() throws Exception {
    GetVersionResponse getVersionResponse =
        new VersionGrpcStub(labServerChannel).getVersion(GetVersionRequest.getDefaultInstance());

    assertThat(getVersionResponse)
        .comparingExpectedFieldsOnly()
        .isEqualTo(
            GetVersionResponse.newBuilder().setVersion(Version.LAB_VERSION.toString()).build());
  }

  /** Checks that the lab server serves DeviceOpsService.PrepareDevices over gRPC. */
  private void checkPrepareDevices() throws Exception {
    // Uses a device that doesn't exist, so the lab server doesn't prepare any device again.
    PrepareDevicesResponse response =
        new DeviceOpsGrpcStub(labServerChannel)
            .prepareDevices(
                PrepareDevicesRequest.newBuilder().addDeviceIds("nonexistent_device").build());

    // Compares only the device ID and status; the message is for humans.
    assertThat(response)
        .comparingExpectedFieldsOnly()
        .isEqualTo(
            PrepareDevicesResponse.newBuilder()
                .addResults(
                    DevicePrepareResult.newBuilder()
                        .setDeviceId("nonexistent_device")
                        .setStatus(DevicePrepareResult.Status.NOT_FOUND))
                .build());
  }

  /** Checks that the lab server serves DeviceOpsService.GetDeviceDebugInfo over gRPC. */
  private void checkGetDeviceDebugInfo() throws Exception {
    GetDeviceDebugInfoResponse response =
        new DeviceOpsGrpcStub(labServerChannel)
            .getDeviceDebugInfo(
                GetDeviceDebugInfoRequest.newBuilder()
                    .addCommand(GetDeviceDebugInfoCommand.ADB)
                    .build());

    assertThat(response.getDeviceDebugInfoList()).hasSize(1);
    CommandExecutionResult result = response.getDeviceDebugInfo(0);
    assertThat(result.getCommand()).isEqualTo("adb devices -l");
    // Checks the output of the mock adb, so the test also fails if the lab server can't find or
    // run adb. Such errors are reported in stderr instead of failing the RPC.
    assertWithMessage("stdout of \"adb devices -l\" (stderr: %s)", result.getStderr())
        .that(result.getStdout())
        .contains(DEVICE_SERIAL);
    assertThat(result.getStderr()).isEmpty();
  }

  private void checkAllocateDevice() throws Exception {
    // Creates JobInfo and TestInfo.
    JobInfo jobInfo =
        JobInfo.newBuilder()
            .setLocator(new JobLocator("fake_job_id", "fake_job_name"))
            .setType(
                JobType.newBuilder()
                    .setDevice("AndroidRealDevice")
                    .setDriver("NoOpDriver")
                    .addDecorator("NoOpDecorator")
                    .build())
            .setJobUser(JobUser.newBuilder().setRunAs("fake_owner").build())
            .build();
    jobInfo.dimensions().add("fake_dimension_name", "fake_dimension_value");
    jobInfo.tests().add("fake_test_id", "fake_test_name");

    // Creates DeviceAllocator.
    DeviceAllocator deviceAllocator =
        atsMode.createDeviceAllocator(jobInfo, /* globalInternalBus= */ null);
    Optional<ExceptionDetail> setUpError = deviceAllocator.setUp();
    if (setUpError.isPresent()) {
      throw ErrorModelConverter.toDeserializedException(setUpError.get());
    }

    // Polls allocations.
    List<AllocationWithStats> allocations;
    int count = 0;
    while (true) {
      allocations = deviceAllocator.pollAllocations();
      count++;
      if (!allocations.isEmpty() || count > 200) {
        break;
      }
      Sleeper.defaultSleeper().sleep(Duration.ofMillis(50L));
    }

    // Checks the allocation.
    assertThat(allocations.stream().map(AllocationWithStats::allocation).collect(toImmutableList()))
        .comparingElementsUsing(
            Correspondence.from(
                (Allocation allocation, String uuidSuffix) ->
                    requireNonNull(allocation)
                        .getDevice()
                        .id()
                        .endsWith(requireNonNull(uuidSuffix)),
                "has a device UUID ending with"))
        .containsExactly(DEVICE_SERIAL);
    assertThat(allocations.get(0).allocation().getDevice().labLocator().ports().getAll())
        .containsExactly(
            PortType.LAB_SERVER_RPC,
            labServerRpcPort,
            PortType.LAB_SERVER_SOCKET,
            labServerSocketPort,
            PortType.LAB_SERVER_GRPC,
            labServerGrpcPort);
  }

  private void checkLabServerLog() throws Exception {
    logger.atInfo().log("Running lab server for a while...");
    Sleeper.defaultSleeper().sleep(Duration.ofSeconds(2L));

    assertWithMessage(
            "A normal lab server run should not print exception stack traces, which will confuse"
                + " users and affect debuggability when debugging lab server logs.\n"
                + "lab server stderr")
        .that(
            StackTraceExtractor.extract(stringBuilders.getOrCreate("lab_server_stderr").toString()))
        .isEmpty();
  }

  /** Returns the names of all regular files under the lab server log dir (recursively). */
  private ImmutableList<String> getLabServerLogFileNames() throws IOException {
    if (!Files.isDirectory(labServerLogDirPath)) {
      return ImmutableList.of();
    }
    try (Stream<Path> paths = Files.walk(labServerLogDirPath)) {
      return paths
          .filter(Files::isRegularFile)
          .map(path -> path.getFileName().toString())
          .collect(toImmutableList());
    }
  }

  private void startServersAndWaitUntilReady(ImmutableList<String> extraLabServerFlags)
      throws MobileHarnessException, InterruptedException, IOException, ExecutionException {
    logger.atInfo().log("Starting AtsMode, port=%s", masterPort);
    atsMode.initialize(null);
    NettyServerBuilder nettyServerBuilder =
        NettyServerBuilder.forPort(masterPort).executor(threadPool);
    workerServices.forEach(nettyServerBuilder::addService);
    masterServer = nettyServerBuilder.build().start();

    // Lab server flags are at the end of the Java command, so extra flags can be appended.
    Command command = labServerCommand.argsAppended(extraLabServerFlags);
    logger.atInfo().log("Starting lab server, command=%s", command);
    labServerProcess = new CommandExecutor().start(command);

    // Waits until lab server starts and detects devices successfully.
    try {
      assertWithMessage("Lab server didn't start successfully")
          .that(labServerProcess.successfulStartFuture().get(60L, SECONDS))
          .isTrue();
    } catch (TimeoutException e) {
      throw new AssertionError("Lab server didn't start in 60 seconds", e);
    }
    assertWithMessage("Lab server didn't detect devices in 15 seconds")
        .that(labServerFoundDevice.await(15L, SECONDS))
        .isTrue();
  }
}
