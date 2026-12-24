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

package com.google.devtools.mobileharness.infra.ats.tradefed;

import static com.google.common.truth.Truth.assertThat;
import static org.junit.Assert.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.devtools.mobileharness.api.model.error.AndroidErrorId;
import com.google.devtools.mobileharness.api.model.error.MobileHarnessException;
import com.google.devtools.mobileharness.platform.android.xts.common.util.XtsChunkedTestCasesRestorer;
import com.google.devtools.mobileharness.platform.android.xts.common.util.XtsCommandUtil;
import com.google.devtools.mobileharness.platform.android.xts.common.util.XtsDirUtil;
import com.google.devtools.mobileharness.platform.android.xts.constant.XtsConstants;
import com.google.devtools.mobileharness.platform.android.xts.constant.XtsPropertyName;
import com.google.devtools.mobileharness.shared.util.file.local.LocalFileUtil;
import com.google.devtools.mobileharness.shared.util.file.local.ResUtil;
import com.google.devtools.mobileharness.shared.util.flags.core.SetFlags;
import com.google.devtools.mobileharness.shared.util.path.PathUtil;
import com.google.devtools.mobileharness.shared.util.system.SystemUtil;
import com.google.wireless.qa.mobileharness.shared.api.device.Device;
import com.google.wireless.qa.mobileharness.shared.constant.Dimension;
import com.google.wireless.qa.mobileharness.shared.model.job.JobInfo;
import com.google.wireless.qa.mobileharness.shared.model.job.JobLocator;
import com.google.wireless.qa.mobileharness.shared.model.job.TestInfo;
import com.google.wireless.qa.mobileharness.shared.proto.Job.JobType;
import com.google.wireless.qa.mobileharness.shared.proto.spec.driver.TradefedTestDriverSpec;
import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.junit.runners.JUnit4;
import org.mockito.Mock;
import org.mockito.junit.MockitoJUnit;
import org.mockito.junit.MockitoRule;

@RunWith(JUnit4.class)
public final class XtsRunStrategyTest {

  private static final String XTS_TYPE = "cts";
  private static final String ANDROID_XTS_ZIP = "/path/to/android-chunked-cts.zip";
  private static final String SESSION_ID = "test_session_id";

  @Rule public final MockitoRule mocks = MockitoJUnit.rule();
  @Rule public final SetFlags flags = new SetFlags();
  @Rule public final TemporaryFolder tmpFolder = new TemporaryFolder();

  @Mock private LocalFileUtil localFileUtil;
  @Mock private ResUtil resUtil;
  @Mock private SystemUtil systemUtil;
  @Mock private XtsCommandUtil xtsCommandUtil;
  @Mock private XtsChunkedTestCasesRestorer xtsChunkedTestCasesRestorer;
  @Mock private Device device;

  private TestInfo testInfo;
  private XtsRunStrategy xtsRunStrategy;

  @Before
  public void setUp() throws Exception {
    flags.set("public_dir", tmpFolder.newFolder("public_dir").getAbsolutePath());
    flags.set("tmp_dir_root", tmpFolder.newFolder("tmp_dir_root").getAbsolutePath());
    JobInfo jobInfo =
        JobInfo.newBuilder()
            .setLocator(new JobLocator("job_id", "job_name"))
            .setType(
                JobType.newBuilder()
                    .setDevice("AndroidRealDevice")
                    .setDriver("TradefedTest")
                    .build())
            .build();
    testInfo = jobInfo.tests().add("test_id", "test_name");
    xtsRunStrategy =
        new XtsRunStrategy(
            localFileUtil,
            resUtil,
            systemUtil,
            Clock.fixed(Instant.ofEpochMilli(1000L), ZoneId.systemDefault()),
            XTS_TYPE,
            xtsCommandUtil,
            xtsChunkedTestCasesRestorer);
  }

  @Test
  public void getXtsRootDir_xtsRootDirInSpec_doesNotRestore() throws Exception {
    TradefedTestDriverSpec spec =
        TradefedTestDriverSpec.newBuilder().setXtsRootDir("/path/to/xts_root_dir").build();

    Path xtsRootDir = xtsRunStrategy.getXtsRootDir(spec, testInfo);

    assertThat(xtsRootDir).isEqualTo(Path.of("/path/to/xts_root_dir"));
    // The client which set xts_root_dir has already restored the test cases if needed.
    verify(xtsChunkedTestCasesRestorer, never()).restoreTestCases(anyString(), anyString());
  }

  @Test
  public void getXtsRootDir_androidXtsZipInSpec_unzipsAndRestores() throws Exception {
    TradefedTestDriverSpec spec =
        TradefedTestDriverSpec.newBuilder().setAndroidXtsZip(ANDROID_XTS_ZIP).build();
    String expectedUnzippedPath =
        PathUtil.join(testInfo.getTmpFileDir(), ANDROID_XTS_ZIP.replace('.', '_') + "_unzipped");

    Path xtsRootDir = xtsRunStrategy.getXtsRootDir(spec, testInfo);

    assertThat(xtsRootDir).isEqualTo(Path.of(expectedUnzippedPath));
    verify(localFileUtil)
        .unzipFile(ANDROID_XTS_ZIP, expectedUnzippedPath, Duration.ofHours(2L), null);
    verify(xtsChunkedTestCasesRestorer).restoreTestCases(expectedUnzippedPath, XTS_TYPE);
  }

  @Test
  public void getXtsRootDir_restoreFailed_propagatesRestoreError() throws Exception {
    TradefedTestDriverSpec spec =
        TradefedTestDriverSpec.newBuilder().setAndroidXtsZip(ANDROID_XTS_ZIP).build();
    doThrow(
            new MobileHarnessException(
                AndroidErrorId.XTS_RESTORE_CHUNKED_TEST_CASES_ERROR, "restore failed"))
        .when(xtsChunkedTestCasesRestorer)
        .restoreTestCases(anyString(), anyString());

    MobileHarnessException exception =
        assertThrows(
            MobileHarnessException.class, () -> xtsRunStrategy.getXtsRootDir(spec, testInfo));

    // The restore error must not be masked as an unzip failure.
    assertThat(exception.getErrorId())
        .isEqualTo(AndroidErrorId.XTS_RESTORE_CHUNKED_TEST_CASES_ERROR);
  }

  @Test
  public void getXtsRootDir_neitherXtsRootDirNorZip_throws() throws Exception {
    MobileHarnessException exception =
        assertThrows(
            MobileHarnessException.class,
            () ->
                xtsRunStrategy.getXtsRootDir(
                    TradefedTestDriverSpec.getDefaultInstance(), testInfo));

    assertThat(exception.getErrorId())
        .isEqualTo(AndroidErrorId.XTS_TRADEFED_GET_XTS_ROOT_DIR_ERROR);
    verify(localFileUtil, never()).unzipFile(anyString(), anyString(), any(Duration.class), any());
  }

  @Test
  public void getXtsRootDir_unzipCacheEnabled_returnsExpectedUnzippedPath() throws Exception {
    flags.set("ats_xts_unzip_cache_enabled", "true");
    TradefedTestDriverSpec spec =
        TradefedTestDriverSpec.newBuilder().setAndroidXtsZip(ANDROID_XTS_ZIP).build();
    String expectedUnzippedPath =
        PathUtil.join(testInfo.getTmpFileDir(), ANDROID_XTS_ZIP.replace('.', '_') + "_unzipped");

    Path xtsRootDir = xtsRunStrategy.getXtsRootDir(spec, testInfo);

    assertThat(xtsRootDir).isEqualTo(Path.of(expectedUnzippedPath));
  }

  @Test
  public void getXtsRootDir_unzipCacheEnabled_unzipsWithWorkerTimeoutAndRestores()
      throws Exception {
    flags.set("ats_xts_unzip_cache_enabled", "true");
    TradefedTestDriverSpec spec =
        TradefedTestDriverSpec.newBuilder().setAndroidXtsZip(ANDROID_XTS_ZIP).build();
    String expectedUnzippedPath =
        PathUtil.join(testInfo.getTmpFileDir(), ANDROID_XTS_ZIP.replace('.', '_') + "_unzipped");

    Path unused = xtsRunStrategy.getXtsRootDir(spec, testInfo);

    verify(localFileUtil)
        .unzipFile(eq(ANDROID_XTS_ZIP), anyString(), eq(Duration.ofHours(2L)), eq(""));
    verify(localFileUtil).linkFileOrDir(anyString(), eq(expectedUnzippedPath));
    verify(xtsChunkedTestCasesRestorer).restoreTestCases(anyString(), eq(XTS_TYPE));
  }

  @Test
  public void cleanUp_unzipCacheEnabled_removesTestUnzippedSymlinkAndPreservesCacheDir()
      throws Exception {
    flags.set("ats_xts_unzip_cache_enabled", "true");
    LocalFileUtil realFileUtil = spy(new LocalFileUtil());
    doReturn("unzipped")
        .when(realFileUtil)
        .unzipFile(anyString(), anyString(), any(Duration.class), anyString());
    XtsRunStrategy strategyWithRealFs =
        new XtsRunStrategy(
            realFileUtil,
            resUtil,
            systemUtil,
            Clock.fixed(Instant.ofEpochMilli(1000L), ZoneId.systemDefault()),
            XTS_TYPE,
            xtsCommandUtil,
            xtsChunkedTestCasesRestorer);
    TradefedTestDriverSpec spec =
        TradefedTestDriverSpec.newBuilder().setAndroidXtsZip(ANDROID_XTS_ZIP).build();
    Path xtsRootDir = strategyWithRealFs.getXtsRootDir(spec, testInfo);
    Path cachedDir = realFileUtil.getFileOrDirRealPath(xtsRootDir);

    strategyWithRealFs.cleanUp(testInfo);

    assertThat(realFileUtil.isFileOrDirExist(xtsRootDir)).isFalse();
    assertThat(realFileUtil.isDirExist(cachedDir)).isTrue();
  }

  @Test
  public void getXtsRootDir_unzipCacheEnabledAndRestoreFailed_propagatesRestoreError()
      throws Exception {
    flags.set("ats_xts_unzip_cache_enabled", "true");
    TradefedTestDriverSpec spec =
        TradefedTestDriverSpec.newBuilder().setAndroidXtsZip(ANDROID_XTS_ZIP).build();
    doThrow(
            new MobileHarnessException(
                AndroidErrorId.XTS_RESTORE_CHUNKED_TEST_CASES_ERROR, "restore failed"))
        .when(xtsChunkedTestCasesRestorer)
        .restoreTestCases(anyString(), anyString());

    MobileHarnessException exception =
        assertThrows(
            MobileHarnessException.class, () -> xtsRunStrategy.getXtsRootDir(spec, testInfo));

    assertThat(exception.getErrorId())
        .isEqualTo(AndroidErrorId.XTS_RESTORE_CHUNKED_TEST_CASES_ERROR);
  }

  @Test
  public void getEnvironment_cloudOrchestrationJitEmulator_doesNotSetTfGlobalConfig()
      throws Exception {
    flags.set("noop_jit_emulator", "false");
    flags.set("tradefed_host_config", "/path/to/host-config.xml");
    when(device.hasDimension(Dimension.Name.DEVICE_CLASS_NAME, "AndroidJitEmulator"))
        .thenReturn(true);

    ImmutableMap<String, String> environment =
        xtsRunStrategy.getEnvironment(
            Path.of("/path/to/work_dir"),
            TradefedTestDriverSpec.getDefaultInstance(),
            device,
            "/path/to/env");

    assertThat(environment).doesNotContainKey("TF_GLOBAL_CONFIG");
  }

  @Test
  public void getEnvironment_tradefedManagedJitEmulator_setsTfGlobalConfig() throws Exception {
    flags.set("noop_jit_emulator", "true");
    flags.set("tradefed_host_config", "/path/to/host-config.xml");
    when(device.hasDimension(Dimension.Name.DEVICE_CLASS_NAME, "AndroidJitEmulator"))
        .thenReturn(true);

    ImmutableMap<String, String> environment =
        xtsRunStrategy.getEnvironment(
            Path.of("/path/to/work_dir"),
            TradefedTestDriverSpec.getDefaultInstance(),
            device,
            "/path/to/env");

    assertThat(environment).containsEntry("TF_GLOBAL_CONFIG", "/path/to/host-config.xml");
  }

  @Test
  public void setUpWorkDir_staticXtsJobWithJobProperty_linksNonDownloadedModulesAndStaticDeps()
      throws Exception {
    Path xtsRootDir =
        createBundledTestCases(
            "CtsStaticModule",
            "CtsAppSearchHostTestCases",
            "CtsRangingTestCases",
            "lib",
            "lib64",
            "net-tests-utils-host-common");
    stubStaticMctsList("CtsAppSearchHostTestCases");
    setUpDynamicDownloadJob(XtsConstants.STATIC_XTS_JOB_NAME);
    // Regression test for b/592395411: CtsAppSearchHostTestCases is only in the static MCTS list,
    // so it must be linked into STATIC_XTS when absent from the downloaded list. lib, lib64, and
    // net-tests-utils-host-common must stay linked in STATIC_XTS even if listed.
    testInfo
        .jobInfo()
        .properties()
        .add(
            XtsConstants.XTS_DYNAMIC_DOWNLOAD_TEST_MODULES_PROPERTY_KEY,
            "CtsRangingTestCases,lib,lib64,net-tests-utils-host-common");

    ImmutableMap<String, Path> testCaseLinks = setUpWorkDirAndGetTestCaseLinks(xtsRootDir);

    assertThat(testCaseLinks.keySet())
        .containsExactly(
            "CtsStaticModule",
            "CtsAppSearchHostTestCases",
            "lib",
            "lib64",
            "net-tests-utils-host-common");
  }

  @Test
  public void
      setUpWorkDir_dynamicMctsJobWithJobProperty_linksDownloadedModulesAndOverridesTestProp()
          throws Exception {
    Path xtsRootDir =
        createBundledTestCases(
            "CtsRangingTestCases",
            "CtsDownloadedMissingModule",
            "CtsDeviceInfo",
            "CtsAppSearchHostTestCases");
    stubStaticMctsList("CtsAppSearchHostTestCases");
    setUpDynamicDownloadJob(XtsConstants.DYNAMIC_MCTS_JOB_NAME);
    Path downloadedTestCasesDir =
        createDownloadedTestCases("CtsRangingTestCases", "CtsTestPropOnlyModule");
    testInfo
        .jobInfo()
        .properties()
        .add(
            XtsConstants.XTS_DYNAMIC_DOWNLOAD_TEST_MODULES_PROPERTY_KEY,
            "CtsRangingTestCases,CtsDownloadedMissingModule");
    testInfo
        .properties()
        .add(XtsConstants.XTS_DYNAMIC_DOWNLOAD_TEST_MODULES_PROPERTY_KEY, "CtsTestPropOnlyModule");

    ImmutableMap<String, Path> testCaseLinks = setUpWorkDirAndGetTestCaseLinks(xtsRootDir);

    // Job property takes precedence over the test property and static list; missing modules fall
    // back to bundled test cases, and dynamic job dependencies (CtsDeviceInfo) are included.
    Path bundledTestCasesDir = XtsDirUtil.getXtsTestCasesDir(xtsRootDir, XTS_TYPE);
    assertThat(testCaseLinks)
        .containsExactly(
            "CtsRangingTestCases",
            downloadedTestCasesDir.resolve("CtsRangingTestCases").toRealPath(),
            "CtsDownloadedMissingModule",
            bundledTestCasesDir.resolve("CtsDownloadedMissingModule").toRealPath(),
            "CtsDeviceInfo",
            bundledTestCasesDir.resolve("CtsDeviceInfo").toRealPath());
  }

  @Test
  public void setUpWorkDir_staticXtsJobWithoutProperty_fallsBackToStaticMctsList()
      throws Exception {
    Path xtsRootDir = createBundledTestCases("CtsStaticModule", "CtsStaticListModule");
    stubStaticMctsList("CtsStaticListModule");
    setUpDynamicDownloadJob(XtsConstants.STATIC_XTS_JOB_NAME);

    ImmutableMap<String, Path> testCaseLinks = setUpWorkDirAndGetTestCaseLinks(xtsRootDir);

    assertThat(testCaseLinks.keySet()).containsExactly("CtsStaticModule");
  }

  @Test
  public void setUpWorkDir_dynamicMctsJobWithOnlyTestProperty_usesTestProperty() throws Exception {
    Path xtsRootDir = createBundledTestCases("CtsStaticListModule");
    setUpDynamicDownloadJob(XtsConstants.DYNAMIC_MCTS_JOB_NAME);
    Path downloadedTestCasesDir = createDownloadedTestCases("CtsDownloadedModule");
    testInfo
        .properties()
        .add(XtsConstants.XTS_DYNAMIC_DOWNLOAD_TEST_MODULES_PROPERTY_KEY, "CtsDownloadedModule");

    ImmutableMap<String, Path> testCaseLinks = setUpWorkDirAndGetTestCaseLinks(xtsRootDir);

    assertThat(testCaseLinks)
        .containsExactly(
            "CtsDownloadedModule",
            downloadedTestCasesDir.resolve("CtsDownloadedModule").toRealPath());
  }

  @Test
  public void setUpWorkDir_dynamicMctsJob_linksDownloadedLibDirsWithBundledFallback()
      throws Exception {
    Path xtsRootDir = createBundledTestCases("CtsRangingTestCases", "lib", "lib64");
    setUpDynamicDownloadJob(XtsConstants.DYNAMIC_MCTS_JOB_NAME);
    Path downloadedTestCasesDir = createDownloadedTestCases("CtsRangingTestCases", "lib");
    // XtsJobCreator strips lib and lib64 from the job property.
    testInfo
        .jobInfo()
        .properties()
        .add(XtsConstants.XTS_DYNAMIC_DOWNLOAD_TEST_MODULES_PROPERTY_KEY, "CtsRangingTestCases");

    ImmutableMap<String, Path> testCaseLinks = setUpWorkDirAndGetTestCaseLinks(xtsRootDir);

    // The downloaded lib dir is linked, and lib64 falls back to the bundled one.
    Path bundledTestCasesDir = XtsDirUtil.getXtsTestCasesDir(xtsRootDir, XTS_TYPE);
    assertThat(testCaseLinks)
        .containsExactly(
            "CtsRangingTestCases",
            downloadedTestCasesDir.resolve("CtsRangingTestCases").toRealPath(),
            "lib",
            downloadedTestCasesDir.resolve("lib").toRealPath(),
            "lib64",
            bundledTestCasesDir.resolve("lib64").toRealPath());
  }

  @Test
  public void setUpWorkDir_dynamicMctsJobWithDownloadedJdk_linksDownloadedJdk() throws Exception {
    Path xtsRootDir = createBundledTestCases("CtsRangingTestCases");
    Files.createDirectories(XtsDirUtil.getXtsJdkDir(xtsRootDir, XTS_TYPE));
    setUpDynamicDownloadJob(XtsConstants.DYNAMIC_MCTS_JOB_NAME);
    Path downloadedJdkDir = XtsDirUtil.getXtsDynamicDownloadJdkDir(SESSION_ID);
    Files.createDirectories(downloadedJdkDir);
    testInfo
        .jobInfo()
        .properties()
        .add(XtsConstants.XTS_DYNAMIC_DOWNLOAD_TEST_MODULES_PROPERTY_KEY, "CtsRangingTestCases");

    Path workDir = setUpWorkDirWithRealFs(xtsRootDir);

    assertThat(Files.readSymbolicLink(XtsDirUtil.getXtsJdkDir(workDir, XTS_TYPE)))
        .isEqualTo(downloadedJdkDir);
  }

  @Test
  public void setUpWorkDir_dynamicMctsJobWithoutDownloadedJdk_fallsBackToBundledJdk()
      throws Exception {
    Path xtsRootDir = createBundledTestCases("CtsRangingTestCases");
    Path bundledJdkDir = XtsDirUtil.getXtsJdkDir(xtsRootDir, XTS_TYPE);
    Files.createDirectories(bundledJdkDir);
    setUpDynamicDownloadJob(XtsConstants.DYNAMIC_MCTS_JOB_NAME);
    testInfo
        .jobInfo()
        .properties()
        .add(XtsConstants.XTS_DYNAMIC_DOWNLOAD_TEST_MODULES_PROPERTY_KEY, "CtsRangingTestCases");

    Path workDir = setUpWorkDirWithRealFs(xtsRootDir);

    assertThat(Files.readSymbolicLink(XtsDirUtil.getXtsJdkDir(workDir, XTS_TYPE)))
        .isEqualTo(bundledJdkDir);
  }

  /** Creates bundled xTS test case directories and returns the xTS root dir. */
  private Path createBundledTestCases(String... testCases) throws IOException {
    Path xtsRootDir = tmpFolder.newFolder("xts_root").toPath();
    Path testCasesDir = XtsDirUtil.getXtsTestCasesDir(xtsRootDir, XTS_TYPE);
    for (String testCase : testCases) {
      Files.createDirectories(testCasesDir.resolve(testCase));
    }
    return xtsRootDir;
  }

  /**
   * Creates dynamically downloaded MCTS test case directories and returns their parent dir. Call
   * after {@link #setUpDynamicDownloadJob}, which sets the dynamic download root dir.
   */
  private static Path createDownloadedTestCases(String... testCases) throws IOException {
    Path testCasesDir = XtsDirUtil.getXtsDynamicDownloadTestCasesDir(SESSION_ID);
    for (String testCase : testCases) {
      Files.createDirectories(testCasesDir.resolve(testCase));
    }
    return testCasesDir;
  }

  private void stubStaticMctsList(String... modules) throws Exception {
    Path staticMctsListFile = tmpFolder.newFile("mcts_list.txt").toPath();
    Files.write(staticMctsListFile, ImmutableList.copyOf(modules));
    when(resUtil.getResourceFile(any(), anyString())).thenReturn(staticMctsListFile.toString());
  }

  private void setUpDynamicDownloadJob(String jobName) throws Exception {
    flags.set("xts_res_dir_root", tmpFolder.newFolder("xts_res_dir_root").getAbsolutePath());
    testInfo.jobInfo().properties().add(XtsConstants.IS_XTS_DYNAMIC_DOWNLOAD_ENABLED, "true");
    testInfo.jobInfo().properties().add(XtsConstants.XTS_JOB_NAME, jobName);
    testInfo.jobInfo().properties().add(XtsPropertyName.Job.SESSION_ID, SESSION_ID);
  }

  /** Sets up the Tradefed work dir with a real file system and returns the work dir path. */
  private Path setUpWorkDirWithRealFs(Path xtsRootDir) throws Exception {
    XtsRunStrategy strategyWithRealFs =
        new XtsRunStrategy(
            new LocalFileUtil(),
            resUtil,
            systemUtil,
            Clock.fixed(Instant.ofEpochMilli(1000L), ZoneId.systemDefault()),
            XTS_TYPE,
            xtsCommandUtil,
            xtsChunkedTestCasesRestorer);
    Path workDir = tmpFolder.newFolder("work_dir").toPath();

    strategyWithRealFs.setUpWorkDir(
        TradefedTestDriverSpec.newBuilder().setXtsRootDir(xtsRootDir.toString()).build(),
        workDir,
        testInfo);
    return workDir;
  }

  /**
   * Sets up the Tradefed work dir with a real file system, and returns the test case links in it,
   * keyed by name, with the real paths of their targets.
   */
  private ImmutableMap<String, Path> setUpWorkDirAndGetTestCaseLinks(Path xtsRootDir)
      throws Exception {
    Path workDir = setUpWorkDirWithRealFs(xtsRootDir);

    ImmutableMap.Builder<String, Path> testCaseLinks = ImmutableMap.builder();
    try (DirectoryStream<Path> links =
        Files.newDirectoryStream(XtsDirUtil.getXtsTestCasesDir(workDir, XTS_TYPE))) {
      for (Path link : links) {
        testCaseLinks.put(link.getFileName().toString(), link.toRealPath());
      }
    }
    return testCaseLinks.buildOrThrow();
  }
}
