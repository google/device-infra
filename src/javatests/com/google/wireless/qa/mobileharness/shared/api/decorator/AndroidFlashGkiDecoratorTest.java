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
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.google.common.collect.ImmutableList;
import com.google.common.flogger.FluentLogger;
import com.google.devtools.deviceinfra.platform.android.lightning.internal.sdk.adb.Adb;
import com.google.devtools.deviceinfra.platform.android.sdk.fastboot.Enums.FastbootProperty;
import com.google.devtools.deviceinfra.platform.android.sdk.fastboot.Fastboot;
import com.google.devtools.mobileharness.api.model.error.AndroidErrorId;
import com.google.devtools.mobileharness.api.model.error.MobileHarnessException;
import com.google.devtools.mobileharness.api.testrunner.device.cache.DeviceCache;
import com.google.devtools.mobileharness.api.testrunner.step.android.DeviceInitializationStep;
import com.google.devtools.mobileharness.platform.android.lightning.apkinstaller.ApkInstaller;
import com.google.devtools.mobileharness.platform.android.sdktool.adb.AndroidAdbUtil;
import com.google.devtools.mobileharness.platform.android.sdktool.adb.AndroidProperty;
import com.google.devtools.mobileharness.platform.android.sdktool.adb.RebootMode;
import com.google.devtools.mobileharness.platform.android.systemsetting.AndroidSystemSettingUtil;
import com.google.devtools.mobileharness.platform.android.systemstate.AndroidSystemStateUtil;
import com.google.devtools.mobileharness.shared.util.command.Command;
import com.google.devtools.mobileharness.shared.util.command.CommandExecutor;
import com.google.devtools.mobileharness.shared.util.command.CommandFailureException;
import com.google.devtools.mobileharness.shared.util.command.CommandResult;
import com.google.devtools.mobileharness.shared.util.command.CommandTimeoutException;
import com.google.devtools.mobileharness.shared.util.command.LineCallback;
import com.google.devtools.mobileharness.shared.util.command.testing.FakeCommandResult;
import com.google.devtools.mobileharness.shared.util.file.local.LocalFileUtil;
import com.google.devtools.mobileharness.shared.util.quota.QuotaManager;
import com.google.devtools.mobileharness.shared.util.quota.QuotaManager.Lease;
import com.google.devtools.mobileharness.shared.util.time.Sleeper;
import com.google.wireless.qa.mobileharness.shared.api.device.Device;
import com.google.wireless.qa.mobileharness.shared.api.driver.Driver;
import com.google.wireless.qa.mobileharness.shared.model.job.JobInfo;
import com.google.wireless.qa.mobileharness.shared.model.job.TestInfo;
import com.google.wireless.qa.mobileharness.shared.model.job.out.Log;
import com.google.wireless.qa.mobileharness.shared.model.job.out.Log.Api;
import com.google.wireless.qa.mobileharness.shared.proto.spec.decorator.AndroidFlashGkiDecoratorSpec;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.junit.runners.JUnit4;
import org.mockito.Answers;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.Mockito;
import org.mockito.invocation.InvocationOnMock;
import org.mockito.junit.MockitoJUnit;
import org.mockito.junit.MockitoRule;
import org.mockito.stubbing.Answer;

@RunWith(JUnit4.class)
public final class AndroidFlashGkiDecoratorTest {
  private static final String TEST_BOOT_IMAGE_PATH = "path/to/boot.img";
  private static final long TEST_BOOT_IMAGE_SIZE = 1000L;
  private static final String TEST_SYSTEM_DLKM_IMAGE_PATH = "path/to/system_dlkm.img";
  private static final long TEST_SYSTEM_DLKM_IMAGE_SIZE = 2000L;
  private static final String TEST_DEVICE_ID = "123456789ABC";
  private static final String TEST_REMOTE_PROXY_DEVICE_ID = "localhost:12345";
  private static final String TEST_REMOTE_PROXY_FASTBOOT_SERIAL = "tcp:127.0.0.1:54321";

  private AndroidFlashGkiDecorator decorator;
  private Path tmpDir;

  @Rule public final MockitoRule mocks = MockitoJUnit.rule();
  @Rule public final TemporaryFolder tempFolder = new TemporaryFolder();

  @Mock private Log mockLog;
  @Mock private Api mockApi;
  @Mock private JobInfo mockJobInfo;
  @Mock private Driver mockDriver;
  @Mock private Device mockDevice;
  @Mock private CommandTimeoutException mockTimeoutException;

  @Mock private CommandExecutor mockCommandExecutor;
  @Mock private LocalFileUtil mockLocalFileUtil;
  @Mock private AndroidSystemStateUtil mockAndroidSystemStateUtil;
  @Mock private AndroidSystemSettingUtil mockAndroidSystemSettingUtil;
  @Mock private Fastboot mockFastboot;
  @Mock private Sleeper mockSleeper;
  @Mock private AndroidAdbUtil mockAndroidAdbUtil;
  @Mock private Adb mockAdb;
  @Mock private ApkInstaller mockApkInstaller;
  @Mock private DeviceInitializationStep mockDeviceInitializationStep;
  @Mock private QuotaManager mockQuotaManager;
  @Mock private DeviceCache mockDeviceCache;
  @Mock private Lease mockQuotaLease;

  @Mock(answer = Answers.RETURNS_DEEP_STUBS)
  private TestInfo mockTestInfo;

  private InOrder inOrder;

  @Before
  public void setUp() throws Exception {
    tmpDir = tempFolder.newFolder("tmp").toPath().toRealPath();
    when(mockTestInfo.jobInfo()).thenReturn(mockJobInfo);
    when(mockTestInfo.getTmpFileDir()).thenReturn(tmpDir.toString());
    when(mockDriver.getDevice()).thenReturn(mockDevice);
    when(mockAdb.runShell(any(), eq("ps -ef | grep [s]napuserd")))
        .thenThrow(
            new MobileHarnessException(
                AndroidErrorId.ANDROID_ADB_SYNC_CMD_EXECUTION_FAILURE, "snapuserd not found"));
    when(mockTestInfo.log()).thenReturn(mockLog);
    when(mockLog.atInfo()).thenReturn(mockApi);
    when(mockLog.atWarning()).thenReturn(mockApi);
    when(mockApi.alsoTo(any(FluentLogger.class))).thenReturn(mockApi);
    when(mockQuotaManager.acquire(any(), anyInt())).thenReturn(mockQuotaLease);
    when(mockAndroidSystemStateUtil.becomeRoot(any())).thenReturn(true);
    when(mockAndroidSystemStateUtil.isOnline(any())).thenReturn(true);

    decorator =
        new AndroidFlashGkiDecorator(
            mockDriver,
            mockTestInfo,
            mockCommandExecutor,
            mockLocalFileUtil,
            mockAndroidSystemStateUtil,
            mockAndroidSystemSettingUtil,
            mockFastboot,
            mockSleeper,
            mockAndroidAdbUtil,
            mockAdb,
            mockApkInstaller,
            mockQuotaManager,
            mockDeviceCache,
            mockDeviceInitializationStep) {
          @Override
          public String[] getKernelVersionFromImage(TestInfo testInfo, File image) {
            return new String[] {"android16-6.12", "63", "16k"};
          }
        };
  }

  @Test
  public void testBasicFlashFlow() throws Exception {
    when(mockDevice.getDeviceId()).thenReturn(TEST_DEVICE_ID);
    mockSpec(getDefaultTestSpecBuilder().build(), TEST_DEVICE_ID);
    when(mockAndroidAdbUtil.getProperty(TEST_DEVICE_ID, AndroidProperty.SERIAL))
        .thenReturn(TEST_DEVICE_ID);
    when(mockLocalFileUtil.isFileExist(Path.of(TEST_BOOT_IMAGE_PATH))).thenReturn(true);
    when(mockLocalFileUtil.isDirExist(Path.of(TEST_BOOT_IMAGE_PATH))).thenReturn(false);
    when(mockLocalFileUtil.getFileSize(Path.of(TEST_BOOT_IMAGE_PATH)))
        .thenReturn(TEST_BOOT_IMAGE_SIZE);
    when(mockLocalFileUtil.isFileExist(Path.of(TEST_SYSTEM_DLKM_IMAGE_PATH))).thenReturn(true);
    when(mockLocalFileUtil.isDirExist(Path.of(TEST_SYSTEM_DLKM_IMAGE_PATH))).thenReturn(false);
    when(mockLocalFileUtil.getFileSize(Path.of(TEST_SYSTEM_DLKM_IMAGE_PATH)))
        .thenReturn(TEST_SYSTEM_DLKM_IMAGE_SIZE);
    when(mockFastboot.runWithRetry(any(), any(), any(Duration.class), any(boolean.class)))
        .thenReturn("OKAY [  0.001s]");
    when(mockFastboot.getVar(TEST_DEVICE_ID, FastbootProperty.IS_USERSPACE)).thenReturn("no");
    inOrder =
        Mockito.inOrder(mockAndroidSystemStateUtil, mockFastboot, mockAndroidSystemSettingUtil);

    decorator.run(mockTestInfo);
    inOrder.verify(mockAndroidSystemStateUtil).reboot(TEST_DEVICE_ID, RebootMode.BOOTLOADER);
    inOrder
        .verify(mockFastboot)
        .runWithRetry(
            eq(TEST_DEVICE_ID),
            eq(new String[] {"reboot", "fastboot"}),
            any(Duration.class),
            eq(false));
    inOrder
        .verify(mockFastboot)
        .runWithRetry(
            eq(TEST_DEVICE_ID),
            eq(new String[] {"flash", "system_dlkm", TEST_SYSTEM_DLKM_IMAGE_PATH}),
            any(Duration.class),
            eq(false));
    inOrder
        .verify(mockFastboot)
        .runWithRetry(
            eq(TEST_DEVICE_ID),
            eq(new String[] {"reboot", "bootloader"}),
            any(Duration.class),
            eq(false));
    inOrder
        .verify(mockFastboot)
        .runWithRetry(
            eq(TEST_DEVICE_ID),
            eq(new String[] {"flash", "boot", TEST_BOOT_IMAGE_PATH}),
            any(Duration.class),
            eq(false));
    inOrder.verify(mockFastboot).reboot(TEST_DEVICE_ID);
    inOrder.verify(mockAndroidSystemStateUtil).becomeRoot(TEST_DEVICE_ID);
    inOrder.verify(mockAndroidSystemSettingUtil).setSystemTimeToHost(TEST_DEVICE_ID);
    inOrder.verify(mockAndroidSystemStateUtil).becomeRoot(TEST_DEVICE_ID);
  }

  @Test
  public void testRemoteProxyDeviceFindFastbootSerial() throws Exception {
    when(mockDevice.getDeviceId()).thenReturn(TEST_REMOTE_PROXY_DEVICE_ID);
    mockSpec(getDefaultTestSpecBuilder().build(), TEST_REMOTE_PROXY_DEVICE_ID);
    when(mockAndroidAdbUtil.getProperty(TEST_REMOTE_PROXY_DEVICE_ID, AndroidProperty.SERIAL))
        .thenReturn(TEST_DEVICE_ID);
    when(mockCommandExecutor.exec(
            Mockito.argThat(command ->
                command != null
                    && command.getExecutable().equals("pontis")
                    && command.getArguments().size() == 1
                    && command.getArguments().get(0).equals("trackdevices"))))
        .thenAnswer(
            new Answer<CommandResult>() {
              @Override
              public CommandResult answer(InvocationOnMock invocation) throws Throwable {
                Command command = invocation.getArgument(0);
                LineCallback stdoutCallback = command.getStdoutLineCallback().get();

                // Simulate lines being outputted
                stdoutCallback.onLine("fastboot device<" + TEST_DEVICE_ID + ">");
                stdoutCallback.onLine(TEST_DEVICE_ID);
                stdoutCallback.onLine("fastboot://localhost:54321");

                // Simulate the command failing after some output
                throw mockTimeoutException;
              }
            });
    when(mockLocalFileUtil.isFileExist(Path.of(TEST_BOOT_IMAGE_PATH))).thenReturn(true);
    when(mockLocalFileUtil.isDirExist(Path.of(TEST_BOOT_IMAGE_PATH))).thenReturn(false);
    when(mockLocalFileUtil.getFileSize(Path.of(TEST_BOOT_IMAGE_PATH)))
        .thenReturn(TEST_BOOT_IMAGE_SIZE);
    when(mockLocalFileUtil.isFileExist(Path.of(TEST_SYSTEM_DLKM_IMAGE_PATH))).thenReturn(true);
    when(mockLocalFileUtil.isDirExist(Path.of(TEST_SYSTEM_DLKM_IMAGE_PATH))).thenReturn(false);
    when(mockLocalFileUtil.getFileSize(Path.of(TEST_SYSTEM_DLKM_IMAGE_PATH)))
        .thenReturn(TEST_SYSTEM_DLKM_IMAGE_SIZE);
    when(mockFastboot.runWithRetry(any(), any(), any(Duration.class), any(boolean.class)))
        .thenReturn("OKAY [  0.001s]");
    when(mockFastboot.getVar(TEST_REMOTE_PROXY_FASTBOOT_SERIAL, FastbootProperty.IS_USERSPACE))
        .thenReturn("no");

    decorator.run(mockTestInfo);
    verify(mockFastboot)
        .runWithRetry(
            eq(TEST_REMOTE_PROXY_FASTBOOT_SERIAL),
            eq(new String[] {"flash", "boot", TEST_BOOT_IMAGE_PATH}),
            any(Duration.class),
            eq(false));
  }

  @Test
  public void testFlashLogicalPartitionFirstFalse() throws Exception {
    when(mockDevice.getDeviceId()).thenReturn(TEST_DEVICE_ID);
    mockSpec(
        AndroidFlashGkiDecoratorSpec.newBuilder()
            .setGkiBootImage(TEST_BOOT_IMAGE_PATH)
            .setSystemDlkmImage(TEST_SYSTEM_DLKM_IMAGE_PATH)
            .setFlashLogicalPartitionFirst(false)
            .build(),
        TEST_DEVICE_ID);
    when(mockAndroidAdbUtil.getProperty(TEST_DEVICE_ID, AndroidProperty.SERIAL))
        .thenReturn(TEST_DEVICE_ID);
    when(mockLocalFileUtil.isFileExist(Path.of(TEST_BOOT_IMAGE_PATH))).thenReturn(true);
    when(mockLocalFileUtil.isDirExist(Path.of(TEST_BOOT_IMAGE_PATH))).thenReturn(false);
    when(mockLocalFileUtil.getFileSize(Path.of(TEST_BOOT_IMAGE_PATH)))
        .thenReturn(TEST_BOOT_IMAGE_SIZE);
    when(mockLocalFileUtil.isFileExist(Path.of(TEST_SYSTEM_DLKM_IMAGE_PATH))).thenReturn(true);
    when(mockLocalFileUtil.isDirExist(Path.of(TEST_SYSTEM_DLKM_IMAGE_PATH))).thenReturn(false);
    when(mockLocalFileUtil.getFileSize(Path.of(TEST_SYSTEM_DLKM_IMAGE_PATH)))
        .thenReturn(TEST_SYSTEM_DLKM_IMAGE_SIZE);
    when(mockFastboot.runWithRetry(any(), any(), any(Duration.class), any(boolean.class)))
        .thenReturn("OKAY [  0.001s]");
    when(mockFastboot.getVar(TEST_DEVICE_ID, FastbootProperty.IS_USERSPACE)).thenReturn("no");
    inOrder =
        Mockito.inOrder(mockAndroidSystemStateUtil, mockFastboot, mockAndroidSystemSettingUtil);

    decorator.run(mockTestInfo);
    inOrder.verify(mockAndroidSystemStateUtil).reboot(TEST_DEVICE_ID, RebootMode.BOOTLOADER);
    inOrder
        .verify(mockFastboot)
        .runWithRetry(
            eq(TEST_DEVICE_ID),
            eq(new String[] {"flash", "boot", TEST_BOOT_IMAGE_PATH}),
            any(Duration.class),
            eq(false));
    inOrder
        .verify(mockFastboot)
        .runWithRetry(
            eq(TEST_DEVICE_ID),
            eq(new String[] {"reboot", "fastboot"}),
            any(Duration.class),
            eq(false));
    inOrder
        .verify(mockFastboot)
        .runWithRetry(
            eq(TEST_DEVICE_ID),
            eq(new String[] {"flash", "system_dlkm", TEST_SYSTEM_DLKM_IMAGE_PATH}),
            any(Duration.class),
            eq(false));
    inOrder
        .verify(mockFastboot)
        .runWithRetry(
            eq(TEST_DEVICE_ID),
            eq(new String[] {"reboot", "bootloader"}),
            any(Duration.class),
            eq(false));
    inOrder.verify(mockFastboot).reboot(TEST_DEVICE_ID);
    inOrder.verify(mockAndroidSystemStateUtil).becomeRoot(TEST_DEVICE_ID);
    inOrder.verify(mockAndroidSystemSettingUtil).setSystemTimeToHost(TEST_DEVICE_ID);
    inOrder.verify(mockAndroidSystemStateUtil).becomeRoot(TEST_DEVICE_ID);
  }

  @Test
  public void testFlashGkiWithAdditionalFastbootCommand() throws Exception {
    when(mockDevice.getDeviceId()).thenReturn(TEST_DEVICE_ID);
    mockSpec(
        AndroidFlashGkiDecoratorSpec.newBuilder()
            .setGkiBootImage(TEST_BOOT_IMAGE_PATH)
            .setSystemDlkmImage(TEST_SYSTEM_DLKM_IMAGE_PATH)
            .addAdditionalFastbootCommand("erase misc")
            .addAdditionalFastbootCommand("")
            .build(),
        TEST_DEVICE_ID);
    when(mockAndroidAdbUtil.getProperty(TEST_DEVICE_ID, AndroidProperty.SERIAL))
        .thenReturn(TEST_DEVICE_ID);
    when(mockLocalFileUtil.isFileExist(Path.of(TEST_BOOT_IMAGE_PATH))).thenReturn(true);
    when(mockLocalFileUtil.isDirExist(Path.of(TEST_BOOT_IMAGE_PATH))).thenReturn(false);
    when(mockLocalFileUtil.getFileSize(Path.of(TEST_BOOT_IMAGE_PATH)))
        .thenReturn(TEST_BOOT_IMAGE_SIZE);
    when(mockLocalFileUtil.isFileExist(Path.of(TEST_SYSTEM_DLKM_IMAGE_PATH))).thenReturn(true);
    when(mockLocalFileUtil.isDirExist(Path.of(TEST_SYSTEM_DLKM_IMAGE_PATH))).thenReturn(false);
    when(mockLocalFileUtil.getFileSize(Path.of(TEST_SYSTEM_DLKM_IMAGE_PATH)))
        .thenReturn(TEST_SYSTEM_DLKM_IMAGE_SIZE);
    when(mockFastboot.runWithRetry(any(), any(), any(Duration.class), any(boolean.class)))
        .thenReturn("OKAY [  0.001s]");
    when(mockFastboot.getVar(TEST_DEVICE_ID, FastbootProperty.IS_USERSPACE)).thenReturn("no");

    decorator.run(mockTestInfo);
    verify(mockFastboot, never())
        .runWithRetry(eq(TEST_DEVICE_ID), eq(new String[] {""}), any(Duration.class), eq(false));
    verify(mockFastboot)
        .runWithRetry(
            eq(TEST_DEVICE_ID), eq(new String[] {"erase", "misc"}), any(Duration.class), eq(false));
    verify(mockFastboot)
        .runWithRetry(
            eq(TEST_DEVICE_ID),
            eq(new String[] {"flash", "boot", TEST_BOOT_IMAGE_PATH}),
            any(Duration.class),
            eq(false));
    verify(mockFastboot)
        .runWithRetry(
            eq(TEST_DEVICE_ID),
            eq(new String[] {"flash", "system_dlkm", TEST_SYSTEM_DLKM_IMAGE_PATH}),
            any(Duration.class),
            eq(false));
  }

  @Test
  public void testFlashGkiWithAdditionalFastbootdCommand() throws Exception {
    when(mockDevice.getDeviceId()).thenReturn(TEST_DEVICE_ID);
    mockSpec(
        AndroidFlashGkiDecoratorSpec.newBuilder()
            .setGkiBootImage(TEST_BOOT_IMAGE_PATH)
            .setSystemDlkmImage(TEST_SYSTEM_DLKM_IMAGE_PATH)
            .addAdditionalFastbootdCommand("")
            .addAdditionalFastbootdCommand("getvar all")
            .build(),
        TEST_DEVICE_ID);
    when(mockAndroidAdbUtil.getProperty(TEST_DEVICE_ID, AndroidProperty.SERIAL))
        .thenReturn(TEST_DEVICE_ID);
    when(mockLocalFileUtil.isFileExist(Path.of(TEST_BOOT_IMAGE_PATH))).thenReturn(true);
    when(mockLocalFileUtil.isDirExist(Path.of(TEST_BOOT_IMAGE_PATH))).thenReturn(false);
    when(mockLocalFileUtil.getFileSize(Path.of(TEST_BOOT_IMAGE_PATH)))
        .thenReturn(TEST_BOOT_IMAGE_SIZE);
    when(mockLocalFileUtil.isFileExist(Path.of(TEST_SYSTEM_DLKM_IMAGE_PATH))).thenReturn(true);
    when(mockLocalFileUtil.isDirExist(Path.of(TEST_SYSTEM_DLKM_IMAGE_PATH))).thenReturn(false);
    when(mockLocalFileUtil.getFileSize(Path.of(TEST_SYSTEM_DLKM_IMAGE_PATH)))
        .thenReturn(TEST_SYSTEM_DLKM_IMAGE_SIZE);
    when(mockFastboot.runWithRetry(any(), any(), any(Duration.class), any(boolean.class)))
        .thenReturn("OKAY [  0.001s]");
    when(mockFastboot.getVar(TEST_DEVICE_ID, FastbootProperty.IS_USERSPACE))
        .thenReturn("no", "yes");

    decorator.run(mockTestInfo);
    verify(mockFastboot, never())
        .runWithRetry(eq(TEST_DEVICE_ID), eq(new String[] {""}), any(Duration.class), eq(false));
    verify(mockFastboot)
        .runWithRetry(
            eq(TEST_DEVICE_ID), eq(new String[] {"getvar", "all"}), any(Duration.class), eq(false));
    verify(mockFastboot)
        .runWithRetry(
            eq(TEST_DEVICE_ID),
            eq(new String[] {"flash", "boot", TEST_BOOT_IMAGE_PATH}),
            any(Duration.class),
            eq(false));
    verify(mockFastboot)
        .runWithRetry(
            eq(TEST_DEVICE_ID),
            eq(new String[] {"flash", "system_dlkm", TEST_SYSTEM_DLKM_IMAGE_PATH}),
            any(Duration.class),
            eq(false));
    verify(mockFastboot, times(1))
        .runWithRetry(
            eq(TEST_DEVICE_ID),
            eq(new String[] {"reboot", "fastboot"}),
            any(Duration.class),
            eq(false));
  }

  /* Test parseKernelVersion with android image */
  @Test
  public void testParseKernelVersionAndroid() {
    String kernelString = "6.12.63-android16-6-gf2758f0da7bc-ab14892992-4k";
    String[] version = decorator.parseKernelVersion(mockTestInfo, "source", kernelString);
    assertThat(version).isEqualTo(new String[] {"android16-6.12", "63", "4k"});
  }

  /* Test parseKernelVersion with mainline image */
  @Test
  public void testParseKernelVersionMainline() {
    String kernelString = "6.19.0-mainline-g6cea65971bdc-ab14931105-16k";
    String[] version = decorator.parseKernelVersion(mockTestInfo, "source", kernelString);
    assertThat(version).isEqualTo(new String[] {"android-mainline", "0", "16k"});
  }

  /* Test parseKernelVersion with mainline image with rc */
  @Test
  public void testParseKernelVersionMainlineWithRc() {
    String kernelString = "7.1.0-rc6-mainline-g8a1ef95dff70-ab15558717-4k";
    String[] version = decorator.parseKernelVersion(mockTestInfo, "source", kernelString);
    assertThat(version).isEqualTo(new String[] {"android-mainline", "0", "4k"});
  }

  /* Test parseKernelVersion with an old android image */
  @Test
  public void testParseKernelVersionOldVersion() {
    String kernelString = "5.15.180-android14-11-gf55c0c36ffcd-ab13512086";
    String[] version = decorator.parseKernelVersion(mockTestInfo, "source", kernelString);
    assertThat(version).isEqualTo(new String[] {"android14-5.15", "180", "4k"});
  }

  @Test
  public void testParseKernelVersionAndroid13() {
    String kernelString = "5.10.150-android13-1-ab12345678";
    String[] version = decorator.parseKernelVersion(mockTestInfo, "source", kernelString);
    assertThat(version).isEqualTo(new String[] {"android13-5.10", "150", "4k"});
  }

  @Test
  public void testParseKernelVersionAndroid15_16k() {
    String kernelString = "6.6.10-android15-1-ab12345678";
    String[] version = decorator.parseKernelVersion(mockTestInfo, "source", kernelString);
    assertThat(version).isEqualTo(new String[] {"android15-6.6", "10", "16k"});
  }

  /* Test parseKernelVersion failure */
  @Test
  public void testParseKernelVersionFailure() {
    String kernelString = "invalid-kernel-string";
    String[] version = decorator.parseKernelVersion(mockTestInfo, "source", kernelString);
    assertThat(version).isNull();
  }

  @Test
  public void testGetKernelVersionFromImage_success() throws Exception {
    AndroidFlashGkiDecorator realDecorator =
        new AndroidFlashGkiDecorator(
            mockDriver,
            mockTestInfo,
            mockCommandExecutor,
            mockLocalFileUtil,
            mockAndroidSystemStateUtil,
            mockAndroidSystemSettingUtil,
            mockFastboot,
            mockSleeper,
            mockAndroidAdbUtil,
            mockAdb,
            mockApkInstaller,
            mockQuotaManager,
            mockDeviceCache,
            mockDeviceInitializationStep);

    File fakeImage = new File("fake_image.img");
    CommandResult mockCommandResult = Mockito.mock(CommandResult.class);
    when(mockCommandResult.stdout())
        .thenReturn("6.12.63-android16-6-gf2758f0da7bc-ab14892992-4k\n");
    when(mockCommandExecutor.exec(any(Command.class))).thenReturn(mockCommandResult);

    String[] version = realDecorator.getKernelVersionFromImage(mockTestInfo, fakeImage);

    assertThat(version).isEqualTo(new String[] {"android16-6.12", "63", "4k"});
    verify(mockCommandExecutor).exec(any(Command.class));
  }

  @Test
  public void testGetKernelVersionFromImage_commandFailure() throws Exception {
    AndroidFlashGkiDecorator realDecorator =
        new AndroidFlashGkiDecorator(
            mockDriver,
            mockTestInfo,
            mockCommandExecutor,
            mockLocalFileUtil,
            mockAndroidSystemStateUtil,
            mockAndroidSystemSettingUtil,
            mockFastboot,
            mockSleeper,
            mockAndroidAdbUtil,
            mockAdb,
            mockApkInstaller,
            mockQuotaManager,
            mockDeviceCache,
            mockDeviceInitializationStep);

    File fakeImage = new File("fake_image.img");
    when(mockCommandExecutor.exec(any(Command.class))).thenThrow(mockTimeoutException);
    String[] version = realDecorator.getKernelVersionFromImage(mockTestInfo, fakeImage);

    assertThat(version).isNull();
    verify(mockCommandExecutor).exec(any(Command.class));
  }

  /* Test validateKernelCompatibility success */
  @Test
  public void testValidateKernelCompatibilitySuccess() throws Exception {
    AndroidFlashGkiDecoratorSpec spec = getDefaultTestSpecBuilder().build();
    String[] bootVersion = {"android16-6.12", "63", "16k"};
    String[] imageVersion = {"android16-6.12", "60", "16k"};
    decorator.validateKernelCompatibility(mockTestInfo, spec, "Image", imageVersion, bootVersion);
  }

  /* Test validateKernelCompatibility mismatch */
  @Test
  public void testValidateKernelCompatibilityMismatch() throws Exception {
    AndroidFlashGkiDecoratorSpec spec = getDefaultTestSpecBuilder().build();
    String[] bootVersion = {"android16-6.12", "63", "16k"};
    String[] imageVersion = {"android15-6.6", "60", "16k"};
    MobileHarnessException expected =
        assertThrows(
            MobileHarnessException.class,
            () ->
                decorator.validateKernelCompatibility(
                    mockTestInfo, spec, "Image", imageVersion, bootVersion));
    assertThat(expected).hasMessageThat().contains("doesn't match");
  }

  /* Test validateKernelCompatibility lower patch level */
  @Test
  public void testValidateKernelCompatibilityLowerPatchLevel() throws Exception {
    AndroidFlashGkiDecoratorSpec spec = getDefaultTestSpecBuilder().build();
    String[] bootVersion = {"android16-6.12", "60", "16k"};
    String[] imageVersion = {"android16-6.12", "63", "16k"};
    MobileHarnessException expected =
        assertThrows(
            MobileHarnessException.class,
            () ->
                decorator.validateKernelCompatibility(
                    mockTestInfo, spec, "Image", imageVersion, bootVersion));
    assertThat(expected).hasMessageThat().contains("less than");
  }

  @Test
  public void testValidateKernelVersion_withGkiInfoTxt_success() throws Exception {
    when(mockDevice.getDeviceId()).thenReturn(TEST_DEVICE_ID);

    AndroidFlashGkiDecoratorSpec spec =
        getDefaultTestSpecBuilder().setGkiInfoTxt("path/to/gki-info.txt").build();
    mockSpec(spec, TEST_DEVICE_ID);

    when(mockAndroidAdbUtil.getProperty(TEST_DEVICE_ID, AndroidProperty.SERIAL))
        .thenReturn(TEST_DEVICE_ID);

    when(mockLocalFileUtil.isFileExist(Path.of(TEST_BOOT_IMAGE_PATH))).thenReturn(true);
    when(mockLocalFileUtil.isDirExist(Path.of(TEST_BOOT_IMAGE_PATH))).thenReturn(false);
    when(mockLocalFileUtil.getFileSize(Path.of(TEST_BOOT_IMAGE_PATH)))
        .thenReturn(TEST_BOOT_IMAGE_SIZE);
    when(mockLocalFileUtil.isFileExist(Path.of(TEST_SYSTEM_DLKM_IMAGE_PATH))).thenReturn(true);
    when(mockLocalFileUtil.isDirExist(Path.of(TEST_SYSTEM_DLKM_IMAGE_PATH))).thenReturn(false);
    when(mockLocalFileUtil.getFileSize(Path.of(TEST_SYSTEM_DLKM_IMAGE_PATH)))
        .thenReturn(TEST_SYSTEM_DLKM_IMAGE_SIZE);
    when(mockFastboot.runWithRetry(any(), any(), any(Duration.class), any(boolean.class)))
        .thenReturn("OKAY [  0.001s]");
    when(mockFastboot.getVar(TEST_DEVICE_ID, FastbootProperty.IS_USERSPACE)).thenReturn("no");
    when(mockLocalFileUtil.isFileExist("path/to/gki-info.txt")).thenReturn(true);

    decorator.run(mockTestInfo);

    verify(mockApi, never())
        .log("Will not validate kernel version since gki-info.txt is not provided.");
  }

  @Test
  public void testValidateKernelVersion_withGkiInfoTxt_parseFailure() throws Exception {
    AndroidFlashGkiDecorator invalidDecorator =
        new AndroidFlashGkiDecorator(
            mockDriver,
            mockTestInfo,
            mockCommandExecutor,
            mockLocalFileUtil,
            mockAndroidSystemStateUtil,
            mockAndroidSystemSettingUtil,
            mockFastboot,
            mockSleeper,
            mockAndroidAdbUtil,
            mockAdb,
            mockApkInstaller,
            mockQuotaManager,
            mockDeviceCache,
            mockDeviceInitializationStep) {
          @Override
          public String[] getKernelVersionFromImage(TestInfo testInfo, File image) {
            return null; // Simulate parsing failure
          }
        };

    when(mockDevice.getDeviceId()).thenReturn(TEST_DEVICE_ID);
    AndroidFlashGkiDecoratorSpec spec =
        getDefaultTestSpecBuilder().setGkiInfoTxt("path/to/gki-info.txt").build();

    when(mockJobInfo.combinedSpec(invalidDecorator, TEST_DEVICE_ID)).thenReturn(spec);
    when(mockLocalFileUtil.isFileExist(Path.of(TEST_BOOT_IMAGE_PATH))).thenReturn(true);
    when(mockLocalFileUtil.isDirExist(Path.of(TEST_BOOT_IMAGE_PATH))).thenReturn(false);
    when(mockLocalFileUtil.getFileSize(Path.of(TEST_BOOT_IMAGE_PATH)))
        .thenReturn(TEST_BOOT_IMAGE_SIZE);
    when(mockLocalFileUtil.isFileExist("path/to/gki-info.txt")).thenReturn(true);

    MobileHarnessException expected =
        assertThrows(MobileHarnessException.class, () -> invalidDecorator.run(mockTestInfo));

    assertThat(expected)
        .hasMessageThat()
        .contains("Could not extract kernel version from gki-info.txt");
  }

  @Test
  public void extractAvbtool_extractsAvbtoolAndAvbOpensslExecutable() throws Exception {
    File otaToolsZip = new File("/path/to/otatools.zip");
    Path destDirPath = tempFolder.newFolder("otatools_extracted").toPath().toRealPath();
    Path binDir = Files.createDirectories(destDirPath.resolve("bin"));
    Path avbtoolPath = Files.createFile(binDir.resolve("avbtool"));
    Path avbOpensslPath = Files.createFile(binDir.resolve("avb_openssl"));
    avbtoolPath.toFile().setExecutable(false, false);
    avbOpensslPath.toFile().setExecutable(false, false);

    when(mockLocalFileUtil.createTempDir(tmpDir, "otatools.zip_")).thenReturn(destDirPath);
    when(mockLocalFileUtil.isFileExist(avbtoolPath)).thenReturn(true);
    when(mockLocalFileUtil.isFileExist(avbOpensslPath)).thenReturn(true);

    File result = decorator.extractAvbtool(mockTestInfo, otaToolsZip);

    assertThat(result).isEqualTo(avbtoolPath.toFile());
    assertThat(avbtoolPath.toFile().canExecute()).isTrue();
    assertThat(avbOpensslPath.toFile().canExecute()).isTrue();
  }

  @Test
  public void extractAvbtool_missingAvbOpenssl_returnsExecutableAvbtool() throws Exception {
    File otaToolsZip = new File("/path/to/otatools.zip");
    Path destDirPath = tempFolder.newFolder("otatools_missing_openssl").toPath();
    Path binDir = Files.createDirectories(destDirPath.resolve("bin"));
    Path avbtoolPath = Files.createFile(binDir.resolve("avbtool"));
    avbtoolPath.toFile().setExecutable(false, false);

    when(mockLocalFileUtil.createTempDir(tmpDir, "otatools.zip_")).thenReturn(destDirPath);
    when(mockLocalFileUtil.isFileExist(avbtoolPath)).thenReturn(true);

    File result = decorator.extractAvbtool(mockTestInfo, otaToolsZip);

    assertThat(result).isEqualTo(avbtoolPath.toFile());
    assertThat(avbtoolPath.toFile().canExecute()).isTrue();
  }

  @Test
  public void extractAvbtool_unsafeAvbOpenssl_propagatesResolverException() throws Exception {
    Path otaToolsDir = tempFolder.newFolder("otatools_escaping").toPath();
    Path binDir = Files.createDirectories(otaToolsDir.resolve("bin"));
    Files.writeString(binDir.resolve("avbtool"), "avbtool");
    Path outsideSecret = Files.writeString(tempFolder.newFile("secret_openssl").toPath(), "secret");
    Files.createSymbolicLink(binDir.resolve("avb_openssl"), outsideSecret);
    AndroidFlashGkiDecorator realDecorator = createDecoratorWithRealLocalFileUtil();

    MobileHarnessException exception =
        assertThrows(
            MobileHarnessException.class,
            () -> realDecorator.extractAvbtool(mockTestInfo, otaToolsDir.toFile()));

    assertThat(exception.getErrorId()).isEqualTo(AndroidErrorId.ANDROID_GKI_ARTIFACT_PATH_ESCAPE);
  }

  @Test
  public void extractAvbtool_plainFile_returnsExecutableFile() throws Exception {
    File plainAvbtool = tempFolder.newFile("avbtool");
    plainAvbtool.setExecutable(false, false);
    AndroidFlashGkiDecorator realDecorator = createDecoratorWithRealLocalFileUtil();

    File result = realDecorator.extractAvbtool(mockTestInfo, plainAvbtool);

    assertThat(result).isEqualTo(plainAvbtool);
    assertThat(result.canExecute()).isTrue();
  }

  @Test
  public void setUp_addHashFooter_wiresDiscreteArgsWithSpaces() throws Exception {
    File otaToolsZip = new File("/path with spaces/otatools.zip");
    Path destDirPath = tempFolder.newFolder("otatools_extracted").toPath().toRealPath();
    Path binDir = Files.createDirectories(destDirPath.resolve("bin"));
    Path avbtoolPath = Files.createFile(binDir.resolve("avbtool"));
    Path avbOpensslPath = Files.createFile(binDir.resolve("avb_openssl"));
    Path bootKeyPath = destDirPath.resolve("external/avb/test/data/testkey_rsa4096.pem");
    String bootImagePathWithSpaces = "/tmp/my build/boot.img";

    when(mockLocalFileUtil.createTempDir(tmpDir, "otatools.zip_")).thenReturn(destDirPath);
    when(mockDevice.getDeviceId()).thenReturn(TEST_DEVICE_ID);
    mockSpec(
        AndroidFlashGkiDecoratorSpec.newBuilder()
            .setGkiBootImage(bootImagePathWithSpaces)
            .setOtatoolsZip(otaToolsZip.getPath())
            .setAddHashFooter(true)
            .setSecurityPatchLevel("2026-01-05")
            .build(),
        TEST_DEVICE_ID);
    when(mockLocalFileUtil.isFileExist(Path.of(bootImagePathWithSpaces))).thenReturn(true);
    when(mockLocalFileUtil.getFileSize(Path.of(bootImagePathWithSpaces))).thenReturn(67108864L);
    when(mockLocalFileUtil.isFileExist(avbtoolPath)).thenReturn(true);
    when(mockLocalFileUtil.isFileExist(avbOpensslPath)).thenReturn(true);
    when(mockLocalFileUtil.isFileExist(bootKeyPath)).thenReturn(true);
    when(mockAndroidAdbUtil.getProperty(
            TEST_DEVICE_ID, ImmutableList.of("ro.build.version.release")))
        .thenReturn("16");
    when(mockFastboot.runWithRetry(any(), any(), any(Duration.class), any(boolean.class)))
        .thenReturn("OKAY [  0.001s]");
    ArgumentCaptor<Command> commandCaptor = ArgumentCaptor.forClass(Command.class);
    when(mockCommandExecutor.exec(commandCaptor.capture()))
        .thenReturn(FakeCommandResult.of("", "", 0));

    decorator.run(mockTestInfo);

    List<Command> executedCommands = commandCaptor.getAllValues();
    assertThat(executedCommands).hasSize(1);
    Command avbCommand = executedCommands.get(0);
    assertThat(avbCommand.getExecutable()).isEqualTo(avbtoolPath.toString());
    assertThat(avbCommand.getArguments())
        .containsExactly(
            "add_hash_footer",
            "--image",
            bootImagePathWithSpaces,
            "--partition_size",
            "67108864",
            "--algorithm",
            "SHA256_RSA4096",
            "--key",
            bootKeyPath.toString(),
            "--partition_name",
            "boot",
            "--prop",
            "com.android.build.boot.os_version:16",
            "--prop",
            "com.android.build.boot.security_patch:2026-01-05")
        .inOrder();
    assertThat(avbCommand.getRedirectStderr()).hasValue(false);
  }

  @Test
  public void setUp_mkbootimgArgsWithSpaces_preservesDiscreteCommandArgs() throws Exception {
    File otaToolsZip = new File("/path with spaces/otatools.zip");
    Path destDirPath = tempFolder.newFolder("otatools_extracted").toPath();
    Path mkbootimgPath = destDirPath.resolve("bin/mkbootimg");
    String kernelPathWithSpaces = "/tmp/my kernel/Image";
    String ramdiskPathWithSpaces = "/tmp/my ramdisk/initramfs.img";
    Path generatedBootPath = tmpDir.resolve("boot_generated.img");

    when(mockLocalFileUtil.createTempDir(tmpDir, "otatools.zip_")).thenReturn(destDirPath);
    when(mockDevice.getDeviceId()).thenReturn(TEST_DEVICE_ID);
    mockSpec(
        AndroidFlashGkiDecoratorSpec.newBuilder()
            .setKernelImage(kernelPathWithSpaces)
            .setRamdiskImage(ramdiskPathWithSpaces)
            .setOtatoolsZip(otaToolsZip.getPath())
            .setBootHeaderVersion(4)
            .build(),
        TEST_DEVICE_ID);
    when(mockLocalFileUtil.isFileExist(mkbootimgPath)).thenReturn(true);
    when(mockLocalFileUtil.createTempFile(tmpDir, "boot", ".img")).thenReturn(generatedBootPath);
    when(mockLocalFileUtil.getFileSize(generatedBootPath)).thenReturn(TEST_BOOT_IMAGE_SIZE);
    when(mockFastboot.runWithRetry(any(), any(), any(Duration.class), any(boolean.class)))
        .thenReturn("OKAY [  0.001s]");
    ArgumentCaptor<Command> commandCaptor = ArgumentCaptor.forClass(Command.class);
    when(mockCommandExecutor.exec(commandCaptor.capture()))
        .thenReturn(FakeCommandResult.of("", "", 0));

    decorator.run(mockTestInfo);

    Command mkbootimgCmd = commandCaptor.getValue();
    assertThat(mkbootimgCmd.getExecutable()).isEqualTo(mkbootimgPath.toString());
    assertThat(mkbootimgCmd.getArguments())
        .containsExactly(
            "--kernel",
            kernelPathWithSpaces,
            "--header_version",
            "4",
            "--base",
            "0x00000000",
            "--pagesize",
            "4096",
            "--ramdisk",
            ramdiskPathWithSpaces,
            "-o",
            generatedBootPath.toString())
        .inOrder();
    assertThat(mkbootimgCmd.getRedirectStderr()).hasValue(false);
  }

  @Test
  public void executeHostCommand_commandFailure_wrapsStdoutAndStderr() throws Exception {
    CommandFailureException failure = Mockito.mock(CommandFailureException.class);
    when(failure.result()).thenReturn(FakeCommandResult.of("out line\n", "err detail\n", 1));
    when(mockCommandExecutor.exec(any(Command.class))).thenThrow(failure);

    MobileHarnessException exception =
        assertThrows(
            MobileHarnessException.class,
            () ->
                decorator.executeHostCommand(
                    mockTestInfo, "/tmp/avbtool", "info_image", "--image", "boot.img"));

    assertThat(exception.getErrorId())
        .isEqualTo(AndroidErrorId.ANDROID_FLASH_GKI_DECORATOR_EXECUTE_HOST_COMMAND_ERROR);
    assertThat(exception).hasCauseThat().isSameInstanceAs(failure);
    assertThat(exception).hasMessageThat().contains("stdout = [out line]");
    assertThat(exception).hasMessageThat().contains("stderr = [err detail]");
  }

  @Test
  public void executeHostCommand_commandTimeout_wrapsInExecuteHostCommandError() throws Exception {
    when(mockCommandExecutor.exec(any(Command.class))).thenThrow(mockTimeoutException);

    MobileHarnessException exception =
        assertThrows(
            MobileHarnessException.class,
            () -> decorator.executeHostCommand(mockTestInfo, "/tmp/avbtool", "add_hash_footer"));

    assertThat(exception.getErrorId())
        .isEqualTo(AndroidErrorId.ANDROID_FLASH_GKI_DECORATOR_EXECUTE_HOST_COMMAND_ERROR);
    assertThat(exception).hasCauseThat().isSameInstanceAs(mockTimeoutException);
    assertThat(exception).hasMessageThat().contains("/tmp/avbtool add_hash_footer");
  }

  private AndroidFlashGkiDecorator createDecoratorWithRealLocalFileUtil() {
    return new AndroidFlashGkiDecorator(
        mockDriver,
        mockTestInfo,
        mockCommandExecutor,
        new LocalFileUtil(),
        mockAndroidSystemStateUtil,
        mockAndroidSystemSettingUtil,
        mockFastboot,
        mockSleeper,
        mockAndroidAdbUtil,
        mockAdb,
        mockApkInstaller,
        mockQuotaManager,
        mockDeviceCache,
        mockDeviceInitializationStep);
  }

  private void mockSpec(AndroidFlashGkiDecoratorSpec spec, String deviceId) throws Exception {
    when(mockJobInfo.combinedSpec(decorator, deviceId)).thenReturn(spec);
  }

  private static AndroidFlashGkiDecoratorSpec.Builder getDefaultTestSpecBuilder() {
    return AndroidFlashGkiDecoratorSpec.newBuilder()
        .setGkiBootImage(TEST_BOOT_IMAGE_PATH)
        .setSystemDlkmImage(TEST_SYSTEM_DLKM_IMAGE_PATH);
  }
}
