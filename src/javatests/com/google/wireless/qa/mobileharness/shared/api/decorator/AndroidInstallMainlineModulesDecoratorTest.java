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

package com.google.wireless.qa.mobileharness.shared.api.decorator;

import static com.google.common.truth.Truth.assertThat;
import static org.junit.Assert.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;
import com.google.common.collect.ImmutableSetMultimap;
import com.google.devtools.mobileharness.api.model.error.AndroidErrorId;
import com.google.devtools.mobileharness.api.model.error.MobileHarnessException;
import com.google.devtools.mobileharness.api.model.job.in.Files;
import com.google.devtools.mobileharness.platform.android.lightning.bundletool.Bundletool;
import com.google.devtools.mobileharness.platform.android.lightning.bundletool.ExtractApksArgs;
import com.google.devtools.mobileharness.platform.android.lightning.bundletool.GetDeviceSpecArgs;
import com.google.devtools.mobileharness.platform.android.lightning.bundletool.JavaSystemProperties;
import com.google.devtools.mobileharness.platform.android.lightning.systemstate.SystemStateManager;
import com.google.devtools.mobileharness.platform.android.packagemanager.AndroidPackageManagerUtil;
import com.google.devtools.mobileharness.platform.android.packagemanager.PackageInfo;
import com.google.devtools.mobileharness.shared.util.file.local.LocalFileUtil;
import com.google.devtools.mobileharness.shared.util.path.PathUtil;
import com.google.wireless.qa.mobileharness.shared.api.device.Device;
import com.google.wireless.qa.mobileharness.shared.api.driver.Driver;
import com.google.wireless.qa.mobileharness.shared.model.allocation.Allocation;
import com.google.wireless.qa.mobileharness.shared.model.job.JobInfo;
import com.google.wireless.qa.mobileharness.shared.model.job.JobLocator;
import com.google.wireless.qa.mobileharness.shared.model.job.TestInfo;
import com.google.wireless.qa.mobileharness.shared.model.job.TestLocator;
import com.google.wireless.qa.mobileharness.shared.model.job.in.Params;
import com.google.wireless.qa.mobileharness.shared.model.job.in.ParamsJobSpec;
import com.google.wireless.qa.mobileharness.shared.model.job.out.Log;
import com.google.wireless.qa.mobileharness.shared.model.job.out.Timing;
import com.google.wireless.qa.mobileharness.shared.model.lab.DeviceLocator;
import com.google.wireless.qa.mobileharness.shared.proto.Job.JobType;
import com.google.wireless.qa.mobileharness.shared.proto.spec.decorator.AndroidInstallMainlineModulesDecoratorSpec;
import java.io.File;
import java.nio.file.Path;
import java.time.Duration;
import java.util.SortedSet;
import java.util.TreeSet;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.junit.runners.JUnit4;
import org.mockito.Mock;
import org.mockito.junit.MockitoJUnit;
import org.mockito.junit.MockitoRule;

/** Tests for {@link AndroidInstallMainlineModulesDecorator}. */
@RunWith(JUnit4.class)
public final class AndroidInstallMainlineModulesDecoratorTest {

  public static final String TAG_BUNDLETOOL = "bundletool";
  @Rule public final MockitoRule mocks = MockitoJUnit.rule();
  @Rule public final TemporaryFolder tmpFolder = new TemporaryFolder();

  private static final String TEST_GEN_DIR = "/usr/local/test/gen/";
  private static final String TEST_TMP_DIR = "/usr/local/test/tmp/";
  private static final String PROVIDED_BUNDLETOOL_PATH = "/usr/local/bundletool.jar";
  private static final String DEVICE_ID = "device_id";
  private static final String MODULE_1 = "/usr/local/module1.apks";
  private static final String MODULE_2 = "/usr/local/module2.apks";
  private static final ImmutableList<String> APKS_FOR_MODULE_1 =
      ImmutableList.of(
          PathUtil.join(TEST_GEN_DIR, "module1.apks", "base1.apk"),
          PathUtil.join(TEST_GEN_DIR, "module1.apks", "base2.apk"));
  private static final ImmutableList<String> APKS_FOR_MODULE_2 =
      ImmutableList.of(PathUtil.join(TEST_GEN_DIR, "module2.apk", "base.apex"));
  private static final ImmutableSet<String> MODULES = ImmutableSet.of(MODULE_1, MODULE_2);
  private static final ImmutableList<String> ALL_APKS =
      new ImmutableList.Builder<String>()
          .addAll(APKS_FOR_MODULE_1)
          .addAll(APKS_FOR_MODULE_2)
          .build();

  private final Log log = new Log(new Timing());

  @Mock private Driver driver;
  @Mock private Device device;
  @Mock private TestInfo testInfo;
  @Mock private JobInfo jobInfo;
  @Mock private Files files;
  @Mock private LocalFileUtil localFileUtil;
  @Mock private AndroidPackageManagerUtil androidPackageManagerUtil;
  @Mock private SystemStateManager systemStateManager;
  @Mock private Bundletool bundletool;

  private AndroidInstallMainlineModulesDecorator decorator;
  private Params params;

  @Before
  public void setUp() throws Exception {
    params = new Params(null);

    when(testInfo.jobInfo()).thenReturn(jobInfo);
    when(testInfo.getGenFileDir()).thenReturn(TEST_GEN_DIR);
    when(testInfo.getTmpFileDir()).thenReturn(TEST_TMP_DIR);
    when(testInfo.log()).thenReturn(log);
    when(jobInfo.inputFiles()).thenReturn(files);
    when(jobInfo.params()).thenReturn(params);
    when(driver.getDevice()).thenReturn(device);
    when(device.getDeviceControlId()).thenReturn(DEVICE_ID);
    when(files.isTagNotEmpty(TAG_BUNDLETOOL)).thenReturn(true);
    when(files.getSingle(TAG_BUNDLETOOL)).thenReturn(PROVIDED_BUNDLETOOL_PATH);
    when(files.get("mainline_modules")).thenReturn(MODULES);
    when(localFileUtil.listFilePaths(PathUtil.join(TEST_GEN_DIR, "module1.apks"), true))
        .thenReturn(APKS_FOR_MODULE_1);
    when(localFileUtil.listFilePaths(PathUtil.join(TEST_GEN_DIR, "module2.apks"), true))
        .thenReturn(APKS_FOR_MODULE_2);
    when(bundletool.withCustomBundletoolJar(Path.of(PROVIDED_BUNDLETOOL_PATH)))
        .thenReturn(bundletool);

    decorator =
        new AndroidInstallMainlineModulesDecorator(
            driver,
            testInfo,
            localFileUtil,
            androidPackageManagerUtil,
            systemStateManager,
            bundletool);
    when(jobInfo.combinedSpec(decorator, DEVICE_ID))
        .thenAnswer(invocation ->
            new ParamsJobSpec(params).getSpec(AndroidInstallMainlineModulesDecoratorSpec.class));
  }

  @Test
  public void run_needReboot() throws Exception {
    decorator.run(testInfo);

    verify(bundletool)
        .getDeviceSpec(
            GetDeviceSpecArgs.builder()
                .setDeviceId(DEVICE_ID)
                .setOutput(Path.of(TEST_GEN_DIR, "device-spec.json"))
                .build(),
            JavaSystemProperties.builder().setJavaTmpDir(Path.of(TEST_TMP_DIR)).build());
    verify(bundletool)
        .extractApks(
            ExtractApksArgs.builder()
                .setApks(Path.of(MODULE_1))
                .setOutputDir(Path.of(TEST_GEN_DIR, "module1.apks"))
                .setDeviceSpec(Path.of(TEST_GEN_DIR, "device-spec.json"))
                .build(),
            JavaSystemProperties.builder().setJavaTmpDir(Path.of(TEST_TMP_DIR)).build());
    verify(bundletool)
        .extractApks(
            ExtractApksArgs.builder()
                .setApks(Path.of(MODULE_2))
                .setOutputDir(Path.of(TEST_GEN_DIR, "module2.apks"))
                .setDeviceSpec(Path.of(TEST_GEN_DIR, "device-spec.json"))
                .build(),
            JavaSystemProperties.builder().setJavaTmpDir(Path.of(TEST_TMP_DIR)).build());
    verify(androidPackageManagerUtil)
        .installMultiPackage(DEVICE_ID, ALL_APKS, Duration.ofSeconds(2), Duration.ofMinutes(6));
    verify(systemStateManager).reboot(device, log, null);
  }

  @Test
  public void run_noNeedReboot() throws Exception {
    params.add("reboot_after_installation", "false");

    decorator.run(testInfo);

    verify(systemStateManager, never()).reboot(device, log, null);
  }

  @Test
  public void run_verifyWaitForStagedSessionReadyTimeout() throws Exception {
    params.add("wait_for_staged_session_ready_ms", "3000");

    decorator.run(testInfo);

    verify(androidPackageManagerUtil)
        .installMultiPackage(DEVICE_ID, ALL_APKS, Duration.ofSeconds(3), Duration.ofMinutes(6));
  }

  @Test
  public void run_verifyInstallMultiPackageTimeout() throws Exception {
    params.add("install_multi_package_timeout_min", "10");

    decorator.run(testInfo);

    verify(androidPackageManagerUtil)
        .installMultiPackage(DEVICE_ID, ALL_APKS, Duration.ofSeconds(2), Duration.ofMinutes(10));
  }

  @Test
  public void run_usePackagedBundleToolIfBundletoolTagIsMissing() throws Exception {
    when(files.isTagNotEmpty(TAG_BUNDLETOOL)).thenReturn(false);

    decorator.run(testInfo);

    verify(bundletool, never()).withCustomBundletoolJar(any());
    verify(bundletool)
        .getDeviceSpec(
            GetDeviceSpecArgs.builder()
                .setOutput(Path.of(TEST_GEN_DIR, "device-spec.json"))
                .setDeviceId(DEVICE_ID)
                .build(),
            JavaSystemProperties.builder().setJavaTmpDir(Path.of(TEST_TMP_DIR)).build());
  }

  @Test
  public void run_installationVerification() throws Exception {
    params.add("verify_installation", "true");

    SortedSet<PackageInfo> packageInfoSet = new TreeSet<>();
    packageInfoSet.add(
        PackageInfo.builder()
            .setPackageName("base1")
            .setVersionCode(123)
            .setSourceDir("/data/apex/decompressed/base1@123.decompressed.apk")
            .build());
    packageInfoSet.add(
        PackageInfo.builder()
            .setPackageName("base2")
            .setVersionCode(124)
            .setSourceDir("/data/apex/decompressed/base2@124.decompressed.apk")
            .build());
    packageInfoSet.add(
        PackageInfo.builder()
            .setPackageName("base")
            .setVersionCode(125)
            .setSourceDir("/data/apex/decompressed/base@125.decompressed.apex")
            .build());

    when(androidPackageManagerUtil.listApexPackageInfos(DEVICE_ID)).thenReturn(packageInfoSet);

    when(androidPackageManagerUtil.getApkPackageName("/usr/local/test/gen/module1.apks/base1.apk"))
        .thenReturn("base1");
    when(androidPackageManagerUtil.getApkVersionCode("/usr/local/test/gen/module1.apks/base1.apk"))
        .thenReturn(123);

    when(androidPackageManagerUtil.getApkPackageName("/usr/local/test/gen/module1.apks/base2.apk"))
        .thenReturn("base2");
    when(androidPackageManagerUtil.getApkVersionCode("/usr/local/test/gen/module1.apks/base2.apk"))
        .thenReturn(124);

    when(androidPackageManagerUtil.getApkPackageName("/usr/local/test/gen/module2.apk/base.apex"))
        .thenReturn("base");
    when(androidPackageManagerUtil.getApkVersionCode("/usr/local/test/gen/module2.apk/base.apex"))
        .thenReturn(125);

    decorator.run(testInfo);

    verify(androidPackageManagerUtil).listApexPackageInfos(DEVICE_ID);
    verify(androidPackageManagerUtil)
        .getApkPackageName("/usr/local/test/gen/module1.apks/base1.apk");
    verify(androidPackageManagerUtil)
        .getApkVersionCode("/usr/local/test/gen/module1.apks/base1.apk");
    verify(androidPackageManagerUtil)
        .getApkPackageName("/usr/local/test/gen/module1.apks/base2.apk");
    verify(androidPackageManagerUtil)
        .getApkVersionCode("/usr/local/test/gen/module1.apks/base2.apk");
    verify(androidPackageManagerUtil)
        .getApkPackageName("/usr/local/test/gen/module2.apk/base.apex");
    verify(androidPackageManagerUtil)
        .getApkVersionCode("/usr/local/test/gen/module2.apk/base.apex");
  }

  @Test
  public void run_installationVerification_packageNotInstalledInDataFolder() throws Exception {
    params.add("verify_installation", "true");

    SortedSet<PackageInfo> packageInfoSet = new TreeSet<>();
    packageInfoSet.add(
        PackageInfo.builder()
            .setPackageName("base1")
            .setVersionCode(123)
            .setSourceDir("/data/apex/decompressed/base1@123.decompressed.apk")
            .build());
    packageInfoSet.add(
        PackageInfo.builder()
            .setPackageName("base2")
            .setVersionCode(124)
            .setSourceDir("/data/apex/decompressed/base2@124.decompressed.apk")
            .build());
    packageInfoSet.add(
        PackageInfo.builder()
            .setPackageName("base")
            .setVersionCode(125)
            .setSourceDir("/system/apex/decompressed/base@125.decompressed.apex")
            .build());

    when(androidPackageManagerUtil.listApexPackageInfos(DEVICE_ID)).thenReturn(packageInfoSet);

    when(androidPackageManagerUtil.getApkPackageName("/usr/local/test/gen/module1.apks/base1.apk"))
        .thenReturn("base1");
    when(androidPackageManagerUtil.getApkVersionCode("/usr/local/test/gen/module1.apks/base1.apk"))
        .thenReturn(123);

    when(androidPackageManagerUtil.getApkPackageName("/usr/local/test/gen/module1.apks/base2.apk"))
        .thenReturn("base2");
    when(androidPackageManagerUtil.getApkVersionCode("/usr/local/test/gen/module1.apks/base2.apk"))
        .thenReturn(124);

    when(androidPackageManagerUtil.getApkPackageName("/usr/local/test/gen/module2.apk/base.apex"))
        .thenReturn("base");
    when(androidPackageManagerUtil.getApkVersionCode("/usr/local/test/gen/module2.apk/base.apex"))
        .thenReturn(125);

    MobileHarnessException exception =
        assertThrows(MobileHarnessException.class, () -> decorator.run(testInfo));

    assertThat(exception.getErrorId())
        .isEqualTo(AndroidErrorId.ANDROID_INSTALL_MAINLINE_MODULES_DECORATOR_INSTALL_FAILURE);
    assertThat(exception)
        .hasMessageThat()
        .contains(
            "Failed to install mainline modules: [Package: base is not installed in /data folder."
                + " Installed in /system/apex/decompressed/base@125.decompressed.apex]");
  }

  @Test
  public void run_installationVerification_versionCodeNotMatch() throws Exception {
    params.add("verify_installation", "true");

    SortedSet<PackageInfo> packageInfoSet = new TreeSet<>();
    packageInfoSet.add(
        PackageInfo.builder()
            .setPackageName("base1")
            .setVersionCode(123)
            .setSourceDir("/data/apex/decompressed/base1@123.decompressed.apk")
            .build());
    packageInfoSet.add(
        PackageInfo.builder()
            .setPackageName("base2")
            .setVersionCode(124)
            .setSourceDir("/data/apex/decompressed/base2@124.decompressed.apk")
            .build());
    packageInfoSet.add(
        PackageInfo.builder()
            .setPackageName("base")
            .setVersionCode(126)
            .setSourceDir("/system/apex/decompressed/base@125.decompressed.apex")
            .build());

    when(androidPackageManagerUtil.listApexPackageInfos(DEVICE_ID)).thenReturn(packageInfoSet);

    when(androidPackageManagerUtil.getApkPackageName("/usr/local/test/gen/module1.apks/base1.apk"))
        .thenReturn("base1");
    when(androidPackageManagerUtil.getApkVersionCode("/usr/local/test/gen/module1.apks/base1.apk"))
        .thenReturn(123);

    when(androidPackageManagerUtil.getApkPackageName("/usr/local/test/gen/module1.apks/base2.apk"))
        .thenReturn("base2");
    when(androidPackageManagerUtil.getApkVersionCode("/usr/local/test/gen/module1.apks/base2.apk"))
        .thenReturn(124);

    when(androidPackageManagerUtil.getApkPackageName("/usr/local/test/gen/module2.apk/base.apex"))
        .thenReturn("base");
    when(androidPackageManagerUtil.getApkVersionCode("/usr/local/test/gen/module2.apk/base.apex"))
        .thenReturn(125);

    MobileHarnessException exception =
        assertThrows(MobileHarnessException.class, () -> decorator.run(testInfo));

    assertThat(exception.getErrorId())
        .isEqualTo(AndroidErrorId.ANDROID_INSTALL_MAINLINE_MODULES_DECORATOR_INSTALL_FAILURE);
    assertThat(exception)
        .hasMessageThat()
        .contains(
            "Failed to install mainline modules: [Package: base version mismatch! Expected: 125,"
                + " but got: 126]");
  }

  @Test
  public void run_installationVerification_packageNotInstalled() throws Exception {
    params.add("verify_installation", "true");

    SortedSet<PackageInfo> packageInfoSet = new TreeSet<>();
    packageInfoSet.add(
        PackageInfo.builder()
            .setPackageName("base1")
            .setVersionCode(123)
            .setSourceDir("/data/apex/decompressed/base1@123.decompressed.apk")
            .build());
    packageInfoSet.add(
        PackageInfo.builder()
            .setPackageName("base2")
            .setVersionCode(124)
            .setSourceDir("/data/apex/decompressed/base2@124.decompressed.apk")
            .build());

    when(androidPackageManagerUtil.listApexPackageInfos(DEVICE_ID)).thenReturn(packageInfoSet);

    when(androidPackageManagerUtil.getApkPackageName("/usr/local/test/gen/module1.apks/base1.apk"))
        .thenReturn("base1");
    when(androidPackageManagerUtil.getApkVersionCode("/usr/local/test/gen/module1.apks/base1.apk"))
        .thenReturn(123);

    when(androidPackageManagerUtil.getApkPackageName("/usr/local/test/gen/module1.apks/base2.apk"))
        .thenReturn("base2");
    when(androidPackageManagerUtil.getApkVersionCode("/usr/local/test/gen/module1.apks/base2.apk"))
        .thenReturn(124);

    when(androidPackageManagerUtil.getApkPackageName("/usr/local/test/gen/module2.apk/base.apex"))
        .thenReturn("base");
    when(androidPackageManagerUtil.getApkVersionCode("/usr/local/test/gen/module2.apk/base.apex"))
        .thenReturn(125);

    MobileHarnessException exception =
        assertThrows(MobileHarnessException.class, () -> decorator.run(testInfo));

    assertThat(exception.getErrorId())
        .isEqualTo(AndroidErrorId.ANDROID_INSTALL_MAINLINE_MODULES_DECORATOR_INSTALL_FAILURE);
    assertThat(exception)
        .hasMessageThat()
        .contains("Failed to install mainline modules: [Package: base is not installed]");
  }

  @Test
  public void run_installationVerification_packageParsingError() throws Exception {
    params.add("verify_installation", "true");

    SortedSet<PackageInfo> packageInfoSet = new TreeSet<>();
    packageInfoSet.add(
        PackageInfo.builder()
            .setPackageName("base1")
            .setVersionCode(123)
            .setSourceDir("/data/apex/decompressed/base1@123.decompressed.apk")
            .build());
    packageInfoSet.add(
        PackageInfo.builder()
            .setPackageName("base2")
            .setVersionCode(124)
            .setSourceDir("/data/apex/decompressed/base2@124.decompressed.apk")
            .build());
    packageInfoSet.add(
        PackageInfo.builder()
            .setPackageName("base")
            .setVersionCode(126)
            .setSourceDir("/system/apex/decompressed/base@125.decompressed.apex")
            .build());

    when(androidPackageManagerUtil.listApexPackageInfos(DEVICE_ID)).thenReturn(packageInfoSet);

    when(androidPackageManagerUtil.getApkPackageName("/usr/local/test/gen/module1.apks/base1.apk"))
        .thenThrow(
            new MobileHarnessException(AndroidErrorId.ANDROID_GET_APK_PACKAGE_NAME_ERROR, ""));

    MobileHarnessException exception =
        assertThrows(MobileHarnessException.class, () -> decorator.run(testInfo));

    assertThat(exception.getErrorId())
        .isEqualTo(AndroidErrorId.ANDROID_INSTALL_MAINLINE_MODULES_DECORATOR_PKG_INFO_PARSE_ERROR);
    assertThat(exception)
        .hasMessageThat()
        .contains(
            "Failed to parse package info from apk file:"
                + " /usr/local/test/gen/module1.apks/base1.apk");
  }

  @Test
  public void run_perDeviceModuleFileTags_selectsDifferentModulesPerDevice() throws Exception {
    File unsignedApex = tmpFolder.newFile("com.google.android.wifi.apex");
    File releaseSignedApks = tmpFolder.newFile("com.google.android.wifi.apks");
    File tetheringApex = tmpFolder.newFile("com.google.android.tethering.apex");

    JobInfo realJobInfo =
        JobInfo.newBuilder()
            .setLocator(new JobLocator("job_id", "job_name"))
            .setType(
                JobType.newBuilder()
                    .setDevice("AdhocTestbedDevice")
                    .setDriver("MoblyAospTest")
                    .build())
            .build();
    realJobInfo.subDeviceSpecs().clearSubDevices();
    var subDevice1 =
        realJobInfo
            .subDeviceSpecs()
            .addSubDevice(
                "AndroidDevice",
                ImmutableMap.of(),
                ImmutableList.of("AndroidInstallMainlineModulesDecorator"));
    subDevice1
        .scopedSpecs()
        .add(
            AndroidInstallMainlineModulesDecoratorSpec.class.getSimpleName(),
            AndroidInstallMainlineModulesDecoratorSpec.newBuilder()
                .setMainlineModuleFileTags("tethering_apex, wifi_unsigned_apex")
                .setRebootAfterInstallation(false)
                .build());
    var subDevice2 =
        realJobInfo
            .subDeviceSpecs()
            .addSubDevice(
                "AndroidDevice",
                ImmutableMap.of(),
                ImmutableList.of("AndroidInstallMainlineModulesDecorator"));
    subDevice2
        .scopedSpecs()
        .add(
            AndroidInstallMainlineModulesDecoratorSpec.class.getSimpleName(),
            AndroidInstallMainlineModulesDecoratorSpec.newBuilder()
                .setMainlineModuleFileTags("wifi_release_signed_apks")
                .setRebootAfterInstallation(false)
                .build());
    realJobInfo
        .subDeviceSpecs()
        .setAllocation(
            new Allocation(
                new TestLocator("test_id", "test_name", realJobInfo.locator()),
                ImmutableList.of(new DeviceLocator("device_1"), new DeviceLocator("device_2")),
                ImmutableList.of(ImmutableSetMultimap.of(), ImmutableSetMultimap.of())));

    realJobInfo.inputFiles().add("tethering_apex", tetheringApex.getAbsolutePath());
    realJobInfo.inputFiles().add("wifi_unsigned_apex", unsignedApex.getAbsolutePath());
    realJobInfo.inputFiles().add("wifi_release_signed_apks", releaseSignedApks.getAbsolutePath());

    String extractedApk =
        PathUtil.join(TEST_GEN_DIR, releaseSignedApks.getName(), "base-master.apk");
    when(localFileUtil.listFilePaths(
            PathUtil.join(TEST_GEN_DIR, releaseSignedApks.getName()), true))
        .thenReturn(ImmutableList.of(extractedApk));

    when(testInfo.jobInfo()).thenReturn(realJobInfo);

    // Run on device_1 (unsigned .apex files, no bundletool extraction needed).
    when(device.getDeviceControlId()).thenReturn("device_1");
    AndroidInstallMainlineModulesDecorator decorator1 =
        new AndroidInstallMainlineModulesDecorator(
            driver,
            testInfo,
            localFileUtil,
            androidPackageManagerUtil,
            systemStateManager,
            bundletool);
    decorator1.run(testInfo);

    verify(bundletool, never()).getDeviceSpec(any(), any());
    verify(bundletool, never()).extractApks(any(), any());
    verify(androidPackageManagerUtil)
        .installMultiPackage(
            "device_1",
            ImmutableList.of(
                PathUtil.join(TEST_GEN_DIR, tetheringApex.getName(), tetheringApex.getName()),
                PathUtil.join(TEST_GEN_DIR, unsignedApex.getName(), unsignedApex.getName())),
            Duration.ofSeconds(2),
            Duration.ofMinutes(6));

    // Run on device_2 (release-signed .apks, extracted via bundletool).
    when(device.getDeviceControlId()).thenReturn("device_2");
    AndroidInstallMainlineModulesDecorator decorator2 =
        new AndroidInstallMainlineModulesDecorator(
            driver,
            testInfo,
            localFileUtil,
            androidPackageManagerUtil,
            systemStateManager,
            bundletool);
    decorator2.run(testInfo);

    verify(bundletool)
        .getDeviceSpec(
            GetDeviceSpecArgs.builder()
                .setDeviceId("device_2")
                .setOutput(Path.of(TEST_GEN_DIR, "device-spec.json"))
                .build(),
            JavaSystemProperties.builder().setJavaTmpDir(Path.of(TEST_TMP_DIR)).build());
    verify(bundletool)
        .extractApks(
            ExtractApksArgs.builder()
                .setApks(releaseSignedApks.toPath())
                .setOutputDir(Path.of(TEST_GEN_DIR, releaseSignedApks.getName()))
                .setDeviceSpec(Path.of(TEST_GEN_DIR, "device-spec.json"))
                .build(),
            JavaSystemProperties.builder().setJavaTmpDir(Path.of(TEST_TMP_DIR)).build());
    verify(androidPackageManagerUtil)
        .installMultiPackage(
            "device_2",
            ImmutableList.of(extractedApk),
            Duration.ofSeconds(2),
            Duration.ofMinutes(6));
    verify(systemStateManager, never()).reboot(any(), any(), any());
  }

  @Test
  public void run_perDeviceDefaultFallbackWhenUnsetOnOneDevice() throws Exception {
    File defaultModule = tmpFolder.newFile("default.apex");
    File oemModule = tmpFolder.newFile("oem.apex");

    JobInfo realJobInfo =
        JobInfo.newBuilder()
            .setLocator(new JobLocator("job_id", "job_name"))
            .setType(
                JobType.newBuilder()
                    .setDevice("AdhocTestbedDevice")
                    .setDriver("MoblyAospTest")
                    .build())
            .build();
    realJobInfo.subDeviceSpecs().clearSubDevices();
    realJobInfo
        .subDeviceSpecs()
        .addSubDevice(
            "AndroidDevice",
            ImmutableMap.of(),
            ImmutableList.of("AndroidInstallMainlineModulesDecorator"));
    var subDevice2 =
        realJobInfo
            .subDeviceSpecs()
            .addSubDevice(
                "AndroidDevice",
                ImmutableMap.of(),
                ImmutableList.of("AndroidInstallMainlineModulesDecorator"));
    subDevice2
        .scopedSpecs()
        .add(
            AndroidInstallMainlineModulesDecoratorSpec.class.getSimpleName(),
            AndroidInstallMainlineModulesDecoratorSpec.newBuilder()
                .setMainlineModuleFileTags("oem_modules")
                .build());
    realJobInfo
        .subDeviceSpecs()
        .setAllocation(
            new Allocation(
                new TestLocator("test_id", "test_name", realJobInfo.locator()),
                ImmutableList.of(new DeviceLocator("device_1"), new DeviceLocator("device_2")),
                ImmutableList.of(ImmutableSetMultimap.of(), ImmutableSetMultimap.of())));

    realJobInfo.inputFiles().add("mainline_modules", defaultModule.getAbsolutePath());
    realJobInfo.inputFiles().add("oem_modules", oemModule.getAbsolutePath());
    when(testInfo.jobInfo()).thenReturn(realJobInfo);

    when(device.getDeviceControlId()).thenReturn("device_1");
    AndroidInstallMainlineModulesDecorator decorator1 =
        new AndroidInstallMainlineModulesDecorator(
            driver,
            testInfo,
            localFileUtil,
            androidPackageManagerUtil,
            systemStateManager,
            bundletool);
    decorator1.run(testInfo);

    verify(androidPackageManagerUtil)
        .installMultiPackage(
            "device_1",
            ImmutableList.of(
                PathUtil.join(TEST_GEN_DIR, defaultModule.getName(), defaultModule.getName())),
            Duration.ofSeconds(2),
            Duration.ofMinutes(6));
  }

  @Test
  public void run_emptyModuleFileTags_throwsException() throws Exception {
    when(jobInfo.combinedSpec(decorator, DEVICE_ID))
        .thenReturn(
            AndroidInstallMainlineModulesDecoratorSpec.newBuilder()
                .setMainlineModuleFileTags(" ")
                .build());

    MobileHarnessException exception =
        assertThrows(MobileHarnessException.class, () -> decorator.run(testInfo));

    assertThat(exception.getErrorId())
        .isEqualTo(AndroidErrorId.ANDROID_INSTALL_MAINLINE_MODULES_DECORATOR_INSTALL_FAILURE);
    assertThat(exception).hasMessageThat().contains("file tags must not be empty");
  }

  @Test
  public void run_noModuleFilesForTag_throwsException() throws Exception {
    when(jobInfo.combinedSpec(decorator, DEVICE_ID))
        .thenReturn(
            AndroidInstallMainlineModulesDecoratorSpec.newBuilder()
                .setMainlineModuleFileTags("missing_tag")
                .build());

    MobileHarnessException exception =
        assertThrows(MobileHarnessException.class, () -> decorator.run(testInfo));

    assertThat(exception.getErrorId())
        .isEqualTo(AndroidErrorId.ANDROID_INSTALL_MAINLINE_MODULES_DECORATOR_INSTALL_FAILURE);
    assertThat(exception).hasMessageThat().contains("No mainline module files found");
  }
}
