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

package com.google.devtools.mobileharness.infra.ats.console.command;

import static com.google.common.truth.Truth.assertThat;
import static com.google.common.util.concurrent.Futures.immediateFuture;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.Assert.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.devtools.mobileharness.infra.ats.common.FlagsString;
import com.google.devtools.mobileharness.infra.ats.common.olcserver.ServerEnvironmentPreparer.ServerEnvironment;
import com.google.devtools.mobileharness.infra.ats.common.proto.XtsCommonProto.ShardingMode;
import com.google.devtools.mobileharness.infra.ats.console.Annotations.ConsoleLineReader;
import com.google.devtools.mobileharness.infra.ats.console.GuiceFactory;
import com.google.devtools.mobileharness.infra.ats.console.controller.olcserver.AtsSessionStub;
import com.google.devtools.mobileharness.infra.ats.console.controller.proto.SessionPluginProto;
import com.google.devtools.mobileharness.infra.ats.console.controller.proto.SessionPluginProto.AtsSessionPluginConfig;
import com.google.devtools.mobileharness.infra.ats.console.controller.proto.SessionPluginProto.AtsSessionPluginOutput;
import com.google.devtools.mobileharness.infra.ats.console.util.command.CommandHelper;
import com.google.devtools.mobileharness.infra.ats.console.util.console.ConsoleUtil;
import com.google.devtools.mobileharness.infra.ats.console.util.result.ResultListerHelper;
import com.google.devtools.mobileharness.platform.android.xts.constant.XtsConstants;
import com.google.devtools.mobileharness.shared.util.command.Command;
import com.google.devtools.mobileharness.shared.util.command.CommandExecutor;
import com.google.devtools.mobileharness.shared.util.file.local.LocalFileUtil;
import com.google.devtools.mobileharness.shared.util.runfiles.RunfilesUtil;
import com.google.inject.AbstractModule;
import com.google.inject.Guice;
import com.google.inject.Injector;
import com.google.inject.testing.fieldbinder.Bind;
import com.google.inject.testing.fieldbinder.BoundFieldModule;
import java.io.File;
import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import javax.annotation.Nullable;
import org.jline.reader.LineReader;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.junit.runners.JUnit4;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.junit.MockitoJUnit;
import org.mockito.junit.MockitoRule;
import picocli.CommandLine;
import picocli.CommandLine.ExitCode;
import picocli.CommandLine.ParameterException;

@RunWith(JUnit4.class)
public final class RunCommandTest {

  private static final String XTS_ROOT_DIR = "/fake_xts_root";
  private static final String GOLDEN_COMPLETE_RUN_INVOCATION_RUNFILE =
      "javatests/com/google/devtools/mobileharness/infra/ats/console/result/incremental/testdata/"
          + "complete_run/"
          + XtsConstants.INCREMENTAL_INVOCATION_FILE_NAME;
  private static final String TEST_FINGERPRINT =
      "google/husky/husky:16/BP2A.250605.031/12999999:user/release-keys";

  private static final ImmutableMap<String, String> SYSTEM_PROPERTIES =
      ImmutableMap.of("XTS_ROOT", XTS_ROOT_DIR);

  @Rule public final MockitoRule mocks = MockitoJUnit.rule();
  @Rule public final TemporaryFolder tempFolder = new TemporaryFolder();

  @Captor private ArgumentCaptor<AtsSessionPluginConfig> atsSessionPluginConfigCaptor;

  @Mock @Bind private LocalFileUtil localFileUtil;
  @Mock @Bind @Nullable @ConsoleLineReader private LineReader lineReader;
  @Mock @Bind private CommandExecutor commandExecutor;
  @Mock @Bind private ConsoleUtil consoleUtil;
  @Mock @Bind private AtsSessionStub atsSessionStub;
  @Mock @Bind private ResultListerHelper resultListerHelper;
  @Mock @Bind private CommandHelper commandHelper;

  private CommandLine commandLine;
  private RunCommand runCommand;

  @Before
  public void setUp() {
    Injector injector =
        Guice.createInjector(
            new ConsoleCommandTestModule(
                ServerEnvironment.of(
                    Path.of("/fake_server_binary"),
                    Path.of("/fake_java_binary"),
                    Path.of("/fake_working_dir")),
                SYSTEM_PROPERTIES,
                FlagsString.of("", ImmutableList.of())),
            BoundFieldModule.of(this));
    commandLine =
        new CommandLine(RunCommand.class, new GuiceFactory(injector))
            .setCaseInsensitiveEnumValuesAllowed(true)
            .setUnmatchedOptionsArePositionalParams(true);
    runCommand = commandLine.getCommand();
  }

  @Test
  public void validateCommandParameters_retryCommandNotSupportSubplanOption() {
    commandLine.parseArgs("retry", "--retry", "0", "--subplan", "subplan1");

    assertThat(
            assertThrows(
                ParameterException.class, () -> runCommand.options.validateCommandParameters()))
        .hasMessageThat()
        .contains("Option '--subplan <subplan_name>' is not supported in retry command");
  }

  @Test
  public void validateCommandParameters_retryCommandRequiresSessionIdOrResultDirName() {
    commandLine.parseArgs("retry", "--shard-count", "2");

    assertThat(
            assertThrows(
                ParameterException.class, () -> runCommand.options.validateCommandParameters()))
        .hasMessageThat()
        .contains(
            "Must provide option '--retry <retry_session_id>' or '--retry-result-dir"
                + " <retry_session_result_dir_name>' for retry command");
  }

  @Test
  public void
      validateCommandParameters_retryCommandCannotSpecifySessionIdAndResultDirNameAtTheSameTime() {
    commandLine.parseArgs(
        "retry",
        "--retry",
        "0",
        "--retry-result-dir",
        "2025.02.10_15.11.19.261_7233",
        "--shard-count",
        "2");

    assertThat(
            assertThrows(
                ParameterException.class, () -> runCommand.options.validateCommandParameters()))
        .hasMessageThat()
        .contains(
            "Option '--retry <retry_session_id>' and '--retry-result-dir"
                + " <retry_session_result_dir_name>' are mutually exclusive");
  }

  @Test
  public void validateCommandParameters_retryCommandNotSupportIncludeFilter() {
    commandLine.parseArgs("retry", "--retry", "0", "--include-filter", "moduleA");

    assertThat(
            assertThrows(
                ParameterException.class, () -> runCommand.options.validateCommandParameters()))
        .hasMessageThat()
        .contains("Option '--include-filter' is not supported in retry command");
  }

  @Test
  public void validateCommandParameters_cannotSpecifyIncludeFilterAndModuleAtTheSameTime() {
    commandLine.parseArgs("cts", "--module", "module_a", "--include-filter", "module_b");

    assertThat(
            assertThrows(
                ParameterException.class, () -> runCommand.options.validateCommandParameters()))
        .hasMessageThat()
        .contains("Don't use '--include-filter' and '--module/-m' options at the same time");
  }

  @Test
  public void validateCommandParameters_quotingExtraArgs() {
    commandLine.parseArgs(
        "cts",
        "--include-filter",
        "\"CtsCompanionDeviceManagerMultiDeviceTestCases"
            + " CompanionDeviceManagerTestClass#test_associate_createsAssociation_classicBluetooth\"");
  }

  @Test
  public void validateCommandParameters_invalidExtraArgs() {
    commandLine.parseArgs(
        "cts",
        "--include-filter",
        "CtsCompanionDeviceManagerMultiDeviceTestCases",
        "CompanionDeviceManagerTestClass#test_associate_createsAssociation_classicBluetooth");

    assertThat(
            assertThrows(
                ParameterException.class, () -> runCommand.options.validateCommandParameters()))
        .hasMessageThat()
        .contains("Invalid arguments provided. Unprocessed arguments:");
  }

  @Test
  public void validateCommandParameters_invalidModuleArgs() {
    commandLine.parseArgs("cts", "--module-arg", "arg");

    assertThat(
            assertThrows(
                ParameterException.class, () -> runCommand.options.validateCommandParameters()))
        .hasMessageThat()
        .contains(
            "Invalid module arguments provided. Unprocessed arguments: arg\nExpected format:"
                + " <module_name>:<arg_name>:[<arg_key>:=]<arg_value>.\n");
  }

  @Test
  public void parseArgs_propertyIsNotKeyValuePair() {
    assertThat(
            assertThrows(
                ParameterException.class,
                () -> commandLine.parseArgs("cts", "--property", "name1")))
        .hasMessageThat()
        .contains("Must provide key value pair");

    assertThat(
            assertThrows(
                ParameterException.class, () -> commandLine.parseArgs("cts", "--property")))
        .hasMessageThat()
        .contains("Must provide key value pair");
  }

  @Test
  public void parseArgs_propertyOption() {
    commandLine.parseArgs(
        "cts",
        "-s",
        "device1",
        "tf-arg0",
        "--property",
        "name1",
        "value1",
        "tf-arg1",
        "-opt0",
        "--product-type",
        "product1",
        "--property",
        "name2",
        "value2",
        "-opt1",
        "opt1-value",
        "-opt2",
        "-s",
        "device2");

    assertThat(runCommand.getSerials()).containsExactly("device1", "device2");
    assertThat(runCommand.getProductTypes()).containsExactly("product1");
    assertThat(runCommand.getDevicePropertiesMap())
        .containsExactly("name1", "value1", "name2", "value2");
    assertThat(runCommand.options.getExtraRunCmdArgs())
        .containsExactly("tf-arg0", "tf-arg1", "-opt0", "-opt1", "opt1-value", "-opt2");

    commandLine.parseArgs("cts", "--property", "name1", "value1");

    assertThat(runCommand.getDevicePropertiesMap()).containsExactly("name1", "value1");
  }

  @Test
  public void parseArgs_strictIncludeFilter() throws Exception {
    when(commandHelper.getXtsType()).thenReturn("cts");
    when(atsSessionStub.runSession(any(), any()))
        .thenReturn(immediateFuture(AtsSessionPluginOutput.getDefaultInstance()));

    commandLine.parseArgs(
        "cts", "--strict-include-filter", "filter1", "--strict-include-filter", "filter2");
    var unused = runCommand.runWithCommand(ImmutableList.of("run", "cts"));

    verify(atsSessionStub)
        .runSession(
            eq(RunCommand.RUN_COMMAND_SESSION_NAME), atsSessionPluginConfigCaptor.capture());
    com.google.devtools.mobileharness.infra.ats.console.controller.proto.SessionPluginProto
            .RunCommand
        runCmd = atsSessionPluginConfigCaptor.getValue().getRunCommand();
    assertThat(runCmd.getStrictIncludeFilterList()).containsExactly("filter1", "filter2");
  }

  @Test
  public void parseArgs_moduleMetadataFilterIsNotKeyValuePair() {
    assertThat(
            assertThrows(
                ParameterException.class,
                () -> commandLine.parseArgs("cts", "--module-metadata-include-filter", "name1")))
        .hasMessageThat()
        .contains("Must provide key value pair");

    assertThat(
            assertThrows(
                ParameterException.class,
                () -> commandLine.parseArgs("cts", "--module-metadata-exclude-filter")))
        .hasMessageThat()
        .contains("Must provide key value pair");

    assertThat(
            assertThrows(
                ParameterException.class,
                () ->
                    commandLine.parseArgs(
                        "cts", "--compatibility:module-metadata-exclude-filter", "-s", "device1")))
        .hasMessageThat()
        .contains("Must provide key value pair");
  }

  @Test
  public void parseArgs_moduleMetadataFilter() {
    commandLine.parseArgs(
        "cts",
        "-s",
        "device1",
        "tf-arg0",
        "--module-metadata-include-filter",
        "key1",
        "value1",
        "tf-arg1",
        "-opt0",
        "--compatibility:module-metadata-include-filter",
        "key2",
        "value2",
        "--product-type",
        "product1",
        "--compatibility:module-metadata-exclude-filter",
        "key3",
        "value3",
        "-opt1",
        "opt1-value",
        "-opt2",
        "--module-metadata-exclude-filter",
        "key4",
        "value4",
        "-s",
        "device2");

    assertThat(runCommand.getSerials()).containsExactly("device1", "device2");
    assertThat(runCommand.getProductTypes()).containsExactly("product1");
    assertThat(runCommand.getModuleMetadataIncludeFilters())
        .containsExactly("key1", "value1", "key2", "value2");
    assertThat(runCommand.getModuleMetadataExcludeFilters())
        .containsExactly("key3", "value3", "key4", "value4");
    assertThat(runCommand.options.getExtraRunCmdArgs())
        .containsExactly("tf-arg0", "tf-arg1", "-opt0", "-opt1", "opt1-value", "-opt2");
  }

  @Test
  public void parseArgsThenRunWithCommand_retrySessionIdMappedToRetrySessionResultDirName()
      throws Exception {
    String retrySessionResultDirName = "2025.02.10_15.11.19.261_7233";
    when(commandHelper.getXtsType()).thenReturn("cts");
    when(resultListerHelper.listResultDirsInOrder(XTS_ROOT_DIR + "/android-cts/results"))
        .thenReturn(ImmutableList.of(new File(retrySessionResultDirName)));
    when(atsSessionStub.runSession(any(), any()))
        .thenReturn(immediateFuture(AtsSessionPluginOutput.getDefaultInstance()));

    commandLine.parseArgs("retry", "--retry", "0");
    var unused = runCommand.runWithCommand(ImmutableList.of("run", "retry", "--retry", "0"));

    verify(atsSessionStub)
        .runSession(
            eq(RunCommand.RUN_COMMAND_SESSION_NAME), atsSessionPluginConfigCaptor.capture());
    com.google.devtools.mobileharness.infra.ats.console.controller.proto.SessionPluginProto
            .RunCommand
        runCmd = atsSessionPluginConfigCaptor.getValue().getRunCommand();
    assertThat(runCmd.hasRetrySessionIndex()).isFalse();
    assertThat(runCmd.getRetrySessionResultDirName()).isEqualTo(retrySessionResultDirName);
  }

  @Test
  public void showHelpMessage_success() throws Exception {
    commandLine.parseArgs("cts", "--help");
    when(commandExecutor.run(any(Command.class)))
        .thenReturn(
            """
            'cts' configuration: Setup that allows to point to a remote config and run it.

            aaa
            05-13 20:17:37 I/DeviceManager: Detected new device b
            ccc
            05-13 20:17:37 I/CommandScheduler: Received shutdown request.\
            """);
    assertThat(runCommand.showHelpMessage("cts", Path.of("/ats"))).isEqualTo(ExitCode.OK);
    verify(consoleUtil)
        .printlnStdout(
            """
            'cts' configuration: Setup that allows to point to a remote config and run it.

            aaa
            ccc\
            """);
  }

  @Test
  public void parseArgs_enableTokenSharding() throws Exception {
    when(commandHelper.getXtsType()).thenReturn("cts");
    when(atsSessionStub.runSession(any(), any()))
        .thenReturn(immediateFuture(AtsSessionPluginOutput.getDefaultInstance()));

    commandLine.parseArgs("cts", "--enable-token-sharding");
    var unused = runCommand.runWithCommand(ImmutableList.of("run", "cts"));

    verify(atsSessionStub)
        .runSession(
            eq(RunCommand.RUN_COMMAND_SESSION_NAME), atsSessionPluginConfigCaptor.capture());
    com.google.devtools.mobileharness.infra.ats.console.controller.proto.SessionPluginProto
            .RunCommand
        runCmd = atsSessionPluginConfigCaptor.getValue().getRunCommand();
    assertThat(runCmd.getEnableTokenSharding()).isTrue();
  }

  @Test
  public void parseArgs_defaultShardingMode_isRunner() throws Exception {
    when(commandHelper.getXtsType()).thenReturn("cts");
    when(atsSessionStub.runSession(any(), any()))
        .thenReturn(immediateFuture(AtsSessionPluginOutput.getDefaultInstance()));

    commandLine.parseArgs("cts");
    var unused = runCommand.runWithCommand(ImmutableList.of("run", "cts"));

    verify(atsSessionStub)
        .runSession(
            eq(RunCommand.RUN_COMMAND_SESSION_NAME), atsSessionPluginConfigCaptor.capture());
    com.google.devtools.mobileharness.infra.ats.console.controller.proto.SessionPluginProto
            .RunCommand
        runCmd = atsSessionPluginConfigCaptor.getValue().getRunCommand();
    assertThat(runCmd.getShardingMode()).isEqualTo(ShardingMode.RUNNER);
  }

  @Test
  public void parseArgs_explicitShardingModeModule() throws Exception {
    when(commandHelper.getXtsType()).thenReturn("cts");
    when(atsSessionStub.runSession(any(), any()))
        .thenReturn(immediateFuture(AtsSessionPluginOutput.getDefaultInstance()));

    commandLine.parseArgs("cts", "--sharding-mode", "module");
    var unused = runCommand.runWithCommand(ImmutableList.of("run", "cts"));

    verify(atsSessionStub)
        .runSession(
            eq(RunCommand.RUN_COMMAND_SESSION_NAME), atsSessionPluginConfigCaptor.capture());
    SessionPluginProto.RunCommand runCmd = atsSessionPluginConfigCaptor.getValue().getRunCommand();
    assertThat(runCmd.getShardingMode()).isEqualTo(ShardingMode.MODULE);
  }

  @Test
  public void parseArgs_incrementalResultReporting_flagWithoutValueIsTrue() throws Exception {
    when(commandHelper.getXtsType()).thenReturn("cts");
    when(atsSessionStub.runSession(any(), any()))
        .thenReturn(immediateFuture(AtsSessionPluginOutput.getDefaultInstance()));

    commandLine.parseArgs("cts", "--enable-incremental-result-reporting");
    var unused = runCommand.runWithCommand(ImmutableList.of("run", "cts"));

    verify(atsSessionStub)
        .runSession(
            eq(RunCommand.RUN_COMMAND_SESSION_NAME), atsSessionPluginConfigCaptor.capture());
    assertThat(
            atsSessionPluginConfigCaptor
                .getValue()
                .getRunCommand()
                .getEnableIncrementalResultReporting())
        .isTrue();
  }

  @Test
  public void parseArgs_ctsSvrTestPlan() throws Exception {
    when(commandHelper.getXtsType()).thenReturn("cts");
    when(atsSessionStub.runSession(any(), any()))
        .thenReturn(immediateFuture(AtsSessionPluginOutput.getDefaultInstance()));

    commandLine.parseArgs("cts-svr");
    var unused = runCommand.runWithCommand(ImmutableList.of("run", "cts-svr"));

    verify(atsSessionStub)
        .runSession(
            eq(RunCommand.RUN_COMMAND_SESSION_NAME), atsSessionPluginConfigCaptor.capture());
    SessionPluginProto.RunCommand runCmd = atsSessionPluginConfigCaptor.getValue().getRunCommand();
    assertThat(runCmd.getTestPlan()).isEqualTo("cts-svr");
    assertThat(runCmd.getXtsType()).isEqualTo("cts");
  }

  @Test
  public void validateCommandParameters_svrTestPlan_notSupportSubplanOption() {
    commandLine.parseArgs("cts-svr", "--subplan", "foo");

    assertThat(
            assertThrows(
                ParameterException.class, () -> runCommand.options.validateCommandParameters()))
        .hasMessageThat()
        .contains("Option '--subplan <subplan_name>' is not supported for SVR test plan");
  }

  @Test
  public void listResultsAndRetryIndexAlignment_mixedLegacyAndIncrementalSessions_alignsIndices()
      throws Exception {
    Path xtsRootDir = tempFolder.newFolder("xts_root_integration").toPath();
    Path resultsDir = Files.createDirectories(xtsRootDir.resolve("android-cts/results"));
    Path goldenCompleteRunDir =
        Path.of(RunfilesUtil.getRunfilesLocation(GOLDEN_COMPLETE_RUN_INVOCATION_RUNFILE))
            .getParent();

    // Index 0: legacy top-level XML.
    Path legacyXmlDir = Files.createDirectory(resultsDir.resolve("2026.01.01_00.00.00"));
    writeMinimalResultXml(
        legacyXmlDir.resolve("test_result.xml"),
        /* suitePlan= */ "cts",
        /* devices= */ "dev1",
        /* buildId= */ "BP1A.001",
        /* buildProduct= */ "husky",
        /* pass= */ 10,
        /* failed= */ 1,
        /* warning= */ 2,
        /* modulesDone= */ 2,
        /* modulesTotal= */ 3);

    // Excluded: empty incremental/ directory without XML.
    Files.createDirectories(
        resultsDir.resolve("2026.01.02_00.00.00").resolve(XtsConstants.INCREMENTAL_STORE_DIR_NAME));

    // Index 1: cleanly closed incremental store with test_result.xml (finished incremental run).
    Path cleanlyClosedWithXmlDir = Files.createDirectory(resultsDir.resolve("2026.01.03_00.00.00"));
    Path cleanlyClosedWithXmlStore =
        Files.createDirectory(
            cleanlyClosedWithXmlDir.resolve(XtsConstants.INCREMENTAL_STORE_DIR_NAME));
    copyDirectoryFiles(goldenCompleteRunDir, cleanlyClosedWithXmlStore);
    writeMinimalResultXml(
        cleanlyClosedWithXmlDir.resolve("test_result.xml"),
        /* suitePlan= */ "cts",
        /* devices= */ "39011FDJH000AA",
        /* buildId= */ "BP1A.005",
        /* buildProduct= */ "husky",
        /* pass= */ 1,
        /* failed= */ 1,
        /* warning= */ 0,
        /* modulesDone= */ 1,
        /* modulesTotal= */ 1);

    // Index 2: cleanly closed incremental store without XML (degrades to INTERRUPTED metadata).
    Path cleanlyClosedNoXmlDir = Files.createDirectory(resultsDir.resolve("2026.01.04_00.00.00"));
    Path cleanlyClosedNoXmlStore =
        Files.createDirectory(
            cleanlyClosedNoXmlDir.resolve(XtsConstants.INCREMENTAL_STORE_DIR_NAME));
    copyDirectoryFiles(goldenCompleteRunDir, cleanlyClosedNoXmlStore);

    // Index 3: interrupted incremental store without XML (invocation.pb only).
    Path interruptedNoXmlStore =
        Files.createDirectories(
            resultsDir
                .resolve("2026.01.05_00.00.00")
                .resolve(XtsConstants.INCREMENTAL_STORE_DIR_NAME));
    Files.copy(
        goldenCompleteRunDir.resolve(XtsConstants.INCREMENTAL_INVOCATION_FILE_NAME),
        interruptedNoXmlStore.resolve(XtsConstants.INCREMENTAL_INVOCATION_FILE_NAME));

    // Excluded: latest symlink pointing to a valid session directory.
    Files.createSymbolicLink(resultsDir.resolve("latest"), cleanlyClosedWithXmlDir);

    ConsoleUtil capturedConsoleUtil = mock(ConsoleUtil.class);
    Injector realInjector =
        Guice.createInjector(
            new ConsoleCommandTestModule(
                ServerEnvironment.of(
                    Path.of("/fake_server_binary"),
                    Path.of("/fake_java_binary"),
                    tempFolder.getRoot().toPath()),
                ImmutableMap.of("XTS_ROOT", xtsRootDir.toString(), "XTS_TYPE", "cts"),
                FlagsString.of("", ImmutableList.of())),
            new AbstractModule() {
              @Override
              protected void configure() {
                bind(ConsoleUtil.class).toInstance(capturedConsoleUtil);
              }
            });

    CommandLine listCommandLine =
        new CommandLine(ListCommand.class, new GuiceFactory(realInjector));
    listCommandLine.setExecutionExceptionHandler((exception, commandLineToUse, parseResult) -> {
      throw exception;
    });
    RunCommand realRunCommand =
        new CommandLine(RunCommand.class, new GuiceFactory(realInjector)).getCommand();

    int listExitCode = listCommandLine.execute("results");

    assertThat(listExitCode).isEqualTo(ExitCode.OK);
    ArgumentCaptor<String> stdoutCaptor = ArgumentCaptor.forClass(String.class);
    verify(capturedConsoleUtil).printlnStdout(stdoutCaptor.capture());
    String expectedTable =
        """
        Session  Pass  Fail  Warning  Modules Complete  Result Directory     Test Plan  Device serial(s)  Build ID  Product
        0        10    1     2        2 of 3            2026.01.01_00.00.00  cts        dev1              BP1A.001  husky
        1        1     1     0        1 of 1            2026.01.03_00.00.00  cts        39011FDJH000AA    BP1A.005  husky
        2        --    --    --       INTERRUPTED       2026.01.04_00.00.00  cts        39011FDJH000AA    unknown   unknown
        3        --    --    --       INTERRUPTED       2026.01.05_00.00.00  cts        39011FDJH000AA    unknown   unknown\
        """;
    assertThat(stdoutCaptor.getValue()).isEqualTo(expectedTable);

    ImmutableList<String> expectedDirNames =
        ImmutableList.of(
            "2026.01.01_00.00.00",
            "2026.01.03_00.00.00",
            "2026.01.04_00.00.00",
            "2026.01.05_00.00.00");
    String[] tableLines = stdoutCaptor.getValue().split("\n", -1);
    assertThat(tableLines).hasLength(expectedDirNames.size() + 1);
    for (int i = 0; i < expectedDirNames.size(); i++) {
      String dirName = realRunCommand.getRetrySessionResultDirName(i);
      assertThat(dirName).isEqualTo(expectedDirNames.get(i));
      assertThat(tableLines[i + 1]).contains(dirName);
    }

    assertThat(
            assertThrows(
                IllegalArgumentException.class,
                () -> realRunCommand.getRetrySessionResultDirName(4)))
        .hasMessageThat()
        .contains("[0, 4)");
  }

  private static void copyDirectoryFiles(Path sourceDir, Path targetDir) throws IOException {
    try (DirectoryStream<Path> entries = Files.newDirectoryStream(sourceDir)) {
      for (Path entry : entries) {
        if (Files.isRegularFile(entry)) {
          Files.copy(entry, targetDir.resolve(entry.getFileName()));
        }
      }
    }
  }

  private static void writeMinimalResultXml(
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
}
