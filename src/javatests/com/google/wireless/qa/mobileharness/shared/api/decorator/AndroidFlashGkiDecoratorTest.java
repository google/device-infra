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
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.Assert.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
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
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.HexFormat;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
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
  private static final String TMP_DIR = "/tmp/dir";
  private static final String TEST_BOOT_IMAGE_PATH = "path/to/boot.img";
  private static final long TEST_BOOT_IMAGE_SIZE = 1000L;
  private static final String TEST_SYSTEM_DLKM_IMAGE_PATH = "path/to/system_dlkm.img";
  private static final long TEST_SYSTEM_DLKM_IMAGE_SIZE = 2000L;
  private static final String TEST_DEVICE_ID = "123456789ABC";
  private static final String TEST_REMOTE_PROXY_DEVICE_ID = "localhost:12345";
  private static final String TEST_REMOTE_PROXY_FASTBOOT_SERIAL = "tcp:127.0.0.1:54321";

  private AndroidFlashGkiDecorator decorator;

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
    when(mockTestInfo.jobInfo()).thenReturn(mockJobInfo);
    when(mockTestInfo.getTmpFileDir()).thenReturn(TMP_DIR);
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
  public void getRequestedFile_zipExactPath_extractsOnceAndSkipsReUnzip() throws Exception {
    File sourceZip = new File("/path/to/otatools.zip");
    Path destDirPath = expectedZipExtractDir(Path.of(TMP_DIR), sourceZip);
    Path avbtoolPath = destDirPath.resolve("bin/avbtool");
    Path keyPath = destDirPath.resolve("external/avb/test/data/testkey_rsa4096.pem");
    Path matchedBootPath = destDirPath.resolve("boot-6.12.img");

    when(mockLocalFileUtil.isFileExist(avbtoolPath)).thenReturn(true);
    when(mockLocalFileUtil.isFileExist(keyPath)).thenReturn(true);
    when(mockLocalFileUtil.isFileExist(matchedBootPath)).thenReturn(true);
    stubListFilesWithCandidates(destDirPath.toString(), ImmutableList.of(matchedBootPath.toFile()));

    File avbtool = decorator.getRequestedFile(mockTestInfo, "bin/avbtool", sourceZip);
    File key =
        decorator.getRequestedFile(
            mockTestInfo, "external/avb/test/data/testkey_rsa4096.pem", sourceZip);
    File bootImg = decorator.getRequestedFile(mockTestInfo, "boot(.*).img", sourceZip);

    assertThat(avbtool).isEqualTo(avbtoolPath.toFile());
    assertThat(key).isEqualTo(keyPath.toFile());
    assertThat(bootImg).isEqualTo(matchedBootPath.toFile());
    verify(mockLocalFileUtil).prepareDir(destDirPath);
    verify(mockLocalFileUtil).unzipFile(sourceZip.toPath(), destDirPath);
    verify(mockLocalFileUtil).listFilePaths(eq(destDirPath), eq(true), any());
    verify(mockLocalFileUtil, never()).listFilePaths(eq(sourceZip.toPath()), eq(true), any());
  }

  @Test
  public void getRequestedFile_twoZipsWithSameBasename_extractToDistinctDirsWithoutCollision()
      throws Exception {
    File zip1 = new File("/dir1/otatools.zip");
    File zip2 = new File("/dir2/otatools.zip");
    Path destDir1 = expectedZipExtractDir(Path.of(TMP_DIR), zip1);
    Path destDir2 = expectedZipExtractDir(Path.of(TMP_DIR), zip2);
    Path avbtool1 = destDir1.resolve("bin/avbtool");
    Path avbtool2 = destDir2.resolve("bin/avbtool");

    assertThat(destDir1).isNotEqualTo(destDir2);
    when(mockLocalFileUtil.isFileExist(avbtool1)).thenReturn(true);
    when(mockLocalFileUtil.isFileExist(avbtool2)).thenReturn(true);

    File result1 = decorator.getRequestedFile(mockTestInfo, "bin/avbtool", zip1);
    File result2 = decorator.getRequestedFile(mockTestInfo, "bin/avbtool", zip2);

    assertThat(result1).isEqualTo(avbtool1.toFile());
    assertThat(result2).isEqualTo(avbtool2.toFile());
    verify(mockLocalFileUtil).unzipFile(zip1.toPath(), destDir1);
    verify(mockLocalFileUtil).unzipFile(zip2.toPath(), destDir2);
  }

  @Test
  public void getRequestedFile_failedUnzip_doesNotPoisonExtractionCache() throws Exception {
    File sourceZip = new File("/path/to/otatools.zip");
    Path destDirPath = expectedZipExtractDir(Path.of(TMP_DIR), sourceZip);
    Path avbtoolPath = destDirPath.resolve("bin/avbtool");

    doThrow(
            new MobileHarnessException(
                AndroidErrorId.ANDROID_FLASH_GKI_DECORATOR_FILE_NOT_FOUND, "unzip failed"))
        .doReturn("")
        .when(mockLocalFileUtil)
        .unzipFile(sourceZip.toPath(), destDirPath);
    when(mockLocalFileUtil.isFileExist(avbtoolPath)).thenReturn(true);

    assertThrows(
        MobileHarnessException.class,
        () -> decorator.getRequestedFile(mockTestInfo, "bin/avbtool", sourceZip));

    File result = decorator.getRequestedFile(mockTestInfo, "bin/avbtool", sourceZip);

    assertThat(result).isEqualTo(avbtoolPath.toFile());
    verify(mockLocalFileUtil, times(2)).unzipFile(sourceZip.toPath(), destDirPath);
  }

  @Test
  public void getRequestedFile_zipSubdir_matchesRelativePathNotBasename() throws Exception {
    File sourceZip = new File("/path/to/keys.zip");
    Path destDirPath = expectedZipExtractDir(Path.of(TMP_DIR), sourceZip);
    Path matchingKeyPath = destDirPath.resolve("other/testkey_rsa4096.pem");

    when(mockLocalFileUtil.isFileExist(matchingKeyPath)).thenReturn(true);
    stubListFilesWithCandidates(
        destDirPath.toString(),
        ImmutableList.of(
            destDirPath.resolve("a_wrong/testkey_rsa4096.pem").toFile(), matchingKeyPath.toFile()));

    File result = decorator.getRequestedFile(mockTestInfo, "other/testkey_.*\\.pem", sourceZip);

    assertThat(result).isEqualTo(matchingKeyPath.toFile());
    assertGetRequestedFileNotFound(decorator, "non/existent/testkey_rsa4096.pem", sourceZip);
  }

  @Test
  public void getRequestedFile_invalidOrTraversalPath_throwsBeforeAccessingSource()
      throws Exception {
    File sourceZip = new File("/path/to/otatools.zip");
    File sourceDir = new File("/path/to/boot_dir");
    when(mockLocalFileUtil.isDirExist(sourceDir.getPath())).thenReturn(true);

    for (String badPath :
        ImmutableList.of(
            "../escape.img",
            "/abs/path.img",
            "\\abs\\path.img",
            "sub/../../escape.img",
            "sub/../escape.img",
            "./boot.img",
            "sub/./boot.img",
            "",
            ".")) {
      assertGetRequestedFileNotFound(decorator, badPath, sourceZip);
      assertGetRequestedFileNotFound(decorator, badPath, sourceDir);
    }

    verify(mockLocalFileUtil, never()).unzipFile(any(Path.class), any(Path.class));
    verify(mockLocalFileUtil, never()).listFilePaths(any(Path.class), anyBoolean(), any());
  }

  @Test
  public void getRequestedFile_directoryExactPath_skipsListFiles() throws Exception {
    File sourceDir = new File("/path/to/keys_dir");
    String relativeKeyPath = "external/avb/test/data/testkey_rsa4096.pem";
    Path expectedPath = sourceDir.toPath().resolve(relativeKeyPath);

    when(mockLocalFileUtil.isDirExist(sourceDir.getPath())).thenReturn(true);
    when(mockLocalFileUtil.isFileExist(expectedPath)).thenReturn(true);

    File result = decorator.getRequestedFile(mockTestInfo, relativeKeyPath, sourceDir);

    assertThat(result).isEqualTo(expectedPath.toFile());
    verify(mockLocalFileUtil, never()).listFilePaths(any(Path.class), anyBoolean(), any());
  }

  @Test
  public void getRequestedFile_regexMatchedFileOutsideSearchDir_throwsFileNotFound()
      throws Exception {
    File sourceDir = new File("/path/to/boot_dir");
    File outsideFile = new File("/path/to/other_dir/boot-6.12.img");

    when(mockLocalFileUtil.isDirExist(sourceDir.getPath())).thenReturn(true);
    stubListFilesWithCandidates(sourceDir.getPath(), ImmutableList.of(outsideFile));

    assertGetRequestedFileNotFound(decorator, "boot(.*).img", sourceDir);
  }

  @Test
  public void getRequestedFile_directSymlinkPointingOutsideBaseDir_throwsFileNotFound()
      throws Exception {
    Path baseDir = tempFolder.newFolder("base_dir").toPath();
    Path outsideDir = tempFolder.newFolder("outside_dir").toPath();
    Path outsideFile = Files.writeString(outsideDir.resolve("secret.img"), "secret");
    Files.createSymbolicLink(baseDir.resolve("boot.img"), outsideFile);
    AndroidFlashGkiDecorator realDecorator = createDecoratorWithRealLocalFileUtil();

    assertGetRequestedFileNotFound(realDecorator, "boot.img", baseDir.toFile());
  }

  @Test
  public void getRequestedFile_symlinkIntermediateSubdirPointingOutsideBaseDir_throwsFileNotFound()
      throws Exception {
    Path baseDir = tempFolder.newFolder("base_dir_subdir").toPath();
    Path outsideDir = tempFolder.newFolder("outside_dir_subdir").toPath();
    Files.writeString(outsideDir.resolve("boot.img"), "outside");
    Files.createSymbolicLink(baseDir.resolve("linked_sub"), outsideDir);
    AndroidFlashGkiDecorator realDecorator = createDecoratorWithRealLocalFileUtil();

    assertGetRequestedFileNotFound(realDecorator, "linked_sub/boot.img", baseDir.toFile());
    assertGetRequestedFileNotFound(realDecorator, "linked_sub/nonexistent.img", baseDir.toFile());
  }

  @Test
  public void getRequestedFile_regexMatchedSymlinkPointingOutsideBaseDir_throwsFileNotFound()
      throws Exception {
    Path baseDir = tempFolder.newFolder("base_dir_regex").toPath();
    Path outsideDir = tempFolder.newFolder("outside_dir_regex").toPath();
    Path outsideFile = Files.writeString(outsideDir.resolve("boot-6.12.img"), "outside");
    Files.createSymbolicLink(baseDir.resolve("boot-6.12.img"), outsideFile);
    AndroidFlashGkiDecorator realDecorator = createDecoratorWithRealLocalFileUtil();

    assertGetRequestedFileNotFound(realDecorator, "boot(.*)\\.img", baseDir.toFile());
  }

  @Test
  public void getRequestedFile_realDirectoryValidRegularFile_resolvesCleanly() throws Exception {
    Path baseDir = tempFolder.newFolder("base_dir_valid").toPath();
    Path nestedDir = Files.createDirectories(baseDir.resolve("nested"));
    Path validFile = Files.writeString(nestedDir.resolve("boot-6.12.img"), "valid-boot");
    AndroidFlashGkiDecorator realDecorator = createDecoratorWithRealLocalFileUtil();

    File exactResult =
        realDecorator.getRequestedFile(mockTestInfo, "nested/boot-6.12.img", baseDir.toFile());
    File regexResult =
        realDecorator.getRequestedFile(mockTestInfo, "boot-.*\\.img", baseDir.toFile());

    assertThat(exactResult).isEqualTo(validFile.toFile());
    assertThat(regexResult).isEqualTo(validFile.toFile());
  }

  @Test
  public void getRequestedFile_safeInTreeSymlink_allowed() throws Exception {
    Path baseDir = tempFolder.newFolder("base_dir_safe_symlink").toPath();
    Path targetFile = Files.writeString(baseDir.resolve("boot-6.12.img"), "boot-bytes");
    Path symlink = Files.createSymbolicLink(baseDir.resolve("boot.img"), targetFile.getFileName());
    AndroidFlashGkiDecorator realDecorator = createDecoratorWithRealLocalFileUtil();

    File result = realDecorator.getRequestedFile(mockTestInfo, "boot.img", baseDir.toFile());

    assertThat(result).isEqualTo(symlink.toFile());
    assertThat(Files.readString(result.toPath())).isEqualTo("boot-bytes");
  }

  @Test
  public void getRequestedFile_danglingSymlink_throwsFileNotFound() throws Exception {
    Path baseDir = tempFolder.newFolder("base_dir_dangling").toPath();
    Files.createSymbolicLink(baseDir.resolve("boot.img"), Path.of("nonexistent.img"));
    AndroidFlashGkiDecorator realDecorator = createDecoratorWithRealLocalFileUtil();

    assertGetRequestedFileNotFound(realDecorator, "boot.img", baseDir.toFile());
  }

  @Test
  public void getRequestedFile_cyclicSymlink_handledWithoutStackOverflow() throws Exception {
    Path baseDir = tempFolder.newFolder("base_dir_cyclic").toPath();
    Files.createSymbolicLink(baseDir.resolve("loop"), Path.of("."));
    Path bootFile = Files.writeString(baseDir.resolve("boot-6.12.img"), "boot-bytes");
    AndroidFlashGkiDecorator realDecorator = createDecoratorWithRealLocalFileUtil();

    File matched = realDecorator.getRequestedFile(mockTestInfo, "boot-.*\\.img", baseDir.toFile());
    assertThat(matched).isEqualTo(bootFile.toFile());

    assertGetRequestedFileNotFound(realDecorator, "loop", baseDir.toFile());
  }

  @Test
  public void getRequestedFile_symlinkedRootDirectory_regexLookupResolvesWhileBlockingEscapes()
      throws Exception {
    Path targetDir = tempFolder.newFolder("target_root").toPath();
    Path validBoot = Files.writeString(targetDir.resolve("boot-6.12.img"), "boot-bytes");
    Path outsideDir = tempFolder.newFolder("outside_root").toPath();
    Path outsideFile = Files.writeString(outsideDir.resolve("secret.img"), "secret");
    Path linkedParent = tempFolder.newFolder("linked_parent").toPath();
    Path linkedDir = Files.createSymbolicLink(linkedParent.resolve("linked_dir"), targetDir);
    Files.createSymbolicLink(linkedDir.resolve("evil.img"), outsideFile);
    AndroidFlashGkiDecorator realDecorator = createDecoratorWithRealLocalFileUtil();

    File resolved =
        realDecorator.getRequestedFile(mockTestInfo, "boot.*\\.img", linkedDir.toFile());

    assertThat(resolved).isEqualTo(validBoot.toRealPath().toFile());
    assertThat(Files.readString(resolved.toPath())).isEqualTo("boot-bytes");
    assertGetRequestedFileNotFound(realDecorator, "evil\\.img", linkedDir.toFile());
  }

  @Test
  public void getRequestedFile_regexMatchesMultipleFiles_returnsDeterministicSortedFirst()
      throws Exception {
    File sourceDir = new File("/path/to/boot_dir");
    Path secondMatch = sourceDir.toPath().resolve("b/boot-2.img");
    Path firstMatch = sourceDir.toPath().resolve("a/boot-1.img");

    when(mockLocalFileUtil.isDirExist(sourceDir.getPath())).thenReturn(true);
    when(mockLocalFileUtil.isFileExist(firstMatch)).thenReturn(true);
    stubListFilesWithCandidates(
        sourceDir.getPath(), ImmutableList.of(secondMatch.toFile(), firstMatch.toFile()));

    File result = decorator.getRequestedFile(mockTestInfo, ".*/boot-.*\\.img", sourceDir);

    assertThat(result).isEqualTo(firstMatch.toFile());
  }

  @Test
  public void getRequestedFile_malformedRegex_throwsFileNotFound() throws Exception {
    File sourceDir = new File("/path/to/boot_dir");
    when(mockLocalFileUtil.isDirExist(sourceDir.getPath())).thenReturn(true);

    assertGetRequestedFileNotFound(decorator, "[unclosed", sourceDir);
  }

  @Test
  public void getRequestedFile_realZipExtractionEndToEnd_resolvesExactAndRegex() throws Exception {
    Path tmpRoot = tempFolder.newFolder("zip_tmp").toPath();
    when(mockTestInfo.getTmpFileDir()).thenReturn(tmpRoot.toString());
    Path zipFile = tempFolder.getRoot().toPath().resolve("otatools.zip");
    try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(zipFile))) {
      zos.putNextEntry(new ZipEntry("bin/avbtool"));
      zos.write("#!/bin/sh\n".getBytes(UTF_8));
      zos.closeEntry();
      zos.putNextEntry(new ZipEntry("nested/boot-6.12.img"));
      zos.write("boot-image-content".getBytes(UTF_8));
      zos.closeEntry();
    }
    AndroidFlashGkiDecorator realDecorator = createDecoratorWithRealLocalFileUtil();

    File avbtool = realDecorator.getRequestedFile(mockTestInfo, "bin/avbtool", zipFile.toFile());
    File bootImg = realDecorator.getRequestedFile(mockTestInfo, "boot-.*\\.img", zipFile.toFile());

    assertThat(Files.readString(avbtool.toPath())).isEqualTo("#!/bin/sh\n");
    assertThat(Files.readString(bootImg.toPath())).isEqualTo("boot-image-content");
  }

  @Test
  public void extractAvbtool_extractsAvbtoolAndSiblingAvbOpensslExecutable() throws Exception {
    Path tmpRoot = tempFolder.getRoot().toPath();
    when(mockTestInfo.getTmpFileDir()).thenReturn(tmpRoot.toString());

    File otaToolsZip = new File("/path/to/otatools.zip");
    Path destDirPath = expectedZipExtractDir(tmpRoot, otaToolsZip);
    Path binDir = destDirPath.resolve("bin");
    Files.createDirectories(binDir);
    Path avbtoolPath = Files.createFile(binDir.resolve("avbtool"));
    Path avbOpensslPath = Files.createFile(binDir.resolve("avb_openssl"));
    avbtoolPath.toFile().setExecutable(false, false);
    avbOpensslPath.toFile().setExecutable(false, false);

    when(mockLocalFileUtil.isFileExist(avbtoolPath)).thenReturn(true);
    when(mockLocalFileUtil.isFileExist(avbOpensslPath)).thenReturn(true);

    File result = decorator.extractAvbtool(mockTestInfo, otaToolsZip);

    assertThat(result).isEqualTo(avbtoolPath.toFile());
    assertThat(avbtoolPath.toFile().canExecute()).isTrue();
    assertThat(avbOpensslPath.toFile().canExecute()).isTrue();
    verify(mockLocalFileUtil).unzipFile(otaToolsZip.toPath(), destDirPath);
  }

  @Test
  public void extractAvbtool_missingAvbOpenssl_logsWarningAndReturnsAvbtool() throws Exception {
    Path tmpRoot = tempFolder.getRoot().toPath();
    when(mockTestInfo.getTmpFileDir()).thenReturn(tmpRoot.toString());

    File otaToolsZip = new File("/path/to/otatools.zip");
    Path destDirPath = expectedZipExtractDir(tmpRoot, otaToolsZip);
    Path binDir = destDirPath.resolve("bin");
    Files.createDirectories(binDir);
    Path avbtoolPath = Files.createFile(binDir.resolve("avbtool"));
    avbtoolPath.toFile().setExecutable(false, false);

    when(mockLocalFileUtil.isFileExist(avbtoolPath)).thenReturn(true);
    stubListFilesWithCandidates(destDirPath.toString(), ImmutableList.of(avbtoolPath.toFile()));

    File result = decorator.extractAvbtool(mockTestInfo, otaToolsZip);

    assertThat(result).isEqualTo(avbtoolPath.toFile());
    assertThat(avbtoolPath.toFile().canExecute()).isTrue();
    verify(mockLocalFileUtil).unzipFile(otaToolsZip.toPath(), destDirPath);
    verify(mockLog).atWarning();
    verify(mockApi)
        .log(
            eq("Could not get %s from %s: %s"),
            eq("bin/avb_openssl"),
            eq("otatools.zip"),
            any(String.class));
  }

  @Test
  public void extractAvbtool_escapingAvbOpensslSymlink_throwsFileNotFound() throws Exception {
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

    assertThat(exception.getErrorId())
        .isEqualTo(AndroidErrorId.ANDROID_FLASH_GKI_DECORATOR_FILE_NOT_FOUND);
  }

  @Test
  public void extractAvbtool_missingAvbtool_throwsFileNotFound() throws Exception {
    Path otaToolsDir = tempFolder.newFolder("otatools_missing").toPath();
    Files.createDirectories(otaToolsDir.resolve("bin"));
    AndroidFlashGkiDecorator realDecorator = createDecoratorWithRealLocalFileUtil();

    MobileHarnessException exception =
        assertThrows(
            MobileHarnessException.class,
            () -> realDecorator.extractAvbtool(mockTestInfo, otaToolsDir.toFile()));

    assertThat(exception.getErrorId())
        .isEqualTo(AndroidErrorId.ANDROID_FLASH_GKI_DECORATOR_FILE_NOT_FOUND);
  }

  @Test
  public void setUp_clearsZipExtractionCacheAndWiresAddHashFooterWithDiscreteArgs()
      throws Exception {
    File otaToolsZip = new File("/path with spaces/otatools.zip");
    Path destDirPath = expectedZipExtractDir(Path.of(TMP_DIR), otaToolsZip);
    Path avbtoolPath = destDirPath.resolve("bin/avbtool");
    Path avbOpensslPath = destDirPath.resolve("bin/avb_openssl");
    Path bootKeyPath = destDirPath.resolve("external/avb/test/data/testkey_rsa4096.pem");

    // Pre-populate the extraction cache before setUp() runs.
    when(mockLocalFileUtil.isFileExist(avbtoolPath)).thenReturn(true);
    assertThat(decorator.getRequestedFile(mockTestInfo, "bin/avbtool", otaToolsZip))
        .isEqualTo(avbtoolPath.toFile());

    String bootImagePathWithSpaces = "/tmp/my build/boot.img";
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
    when(mockLocalFileUtil.isFileExist(avbOpensslPath)).thenReturn(true);
    when(mockLocalFileUtil.isFileExist(bootKeyPath)).thenReturn(true);
    when(mockAndroidAdbUtil.getProperty(
            TEST_DEVICE_ID, ImmutableList.of("ro.build.version.release")))
        .thenReturn("16");
    when(mockFastboot.runWithRetry(any(), any(), any(Duration.class), any(boolean.class)))
        .thenReturn("OKAY [  0.001s]");

    CommandResult duResult = Mockito.mock(CommandResult.class);
    when(duResult.stdout()).thenReturn("67108864\t/tmp/my build/boot.img\n");
    CommandResult avbResult = Mockito.mock(CommandResult.class);
    when(avbResult.stdout()).thenReturn("");
    ArgumentCaptor<Command> commandCaptor = ArgumentCaptor.forClass(Command.class);
    when(mockCommandExecutor.exec(commandCaptor.capture())).thenReturn(duResult, avbResult);

    decorator.run(mockTestInfo);

    // Cache was cleared at start of setUp(), so otatools.zip was extracted once before setUp()
    // and once during setUp() (not 3 times during setUp()).
    verify(mockLocalFileUtil, times(2)).unzipFile(otaToolsZip.toPath(), destDirPath);

    List<Command> executedCommands = commandCaptor.getAllValues();
    assertThat(executedCommands).hasSize(2);
    assertThat(executedCommands.get(0).getExecutable()).isEqualTo("du");
    assertThat(executedCommands.get(0).getArguments())
        .containsExactly("-bL", bootImagePathWithSpaces)
        .inOrder();
    assertThat(executedCommands.get(0).getRedirectStderr()).hasValue(false);
    assertThat(executedCommands.get(1).getExecutable()).isEqualTo(avbtoolPath.toString());
    assertThat(executedCommands.get(1).getArguments())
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
    assertThat(executedCommands.get(1).getRedirectStderr()).hasValue(false);
  }

  @Test
  public void setUp_mkbootimgArgsWithSpaces_preservesDiscreteCommandArgs() throws Exception {
    File otaToolsZip = new File("/path with spaces/otatools.zip");
    Path destDirPath = expectedZipExtractDir(Path.of(TMP_DIR), otaToolsZip);
    Path mkbootimgPath = destDirPath.resolve("bin/mkbootimg");
    String kernelPathWithSpaces = "/tmp/my kernel/Image";
    String ramdiskPathWithSpaces = "/tmp/my ramdisk/initramfs.img";
    Path generatedBootPath = Path.of(TMP_DIR, "boot_generated.img");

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
    when(mockLocalFileUtil.createTempFile(Path.of(TMP_DIR), "boot", ".img"))
        .thenReturn(generatedBootPath);
    when(mockLocalFileUtil.getFileSize(generatedBootPath)).thenReturn(TEST_BOOT_IMAGE_SIZE);
    when(mockFastboot.runWithRetry(any(), any(), any(Duration.class), any(boolean.class)))
        .thenReturn("OKAY [  0.001s]");
    CommandResult mkbootimgResult = Mockito.mock(CommandResult.class);
    when(mkbootimgResult.stdout()).thenReturn("");
    ArgumentCaptor<Command> commandCaptor = ArgumentCaptor.forClass(Command.class);
    when(mockCommandExecutor.exec(commandCaptor.capture())).thenReturn(mkbootimgResult);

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
  public void executeHostCommand_preservesSpacesAndDisablesStderrRedirect() throws Exception {
    CommandResult mockResult = Mockito.mock(CommandResult.class);
    when(mockResult.stdout()).thenReturn("ok\n");
    ArgumentCaptor<Command> commandCaptor = ArgumentCaptor.forClass(Command.class);
    when(mockCommandExecutor.exec(commandCaptor.capture())).thenReturn(mockResult);

    CommandResult result =
        decorator.executeHostCommand(
            mockTestInfo,
            "/tmp/dir with spaces/bin/avbtool",
            "add_hash_footer",
            "--image",
            "/tmp/my build/boot.img");

    assertThat(result).isSameInstanceAs(mockResult);
    Command captured = commandCaptor.getValue();
    assertThat(captured.getExecutable()).isEqualTo("/tmp/dir with spaces/bin/avbtool");
    assertThat(captured.getArguments())
        .containsExactly("add_hash_footer", "--image", "/tmp/my build/boot.img")
        .inOrder();
    assertThat(captured.getRedirectStderr()).hasValue(false);
  }

  @Test
  public void executeHostCommand_commandFailure_wrapsStdoutAndStderr() throws Exception {
    CommandResult mockPopulatedResult = Mockito.mock(CommandResult.class);
    when(mockPopulatedResult.stdout()).thenReturn("out line\n");
    when(mockPopulatedResult.stderr()).thenReturn("err detail\n");
    CommandFailureException populatedFailure = Mockito.mock(CommandFailureException.class);
    when(populatedFailure.result()).thenReturn(mockPopulatedResult);

    CommandResult mockNullResult = Mockito.mock(CommandResult.class);
    when(mockNullResult.stdout()).thenReturn(null);
    when(mockNullResult.stderr()).thenReturn(null);
    CommandFailureException nullFailure = Mockito.mock(CommandFailureException.class);
    when(nullFailure.result()).thenReturn(mockNullResult);

    when(mockCommandExecutor.exec(any(Command.class))).thenThrow(populatedFailure, nullFailure);

    for (CommandFailureException failure : ImmutableList.of(populatedFailure, nullFailure)) {
      MobileHarnessException exception =
          assertThrows(
              MobileHarnessException.class,
              () ->
                  decorator.executeHostCommand(
                      mockTestInfo, "/tmp/avbtool", "info_image", "--image", "boot.img"));
      assertThat(exception.getErrorId())
          .isEqualTo(AndroidErrorId.ANDROID_FLASH_GKI_DECORATOR_EXECUTE_HOST_COMMAND_ERROR);
      assertThat(exception).hasCauseThat().isSameInstanceAs(failure);
      boolean isNull = failure.equals(nullFailure);
      assertThat(exception)
          .hasMessageThat()
          .contains(isNull ? "stdout = []" : "stdout = [out line]");
      assertThat(exception)
          .hasMessageThat()
          .contains(isNull ? "stderr = []" : "stderr = [err detail]");
    }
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

  private void assertGetRequestedFileNotFound(
      AndroidFlashGkiDecorator targetDecorator, String requestedFileName, File sourceFile) {
    MobileHarnessException exception =
        assertThrows(
            MobileHarnessException.class,
            () -> targetDecorator.getRequestedFile(mockTestInfo, requestedFileName, sourceFile));
    assertThat(exception.getErrorId())
        .isEqualTo(AndroidErrorId.ANDROID_FLASH_GKI_DECORATOR_FILE_NOT_FOUND);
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

  private void stubListFilesWithCandidates(String dirPath, List<File> candidates) throws Exception {
    when(mockLocalFileUtil.listFilePaths(eq(Path.of(dirPath)), eq(true), any()))
        .thenAnswer(invocation -> {
          DirectoryStream.Filter<Path> filter = invocation.getArgument(2);
          ImmutableList.Builder<Path> matched = ImmutableList.builder();
          for (File candidate : candidates) {
            Path candidatePath = candidate.toPath();
            if (filter.accept(candidatePath)) {
              matched.add(candidatePath);
            }
          }
          return matched.build();
        });
  }

  private static Path expectedZipExtractDir(Path tmpDir, File sourceZip) throws Exception {
    String normalizedSourcePath = sourceZip.toPath().toAbsolutePath().normalize().toString();
    byte[] digest =
        MessageDigest.getInstance("SHA-256").digest(normalizedSourcePath.getBytes(UTF_8));
    String hashPrefix = HexFormat.of().formatHex(digest, /* fromIndex= */ 0, /* toIndex= */ 8);
    return tmpDir.resolve(sourceZip.getName() + "_" + hashPrefix + "_zip");
  }
}
