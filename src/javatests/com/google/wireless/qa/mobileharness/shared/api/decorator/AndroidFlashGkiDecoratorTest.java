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
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.common.flogger.FluentLogger;
import com.google.devtools.deviceinfra.platform.android.lightning.internal.sdk.adb.Adb;
import com.google.devtools.deviceinfra.platform.android.sdk.fastboot.Enums.FastbootProperty;
import com.google.devtools.deviceinfra.platform.android.sdk.fastboot.Fastboot;
import com.google.devtools.mobileharness.api.model.error.AndroidErrorId;
import com.google.devtools.mobileharness.api.model.error.BasicErrorId;
import com.google.devtools.mobileharness.api.model.error.MobileHarnessException;
import com.google.devtools.mobileharness.api.testrunner.device.cache.DeviceCache;
import com.google.devtools.mobileharness.api.testrunner.step.android.DeviceInitializationStep;
import com.google.devtools.mobileharness.platform.android.file.AndroidFileUtil;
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
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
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
  @Mock private AndroidFileUtil mockAndroidFileUtil;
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
    when(mockApi.withCause(any())).thenReturn(mockApi);
    when(mockQuotaManager.acquire(any(), anyInt())).thenReturn(mockQuotaLease);
    when(mockAndroidSystemStateUtil.becomeRoot(any())).thenReturn(true);
    when(mockAndroidSystemStateUtil.isOnline(any())).thenReturn(true);

    decorator =
        new AndroidFlashGkiDecorator(
            mockDriver,
            mockTestInfo,
            mockCommandExecutor,
            mockLocalFileUtil,
            mockAndroidFileUtil,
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
            mockAndroidFileUtil,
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
            mockAndroidFileUtil,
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
            mockAndroidFileUtil,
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
    AndroidFlashGkiDecorator realDecorator = createDecoratorWithLocalFileUtil(new LocalFileUtil());

    assertGetRequestedFileNotFound(realDecorator, "boot.img", baseDir.toFile());
  }

  @Test
  public void getRequestedFile_symlinkIntermediateSubdirPointingOutsideBaseDir_throwsFileNotFound()
      throws Exception {
    Path baseDir = tempFolder.newFolder("base_dir_subdir").toPath();
    Path outsideDir = tempFolder.newFolder("outside_dir_subdir").toPath();
    Files.writeString(outsideDir.resolve("boot.img"), "outside");
    Files.createSymbolicLink(baseDir.resolve("linked_sub"), outsideDir);
    AndroidFlashGkiDecorator realDecorator = createDecoratorWithLocalFileUtil(new LocalFileUtil());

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
    AndroidFlashGkiDecorator realDecorator = createDecoratorWithLocalFileUtil(new LocalFileUtil());

    assertGetRequestedFileNotFound(realDecorator, "boot(.*)\\.img", baseDir.toFile());
  }

  @Test
  public void getRequestedFile_realDirectoryValidRegularFile_resolvesCleanly() throws Exception {
    Path baseDir = tempFolder.newFolder("base_dir_valid").toPath();
    Path nestedDir = Files.createDirectories(baseDir.resolve("nested"));
    Path validFile = Files.writeString(nestedDir.resolve("boot-6.12.img"), "valid-boot");
    AndroidFlashGkiDecorator realDecorator = createDecoratorWithLocalFileUtil(new LocalFileUtil());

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
  public void getRequestedFile_regexWithEscapedDotsAndDigits_resolvesWhileTraversalThrows()
      throws Exception {
    Path baseDir = tempFolder.newFolder("base_dir_regex_escapes").toPath();
    Path validFile = Files.writeString(baseDir.resolve("boot-6.12.img"), "valid-boot");
    AndroidFlashGkiDecorator realDecorator = createDecoratorWithLocalFileUtil(new LocalFileUtil());

    File regexResult =
        realDecorator.getRequestedFile(mockTestInfo, "boot-\\d+\\.\\d+\\.img", baseDir.toFile());
    assertThat(regexResult).isEqualTo(validFile.toFile());

    File wildcardAfterEscapedDotResult =
        realDecorator.getRequestedFile(mockTestInfo, "boot-6\\..*\\.img", baseDir.toFile());
    assertThat(wildcardAfterEscapedDotResult).isEqualTo(validFile.toFile());

    for (String badPath :
        ImmutableList.of("sub\\..\\secret.img", "..\\secret.img", "sub\\..", "../secret.img")) {
      MobileHarnessException exception =
          assertThrows(
              MobileHarnessException.class,
              () -> realDecorator.getRequestedFile(mockTestInfo, badPath, baseDir.toFile()));
      assertThat(exception.getErrorId())
          .isEqualTo(AndroidErrorId.ANDROID_FLASH_GKI_DECORATOR_FILE_NOT_FOUND);
    }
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
  public void setUp_clearsZipExtractionCacheAndWiresAddHashFootersWithDiscreteArgs()
      throws Exception {
    File otaToolsZip = new File("/path with spaces/otatools.zip");
    Path destDirPath = expectedZipExtractDir(Path.of(TMP_DIR), otaToolsZip);
    Path avbtoolPath = destDirPath.resolve("bin/avbtool");
    Path avbOpensslPath = destDirPath.resolve("bin/avb_openssl");
    Path bootKeyPath = destDirPath.resolve("keys/boot_key.pem");
    Path miscInfoPath = Path.of("/tmp/my build/misc_info.txt");

    // Pre-populate the extraction cache before setUp() runs.
    when(mockLocalFileUtil.isFileExist(avbtoolPath)).thenReturn(true);
    assertThat(decorator.getRequestedFile(mockTestInfo, "bin/avbtool", otaToolsZip))
        .isEqualTo(avbtoolPath.toFile());

    String bootImagePathWithSpaces = "/tmp/my build/boot.img";
    Path copiedBootPath = stubTempImageCopy(Path.of(TMP_DIR), "boot");
    stubFastbootReadyForSetUp();
    AndroidFlashGkiDecoratorSpec spec =
        AndroidFlashGkiDecoratorSpec.newBuilder()
            .setGkiBootImage(bootImagePathWithSpaces)
            .setOtatoolsZip(otaToolsZip.getPath())
            .setMiscInfoTxt(miscInfoPath.toString())
            .setUpdateVbmetaImage(false)
            .build();
    assertThat(spec.hasBootImageKeyPath()).isFalse();
    assertThat(spec.hasBootImageAlgorithm()).isFalse();
    mockSpec(spec, TEST_DEVICE_ID);
    when(mockLocalFileUtil.isFileExist(Path.of(bootImagePathWithSpaces))).thenReturn(true);
    when(mockLocalFileUtil.isFileExist(avbOpensslPath)).thenReturn(true);
    when(mockLocalFileUtil.isFileExist(bootKeyPath)).thenReturn(true);
    stubMiscInfoFile(
        miscInfoPath,
        ImmutableList.of(
            "boot_size=67108864",
            "avb_boot_add_hash_footer_args=--prop com.android.build.boot.os_version:16"
                + " --prop com.android.build.boot.security_patch:2026-01-05",
            "avb_boot_algorithm=SHA256_RSA2048",
            "avb_boot_key_path=keys/boot_key.pem"));

    ArgumentCaptor<Command> commandCaptor = captureAvbCommands();

    decorator.run(mockTestInfo);

    // Cache was cleared at start of setUp(), so otatools.zip was extracted once before setUp()
    // and once during setUp() (not re-extracted for avb_openssl or signing key).
    verify(mockLocalFileUtil, times(2)).unzipFile(otaToolsZip.toPath(), destDirPath);
    verify(mockLocalFileUtil).copyFileOrDir(Path.of(bootImagePathWithSpaces), copiedBootPath);

    List<Command> executedCommands = commandCaptor.getAllValues();
    assertThat(executedCommands).hasSize(1);
    assertThat(executedCommands.get(0).getExecutable()).isEqualTo(avbtoolPath.toString());
    assertThat(executedCommands.get(0).getArguments())
        .containsExactly(
            "add_hash_footer",
            "--image",
            copiedBootPath.toString(),
            "--partition_size",
            "67108864",
            "--partition_name",
            "boot",
            "--prop",
            "com.android.build.boot.os_version:16",
            "--prop",
            "com.android.build.boot.security_patch:2026-01-05",
            "--algorithm",
            "SHA256_RSA2048",
            "--key",
            bootKeyPath.toString())
        .inOrder();
    assertThat(executedCommands.get(0).getRedirectStderr()).hasValue(false);
    verify(mockFastboot)
        .runWithRetry(
            eq(TEST_DEVICE_ID),
            eq(new String[] {"flash", "boot", copiedBootPath.toString()}),
            any(Duration.class),
            eq(false));
  }

  @Test
  public void addHashFooters_miscInfoMultiPartitionSignedAndUnsigned() throws Exception {
    File otaToolsZip = new File("/path/to/otatools.zip");
    Path otaDestDir = stubOtaToolsExtracted(otaToolsZip);
    Path bootKeyPath = otaDestDir.resolve("keys/boot.pem");
    Path miscInfoPath = Path.of("/path/to/misc_info.txt");
    Path copiedBoot = stubTempImageCopy(Path.of(TMP_DIR), "boot");
    Path copiedVendorBoot = stubTempImageCopy(Path.of(TMP_DIR), "vendor_boot");
    Path copiedVendorKernelBoot = stubTempImageCopy(Path.of(TMP_DIR), "vendor_kernel_boot");
    Path copiedDtbo = stubTempImageCopy(Path.of(TMP_DIR), "dtbo");
    when(mockLocalFileUtil.isFileExist(bootKeyPath)).thenReturn(true);
    for (String img :
        ImmutableList.of(
            "/images/boot.img",
            "/images/vendor_boot.img",
            "/images/vendor_kernel_boot.img",
            "/images/dtbo.img")) {
      when(mockLocalFileUtil.isFileExist(Path.of(img))).thenReturn(true);
    }
    stubMiscInfoFile(
        miscInfoPath,
        ImmutableList.of(
            "boot_size=67108864",
            "avb_boot_add_hash_footer_args=--prop com.android.build.boot.os_version:16",
            "avb_boot_algorithm=SHA256_RSA2048",
            "avb_boot_key_path=keys/boot.pem",
            "vendor_boot_size=33554432",
            "avb_vendor_boot_add_hash_footer_args=--prop"
                + " com.android.build.vendor_boot.os_version:16",
            "vendor_kernel_boot_size=16777216",
            "avb_vendor_kernel_boot_add_hash_footer_args=--rollback_index 5",
            "dtbo_size=8388608",
            "avb_dtbo_add_hash_footer_args=--prop"
                + " com.android.build.dtbo.security_patch:2026-01-05"));
    ArgumentCaptor<Command> commandCaptor = captureAvbCommands();

    AndroidFlashGkiDecorator.FlashImages updated =
        decorator.addHashFooters(
            mockTestInfo,
            defaultAvbContextBuilder().setMiscInfoFile(miscInfoPath.toFile()).build(),
            AndroidFlashGkiDecorator.FlashImages.builder()
                .setGkiBootImage(new File("/images/boot.img"))
                .setVendorBootImage(new File("/images/vendor_boot.img"))
                .setVendorKernelBootImage(new File("/images/vendor_kernel_boot.img"))
                .setDtboImage(new File("/images/dtbo.img"))
                .build());

    verify(mockLocalFileUtil, times(1)).readLineListFromFile(miscInfoPath.toString());
    assertThat(updated.gkiBootImage()).isEqualTo(copiedBoot.toFile());
    assertThat(updated.vendorBootImage()).hasValue(copiedVendorBoot.toFile());
    assertThat(updated.vendorKernelBootImage()).hasValue(copiedVendorKernelBoot.toFile());
    assertThat(updated.dtboImage()).hasValue(copiedDtbo.toFile());
    List<Command> cmds = commandCaptor.getAllValues();
    assertThat(cmds).hasSize(4);
    assertThat(cmds.get(0).getArguments())
        .containsExactly(
            "add_hash_footer",
            "--image",
            copiedBoot.toString(),
            "--partition_size",
            "67108864",
            "--partition_name",
            "boot",
            "--prop",
            "com.android.build.boot.os_version:16",
            "--algorithm",
            "SHA256_RSA2048",
            "--key",
            bootKeyPath.toString())
        .inOrder();
    assertThat(cmds.get(1).getArguments())
        .containsExactly(
            "add_hash_footer",
            "--image",
            copiedVendorBoot.toString(),
            "--partition_size",
            "33554432",
            "--partition_name",
            "vendor_boot",
            "--prop",
            "com.android.build.vendor_boot.os_version:16")
        .inOrder();
    assertThat(cmds.get(2).getArguments())
        .containsExactly(
            "add_hash_footer",
            "--image",
            copiedVendorKernelBoot.toString(),
            "--partition_size",
            "16777216",
            "--partition_name",
            "vendor_kernel_boot",
            "--rollback_index",
            "5")
        .inOrder();
    assertThat(cmds.get(3).getArguments())
        .containsExactly(
            "add_hash_footer",
            "--image",
            copiedDtbo.toString(),
            "--partition_size",
            "8388608",
            "--partition_name",
            "dtbo",
            "--prop",
            "com.android.build.dtbo.security_patch:2026-01-05")
        .inOrder();
  }

  @Test
  public void addHashFooters_miscInfoHashtreeSystemAndVendorDlkm() throws Exception {
    File otaToolsZip = new File("/path/to/otatools.zip");
    Path otaDestDir = stubOtaToolsExtracted(otaToolsZip);
    Path rsa4096KeyPath = otaDestDir.resolve("external/avb/test/data/testkey_rsa4096.pem");
    Path miscInfoPath = Path.of("/path/to/misc_info.txt");
    Path copiedBoot = stubTempImageCopy(Path.of(TMP_DIR), "boot");
    Path copiedSystemDlkm = stubTempImageCopy(Path.of(TMP_DIR), "system_dlkm");
    Path copiedVendorDlkm = stubTempImageCopy(Path.of(TMP_DIR), "vendor_dlkm");
    when(mockLocalFileUtil.isFileExist(rsa4096KeyPath)).thenReturn(true);
    for (String img :
        ImmutableList.of(
            "/images/boot.img", "/images/system_dlkm.img", "/images/vendor_dlkm.img")) {
      when(mockLocalFileUtil.isFileExist(Path.of(img))).thenReturn(true);
    }
    stubMiscInfoFile(
        miscInfoPath,
        ImmutableList.of(
            "boot_size=67108864",
            "avb_boot_add_hash_footer_args=--prop com.android.build.boot.os_version:16",
            "avb_system_dlkm_hashtree_enable=true",
            "system_dlkm_size=16777216",
            "avb_system_dlkm_add_hashtree_footer_args=--hash_algorithm sha256",
            "avb_vendor_dlkm_hashtree_enable=true",
            "avb_vendor_dlkm_add_hashtree_footer_args=--hash_algorithm sha256"
                + " --prop com.android.build.vendor_dlkm.os_version:16",
            "avb_vendor_dlkm_algorithm=SHA256_RSA4096"));
    ArgumentCaptor<Command> commandCaptor = captureAvbCommands();

    AndroidFlashGkiDecorator.FlashImages updated =
        decorator.addHashFooters(
            mockTestInfo,
            defaultAvbContextBuilder().setMiscInfoFile(miscInfoPath.toFile()).build(),
            AndroidFlashGkiDecorator.FlashImages.builder()
                .setGkiBootImage(new File("/images/boot.img"))
                .setSystemDlkmImage(new File("/images/system_dlkm.img"))
                .setVendorDlkmImage(new File("/images/vendor_dlkm.img"))
                .build());

    assertThat(updated.gkiBootImage()).isEqualTo(copiedBoot.toFile());
    assertThat(updated.systemDlkmImage()).hasValue(copiedSystemDlkm.toFile());
    assertThat(updated.vendorDlkmImage()).hasValue(copiedVendorDlkm.toFile());

    List<Command> cmds = commandCaptor.getAllValues();
    assertThat(cmds).hasSize(3);
    assertThat(cmds.get(0).getArguments())
        .containsExactly(
            "add_hash_footer",
            "--image",
            copiedBoot.toString(),
            "--partition_size",
            "67108864",
            "--partition_name",
            "boot",
            "--prop",
            "com.android.build.boot.os_version:16")
        .inOrder();
    // Hashtree footers include --do_not_generate_fec and omit --partition_size even when *_size
    // is present in misc_info.txt.
    assertThat(cmds.get(1).getArguments())
        .containsExactly(
            "add_hashtree_footer",
            "--do_not_generate_fec",
            "--image",
            copiedSystemDlkm.toString(),
            "--partition_name",
            "system_dlkm",
            "--hash_algorithm",
            "sha256")
        .inOrder();
    assertThat(cmds.get(2).getArguments())
        .containsExactly(
            "add_hashtree_footer",
            "--do_not_generate_fec",
            "--image",
            copiedVendorDlkm.toString(),
            "--partition_name",
            "vendor_dlkm",
            "--hash_algorithm",
            "sha256",
            "--prop",
            "com.android.build.vendor_dlkm.os_version:16",
            "--algorithm",
            "SHA256_RSA4096",
            "--key",
            rsa4096KeyPath.toString())
        .inOrder();
  }

  @Test
  public void setUp_updateHashFootersFalse_skipsAllAvbtoolCalls() throws Exception {
    File otaToolsZip = new File("/path/to/otatools.zip");
    Path destDirPath = expectedZipExtractDir(Path.of(TMP_DIR), otaToolsZip);
    Path avbtoolPath = destDirPath.resolve("bin/avbtool");
    Path avbOpensslPath = destDirPath.resolve("bin/avb_openssl");
    Path miscInfoPath = Path.of("/path/to/misc_info.txt");

    stubFastbootReadyForSetUp();
    mockSpec(
        AndroidFlashGkiDecoratorSpec.newBuilder()
            .setGkiBootImage(TEST_BOOT_IMAGE_PATH)
            .setOtatoolsZip(otaToolsZip.getPath())
            .setMiscInfoTxt(miscInfoPath.toString())
            .setUpdateHashFooters(false)
            .setUpdateVbmetaImage(false)
            .build(),
        TEST_DEVICE_ID);
    when(mockLocalFileUtil.isFileExist(Path.of(TEST_BOOT_IMAGE_PATH))).thenReturn(true);
    when(mockLocalFileUtil.isFileExist(avbtoolPath)).thenReturn(true);
    when(mockLocalFileUtil.isFileExist(avbOpensslPath)).thenReturn(true);
    stubMiscInfoFile(
        miscInfoPath,
        ImmutableList.of(
            "boot_size=67108864",
            "avb_boot_add_hash_footer_args=--prop com.android.build.boot.os_version:16"));

    decorator.run(mockTestInfo);

    verify(mockLocalFileUtil, never()).readLineListFromFile(miscInfoPath.toString());
    verify(mockLocalFileUtil, never()).unzipFile(any(Path.class), any(Path.class));
    verify(mockLocalFileUtil, never()).unzipFile(anyString(), anyString(), anyString());
    verify(mockCommandExecutor, never()).exec(any(Command.class));
    verify(mockFastboot)
        .runWithRetry(
            eq(TEST_DEVICE_ID),
            eq(new String[] {"flash", "boot", TEST_BOOT_IMAGE_PATH}),
            any(Duration.class),
            eq(false));
  }

  @Test
  public void setUp_defaultUpdateHashFooters_noMiscInfoOrDeviceImage_skipsAvbtool()
      throws Exception {
    File otaToolsZip = new File("/path/to/otatools.zip");

    stubFastbootReadyForSetUp();
    mockSpec(
        AndroidFlashGkiDecoratorSpec.newBuilder()
            .setGkiBootImage(TEST_BOOT_IMAGE_PATH)
            .setOtatoolsZip(otaToolsZip.getPath())
            .setUpdateVbmetaImage(false)
            .build(),
        TEST_DEVICE_ID);
    when(mockLocalFileUtil.isFileExist(Path.of(TEST_BOOT_IMAGE_PATH))).thenReturn(true);

    decorator.run(mockTestInfo);

    verify(mockApi)
        .log(
            "Will not add hash footer since neither %s nor device image is found", "misc_info.txt");
    verify(mockLocalFileUtil, never()).unzipFile(any(Path.class), any(Path.class));
    verify(mockCommandExecutor, never()).exec(any(Command.class));
  }

  @Test
  public void setUp_defaultUpdateHashFooters_noOtatoolsZip_skipsAvbtool() throws Exception {
    stubFastbootReadyForSetUp();
    mockSpec(
        AndroidFlashGkiDecoratorSpec.newBuilder()
            .setGkiBootImage(TEST_BOOT_IMAGE_PATH)
            .setMiscInfoTxt("/path/to/misc_info.txt")
            .build(),
        TEST_DEVICE_ID);
    when(mockLocalFileUtil.isFileExist(Path.of(TEST_BOOT_IMAGE_PATH))).thenReturn(true);

    decorator.run(mockTestInfo);

    verify(mockCommandExecutor, never()).exec(any(Command.class));
  }

  @Test
  public void setUp_validateKernelVersionFails_skipsAddHashFooters() throws Exception {
    AndroidFlashGkiDecorator invalidDecorator =
        new AndroidFlashGkiDecorator(
            mockDriver,
            mockTestInfo,
            mockCommandExecutor,
            mockLocalFileUtil,
            mockAndroidFileUtil,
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
            return null;
          }
        };

    File otaToolsZip = new File("/path/to/otatools.zip");
    Path destDirPath = expectedZipExtractDir(Path.of(TMP_DIR), otaToolsZip);
    Path avbtoolPath = destDirPath.resolve("bin/avbtool");
    Path avbOpensslPath = destDirPath.resolve("bin/avb_openssl");
    Path miscInfoPath = Path.of("/path/to/misc_info.txt");
    when(mockDevice.getDeviceId()).thenReturn(TEST_DEVICE_ID);
    AndroidFlashGkiDecoratorSpec spec =
        AndroidFlashGkiDecoratorSpec.newBuilder()
            .setGkiBootImage(TEST_BOOT_IMAGE_PATH)
            .setGkiInfoTxt("path/to/gki-info.txt")
            .setOtatoolsZip(otaToolsZip.getPath())
            .setMiscInfoTxt(miscInfoPath.toString())
            .setUpdateVbmetaImage(false)
            .build();
    when(mockJobInfo.combinedSpec(invalidDecorator, TEST_DEVICE_ID)).thenReturn(spec);
    when(mockLocalFileUtil.isFileExist(Path.of(TEST_BOOT_IMAGE_PATH))).thenReturn(true);
    when(mockLocalFileUtil.isFileExist("path/to/gki-info.txt")).thenReturn(true);
    when(mockLocalFileUtil.isFileExist(avbtoolPath)).thenReturn(true);
    when(mockLocalFileUtil.isFileExist(avbOpensslPath)).thenReturn(true);
    stubMiscInfoFile(
        miscInfoPath,
        ImmutableList.of(
            "boot_size=67108864",
            "avb_boot_add_hash_footer_args=--prop com.android.build.boot.os_version:16"));

    MobileHarnessException exception =
        assertThrows(MobileHarnessException.class, () -> invalidDecorator.run(mockTestInfo));

    assertThat(exception.getErrorId())
        .isEqualTo(AndroidErrorId.ANDROID_FLASH_GKI_DECORATOR_GET_KERNEL_VERSION_ERROR);
    verify(mockLocalFileUtil, never()).readLineListFromFile(miscInfoPath.toString());
    verify(mockLocalFileUtil, never()).unzipFile(any(Path.class), any(Path.class));
    verify(mockLocalFileUtil, never()).unzipFile(anyString(), anyString(), anyString());
    verify(mockCommandExecutor, never()).exec(any(Command.class));
  }

  @Test
  public void parseAvbInfoImage_hashDescriptorPropsRollbackAndAlgorithm() {
    String stdout =
        """
        Footer version:          1.0
        Image size:              67108864 bytes
        Original image size:     33554432 bytes
        Algorithm:               SHA256_RSA2048
        Rollback Index:          1700000000
        Descriptors:
            Hash descriptor:
              Image Size:            33554432 bytes
              Hash Algorithm:        sha256
              Partition Name:        boot
            Prop: com.android.build.boot.os_version -> '16'
            Prop: com.android.build.boot.security_patch -> '2026-01-05'
        """;

    AndroidFlashGkiDecorator.AvbImageInfo info = decorator.parseAvbInfoImage(stdout);

    assertThat(info.footerSubCmd).isEqualTo("add_hash_footer");
    assertThat(info.partitionSize).isEqualTo("67108864");
    assertThat(info.algorithm).isEqualTo("SHA256_RSA2048");
    assertThat(info.keyPath).isNull();
    assertThat(info.footerArgs)
        .containsExactly(
            "--hash_algorithm",
            "sha256",
            "--prop",
            "com.android.build.boot.os_version:16",
            "--prop",
            "com.android.build.boot.security_patch:2026-01-05",
            "--rollback_index",
            "1700000000")
        .inOrder();
  }

  @Test
  public void parseAvbInfoImage_noneAlgorithmZeroRollbackAndIgnoredCapitalImageSize() {
    String stdout =
        """
        Image size:              33554432 bytes
        Algorithm:               NONE
        Rollback Index:          0
        Descriptors:
            Hash descriptor:
              Image Size:            16777216 bytes
            Prop: com.android.build.vendor_boot.os_version -> '16'
        """
            .replace("\n", "\r\n");

    AndroidFlashGkiDecorator.AvbImageInfo info = decorator.parseAvbInfoImage(stdout);

    assertThat(info.footerSubCmd).isEqualTo("add_hash_footer");
    assertThat(info.partitionSize).isEqualTo("33554432");
    assertThat(info.algorithm).isNull();
    assertThat(info.footerArgs)
        .containsExactly("--prop", "com.android.build.vendor_boot.os_version:16")
        .inOrder();
  }

  @Test
  public void parseAvbInfoImage_hashtreeDescriptorHashAlgorithmAndQuotedProps() {
    String stdout =
        """
        Image size:              16777216 bytes
        Algorithm:               SHA256_RSA4096
        Rollback Index:          0
        Descriptors:
            Hashtree descriptor:
              Image Size:            8388608 bytes
              Hash Algorithm:        sha256
            Prop: com.android.build.system_dlkm.fingerprint -> 'google/foo:16'
            Prop: empty_val -> ''
            Prop: -> 'no_key'
        """;

    AndroidFlashGkiDecorator.AvbImageInfo info = decorator.parseAvbInfoImage(stdout);

    assertThat(info.footerSubCmd).isEqualTo("add_hashtree_footer");
    assertThat(info.partitionSize).isEqualTo("16777216");
    assertThat(info.algorithm).isEqualTo("SHA256_RSA4096");
    assertThat(info.footerArgs)
        .containsExactly(
            "--hash_algorithm",
            "sha256",
            "--prop",
            "com.android.build.system_dlkm.fingerprint:google/foo:16")
        .inOrder();
  }

  @Test
  public void addHashFooters_fromDeviceImage_bootSystemDlkmAndVendorDlkm() throws Exception {
    File otaToolsZip = new File("/path/to/otatools.zip");
    Path otaDestDir = stubOtaToolsExtracted(otaToolsZip);
    Path rsa2048KeyPath = otaDestDir.resolve("external/avb/test/data/testkey_rsa2048.pem");
    Path rsa4096KeyPath = otaDestDir.resolve("external/avb/test/data/testkey_rsa4096.pem");

    File deviceImageZip = new File("/path/to/device_image.zip");
    Path deviceImageDestDir = expectedZipExtractDir(Path.of(TMP_DIR), deviceImageZip);
    Path deviceBootImg = deviceImageDestDir.resolve("boot.img");
    Path deviceSystemDlkmImg = deviceImageDestDir.resolve("system_dlkm.img");
    Path deviceVendorDlkmImg = deviceImageDestDir.resolve("vendor_dlkm.img");

    Path copiedBoot = stubTempImageCopy(Path.of(TMP_DIR), "boot");
    Path copiedSystemDlkm = stubTempImageCopy(Path.of(TMP_DIR), "system_dlkm");
    Path copiedVendorDlkm = stubTempImageCopy(Path.of(TMP_DIR), "vendor_dlkm");
    when(mockLocalFileUtil.isFileExist(rsa2048KeyPath)).thenReturn(true);
    when(mockLocalFileUtil.isFileExist(rsa4096KeyPath)).thenReturn(true);
    when(mockLocalFileUtil.isFileExist(Path.of("/gki/boot.img"))).thenReturn(true);
    when(mockLocalFileUtil.isFileExist(Path.of("/gki/system_dlkm.img"))).thenReturn(true);
    when(mockLocalFileUtil.isFileExist(Path.of("/gki/vendor_dlkm.img"))).thenReturn(true);
    when(mockLocalFileUtil.isFileExist(deviceBootImg)).thenReturn(false, true);
    when(mockLocalFileUtil.isFileExist(deviceSystemDlkmImg)).thenReturn(false, true);
    when(mockLocalFileUtil.isFileExist(deviceVendorDlkmImg)).thenReturn(false, true);

    ArgumentCaptor<Command> commandCaptor =
        captureAvbCommands(
            """
            Image size:              67108864 bytes
            Algorithm:               SHA256_RSA2048
            Rollback Index:          10
                Prop: com.android.build.boot.os_version -> '16'
            """,
            "",
            """
            Image size:              16777216 bytes
            Algorithm:               NONE
                Hashtree descriptor:
                  Hash Algorithm:        sha256
            """,
            "",
            """
            Image size:              16777216 bytes
            Algorithm:               SHA256_RSA4096
                Hashtree descriptor:
                  Hash Algorithm:        sha256
            """,
            "");

    AndroidFlashGkiDecorator.FlashImages updated =
        decorator.addHashFooters(
            mockTestInfo,
            defaultAvbContextBuilder().setDeviceImage(deviceImageZip).build(),
            AndroidFlashGkiDecorator.FlashImages.builder()
                .setGkiBootImage(new File("/gki/boot.img"))
                .setSystemDlkmImage(new File("/gki/system_dlkm.img"))
                .setVendorDlkmImage(new File("/gki/vendor_dlkm.img"))
                .build());

    assertThat(updated.gkiBootImage()).isEqualTo(copiedBoot.toFile());
    assertThat(updated.systemDlkmImage()).hasValue(copiedSystemDlkm.toFile());
    assertThat(updated.vendorDlkmImage()).hasValue(copiedVendorDlkm.toFile());
    verify(mockLocalFileUtil, never()).unzipFile(deviceImageZip.toPath(), deviceImageDestDir);
    verify(mockLocalFileUtil)
        .unzipFile(deviceImageZip.toString(), "boot.img", deviceImageDestDir.toString());
    verify(mockLocalFileUtil)
        .unzipFile(deviceImageZip.toString(), "system_dlkm.img", deviceImageDestDir.toString());
    verify(mockLocalFileUtil)
        .unzipFile(deviceImageZip.toString(), "vendor_dlkm.img", deviceImageDestDir.toString());
    List<Command> cmds = commandCaptor.getAllValues();
    assertThat(cmds).hasSize(6);
    assertThat(cmds.get(0).getArguments())
        .containsExactly("info_image", "--image", deviceBootImg.toString())
        .inOrder();
    assertThat(cmds.get(1).getArguments())
        .containsExactly(
            "add_hash_footer",
            "--image",
            copiedBoot.toString(),
            "--partition_size",
            "67108864",
            "--partition_name",
            "boot",
            "--prop",
            "com.android.build.boot.os_version:16",
            "--rollback_index",
            "10",
            "--algorithm",
            "SHA256_RSA2048",
            "--key",
            rsa2048KeyPath.toString())
        .inOrder();
    assertThat(cmds.get(2).getArguments())
        .containsExactly("info_image", "--image", deviceSystemDlkmImg.toString())
        .inOrder();
    assertThat(cmds.get(3).getArguments())
        .containsExactly(
            "add_hashtree_footer",
            "--do_not_generate_fec",
            "--image",
            copiedSystemDlkm.toString(),
            "--partition_name",
            "system_dlkm",
            "--hash_algorithm",
            "sha256")
        .inOrder();
    assertThat(cmds.get(4).getArguments())
        .containsExactly("info_image", "--image", deviceVendorDlkmImg.toString())
        .inOrder();
    assertThat(cmds.get(5).getArguments())
        .containsExactly(
            "add_hashtree_footer",
            "--do_not_generate_fec",
            "--image",
            copiedVendorDlkm.toString(),
            "--partition_name",
            "vendor_dlkm",
            "--hash_algorithm",
            "sha256",
            "--algorithm",
            "SHA256_RSA4096",
            "--key",
            rsa4096KeyPath.toString())
        .inOrder();
  }

  @Test
  public void addAvbFooterToImage_fromDeviceImage_unsignedInfoImageFailureSkipsCleanly()
      throws Exception {
    File deviceImageDir = new File("/path/to/device_images");
    File inputBootImage = new File("/gki/boot.img");
    when(mockLocalFileUtil.isDirExist(deviceImageDir.getPath())).thenReturn(true);
    when(mockLocalFileUtil.isFileExist(deviceImageDir.toPath().resolve("boot.img")))
        .thenReturn(true);

    CommandResult failedResult = Mockito.mock(CommandResult.class);
    when(failedResult.stdout()).thenReturn("");
    when(failedResult.stderr()).thenReturn("Given image does not look like a vbmeta image.\n");
    CommandFailureException mockFailure = Mockito.mock(CommandFailureException.class);
    when(mockFailure.result()).thenReturn(failedResult);
    when(mockCommandExecutor.exec(any(Command.class))).thenThrow(mockFailure);

    File result =
        decorator.addAvbFooterToImage(
            mockTestInfo,
            defaultAvbContextBuilder().setDeviceImage(deviceImageDir).build(),
            "boot",
            inputBootImage,
            /* fallbackPartitionSize= */ 0L);

    assertThat(result).isSameInstanceAs(inputBootImage);
    verify(mockCommandExecutor).exec(any(Command.class));
    verify(mockLocalFileUtil, never()).createTempFile(any(Path.class), any(), any());
  }

  @Test
  public void addAvbFooterToImage_missingAvbtoolThrowsAndFallbackSizeSigns() throws Exception {
    AndroidFlashGkiDecorator.AvbContext missingAvbtoolContext =
        defaultAvbContextBuilder().setAvbtool(null).build();

    MobileHarnessException exception =
        assertThrows(
            MobileHarnessException.class,
            () ->
                decorator.addAvbFooterToImage(
                    mockTestInfo,
                    missingAvbtoolContext,
                    "boot",
                    new File("/gki/boot.img"),
                    /* fallbackPartitionSize= */ 0L));
    assertThat(exception.getErrorId())
        .isEqualTo(AndroidErrorId.ANDROID_FLASH_GKI_DECORATOR_FILE_NOT_FOUND);

    Path copiedVendorBoot = stubTempImageCopy(Path.of(TMP_DIR), "vendor_boot");
    when(mockLocalFileUtil.isFileExist(Path.of("/gki/vendor_boot.img"))).thenReturn(true);
    ArgumentCaptor<Command> commandCaptor = captureAvbCommands();

    File result =
        decorator.addAvbFooterToImage(
            mockTestInfo,
            defaultAvbContextBuilder().build(),
            "vendor_boot",
            new File("/gki/vendor_boot.img"),
            /* fallbackPartitionSize= */ 67108864L);

    assertThat(result).isEqualTo(copiedVendorBoot.toFile());
    assertThat(commandCaptor.getValue().getArguments())
        .containsExactly(
            "add_hash_footer",
            "--image",
            copiedVendorBoot.toString(),
            "--partition_size",
            "67108864",
            "--partition_name",
            "vendor_boot")
        .inOrder();
  }

  @Test
  public void explicitBootKeyAndAlgorithm_overridesMiscInfoAndFallsBackByAlgorithm()
      throws Exception {
    File otaToolsZip = new File("/path/to/otatools.zip");
    Path otaDestDir = stubOtaToolsExtracted(otaToolsZip);
    Path explicitKeyPath = otaDestDir.resolve("explicit/boot_key.pem");
    Path rsa8192DefaultKey = otaDestDir.resolve("external/avb/test/data/testkey_rsa8192.pem");
    Path miscInfoPath = Path.of("/path/to/misc_info.txt");
    Path copiedBoot = stubTempImageCopy(Path.of(TMP_DIR), "boot");
    when(mockLocalFileUtil.isFileExist(explicitKeyPath)).thenReturn(true);
    when(mockLocalFileUtil.isFileExist(rsa8192DefaultKey)).thenReturn(true);
    when(mockLocalFileUtil.isFileExist(Path.of("/images/boot.img"))).thenReturn(true);
    stubMiscInfoFile(
        miscInfoPath,
        ImmutableList.of(
            "boot_size=67108864",
            "avb_boot_add_hash_footer_args=--prop com.android.build.boot.os_version:16",
            "avb_boot_algorithm=SHA256_RSA2048",
            "avb_boot_key_path=misc_boot.pem"));

    AndroidFlashGkiDecorator.AvbContext avbContext =
        decorator.createAvbContext(
            AndroidFlashGkiDecoratorSpec.newBuilder()
                .setGkiBootImage("/images/boot.img")
                .setOtatoolsZip(otaToolsZip.getPath())
                .setMiscInfoTxt(miscInfoPath.toString())
                .setBootImageKeyPath("explicit/boot_key.pem")
                .setBootImageAlgorithm("SHA256_RSA4096")
                .build());
    avbContext.avbtool = otaDestDir.resolve("bin/avbtool").toFile();
    ArgumentCaptor<Command> commandCaptor = captureAvbCommands();

    File updatedBoot =
        decorator.addAvbFooterToImage(
            mockTestInfo, avbContext, "boot", new File("/images/boot.img"), 0L);

    assertThat(updatedBoot).isEqualTo(copiedBoot.toFile());

    assertThat(commandCaptor.getValue().getArguments())
        .containsExactly(
            "add_hash_footer",
            "--image",
            copiedBoot.toString(),
            "--partition_size",
            "67108864",
            "--partition_name",
            "boot",
            "--prop",
            "com.android.build.boot.os_version:16",
            "--algorithm",
            "SHA256_RSA4096",
            "--key",
            explicitKeyPath.toString())
        .inOrder();

    AndroidFlashGkiDecorator.AvbImageInfo sameAlgoInfo =
        new AndroidFlashGkiDecorator.AvbImageInfo();
    sameAlgoInfo.algorithm = "SHA256_RSA4096";
    AndroidFlashGkiDecorator.AvbImageInfo diffAlgoInfo =
        new AndroidFlashGkiDecorator.AvbImageInfo();
    diffAlgoInfo.algorithm = "SHA256_RSA8192";
    assertThat(decorator.resolveAvbKeyPath(mockTestInfo, avbContext, "dtbo", sameAlgoInfo))
        .isEqualTo(explicitKeyPath.toString());
    assertThat(decorator.resolveAvbKeyPath(mockTestInfo, avbContext, "system_dlkm", diffAlgoInfo))
        .isEqualTo(rsa8192DefaultKey.toString());
  }

  @Test
  public void createAvbContext_customImageKeyFile_resolvesKeysSeparatelyFromOtatoolsZip()
      throws Exception {
    File otaToolsZip = new File("/path/to/otatools.zip");
    File customKeysZip = new File("/path/to/custom_keys.zip");
    Path keysDestDir = expectedZipExtractDir(Path.of(TMP_DIR), customKeysZip);
    Path customKeyPath = keysDestDir.resolve("external/avb/test/data/testkey_rsa2048.pem");
    when(mockLocalFileUtil.isFileExist(customKeyPath)).thenReturn(true);

    AndroidFlashGkiDecorator.AvbContext avbContext =
        decorator.createAvbContext(
            AndroidFlashGkiDecoratorSpec.newBuilder()
                .setOtatoolsZip(otaToolsZip.getPath())
                .setImageKeyFile(customKeysZip.getPath())
                .build());
    AndroidFlashGkiDecorator.AvbImageInfo avbInfo = new AndroidFlashGkiDecorator.AvbImageInfo();
    avbInfo.algorithm = "SHA256_RSA2048";

    assertThat(decorator.resolveAvbKeyPath(mockTestInfo, avbContext, "boot", avbInfo))
        .isEqualTo(customKeyPath.toString());
    verify(mockLocalFileUtil).unzipFile(customKeysZip.toPath(), keysDestDir);
    verify(mockLocalFileUtil, never()).unzipFile(eq(otaToolsZip.toPath()), any(Path.class));
  }

  @Test
  public void resolveAvbKeyPath_defaultKeysForRsaAndMldsaAlgorithms() throws Exception {
    File otaToolsZip = new File("/path/to/otatools.zip");
    Path otaDestDir = expectedZipExtractDir(Path.of(TMP_DIR), otaToolsZip);
    AndroidFlashGkiDecorator.AvbContext avbContext = defaultAvbContextBuilder().build();
    ImmutableMap<String, String> algoToKey =
        ImmutableMap.of(
            "SHA256_RSA2048", "external/avb/test/data/testkey_rsa2048.pem",
            "SHA256_RSA4096", "external/avb/test/data/testkey_rsa4096.pem",
            "SHA256_RSA8192", "external/avb/test/data/testkey_rsa8192.pem",
            "SHA256_MLDSA65", "external/avb/test/data/testkey_mldsa65.pem",
            "SHA512_MLDSA87", "external/avb/test/data/testkey_mldsa87.pem");

    for (Map.Entry<String, String> entry : algoToKey.entrySet()) {
      Path expectedKey = otaDestDir.resolve(entry.getValue());
      when(mockLocalFileUtil.isFileExist(expectedKey)).thenReturn(true);
      AndroidFlashGkiDecorator.AvbImageInfo avbInfo = new AndroidFlashGkiDecorator.AvbImageInfo();
      avbInfo.algorithm = entry.getKey();
      assertThat(decorator.resolveAvbKeyPath(mockTestInfo, avbContext, "boot", avbInfo))
          .isEqualTo(expectedKey.toString());
    }
  }

  @Test
  public void addAvbFooterToImage_missingSigningKey_logsWarningAndSignsUnsigned() throws Exception {
    File otaToolsZip = new File("/path/to/otatools.zip");
    Path destDirPath = stubOtaToolsExtracted(otaToolsZip);
    Path miscInfoPath = Path.of("/path/to/misc_info.txt");
    Path copiedBoot = stubTempImageCopy(Path.of(TMP_DIR), "boot");

    when(mockLocalFileUtil.isFileExist(Path.of("/images/boot.img"))).thenReturn(true);
    stubListFilesWithCandidates(
        destDirPath.toString(), ImmutableList.of(destDirPath.resolve("bin/avbtool").toFile()));
    stubMiscInfoFile(
        miscInfoPath,
        ImmutableList.of(
            "boot_size=67108864",
            "avb_boot_add_hash_footer_args=--prop com.android.build.boot.os_version:16",
            "avb_boot_algorithm=SHA256_RSA2048",
            "avb_boot_key_path=non/existent/key.pem"));
    ArgumentCaptor<Command> commandCaptor = captureAvbCommands();

    File result =
        decorator.addAvbFooterToImage(
            mockTestInfo,
            defaultAvbContextBuilder().setMiscInfoFile(miscInfoPath.toFile()).build(),
            "boot",
            new File("/images/boot.img"),
            /* fallbackPartitionSize= */ 0L);

    assertThat(result).isEqualTo(copiedBoot.toFile());
    verify(mockLog).atWarning();
    assertThat(commandCaptor.getValue().getArguments())
        .containsExactly(
            "add_hash_footer",
            "--image",
            copiedBoot.toString(),
            "--partition_size",
            "67108864",
            "--partition_name",
            "boot",
            "--prop",
            "com.android.build.boot.os_version:16")
        .inOrder();
  }

  @Test
  public void addAvbFooterToImage_missingPartitionSizeForHashFooter_skipsCleanly()
      throws Exception {
    Path miscInfoPath = Path.of("/path/to/misc_info.txt");
    File inputBootImage = new File("/images/boot.img");
    stubMiscInfoFile(
        miscInfoPath,
        ImmutableList.of(
            "avb_boot_add_hash_footer_args=--prop com.android.build.boot.os_version:16"));

    File result =
        decorator.addAvbFooterToImage(
            mockTestInfo,
            defaultAvbContextBuilder().setMiscInfoFile(miscInfoPath.toFile()).build(),
            "boot",
            inputBootImage,
            /* fallbackPartitionSize= */ 0L);

    assertThat(result).isSameInstanceAs(inputBootImage);
    verify(mockCommandExecutor, never()).exec(any(Command.class));
    verify(mockLocalFileUtil, never()).createTempFile(any(Path.class), any(), any());
  }

  @Test
  public void addAvbFooterToImage_readOnlyCacheSource_copiesToWritableTempAndLeavesOriginalIntact()
      throws Exception {
    Path tmpDir = tempFolder.newFolder("avb_tmp").toPath();
    when(mockTestInfo.getTmpFileDir()).thenReturn(tmpDir.toString());

    Path cacheDir = tempFolder.newFolder("read_only_cache").toPath();
    Path cachedBoot = Files.writeString(cacheDir.resolve("boot.img"), "original-cache-bytes");
    Files.setPosixFilePermissions(cachedBoot, PosixFilePermissions.fromString("r--r--r--"));
    Path symlinkBoot = Files.createSymbolicLink(cacheDir.resolve("boot_link.img"), cachedBoot);

    Path avbtoolPath = Files.writeString(tempFolder.newFile("avbtool").toPath(), "avbtool");
    Path miscInfoPath =
        Files.writeString(
            tempFolder.newFile("misc_info.txt").toPath(),
            "boot_size=67108864\navb_boot_add_hash_footer_args=--prop os:16\n");

    ArgumentCaptor<Command> commandCaptor = ArgumentCaptor.forClass(Command.class);
    when(mockCommandExecutor.exec(commandCaptor.capture()))
        .thenAnswer(invocation -> {
          Command cmd = invocation.getArgument(0);
          int imageIdx = cmd.getArguments().indexOf("--image");
          Path targetImage = Path.of(cmd.getArguments().get(imageIdx + 1));
          assertThat(Files.isWritable(targetImage)).isTrue();
          Files.writeString(targetImage, "signed-copy-bytes");
          return mockCommandResult("");
        });

    AndroidFlashGkiDecorator realDecorator = createDecoratorWithRealLocalFileUtil();
    AndroidFlashGkiDecorator.AvbContext avbContext =
        AndroidFlashGkiDecorator.AvbContext.builder()
            .setOtaToolsZip(new File("/path/to/otatools.zip"))
            .setAvbtool(avbtoolPath.toFile())
            .setMiscInfoFile(miscInfoPath.toFile())
            .build();

    assertSignedTempCopyLeavesSourceIntact(
        realDecorator, avbContext, tmpDir, symlinkBoot, cachedBoot, "original-cache-bytes");

    // A 0444 hard-linked source outside tmpDir is also copied to a writable temp file without
    // mutating the source inode.
    Path hardLinkTarget =
        Files.writeString(cacheDir.resolve("hardlink_target.img"), "hardlink-cache-bytes");
    Files.setPosixFilePermissions(hardLinkTarget, PosixFilePermissions.fromString("r--r--r--"));
    Path hardLinkBoot = Files.createLink(cacheDir.resolve("boot_hardlink.img"), hardLinkTarget);
    assertSignedTempCopyLeavesSourceIntact(
        realDecorator, avbContext, tmpDir, hardLinkBoot, hardLinkTarget, "hardlink-cache-bytes");

    // A read-only image accessed through an escaping intermediate symlink dir inside tmpDir is
    // copied rather than modified in place.
    Path escapingDirLink = Files.createSymbolicLink(tmpDir.resolve("escape_dir"), cacheDir);
    assertSignedTempCopyLeavesSourceIntact(
        realDecorator,
        avbContext,
        tmpDir,
        escapingDirLink.resolve("boot.img"),
        cachedBoot,
        "original-cache-bytes");

    // An image already inside tmpDir (not a symlink) is signed in-place without extra copying.
    Path tmpImage = Files.writeString(tmpDir.resolve("in_tmp_boot.img"), "in-tmp-bytes");
    Files.setPosixFilePermissions(tmpImage, PosixFilePermissions.fromString("r--r--r--"));
    File signedInPlace =
        realDecorator.addAvbFooterToImage(
            mockTestInfo, avbContext, "boot", tmpImage.toFile(), /* fallbackPartitionSize= */ 0L);
    assertThat(signedInPlace).isEqualTo(tmpImage.toFile());
    assertThat(Files.readString(tmpImage)).isEqualTo("signed-copy-bytes");
  }

  @SuppressWarnings("deprecation") // Tests validation of deprecated legacy spec fields.
  @Test
  public void setUp_deprecatedLegacySpecFields_throwsInvalidSpecError() throws Exception {
    when(mockDevice.getDeviceId()).thenReturn(TEST_DEVICE_ID);
    ImmutableList<AndroidFlashGkiDecoratorSpec> invalidSpecs =
        ImmutableList.of(
            getDefaultTestSpecBuilder()
                .setAddHashFooter(true)
                .setUpdateHashFooters(false)
                .setMiscInfoTxt("/path/to/misc_info.txt")
                .build(),
            getDefaultTestSpecBuilder().setAddHashFooter(true).build(),
            getDefaultTestSpecBuilder().setSecurityPatchLevel("2026-01-05").build());

    for (AndroidFlashGkiDecoratorSpec invalidSpec : invalidSpecs) {
      mockSpec(invalidSpec, TEST_DEVICE_ID);
      MobileHarnessException exception =
          assertThrows(MobileHarnessException.class, () -> decorator.run(mockTestInfo));
      assertThat(exception.getErrorId())
          .isEqualTo(AndroidErrorId.ANDROID_FLASH_GKI_DECORATOR_INVALID_SPEC_ERROR);
    }
  }

  @SuppressWarnings("deprecation") // Tests validation of deprecated legacy spec fields.
  @Test
  public void setUp_deprecatedEmptySecurityPatchLevel_allowed() throws Exception {
    stubFastbootReadyForSetUp();
    mockSpec(
        AndroidFlashGkiDecoratorSpec.newBuilder()
            .setGkiBootImage(TEST_BOOT_IMAGE_PATH)
            .setSecurityPatchLevel("")
            .setUpdateHashFooters(false)
            .build(),
        TEST_DEVICE_ID);
    when(mockLocalFileUtil.isFileExist(Path.of(TEST_BOOT_IMAGE_PATH))).thenReturn(true);

    decorator.run(mockTestInfo);

    verify(mockFastboot)
        .runWithRetry(
            eq(TEST_DEVICE_ID),
            eq(new String[] {"flash", "boot", TEST_BOOT_IMAGE_PATH}),
            any(Duration.class),
            eq(false));
  }

  @Test
  public void resolveAvbKeyPath_missingExplicitBootImageKeyPath_throwsFileNotFound()
      throws Exception {
    File keysDir = tempFolder.newFolder("explicit_keys_dir");
    AndroidFlashGkiDecorator realDecorator = createDecoratorWithRealLocalFileUtil();
    AndroidFlashGkiDecorator.AvbImageInfo avbInfo = new AndroidFlashGkiDecorator.AvbImageInfo();
    avbInfo.algorithm = "SHA256_RSA4096";

    AndroidFlashGkiDecorator.AvbContext missingKeyContext =
        AndroidFlashGkiDecorator.AvbContext.builder()
            .setImageKeyFile(keysDir)
            .setBootImgKeyPath("missing/boot_key.pem")
            .build();
    MobileHarnessException missingException =
        assertThrows(
            MobileHarnessException.class,
            () ->
                realDecorator.resolveAvbKeyPath(mockTestInfo, missingKeyContext, "boot", avbInfo));
    assertThat(missingException.getErrorId())
        .isEqualTo(AndroidErrorId.ANDROID_FLASH_GKI_DECORATOR_FILE_NOT_FOUND);

    AndroidFlashGkiDecorator.AvbContext nullImageKeyContext =
        AndroidFlashGkiDecorator.AvbContext.builder()
            .setBootImgKeyPath("missing/boot_key.pem")
            .build();
    MobileHarnessException nullFileException =
        assertThrows(
            MobileHarnessException.class,
            () ->
                realDecorator.resolveAvbKeyPath(
                    mockTestInfo, nullImageKeyContext, "boot", avbInfo));
    assertThat(nullFileException.getErrorId())
        .isEqualTo(AndroidErrorId.ANDROID_FLASH_GKI_DECORATOR_FILE_NOT_FOUND);
  }

  @Test
  public void resolveAvbKeyPath_bootAbsent_lazilyLoadsBootAlgorithmForOtherPartition()
      throws Exception {
    File keysDir = new File("/path/to/keys_dir");
    Path bootOverrideKey = keysDir.toPath().resolve("override/boot_key.pem");
    Path miscInfoPath = Path.of("/path/to/misc_info.txt");
    when(mockLocalFileUtil.isDirExist(keysDir.getPath())).thenReturn(true);
    when(mockLocalFileUtil.isFileExist(bootOverrideKey)).thenReturn(true);
    stubMiscInfoFile(miscInfoPath, ImmutableList.of("avb_boot_algorithm=SHA256_RSA2048"));

    AndroidFlashGkiDecorator.AvbContext avbContext =
        AndroidFlashGkiDecorator.AvbContext.builder()
            .setImageKeyFile(keysDir)
            .setMiscInfoFile(miscInfoPath.toFile())
            .setBootImgKeyPath("override/boot_key.pem")
            .build();
    AndroidFlashGkiDecorator.AvbImageInfo dtboInfo = new AndroidFlashGkiDecorator.AvbImageInfo();
    dtboInfo.algorithm = "SHA256_RSA2048";

    String resolved = decorator.resolveAvbKeyPath(mockTestInfo, avbContext, "dtbo", dtboInfo);

    assertThat(resolved).isEqualTo(bootOverrideKey.toString());
    assertThat(avbContext.bootImgAlgorithm).isEqualTo("SHA256_RSA2048");
  }

  @Test
  public void addAvbFooterToImage_missingEntryInDeviceImageZip_logsWarningAndSkipsCleanly()
      throws Exception {
    File deviceImageZip = new File("/path/to/device_image.zip");
    Path deviceImageDestDir = expectedZipExtractDir(Path.of(TMP_DIR), deviceImageZip);
    File inputBootImage = new File("/gki/boot.img");
    when(mockLocalFileUtil.unzipFile(
            deviceImageZip.toString(), "boot.img", deviceImageDestDir.toString()))
        .thenThrow(
            new MobileHarnessException(
                BasicErrorId.LOCAL_FILE_UNZIP_FILENAME_NOT_MATCHED, "filename not matched"));

    File result =
        decorator.addAvbFooterToImage(
            mockTestInfo,
            defaultAvbContextBuilder().setDeviceImage(deviceImageZip).build(),
            "boot",
            inputBootImage,
            /* fallbackPartitionSize= */ 0L);

    assertThat(result).isSameInstanceAs(inputBootImage);
    verify(mockApi)
        .log(eq("Could not find %s in device build image: %s"), eq("boot.img"), anyString());
    verify(mockCommandExecutor, never()).exec(any(Command.class));
  }

  @Test
  public void addAvbFooterToImage_nonDirectoryNonZipDeviceImage_logsWarningAndSkipsCleanly()
      throws Exception {
    File regularDeviceImage = new File("/path/to/single_boot.img");
    File inputBootImage = new File("/gki/boot.img");
    when(mockLocalFileUtil.isFileExist(regularDeviceImage.toPath())).thenReturn(true);

    File result =
        decorator.addAvbFooterToImage(
            mockTestInfo,
            defaultAvbContextBuilder().setDeviceImage(regularDeviceImage).build(),
            "boot",
            inputBootImage,
            /* fallbackPartitionSize= */ 0L);

    assertThat(result).isSameInstanceAs(inputBootImage);
    verify(mockApi)
        .log(
            "Device build image %s is not a .zip archive or directory; skipping %s lookup.",
            regularDeviceImage.getPath(), "boot.img");
    verify(mockCommandExecutor, never()).exec(any(Command.class));
    verify(mockLocalFileUtil, never()).createTempFile(any(Path.class), any(), any());
  }

  @Test
  public void addAvbFooterToImage_corruptDeviceImageZip_throwsUnzipError() throws Exception {
    File deviceImageZip = new File("/path/to/device_image.zip");
    Path deviceImageDestDir = expectedZipExtractDir(Path.of(TMP_DIR), deviceImageZip);
    when(mockLocalFileUtil.unzipFile(
            deviceImageZip.toString(), "boot.img", deviceImageDestDir.toString()))
        .thenThrow(
            new MobileHarnessException(
                BasicErrorId.LOCAL_FILE_UNZIP_PARTICULAR_FILES_ERROR, "corrupt zip"));

    AndroidFlashGkiDecorator.AvbContext avbContext =
        defaultAvbContextBuilder().setDeviceImage(deviceImageZip).build();
    File bootImage = new File("/gki/boot.img");

    MobileHarnessException exception =
        assertThrows(
            MobileHarnessException.class,
            () ->
                decorator.addAvbFooterToImage(
                    mockTestInfo, avbContext, "boot", bootImage, /* fallbackPartitionSize= */ 0L));

    assertThat(exception.getErrorId())
        .isEqualTo(BasicErrorId.LOCAL_FILE_UNZIP_PARTICULAR_FILES_ERROR);
    verify(mockCommandExecutor, never()).exec(any(Command.class));
  }

  @Test
  public void
      addAvbFooterToImage_missingNonSymlinkSource_throwsFileNotFoundWithoutCreatingTempFile()
          throws Exception {
    Path tmpDir = tempFolder.newFolder("missing_src_tmp").toPath();
    when(mockTestInfo.getTmpFileDir()).thenReturn(tmpDir.toString());

    Path missingBoot = tempFolder.getRoot().toPath().resolve("nonexistent_boot.img");
    Path avbtoolPath = Files.writeString(tempFolder.newFile("avbtool_missing_src").toPath(), "avb");
    Path miscInfoPath =
        Files.writeString(
            tempFolder.newFile("misc_info_missing_src.txt").toPath(),
            "boot_size=67108864\navb_boot_add_hash_footer_args=--prop os:16\n");

    AndroidFlashGkiDecorator realDecorator = createDecoratorWithRealLocalFileUtil();
    AndroidFlashGkiDecorator.AvbContext avbContext =
        AndroidFlashGkiDecorator.AvbContext.builder()
            .setOtaToolsZip(new File("/path/to/otatools.zip"))
            .setAvbtool(avbtoolPath.toFile())
            .setMiscInfoFile(miscInfoPath.toFile())
            .build();

    MobileHarnessException exception =
        assertThrows(
            MobileHarnessException.class,
            () ->
                realDecorator.addAvbFooterToImage(
                    mockTestInfo,
                    avbContext,
                    "boot",
                    missingBoot.toFile(),
                    /* fallbackPartitionSize= */ 0L));

    assertThat(exception.getErrorId())
        .isEqualTo(AndroidErrorId.ANDROID_FLASH_GKI_DECORATOR_FILE_NOT_FOUND);
    try (Stream<Path> tmpEntries = Files.list(tmpDir)) {
      assertThat(tmpEntries.toList()).isEmpty();
    }
    verify(mockCommandExecutor, never()).exec(any(Command.class));
  }

  @Test
  public void addAvbFooterToImage_escapingSymlinkInDeviceImageExtractDir_throwsFileNotFound()
      throws Exception {
    Path tmpRoot = tempFolder.newFolder("device_img_tmp").toPath();
    when(mockTestInfo.getTmpFileDir()).thenReturn(tmpRoot.toString());

    File deviceImageZip = new File("/path/to/device_image.zip");
    Path deviceImageDestDir = expectedZipExtractDir(tmpRoot, deviceImageZip);
    Files.createDirectories(deviceImageDestDir);
    Path outsideSecret = Files.writeString(tempFolder.newFile("secret_boot.img").toPath(), "bad");
    Files.createSymbolicLink(deviceImageDestDir.resolve("boot.img"), outsideSecret);
    Path avbtoolPath = Files.writeString(tempFolder.newFile("avbtool_symlink").toPath(), "avbtool");

    AndroidFlashGkiDecorator realDecorator = createDecoratorWithRealLocalFileUtil();
    AndroidFlashGkiDecorator.AvbContext avbContext =
        AndroidFlashGkiDecorator.AvbContext.builder()
            .setOtaToolsZip(new File("/path/to/otatools.zip"))
            .setAvbtool(avbtoolPath.toFile())
            .setDeviceImage(deviceImageZip)
            .build();

    MobileHarnessException exception =
        assertThrows(
            MobileHarnessException.class,
            () ->
                realDecorator.addAvbFooterToImage(
                    mockTestInfo,
                    avbContext,
                    "boot",
                    new File("/gki/boot.img"),
                    /* fallbackPartitionSize= */ 0L));

    assertThat(exception.getErrorId())
        .isEqualTo(AndroidErrorId.ANDROID_FLASH_GKI_DECORATOR_FILE_NOT_FOUND);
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
            .setUpdateVbmetaImage(false)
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

  @Test
  public void getRequestedFile_plainFilePathTraversal_throwsFileNotFound() throws Exception {
    File plainKey = new File("/path/to/key.pem");
    when(mockLocalFileUtil.isDirExist(plainKey.getPath())).thenReturn(false);

    for (String badPath :
        ImmutableList.of(
            "../../secret.pem",
            "../escape.img",
            "/abs/path.img",
            "\\abs\\path.img",
            "sub/../../escape.img",
            "",
            ".")) {
      assertGetRequestedFileNotFound(decorator, badPath, plainKey);
    }

    verify(mockLocalFileUtil, never()).isFileExist(plainKey.toPath());
  }

  @Test
  public void pullVbmetaFromAdb_slotA_pullsPrimaryBlockDeviceDirectly() throws Exception {
    File destFile = new File("/tmp/dir/vbmeta.img");
    when(mockAndroidSystemStateUtil.becomeRoot(TEST_DEVICE_ID)).thenReturn(true);
    when(mockAndroidAdbUtil.getProperty(TEST_DEVICE_ID, ImmutableList.of("ro.boot.slot_suffix")))
        .thenReturn("_a\n");
    when(mockAndroidFileUtil.isFileOrDirExisted(TEST_DEVICE_ID, "/dev/block/by-name/vbmeta_a"))
        .thenReturn(true);
    when(mockLocalFileUtil.isFileExist(destFile.toPath())).thenReturn(true);
    when(mockLocalFileUtil.getFileSize(destFile.toPath())).thenReturn(4096L);

    decorator.pullVbmetaFromAdb(mockTestInfo, TEST_DEVICE_ID, destFile);

    verify(mockAndroidFileUtil)
        .pull(TEST_DEVICE_ID, "/dev/block/by-name/vbmeta_a", destFile.getAbsolutePath());
    verify(mockAndroidFileUtil, never())
        .isFileOrDirExisted(TEST_DEVICE_ID, "/dev/block/bootdevice/by-name/vbmeta_a");
    verify(mockAdb, never()).runShellWithRetry(any(), any());
    verify(mockAndroidFileUtil, never()).removeFiles(any(), any());
  }

  @Test
  public void pullVbmetaFromAdb_slotB_fallsBackToBootdevicePath() throws Exception {
    File destFile = new File("/tmp/dir/vbmeta.img");
    when(mockAndroidSystemStateUtil.becomeRoot(TEST_DEVICE_ID)).thenReturn(true);
    when(mockAndroidAdbUtil.getProperty(TEST_DEVICE_ID, ImmutableList.of("ro.boot.slot_suffix")))
        .thenReturn("_b");
    when(mockAndroidFileUtil.isFileOrDirExisted(TEST_DEVICE_ID, "/dev/block/by-name/vbmeta_b"))
        .thenReturn(false);
    when(mockAndroidFileUtil.isFileOrDirExisted(
            TEST_DEVICE_ID, "/dev/block/bootdevice/by-name/vbmeta_b"))
        .thenReturn(true);
    when(mockLocalFileUtil.isFileExist(destFile.toPath())).thenReturn(true);
    when(mockLocalFileUtil.getFileSize(destFile.toPath())).thenReturn(4096L);

    decorator.pullVbmetaFromAdb(mockTestInfo, TEST_DEVICE_ID, destFile);

    verify(mockAndroidFileUtil)
        .pull(TEST_DEVICE_ID, "/dev/block/bootdevice/by-name/vbmeta_b", destFile.getAbsolutePath());
    verify(mockAdb, never()).runShellWithRetry(any(), any());
  }

  @Test
  public void pullVbmetaFromAdb_noSlotSuffix_usesUnqualifiedVbmetaPath() throws Exception {
    File destFile = new File("/tmp/dir/vbmeta.img");
    when(mockAndroidSystemStateUtil.becomeRoot(TEST_DEVICE_ID)).thenReturn(true);
    when(mockAndroidAdbUtil.getProperty(TEST_DEVICE_ID, ImmutableList.of("ro.boot.slot_suffix")))
        .thenReturn("");
    when(mockAndroidFileUtil.isFileOrDirExisted(TEST_DEVICE_ID, "/dev/block/by-name/vbmeta"))
        .thenReturn(true);
    when(mockLocalFileUtil.isFileExist(destFile.toPath())).thenReturn(true);
    when(mockLocalFileUtil.getFileSize(destFile.toPath())).thenReturn(4096L);

    decorator.pullVbmetaFromAdb(mockTestInfo, TEST_DEVICE_ID, destFile);

    verify(mockAndroidFileUtil)
        .pull(TEST_DEVICE_ID, "/dev/block/by-name/vbmeta", destFile.getAbsolutePath());
  }

  @Test
  public void pullVbmetaFromAdb_directPullFails_fallsBackToDdAndCleansUpTempDump()
      throws Exception {
    File destFile = new File("/tmp/dir/vbmeta.img");
    String mktempPath = "/data/local/tmp/vbmeta_adb_dump.abc123";
    when(mockAndroidSystemStateUtil.becomeRoot(TEST_DEVICE_ID)).thenReturn(true);
    when(mockAndroidAdbUtil.getProperty(TEST_DEVICE_ID, ImmutableList.of("ro.boot.slot_suffix")))
        .thenReturn("_a");
    when(mockAndroidFileUtil.isFileOrDirExisted(TEST_DEVICE_ID, "/dev/block/by-name/vbmeta_a"))
        .thenReturn(true);
    when(mockAndroidFileUtil.pull(
            TEST_DEVICE_ID, "/dev/block/by-name/vbmeta_a", destFile.getAbsolutePath()))
        .thenThrow(
            new MobileHarnessException(
                AndroidErrorId.ANDROID_FILE_UTIL_PULL_FILE_ERROR, "permission denied"));
    when(mockAdb.runShellWithRetry(TEST_DEVICE_ID, "mktemp /data/local/tmp/vbmeta_adb_dump.XXXXXX"))
        .thenReturn(mktempPath + "\n");
    when(mockAdb.runShellWithRetry(
            TEST_DEVICE_ID, "dd if=/dev/block/by-name/vbmeta_a of=" + mktempPath + " bs=4096"))
        .thenReturn("16+0 records in");
    when(mockLocalFileUtil.isFileExist(destFile.toPath())).thenReturn(true);
    when(mockLocalFileUtil.getFileSize(destFile.toPath())).thenReturn(4096L);

    decorator.pullVbmetaFromAdb(mockTestInfo, TEST_DEVICE_ID, destFile);

    verify(mockAdb)
        .runShellWithRetry(TEST_DEVICE_ID, "mktemp /data/local/tmp/vbmeta_adb_dump.XXXXXX");
    verify(mockAdb)
        .runShellWithRetry(
            TEST_DEVICE_ID, "dd if=/dev/block/by-name/vbmeta_a of=" + mktempPath + " bs=4096");
    verify(mockAndroidFileUtil).pull(TEST_DEVICE_ID, mktempPath, destFile.getAbsolutePath());
    verify(mockAndroidFileUtil).removeFiles(TEST_DEVICE_ID, mktempPath);
  }

  @Test
  public void pullVbmetaFromAdb_cleansUpTempDumpOnException() throws Exception {
    File destFile = new File("/tmp/dir/vbmeta.img");
    String mktempPath = "/data/local/tmp/vbmeta_adb_dump.abc123";
    when(mockAndroidSystemStateUtil.becomeRoot(TEST_DEVICE_ID)).thenReturn(true);
    when(mockAndroidAdbUtil.getProperty(TEST_DEVICE_ID, ImmutableList.of("ro.boot.slot_suffix")))
        .thenReturn("_a");
    when(mockAndroidFileUtil.isFileOrDirExisted(TEST_DEVICE_ID, "/dev/block/by-name/vbmeta_a"))
        .thenReturn(true);
    when(mockAndroidFileUtil.pull(
            TEST_DEVICE_ID, "/dev/block/by-name/vbmeta_a", destFile.getAbsolutePath()))
        .thenThrow(
            new MobileHarnessException(
                AndroidErrorId.ANDROID_FILE_UTIL_PULL_FILE_ERROR, "direct pull failed"));
    when(mockAdb.runShellWithRetry(TEST_DEVICE_ID, "mktemp /data/local/tmp/vbmeta_adb_dump.XXXXXX"))
        .thenReturn(mktempPath);
    when(mockAndroidFileUtil.pull(TEST_DEVICE_ID, mktempPath, destFile.getAbsolutePath()))
        .thenThrow(
            new MobileHarnessException(
                AndroidErrorId.ANDROID_FILE_UTIL_PULL_FILE_ERROR, "dump pull failed"));

    MobileHarnessException exception =
        assertThrows(
            MobileHarnessException.class,
            () -> decorator.pullVbmetaFromAdb(mockTestInfo, TEST_DEVICE_ID, destFile));

    assertThat(exception.getErrorId())
        .isEqualTo(AndroidErrorId.ANDROID_FLASH_GKI_DECORATOR_PULL_VBMETA_ERROR);
    verify(mockAndroidFileUtil).removeFiles(TEST_DEVICE_ID, mktempPath);
  }

  @Test
  public void pullVbmetaFromAdb_becomeRootFalse_throwsPullVbmetaError() throws Exception {
    when(mockAndroidSystemStateUtil.becomeRoot(TEST_DEVICE_ID)).thenReturn(false);

    MobileHarnessException exception =
        assertThrows(
            MobileHarnessException.class,
            () ->
                decorator.pullVbmetaFromAdb(
                    mockTestInfo, TEST_DEVICE_ID, new File("/tmp/dir/vbmeta.img")));

    assertThat(exception.getErrorId())
        .isEqualTo(AndroidErrorId.ANDROID_FLASH_GKI_DECORATOR_PULL_VBMETA_ERROR);
    assertThat(exception).hasMessageThat().contains("Failed to enable adb root");
    verify(mockAndroidFileUtil, never()).pull(any(), any(), any());
  }

  @Test
  public void updateVbmetaPartitionDescriptor_writesDistinctOutputCopiesBackAndCleansUp()
      throws Exception {
    File avbtool = new File("/tmp/dir/otatools.zip_zip/bin/avbtool");
    File vbmetaImg = new File("/tmp/dir/vbmeta.img");
    File partitionImg = new File("/tmp/dir/boot.img");
    File keyFile = new File("/tmp/dir/otatools.zip_zip/external/avb/test/data/testkey_rsa4096.pem");
    Path updatedVbmetaPath = Path.of("/tmp/dir/vbmeta_updated_123.img");

    when(mockLocalFileUtil.createTempFile(Path.of(TMP_DIR), "vbmeta_updated_", ".img"))
        .thenReturn(updatedVbmetaPath);
    when(mockLocalFileUtil.isFileExist(updatedVbmetaPath)).thenReturn(true);
    when(mockLocalFileUtil.getFileSize(updatedVbmetaPath)).thenReturn(8192L);
    ArgumentCaptor<Command> commandCaptor = ArgumentCaptor.forClass(Command.class);
    when(mockCommandExecutor.exec(commandCaptor.capture())).thenReturn(mockCommandResult(""));

    decorator.updateVbmetaPartitionDescriptor(
        mockTestInfo, avbtool, vbmetaImg, partitionImg, keyFile, "SHA256_RSA4096");

    Command cmd = commandCaptor.getValue();
    assertThat(cmd.getExecutable()).isEqualTo(avbtool.getAbsolutePath());
    assertThat(cmd.getRedirectStderr()).hasValue(false);
    assertThat(cmd.getArguments())
        .containsExactly(
            "update_partition_descriptor",
            "--image",
            vbmetaImg.getAbsolutePath(),
            "--partition_image",
            partitionImg.getAbsolutePath(),
            "--output",
            updatedVbmetaPath.toAbsolutePath().toString(),
            "--key",
            keyFile.getAbsolutePath(),
            "--algorithm",
            "SHA256_RSA4096")
        .inOrder();
    assertThat(updatedVbmetaPath.toAbsolutePath().toString())
        .isNotEqualTo(vbmetaImg.getAbsolutePath());
    verify(mockLocalFileUtil).copyFileOrDir(updatedVbmetaPath, vbmetaImg.toPath());
    verify(mockLocalFileUtil).removeFileOrDir(updatedVbmetaPath);
  }

  @Test
  public void updateVbmetaPartitionDescriptor_commandFailure_throwsUpdateVbmetaErrorAndCleansUp()
      throws Exception {
    File avbtool = new File("/tmp/dir/otatools.zip_zip/bin/avbtool");
    File vbmetaImg = new File("/tmp/dir/vbmeta.img");
    File partitionImg = new File("/tmp/dir/boot.img");
    File keyFile = new File("/tmp/dir/testkey_rsa4096.pem");
    Path updatedVbmetaPath = Path.of("/tmp/dir/vbmeta_updated_fail.img");

    when(mockLocalFileUtil.createTempFile(Path.of(TMP_DIR), "vbmeta_updated_", ".img"))
        .thenReturn(updatedVbmetaPath);
    when(mockLocalFileUtil.isFileExist(updatedVbmetaPath)).thenReturn(true);
    CommandFailureException failure = mockCommandFailure(1, "avbtool: invalid RSA key\n");
    when(mockCommandExecutor.exec(any(Command.class))).thenThrow(failure);

    MobileHarnessException exception =
        assertThrows(
            MobileHarnessException.class,
            () ->
                decorator.updateVbmetaPartitionDescriptor(
                    mockTestInfo, avbtool, vbmetaImg, partitionImg, keyFile, "SHA256_RSA4096"));

    assertThat(exception.getErrorId())
        .isEqualTo(AndroidErrorId.ANDROID_FLASH_GKI_DECORATOR_UPDATE_VBMETA_ERROR);
    assertThat(exception).hasCauseThat().isSameInstanceAs(failure);
    assertThat(exception).hasMessageThat().contains("avbtool: invalid RSA key");
    verify(mockLocalFileUtil, never()).copyFileOrDir(any(Path.class), any(Path.class));
    verify(mockLocalFileUtil).removeFileOrDir(updatedVbmetaPath);
  }

  @Test
  public void updateVbmetaPartitionDescriptor_noMatchingDescriptorStderr_skipsCleanlyAndCleansUp()
      throws Exception {
    File avbtool = new File("/tmp/dir/otatools.zip_zip/bin/avbtool");
    File vbmetaImg = new File("/tmp/dir/vbmeta.img");
    File partitionImg = new File("/tmp/dir/dtbo.img");
    File keyFile = new File("/tmp/dir/testkey_rsa4096.pem");
    Path updatedVbmetaPath = Path.of("/tmp/dir/vbmeta_updated_skip.img");

    when(mockLocalFileUtil.createTempFile(Path.of(TMP_DIR), "vbmeta_updated_", ".img"))
        .thenReturn(updatedVbmetaPath);
    when(mockLocalFileUtil.isFileExist(updatedVbmetaPath)).thenReturn(true);
    CommandFailureException failure =
        mockCommandFailure(
            1,
            "avbtool: Given image does not contain a hash or hashtree descriptor matching the"
                + " given partition image.\n");
    when(mockCommandExecutor.exec(any(Command.class))).thenThrow(failure);

    decorator.updateVbmetaPartitionDescriptor(
        mockTestInfo, avbtool, vbmetaImg, partitionImg, keyFile, "SHA256_RSA4096");

    verify(mockLocalFileUtil, never()).copyFileOrDir(any(Path.class), any(Path.class));
    verify(mockLocalFileUtil).removeFileOrDir(updatedVbmetaPath);
    verify(mockLog).atWarning();
  }

  @Test
  public void updateVbmetaPartitionDescriptor_emptyOutput_throwsUpdateVbmetaErrorAndCleansUp()
      throws Exception {
    File avbtool = new File("/tmp/dir/otatools.zip_zip/bin/avbtool");
    File vbmetaImg = new File("/tmp/dir/vbmeta.img");
    File partitionImg = new File("/tmp/dir/boot.img");
    File keyFile = new File("/tmp/dir/testkey_rsa4096.pem");
    Path updatedVbmetaPath = Path.of("/tmp/dir/vbmeta_updated_empty.img");

    when(mockLocalFileUtil.createTempFile(Path.of(TMP_DIR), "vbmeta_updated_", ".img"))
        .thenReturn(updatedVbmetaPath);
    when(mockLocalFileUtil.isFileExist(updatedVbmetaPath)).thenReturn(true);
    when(mockLocalFileUtil.getFileSize(updatedVbmetaPath)).thenReturn(0L);
    when(mockCommandExecutor.exec(any(Command.class))).thenReturn(mockCommandResult(""));

    MobileHarnessException exception =
        assertThrows(
            MobileHarnessException.class,
            () ->
                decorator.updateVbmetaPartitionDescriptor(
                    mockTestInfo, avbtool, vbmetaImg, partitionImg, keyFile, "SHA256_RSA4096"));

    assertThat(exception.getErrorId())
        .isEqualTo(AndroidErrorId.ANDROID_FLASH_GKI_DECORATOR_UPDATE_VBMETA_ERROR);
    verify(mockLocalFileUtil, never()).copyFileOrDir(any(Path.class), any(Path.class));
    verify(mockLocalFileUtil).removeFileOrDir(updatedVbmetaPath);
  }

  @Test
  public void setUp_updateVbmetaImage_withProvidedVbmetaImg_updatesBootAndDtboAndFlashesVbmeta()
      throws Exception {
    File otaToolsZip = new File("/path/to/otatools.zip");
    Path destDirPath = expectedZipExtractDir(Path.of(TMP_DIR), otaToolsZip);
    Path avbtoolPath = destDirPath.resolve("bin/avbtool");
    Path avbOpensslPath = destDirPath.resolve("bin/avb_openssl");
    Path rsa4096KeyPath = destDirPath.resolve("external/avb/test/data/testkey_rsa4096.pem");
    String bootImg = "/images/boot.img";
    String dtboImg = "/images/dtbo.img";
    String vbmetaImg = "/images/vbmeta.img";
    Path copiedVbmetaPath = Path.of(TMP_DIR).resolve("vbmeta_copied.img");
    Path updatedBootVbmeta = Path.of(TMP_DIR).resolve("vbmeta_updated_boot.img");
    Path updatedDtboVbmeta = Path.of(TMP_DIR).resolve("vbmeta_updated_dtbo.img");

    stubFastbootReadyForSetUp();
    mockSpec(
        AndroidFlashGkiDecoratorSpec.newBuilder()
            .setGkiBootImage(bootImg)
            .setDtboImage(dtboImg)
            .setVbmetaImage(vbmetaImg)
            .setOtatoolsZip(otaToolsZip.getPath())
            .build(),
        TEST_DEVICE_ID);
    when(mockLocalFileUtil.isFileExist(avbtoolPath)).thenReturn(true);
    when(mockLocalFileUtil.isFileExist(avbOpensslPath)).thenReturn(true);
    when(mockLocalFileUtil.isFileExist(rsa4096KeyPath)).thenReturn(true);
    when(mockLocalFileUtil.isFileExist(Path.of(bootImg))).thenReturn(true);
    when(mockLocalFileUtil.isFileExist(Path.of(dtboImg))).thenReturn(true);
    when(mockLocalFileUtil.isFileExist(Path.of(vbmetaImg))).thenReturn(true);
    when(mockLocalFileUtil.createTempFile(Path.of(TMP_DIR), "vbmeta", ".img"))
        .thenReturn(copiedVbmetaPath);
    when(mockLocalFileUtil.isFileExist(copiedVbmetaPath)).thenReturn(true);
    when(mockLocalFileUtil.createTempFile(Path.of(TMP_DIR), "vbmeta_updated_", ".img"))
        .thenReturn(updatedBootVbmeta, updatedDtboVbmeta);
    when(mockLocalFileUtil.isFileExist(updatedBootVbmeta)).thenReturn(true);
    when(mockLocalFileUtil.getFileSize(updatedBootVbmeta)).thenReturn(4096L);
    when(mockLocalFileUtil.isFileExist(updatedDtboVbmeta)).thenReturn(true);
    when(mockLocalFileUtil.getFileSize(updatedDtboVbmeta)).thenReturn(4096L);

    ArgumentCaptor<Command> commandCaptor = ArgumentCaptor.forClass(Command.class);
    when(mockCommandExecutor.exec(commandCaptor.capture()))
        .thenReturn(
            mockCommandResult("Algorithm:                SHA256_RSA4096\n"),
            mockCommandResult(""),
            mockCommandResult(""));

    decorator.run(mockTestInfo);

    verify(mockLocalFileUtil).copyFileOrDir(Path.of(vbmetaImg), copiedVbmetaPath);
    verify(mockLocalFileUtil, never()).copyFileOrDir(any(Path.class), eq(Path.of(vbmetaImg)));
    List<Command> cmds = commandCaptor.getAllValues();
    assertThat(cmds).hasSize(3);
    assertThat(cmds.get(0).getArguments())
        .containsExactly("info_image", "--image", copiedVbmetaPath.toString())
        .inOrder();
    assertThat(cmds.get(1).getArguments())
        .containsExactly(
            "update_partition_descriptor",
            "--image",
            copiedVbmetaPath.toString(),
            "--partition_image",
            bootImg,
            "--output",
            updatedBootVbmeta.toAbsolutePath().toString(),
            "--key",
            rsa4096KeyPath.toString(),
            "--algorithm",
            "SHA256_RSA4096")
        .inOrder();
    assertThat(cmds.get(2).getArguments())
        .containsExactly(
            "update_partition_descriptor",
            "--image",
            copiedVbmetaPath.toString(),
            "--partition_image",
            dtboImg,
            "--output",
            updatedDtboVbmeta.toAbsolutePath().toString(),
            "--key",
            rsa4096KeyPath.toString(),
            "--algorithm",
            "SHA256_RSA4096")
        .inOrder();
    verify(mockLocalFileUtil).copyFileOrDir(updatedBootVbmeta, copiedVbmetaPath);
    verify(mockLocalFileUtil).copyFileOrDir(updatedDtboVbmeta, copiedVbmetaPath);
    verify(mockAndroidFileUtil, never()).pull(any(), any(), any());
    verify(mockFastboot)
        .runWithRetry(
            eq(TEST_DEVICE_ID),
            eq(new String[] {"flash", "vbmeta", copiedVbmetaPath.toString()}),
            any(Duration.class),
            eq(false));
  }

  @Test
  public void setUp_updateVbmetaImage_pullsVbmetaFromAdbWhenNotProvided_updatesAndFlashes()
      throws Exception {
    File otaToolsZip = new File("/path/to/otatools.zip");
    Path destDirPath = expectedZipExtractDir(Path.of(TMP_DIR), otaToolsZip);
    Path avbtoolPath = destDirPath.resolve("bin/avbtool");
    Path avbOpensslPath = destDirPath.resolve("bin/avb_openssl");
    Path rsa4096KeyPath = destDirPath.resolve("external/avb/test/data/testkey_rsa4096.pem");
    String bootImg = "/images/boot.img";
    Path pulledVbmetaPath = Path.of(TMP_DIR).resolve("vbmeta_pulled.img");
    Path updatedVbmetaPath = Path.of(TMP_DIR).resolve("vbmeta_updated_boot.img");

    stubFastbootReadyForSetUp();
    mockSpec(
        AndroidFlashGkiDecoratorSpec.newBuilder()
            .setGkiBootImage(bootImg)
            .setOtatoolsZip(otaToolsZip.getPath())
            .build(),
        TEST_DEVICE_ID);
    when(mockLocalFileUtil.isFileExist(avbtoolPath)).thenReturn(true);
    when(mockLocalFileUtil.isFileExist(avbOpensslPath)).thenReturn(true);
    when(mockLocalFileUtil.isFileExist(rsa4096KeyPath)).thenReturn(true);
    when(mockLocalFileUtil.isFileExist(Path.of(bootImg))).thenReturn(true);
    when(mockLocalFileUtil.createTempFile(Path.of(TMP_DIR), "vbmeta", ".img"))
        .thenReturn(pulledVbmetaPath);
    when(mockAndroidAdbUtil.getProperty(TEST_DEVICE_ID, ImmutableList.of("ro.boot.slot_suffix")))
        .thenReturn("_a");
    when(mockAndroidFileUtil.isFileOrDirExisted(TEST_DEVICE_ID, "/dev/block/by-name/vbmeta_a"))
        .thenReturn(true);
    when(mockLocalFileUtil.isFileExist(pulledVbmetaPath)).thenReturn(true);
    when(mockLocalFileUtil.getFileSize(pulledVbmetaPath)).thenReturn(4096L);
    when(mockLocalFileUtil.createTempFile(Path.of(TMP_DIR), "vbmeta_updated_", ".img"))
        .thenReturn(updatedVbmetaPath);
    when(mockLocalFileUtil.isFileExist(updatedVbmetaPath)).thenReturn(true);
    when(mockLocalFileUtil.getFileSize(updatedVbmetaPath)).thenReturn(4096L);

    ArgumentCaptor<Command> commandCaptor = ArgumentCaptor.forClass(Command.class);
    when(mockCommandExecutor.exec(commandCaptor.capture()))
        .thenReturn(
            mockCommandResult("Algorithm:                SHA256_RSA4096\n"), mockCommandResult(""));

    decorator.run(mockTestInfo);

    verify(mockAndroidFileUtil)
        .pull(TEST_DEVICE_ID, "/dev/block/by-name/vbmeta_a", pulledVbmetaPath.toString());
    List<Command> cmds = commandCaptor.getAllValues();
    assertThat(cmds).hasSize(2);
    assertThat(cmds.get(0).getArguments())
        .containsExactly("info_image", "--image", pulledVbmetaPath.toString())
        .inOrder();
    assertThat(cmds.get(1).getArguments())
        .containsExactly(
            "update_partition_descriptor",
            "--image",
            pulledVbmetaPath.toString(),
            "--partition_image",
            bootImg,
            "--output",
            updatedVbmetaPath.toAbsolutePath().toString(),
            "--key",
            rsa4096KeyPath.toString(),
            "--algorithm",
            "SHA256_RSA4096")
        .inOrder();
    verify(mockFastboot)
        .runWithRetry(
            eq(TEST_DEVICE_ID),
            eq(new String[] {"flash", "vbmeta", pulledVbmetaPath.toString()}),
            any(Duration.class),
            eq(false));
  }

  @Test
  public void setUp_updateVbmetaImageFalse_skipsPullUpdateAndFlash() throws Exception {
    File otaToolsZip = new File("/path/to/otatools.zip");
    Path destDirPath = expectedZipExtractDir(Path.of(TMP_DIR), otaToolsZip);
    Path avbtoolPath = destDirPath.resolve("bin/avbtool");
    Path avbOpensslPath = destDirPath.resolve("bin/avb_openssl");
    String bootImg = "/images/boot.img";
    String vbmetaImg = "/images/vbmeta.img";

    stubFastbootReadyForSetUp();
    mockSpec(
        AndroidFlashGkiDecoratorSpec.newBuilder()
            .setGkiBootImage(bootImg)
            .setVbmetaImage(vbmetaImg)
            .setOtatoolsZip(otaToolsZip.getPath())
            .setUpdateHashFooters(false)
            .setUpdateVbmetaImage(false)
            .build(),
        TEST_DEVICE_ID);
    when(mockLocalFileUtil.isFileExist(Path.of(bootImg))).thenReturn(true);
    when(mockLocalFileUtil.isFileExist(avbtoolPath)).thenReturn(true);
    when(mockLocalFileUtil.isFileExist(avbOpensslPath)).thenReturn(true);

    decorator.run(mockTestInfo);

    verify(mockLocalFileUtil, never()).unzipFile(any(Path.class), any(Path.class));
    verify(mockAndroidFileUtil, never()).pull(any(), any(), any());
    verify(mockCommandExecutor, never()).exec(any(Command.class));
    verify(mockFastboot)
        .runWithRetry(
            eq(TEST_DEVICE_ID),
            eq(new String[] {"flash", "boot", bootImg}),
            any(Duration.class),
            eq(false));
    verify(mockFastboot, never())
        .runWithRetry(
            eq(TEST_DEVICE_ID),
            eq(new String[] {"flash", "vbmeta", vbmetaImg}),
            any(Duration.class),
            eq(false));
  }

  @Test
  public void setUp_updateVbmetaImageTrueWithoutOtatools_skipsUpdateStillFlashesProvidedVbmeta()
      throws Exception {
    String bootImg = "/images/boot.img";
    String vbmetaImg = "/images/vbmeta.img";
    Path copiedVbmetaPath = Path.of(TMP_DIR).resolve("vbmeta_copied.img");

    stubFastbootReadyForSetUp();
    mockSpec(
        AndroidFlashGkiDecoratorSpec.newBuilder()
            .setGkiBootImage(bootImg)
            .setVbmetaImage(vbmetaImg)
            .build(),
        TEST_DEVICE_ID);
    when(mockLocalFileUtil.isFileExist(Path.of(bootImg))).thenReturn(true);
    when(mockLocalFileUtil.isFileExist(Path.of(vbmetaImg))).thenReturn(true);
    when(mockLocalFileUtil.createTempFile(Path.of(TMP_DIR), "vbmeta", ".img"))
        .thenReturn(copiedVbmetaPath);
    when(mockLocalFileUtil.isFileExist(copiedVbmetaPath)).thenReturn(true);

    decorator.run(mockTestInfo);

    verify(mockLocalFileUtil).copyFileOrDir(Path.of(vbmetaImg), copiedVbmetaPath);
    verify(mockAndroidFileUtil, never()).pull(any(), any(), any());
    verify(mockCommandExecutor, never()).exec(any(Command.class));
    verify(mockFastboot)
        .runWithRetry(
            eq(TEST_DEVICE_ID),
            eq(new String[] {"flash", "vbmeta", copiedVbmetaPath.toString()}),
            any(Duration.class),
            eq(false));
  }

  @Test
  public void setUp_vbmetaImageKeyPath_appliesToVendorDlkmAndVbmeta() throws Exception {
    File otaToolsZip = new File("/path/to/otatools.zip");
    Path destDirPath = expectedZipExtractDir(Path.of(TMP_DIR), otaToolsZip);
    Path avbtoolPath = destDirPath.resolve("bin/avbtool");
    Path avbOpensslPath = destDirPath.resolve("bin/avb_openssl");
    Path customVbmetaKeyPath = destDirPath.resolve("custom/vbmeta_key.pem");
    Path miscInfoPath = Path.of("/path/to/misc_info.txt");
    String bootImg = "/images/boot.img";
    String vendorDlkmImg = "/images/vendor_dlkm.img";
    String vbmetaImg = "/images/vbmeta.img";
    Path copiedBoot = stubTempImageCopy(Path.of(TMP_DIR), "boot");
    Path copiedVendorDlkm = stubTempImageCopy(Path.of(TMP_DIR), "vendor_dlkm");
    Path copiedVbmetaPath = Path.of(TMP_DIR).resolve("vbmeta_copied.img");
    Path updatedBootVbmeta = Path.of(TMP_DIR).resolve("vbmeta_updated_1.img");
    Path updatedVendorDlkmVbmeta = Path.of(TMP_DIR).resolve("vbmeta_updated_2.img");

    stubFastbootReadyForSetUp();
    mockSpec(
        AndroidFlashGkiDecoratorSpec.newBuilder()
            .setGkiBootImage(bootImg)
            .setVendorDlkmImage(vendorDlkmImg)
            .setVbmetaImage(vbmetaImg)
            .setOtatoolsZip(otaToolsZip.getPath())
            .setMiscInfoTxt(miscInfoPath.toString())
            .setVbmetaImageKeyPath("custom/vbmeta_key.pem")
            .build(),
        TEST_DEVICE_ID);
    when(mockLocalFileUtil.isFileExist(avbtoolPath)).thenReturn(true);
    when(mockLocalFileUtil.isFileExist(avbOpensslPath)).thenReturn(true);
    when(mockLocalFileUtil.isFileExist(customVbmetaKeyPath)).thenReturn(true);
    when(mockLocalFileUtil.isFileExist(Path.of(bootImg))).thenReturn(true);
    when(mockLocalFileUtil.isFileExist(copiedBoot)).thenReturn(true);
    when(mockLocalFileUtil.isFileExist(Path.of(vendorDlkmImg))).thenReturn(true);
    when(mockLocalFileUtil.isFileExist(copiedVendorDlkm)).thenReturn(true);
    when(mockLocalFileUtil.isFileExist(Path.of(vbmetaImg))).thenReturn(true);
    when(mockLocalFileUtil.createTempFile(Path.of(TMP_DIR), "vbmeta", ".img"))
        .thenReturn(copiedVbmetaPath);
    when(mockLocalFileUtil.isFileExist(copiedVbmetaPath)).thenReturn(true);
    when(mockLocalFileUtil.createTempFile(Path.of(TMP_DIR), "vbmeta_updated_", ".img"))
        .thenReturn(updatedBootVbmeta, updatedVendorDlkmVbmeta);
    when(mockLocalFileUtil.isFileExist(updatedBootVbmeta)).thenReturn(true);
    when(mockLocalFileUtil.getFileSize(updatedBootVbmeta)).thenReturn(4096L);
    when(mockLocalFileUtil.isFileExist(updatedVendorDlkmVbmeta)).thenReturn(true);
    when(mockLocalFileUtil.getFileSize(updatedVendorDlkmVbmeta)).thenReturn(4096L);
    stubMiscInfoFile(
        miscInfoPath,
        ImmutableList.of(
            "boot_size=67108864",
            "avb_boot_add_hash_footer_args=--prop com.android.build.boot.os_version:16",
            "avb_vendor_dlkm_hashtree_enable=true",
            "avb_vendor_dlkm_add_hashtree_footer_args=--hash_algorithm sha256",
            "avb_vendor_dlkm_algorithm=SHA256_RSA4096",
            "avb_vbmeta_algorithm=SHA256_RSA4096"));

    ArgumentCaptor<Command> commandCaptor = ArgumentCaptor.forClass(Command.class);
    when(mockCommandExecutor.exec(commandCaptor.capture())).thenReturn(mockCommandResult(""));

    decorator.run(mockTestInfo);

    List<Command> cmds = commandCaptor.getAllValues();
    assertThat(cmds).hasSize(4);
    assertThat(cmds.get(0).getArguments())
        .containsExactly(
            "add_hash_footer",
            "--image",
            copiedBoot.toString(),
            "--partition_size",
            "67108864",
            "--partition_name",
            "boot",
            "--prop",
            "com.android.build.boot.os_version:16")
        .inOrder();
    assertThat(cmds.get(1).getArguments())
        .containsExactly(
            "add_hashtree_footer",
            "--do_not_generate_fec",
            "--image",
            copiedVendorDlkm.toString(),
            "--partition_name",
            "vendor_dlkm",
            "--hash_algorithm",
            "sha256",
            "--algorithm",
            "SHA256_RSA4096",
            "--key",
            customVbmetaKeyPath.toString())
        .inOrder();
    assertThat(cmds.get(2).getArguments())
        .containsExactly(
            "update_partition_descriptor",
            "--image",
            copiedVbmetaPath.toString(),
            "--partition_image",
            copiedBoot.toString(),
            "--output",
            updatedBootVbmeta.toAbsolutePath().toString(),
            "--key",
            customVbmetaKeyPath.toString(),
            "--algorithm",
            "SHA256_RSA4096")
        .inOrder();
    assertThat(cmds.get(3).getArguments())
        .containsExactly(
            "update_partition_descriptor",
            "--image",
            copiedVbmetaPath.toString(),
            "--partition_image",
            copiedVendorDlkm.toString(),
            "--output",
            updatedVendorDlkmVbmeta.toAbsolutePath().toString(),
            "--key",
            customVbmetaKeyPath.toString(),
            "--algorithm",
            "SHA256_RSA4096")
        .inOrder();
  }

  @Test
  public void updateVbmetaDescriptors_missingSigningKey_throwsFileNotFound() throws Exception {
    File otaToolsZip = new File("/path/to/otatools.zip");
    Path destDirPath = expectedZipExtractDir(Path.of(TMP_DIR), otaToolsZip);
    Path avbtoolPath = destDirPath.resolve("bin/avbtool");
    File vbmetaImg = new File("/images/vbmeta.img");

    when(mockLocalFileUtil.isFileExist(avbtoolPath)).thenReturn(true);
    when(mockLocalFileUtil.isFileExist(vbmetaImg.toPath())).thenReturn(true);
    stubListFilesWithCandidates(destDirPath.toString(), ImmutableList.of(avbtoolPath.toFile()));
    when(mockCommandExecutor.exec(any(Command.class)))
        .thenReturn(mockCommandResult("Algorithm:                SHA256_RSA4096\n"));

    AndroidFlashGkiDecorator.AvbContext avbContext =
        AndroidFlashGkiDecorator.AvbContext.builder()
            .setOtaToolsZip(otaToolsZip)
            .setImageKeyFile(otaToolsZip)
            .setAvbtool(avbtoolPath.toFile())
            .setVbmetaImage(vbmetaImg)
            .setVbmetaImgKeyPath("missing/vbmeta_key.pem")
            .build();
    AndroidFlashGkiDecorator.FlashImages flashImages =
        AndroidFlashGkiDecorator.FlashImages.builder()
            .setGkiBootImage(new File("/images/boot.img"))
            .setVbmetaImage(vbmetaImg)
            .build();

    MobileHarnessException exception =
        assertThrows(
            MobileHarnessException.class,
            () -> decorator.updateVbmetaDescriptors(mockTestInfo, avbContext, flashImages));

    assertThat(exception.getErrorId())
        .isEqualTo(AndroidErrorId.ANDROID_FLASH_GKI_DECORATOR_FILE_NOT_FOUND);
    assertThat(exception)
        .hasMessageThat()
        .contains("Could not find explicit signing key missing/vbmeta_key.pem");
    verify(mockLocalFileUtil, never()).createTempFile(any(Path.class), any(), any());
  }

  @Test
  public void updateVbmetaDescriptors_updatesAllSixPartitionsInOrderAndDefaultsAlgorithm()
      throws Exception {
    File otaToolsZip = new File("/path/to/otatools.zip");
    Path destDirPath = expectedZipExtractDir(Path.of(TMP_DIR), otaToolsZip);
    Path avbtoolPath = destDirPath.resolve("bin/avbtool");
    Path defaultRsa4096Key = destDirPath.resolve("external/avb/test/data/testkey_rsa4096.pem");
    File vbmetaImg = new File("/images/vbmeta.img");
    File bootImg = new File("/images/boot.img");
    File vendorBootImg = new File("/images/vendor_boot.img");
    File vendorKernelBootImg = new File("/images/vendor_kernel_boot.img");
    File dtboImg = new File("/images/dtbo.img");
    File systemDlkmImg = new File("/images/system_dlkm.img");
    File vendorDlkmImg = new File("/images/vendor_dlkm.img");
    Path updatedVbmetaPath = Path.of(TMP_DIR).resolve("vbmeta_updated.img");

    when(mockLocalFileUtil.isFileExist(avbtoolPath)).thenReturn(true);
    when(mockLocalFileUtil.isFileExist(defaultRsa4096Key)).thenReturn(true);
    when(mockLocalFileUtil.isFileExist(vbmetaImg.toPath())).thenReturn(true);
    when(mockLocalFileUtil.isFileExist(bootImg.toPath())).thenReturn(true);
    when(mockLocalFileUtil.isFileExist(vendorBootImg.toPath())).thenReturn(true);
    when(mockLocalFileUtil.isFileExist(vendorKernelBootImg.toPath())).thenReturn(true);
    when(mockLocalFileUtil.isFileExist(dtboImg.toPath())).thenReturn(true);
    when(mockLocalFileUtil.isFileExist(systemDlkmImg.toPath())).thenReturn(true);
    when(mockLocalFileUtil.isFileExist(vendorDlkmImg.toPath())).thenReturn(true);
    when(mockLocalFileUtil.createTempFile(Path.of(TMP_DIR), "vbmeta_updated_", ".img"))
        .thenReturn(updatedVbmetaPath);
    when(mockLocalFileUtil.isFileExist(updatedVbmetaPath)).thenReturn(true);
    when(mockLocalFileUtil.getFileSize(updatedVbmetaPath)).thenReturn(4096L);

    ArgumentCaptor<Command> commandCaptor = ArgumentCaptor.forClass(Command.class);
    // info_image returns empty stdout (Algorithm: NONE), triggering default SHA256_RSA4096.
    when(mockCommandExecutor.exec(commandCaptor.capture())).thenReturn(mockCommandResult(""));

    AndroidFlashGkiDecorator.AvbContext avbContext =
        AndroidFlashGkiDecorator.AvbContext.builder()
            .setOtaToolsZip(otaToolsZip)
            .setImageKeyFile(otaToolsZip)
            .setAvbtool(avbtoolPath.toFile())
            .setVbmetaImage(vbmetaImg)
            .build();
    AndroidFlashGkiDecorator.FlashImages flashImages =
        AndroidFlashGkiDecorator.FlashImages.builder()
            .setGkiBootImage(bootImg)
            .setVendorBootImage(vendorBootImg)
            .setVendorKernelBootImage(vendorKernelBootImg)
            .setDtboImage(dtboImg)
            .setSystemDlkmImage(systemDlkmImg)
            .setVendorDlkmImage(vendorDlkmImg)
            .setVbmetaImage(vbmetaImg)
            .build();

    decorator.updateVbmetaDescriptors(mockTestInfo, avbContext, flashImages);

    List<Command> cmds = commandCaptor.getAllValues();
    assertThat(cmds).hasSize(7);
    assertThat(cmds.get(0).getArguments())
        .containsExactly("info_image", "--image", vbmetaImg.getAbsolutePath())
        .inOrder();
    ImmutableList<File> expectedOrder =
        ImmutableList.of(
            bootImg, vendorBootImg, vendorKernelBootImg, dtboImg, systemDlkmImg, vendorDlkmImg);
    for (int i = 0; i < expectedOrder.size(); i++) {
      assertThat(cmds.get(i + 1).getArguments())
          .containsAtLeast(
              "update_partition_descriptor",
              "--partition_image",
              expectedOrder.get(i).getAbsolutePath(),
              "--key",
              defaultRsa4096Key.toString(),
              "--algorithm",
              "SHA256_RSA4096")
          .inOrder();
    }
  }

  @Test
  public void setUp_explicitVbmetaImageAlgorithm_overridesDetectedAlgorithm() throws Exception {
    File otaToolsZip = new File("/path/to/otatools.zip");
    Path destDirPath = expectedZipExtractDir(Path.of(TMP_DIR), otaToolsZip);
    Path avbtoolPath = destDirPath.resolve("bin/avbtool");
    Path avbOpensslPath = destDirPath.resolve("bin/avb_openssl");
    Path rsa2048KeyPath = destDirPath.resolve("external/avb/test/data/testkey_rsa2048.pem");
    String bootImg = "/images/boot.img";
    String vbmetaImg = "/images/vbmeta.img";
    Path copiedVbmetaPath = Path.of(TMP_DIR).resolve("vbmeta_copied.img");
    Path updatedVbmetaPath = Path.of(TMP_DIR).resolve("vbmeta_updated.img");

    stubFastbootReadyForSetUp();
    mockSpec(
        AndroidFlashGkiDecoratorSpec.newBuilder()
            .setGkiBootImage(bootImg)
            .setVbmetaImage(vbmetaImg)
            .setOtatoolsZip(otaToolsZip.getPath())
            .setVbmetaImageAlgorithm("SHA256_RSA2048")
            .build(),
        TEST_DEVICE_ID);
    when(mockLocalFileUtil.isFileExist(avbtoolPath)).thenReturn(true);
    when(mockLocalFileUtil.isFileExist(avbOpensslPath)).thenReturn(true);
    when(mockLocalFileUtil.isFileExist(rsa2048KeyPath)).thenReturn(true);
    when(mockLocalFileUtil.isFileExist(Path.of(bootImg))).thenReturn(true);
    when(mockLocalFileUtil.isFileExist(Path.of(vbmetaImg))).thenReturn(true);
    when(mockLocalFileUtil.createTempFile(Path.of(TMP_DIR), "vbmeta", ".img"))
        .thenReturn(copiedVbmetaPath);
    when(mockLocalFileUtil.isFileExist(copiedVbmetaPath)).thenReturn(true);
    when(mockLocalFileUtil.createTempFile(Path.of(TMP_DIR), "vbmeta_updated_", ".img"))
        .thenReturn(updatedVbmetaPath);
    when(mockLocalFileUtil.isFileExist(updatedVbmetaPath)).thenReturn(true);
    when(mockLocalFileUtil.getFileSize(updatedVbmetaPath)).thenReturn(4096L);

    ArgumentCaptor<Command> commandCaptor = ArgumentCaptor.forClass(Command.class);
    when(mockCommandExecutor.exec(commandCaptor.capture()))
        .thenReturn(
            mockCommandResult("Algorithm:                SHA256_RSA4096\n"), mockCommandResult(""));

    decorator.run(mockTestInfo);

    List<Command> cmds = commandCaptor.getAllValues();
    assertThat(cmds).hasSize(2);
    assertThat(cmds.get(1).getArguments())
        .containsExactly(
            "update_partition_descriptor",
            "--image",
            copiedVbmetaPath.toString(),
            "--partition_image",
            bootImg,
            "--output",
            updatedVbmetaPath.toAbsolutePath().toString(),
            "--key",
            rsa2048KeyPath.toString(),
            "--algorithm",
            "SHA256_RSA2048")
        .inOrder();
  }

  @Test
  public void pullVbmetaFromAdb_ddFailure_skipsTempPullAndCleansUpInFinally() throws Exception {
    File destFile = new File("/tmp/dir/vbmeta.img");
    String mktempPath = "/data/local/tmp/vbmeta_adb_dump.abc123";
    when(mockAndroidSystemStateUtil.becomeRoot(TEST_DEVICE_ID)).thenReturn(true);
    when(mockAndroidAdbUtil.getProperty(TEST_DEVICE_ID, ImmutableList.of("ro.boot.slot_suffix")))
        .thenReturn("_a");
    when(mockAndroidFileUtil.isFileOrDirExisted(TEST_DEVICE_ID, "/dev/block/by-name/vbmeta_a"))
        .thenReturn(true);
    when(mockAndroidFileUtil.pull(
            TEST_DEVICE_ID, "/dev/block/by-name/vbmeta_a", destFile.getAbsolutePath()))
        .thenThrow(
            new MobileHarnessException(
                AndroidErrorId.ANDROID_FILE_UTIL_PULL_FILE_ERROR, "direct pull failed"));
    when(mockAdb.runShellWithRetry(TEST_DEVICE_ID, "mktemp /data/local/tmp/vbmeta_adb_dump.XXXXXX"))
        .thenReturn(mktempPath);
    when(mockAdb.runShellWithRetry(
            TEST_DEVICE_ID, "dd if=/dev/block/by-name/vbmeta_a of=" + mktempPath + " bs=4096"))
        .thenThrow(
            new MobileHarnessException(
                AndroidErrorId.ANDROID_ADB_SYNC_CMD_EXECUTION_FAILURE, "dd failed"));

    MobileHarnessException exception =
        assertThrows(
            MobileHarnessException.class,
            () -> decorator.pullVbmetaFromAdb(mockTestInfo, TEST_DEVICE_ID, destFile));

    assertThat(exception.getErrorId())
        .isEqualTo(AndroidErrorId.ANDROID_FLASH_GKI_DECORATOR_PULL_VBMETA_ERROR);
    verify(mockAndroidFileUtil, never())
        .pull(TEST_DEVICE_ID, mktempPath, destFile.getAbsolutePath());
    verify(mockAndroidFileUtil).removeFiles(TEST_DEVICE_ID, mktempPath);
  }

  @Test
  public void pullVbmetaFromAdb_invalidMktempOutput_throwsPullVbmetaErrorWithoutDd()
      throws Exception {
    File destFile = new File("/tmp/dir/vbmeta.img");
    when(mockAndroidSystemStateUtil.becomeRoot(TEST_DEVICE_ID)).thenReturn(true);
    when(mockAndroidAdbUtil.getProperty(TEST_DEVICE_ID, ImmutableList.of("ro.boot.slot_suffix")))
        .thenReturn("_a");
    when(mockAndroidFileUtil.isFileOrDirExisted(TEST_DEVICE_ID, "/dev/block/by-name/vbmeta_a"))
        .thenReturn(true);
    when(mockAndroidFileUtil.pull(
            TEST_DEVICE_ID, "/dev/block/by-name/vbmeta_a", destFile.getAbsolutePath()))
        .thenThrow(
            new MobileHarnessException(
                AndroidErrorId.ANDROID_FILE_UTIL_PULL_FILE_ERROR, "direct pull failed"));

    for (String badMktempOutput :
        ImmutableList.of(
            "",
            "   ",
            "/tmp/vbmeta_adb_dump.123",
            "/data/local/tmp/vbmeta; rm -rf /",
            "/data/local/tmp/../evil",
            "/data/local/tmp/sub/file",
            "/data/local/tmp/.",
            "/data/local/tmp/..",
            "/data/local/tmp/other_file")) {
      when(mockAdb.runShellWithRetry(
              TEST_DEVICE_ID, "mktemp /data/local/tmp/vbmeta_adb_dump.XXXXXX"))
          .thenReturn(badMktempOutput);

      MobileHarnessException exception =
          assertThrows(
              MobileHarnessException.class,
              () -> decorator.pullVbmetaFromAdb(mockTestInfo, TEST_DEVICE_ID, destFile));

      assertThat(exception.getErrorId())
          .isEqualTo(AndroidErrorId.ANDROID_FLASH_GKI_DECORATOR_PULL_VBMETA_ERROR);
      assertThat(exception).hasMessageThat().contains("Invalid temporary vbmeta dump path");
    }

    verify(mockAdb, never()).runShellWithRetry(eq(TEST_DEVICE_ID), contains("dd "));
    verify(mockAndroidFileUtil, never()).removeFiles(any(), any());
  }

  @Test
  public void prepareFlashImages_symlinkVbmetaImage_dereferencesIntoTempFile() throws Exception {
    Path tmpRoot = tempFolder.getRoot().toPath();
    Path tmpFileDir = Files.createDirectories(tmpRoot.resolve("tmp"));
    Path bootImg = Files.writeString(tmpRoot.resolve("boot.img"), "boot-bytes");
    Path realDir = Files.createDirectories(tmpRoot.resolve("real"));
    Files.writeString(realDir.resolve("real_vbmeta.img"), "vbmeta-bytes");
    Path stagedDir = Files.createDirectories(tmpRoot.resolve("staged"));
    Path symlinkVbmeta =
        Files.createSymbolicLink(
            stagedDir.resolve("vbmeta.img"), Path.of("../real/real_vbmeta.img"));
    when(mockTestInfo.getTmpFileDir()).thenReturn(tmpFileDir.toString());

    AndroidFlashGkiDecorator realFileDecorator =
        createDecoratorWithLocalFileUtil(new LocalFileUtil());
    AndroidFlashGkiDecoratorSpec spec =
        AndroidFlashGkiDecoratorSpec.newBuilder()
            .setGkiBootImage(bootImg.toString())
            .setVbmetaImage(symlinkVbmeta.toString())
            .build();

    AndroidFlashGkiDecorator.AvbContext avbContext =
        AndroidFlashGkiDecorator.AvbContext.builder().build();
    AndroidFlashGkiDecorator.FlashImages flashImages =
        realFileDecorator.prepareFlashImages(mockTestInfo, spec, TEST_DEVICE_ID, avbContext);

    assertThat(flashImages.vbmetaImage()).isPresent();
    Path copiedPath = flashImages.vbmetaImage().get().toPath();
    assertThat(avbContext.vbmetaImage).isEqualTo(copiedPath.toFile());
    assertThat(copiedPath.startsWith(tmpFileDir)).isTrue();
    assertThat(Files.isSymbolicLink(copiedPath)).isFalse();
    assertThat(Files.isRegularFile(copiedPath, LinkOption.NOFOLLOW_LINKS)).isTrue();
    assertThat(Files.readString(copiedPath)).isEqualTo("vbmeta-bytes");
  }

  @Test
  public void prepareFlashImages_missingVbmetaImage_throwsFileNotFoundWithoutCreatingTempFile()
      throws Exception {
    String bootImg = "/images/boot.img";
    String missingVbmetaImg = "/images/missing_vbmeta.img";
    when(mockLocalFileUtil.isFileExist(Path.of(bootImg))).thenReturn(true);
    when(mockLocalFileUtil.isFileExist(Path.of(missingVbmetaImg))).thenReturn(false);

    AndroidFlashGkiDecoratorSpec spec =
        AndroidFlashGkiDecoratorSpec.newBuilder()
            .setGkiBootImage(bootImg)
            .setVbmetaImage(missingVbmetaImg)
            .build();
    AndroidFlashGkiDecorator.AvbContext avbContext =
        AndroidFlashGkiDecorator.AvbContext.builder().build();

    MobileHarnessException exception =
        assertThrows(
            MobileHarnessException.class,
            () -> decorator.prepareFlashImages(mockTestInfo, spec, TEST_DEVICE_ID, avbContext));

    assertThat(exception.getErrorId())
        .isEqualTo(AndroidErrorId.ANDROID_FLASH_GKI_DECORATOR_FILE_NOT_FOUND);
    assertThat(exception).hasMessageThat().contains("Provided vbmeta image does not exist");
    verify(mockLocalFileUtil, never()).createTempFile(any(Path.class), any(), any());
    verify(mockLocalFileUtil, never()).copyFileOrDir(any(Path.class), any(Path.class));
  }

  @Test
  public void
      prepareFlashImages_directoryMissingVbmetaImg_throwsFileNotFoundWithoutCreatingTempFile()
          throws Exception {
    Path tmpRoot = tempFolder.getRoot().toPath();
    Path tmpFileDir = Files.createDirectories(tmpRoot.resolve("tmp_vbmeta_dir"));
    Path bootImg = Files.writeString(tmpRoot.resolve("boot.img"), "boot-bytes");
    Path vbmetaDir = tempFolder.newFolder("vbmeta_dir").toPath();
    when(mockTestInfo.getTmpFileDir()).thenReturn(tmpFileDir.toString());

    LocalFileUtil spyLocalFileUtil = spy(new LocalFileUtil());
    AndroidFlashGkiDecorator realFileDecorator = createDecoratorWithLocalFileUtil(spyLocalFileUtil);
    AndroidFlashGkiDecoratorSpec spec =
        AndroidFlashGkiDecoratorSpec.newBuilder()
            .setGkiBootImage(bootImg.toString())
            .setVbmetaImage(vbmetaDir.toString())
            .build();
    AndroidFlashGkiDecorator.AvbContext avbContext =
        AndroidFlashGkiDecorator.AvbContext.builder().build();

    MobileHarnessException exception =
        assertThrows(
            MobileHarnessException.class,
            () ->
                realFileDecorator.prepareFlashImages(
                    mockTestInfo, spec, TEST_DEVICE_ID, avbContext));

    assertThat(exception.getErrorId())
        .isEqualTo(AndroidErrorId.ANDROID_FLASH_GKI_DECORATOR_FILE_NOT_FOUND);
    assertThat(exception)
        .hasMessageThat()
        .contains("Could not find any file matching regex 'vbmeta.img' within directory");
    verify(spyLocalFileUtil, never()).createTempFile(any(Path.class), any(), any());
    verify(spyLocalFileUtil, never()).copyFileOrDir(any(Path.class), any(Path.class));
  }

  @Test
  public void prepareFlashImages_directoryVbmetaImage_resolvesAndCopiesToWritableTempFile()
      throws Exception {
    Path tmpRoot = tempFolder.getRoot().toPath();
    Path tmpFileDir = Files.createDirectories(tmpRoot.resolve("tmp_vbmeta_resolved_dir"));
    Path bootImg = Files.writeString(tmpRoot.resolve("boot.img"), "boot-bytes");
    Path vbmetaDir = tempFolder.newFolder("vbmeta_resolved_dir").toPath();
    Path sourceVbmeta = Files.writeString(vbmetaDir.resolve("vbmeta.img"), "vbmeta-dir-bytes");
    Files.setPosixFilePermissions(sourceVbmeta, PosixFilePermissions.fromString("r--r--r--"));
    when(mockTestInfo.getTmpFileDir()).thenReturn(tmpFileDir.toString());

    AndroidFlashGkiDecorator realFileDecorator =
        createDecoratorWithLocalFileUtil(new LocalFileUtil());
    AndroidFlashGkiDecoratorSpec spec =
        AndroidFlashGkiDecoratorSpec.newBuilder()
            .setGkiBootImage(bootImg.toString())
            .setVbmetaImage(vbmetaDir.toString())
            .build();
    AndroidFlashGkiDecorator.AvbContext avbContext =
        AndroidFlashGkiDecorator.AvbContext.builder().build();

    AndroidFlashGkiDecorator.FlashImages flashImages =
        realFileDecorator.prepareFlashImages(mockTestInfo, spec, TEST_DEVICE_ID, avbContext);

    assertThat(flashImages.vbmetaImage()).isPresent();
    Path copiedPath = flashImages.vbmetaImage().get().toPath();
    assertThat(avbContext.vbmetaImage).isEqualTo(copiedPath.toFile());
    assertThat(copiedPath.startsWith(tmpFileDir)).isTrue();
    assertThat(copiedPath).isNotEqualTo(sourceVbmeta);
    assertThat(Files.isWritable(copiedPath)).isTrue();
    assertThat(Files.readString(copiedPath)).isEqualTo("vbmeta-dir-bytes");
  }

  @Test
  public void setUp_zipVbmetaImage_resolvesVbmetaImgCopiesWritableTempAndUpdatesDescriptors()
      throws Exception {
    File otaToolsZip = new File("/path/to/otatools.zip");
    Path destDirPath = expectedZipExtractDir(Path.of(TMP_DIR), otaToolsZip);
    Path avbtoolPath = destDirPath.resolve("bin/avbtool");
    Path avbOpensslPath = destDirPath.resolve("bin/avb_openssl");
    Path rsa4096KeyPath = destDirPath.resolve("external/avb/test/data/testkey_rsa4096.pem");
    File vbmetaZip = new File("/path/to/vbmeta_images.zip");
    Path vbmetaZipDestDir = expectedZipExtractDir(Path.of(TMP_DIR), vbmetaZip);
    Path extractedVbmetaImg = vbmetaZipDestDir.resolve("vbmeta.img");
    String bootImg = "/images/boot.img";
    Path copiedVbmetaPath = Path.of(TMP_DIR).resolve("vbmeta_copied.img");
    Path updatedBootVbmeta = Path.of(TMP_DIR).resolve("vbmeta_updated_boot.img");

    stubFastbootReadyForSetUp();
    mockSpec(
        AndroidFlashGkiDecoratorSpec.newBuilder()
            .setGkiBootImage(bootImg)
            .setVbmetaImage(vbmetaZip.getPath())
            .setOtatoolsZip(otaToolsZip.getPath())
            .build(),
        TEST_DEVICE_ID);
    when(mockLocalFileUtil.isFileExist(avbtoolPath)).thenReturn(true);
    when(mockLocalFileUtil.isFileExist(avbOpensslPath)).thenReturn(true);
    when(mockLocalFileUtil.isFileExist(rsa4096KeyPath)).thenReturn(true);
    when(mockLocalFileUtil.isFileExist(Path.of(bootImg))).thenReturn(true);
    when(mockLocalFileUtil.isFileExist(extractedVbmetaImg)).thenReturn(true);
    when(mockLocalFileUtil.createTempFile(Path.of(TMP_DIR), "vbmeta", ".img"))
        .thenReturn(copiedVbmetaPath);
    when(mockLocalFileUtil.isFileExist(copiedVbmetaPath)).thenReturn(true);
    when(mockLocalFileUtil.createTempFile(Path.of(TMP_DIR), "vbmeta_updated_", ".img"))
        .thenReturn(updatedBootVbmeta);
    when(mockLocalFileUtil.isFileExist(updatedBootVbmeta)).thenReturn(true);
    when(mockLocalFileUtil.getFileSize(updatedBootVbmeta)).thenReturn(4096L);

    ArgumentCaptor<Command> commandCaptor = ArgumentCaptor.forClass(Command.class);
    when(mockCommandExecutor.exec(commandCaptor.capture()))
        .thenReturn(
            mockCommandResult("Algorithm:                SHA256_RSA4096\n"), mockCommandResult(""));

    decorator.run(mockTestInfo);

    verify(mockLocalFileUtil).unzipFile(vbmetaZip.toPath(), vbmetaZipDestDir);
    verify(mockLocalFileUtil).copyFileOrDir(extractedVbmetaImg, copiedVbmetaPath);
    List<Command> cmds = commandCaptor.getAllValues();
    assertThat(cmds).hasSize(2);
    assertThat(cmds.get(1).getArguments())
        .containsExactly(
            "update_partition_descriptor",
            "--image",
            copiedVbmetaPath.toString(),
            "--partition_image",
            bootImg,
            "--output",
            updatedBootVbmeta.toAbsolutePath().toString(),
            "--key",
            rsa4096KeyPath.toString(),
            "--algorithm",
            "SHA256_RSA4096")
        .inOrder();
    verify(mockFastboot)
        .runWithRetry(
            eq(TEST_DEVICE_ID),
            eq(new String[] {"flash", "vbmeta", copiedVbmetaPath.toString()}),
            any(Duration.class),
            eq(false));
  }

  @Test
  public void updateVbmetaDescriptors_miscInfoWithoutVbmetaAlgorithm_fallsBackToInspectingVbmeta()
      throws Exception {
    File otaToolsZip = new File("/path/to/otatools.zip");
    Path destDirPath = expectedZipExtractDir(Path.of(TMP_DIR), otaToolsZip);
    Path avbtoolPath = destDirPath.resolve("bin/avbtool");
    Path rsa2048KeyPath = destDirPath.resolve("external/avb/test/data/testkey_rsa2048.pem");
    Path miscInfoPath = Path.of("/path/to/misc_info_no_vbmeta_alg.txt");
    File vbmetaImg = new File("/images/vbmeta.img");
    File bootImg = new File("/images/boot.img");
    Path updatedVbmetaPath = Path.of(TMP_DIR).resolve("vbmeta_updated_fallback.img");

    when(mockLocalFileUtil.isFileExist(avbtoolPath)).thenReturn(true);
    when(mockLocalFileUtil.isFileExist(rsa2048KeyPath)).thenReturn(true);
    when(mockLocalFileUtil.isFileExist(vbmetaImg.toPath())).thenReturn(true);
    when(mockLocalFileUtil.isFileExist(bootImg.toPath())).thenReturn(true);
    when(mockLocalFileUtil.createTempFile(Path.of(TMP_DIR), "vbmeta_updated_", ".img"))
        .thenReturn(updatedVbmetaPath);
    when(mockLocalFileUtil.isFileExist(updatedVbmetaPath)).thenReturn(true);
    when(mockLocalFileUtil.getFileSize(updatedVbmetaPath)).thenReturn(4096L);
    stubMiscInfoFile(
        miscInfoPath,
        ImmutableList.of(
            "boot_size=67108864",
            "avb_boot_add_hash_footer_args=--prop com.android.build.boot.os_version:16"));

    ArgumentCaptor<Command> commandCaptor = ArgumentCaptor.forClass(Command.class);
    when(mockCommandExecutor.exec(commandCaptor.capture()))
        .thenReturn(
            mockCommandResult("Algorithm:                SHA256_RSA2048\n"),
            mockCommandResult("Algorithm:                SHA256_RSA2048\n"),
            mockCommandResult(""));

    AndroidFlashGkiDecorator.AvbContext overrideKeyContext =
        AndroidFlashGkiDecorator.AvbContext.builder()
            .setOtaToolsZip(otaToolsZip)
            .setImageKeyFile(otaToolsZip)
            .setAvbtool(avbtoolPath.toFile())
            .setMiscInfoFile(miscInfoPath.toFile())
            .setVbmetaImage(vbmetaImg)
            .setVbmetaImgKeyPath("override/vbmeta_key.pem")
            .build();
    Path vendorDlkmOverrideKey = destDirPath.resolve("override/vbmeta_key.pem");
    when(mockLocalFileUtil.isFileExist(vendorDlkmOverrideKey)).thenReturn(true);
    AndroidFlashGkiDecorator.AvbImageInfo vendorDlkmInfo =
        new AndroidFlashGkiDecorator.AvbImageInfo();
    vendorDlkmInfo.algorithm = "SHA256_RSA2048";
    assertThat(
            decorator.resolveAvbKeyPath(
                mockTestInfo, overrideKeyContext, "vendor_dlkm", vendorDlkmInfo))
        .isEqualTo(vendorDlkmOverrideKey.toString());

    AndroidFlashGkiDecorator.AvbContext defaultKeyContext =
        AndroidFlashGkiDecorator.AvbContext.builder()
            .setOtaToolsZip(otaToolsZip)
            .setImageKeyFile(otaToolsZip)
            .setAvbtool(avbtoolPath.toFile())
            .setMiscInfoFile(miscInfoPath.toFile())
            .setVbmetaImage(vbmetaImg)
            .build();
    AndroidFlashGkiDecorator.FlashImages flashImages =
        AndroidFlashGkiDecorator.FlashImages.builder()
            .setGkiBootImage(bootImg)
            .setVbmetaImage(vbmetaImg)
            .build();
    decorator.updateVbmetaDescriptors(mockTestInfo, defaultKeyContext, flashImages);

    List<Command> cmds = commandCaptor.getAllValues();
    assertThat(cmds).hasSize(3);
    assertThat(cmds.get(0).getArguments())
        .containsExactly("info_image", "--image", vbmetaImg.getAbsolutePath())
        .inOrder();
    assertThat(cmds.get(1).getArguments())
        .containsExactly("info_image", "--image", vbmetaImg.getAbsolutePath())
        .inOrder();
    assertThat(cmds.get(2).getArguments())
        .containsExactly(
            "update_partition_descriptor",
            "--image",
            vbmetaImg.getAbsolutePath(),
            "--partition_image",
            bootImg.getAbsolutePath(),
            "--output",
            updatedVbmetaPath.toAbsolutePath().toString(),
            "--key",
            rsa2048KeyPath.toString(),
            "--algorithm",
            "SHA256_RSA2048")
        .inOrder();
  }

  @Test
  public void getRequestedFile_directorySymlinkEscape_throwsFileNotFound() throws Exception {
    Path tmpRoot = tempFolder.getRoot().toPath();
    Files.writeString(tmpRoot.resolve("secret.pem"), "secret");
    Path baseDir = Files.createDirectories(tmpRoot.resolve("keys_dir"));
    Files.createSymbolicLink(baseDir.resolve("key.pem"), Path.of("../secret.pem"));
    Files.createSymbolicLink(baseDir.resolve("match_secret.pem"), Path.of("../secret.pem"));

    AndroidFlashGkiDecorator realFileDecorator =
        createDecoratorWithLocalFileUtil(new LocalFileUtil());

    assertGetRequestedFileNotFound(realFileDecorator, "key.pem", baseDir.toFile());
    assertGetRequestedFileNotFound(realFileDecorator, "match_.*\\.pem", baseDir.toFile());
  }

  @Test
  public void getRequestedFile_zipSymlinkEscape_throwsFileNotFound() throws Exception {
    Path tmpRoot = tempFolder.getRoot().toPath();
    Path tmpFileDir = Files.createDirectories(tmpRoot.resolve("tmp"));
    Path outsideSecret = Files.writeString(tmpRoot.resolve("secret.pem"), "secret");
    File sourceZip = tmpRoot.resolve("keys.zip").toFile();
    Path destDirPath = expectedZipExtractDir(tmpFileDir, sourceZip);
    when(mockTestInfo.getTmpFileDir()).thenReturn(tmpFileDir.toString());

    LocalFileUtil spyLocalFileUtil = spy(new LocalFileUtil());
    doAnswer(invocation -> {
          Files.createDirectories(destDirPath);
          Files.createSymbolicLink(destDirPath.resolve("key.pem"), outsideSecret);
          Files.createSymbolicLink(destDirPath.resolve("match_secret.pem"), outsideSecret);
          return "";
        })
        .when(spyLocalFileUtil)
        .unzipFile(sourceZip.toPath(), destDirPath);
    AndroidFlashGkiDecorator spyDecorator = createDecoratorWithLocalFileUtil(spyLocalFileUtil);

    assertGetRequestedFileNotFound(spyDecorator, "key.pem", sourceZip);
    assertGetRequestedFileNotFound(spyDecorator, "match_.*\\.pem", sourceZip);
  }

  @Test
  public void pullVbmetaFromAdb_invalidSlotSuffix_throwsPullVbmetaErrorWithoutDeviceOps()
      throws Exception {
    when(mockAndroidSystemStateUtil.becomeRoot(TEST_DEVICE_ID)).thenReturn(true);

    for (String badSlotSuffix : ImmutableList.of("_a; rm -rf /", "../foo")) {
      when(mockAndroidAdbUtil.getProperty(TEST_DEVICE_ID, ImmutableList.of("ro.boot.slot_suffix")))
          .thenReturn(badSlotSuffix);

      MobileHarnessException exception =
          assertThrows(
              MobileHarnessException.class,
              () ->
                  decorator.pullVbmetaFromAdb(
                      mockTestInfo, TEST_DEVICE_ID, new File("/tmp/dir/vbmeta.img")));

      assertThat(exception.getErrorId())
          .isEqualTo(AndroidErrorId.ANDROID_FLASH_GKI_DECORATOR_PULL_VBMETA_ERROR);
      assertThat(exception).hasMessageThat().contains("Invalid slot suffix");
    }

    verify(mockAndroidFileUtil, never()).isFileOrDirExisted(any(), any());
    verify(mockAndroidFileUtil, never()).pull(any(), any(), any());
    verify(mockAdb, never()).runShellWithRetry(any(), any());
  }

  @Test
  public void resolveAvbKeyPath_vbmetaKeyPathTraversal_throwsFileNotFound() throws Exception {
    File keysZip = new File("/path/to/keys.zip");
    AndroidFlashGkiDecorator.AvbContext avbContext =
        AndroidFlashGkiDecorator.AvbContext.builder()
            .setImageKeyFile(keysZip)
            .setVbmetaImgKeyPath("../../secret.pem")
            .build();
    AndroidFlashGkiDecorator.AvbImageInfo avbInfo = new AndroidFlashGkiDecorator.AvbImageInfo();
    avbInfo.algorithm = "SHA256_RSA4096";

    MobileHarnessException exception =
        assertThrows(
            MobileHarnessException.class,
            () -> decorator.resolveAvbKeyPath(mockTestInfo, avbContext, "vbmeta", avbInfo));

    assertThat(exception.getErrorId())
        .isEqualTo(AndroidErrorId.ANDROID_FLASH_GKI_DECORATOR_FILE_NOT_FOUND);
    verify(mockLocalFileUtil, never()).unzipFile(any(Path.class), any(Path.class));
  }

  @Test
  public void prepareFlashImages_updateVbmetaWithoutOtatools_logsSkippedAdbPullWarning()
      throws Exception {
    when(mockLocalFileUtil.isFileExist(Path.of(TEST_BOOT_IMAGE_PATH))).thenReturn(true);
    when(mockLocalFileUtil.isDirExist(Path.of(TEST_BOOT_IMAGE_PATH))).thenReturn(false);

    AndroidFlashGkiDecoratorSpec spec =
        getDefaultTestSpecBuilder().setUpdateVbmetaImage(true).build();
    AndroidFlashGkiDecorator.AvbContext avbContext =
        AndroidFlashGkiDecorator.AvbContext.builder().build();

    AndroidFlashGkiDecorator.FlashImages flashImages =
        decorator.prepareFlashImages(mockTestInfo, spec, TEST_DEVICE_ID, avbContext);

    assertThat(flashImages.vbmetaImage()).isEmpty();
    verify(mockLog).atWarning();
    verify(mockApi)
        .log("otatools_zip or image_key_file is not provided; skipping ADB vbmeta pull.");
    verify(mockAndroidFileUtil, never()).pull(any(), any(), any());
  }

  @Test
  public void addHashFooters_explicitBootAndVbmetaKeysApplyByAlgorithmAndFallbackToDefault()
      throws Exception {
    File otaToolsZip = new File("/path/to/otatools.zip");
    Path destDirPath = stubOtaToolsExtracted(otaToolsZip);
    Path bootOverrideKey = destDirPath.resolve("override/boot_key.pem");
    Path vbmetaOverrideKey = destDirPath.resolve("override/vbmeta_key.pem");
    Path rsa8192DefaultKey = destDirPath.resolve("external/avb/test/data/testkey_rsa8192.pem");
    Path miscInfoPath = Path.of("/path/to/misc_info.txt");
    Path copiedBoot = stubTempImageCopy(Path.of(TMP_DIR), "boot");
    Path copiedDtbo = stubTempImageCopy(Path.of(TMP_DIR), "dtbo");
    Path copiedSystemDlkm = stubTempImageCopy(Path.of(TMP_DIR), "system_dlkm");
    Path copiedVendorDlkm = stubTempImageCopy(Path.of(TMP_DIR), "vendor_dlkm");

    when(mockLocalFileUtil.isFileExist(bootOverrideKey)).thenReturn(true);
    when(mockLocalFileUtil.isFileExist(vbmetaOverrideKey)).thenReturn(true);
    when(mockLocalFileUtil.isFileExist(rsa8192DefaultKey)).thenReturn(true);
    for (String img :
        ImmutableList.of(
            "/images/boot.img",
            "/images/dtbo.img",
            "/images/system_dlkm.img",
            "/images/vendor_dlkm.img")) {
      when(mockLocalFileUtil.isFileExist(Path.of(img))).thenReturn(true);
    }
    stubMiscInfoFile(
        miscInfoPath,
        ImmutableList.of(
            "boot_size=67108864",
            "avb_boot_add_hash_footer_args=--prop com.android.build.boot.os_version:16",
            "avb_boot_algorithm=SHA256_RSA2048",
            "dtbo_size=8388608",
            "avb_dtbo_add_hash_footer_args=--prop com.android.build.dtbo.os_version:16",
            "avb_dtbo_algorithm=SHA256_RSA2048",
            "avb_system_dlkm_hashtree_enable=true",
            "avb_system_dlkm_add_hashtree_footer_args=--hash_algorithm sha256",
            "avb_system_dlkm_algorithm=SHA256_RSA8192",
            "avb_vendor_dlkm_hashtree_enable=true",
            "avb_vendor_dlkm_add_hashtree_footer_args=--hash_algorithm sha256",
            "avb_vendor_dlkm_algorithm=SHA256_RSA4096",
            "avb_vbmeta_algorithm=SHA256_RSA4096"));
    ArgumentCaptor<Command> commandCaptor = captureAvbCommands();

    AndroidFlashGkiDecorator.FlashImages updated =
        decorator.addHashFooters(
            mockTestInfo,
            defaultAvbContextBuilder()
                .setMiscInfoFile(miscInfoPath.toFile())
                .setBootImgKeyPath("override/boot_key.pem")
                .setVbmetaImgKeyPath("override/vbmeta_key.pem")
                .build(),
            AndroidFlashGkiDecorator.FlashImages.builder()
                .setGkiBootImage(new File("/images/boot.img"))
                .setDtboImage(new File("/images/dtbo.img"))
                .setSystemDlkmImage(new File("/images/system_dlkm.img"))
                .setVendorDlkmImage(new File("/images/vendor_dlkm.img"))
                .build());

    assertThat(updated.gkiBootImage()).isEqualTo(copiedBoot.toFile());
    assertThat(updated.dtboImage()).hasValue(copiedDtbo.toFile());
    assertThat(updated.systemDlkmImage()).hasValue(copiedSystemDlkm.toFile());
    assertThat(updated.vendorDlkmImage()).hasValue(copiedVendorDlkm.toFile());

    List<Command> cmds = commandCaptor.getAllValues();
    assertThat(cmds).hasSize(4);
    assertThat(cmds.get(0).getArguments())
        .containsExactly(
            "add_hash_footer",
            "--image",
            copiedBoot.toString(),
            "--partition_size",
            "67108864",
            "--partition_name",
            "boot",
            "--prop",
            "com.android.build.boot.os_version:16",
            "--algorithm",
            "SHA256_RSA2048",
            "--key",
            bootOverrideKey.toString())
        .inOrder();
    assertThat(cmds.get(1).getArguments())
        .containsExactly(
            "add_hash_footer",
            "--image",
            copiedDtbo.toString(),
            "--partition_size",
            "8388608",
            "--partition_name",
            "dtbo",
            "--prop",
            "com.android.build.dtbo.os_version:16",
            "--algorithm",
            "SHA256_RSA2048",
            "--key",
            bootOverrideKey.toString())
        .inOrder();
    assertThat(cmds.get(2).getArguments())
        .containsExactly(
            "add_hashtree_footer",
            "--do_not_generate_fec",
            "--image",
            copiedSystemDlkm.toString(),
            "--partition_name",
            "system_dlkm",
            "--hash_algorithm",
            "sha256",
            "--algorithm",
            "SHA256_RSA8192",
            "--key",
            rsa8192DefaultKey.toString())
        .inOrder();
    assertThat(cmds.get(3).getArguments())
        .containsExactly(
            "add_hashtree_footer",
            "--do_not_generate_fec",
            "--image",
            copiedVendorDlkm.toString(),
            "--partition_name",
            "vendor_dlkm",
            "--hash_algorithm",
            "sha256",
            "--algorithm",
            "SHA256_RSA4096",
            "--key",
            vbmetaOverrideKey.toString())
        .inOrder();
  }

  @Test
  public void resolveAvbKeyPath_nullAvbtoolWithVbmetaImage_doesNotThrow() throws Exception {
    File keysDir = new File("/path/to/keys_dir");
    File vbmetaImg = new File("/images/vbmeta.img");
    Path defaultKeyPath = keysDir.toPath().resolve("external/avb/test/data/testkey_rsa4096.pem");
    when(mockLocalFileUtil.isFileExist(vbmetaImg.toPath())).thenReturn(true);
    when(mockLocalFileUtil.isDirExist(keysDir.getPath())).thenReturn(true);
    when(mockLocalFileUtil.isFileExist(defaultKeyPath)).thenReturn(true);

    AndroidFlashGkiDecorator.AvbContext avbContext =
        AndroidFlashGkiDecorator.AvbContext.builder()
            .setImageKeyFile(keysDir)
            .setVbmetaImage(vbmetaImg)
            .setVbmetaImgKeyPath("override/vbmeta_key.pem")
            .build();
    AndroidFlashGkiDecorator.AvbImageInfo avbInfo = new AndroidFlashGkiDecorator.AvbImageInfo();
    avbInfo.algorithm = "SHA256_RSA4096";

    String resolved = decorator.resolveAvbKeyPath(mockTestInfo, avbContext, "vendor_dlkm", avbInfo);

    assertThat(resolved).isEqualTo(defaultKeyPath.toString());
  }

  @Test
  public void resolveAvbKeyPath_missingExplicitVbmetaImageKeyPath_throwsFileNotFound()
      throws Exception {
    File keysDir = tempFolder.newFolder("explicit_vbmeta_keys_dir");
    AndroidFlashGkiDecorator realDecorator = createDecoratorWithRealLocalFileUtil();
    AndroidFlashGkiDecorator.AvbImageInfo avbInfo = new AndroidFlashGkiDecorator.AvbImageInfo();
    avbInfo.algorithm = "SHA256_RSA4096";

    AndroidFlashGkiDecorator.AvbContext missingKeyContext =
        AndroidFlashGkiDecorator.AvbContext.builder()
            .setImageKeyFile(keysDir)
            .setVbmetaImgKeyPath("missing/vbmeta_key.pem")
            .build();
    MobileHarnessException missingException =
        assertThrows(
            MobileHarnessException.class,
            () ->
                realDecorator.resolveAvbKeyPath(
                    mockTestInfo, missingKeyContext, "vbmeta", avbInfo));
    assertThat(missingException.getErrorId())
        .isEqualTo(AndroidErrorId.ANDROID_FLASH_GKI_DECORATOR_FILE_NOT_FOUND);

    AndroidFlashGkiDecorator.AvbContext nullImageKeyContext =
        AndroidFlashGkiDecorator.AvbContext.builder()
            .setVbmetaImgKeyPath("missing/vbmeta_key.pem")
            .build();
    MobileHarnessException nullFileException =
        assertThrows(
            MobileHarnessException.class,
            () ->
                realDecorator.resolveAvbKeyPath(
                    mockTestInfo, nullImageKeyContext, "vbmeta", avbInfo));
    assertThat(nullFileException.getErrorId())
        .isEqualTo(AndroidErrorId.ANDROID_FLASH_GKI_DECORATOR_FILE_NOT_FOUND);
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
    return createDecoratorWithLocalFileUtil(new LocalFileUtil());
  }

  private AndroidFlashGkiDecorator createDecoratorWithLocalFileUtil(LocalFileUtil localFileUtil) {
    return new AndroidFlashGkiDecorator(
        mockDriver,
        mockTestInfo,
        mockCommandExecutor,
        localFileUtil,
        mockAndroidFileUtil,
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

  private void mockSpec(AndroidFlashGkiDecoratorSpec spec, String deviceId) throws Exception {
    when(mockJobInfo.combinedSpec(decorator, deviceId)).thenReturn(spec);
  }

  private static AndroidFlashGkiDecoratorSpec.Builder getDefaultTestSpecBuilder() {
    return AndroidFlashGkiDecoratorSpec.newBuilder()
        .setGkiBootImage(TEST_BOOT_IMAGE_PATH)
        .setSystemDlkmImage(TEST_SYSTEM_DLKM_IMAGE_PATH);
  }

  private static CommandResult mockCommandResult(String stdout) {
    return Mockito.mock(
        CommandResult.class,
        invocation ->
            invocation.getMethod().getName().equals("stdout")
                ? stdout
                : Answers.RETURNS_DEFAULTS.answer(invocation));
  }

  private Path stubTempImageCopy(Path tmpDir, String partitionName) throws Exception {
    Path copiedPath = tmpDir.resolve(partitionName + "_copy.img");
    when(mockLocalFileUtil.createTempFile(tmpDir, partitionName + "_", ".img"))
        .thenReturn(copiedPath);
    return copiedPath;
  }

  private static CommandFailureException mockCommandFailure(int exitCode, String stderr) {
    CommandResult failedResult = Mockito.mock(CommandResult.class);
    when(failedResult.exitCode()).thenReturn(exitCode);
    when(failedResult.stdout()).thenReturn("");
    when(failedResult.stderr()).thenReturn(stderr);
    CommandFailureException failure = Mockito.mock(CommandFailureException.class);
    when(failure.result()).thenReturn(failedResult);
    return failure;
  }

  private void stubMiscInfoFile(Path miscInfoPath, List<String> lines) throws Exception {
    when(mockLocalFileUtil.isFileExist(miscInfoPath)).thenReturn(true);
    when(mockLocalFileUtil.readLineListFromFile(miscInfoPath.toString())).thenReturn(lines);
  }

  private void stubFastbootReadyForSetUp() throws Exception {
    when(mockDevice.getDeviceId()).thenReturn(TEST_DEVICE_ID);
    when(mockFastboot.runWithRetry(any(), any(), any(Duration.class), any(boolean.class)))
        .thenReturn("OKAY [  0.001s]");
    when(mockFastboot.getVar(TEST_DEVICE_ID, FastbootProperty.IS_USERSPACE)).thenReturn("no");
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

  private Path stubOtaToolsExtracted(File otaToolsZip) throws Exception {
    Path destDirPath = expectedZipExtractDir(Path.of(TMP_DIR), otaToolsZip);
    when(mockLocalFileUtil.isFileExist(destDirPath.resolve("bin/avbtool"))).thenReturn(true);
    when(mockLocalFileUtil.isFileExist(destDirPath.resolve("bin/avb_openssl"))).thenReturn(true);
    return destDirPath;
  }

  private AndroidFlashGkiDecorator.AvbContext.Builder defaultAvbContextBuilder() throws Exception {
    File otaToolsZip = new File("/path/to/otatools.zip");
    Path otaDestDir = stubOtaToolsExtracted(otaToolsZip);
    return AndroidFlashGkiDecorator.AvbContext.builder()
        .setOtaToolsZip(otaToolsZip)
        .setImageKeyFile(otaToolsZip)
        .setAvbtool(otaDestDir.resolve("bin/avbtool").toFile());
  }

  private ArgumentCaptor<Command> captureAvbCommands(String... stdouts) throws Exception {
    ArgumentCaptor<Command> commandCaptor = ArgumentCaptor.forClass(Command.class);
    if (stdouts.length == 0) {
      when(mockCommandExecutor.exec(commandCaptor.capture())).thenReturn(mockCommandResult(""));
    } else {
      CommandResult[] rest = new CommandResult[stdouts.length - 1];
      for (int i = 1; i < stdouts.length; i++) {
        rest[i - 1] = mockCommandResult(stdouts[i]);
      }
      when(mockCommandExecutor.exec(commandCaptor.capture()))
          .thenReturn(mockCommandResult(stdouts[0]), rest);
    }
    return commandCaptor;
  }

  private void assertSignedTempCopyLeavesSourceIntact(
      AndroidFlashGkiDecorator realDecorator,
      AndroidFlashGkiDecorator.AvbContext avbContext,
      Path tmpDir,
      Path inputImage,
      Path immutableSource,
      String expectedOriginalContent)
      throws Exception {
    File signedFile =
        realDecorator.addAvbFooterToImage(
            mockTestInfo, avbContext, "boot", inputImage.toFile(), /* fallbackPartitionSize= */ 0L);
    assertThat(signedFile.toPath().startsWith(tmpDir)).isTrue();
    assertThat(signedFile.toPath()).isNotEqualTo(inputImage);
    assertThat(signedFile.toPath()).isNotEqualTo(immutableSource);
    assertThat(Files.readString(signedFile.toPath())).isEqualTo("signed-copy-bytes");
    assertThat(Files.readString(inputImage)).isEqualTo(expectedOriginalContent);
    assertThat(Files.readString(immutableSource)).isEqualTo(expectedOriginalContent);
  }

  private static Path expectedZipExtractDir(Path tmpDir, File sourceZip) throws Exception {
    String normalizedSourcePath = sourceZip.toPath().toAbsolutePath().normalize().toString();
    byte[] digest =
        MessageDigest.getInstance("SHA-256").digest(normalizedSourcePath.getBytes(UTF_8));
    String hashPrefix = HexFormat.of().formatHex(digest, /* fromIndex= */ 0, /* toIndex= */ 8);
    return tmpDir.resolve(sourceZip.getName() + "_" + hashPrefix + "_zip");
  }
}
