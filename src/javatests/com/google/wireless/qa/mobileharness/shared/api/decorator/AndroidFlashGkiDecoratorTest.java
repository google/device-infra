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
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.argThat;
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
import com.google.devtools.mobileharness.shared.util.command.testing.FakeCommandResult;
import com.google.devtools.mobileharness.shared.util.file.local.LocalFileUtil;
import com.google.devtools.mobileharness.shared.util.quota.QuotaManager;
import com.google.devtools.mobileharness.shared.util.quota.QuotaManager.Lease;
import com.google.devtools.mobileharness.shared.util.time.Sleeper;
import com.google.testing.junit.testparameterinjector.TestParameter;
import com.google.testing.junit.testparameterinjector.TestParameterInjector;
import com.google.wireless.qa.mobileharness.shared.api.device.Device;
import com.google.wireless.qa.mobileharness.shared.api.driver.Driver;
import com.google.wireless.qa.mobileharness.shared.model.job.JobInfo;
import com.google.wireless.qa.mobileharness.shared.model.job.TestInfo;
import com.google.wireless.qa.mobileharness.shared.model.job.out.Log;
import com.google.wireless.qa.mobileharness.shared.model.job.out.Log.Api;
import com.google.wireless.qa.mobileharness.shared.proto.spec.decorator.AndroidFlashGkiDecoratorSpec;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.mockito.Answers;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.Mockito;
import org.mockito.invocation.InvocationOnMock;
import org.mockito.junit.MockitoJUnit;
import org.mockito.junit.MockitoRule;
import org.mockito.stubbing.Answer;

@RunWith(TestParameterInjector.class)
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
  public void setUp_addHashFooters_wiresDiscreteArgsWithSpaces() throws Exception {
    File otaToolsZip = new File("/path with spaces/otatools.zip");
    Path destDirPath = stubOtaToolsExtracted(otaToolsZip);
    Path avbtoolPath = destDirPath.resolve("bin/avbtool");
    Path bootKeyPath = destDirPath.resolve("keys/boot_key.pem");
    Path miscInfoPath = Path.of("/tmp/my build/misc_info.txt");
    String bootImagePathWithSpaces = "/tmp/my build/boot.img";

    Path copiedBootPath = stubTempImageCopy(tmpDir, "boot");
    stubFastbootReadyForSetUp();
    AndroidFlashGkiDecoratorSpec spec =
        AndroidFlashGkiDecoratorSpec.newBuilder()
            .setGkiBootImage(bootImagePathWithSpaces)
            .setOtatoolsZip(otaToolsZip.getPath())
            .setMiscInfoTxt(miscInfoPath.toString())
            .setUpdateVbmetaImage(false)
            .build();
    mockSpec(spec, TEST_DEVICE_ID);
    when(mockLocalFileUtil.isFileExist(Path.of(bootImagePathWithSpaces))).thenReturn(true);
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
    Path copiedBoot = stubTempImageCopy(tmpDir, "boot");
    Path copiedVendorBoot = stubTempImageCopy(tmpDir, "vendor_boot");
    Path copiedVendorKernelBoot = stubTempImageCopy(tmpDir, "vendor_kernel_boot");
    Path copiedDtbo = stubTempImageCopy(tmpDir, "dtbo");
    when(mockLocalFileUtil.isFileExist(bootKeyPath)).thenReturn(true);
    when(mockLocalFileUtil.isFileExist(Path.of("/images/boot.img"))).thenReturn(true);
    when(mockLocalFileUtil.isFileExist(Path.of("/images/vendor_boot.img"))).thenReturn(true);
    when(mockLocalFileUtil.isFileExist(Path.of("/images/vendor_kernel_boot.img"))).thenReturn(true);
    when(mockLocalFileUtil.isFileExist(Path.of("/images/dtbo.img"))).thenReturn(true);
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
            defaultAvbContextBuilder(otaDestDir).setMiscInfoFile(miscInfoPath.toFile()).build(),
            AndroidFlashGkiDecorator.FlashImages.builder()
                .setGkiBootImage(new File("/images/boot.img"))
                .setVendorBootImage(new File("/images/vendor_boot.img"))
                .setVendorKernelBootImage(new File("/images/vendor_kernel_boot.img"))
                .setDtboImage(new File("/images/dtbo.img"))
                .build());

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
  public void addHashFooters_multiplePartitions_readsMiscInfoOnce() throws Exception {
    File otaToolsZip = new File("/path/to/otatools.zip");
    Path otaDestDir = stubOtaToolsExtracted(otaToolsZip);
    Path miscInfoPath = Path.of("/path/to/misc_info.txt");
    Path unusedBootCopy = stubTempImageCopy(tmpDir, "boot");
    Path unusedDtboCopy = stubTempImageCopy(tmpDir, "dtbo");
    when(mockLocalFileUtil.isFileExist(Path.of("/images/boot.img"))).thenReturn(true);
    when(mockLocalFileUtil.isFileExist(Path.of("/images/dtbo.img"))).thenReturn(true);
    stubMiscInfoFile(
        miscInfoPath,
        ImmutableList.of(
            "boot_size=67108864",
            "avb_boot_add_hash_footer_args=--prop com.android.build.boot.os_version:16",
            "dtbo_size=8388608",
            "avb_dtbo_add_hash_footer_args=--prop"
                + " com.android.build.dtbo.security_patch:2026-01-05"));
    when(mockCommandExecutor.exec(any(Command.class))).thenReturn(FakeCommandResult.of("", "", 0));

    AndroidFlashGkiDecorator.FlashImages unused =
        decorator.addHashFooters(
            mockTestInfo,
            defaultAvbContextBuilder(otaDestDir).setMiscInfoFile(miscInfoPath.toFile()).build(),
            AndroidFlashGkiDecorator.FlashImages.builder()
                .setGkiBootImage(new File("/images/boot.img"))
                .setDtboImage(new File("/images/dtbo.img"))
                .build());

    verify(mockLocalFileUtil, times(1)).readLineListFromFile(miscInfoPath.toString());
  }

  @Test
  public void addHashFooters_miscInfoHashtreeSystemAndVendorDlkm() throws Exception {
    File otaToolsZip = new File("/path/to/otatools.zip");
    Path otaDestDir = stubOtaToolsExtracted(otaToolsZip);
    Path rsa4096KeyPath = otaDestDir.resolve("external/avb/test/data/testkey_rsa4096.pem");
    Path miscInfoPath = Path.of("/path/to/misc_info.txt");
    Path copiedSystemDlkm = stubTempImageCopy(tmpDir, "system_dlkm");
    Path copiedVendorDlkm = stubTempImageCopy(tmpDir, "vendor_dlkm");
    when(mockLocalFileUtil.isFileExist(rsa4096KeyPath)).thenReturn(true);
    when(mockLocalFileUtil.isFileExist(Path.of("/images/system_dlkm.img"))).thenReturn(true);
    when(mockLocalFileUtil.isFileExist(Path.of("/images/vendor_dlkm.img"))).thenReturn(true);
    stubMiscInfoFile(
        miscInfoPath,
        ImmutableList.of(
            "avb_system_dlkm_hashtree_enable=true",
            "system_dlkm_size=16777216",
            "avb_system_dlkm_add_hashtree_footer_args=--hash_algorithm sha256",
            "avb_vendor_dlkm_hashtree_enable=true",
            "avb_vendor_dlkm_add_hashtree_footer_args=--hash_algorithm sha256"
                + " --prop com.android.build.vendor_dlkm.os_version:16",
            "avb_vendor_dlkm_algorithm=SHA256_RSA4096"));
    ArgumentCaptor<Command> commandCaptor = captureAvbCommands();
    File bootImage = new File("/images/boot.img");

    AndroidFlashGkiDecorator.FlashImages updated =
        decorator.addHashFooters(
            mockTestInfo,
            defaultAvbContextBuilder(otaDestDir).setMiscInfoFile(miscInfoPath.toFile()).build(),
            AndroidFlashGkiDecorator.FlashImages.builder()
                .setGkiBootImage(bootImage)
                .setSystemDlkmImage(new File("/images/system_dlkm.img"))
                .setVendorDlkmImage(new File("/images/vendor_dlkm.img"))
                .build());

    assertThat(updated.gkiBootImage()).isSameInstanceAs(bootImage);
    assertThat(updated.systemDlkmImage()).hasValue(copiedSystemDlkm.toFile());
    assertThat(updated.vendorDlkmImage()).hasValue(copiedVendorDlkm.toFile());

    List<Command> cmds = commandCaptor.getAllValues();
    assertThat(cmds).hasSize(2);
    // Hashtree footers include --do_not_generate_fec and omit --partition_size even when *_size
    // is present in misc_info.txt.
    assertThat(cmds.get(0).getArguments())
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
    stubMiscInfoFile(
        miscInfoPath,
        ImmutableList.of(
            "boot_size=67108864",
            "avb_boot_add_hash_footer_args=--prop com.android.build.boot.os_version:16"));

    decorator.run(mockTestInfo);

    verify(mockLocalFileUtil, never()).readLineListFromFile(miscInfoPath.toString());
    verify(mockLocalFileUtil, never()).unzipFile(any(Path.class), any(Path.class));
    verify(mockCommandExecutor, never()).exec(any(Command.class));
    verify(mockFastboot)
        .runWithRetry(
            eq(TEST_DEVICE_ID),
            eq(new String[] {"flash", "boot", TEST_BOOT_IMAGE_PATH}),
            any(Duration.class),
            eq(false));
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
    verify(mockFastboot)
        .runWithRetry(
            eq(TEST_DEVICE_ID),
            eq(new String[] {"flash", "boot", TEST_BOOT_IMAGE_PATH}),
            any(Duration.class),
            eq(false));
  }

  @Test
  public void setUp_defaultUpdateHashFooters_noMetadataSource_skipsAvbtool() throws Exception {
    stubFastbootReadyForSetUp();
    mockSpec(
        AndroidFlashGkiDecoratorSpec.newBuilder()
            .setGkiBootImage(TEST_BOOT_IMAGE_PATH)
            .setOtatoolsZip("/path/to/otatools.zip")
            .setUpdateVbmetaImage(false)
            .build(),
        TEST_DEVICE_ID);
    when(mockLocalFileUtil.isFileExist(Path.of(TEST_BOOT_IMAGE_PATH))).thenReturn(true);

    decorator.run(mockTestInfo);

    verify(mockCommandExecutor, never()).exec(any(Command.class));
    verify(mockFastboot)
        .runWithRetry(
            eq(TEST_DEVICE_ID),
            eq(new String[] {"flash", "boot", TEST_BOOT_IMAGE_PATH}),
            any(Duration.class),
            eq(false));
  }

  @Test
  public void setUp_validateKernelVersionFails_failsBeforeAvbSigning() throws Exception {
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

    when(mockDevice.getDeviceId()).thenReturn(TEST_DEVICE_ID);
    when(mockJobInfo.combinedSpec(invalidDecorator, TEST_DEVICE_ID))
        .thenReturn(
            AndroidFlashGkiDecoratorSpec.newBuilder()
                .setGkiBootImage(TEST_BOOT_IMAGE_PATH)
                .setGkiInfoTxt("path/to/gki-info.txt")
                .setOtatoolsZip("/non/existent/otatools.zip")
                .setMiscInfoTxt("/path/to/misc_info.txt")
                .setUpdateVbmetaImage(false)
                .build());
    when(mockLocalFileUtil.isFileExist(Path.of(TEST_BOOT_IMAGE_PATH))).thenReturn(true);
    when(mockLocalFileUtil.isFileExist("path/to/gki-info.txt")).thenReturn(true);

    MobileHarnessException exception =
        assertThrows(MobileHarnessException.class, () -> invalidDecorator.run(mockTestInfo));

    assertThat(exception.getErrorId())
        .isEqualTo(AndroidErrorId.ANDROID_FLASH_GKI_DECORATOR_GET_KERNEL_VERSION_ERROR);
  }

  enum ParseAvbInfoCase {
    HASH_DESCRIPTOR(
        Optional.of(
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
            """),
        "add_hash_footer",
        Optional.of("67108864"),
        Optional.of("SHA256_RSA2048"),
        ImmutableList.of(
            "--hash_algorithm",
            "sha256",
            "--prop",
            "com.android.build.boot.os_version:16",
            "--prop",
            "com.android.build.boot.security_patch:2026-01-05",
            "--rollback_index",
            "1700000000")),
    NONE_ALGORITHM_ZERO_ROLLBACK_CRLF(
        Optional.of(
            """
            Image size:              33554432 bytes
            Algorithm:               NONE
            Rollback Index:          0
            Descriptors:
                Hash descriptor:
                  Image Size:            16777216 bytes
                Prop: com.android.build.vendor_boot.os_version -> '16'
            """
                .replace("\n", "\r\n")),
        "add_hash_footer",
        Optional.of("33554432"),
        Optional.empty(),
        ImmutableList.of("--prop", "com.android.build.vendor_boot.os_version:16")),
    HASHTREE_DESCRIPTOR_AND_PROPS(
        Optional.of(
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
            """),
        "add_hashtree_footer",
        Optional.of("16777216"),
        Optional.of("SHA256_RSA4096"),
        ImmutableList.of(
            "--hash_algorithm",
            "sha256",
            "--prop",
            "com.android.build.system_dlkm.fingerprint:google/foo:16")),
    EMPTY(
        Optional.of(""), "add_hash_footer", Optional.empty(), Optional.empty(), ImmutableList.of()),
    NULL(
        Optional.empty(),
        "add_hash_footer",
        Optional.empty(),
        Optional.empty(),
        ImmutableList.of());

    final Optional<String> stdout;
    final String expectedFooterSubCmd;
    final Optional<String> expectedPartitionSize;
    final Optional<String> expectedAlgorithm;
    final ImmutableList<String> expectedFooterArgs;

    ParseAvbInfoCase(
        Optional<String> stdout,
        String expectedFooterSubCmd,
        Optional<String> expectedPartitionSize,
        Optional<String> expectedAlgorithm,
        ImmutableList<String> expectedFooterArgs) {
      this.stdout = stdout;
      this.expectedFooterSubCmd = expectedFooterSubCmd;
      this.expectedPartitionSize = expectedPartitionSize;
      this.expectedAlgorithm = expectedAlgorithm;
      this.expectedFooterArgs = expectedFooterArgs;
    }
  }

  @Test
  public void parseAvbInfoImage_parsesAllCases(@TestParameter ParseAvbInfoCase testCase) {
    AndroidFlashGkiDecorator.AvbImageInfo info =
        decorator.parseAvbInfoImage(testCase.stdout.orElse(null));

    assertThat(info.footerSubCmd).isEqualTo(testCase.expectedFooterSubCmd);
    assertThat(Optional.ofNullable(info.partitionSize)).isEqualTo(testCase.expectedPartitionSize);
    assertThat(Optional.ofNullable(info.algorithm)).isEqualTo(testCase.expectedAlgorithm);
    assertThat(info.footerArgs).containsExactlyElementsIn(testCase.expectedFooterArgs).inOrder();
  }

  @Test
  public void addHashFooters_fromDeviceImage_bootAndSystemDlkm() throws Exception {
    File otaToolsZip = new File("/path/to/otatools.zip");
    Path otaDestDir = stubOtaToolsExtracted(otaToolsZip);
    Path rsa2048KeyPath = otaDestDir.resolve("external/avb/test/data/testkey_rsa2048.pem");

    File deviceImageZip = new File("/path/to/device_image.zip");
    Path deviceImageDestDir = tempFolder.newFolder("device_image_extracted").toPath();
    Path deviceBootImg = deviceImageDestDir.resolve("boot.img");
    Path deviceSystemDlkmImg = deviceImageDestDir.resolve("system_dlkm.img");

    when(mockLocalFileUtil.createTempDir(tmpDir, "device_image.zip_"))
        .thenReturn(deviceImageDestDir);

    Path copiedBoot = stubTempImageCopy(tmpDir, "boot");
    Path copiedSystemDlkm = stubTempImageCopy(tmpDir, "system_dlkm");
    when(mockLocalFileUtil.isFileExist(rsa2048KeyPath)).thenReturn(true);
    when(mockLocalFileUtil.isFileExist(Path.of("/gki/boot.img"))).thenReturn(true);
    when(mockLocalFileUtil.isFileExist(Path.of("/gki/system_dlkm.img"))).thenReturn(true);
    when(mockLocalFileUtil.isFileExist(deviceBootImg)).thenReturn(false, true);
    when(mockLocalFileUtil.isFileExist(deviceSystemDlkmImg)).thenReturn(false, true);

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
            "");

    AndroidFlashGkiDecorator.FlashImages updated =
        decorator.addHashFooters(
            mockTestInfo,
            defaultAvbContextBuilder(otaDestDir).setDeviceImage(deviceImageZip).build(),
            AndroidFlashGkiDecorator.FlashImages.builder()
                .setGkiBootImage(new File("/gki/boot.img"))
                .setSystemDlkmImage(new File("/gki/system_dlkm.img"))
                .build());

    assertThat(updated.gkiBootImage()).isEqualTo(copiedBoot.toFile());
    assertThat(updated.systemDlkmImage()).hasValue(copiedSystemDlkm.toFile());
    List<Command> cmds = commandCaptor.getAllValues();
    assertThat(cmds).hasSize(4);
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
  }

  @Test
  public void addHashFooters_fromDeviceImageZip_extractsOnlyRequestedEntries() throws Exception {
    File otaToolsZip = new File("/path/to/otatools.zip");
    Path otaDestDir = stubOtaToolsExtracted(otaToolsZip);
    File deviceImageZip = new File("/path/to/device_image.zip");
    Path deviceImageDestDir = tempFolder.newFolder("device_image_extracted").toPath();
    Path deviceBootImg = deviceImageDestDir.resolve("boot.img");
    Path deviceSystemDlkmImg = deviceImageDestDir.resolve("system_dlkm.img");
    when(mockLocalFileUtil.createTempDir(tmpDir, "device_image.zip_"))
        .thenReturn(deviceImageDestDir);
    Path unusedBootCopy = stubTempImageCopy(tmpDir, "boot");
    Path unusedSystemDlkmCopy = stubTempImageCopy(tmpDir, "system_dlkm");
    when(mockLocalFileUtil.isFileExist(Path.of("/gki/boot.img"))).thenReturn(true);
    when(mockLocalFileUtil.isFileExist(Path.of("/gki/system_dlkm.img"))).thenReturn(true);
    when(mockLocalFileUtil.isFileExist(deviceBootImg)).thenReturn(false, true);
    when(mockLocalFileUtil.isFileExist(deviceSystemDlkmImg)).thenReturn(false, true);
    when(mockCommandExecutor.exec(any(Command.class))).thenReturn(FakeCommandResult.of("", "", 0));

    AndroidFlashGkiDecorator.FlashImages unused =
        decorator.addHashFooters(
            mockTestInfo,
            defaultAvbContextBuilder(otaDestDir).setDeviceImage(deviceImageZip).build(),
            AndroidFlashGkiDecorator.FlashImages.builder()
                .setGkiBootImage(new File("/gki/boot.img"))
                .setSystemDlkmImage(new File("/gki/system_dlkm.img"))
                .build());

    verify(mockLocalFileUtil, never()).unzipFile(deviceImageZip.toPath(), deviceImageDestDir);
    verify(mockLocalFileUtil)
        .unzipFile(deviceImageZip.toString(), "boot.img", deviceImageDestDir.toString());
    verify(mockLocalFileUtil)
        .unzipFile(deviceImageZip.toString(), "system_dlkm.img", deviceImageDestDir.toString());
  }

  @Test
  public void addAvbFooterToImage_fromDeviceImage_unsignedInfoImageFailureSkipsCleanly()
      throws Exception {
    File deviceImageDir = tempFolder.newFolder("device_images");
    Path deviceBootImg = deviceImageDir.toPath().resolve("boot.img");
    File inputBootImage = new File("/gki/boot.img");
    when(mockLocalFileUtil.isDirExist(deviceImageDir.getPath())).thenReturn(true);
    when(mockLocalFileUtil.isFileExist(deviceBootImg)).thenReturn(true);

    CommandFailureException mockFailure = Mockito.mock(CommandFailureException.class);
    when(mockFailure.result())
        .thenReturn(
            FakeCommandResult.of("", "Given image does not look like a vbmeta image.\n", 1));
    ArgumentCaptor<Command> commandCaptor = ArgumentCaptor.forClass(Command.class);
    when(mockCommandExecutor.exec(commandCaptor.capture())).thenThrow(mockFailure);

    File result =
        decorator.addAvbFooterToImage(
            mockTestInfo,
            defaultAvbContextBuilder().setDeviceImage(deviceImageDir).build(),
            "boot",
            inputBootImage);

    assertThat(result).isSameInstanceAs(inputBootImage);
    assertThat(commandCaptor.getAllValues()).hasSize(1);
    assertThat(commandCaptor.getValue().getArguments())
        .containsExactly("info_image", "--image", deviceBootImg.toString())
        .inOrder();
  }

  @Test
  public void addAvbFooterToImage_explicitBootKeyAndAlgorithm_overridesMiscInfo() throws Exception {
    File otaToolsZip = new File("/path/to/otatools.zip");
    Path otaDestDir = stubOtaToolsExtracted(otaToolsZip);
    Path explicitKeyPath = otaDestDir.resolve("explicit/boot_key.pem");
    Path miscInfoPath = Path.of("/path/to/misc_info.txt");
    Path copiedBoot = stubTempImageCopy(tmpDir, "boot");
    when(mockLocalFileUtil.isFileExist(explicitKeyPath)).thenReturn(true);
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
            mockTestInfo, avbContext, "boot", new File("/images/boot.img"));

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
  }

  @Test
  public void resolveAvbKeyPath_matchingBootAlgorithm_usesExplicitBootKey() throws Exception {
    File otaToolsZip = new File("/path/to/otatools.zip");
    Path otaDestDir = stubOtaToolsExtracted(otaToolsZip);
    Path explicitKeyPath = otaDestDir.resolve("explicit/boot_key.pem");
    when(mockLocalFileUtil.isFileExist(explicitKeyPath)).thenReturn(true);
    AndroidFlashGkiDecorator.AvbContext avbContext =
        defaultAvbContextBuilder(otaDestDir)
            .setBootImgKeyPath("explicit/boot_key.pem")
            .setBootImgAlgorithm("SHA256_RSA4096")
            .build();
    AndroidFlashGkiDecorator.AvbImageInfo dtboInfo = new AndroidFlashGkiDecorator.AvbImageInfo();
    dtboInfo.algorithm = "SHA256_RSA4096";

    String resolved = decorator.resolveAvbKeyPath(mockTestInfo, avbContext, "dtbo", dtboInfo);

    assertThat(resolved).isEqualTo(explicitKeyPath.toString());
  }

  @Test
  public void resolveAvbKeyPath_differentAlgorithm_fallsBackToAlgorithmDefaultKey()
      throws Exception {
    File otaToolsZip = new File("/path/to/otatools.zip");
    Path otaDestDir = stubOtaToolsExtracted(otaToolsZip);
    Path rsa8192DefaultKey = otaDestDir.resolve("external/avb/test/data/testkey_rsa8192.pem");
    when(mockLocalFileUtil.isFileExist(rsa8192DefaultKey)).thenReturn(true);
    AndroidFlashGkiDecorator.AvbContext avbContext =
        defaultAvbContextBuilder(otaDestDir)
            .setBootImgKeyPath("explicit/boot_key.pem")
            .setBootImgAlgorithm("SHA256_RSA4096")
            .build();
    AndroidFlashGkiDecorator.AvbImageInfo systemDlkmInfo =
        new AndroidFlashGkiDecorator.AvbImageInfo();
    systemDlkmInfo.algorithm = "SHA256_RSA8192";

    String resolved =
        decorator.resolveAvbKeyPath(mockTestInfo, avbContext, "system_dlkm", systemDlkmInfo);

    assertThat(resolved).isEqualTo(rsa8192DefaultKey.toString());
  }

  @Test
  public void createAvbContext_customImageKeyFile_resolvesKeysSeparatelyFromOtatoolsZip()
      throws Exception {
    File otaToolsZip = new File("/path/to/otatools.zip");
    File customKeysZip = new File("/path/to/custom_keys.zip");
    Path keysDestDir = tempFolder.newFolder("custom_keys_extracted").toPath();
    Path customKeyPath = keysDestDir.resolve("external/avb/test/data/testkey_rsa2048.pem");
    when(mockLocalFileUtil.createTempDir(tmpDir, "custom_keys.zip_")).thenReturn(keysDestDir);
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
  }

  enum DefaultAvbAlgorithmKeyCase {
    SHA256_RSA2048("external/avb/test/data/testkey_rsa2048.pem"),
    SHA256_RSA4096("external/avb/test/data/testkey_rsa4096.pem"),
    SHA256_RSA8192("external/avb/test/data/testkey_rsa8192.pem"),
    SHA256_MLDSA65("external/avb/test/data/testkey_mldsa65.pem"),
    SHA512_MLDSA87("external/avb/test/data/testkey_mldsa87.pem");

    final String expectedKeyRelativePath;

    DefaultAvbAlgorithmKeyCase(String expectedKeyRelativePath) {
      this.expectedKeyRelativePath = expectedKeyRelativePath;
    }
  }

  @Test
  public void resolveAvbKeyPath_defaultKeysForRsaAndMldsaAlgorithms(
      @TestParameter DefaultAvbAlgorithmKeyCase testCase) throws Exception {
    File otaToolsZip = new File("/path/to/otatools.zip");
    Path otaDestDir = stubOtaToolsExtracted(otaToolsZip);
    AndroidFlashGkiDecorator.AvbContext avbContext = defaultAvbContextBuilder(otaDestDir).build();
    Path expectedKey = otaDestDir.resolve(testCase.expectedKeyRelativePath);
    when(mockLocalFileUtil.isFileExist(expectedKey)).thenReturn(true);
    AndroidFlashGkiDecorator.AvbImageInfo avbInfo = new AndroidFlashGkiDecorator.AvbImageInfo();
    avbInfo.algorithm = testCase.name();

    assertThat(decorator.resolveAvbKeyPath(mockTestInfo, avbContext, "boot", avbInfo))
        .isEqualTo(expectedKey.toString());
  }

  @Test
  public void createAvbContext_singlePemImageKeyFile_reusesSamePemKeyForPartitions()
      throws Exception {
    Path singlePemKey = Files.writeString(tempFolder.newFile("single_key.pem").toPath(), "pem");
    AndroidFlashGkiDecorator realDecorator = createDecoratorWithRealLocalFileUtil();
    AndroidFlashGkiDecorator.AvbContext avbContext =
        realDecorator.createAvbContext(
            AndroidFlashGkiDecoratorSpec.newBuilder()
                .setOtatoolsZip("/path/to/otatools.zip")
                .setImageKeyFile(singlePemKey.toString())
                .setBootImageKeyPath("ignored/boot_key_typo.pem")
                .setBootImageAlgorithm("SHA256_RSA2048")
                .build());
    AndroidFlashGkiDecorator.AvbImageInfo bootInfo = new AndroidFlashGkiDecorator.AvbImageInfo();
    bootInfo.algorithm = "SHA256_RSA2048";
    AndroidFlashGkiDecorator.AvbImageInfo vendorDlkmInfo =
        new AndroidFlashGkiDecorator.AvbImageInfo();
    vendorDlkmInfo.algorithm = "SHA256_RSA4096";
    vendorDlkmInfo.keyPath = "ignored/vendor_dlkm_key.pem";

    String bootKeyPath =
        realDecorator.resolveAvbKeyPath(mockTestInfo, avbContext, "boot", bootInfo);
    String vendorDlkmKeyPath =
        realDecorator.resolveAvbKeyPath(mockTestInfo, avbContext, "vendor_dlkm", vendorDlkmInfo);

    assertThat(bootKeyPath).isEqualTo(singlePemKey.toString());
    assertThat(vendorDlkmKeyPath).isEqualTo(singlePemKey.toString());
  }

  @Test
  public void resolveAvbKeyPath_unknownAlgorithm_returnsNull() throws Exception {
    File keysDir = tempFolder.newFolder("unknown_algo_keys_dir");
    when(mockLocalFileUtil.isDirExist(keysDir.getPath())).thenReturn(true);
    AndroidFlashGkiDecorator.AvbContext avbContext =
        AndroidFlashGkiDecorator.AvbContext.builder().setImageKeyFile(keysDir).build();
    AndroidFlashGkiDecorator.AvbImageInfo avbInfo = new AndroidFlashGkiDecorator.AvbImageInfo();
    avbInfo.algorithm = "SHA256_UNKNOWN_ALGO";

    assertThat(decorator.resolveAvbKeyPath(mockTestInfo, avbContext, "boot", avbInfo)).isNull();
  }

  @Test
  public void readAvbFooterInfoFromInfoFile_missingFile_doesNotReadFile() throws Exception {
    Path missingMiscInfo = Path.of("/path/to/missing_misc_info.txt");
    when(mockLocalFileUtil.isFileExist(missingMiscInfo)).thenReturn(false);

    AndroidFlashGkiDecorator.AvbImageInfo unused =
        decorator.readAvbFooterInfoFromInfoFile(
            mockTestInfo,
            AndroidFlashGkiDecorator.AvbContext.builder()
                .setMiscInfoFile(missingMiscInfo.toFile())
                .build(),
            "boot");

    verify(mockLocalFileUtil, never()).readLineListFromFile(missingMiscInfo.toString());
  }

  @Test
  public void readAvbFooterInfoFromInfoFile_readError_returnsEmptyInfo() throws Exception {
    Path unreadableMiscInfo = Path.of("/path/to/unreadable_misc_info.txt");
    when(mockLocalFileUtil.isFileExist(unreadableMiscInfo)).thenReturn(true);
    when(mockLocalFileUtil.readLineListFromFile(unreadableMiscInfo.toString()))
        .thenThrow(
            new MobileHarnessException(
                BasicErrorId.LOCAL_FILE_READ_LINES_FROM_FILE, "permission denied"));

    AndroidFlashGkiDecorator.AvbImageInfo unreadableInfo =
        decorator.readAvbFooterInfoFromInfoFile(
            mockTestInfo,
            AndroidFlashGkiDecorator.AvbContext.builder()
                .setMiscInfoFile(unreadableMiscInfo.toFile())
                .build(),
            "boot");

    assertThat(unreadableInfo.footerArgs).isEmpty();
    assertThat(unreadableInfo.partitionSize).isNull();
  }

  @Test
  public void readAvbFooterInfoFromInfoFile_malformedLines_ignoresInvalidAndKeepsFirstDuplicate()
      throws Exception {
    Path edgeCaseMiscInfo = Path.of("/path/to/edge_case_misc_info.txt");
    stubMiscInfoFile(
        edgeCaseMiscInfo,
        ImmutableList.of(
            "# comment line without equals",
            "line_without_equals",
            "=missing_key",
            "  boot_size = 67108864  ",
            "boot_size=99999999",
            "avb_boot_add_hash_footer_args = --prop com.android.build.boot.key=val=extra"));

    AndroidFlashGkiDecorator.AvbImageInfo parsedInfo =
        decorator.readAvbFooterInfoFromInfoFile(
            mockTestInfo,
            AndroidFlashGkiDecorator.AvbContext.builder()
                .setMiscInfoFile(edgeCaseMiscInfo.toFile())
                .build(),
            "boot");

    assertThat(parsedInfo.partitionSize).isEqualTo("67108864");
    assertThat(parsedInfo.footerArgs)
        .containsExactly("--prop", "com.android.build.boot.key=val=extra")
        .inOrder();
  }

  @Test
  public void addAvbFooterToImage_missingSigningKey_signsUnsigned() throws Exception {
    Path miscInfoPath = Path.of("/path/to/misc_info.txt");
    Path copiedBoot = stubTempImageCopy(tmpDir, "boot");

    when(mockLocalFileUtil.isFileExist(Path.of("/images/boot.img"))).thenReturn(true);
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
            new File("/images/boot.img"));

    assertThat(result).isEqualTo(copiedBoot.toFile());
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

  enum MissingFooterMetadataCase {
    MISSING_FOOTER_ARGS("boot_size=67108864"),
    MISSING_PARTITION_SIZE(
        "avb_boot_add_hash_footer_args=--prop com.android.build.boot.os_version:16");

    final String miscInfoLine;

    MissingFooterMetadataCase(String miscInfoLine) {
      this.miscInfoLine = miscInfoLine;
    }
  }

  @Test
  public void addAvbFooterToImage_missingFooterMetadataForHashFooter_skipsCleanly(
      @TestParameter MissingFooterMetadataCase testCase) throws Exception {
    Path miscInfoPath = Path.of("/path/to/misc_info.txt");
    File inputBootImage = new File("/images/boot.img");
    stubMiscInfoFile(miscInfoPath, ImmutableList.of(testCase.miscInfoLine));

    File result =
        decorator.addAvbFooterToImage(
            mockTestInfo,
            defaultAvbContextBuilder().setMiscInfoFile(miscInfoPath.toFile()).build(),
            "boot",
            inputBootImage);

    assertThat(result).isSameInstanceAs(inputBootImage);
  }

  enum DisallowedAvbFooterArgsCase {
    SIGNING_HELPER(
        "boot",
        ImmutableList.of(
            "boot_size=67108864", "avb_boot_add_hash_footer_args=--signing_helper /bin/evil")),
    SIGNING_HELPER_WITH_FILES(
        "boot",
        ImmutableList.of(
            "boot_size=67108864",
            "avb_boot_add_hash_footer_args=--signing_helper_with_files=/bin/evil")),
    PREFIX_ABBREVIATION(
        "boot",
        ImmutableList.of(
            "boot_size=67108864", "avb_boot_add_hash_footer_args=--signing_h /bin/evil")),
    PROP_FROM_FILE(
        "boot",
        ImmutableList.of(
            "boot_size=67108864", "avb_boot_add_hash_footer_args=--prop_from_file k:/etc/passwd")),
    OUTPUT_VBMETA_IMAGE(
        "boot",
        ImmutableList.of(
            "boot_size=67108864", "avb_boot_add_hash_footer_args=--output_vbmeta_image /tmp/out")),
    IMAGE(
        "boot",
        ImmutableList.of(
            "boot_size=67108864", "avb_boot_add_hash_footer_args=--image /tmp/other.img")),
    KEY(
        "boot",
        ImmutableList.of(
            "boot_size=67108864", "avb_boot_add_hash_footer_args=--key /tmp/other.pem")),
    ALGORITHM(
        "boot",
        ImmutableList.of(
            "boot_size=67108864", "avb_boot_add_hash_footer_args=--algorithm SHA256_RSA2048")),
    HASHTREE_ONLY_FLAG_ON_HASH_FOOTER(
        "boot",
        ImmutableList.of("boot_size=67108864", "avb_boot_add_hash_footer_args=--block_size 4096")),
    HASHTREE_ONLY_BOOLEAN_FLAG_ON_HASH_FOOTER(
        "boot",
        ImmutableList.of("boot_size=67108864", "avb_boot_add_hash_footer_args=--no_hashtree")),
    MISSING_VALUE(
        "boot", ImmutableList.of("boot_size=67108864", "avb_boot_add_hash_footer_args=--prop")),
    FLAG_LIKE_VALUE(
        "boot",
        ImmutableList.of(
            "boot_size=67108864", "avb_boot_add_hash_footer_args=--prop --signing_helper")),
    EMPTY_EQUALS_VALUE(
        "boot", ImmutableList.of("boot_size=67108864", "avb_boot_add_hash_footer_args=--prop=")),
    VALUE_ON_BOOLEAN_FLAG(
        "system_dlkm",
        ImmutableList.of(
            "avb_system_dlkm_hashtree_enable=true",
            "avb_system_dlkm_add_hashtree_footer_args=--do_not_generate_fec=true"));

    final String partition;
    final ImmutableList<String> miscInfoLines;

    DisallowedAvbFooterArgsCase(String partition, ImmutableList<String> miscInfoLines) {
      this.partition = partition;
      this.miscInfoLines = miscInfoLines;
    }
  }

  @Test
  public void addAvbFooterToImage_disallowedOrMalformedFooterArgs_throws(
      @TestParameter DisallowedAvbFooterArgsCase testCase) throws Exception {
    Path miscInfoPath = Path.of("/path/to/misc_info.txt");
    Path imagePath = Path.of("/images/" + testCase.partition + ".img");
    stubMiscInfoFile(miscInfoPath, testCase.miscInfoLines);
    AndroidFlashGkiDecorator.AvbContext avbContext =
        defaultAvbContextBuilder().setMiscInfoFile(miscInfoPath.toFile()).build();

    MobileHarnessException exception =
        assertThrows(
            MobileHarnessException.class,
            () ->
                decorator.addAvbFooterToImage(
                    mockTestInfo, avbContext, testCase.partition, imagePath.toFile()));

    assertThat(exception.getErrorId())
        .isEqualTo(AndroidErrorId.ANDROID_FLASH_GKI_DECORATOR_INVALID_AVB_FOOTER_ARGS);
  }

  enum AllowedAvbFooterArgsCase {
    HASH_FOOTER(
        "boot",
        ImmutableList.of(
            "boot_size=67108864",
            "avb_boot_add_hash_footer_args=--prop com.android.build.boot.os_version:14"
                + " --hash_algorithm=sha256 --rollback_index 1 --use_persistent_digest"),
        ImmutableList.of("add_hash_footer"),
        ImmutableList.of(
            "--partition_size",
            "67108864",
            "--partition_name",
            "boot",
            "--prop",
            "com.android.build.boot.os_version:14",
            "--hash_algorithm=sha256",
            "--rollback_index",
            "1",
            "--use_persistent_digest")),
    HASHTREE_FOOTER(
        "system_dlkm",
        ImmutableList.of(
            "avb_system_dlkm_hashtree_enable=true",
            "avb_system_dlkm_add_hashtree_footer_args=--fec_num_roots 2 --block_size=4096"
                + " --do_not_generate_fec"),
        ImmutableList.of("add_hashtree_footer", "--do_not_generate_fec"),
        ImmutableList.of(
            "--partition_name",
            "system_dlkm",
            "--fec_num_roots",
            "2",
            "--block_size=4096",
            "--do_not_generate_fec"));

    final String partition;
    final ImmutableList<String> miscInfoLines;
    final ImmutableList<String> leadingArgs;
    final ImmutableList<String> trailingArgs;

    AllowedAvbFooterArgsCase(
        String partition,
        ImmutableList<String> miscInfoLines,
        ImmutableList<String> leadingArgs,
        ImmutableList<String> trailingArgs) {
      this.partition = partition;
      this.miscInfoLines = miscInfoLines;
      this.leadingArgs = leadingArgs;
      this.trailingArgs = trailingArgs;
    }
  }

  @Test
  public void addAvbFooterToImage_allowedFooterArgs_forwardsToAvbtool(
      @TestParameter AllowedAvbFooterArgsCase testCase) throws Exception {
    Path miscInfoPath = Path.of("/path/to/misc_info.txt");
    Path imagePath = Path.of("/images/" + testCase.partition + ".img");
    Path copiedPath = stubTempImageCopy(tmpDir, testCase.partition);
    when(mockLocalFileUtil.isFileExist(imagePath)).thenReturn(true);
    stubMiscInfoFile(miscInfoPath, testCase.miscInfoLines);
    ArgumentCaptor<Command> commandCaptor = captureAvbCommands();

    File result =
        decorator.addAvbFooterToImage(
            mockTestInfo,
            defaultAvbContextBuilder().setMiscInfoFile(miscInfoPath.toFile()).build(),
            testCase.partition,
            imagePath.toFile());

    assertThat(result).isEqualTo(copiedPath.toFile());
    ImmutableList<String> expectedArgs =
        ImmutableList.<String>builder()
            .addAll(testCase.leadingArgs)
            .add("--image", copiedPath.toString())
            .addAll(testCase.trailingArgs)
            .build();
    assertThat(commandCaptor.getValue().getArguments())
        .containsExactlyElementsIn(expectedArgs)
        .inOrder();
  }

  private record CopySourceFixture(Path inputImage, Path immutableSource, String expectedContent) {}

  enum CopySourceKind {
    SYMLINK_OUTSIDE_TMP {
      @Override
      CopySourceFixture create(Path avbTmpDir, Path cacheDir) throws IOException {
        Path cachedBoot = Files.writeString(cacheDir.resolve("boot.img"), "original-cache-bytes");
        Files.setPosixFilePermissions(cachedBoot, PosixFilePermissions.fromString("r--r--r--"));
        Path symlinkBoot = Files.createSymbolicLink(cacheDir.resolve("boot_link.img"), cachedBoot);
        return new CopySourceFixture(symlinkBoot, cachedBoot, "original-cache-bytes");
      }
    },
    HARDLINK_OUTSIDE_TMP {
      @Override
      CopySourceFixture create(Path avbTmpDir, Path cacheDir) throws IOException {
        Path hardLinkTarget =
            Files.writeString(cacheDir.resolve("hardlink_target.img"), "hardlink-cache-bytes");
        Files.setPosixFilePermissions(hardLinkTarget, PosixFilePermissions.fromString("r--r--r--"));
        Path hardLinkBoot = Files.createLink(cacheDir.resolve("boot_hardlink.img"), hardLinkTarget);
        return new CopySourceFixture(hardLinkBoot, hardLinkTarget, "hardlink-cache-bytes");
      }
    },
    ESCAPING_DIR_SYMLINK_IN_TMP {
      @Override
      CopySourceFixture create(Path avbTmpDir, Path cacheDir) throws IOException {
        Path cachedBoot = Files.writeString(cacheDir.resolve("boot.img"), "original-cache-bytes");
        Files.setPosixFilePermissions(cachedBoot, PosixFilePermissions.fromString("r--r--r--"));
        Path escapingDirLink = Files.createSymbolicLink(avbTmpDir.resolve("escape_dir"), cacheDir);
        return new CopySourceFixture(
            escapingDirLink.resolve("boot.img"), cachedBoot, "original-cache-bytes");
      }
    },
    HARDLINK_IN_TMP {
      @Override
      CopySourceFixture create(Path avbTmpDir, Path cacheDir) throws IOException {
        Path hardLinkTarget =
            Files.writeString(cacheDir.resolve("hardlink_target.img"), "hardlink-cache-bytes");
        Files.setPosixFilePermissions(hardLinkTarget, PosixFilePermissions.fromString("r--r--r--"));
        Path hardLinkedInTmp =
            Files.createLink(avbTmpDir.resolve("in_tmp_hardlink.img"), hardLinkTarget);
        return new CopySourceFixture(hardLinkedInTmp, hardLinkTarget, "hardlink-cache-bytes");
      }
    },
    SYMLINK_IN_TMP {
      @Override
      CopySourceFixture create(Path avbTmpDir, Path cacheDir) throws IOException {
        Path inTmpTarget =
            Files.writeString(avbTmpDir.resolve("in_tmp_target.img"), "in-tmp-target-bytes");
        Files.setPosixFilePermissions(inTmpTarget, PosixFilePermissions.fromString("r--r--r--"));
        Path inTmpSymlink =
            Files.createSymbolicLink(avbTmpDir.resolve("in_tmp_symlink.img"), inTmpTarget);
        return new CopySourceFixture(inTmpSymlink, inTmpTarget, "in-tmp-target-bytes");
      }
    };

    abstract CopySourceFixture create(Path avbTmpDir, Path cacheDir) throws IOException;
  }

  @Test
  public void addAvbFooterToImage_readOnlyCacheSource_copiesToWritableTempAndLeavesOriginalIntact(
      @TestParameter CopySourceKind sourceKind) throws Exception {
    Path avbTmpDir = tempFolder.newFolder("avb_tmp").toPath();
    when(mockTestInfo.getTmpFileDir()).thenReturn(avbTmpDir.toString());
    Path cacheDir = tempFolder.newFolder("read_only_cache").toPath();
    CopySourceFixture fixture = sourceKind.create(avbTmpDir, cacheDir);
    Path avbtoolPath = Files.writeString(tempFolder.newFile("avbtool").toPath(), "avbtool");
    Path miscInfoPath =
        Files.writeString(
            tempFolder.newFile("misc_info.txt").toPath(),
            "boot_size=67108864\navb_boot_add_hash_footer_args=--prop os:16\n");
    AtomicReference<Path> capturedSignedPath = new AtomicReference<>();
    AtomicReference<String> capturedPreSignContent = new AtomicReference<>();
    AtomicBoolean capturedWritable = new AtomicBoolean(false);
    when(mockCommandExecutor.exec(any(Command.class)))
        .thenAnswer(invocation -> {
          Command cmd = invocation.getArgument(0);
          int imageIdx = cmd.getArguments().indexOf("--image");
          Path targetImage = Path.of(cmd.getArguments().get(imageIdx + 1));
          capturedSignedPath.set(targetImage);
          capturedPreSignContent.set(Files.readString(targetImage));
          capturedWritable.set(Files.isWritable(targetImage));
          Files.writeString(targetImage, "signed-copy-bytes");
          return FakeCommandResult.of("", "", 0);
        });
    AndroidFlashGkiDecorator realDecorator = createDecoratorWithRealLocalFileUtil();
    AndroidFlashGkiDecorator.AvbContext avbContext =
        AndroidFlashGkiDecorator.AvbContext.builder()
            .setOtaToolsZip(new File("/path/to/otatools.zip"))
            .setAvbtool(avbtoolPath.toFile())
            .setMiscInfoFile(miscInfoPath.toFile())
            .build();

    File signedFile =
        realDecorator.addAvbFooterToImage(
            mockTestInfo, avbContext, "boot", fixture.inputImage().toFile());

    assertThat(capturedWritable.get()).isTrue();
    assertThat(capturedPreSignContent.get()).isEqualTo(fixture.expectedContent());
    assertThat(signedFile.toPath()).isEqualTo(capturedSignedPath.get());
    assertThat(signedFile.toPath().startsWith(avbTmpDir)).isTrue();
    assertThat(signedFile.toPath()).isNotEqualTo(fixture.inputImage());
    assertThat(signedFile.toPath()).isNotEqualTo(fixture.immutableSource());
    assertThat(Files.readString(signedFile.toPath())).isEqualTo("signed-copy-bytes");
    assertThat(Files.readString(fixture.inputImage())).isEqualTo(fixture.expectedContent());
    assertThat(Files.readString(fixture.immutableSource())).isEqualTo(fixture.expectedContent());
  }

  @Test
  public void addAvbFooterToImage_regularSingleLinkFileInTmpDir_signsInPlace() throws Exception {
    Path avbTmpDir = tempFolder.newFolder("avb_tmp_in_place").toPath();
    when(mockTestInfo.getTmpFileDir()).thenReturn(avbTmpDir.toString());
    Path tmpImage = Files.writeString(avbTmpDir.resolve("in_tmp_boot.img"), "in-tmp-bytes");
    Files.setPosixFilePermissions(tmpImage, PosixFilePermissions.fromString("r--r--r--"));
    Path avbtoolPath = Files.writeString(tempFolder.newFile("avbtool_in_place").toPath(), "avb");
    Path miscInfoPath =
        Files.writeString(
            tempFolder.newFile("misc_info_in_place.txt").toPath(),
            "boot_size=67108864\navb_boot_add_hash_footer_args=--prop os:16\n");
    when(mockCommandExecutor.exec(any(Command.class)))
        .thenAnswer(invocation -> {
          Command cmd = invocation.getArgument(0);
          int imageIdx = cmd.getArguments().indexOf("--image");
          Path targetImage = Path.of(cmd.getArguments().get(imageIdx + 1));
          Files.writeString(targetImage, "signed-copy-bytes");
          return FakeCommandResult.of("", "", 0);
        });
    AndroidFlashGkiDecorator realDecorator = createDecoratorWithRealLocalFileUtil();
    AndroidFlashGkiDecorator.AvbContext avbContext =
        AndroidFlashGkiDecorator.AvbContext.builder()
            .setOtaToolsZip(new File("/path/to/otatools.zip"))
            .setAvbtool(avbtoolPath.toFile())
            .setMiscInfoFile(miscInfoPath.toFile())
            .build();

    File signedInPlace =
        realDecorator.addAvbFooterToImage(mockTestInfo, avbContext, "boot", tmpImage.toFile());

    assertThat(signedInPlace).isEqualTo(tmpImage.toFile());
    assertThat(Files.readString(tmpImage)).isEqualTo("signed-copy-bytes");
  }

  @Test
  public void addAvbFooterToImage_missingSource_throwsFileNotFound() throws Exception {
    Path avbTmpDir = tempFolder.newFolder("avb_missing_src").toPath();
    when(mockTestInfo.getTmpFileDir()).thenReturn(avbTmpDir.toString());
    Path missingBoot = avbTmpDir.resolve("missing_boot.img");
    Path miscInfoPath =
        Files.writeString(
            tempFolder.newFile("misc_info_missing_src.txt").toPath(),
            "boot_size=67108864\navb_boot_add_hash_footer_args=--prop os:16\n");
    AndroidFlashGkiDecorator realDecorator = createDecoratorWithRealLocalFileUtil();
    AndroidFlashGkiDecorator.AvbContext avbContext =
        AndroidFlashGkiDecorator.AvbContext.builder()
            .setMiscInfoFile(miscInfoPath.toFile())
            .build();

    MobileHarnessException exception =
        assertThrows(
            MobileHarnessException.class,
            () ->
                realDecorator.addAvbFooterToImage(
                    mockTestInfo, avbContext, "boot", missingBoot.toFile()));

    assertThat(exception.getErrorId())
        .isEqualTo(AndroidErrorId.ANDROID_FLASH_GKI_DECORATOR_FILE_NOT_FOUND);
  }

  @Test
  public void resolveAvbKeyPath_missingExplicitBootImageKeyPath_throwsFileNotFound(
      @TestParameter({"boot", "dtbo"}) String partition) throws Exception {
    File keysDir = tempFolder.newFolder("explicit_keys_dir");
    AndroidFlashGkiDecorator realDecorator = createDecoratorWithRealLocalFileUtil();
    AndroidFlashGkiDecorator.AvbImageInfo avbInfo = new AndroidFlashGkiDecorator.AvbImageInfo();
    avbInfo.algorithm = "SHA256_RSA4096";
    AndroidFlashGkiDecorator.AvbContext missingKeyContext =
        AndroidFlashGkiDecorator.AvbContext.builder()
            .setImageKeyFile(keysDir)
            .setBootImgKeyPath("missing/boot_key.pem")
            .setBootImgAlgorithm("SHA256_RSA4096")
            .build();

    MobileHarnessException missingException =
        assertThrows(
            MobileHarnessException.class,
            () ->
                realDecorator.resolveAvbKeyPath(
                    mockTestInfo, missingKeyContext, partition, avbInfo));

    assertThat(missingException.getErrorId())
        .isEqualTo(AndroidErrorId.ANDROID_FLASH_GKI_DECORATOR_FILE_NOT_FOUND);
  }

  @Test
  public void resolveAvbKeyPath_bootAbsent_lazilyLoadsBootAlgorithmFromMiscInfo() throws Exception {
    File keysDir = tempFolder.newFolder("keys_dir_misc");
    Path bootOverrideKey = keysDir.toPath().resolve("override/boot_key.pem");
    Path miscInfoPath = Path.of("/path/to/misc_info.txt");
    when(mockLocalFileUtil.isDirExist(keysDir.getPath())).thenReturn(true);
    when(mockLocalFileUtil.isFileExist(bootOverrideKey)).thenReturn(true);
    stubMiscInfoFile(miscInfoPath, ImmutableList.of("avb_boot_algorithm=SHA256_RSA2048"));
    AndroidFlashGkiDecorator.AvbContext avbContext =
        AndroidFlashGkiDecorator.AvbContext.builder()
            .setImageKeyFile(keysDir)
            .setBootImgKeyPath("override/boot_key.pem")
            .setMiscInfoFile(miscInfoPath.toFile())
            .build();
    AndroidFlashGkiDecorator.AvbImageInfo dtboInfo = new AndroidFlashGkiDecorator.AvbImageInfo();
    dtboInfo.algorithm = "SHA256_RSA2048";

    String resolved = decorator.resolveAvbKeyPath(mockTestInfo, avbContext, "dtbo", dtboInfo);

    assertThat(resolved).isEqualTo(bootOverrideKey.toString());
  }

  @Test
  public void resolveAvbKeyPath_bootAbsent_lazilyLoadsBootAlgorithmFromDeviceImage()
      throws Exception {
    File keysDir = tempFolder.newFolder("keys_dir_device");
    Path bootOverrideKey = keysDir.toPath().resolve("override/boot_key.pem");
    File deviceDir = tempFolder.newFolder("device_images");
    Path deviceBootImg = deviceDir.toPath().resolve("boot.img");
    Path avbtoolPath = Path.of("/path/to/bin/avbtool");
    when(mockLocalFileUtil.isDirExist(keysDir.getPath())).thenReturn(true);
    when(mockLocalFileUtil.isFileExist(bootOverrideKey)).thenReturn(true);
    when(mockLocalFileUtil.isDirExist(deviceDir.getPath())).thenReturn(true);
    when(mockLocalFileUtil.isFileExist(deviceBootImg)).thenReturn(true);
    ArgumentCaptor<Command> commandCaptor =
        captureAvbCommands("Algorithm:                SHA256_RSA2048\n");
    AndroidFlashGkiDecorator.AvbContext avbContext =
        AndroidFlashGkiDecorator.AvbContext.builder()
            .setImageKeyFile(keysDir)
            .setBootImgKeyPath("override/boot_key.pem")
            .setDeviceImage(deviceDir)
            .setAvbtool(avbtoolPath.toFile())
            .build();
    AndroidFlashGkiDecorator.AvbImageInfo dtboInfo = new AndroidFlashGkiDecorator.AvbImageInfo();
    dtboInfo.algorithm = "SHA256_RSA2048";

    String resolved = decorator.resolveAvbKeyPath(mockTestInfo, avbContext, "dtbo", dtboInfo);

    assertThat(resolved).isEqualTo(bootOverrideKey.toString());
    assertThat(commandCaptor.getAllValues()).hasSize(1);
    assertThat(commandCaptor.getValue().getArguments())
        .containsExactly("info_image", "--image", deviceBootImg.toString())
        .inOrder();
  }

  @Test
  public void createAvbContext_emptyBootOverrides_doNotMaskMiscInfoOrFallback() {
    AndroidFlashGkiDecorator.AvbContext avbContext =
        decorator.createAvbContext(
            AndroidFlashGkiDecoratorSpec.newBuilder()
                .setBootImageKeyPath("")
                .setBootImageAlgorithm("")
                .build());

    assertThat(avbContext.bootImgKeyPath).isNull();
    assertThat(avbContext.bootImgAlgorithm).isNull();
  }

  @Test
  public void addHashFooters_fromDeviceImage_missingFirstPartitionReusesExtractTempDir()
      throws Exception {
    File otaToolsZip = new File("/path/to/otatools.zip");
    Path otaDestDir = stubOtaToolsExtracted(otaToolsZip);
    Path rsa4096KeyPath = otaDestDir.resolve("external/avb/test/data/testkey_rsa4096.pem");
    File deviceImageZip = new File("/path/to/device_image.zip");
    Path deviceImageDestDir = tempFolder.newFolder("device_image_extracted").toPath();
    Path deviceVendorDlkmImg = deviceImageDestDir.resolve("vendor_dlkm.img");
    Path unusedVendorDlkmCopy = stubTempImageCopy(tmpDir, "vendor_dlkm");
    File bootImg = new File("/gki/boot.img");
    when(mockLocalFileUtil.createTempDir(tmpDir, "device_image.zip_"))
        .thenReturn(deviceImageDestDir);
    when(mockLocalFileUtil.unzipFile(
            deviceImageZip.toString(), "boot.img", deviceImageDestDir.toString()))
        .thenThrow(
            new MobileHarnessException(
                BasicErrorId.LOCAL_FILE_UNZIP_FILENAME_NOT_MATCHED, "filename not matched"));
    when(mockLocalFileUtil.isFileExist(deviceVendorDlkmImg)).thenReturn(false, true);
    when(mockLocalFileUtil.isFileExist(Path.of("/gki/vendor_dlkm.img"))).thenReturn(true);
    when(mockLocalFileUtil.isFileExist(rsa4096KeyPath)).thenReturn(true);
    ArgumentCaptor<Command> unusedCommands =
        captureAvbCommands(
            """
            Image size:              16777216 bytes
            Algorithm:               SHA256_RSA4096
                Hashtree descriptor:
                  Hash Algorithm:        sha256
            """,
            "");

    AndroidFlashGkiDecorator.FlashImages unused =
        decorator.addHashFooters(
            mockTestInfo,
            defaultAvbContextBuilder(otaDestDir).setDeviceImage(deviceImageZip).build(),
            AndroidFlashGkiDecorator.FlashImages.builder()
                .setGkiBootImage(bootImg)
                .setVendorDlkmImage(new File("/gki/vendor_dlkm.img"))
                .build());

    verify(mockLocalFileUtil, times(1)).createTempDir(tmpDir, "device_image.zip_");
  }

  @Test
  public void addAvbFooterToImage_missingEntryInDeviceImageZip_skipsCleanly() throws Exception {
    File deviceImageZip = new File("/path/to/device_image.zip");
    Path deviceImageDestDir = tempFolder.newFolder("device_image_missing_entry").toPath();
    File inputBootImage = new File("/gki/boot.img");
    when(mockLocalFileUtil.createTempDir(tmpDir, "device_image.zip_"))
        .thenReturn(deviceImageDestDir);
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
            inputBootImage);

    assertThat(result).isSameInstanceAs(inputBootImage);
  }

  @Test
  public void addAvbFooterToImage_missingEntryInDeviceImageDir_skipsCleanly() throws Exception {
    File deviceImageDir = tempFolder.newFolder("device_image_missing_entry_dir");
    File inputBootImage = new File("/gki/boot.img");
    AndroidFlashGkiDecorator realDecorator = createDecoratorWithRealLocalFileUtil();

    File result =
        realDecorator.addAvbFooterToImage(
            mockTestInfo,
            AndroidFlashGkiDecorator.AvbContext.builder().setDeviceImage(deviceImageDir).build(),
            "boot",
            inputBootImage);

    assertThat(result).isSameInstanceAs(inputBootImage);
  }

  @Test
  public void addAvbFooterToImage_nonDirectoryNonZipDeviceImage_skipsCleanly() throws Exception {
    File regularDeviceImage = new File("/path/to/single_boot.img");
    File inputBootImage = new File("/gki/boot.img");

    File result =
        decorator.addAvbFooterToImage(
            mockTestInfo,
            defaultAvbContextBuilder().setDeviceImage(regularDeviceImage).build(),
            "boot",
            inputBootImage);

    assertThat(result).isSameInstanceAs(inputBootImage);
  }

  @Test
  public void addAvbFooterToImage_corruptDeviceImageZip_throwsUnzipError() throws Exception {
    File deviceImageZip = new File("/path/to/device_image.zip");
    Path deviceImageDestDir = tempFolder.newFolder("device_image_extracted").toPath();
    when(mockLocalFileUtil.createTempDir(tmpDir, "device_image.zip_"))
        .thenReturn(deviceImageDestDir);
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
            () -> decorator.addAvbFooterToImage(mockTestInfo, avbContext, "boot", bootImage));

    assertThat(exception.getErrorId())
        .isEqualTo(BasicErrorId.LOCAL_FILE_UNZIP_PARTICULAR_FILES_ERROR);
  }

  @Test
  public void addAvbFooterToImage_escapingSymlinkInDeviceImageExtractDir_throwsPathEscape()
      throws Exception {
    Path tmpRoot = tempFolder.newFolder("device_img_tmp").toPath();
    when(mockTestInfo.getTmpFileDir()).thenReturn(tmpRoot.toString());

    File deviceImageZip = new File("/path/to/device_image.zip");
    Path deviceImageDestDir = tempFolder.newFolder("device_image_extracted").toPath();
    Path outsideSecret = Files.writeString(tempFolder.newFile("secret_boot.img").toPath(), "bad");
    Files.createSymbolicLink(deviceImageDestDir.resolve("boot.img"), outsideSecret);
    Path avbtoolPath = Files.writeString(tempFolder.newFile("avbtool_symlink").toPath(), "avbtool");

    LocalFileUtil spyLocalFileUtil = Mockito.spy(new LocalFileUtil());
    Mockito.doReturn(deviceImageDestDir)
        .when(spyLocalFileUtil)
        .createTempDir(tmpRoot, "device_image.zip_");
    AndroidFlashGkiDecorator realDecorator = createDecoratorWithLocalFileUtil(spyLocalFileUtil);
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
                    mockTestInfo, avbContext, "boot", new File("/gki/boot.img")));

    assertThat(exception.getErrorId()).isEqualTo(AndroidErrorId.ANDROID_GKI_ARTIFACT_PATH_ESCAPE);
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
            .setUpdateVbmetaImage(false)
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

  enum PrimaryVbmetaSlotCase {
    SLOT_A("_a\n", "/dev/block/by-name/vbmeta_a"),
    NO_SLOT_SUFFIX("", "/dev/block/by-name/vbmeta");

    final String slotSuffixProperty;
    final String primaryPath;

    PrimaryVbmetaSlotCase(String slotSuffixProperty, String primaryPath) {
      this.slotSuffixProperty = slotSuffixProperty;
      this.primaryPath = primaryPath;
    }
  }

  @Test
  public void pullVbmetaFromAdb_primaryPathExists_pullsResolvedBlockDevice(
      @TestParameter PrimaryVbmetaSlotCase testCase) throws Exception {
    File destFile = new File("/tmp/dir/vbmeta.img");
    when(mockAndroidAdbUtil.getProperty(TEST_DEVICE_ID, ImmutableList.of("ro.boot.slot_suffix")))
        .thenReturn(testCase.slotSuffixProperty);
    when(mockAndroidFileUtil.isFileOrDirExisted(TEST_DEVICE_ID, testCase.primaryPath))
        .thenReturn(true);
    when(mockLocalFileUtil.isFileExist(destFile.toPath())).thenReturn(true);
    when(mockLocalFileUtil.getFileSize(destFile.toPath())).thenReturn(4096L);

    decorator.pullVbmetaFromAdb(mockTestInfo, TEST_DEVICE_ID, destFile);

    verify(mockAndroidFileUtil)
        .pull(TEST_DEVICE_ID, testCase.primaryPath, destFile.getAbsolutePath());
    verify(mockAdb, never()).runShellWithRetry(any(), any());
    verify(mockAndroidFileUtil, never()).removeFiles(any(), any());
  }

  @Test
  public void pullVbmetaFromAdb_primaryMissing_fallsBackToBootdevicePath() throws Exception {
    File destFile = new File("/tmp/dir/vbmeta.img");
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
    verify(mockAndroidFileUtil, never()).removeFiles(any(), any());
  }

  @Test
  public void pullVbmetaFromAdb_directPullFails_fallsBackToDdAndCleansUpTempDump()
      throws Exception {
    File destFile = new File("/tmp/dir/vbmeta.img");
    String mktempPath = "/data/local/tmp/vbmeta_adb_dump.abc123";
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

  enum TempDumpFailureMode {
    DD_FAILURE {
      @Override
      void stubFailure(
          Adb mockAdb, AndroidFileUtil mockAndroidFileUtil, String mktempPath, File destFile)
          throws MobileHarnessException, InterruptedException {
        when(mockAdb.runShellWithRetry(
                TEST_DEVICE_ID, "dd if=/dev/block/by-name/vbmeta_a of=" + mktempPath + " bs=4096"))
            .thenThrow(
                new MobileHarnessException(
                    AndroidErrorId.ANDROID_ADB_SYNC_CMD_EXECUTION_FAILURE, "dd failed"));
      }
    },
    TEMP_PULL_FAILURE {
      @Override
      void stubFailure(
          Adb mockAdb, AndroidFileUtil mockAndroidFileUtil, String mktempPath, File destFile)
          throws MobileHarnessException, InterruptedException {
        when(mockAndroidFileUtil.pull(TEST_DEVICE_ID, mktempPath, destFile.getAbsolutePath()))
            .thenThrow(
                new MobileHarnessException(
                    AndroidErrorId.ANDROID_FILE_UTIL_PULL_FILE_ERROR, "dump pull failed"));
      }
    };

    abstract void stubFailure(
        Adb mockAdb, AndroidFileUtil mockAndroidFileUtil, String mktempPath, File destFile)
        throws MobileHarnessException, InterruptedException;
  }

  @Test
  public void pullVbmetaFromAdb_ddFailure_throwsPullVbmetaError() throws Exception {
    File destFile = new File("/tmp/dir/vbmeta.img");
    String mktempPath = "/data/local/tmp/vbmeta_adb_dump.abc123";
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
    TempDumpFailureMode.DD_FAILURE.stubFailure(mockAdb, mockAndroidFileUtil, mktempPath, destFile);
    when(mockLocalFileUtil.isFileExist(destFile.toPath())).thenReturn(true);
    when(mockLocalFileUtil.getFileSize(destFile.toPath())).thenReturn(4096L);

    MobileHarnessException exception =
        assertThrows(
            MobileHarnessException.class,
            () -> decorator.pullVbmetaFromAdb(mockTestInfo, TEST_DEVICE_ID, destFile));

    assertThat(exception.getErrorId())
        .isEqualTo(AndroidErrorId.ANDROID_FLASH_GKI_DECORATOR_PULL_VBMETA_ERROR);
  }

  @Test
  public void pullVbmetaFromAdb_tempPullFailure_throwsPullVbmetaError() throws Exception {
    File destFile = new File("/tmp/dir/vbmeta.img");
    String mktempPath = "/data/local/tmp/vbmeta_adb_dump.abc123";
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
    TempDumpFailureMode.TEMP_PULL_FAILURE.stubFailure(
        mockAdb, mockAndroidFileUtil, mktempPath, destFile);

    MobileHarnessException exception =
        assertThrows(
            MobileHarnessException.class,
            () -> decorator.pullVbmetaFromAdb(mockTestInfo, TEST_DEVICE_ID, destFile));

    assertThat(exception.getErrorId())
        .isEqualTo(AndroidErrorId.ANDROID_FLASH_GKI_DECORATOR_PULL_VBMETA_ERROR);
  }

  @Test
  public void pullVbmetaFromAdb_ddOrTempPullFailure_cleansUpTempDumpInFinally(
      @TestParameter TempDumpFailureMode failureMode) throws Exception {
    File destFile = new File("/tmp/dir/vbmeta.img");
    String mktempPath = "/data/local/tmp/vbmeta_adb_dump.abc123";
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
    failureMode.stubFailure(mockAdb, mockAndroidFileUtil, mktempPath, destFile);

    assertThrows(
        MobileHarnessException.class,
        () -> decorator.pullVbmetaFromAdb(mockTestInfo, TEST_DEVICE_ID, destFile));

    verify(mockAndroidFileUtil).removeFiles(TEST_DEVICE_ID, mktempPath);
  }

  @Test
  public void pullVbmetaFromAdb_becomeRootFalse_throwsPullVbmetaError() throws Exception {
    File destFile = new File("/tmp/dir/vbmeta.img");
    when(mockAndroidSystemStateUtil.becomeRoot(TEST_DEVICE_ID)).thenReturn(false);
    when(mockLocalFileUtil.isFileExist(destFile.toPath())).thenReturn(true);
    when(mockLocalFileUtil.getFileSize(destFile.toPath())).thenReturn(4096L);

    MobileHarnessException exception =
        assertThrows(
            MobileHarnessException.class,
            () -> decorator.pullVbmetaFromAdb(mockTestInfo, TEST_DEVICE_ID, destFile));

    assertThat(exception.getErrorId())
        .isEqualTo(AndroidErrorId.ANDROID_FLASH_GKI_DECORATOR_PULL_VBMETA_ERROR);
  }

  @Test
  public void updateVbmetaPartitionDescriptor_writesDistinctOutputCopiesBackAndCleansUp()
      throws Exception {
    File avbtool = new File("/tmp/dir/otatools.zip_zip/bin/avbtool");
    File vbmetaImg = new File("/tmp/dir/vbmeta.img");
    File partitionImg = new File("/tmp/dir/boot.img");
    File keyFile = new File("/tmp/dir/otatools.zip_zip/external/avb/test/data/testkey_rsa4096.pem");
    Path updatedVbmetaPath = Path.of("/tmp/dir/vbmeta_updated_123.img");

    when(mockLocalFileUtil.createTempFile(tmpDir, "vbmeta_updated_", ".img"))
        .thenReturn(updatedVbmetaPath);
    when(mockLocalFileUtil.isFileExist(updatedVbmetaPath)).thenReturn(true);
    when(mockLocalFileUtil.getFileSize(updatedVbmetaPath)).thenReturn(8192L);
    ArgumentCaptor<Command> commandCaptor = captureAvbCommands();

    decorator.updateVbmetaPartitionDescriptor(
        mockTestInfo, avbtool, vbmetaImg, partitionImg, keyFile, "SHA256_RSA4096");

    Command cmd = commandCaptor.getValue();
    assertThat(cmd.getExecutable()).isEqualTo(avbtool.getAbsolutePath());
    assertThat(cmd.getRedirectStderr()).hasValue(false);
    ImmutableList<String> args = cmd.getArguments();
    assertThat(args)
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
    verify(mockLocalFileUtil).copyFileOrDir(updatedVbmetaPath, vbmetaImg.toPath());
    verify(mockLocalFileUtil).removeFileOrDir(updatedVbmetaPath);
  }

  @Test
  public void updateVbmetaPartitionDescriptor_commandFailure_throwsUpdateVbmetaError()
      throws Exception {
    File avbtool = new File("/tmp/dir/otatools.zip_zip/bin/avbtool");
    File vbmetaImg = new File("/tmp/dir/vbmeta.img");
    File partitionImg = new File("/tmp/dir/boot.img");
    File keyFile = new File("/tmp/dir/testkey_rsa4096.pem");
    Path updatedVbmetaPath = Path.of("/tmp/dir/vbmeta_updated_fail.img");

    when(mockLocalFileUtil.createTempFile(tmpDir, "vbmeta_updated_", ".img"))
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
  }

  @Test
  public void updateVbmetaPartitionDescriptor_noMatchingDescriptorStderr_skipsCleanlyAndCleansUp()
      throws Exception {
    File avbtool = new File("/tmp/dir/otatools.zip_zip/bin/avbtool");
    File vbmetaImg = new File("/tmp/dir/vbmeta.img");
    File partitionImg = new File("/tmp/dir/dtbo.img");
    File keyFile = new File("/tmp/dir/testkey_rsa4096.pem");
    Path updatedVbmetaPath = Path.of("/tmp/dir/vbmeta_updated_skip.img");

    when(mockLocalFileUtil.createTempFile(tmpDir, "vbmeta_updated_", ".img"))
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
  }

  @Test
  public void updateVbmetaPartitionDescriptor_emptyOutput_throwsUpdateVbmetaError()
      throws Exception {
    File avbtool = new File("/tmp/dir/otatools.zip_zip/bin/avbtool");
    File vbmetaImg = new File("/tmp/dir/vbmeta.img");
    File partitionImg = new File("/tmp/dir/boot.img");
    File keyFile = new File("/tmp/dir/testkey_rsa4096.pem");
    Path updatedVbmetaPath = Path.of("/tmp/dir/vbmeta_updated_empty.img");

    when(mockLocalFileUtil.createTempFile(tmpDir, "vbmeta_updated_", ".img"))
        .thenReturn(updatedVbmetaPath);
    when(mockLocalFileUtil.isFileExist(updatedVbmetaPath)).thenReturn(true);
    when(mockLocalFileUtil.getFileSize(updatedVbmetaPath)).thenReturn(0L);
    when(mockCommandExecutor.exec(any(Command.class))).thenReturn(FakeCommandResult.of("", "", 0));

    MobileHarnessException exception =
        assertThrows(
            MobileHarnessException.class,
            () ->
                decorator.updateVbmetaPartitionDescriptor(
                    mockTestInfo, avbtool, vbmetaImg, partitionImg, keyFile, "SHA256_RSA4096"));

    assertThat(exception.getErrorId())
        .isEqualTo(AndroidErrorId.ANDROID_FLASH_GKI_DECORATOR_UPDATE_VBMETA_ERROR);
  }

  enum UpdateVbmetaFailureMode {
    COMMAND_FAILURE {
      @Override
      void stubFailure(
          CommandExecutor mockCommandExecutor,
          LocalFileUtil mockLocalFileUtil,
          Path updatedVbmetaPath)
          throws Exception {
        CommandFailureException failure = mockCommandFailure(1, "avbtool: invalid RSA key\n");
        when(mockCommandExecutor.exec(any(Command.class))).thenThrow(failure);
      }
    },
    EMPTY_OUTPUT {
      @Override
      void stubFailure(
          CommandExecutor mockCommandExecutor,
          LocalFileUtil mockLocalFileUtil,
          Path updatedVbmetaPath)
          throws Exception {
        when(mockLocalFileUtil.getFileSize(updatedVbmetaPath)).thenReturn(0L);
        when(mockCommandExecutor.exec(any(Command.class)))
            .thenReturn(FakeCommandResult.of("", "", 0));
      }
    };

    abstract void stubFailure(
        CommandExecutor mockCommandExecutor,
        LocalFileUtil mockLocalFileUtil,
        Path updatedVbmetaPath)
        throws Exception;
  }

  @Test
  public void updateVbmetaPartitionDescriptor_failure_cleansUpTempOutputInFinally(
      @TestParameter UpdateVbmetaFailureMode failureMode) throws Exception {
    File avbtool = new File("/tmp/dir/otatools.zip_zip/bin/avbtool");
    File vbmetaImg = new File("/tmp/dir/vbmeta.img");
    File partitionImg = new File("/tmp/dir/boot.img");
    File keyFile = new File("/tmp/dir/testkey_rsa4096.pem");
    Path updatedVbmetaPath = Path.of("/tmp/dir/vbmeta_updated_cleanup.img");

    when(mockLocalFileUtil.createTempFile(tmpDir, "vbmeta_updated_", ".img"))
        .thenReturn(updatedVbmetaPath);
    when(mockLocalFileUtil.isFileExist(updatedVbmetaPath)).thenReturn(true);
    failureMode.stubFailure(mockCommandExecutor, mockLocalFileUtil, updatedVbmetaPath);

    assertThrows(
        MobileHarnessException.class,
        () ->
            decorator.updateVbmetaPartitionDescriptor(
                mockTestInfo, avbtool, vbmetaImg, partitionImg, keyFile, "SHA256_RSA4096"));

    verify(mockLocalFileUtil).removeFileOrDir(updatedVbmetaPath);
  }

  @Test
  public void setUp_updateVbmetaImage_withProvidedVbmetaImg_updatesBootAndDtboAndFlashesVbmeta()
      throws Exception {
    File otaToolsZip = new File("/path/to/otatools.zip");
    Path destDirPath = stubOtaToolsExtracted(otaToolsZip);
    Path rsa4096KeyPath = destDirPath.resolve("external/avb/test/data/testkey_rsa4096.pem");
    String bootImg = "/images/boot.img";
    String dtboImg = "/images/dtbo.img";
    String vbmetaImg = "/images/vbmeta.img";
    Path copiedVbmetaPath = stubTempImageCopy(tmpDir, "vbmeta");
    Path updatedBootVbmeta = tmpDir.resolve("vbmeta_updated_boot.img");
    Path updatedDtboVbmeta = tmpDir.resolve("vbmeta_updated_dtbo.img");

    stubFastbootReadyForSetUp();
    mockSpec(
        AndroidFlashGkiDecoratorSpec.newBuilder()
            .setGkiBootImage(bootImg)
            .setDtboImage(dtboImg)
            .setVbmetaImage(vbmetaImg)
            .setOtatoolsZip(otaToolsZip.getPath())
            .build(),
        TEST_DEVICE_ID);
    when(mockLocalFileUtil.isFileExist(rsa4096KeyPath)).thenReturn(true);
    when(mockLocalFileUtil.isFileExist(Path.of(bootImg))).thenReturn(true);
    when(mockLocalFileUtil.isFileExist(Path.of(dtboImg))).thenReturn(true);
    when(mockLocalFileUtil.isFileExist(Path.of(vbmetaImg))).thenReturn(true);
    when(mockLocalFileUtil.isFileExist(copiedVbmetaPath)).thenReturn(true);
    when(mockLocalFileUtil.createTempFile(tmpDir, "vbmeta_updated_", ".img"))
        .thenReturn(updatedBootVbmeta, updatedDtboVbmeta);
    when(mockLocalFileUtil.isFileExist(updatedBootVbmeta)).thenReturn(true);
    when(mockLocalFileUtil.getFileSize(updatedBootVbmeta)).thenReturn(4096L);
    when(mockLocalFileUtil.isFileExist(updatedDtboVbmeta)).thenReturn(true);
    when(mockLocalFileUtil.getFileSize(updatedDtboVbmeta)).thenReturn(4096L);

    ArgumentCaptor<Command> commandCaptor =
        captureAvbCommands("Algorithm:                SHA256_RSA4096\n", "", "");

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
    Path destDirPath = stubOtaToolsExtracted(otaToolsZip);
    Path rsa4096KeyPath = destDirPath.resolve("external/avb/test/data/testkey_rsa4096.pem");
    String bootImg = "/images/boot.img";
    Path pulledVbmetaPath = tmpDir.resolve("vbmeta_pulled.img");
    Path updatedVbmetaPath = tmpDir.resolve("vbmeta_updated_boot.img");

    stubFastbootReadyForSetUp();
    mockSpec(
        AndroidFlashGkiDecoratorSpec.newBuilder()
            .setGkiBootImage(bootImg)
            .setOtatoolsZip(otaToolsZip.getPath())
            .build(),
        TEST_DEVICE_ID);
    when(mockLocalFileUtil.isFileExist(rsa4096KeyPath)).thenReturn(true);
    when(mockLocalFileUtil.isFileExist(Path.of(bootImg))).thenReturn(true);
    when(mockLocalFileUtil.createTempFile(tmpDir, "vbmeta", ".img")).thenReturn(pulledVbmetaPath);
    when(mockAndroidAdbUtil.getProperty(TEST_DEVICE_ID, ImmutableList.of("ro.boot.slot_suffix")))
        .thenReturn("_a");
    when(mockAndroidFileUtil.isFileOrDirExisted(TEST_DEVICE_ID, "/dev/block/by-name/vbmeta_a"))
        .thenReturn(true);
    when(mockLocalFileUtil.isFileExist(pulledVbmetaPath)).thenReturn(true);
    when(mockLocalFileUtil.getFileSize(pulledVbmetaPath)).thenReturn(4096L);
    when(mockLocalFileUtil.createTempFile(tmpDir, "vbmeta_updated_", ".img"))
        .thenReturn(updatedVbmetaPath);
    when(mockLocalFileUtil.isFileExist(updatedVbmetaPath)).thenReturn(true);
    when(mockLocalFileUtil.getFileSize(updatedVbmetaPath)).thenReturn(4096L);

    ArgumentCaptor<Command> commandCaptor =
        captureAvbCommands("Algorithm:                SHA256_RSA4096\n", "");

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
            any(),
            argThat(args ->
                args.length >= 2
                    && Objects.equals(args[0], "flash")
                    && Objects.equals(args[1], "vbmeta")),
            any(Duration.class),
            anyBoolean());
  }

  @Test
  public void setUp_updateVbmetaImageTrueWithoutOtatools_skipsUpdateStillFlashesProvidedVbmeta()
      throws Exception {
    String bootImg = "/images/boot.img";
    String vbmetaImg = "/images/vbmeta.img";
    Path copiedVbmetaPath = stubTempImageCopy(tmpDir, "vbmeta");

    stubFastbootReadyForSetUp();
    mockSpec(
        AndroidFlashGkiDecoratorSpec.newBuilder()
            .setGkiBootImage(bootImg)
            .setVbmetaImage(vbmetaImg)
            .build(),
        TEST_DEVICE_ID);
    when(mockLocalFileUtil.isFileExist(Path.of(bootImg))).thenReturn(true);
    when(mockLocalFileUtil.isFileExist(Path.of(vbmetaImg))).thenReturn(true);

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
    Path destDirPath = stubOtaToolsExtracted(otaToolsZip);
    Path customVbmetaKeyPath = destDirPath.resolve("custom/vbmeta_key.pem");
    Path miscInfoPath = Path.of("/path/to/misc_info.txt");
    String bootImg = "/images/boot.img";
    String vendorDlkmImg = "/images/vendor_dlkm.img";
    String vbmetaImg = "/images/vbmeta.img";
    Path copiedBoot = stubTempImageCopy(tmpDir, "boot");
    Path copiedVendorDlkm = stubTempImageCopy(tmpDir, "vendor_dlkm");
    Path copiedVbmetaPath = stubTempImageCopy(tmpDir, "vbmeta");
    Path updatedBootVbmeta = tmpDir.resolve("vbmeta_updated_1.img");
    Path updatedVendorDlkmVbmeta = tmpDir.resolve("vbmeta_updated_2.img");

    stubFastbootReadyForSetUp();
    when(mockFastboot.getVar(TEST_DEVICE_ID, FastbootProperty.IS_USERSPACE)).thenReturn("no");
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
    when(mockLocalFileUtil.isFileExist(customVbmetaKeyPath)).thenReturn(true);
    when(mockLocalFileUtil.isFileExist(Path.of(bootImg))).thenReturn(true);
    when(mockLocalFileUtil.isFileExist(copiedBoot)).thenReturn(true);
    when(mockLocalFileUtil.isFileExist(Path.of(vendorDlkmImg))).thenReturn(true);
    when(mockLocalFileUtil.isFileExist(copiedVendorDlkm)).thenReturn(true);
    when(mockLocalFileUtil.isFileExist(Path.of(vbmetaImg))).thenReturn(true);
    when(mockLocalFileUtil.isFileExist(copiedVbmetaPath)).thenReturn(true);
    when(mockLocalFileUtil.createTempFile(tmpDir, "vbmeta_updated_", ".img"))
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

    ArgumentCaptor<Command> commandCaptor = captureAvbCommands();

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
    Path destDirPath = tempFolder.newFolder("otatools_extracted").toPath();
    File vbmetaImg = new File("/images/vbmeta.img");

    when(mockLocalFileUtil.createTempDir(tmpDir, "otatools.zip_")).thenReturn(destDirPath);
    when(mockLocalFileUtil.isFileExist(destDirPath.resolve("bin/avbtool"))).thenReturn(true);
    when(mockLocalFileUtil.isFileExist(vbmetaImg.toPath())).thenReturn(true);
    when(mockCommandExecutor.exec(any(Command.class)))
        .thenReturn(FakeCommandResult.of("Algorithm:                SHA256_RSA4096\n", "", 0));

    AndroidFlashGkiDecorator.AvbContext avbContext =
        defaultAvbContextBuilder(destDirPath).setVbmetaImage(vbmetaImg).build();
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
  }

  @Test
  public void updateVbmetaDescriptors_updatesAllSixPartitionsInOrderAndDefaultsAlgorithm()
      throws Exception {
    Path destDirPath = tempFolder.newFolder("otatools_extracted").toPath();
    Path defaultRsa4096Key = destDirPath.resolve("external/avb/test/data/testkey_rsa4096.pem");
    File vbmetaImg = new File("/images/vbmeta.img");
    File bootImg = new File("/images/boot.img");
    File vendorBootImg = new File("/images/vendor_boot.img");
    File vendorKernelBootImg = new File("/images/vendor_kernel_boot.img");
    File dtboImg = new File("/images/dtbo.img");
    File systemDlkmImg = new File("/images/system_dlkm.img");
    File vendorDlkmImg = new File("/images/vendor_dlkm.img");
    Path updatedVbmetaPath = tmpDir.resolve("vbmeta_updated.img");

    when(mockLocalFileUtil.createTempDir(tmpDir, "otatools.zip_")).thenReturn(destDirPath);
    when(mockLocalFileUtil.isFileExist(destDirPath.resolve("bin/avbtool"))).thenReturn(true);
    when(mockLocalFileUtil.isFileExist(defaultRsa4096Key)).thenReturn(true);
    when(mockLocalFileUtil.isFileExist(vbmetaImg.toPath())).thenReturn(true);
    when(mockLocalFileUtil.isFileExist(bootImg.toPath())).thenReturn(true);
    when(mockLocalFileUtil.isFileExist(vendorBootImg.toPath())).thenReturn(true);
    when(mockLocalFileUtil.isFileExist(vendorKernelBootImg.toPath())).thenReturn(true);
    when(mockLocalFileUtil.isFileExist(dtboImg.toPath())).thenReturn(true);
    when(mockLocalFileUtil.isFileExist(systemDlkmImg.toPath())).thenReturn(true);
    when(mockLocalFileUtil.isFileExist(vendorDlkmImg.toPath())).thenReturn(true);
    when(mockLocalFileUtil.createTempFile(tmpDir, "vbmeta_updated_", ".img"))
        .thenReturn(updatedVbmetaPath);
    when(mockLocalFileUtil.isFileExist(updatedVbmetaPath)).thenReturn(true);
    when(mockLocalFileUtil.getFileSize(updatedVbmetaPath)).thenReturn(4096L);

    // info_image returns empty stdout (Algorithm: NONE), triggering default SHA256_RSA4096.
    ArgumentCaptor<Command> commandCaptor = captureAvbCommands();

    AndroidFlashGkiDecorator.AvbContext avbContext =
        defaultAvbContextBuilder(destDirPath).setVbmetaImage(vbmetaImg).build();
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
    assertThat(cmds.get(1).getArguments())
        .containsExactly(
            "update_partition_descriptor",
            "--image",
            vbmetaImg.getAbsolutePath(),
            "--partition_image",
            bootImg.getAbsolutePath(),
            "--output",
            updatedVbmetaPath.toAbsolutePath().toString(),
            "--key",
            defaultRsa4096Key.toString(),
            "--algorithm",
            "SHA256_RSA4096")
        .inOrder();
    List<String> partitionImageArgs =
        cmds.stream()
            .skip(1)
            .map(cmd -> cmd.getArguments().get(cmd.getArguments().indexOf("--partition_image") + 1))
            .toList();
    assertThat(partitionImageArgs)
        .containsExactly(
            bootImg.getAbsolutePath(),
            vendorBootImg.getAbsolutePath(),
            vendorKernelBootImg.getAbsolutePath(),
            dtboImg.getAbsolutePath(),
            systemDlkmImg.getAbsolutePath(),
            vendorDlkmImg.getAbsolutePath())
        .inOrder();
  }

  @Test
  public void setUp_explicitVbmetaImageAlgorithm_overridesDetectedAlgorithm() throws Exception {
    File otaToolsZip = new File("/path/to/otatools.zip");
    Path destDirPath = stubOtaToolsExtracted(otaToolsZip);
    Path rsa2048KeyPath = destDirPath.resolve("external/avb/test/data/testkey_rsa2048.pem");
    String bootImg = "/images/boot.img";
    String vbmetaImg = "/images/vbmeta.img";
    Path copiedVbmetaPath = stubTempImageCopy(tmpDir, "vbmeta");
    Path updatedVbmetaPath = tmpDir.resolve("vbmeta_updated.img");

    stubFastbootReadyForSetUp();
    mockSpec(
        AndroidFlashGkiDecoratorSpec.newBuilder()
            .setGkiBootImage(bootImg)
            .setVbmetaImage(vbmetaImg)
            .setOtatoolsZip(otaToolsZip.getPath())
            .setVbmetaImageAlgorithm("SHA256_RSA2048")
            .build(),
        TEST_DEVICE_ID);
    when(mockLocalFileUtil.isFileExist(rsa2048KeyPath)).thenReturn(true);
    when(mockLocalFileUtil.isFileExist(Path.of(bootImg))).thenReturn(true);
    when(mockLocalFileUtil.isFileExist(Path.of(vbmetaImg))).thenReturn(true);
    when(mockLocalFileUtil.isFileExist(copiedVbmetaPath)).thenReturn(true);
    when(mockLocalFileUtil.createTempFile(tmpDir, "vbmeta_updated_", ".img"))
        .thenReturn(updatedVbmetaPath);
    when(mockLocalFileUtil.isFileExist(updatedVbmetaPath)).thenReturn(true);
    when(mockLocalFileUtil.getFileSize(updatedVbmetaPath)).thenReturn(4096L);

    ArgumentCaptor<Command> commandCaptor = captureAvbCommands();

    decorator.run(mockTestInfo);

    List<Command> cmds = commandCaptor.getAllValues();
    assertThat(cmds).hasSize(1);
    assertThat(cmds.get(0).getArguments())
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
  public void pullVbmetaFromAdb_invalidMktempOutput_throwsPullVbmetaError(
      @TestParameter({
            "",
            "   ",
            "/tmp/vbmeta_adb_dump.123",
            "/data/local/tmp/vbmeta; rm -rf /",
            "/data/local/tmp/../evil",
            "/data/local/tmp/sub/file",
            "/data/local/tmp/.",
            "/data/local/tmp/..",
            "/data/local/tmp/other_file"
          })
          String badMktempOutput)
      throws Exception {
    File destFile = new File("/tmp/dir/vbmeta.img");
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
        .thenReturn(badMktempOutput);
    when(mockLocalFileUtil.isFileExist(destFile.toPath())).thenReturn(true);
    when(mockLocalFileUtil.getFileSize(destFile.toPath())).thenReturn(4096L);

    MobileHarnessException exception =
        assertThrows(
            MobileHarnessException.class,
            () -> decorator.pullVbmetaFromAdb(mockTestInfo, TEST_DEVICE_ID, destFile));

    assertThat(exception.getErrorId())
        .isEqualTo(AndroidErrorId.ANDROID_FLASH_GKI_DECORATOR_PULL_VBMETA_ERROR);
  }

  @Test
  public void prepareFlashImages_missingVbmetaImage_throwsFileNotFound() throws Exception {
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

    assertThat(exception.getErrorId()).isEqualTo(AndroidErrorId.ANDROID_GKI_ARTIFACT_NOT_FOUND);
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

    AndroidFlashGkiDecorator realFileDecorator = createDecoratorWithRealLocalFileUtil();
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
  public void resolveAvbKeyPath_miscInfoWithoutVbmetaAlgorithm_fallsBackToInspectingVbmeta()
      throws Exception {
    Path destDirPath = tempFolder.newFolder("otatools_extracted").toPath();
    Path miscInfoPath = Path.of("/path/to/misc_info_no_vbmeta_alg.txt");
    File vbmetaImg = new File("/images/vbmeta.img");
    Path vendorDlkmOverrideKey = destDirPath.resolve("override/vbmeta_key.pem");

    when(mockLocalFileUtil.createTempDir(tmpDir, "otatools.zip_")).thenReturn(destDirPath);
    when(mockLocalFileUtil.isFileExist(vbmetaImg.toPath())).thenReturn(true);
    when(mockLocalFileUtil.isFileExist(vendorDlkmOverrideKey)).thenReturn(true);
    stubMiscInfoFile(
        miscInfoPath,
        ImmutableList.of(
            "boot_size=67108864",
            "avb_boot_add_hash_footer_args=--prop com.android.build.boot.os_version:16"));
    when(mockCommandExecutor.exec(any(Command.class)))
        .thenReturn(FakeCommandResult.of("Algorithm:                SHA256_RSA2048\n", "", 0));

    AndroidFlashGkiDecorator.AvbContext overrideKeyContext =
        defaultAvbContextBuilder(destDirPath)
            .setMiscInfoFile(miscInfoPath.toFile())
            .setVbmetaImage(vbmetaImg)
            .setVbmetaImgKeyPath("override/vbmeta_key.pem")
            .build();
    AndroidFlashGkiDecorator.AvbImageInfo vendorDlkmInfo =
        new AndroidFlashGkiDecorator.AvbImageInfo();
    vendorDlkmInfo.algorithm = "SHA256_RSA2048";

    String resolvedKey =
        decorator.resolveAvbKeyPath(
            mockTestInfo, overrideKeyContext, "vendor_dlkm", vendorDlkmInfo);

    assertThat(resolvedKey).isEqualTo(vendorDlkmOverrideKey.toString());
  }

  @Test
  public void updateVbmetaDescriptors_miscInfoWithoutVbmetaAlgorithm_fallsBackToInspectingVbmeta()
      throws Exception {
    Path destDirPath = tempFolder.newFolder("otatools_extracted").toPath();
    Path rsa2048KeyPath = destDirPath.resolve("external/avb/test/data/testkey_rsa2048.pem");
    Path miscInfoPath = Path.of("/path/to/misc_info_no_vbmeta_alg.txt");
    File vbmetaImg = new File("/images/vbmeta.img");
    File bootImg = new File("/images/boot.img");
    Path updatedVbmetaPath = tmpDir.resolve("vbmeta_updated_fallback.img");

    when(mockLocalFileUtil.createTempDir(tmpDir, "otatools.zip_")).thenReturn(destDirPath);
    when(mockLocalFileUtil.isFileExist(destDirPath.resolve("bin/avbtool"))).thenReturn(true);
    when(mockLocalFileUtil.isFileExist(rsa2048KeyPath)).thenReturn(true);
    when(mockLocalFileUtil.isFileExist(vbmetaImg.toPath())).thenReturn(true);
    when(mockLocalFileUtil.isFileExist(bootImg.toPath())).thenReturn(true);
    when(mockLocalFileUtil.createTempFile(tmpDir, "vbmeta_updated_", ".img"))
        .thenReturn(updatedVbmetaPath);
    when(mockLocalFileUtil.isFileExist(updatedVbmetaPath)).thenReturn(true);
    when(mockLocalFileUtil.getFileSize(updatedVbmetaPath)).thenReturn(4096L);
    stubMiscInfoFile(
        miscInfoPath,
        ImmutableList.of(
            "boot_size=67108864",
            "avb_boot_add_hash_footer_args=--prop com.android.build.boot.os_version:16"));

    ArgumentCaptor<Command> commandCaptor =
        captureAvbCommands("Algorithm:                SHA256_RSA2048\n", "");

    AndroidFlashGkiDecorator.AvbContext defaultKeyContext =
        defaultAvbContextBuilder(destDirPath)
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
    assertThat(cmds).hasSize(2);
    assertThat(cmds.get(0).getArguments())
        .containsExactly("info_image", "--image", vbmetaImg.getAbsolutePath())
        .inOrder();
    assertThat(cmds.get(1).getArguments())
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
  public void pullVbmetaFromAdb_invalidSlotSuffix_throwsPullVbmetaError(
      @TestParameter({"_a; rm -rf /", "../foo"}) String badSlotSuffix) throws Exception {
    File destFile = new File("/tmp/dir/vbmeta.img");
    when(mockAndroidAdbUtil.getProperty(TEST_DEVICE_ID, ImmutableList.of("ro.boot.slot_suffix")))
        .thenReturn(badSlotSuffix);
    when(mockLocalFileUtil.isFileExist(destFile.toPath())).thenReturn(true);
    when(mockLocalFileUtil.getFileSize(destFile.toPath())).thenReturn(4096L);

    MobileHarnessException exception =
        assertThrows(
            MobileHarnessException.class,
            () -> decorator.pullVbmetaFromAdb(mockTestInfo, TEST_DEVICE_ID, destFile));

    assertThat(exception.getErrorId())
        .isEqualTo(AndroidErrorId.ANDROID_FLASH_GKI_DECORATOR_PULL_VBMETA_ERROR);
  }

  @Test
  public void resolveAvbKeyPath_vbmetaKeyPathTraversal_throwsInvalidName() throws Exception {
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

    assertThat(exception.getErrorId()).isEqualTo(AndroidErrorId.ANDROID_GKI_ARTIFACT_INVALID_NAME);
  }

  @Test
  public void prepareFlashImages_updateVbmetaWithoutOtatools_skipsAdbPull() throws Exception {
    when(mockLocalFileUtil.isFileExist(Path.of(TEST_BOOT_IMAGE_PATH))).thenReturn(true);

    AndroidFlashGkiDecoratorSpec spec =
        getDefaultTestSpecBuilder().setUpdateVbmetaImage(true).build();
    AndroidFlashGkiDecorator.AvbContext avbContext =
        AndroidFlashGkiDecorator.AvbContext.builder().build();

    AndroidFlashGkiDecorator.FlashImages flashImages =
        decorator.prepareFlashImages(mockTestInfo, spec, TEST_DEVICE_ID, avbContext);

    assertThat(flashImages.vbmetaImage()).isEmpty();
  }

  enum DualOverrideKeySelectionCase {
    MATCHES_BOOT_ALGORITHM("dtbo", "SHA256_RSA2048", "override/boot_key.pem"),
    MATCHES_VBMETA_ALGORITHM("vendor_dlkm", "SHA256_RSA4096", "override/vbmeta_key.pem"),
    FALLBACK_TO_DEFAULT(
        "system_dlkm", "SHA256_RSA8192", "external/avb/test/data/testkey_rsa8192.pem");

    final String partitionName;
    final String algorithm;
    final String expectedRelativeKeyPath;

    DualOverrideKeySelectionCase(
        String partitionName, String algorithm, String expectedRelativeKeyPath) {
      this.partitionName = partitionName;
      this.algorithm = algorithm;
      this.expectedRelativeKeyPath = expectedRelativeKeyPath;
    }
  }

  @Test
  public void resolveAvbKeyPath_explicitBootAndVbmetaKeysApplyByAlgorithmAndFallbackToDefault(
      @TestParameter DualOverrideKeySelectionCase testCase) throws Exception {
    Path destDirPath = tempFolder.newFolder("dual_override_keys").toPath();
    Path miscInfoPath = Path.of("/path/to/misc_info_dual_keys.txt");
    Path expectedKeyPath = destDirPath.resolve(testCase.expectedRelativeKeyPath);
    when(mockLocalFileUtil.isDirExist(destDirPath.toString())).thenReturn(true);
    when(mockLocalFileUtil.isFileExist(expectedKeyPath)).thenReturn(true);
    stubMiscInfoFile(
        miscInfoPath,
        ImmutableList.of(
            "avb_boot_algorithm=SHA256_RSA2048", "avb_vbmeta_algorithm=SHA256_RSA4096"));
    AndroidFlashGkiDecorator.AvbContext avbContext =
        AndroidFlashGkiDecorator.AvbContext.builder()
            .setImageKeyFile(destDirPath.toFile())
            .setMiscInfoFile(miscInfoPath.toFile())
            .setBootImgKeyPath("override/boot_key.pem")
            .setVbmetaImgKeyPath("override/vbmeta_key.pem")
            .build();
    AndroidFlashGkiDecorator.AvbImageInfo avbInfo = new AndroidFlashGkiDecorator.AvbImageInfo();
    avbInfo.algorithm = testCase.algorithm;

    String resolvedKey =
        decorator.resolveAvbKeyPath(mockTestInfo, avbContext, testCase.partitionName, avbInfo);

    assertThat(resolvedKey).isEqualTo(expectedKeyPath.toString());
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

  private Path stubTempImageCopy(Path tmpDir, String partitionName) throws Exception {
    Path copiedPath = tmpDir.resolve(partitionName + "_copy.img");
    when(mockLocalFileUtil.createTempFile(tmpDir, partitionName + "_", ".img"))
        .thenReturn(copiedPath);
    return copiedPath;
  }

  private static CommandFailureException mockCommandFailure(int exitCode, String stderr) {
    CommandResult failedResult = FakeCommandResult.of("", stderr, exitCode);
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
  }

  private Path stubOtaToolsExtracted(File otaToolsZip) throws Exception {
    Path destDirPath = tmpDir.resolve("otatools_extracted");
    Path binDir = Files.createDirectories(destDirPath.resolve("bin"));
    Path avbtoolPath = Files.writeString(binDir.resolve("avbtool"), "");
    Path avbOpensslPath = Files.writeString(binDir.resolve("avb_openssl"), "");
    when(mockLocalFileUtil.createTempDir(tmpDir, otaToolsZip.getName() + "_"))
        .thenReturn(destDirPath);
    when(mockLocalFileUtil.isFileExist(avbtoolPath)).thenReturn(true);
    when(mockLocalFileUtil.isFileExist(avbOpensslPath)).thenReturn(true);
    return destDirPath;
  }

  private AndroidFlashGkiDecorator.AvbContext.Builder defaultAvbContextBuilder() throws Exception {
    return defaultAvbContextBuilder(stubOtaToolsExtracted(new File("/path/to/otatools.zip")));
  }

  private AndroidFlashGkiDecorator.AvbContext.Builder defaultAvbContextBuilder(Path otaDestDir) {
    File otaToolsZip = new File("/path/to/otatools.zip");
    return AndroidFlashGkiDecorator.AvbContext.builder()
        .setOtaToolsZip(otaToolsZip)
        .setImageKeyFile(otaToolsZip)
        .setAvbtool(otaDestDir.resolve("bin/avbtool").toFile());
  }

  private ArgumentCaptor<Command> captureAvbCommands() throws Exception {
    ArgumentCaptor<Command> commandCaptor = ArgumentCaptor.forClass(Command.class);
    when(mockCommandExecutor.exec(commandCaptor.capture()))
        .thenReturn(FakeCommandResult.of("", "", 0));
    return commandCaptor;
  }

  private ArgumentCaptor<Command> captureAvbCommands(String firstStdout, String... moreStdouts)
      throws Exception {
    ArgumentCaptor<Command> commandCaptor = ArgumentCaptor.forClass(Command.class);
    CommandResult[] rest = new CommandResult[moreStdouts.length];
    for (int i = 0; i < moreStdouts.length; i++) {
      rest[i] = FakeCommandResult.of(moreStdouts[i], "", 0);
    }
    when(mockCommandExecutor.exec(commandCaptor.capture()))
        .thenReturn(FakeCommandResult.of(firstStdout, "", 0), rest);
    return commandCaptor;
  }
}
