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

package com.google.devtools.mobileharness.platform.android.file;

import static com.google.common.truth.Truth.assertThat;
import static org.junit.Assert.assertThrows;
import static org.mockito.AdditionalMatchers.aryEq;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.google.common.collect.ImmutableList;
import com.google.devtools.deviceinfra.platform.android.lightning.internal.sdk.adb.Adb;
import com.google.devtools.mobileharness.api.model.error.AndroidErrorId;
import com.google.devtools.mobileharness.api.model.error.BasicErrorId;
import com.google.devtools.mobileharness.api.model.error.MobileHarnessException;
import com.google.devtools.mobileharness.platform.android.systemsetting.AndroidSystemSettingUtil;
import com.google.devtools.mobileharness.platform.android.systemspec.AndroidSystemSpecUtil;
import com.google.devtools.mobileharness.platform.android.user.AndroidUserUtil;
import com.google.devtools.mobileharness.shared.util.command.LineCallback;
import com.google.devtools.mobileharness.shared.util.file.local.LocalFileUtil;
import com.google.devtools.mobileharness.shared.util.flags.core.SetFlags;
import com.google.devtools.mobileharness.shared.util.path.PathUtil;
import java.time.Duration;
import java.util.Map;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.JUnit4;
import org.mockito.Mock;
import org.mockito.junit.MockitoJUnit;
import org.mockito.junit.MockitoRule;

@RunWith(JUnit4.class)
public final class AndroidFileUtilTest {

  @Rule public final MockitoRule mocks = MockitoJUnit.rule();
  @Rule public final SetFlags flags = new SetFlags();
  @Mock private Adb adb;
  @Mock private LocalFileUtil fileUtil;
  @Mock private AndroidUserUtil androidUserUtil;
  @Mock private AndroidSystemSettingUtil androidSystemSettingUtil;
  @Mock private AndroidSystemSpecUtil androidSystemSpecUtil;

  private static final String SERIAL = "363005dc750400ec";
  private static final String APK_PATH = "/usr/local/google/AndroidTranslateTest-debug.apk";
  private static final String PACKAGE_NAME = "com.google.package";
  private static final String FILE_NAME = "shared_prefs.xml";

  private static final Duration PUSH_TIME_OUT = Duration.ofSeconds(30L);

  private AndroidFileUtil androidFileUtil;

  @Before
  public void setUp() {
    androidFileUtil =
        new AndroidFileUtil(
            adb, fileUtil, androidUserUtil, androidSystemSettingUtil, androidSystemSpecUtil);
  }

  @Test
  public void catFile() throws Exception {
    when(adb.runShell(SERIAL, "cat /data/local/tmp/test.txt")).thenReturn("file content");

    assertThat(androidFileUtil.catFile(SERIAL, "/data/local/tmp/test.txt"))
        .isEqualTo("file content");
  }

  @Test
  public void catFile_throwsException() throws Exception {
    when(adb.runShell(SERIAL, "cat /data/local/tmp/test.txt"))
        .thenThrow(
            new MobileHarnessException(
                AndroidErrorId.ANDROID_ADB_SYNC_CMD_EXECUTION_FAILURE, "Error"));

    assertThat(
            assertThrows(
                    MobileHarnessException.class,
                    () -> androidFileUtil.catFile(SERIAL, "/data/local/tmp/test.txt"))
                .getErrorId())
        .isEqualTo(AndroidErrorId.ANDROID_FILE_UTIL_CAT_FILE_EXE_ERROR);
  }

  @Test
  public void getSharedPrefs() throws Exception {
    when(adb.runShell(
            SERIAL,
            "run-as "
                + PACKAGE_NAME
                + " cat /data/data/"
                + PACKAGE_NAME
                + "/shared_prefs/"
                + FILE_NAME))
        .thenReturn("<map/>");
    assertThat(androidFileUtil.getSharedPrefs(SERIAL, PACKAGE_NAME, FILE_NAME)).isEmpty();
  }

  @Test
  public void xmlToMap() throws Exception {
    String xml =
        "<?xml version='1.0' encoding='utf-8' standalone='yes' ?>\n"
            + "<map>\n"
            + "<long name=\"android.app.binary.adbwatchdog.adbResetInterval\" value=\"60000\" />\n"
            + "<long name=\"android.app.binary.adbwatchdog.adbTtl\" value=\"43200000\" />\n"
            + "<long name=\"android.app.binary.adbwatchdog.adbCheckInterval\" value=\"3600000\""
            + " />\n"
            + "<string name=\"android.app.binary.adbwatchdog.lastAdbResetReason\">2020-08-03"
            + " 23:03:50 - None reset</string>\n"
            + "</map>";
    Map<String, String> rst = androidFileUtil.xmlToMap(xml);
    assertThat(rst.get("android.app.binary.adbwatchdog.adbResetInterval")).matches("60000");
    assertThat(rst.get("android.app.binary.adbwatchdog.adbTtl")).matches("43200000");
    assertThat(rst.get("android.app.binary.adbwatchdog.adbCheckInterval")).matches("3600000");
    assertThat(rst.get("android.app.binary.adbwatchdog.lastAdbResetReason"))
        .matches("2020-08-03 23:03:50 - None reset");
  }

  @Test
  public void getExternalStoragePath_api27() throws Exception {
    String externalStoragePath = "/mnt/sdcard";
    when(adb.runShellWithRetry(
            SERIAL,
            AndroidFileUtil.ADB_SHELL_GET_EXTERNAL_STORAGE,
            AndroidFileUtil.SHORT_COMMAND_TIMEOUT))
        .thenReturn(externalStoragePath)
        .thenReturn(null)
        .thenThrow(
            new MobileHarnessException(
                AndroidErrorId.ANDROID_ADB_SYNC_CMD_EXECUTION_FAILURE, "Error"));

    assertThat(androidFileUtil.getExternalStoragePath(SERIAL, /* sdkVersion= */ 27))
        .isEqualTo(externalStoragePath);
    assertThat(
            assertThrows(
                    MobileHarnessException.class,
                    () -> androidFileUtil.getExternalStoragePath(SERIAL, /* sdkVersion= */ 27))
                .getErrorId())
        .isEqualTo(AndroidErrorId.ANDROID_FILE_UTIL_EXTERNAL_STORAGE_NOT_FOUND);
    assertThat(
            assertThrows(
                    MobileHarnessException.class,
                    () -> androidFileUtil.getExternalStoragePath(SERIAL, /* sdkVersion= */ 27))
                .getErrorId())
        .isEqualTo(AndroidErrorId.ANDROID_FILE_UTIL_GET_EXTERNAL_STORAGE_ERROR);
  }

  @Test
  public void getExternalStoragePath_api28() throws Exception {
    when(androidUserUtil.getCurrentUser(SERIAL))
        .thenReturn(0)
        .thenThrow(
            new MobileHarnessException(
                AndroidErrorId.ANDROID_USER_UTIL_GET_FOREGROUND_USER_ERROR, "Error"));

    assertThat(androidFileUtil.getExternalStoragePath(SERIAL, /* sdkVersion= */ 28))
        .isEqualTo("/storage/emulated/0");
    assertThat(
            assertThrows(
                    MobileHarnessException.class,
                    () -> androidFileUtil.getExternalStoragePath(SERIAL, /* sdkVersion= */ 28))
                .getErrorId())
        .isEqualTo(AndroidErrorId.ANDROID_FILE_UTIL_GET_EXTERNAL_STORAGE_ERROR);
  }

  @Test
  public void getExternalStoragePath_api28_multiuser() throws Exception {
    when(androidUserUtil.getCurrentUser(SERIAL))
        .thenReturn(10)
        .thenThrow(
            new MobileHarnessException(
                AndroidErrorId.ANDROID_USER_UTIL_GET_FOREGROUND_USER_ERROR, "Error"));

    assertThat(androidFileUtil.getExternalStoragePath(SERIAL, /* sdkVersion= */ 28))
        .isEqualTo("/storage/emulated/10");
    assertThat(
            assertThrows(
                    MobileHarnessException.class,
                    () -> androidFileUtil.getExternalStoragePath(SERIAL, /* sdkVersion= */ 28))
                .getErrorId())
        .isEqualTo(AndroidErrorId.ANDROID_FILE_UTIL_GET_EXTERNAL_STORAGE_ERROR);
  }

  @Test
  public void getExternalStoragePath_api30_multiuser() throws Exception {
    when(androidUserUtil.getCurrentUser(SERIAL))
        .thenReturn(10)
        .thenThrow(
            new MobileHarnessException(
                AndroidErrorId.ANDROID_USER_UTIL_GET_FOREGROUND_USER_ERROR, "Error"));

    assertThat(androidFileUtil.getExternalStoragePath(SERIAL, /* sdkVersion= */ 30))
        .isEqualTo("/mnt/pass_through/10/emulated/10");
    assertThat(
            assertThrows(
                    MobileHarnessException.class,
                    () -> androidFileUtil.getExternalStoragePath(SERIAL, /* sdkVersion= */ 30))
                .getErrorId())
        .isEqualTo(AndroidErrorId.ANDROID_FILE_UTIL_GET_EXTERNAL_STORAGE_ERROR);
  }

  @Test
  public void getFileInfo_file() throws Exception {
    String fileParentDir = "/data/test_dir/";
    String fileName = "test_file";
    String filePath = PathUtil.join(fileParentDir, fileName);

    when(adb.runShell(
            eq(SERIAL),
            eq(AndroidFileUtil.ADB_SHELL_LIST_FILES + " -l " + fileParentDir),
            eq(AndroidFileUtil.DEFAULT_LS_COMMAND_TIMEOUT),
            any(LineCallback.class)))
        .thenReturn("-rw-rw-rw- root     root            0 2019-07-17 23:47 test_file")
        .thenAnswer(invocation -> {
          LineCallback callback = invocation.getArgument(3, LineCallback.class);
          callback.onLine(String.format("ls: //%s: No such file or directory", fileParentDir));
          throw new MobileHarnessException(
              AndroidErrorId.ANDROID_ADB_SYNC_CMD_EXECUTION_FAILURE, "Failed to execute command");
        });

    assertThat(androidFileUtil.getFileInfo(SERIAL, filePath, /* followSymlink= */ true))
        .hasValue(
            FileInfo.builder()
                .setPath(filePath)
                .setType(FileType.FILE)
                .setPermissions(FilePermissions.from("rw-rw-rw-"))
                .build());
    assertThat(androidFileUtil.getFileInfo(SERIAL, filePath, /* followSymlink= */ true)).isEmpty();
  }

  @Test
  public void getFileInfo_dir() throws Exception {
    String dirParentDir = "/data/test_dir/";
    String dirName = "test_dir";
    String dirPath = PathUtil.join(dirParentDir, dirName);

    when(adb.runShell(
            eq(SERIAL),
            eq(AndroidFileUtil.ADB_SHELL_LIST_FILES + " -l " + dirParentDir),
            eq(AndroidFileUtil.DEFAULT_LS_COMMAND_TIMEOUT),
            any(LineCallback.class)))
        .thenReturn("drwxrwxrwx root     root              2019-07-17 05:28 test_dir");

    assertThat(androidFileUtil.getFileInfo(SERIAL, dirPath, /* followSymlink= */ true))
        .hasValue(
            FileInfo.builder()
                .setPath(dirPath)
                .setType(FileType.DIR)
                .setPermissions(FilePermissions.from("rwxrwxrwx"))
                .build());
  }

  @Test
  public void getFileInfo_dirIsRootDir() throws Exception {
    String dirPath = "/";

    assertThat(androidFileUtil.getFileInfo(SERIAL, dirPath, /* followSymlink= */ true))
        .hasValue(FileInfo.builder().setPath(dirPath).setType(FileType.DIR).build());
  }

  @Test
  public void getFileInfo_symlinkDir_notFollow() throws Exception {
    String dirParentDir = "/data/test_dir/";
    String dirName = "test_dir";
    String dirPath = PathUtil.join(dirParentDir, dirName);

    when(adb.runShell(
            eq(SERIAL),
            eq(AndroidFileUtil.ADB_SHELL_LIST_FILES + " -l " + dirParentDir),
            eq(AndroidFileUtil.DEFAULT_LS_COMMAND_TIMEOUT),
            any(LineCallback.class)))
        .thenReturn(
            "lrwxrwxrwx root   root    2019-07-17 05:28 test_dir -> /data/local/original_test_dir");

    assertThat(androidFileUtil.getFileInfo(SERIAL, dirPath, /* followSymlink= */ false))
        .hasValue(
            FileInfo.builder()
                .setPath(dirPath)
                .setType(FileType.SYMLINK)
                .setPermissions(FilePermissions.from("rwxrwxrwx"))
                .build());
  }

  @Test
  public void getFileInfo_symlinkDir_followSymlink() throws Exception {
    String dirParentDir = "/data/test_dir/";
    String dirName = "test_dir";
    String dirPath = PathUtil.join(dirParentDir, dirName);

    when(adb.runShell(
            eq(SERIAL),
            eq(AndroidFileUtil.ADB_SHELL_LIST_FILES + " -l " + dirParentDir),
            eq(AndroidFileUtil.DEFAULT_LS_COMMAND_TIMEOUT),
            any(LineCallback.class)))
        .thenReturn(
            "lrwxrwxrwx root   root    2019-07-17 05:28 test_dir -> /data/local/original_test_dir");
    when(adb.runShell(
            eq(SERIAL),
            eq(AndroidFileUtil.ADB_SHELL_LIST_FILES + " -l -L " + dirParentDir),
            eq(AndroidFileUtil.DEFAULT_LS_COMMAND_TIMEOUT),
            any(LineCallback.class)))
        .thenReturn("drwxrwx--x root   root    2019-07-18 15:16 test_dir");

    assertThat(androidFileUtil.getFileInfo(SERIAL, dirPath, /* followSymlink= */ true))
        .hasValue(
            FileInfo.builder()
                .setPath(dirPath)
                .setType(FileType.SYMLINK)
                .setSymlinkType(FileType.DIR)
                .setPermissions(FilePermissions.from("rwxrwxrwx"))
                .build());
  }

  @Test
  public void getPushedFileOrDirFinalDestinationPathOnDevice_srcIsFile_desIsExistedFile()
      throws Exception {
    androidFileUtil =
        spy(
            new AndroidFileUtil(
                adb, fileUtil, androidUserUtil, androidSystemSettingUtil, androidSystemSpecUtil));
    String srcFilePathOnHost = "/path/to/srcFile";
    String desFilePathOnDevice = "/data/local/desFile";
    doReturn(false).when(androidFileUtil).isDirExist(SERIAL, desFilePathOnDevice);
    when(fileUtil.isDirExist(srcFilePathOnHost)).thenReturn(false);

    assertThat(
            androidFileUtil.getPushedFileOrDirFinalDestinationPathOnDevice(
                SERIAL, srcFilePathOnHost, desFilePathOnDevice))
        .isEqualTo(desFilePathOnDevice);
  }

  @Test
  public void getPushedFileOrDirFinalDestinationPathOnDevice_srcIsFile_desIsExistedDir()
      throws Exception {
    androidFileUtil =
        spy(
            new AndroidFileUtil(
                adb, fileUtil, androidUserUtil, androidSystemSettingUtil, androidSystemSpecUtil));
    String srcFilePathOnHost = "/path/to/srcFile";
    String desDirPathOnDevice = "/data/local/desDir/";
    doReturn(true).when(androidFileUtil).isDirExist(SERIAL, desDirPathOnDevice);
    when(fileUtil.isDirExist(srcFilePathOnHost)).thenReturn(false);

    assertThat(
            androidFileUtil.getPushedFileOrDirFinalDestinationPathOnDevice(
                SERIAL, srcFilePathOnHost, desDirPathOnDevice))
        .isEqualTo(PathUtil.join(desDirPathOnDevice, PathUtil.basename(srcFilePathOnHost)));
  }

  @Test
  public void getPushedFileOrDirFinalDestinationPathOnDevice_srcIsFile_desIsNotExistedFile()
      throws Exception {
    androidFileUtil =
        spy(
            new AndroidFileUtil(
                adb, fileUtil, androidUserUtil, androidSystemSettingUtil, androidSystemSpecUtil));
    String srcFilePathOnHost = "/path/to/srcFile";
    String desFilePathOnDevice = "/data/local/desFile";
    doReturn(false).when(androidFileUtil).isDirExist(SERIAL, desFilePathOnDevice);
    when(fileUtil.isDirExist(srcFilePathOnHost)).thenReturn(false);

    assertThat(
            androidFileUtil.getPushedFileOrDirFinalDestinationPathOnDevice(
                SERIAL, srcFilePathOnHost, desFilePathOnDevice))
        .isEqualTo(desFilePathOnDevice);
  }

  @Test
  public void getPushedFileOrDirFinalDestinationPathOnDevice_srcIsFile_desIsNotExistedDir()
      throws Exception {
    androidFileUtil =
        spy(
            new AndroidFileUtil(
                adb, fileUtil, androidUserUtil, androidSystemSettingUtil, androidSystemSpecUtil));
    String srcFilePathOnHost = "/path/to/srcFile";
    String desDirPathOnDevice = "/data/local/desDir/";
    doReturn(false).when(androidFileUtil).isDirExist(SERIAL, desDirPathOnDevice);
    when(fileUtil.isDirExist(srcFilePathOnHost)).thenReturn(false);

    assertThat(
            androidFileUtil.getPushedFileOrDirFinalDestinationPathOnDevice(
                SERIAL, srcFilePathOnHost, desDirPathOnDevice))
        .isEmpty();
  }

  @Test
  public void getPushedFileOrDirFinalDestinationPathOnDevice_srcIsDir_desIsExistedFile()
      throws Exception {
    androidFileUtil =
        spy(
            new AndroidFileUtil(
                adb, fileUtil, androidUserUtil, androidSystemSettingUtil, androidSystemSpecUtil));
    String srcDirPathOnHost = "/path/to/srcDir";
    String desFilePathOnDevice = "/data/local/desFile";
    doReturn(true).when(androidFileUtil).isFileOrDirExisted(SERIAL, desFilePathOnDevice);
    doReturn(false).when(androidFileUtil).isDirExist(SERIAL, desFilePathOnDevice);
    when(fileUtil.isDirExist(srcDirPathOnHost)).thenReturn(true);

    assertThat(
            androidFileUtil.getPushedFileOrDirFinalDestinationPathOnDevice(
                SERIAL, srcDirPathOnHost, desFilePathOnDevice))
        .isEmpty();
  }

  @Test
  public void getPushedFileOrDirFinalDestinationPathOnDevice_srcIsDir_desIsExistedDir()
      throws Exception {
    androidFileUtil =
        spy(
            new AndroidFileUtil(
                adb, fileUtil, androidUserUtil, androidSystemSettingUtil, androidSystemSpecUtil));
    String srcDirPathOnHost = "/path/to/srcDir";
    String desDirPathOnDevice = "/data/local/desDir";
    doReturn(true).when(androidFileUtil).isFileOrDirExisted(SERIAL, desDirPathOnDevice);
    doReturn(true).when(androidFileUtil).isDirExist(SERIAL, desDirPathOnDevice);
    when(fileUtil.isDirExist(srcDirPathOnHost)).thenReturn(true);

    assertThat(
            androidFileUtil.getPushedFileOrDirFinalDestinationPathOnDevice(
                SERIAL, srcDirPathOnHost, desDirPathOnDevice))
        .isEqualTo(PathUtil.join(desDirPathOnDevice, PathUtil.basename(srcDirPathOnHost)));
  }

  @Test
  public void getPushedFileOrDirFinalDestinationPathOnDevice_srcIsDir_desIsNotExistedFile()
      throws Exception {
    androidFileUtil =
        spy(
            new AndroidFileUtil(
                adb, fileUtil, androidUserUtil, androidSystemSettingUtil, androidSystemSpecUtil));
    String srcDirPathOnHost = "/path/to/srcDir";
    String desFilePathOnDevice = "/data/local/desFile";
    doReturn(false).when(androidFileUtil).isFileOrDirExisted(SERIAL, desFilePathOnDevice);
    when(fileUtil.isDirExist(srcDirPathOnHost)).thenReturn(true);

    assertThat(
            androidFileUtil.getPushedFileOrDirFinalDestinationPathOnDevice(
                SERIAL, srcDirPathOnHost, desFilePathOnDevice))
        .isEqualTo(desFilePathOnDevice);
  }

  @Test
  public void getPushedFileOrDirFinalDestinationPathOnDevice_srcIsDir_desIsNotExistedDir()
      throws Exception {
    androidFileUtil =
        spy(
            new AndroidFileUtil(
                adb, fileUtil, androidUserUtil, androidSystemSettingUtil, androidSystemSpecUtil));
    String srcDirPathOnHost = "/path/to/srcDir";
    String desDirPathOnDevice = "/data/local/desDir";
    doReturn(false).when(androidFileUtil).isFileOrDirExisted(SERIAL, desDirPathOnDevice);
    when(fileUtil.isDirExist(srcDirPathOnHost)).thenReturn(true);

    assertThat(
            androidFileUtil.getPushedFileOrDirFinalDestinationPathOnDevice(
                SERIAL, srcDirPathOnHost, desDirPathOnDevice))
        .isEqualTo(desDirPathOnDevice);
  }

  @Test
  public void getStorageInfo_external_androidN() throws Exception {
    String externalStoragePath = "/mnt/sdcard";
    when(androidSystemSettingUtil.getDeviceSdkVersion(eq(SERIAL))).thenReturn(27);
    when(adb.runShellWithRetry(
            SERIAL,
            AndroidFileUtil.ADB_SHELL_GET_EXTERNAL_STORAGE,
            AndroidFileUtil.SHORT_COMMAND_TIMEOUT))
        .thenReturn(externalStoragePath);
    when(adb.runShell(SERIAL, "df /mnt/sdcard"))
        .thenReturn(
            "Filesystem     1K-blocks   Used  Available Use% Mounted on\n"
                + "/dev/fuse           26225216   122120  26103096   1% /mnt/sdcard");

    StorageInfo storageInfo = androidFileUtil.getStorageInfo(SERIAL, true);

    assertThat(storageInfo.freeKB()).isEqualTo(26103096L);
    assertThat(storageInfo.totalKB()).isEqualTo(26225216L);
  }

  @Test
  public void getStorageInfo_external_illegalCases() throws Exception {
    String externalStoragePath = "/mnt/sdcard";
    when(androidSystemSettingUtil.getDeviceSdkVersion(eq(SERIAL))).thenReturn(27);
    when(adb.runShellWithRetry(
            SERIAL,
            AndroidFileUtil.ADB_SHELL_GET_EXTERNAL_STORAGE,
            AndroidFileUtil.SHORT_COMMAND_TIMEOUT))
        .thenReturn(externalStoragePath);
    when(adb.runShell(SERIAL, "df /mnt/sdcard"))
        .thenReturn("Device not found")
        .thenReturn(
            "Filesystem               Size     Used     Free   Blksize\n"
                + "/storage/sdcard0         -1.0K     -1.0K     -1.0K   4096\n")
        .thenThrow(
            new MobileHarnessException(
                AndroidErrorId.ANDROID_ADB_SYNC_CMD_EXECUTION_FAILURE, "adb error"));

    for (int i = 0; i < 2; i++) {
      assertThat(
              assertThrows(
                      MobileHarnessException.class,
                      () -> androidFileUtil.getStorageInfo(SERIAL, true))
                  .getErrorId())
          .isEqualTo(AndroidErrorId.ANDROID_FILE_UTIL_INVALID_DISK_INFO);
    }
    assertThat(
            assertThrows(
                    MobileHarnessException.class,
                    () -> androidFileUtil.getStorageInfo(SERIAL, true))
                .getErrorId())
        .isEqualTo(AndroidErrorId.ANDROID_FILE_UTIL_GET_DISK_INFO_ERROR);
  }

  @Test
  public void getStorageInfo_internal_preAndroidN() throws Exception {
    when(adb.runShell(SERIAL, AndroidFileUtil.ADB_SHELL_GET_INTERNAL_STORAGE))
        .thenReturn(
            "Filesystem               Size     Used     Free   Blksize\n"
                + "/data     2.9G   848.2M     2.1G   4096\n");

    StorageInfo storageInfo = androidFileUtil.getStorageInfo(SERIAL, false);

    assertThat(storageInfo.freeKB()).isEqualTo((long) (2.1 * (1 << 20)));
    assertThat(storageInfo.totalKB()).isEqualTo((long) (2.9 * (1 << 20)));
  }

  @Test
  public void isDirExist() throws Exception {
    String fileOrDirParentDirPath = "/sdcard/dir/";
    String fileOrDirBasename = "test";
    String fileOrDirPath = PathUtil.join(fileOrDirParentDirPath, fileOrDirBasename);
    when(adb.runShell(
            eq(SERIAL),
            eq(AndroidFileUtil.ADB_SHELL_LIST_FILES + " -l " + fileOrDirParentDirPath),
            eq(AndroidFileUtil.DEFAULT_LS_COMMAND_TIMEOUT),
            any(LineCallback.class)))
        .thenReturn("drwxrwxrwx root   root    2019-07-17 05:28 " + fileOrDirBasename)
        .thenReturn("-rwxrwxrwx root   root    2019-07-17 05:29 " + fileOrDirBasename)
        .thenReturn("");
    when(adb.runShellWithRetry(SERIAL, "ls " + fileOrDirPath))
        .thenReturn(AndroidFileUtil.OUTPUT_NO_FILE_OR_DIR);

    assertThat(androidFileUtil.isDirExist(SERIAL, fileOrDirPath)).isTrue();
    assertThat(androidFileUtil.isDirExist(SERIAL, fileOrDirPath)).isFalse();
    assertThat(androidFileUtil.isDirExist(SERIAL, fileOrDirPath)).isFalse();
  }

  @Test
  public void isDirExist_symlink() throws Exception {
    String fileOrDirParentDirPath = "/sdcard/dir/";
    String fileOrDirBasename = "test";
    String fileOrDirPath = PathUtil.join(fileOrDirParentDirPath, fileOrDirBasename);

    when(adb.runShell(
            eq(SERIAL),
            eq(AndroidFileUtil.ADB_SHELL_LIST_FILES + " -l " + fileOrDirParentDirPath),
            eq(AndroidFileUtil.DEFAULT_LS_COMMAND_TIMEOUT),
            any(LineCallback.class)))
        .thenReturn(
            "lrwxrwxrwx root   root    2019-07-17 05:28 "
                + fileOrDirBasename
                + " -> /linked_target")
        .thenReturn(
            "lrwxrwxrwx root   root    2019-07-17 05:29 "
                + fileOrDirBasename
                + " -> /linked_target")
        .thenReturn(
            "lrwxrwxrwx root   root    2019-07-17 05:29 "
                + fileOrDirBasename
                + " -> /linked_target");
    when(adb.runShell(
            eq(SERIAL),
            eq(AndroidFileUtil.ADB_SHELL_LIST_FILES + " -l -L " + fileOrDirParentDirPath),
            eq(AndroidFileUtil.DEFAULT_LS_COMMAND_TIMEOUT),
            any(LineCallback.class)))
        .thenReturn("drwxrwx--x root   root    2019-07-18 15:16 " + fileOrDirBasename)
        .thenReturn("-rwxrwx--x root   root    2019-07-18 15:16 " + fileOrDirBasename)
        .thenAnswer(invocation -> {
          LineCallback callback = (LineCallback) invocation.getArguments()[3];
          callback.onLine(String.format("ls: //%s: No such file or directory", fileOrDirBasename));
          throw new MobileHarnessException(
              AndroidErrorId.ANDROID_ADB_SYNC_CMD_EXECUTION_FAILURE, "Failed to execute command");
        });

    assertThat(androidFileUtil.isDirExist(SERIAL, fileOrDirPath)).isTrue();
    assertThat(androidFileUtil.isDirExist(SERIAL, fileOrDirPath)).isFalse();
    assertThat(androidFileUtil.isDirExist(SERIAL, fileOrDirPath)).isFalse();
  }

  @Test
  public void isFileExist() throws Exception {
    String fileOrDirParentDirPath = "/sdcard/dir/";
    String fileOrDirBasename = "test";
    String fileOrDirPath = PathUtil.join(fileOrDirParentDirPath, fileOrDirBasename);
    when(adb.runShell(
            eq(SERIAL),
            eq(AndroidFileUtil.ADB_SHELL_LIST_FILES + " -l " + fileOrDirParentDirPath),
            eq(AndroidFileUtil.DEFAULT_LS_COMMAND_TIMEOUT),
            any(LineCallback.class)))
        .thenReturn("drwxrwxrwx root   root    2019-07-17 05:28 " + fileOrDirBasename)
        .thenReturn("-rwxrwxrwx root   root    2019-07-17 05:29 " + fileOrDirBasename)
        .thenReturn("");
    when(adb.runShellWithRetry(SERIAL, "ls " + fileOrDirPath))
        .thenReturn(AndroidFileUtil.OUTPUT_NO_FILE_OR_DIR);

    assertThat(androidFileUtil.isFileExist(SERIAL, fileOrDirPath)).isFalse();
    assertThat(androidFileUtil.isFileExist(SERIAL, fileOrDirPath)).isTrue();
    assertThat(androidFileUtil.isFileExist(SERIAL, fileOrDirPath)).isFalse();
  }

  @Test
  public void isFileExist_symlink() throws Exception {
    String fileOrDirParentDirPath = "/sdcard/dir/";
    String fileOrDirBasename = "test";
    String fileOrDirPath = PathUtil.join(fileOrDirParentDirPath, fileOrDirBasename);

    when(adb.runShell(
            eq(SERIAL),
            eq(AndroidFileUtil.ADB_SHELL_LIST_FILES + " -l " + fileOrDirParentDirPath),
            eq(AndroidFileUtil.DEFAULT_LS_COMMAND_TIMEOUT),
            any(LineCallback.class)))
        .thenReturn(
            "lrwxrwxrwx root   root    2019-07-17 05:28 "
                + fileOrDirBasename
                + " -> /linked_target")
        .thenReturn(
            "lrwxrwxrwx root   root    2019-07-17 05:29 "
                + fileOrDirBasename
                + " -> /linked_target")
        .thenReturn(
            "lrwxrwxrwx root   root    2019-07-17 05:29 "
                + fileOrDirBasename
                + " -> /linked_target");
    when(adb.runShell(
            eq(SERIAL),
            eq(AndroidFileUtil.ADB_SHELL_LIST_FILES + " -l -L " + fileOrDirParentDirPath),
            eq(AndroidFileUtil.DEFAULT_LS_COMMAND_TIMEOUT),
            any(LineCallback.class)))
        .thenReturn("drwxrwx--x root   root    2019-07-18 15:16 " + fileOrDirBasename)
        .thenReturn("-rwxrwx--x root   root    2019-07-18 15:16 " + fileOrDirBasename)
        .thenAnswer(invocation -> {
          LineCallback callback = (LineCallback) invocation.getArguments()[3];
          callback.onLine(String.format("ls: //%s: No such file or directory", fileOrDirBasename));
          throw new MobileHarnessException(
              AndroidErrorId.ANDROID_ADB_SYNC_CMD_EXECUTION_FAILURE, "Failed to execute command");
        });

    assertThat(androidFileUtil.isFileExist(SERIAL, fileOrDirPath)).isFalse();
    assertThat(androidFileUtil.isFileExist(SERIAL, fileOrDirPath)).isTrue();
    assertThat(androidFileUtil.isFileExist(SERIAL, fileOrDirPath)).isFalse();
  }

  @Test
  public void isFileOrDirExisted() throws Exception {
    String fileOrDirPath = "/sdcard/test";
    when(adb.runShellWithRetry(SERIAL, AndroidFileUtil.ADB_SHELL_LIST_FILES + " " + fileOrDirPath))
        .thenReturn(fileOrDirPath)
        .thenReturn("error:" + AndroidFileUtil.OUTPUT_NO_FILE_OR_DIR)
        .thenThrow(
            new MobileHarnessException(
                AndroidErrorId.ANDROID_ADB_SYNC_CMD_EXECUTION_FAILURE,
                AndroidFileUtil.OUTPUT_NO_FILE_OR_DIR))
        .thenThrow(
            new MobileHarnessException(
                AndroidErrorId.ANDROID_ADB_SYNC_CMD_EXECUTION_FAILURE, "error"));

    assertThat(androidFileUtil.isFileOrDirExisted(SERIAL, fileOrDirPath)).isTrue();
    assertThat(androidFileUtil.isFileOrDirExisted(SERIAL, fileOrDirPath)).isFalse();
    assertThat(androidFileUtil.isFileOrDirExisted(SERIAL, fileOrDirPath)).isFalse();
    assertThrows(
        MobileHarnessException.class,
        () -> androidFileUtil.isFileOrDirExisted(SERIAL, fileOrDirPath));
  }

  @Test
  public void listFilesInOrder() throws Exception {
    String fileOrDirPath = "/sdcard/test";
    when(adb.runShellWithRetry(SERIAL, AndroidFileUtil.ADB_SHELL_LIST_FILES + " " + fileOrDirPath))
        .thenReturn(fileOrDirPath)
        .thenReturn("file2\n" + "file1\n" + "a.txt\n" + "_132\n" + "ABC\n")
        .thenReturn("error:" + AndroidFileUtil.OUTPUT_NO_FILE_OR_DIR)
        .thenThrow(
            new MobileHarnessException(
                AndroidErrorId.ANDROID_ADB_SYNC_CMD_EXECUTION_FAILURE, "error"));

    assertThat(androidFileUtil.listFilesInOrder(SERIAL, fileOrDirPath))
        .containsExactly(fileOrDirPath);
    assertThat(androidFileUtil.listFilesInOrder(SERIAL, fileOrDirPath))
        .containsExactly("ABC", "_132", "a.txt", "file1", "file2")
        .inOrder();
    assertThat(androidFileUtil.listFilesInOrder(SERIAL, fileOrDirPath)).isEmpty();
    assertThrows(
        MobileHarnessException.class,
        () -> androidFileUtil.listFilesInOrder(SERIAL, fileOrDirPath));
  }

  @Test
  public void makeDirectory() throws Exception {
    String dirPathOnDevice = "/abc";
    when(adb.runShellWithRetry(
            SERIAL,
            String.format(AndroidFileUtil.ADB_SHELL_TEMPLATE_MAKE_DIRECTORY, dirPathOnDevice)))
        .thenReturn("Error")
        .thenReturn("")
        .thenThrow(
            new MobileHarnessException(
                AndroidErrorId.ANDROID_ADB_SYNC_CMD_EXECUTION_FAILURE, "Command Failed"));

    assertThat(
            assertThrows(
                MobileHarnessException.class,
                () -> androidFileUtil.makeDirectory(SERIAL, dirPathOnDevice)))
        .hasMessageThat()
        .contains("Error");
    androidFileUtil.makeDirectory(SERIAL, dirPathOnDevice);
    assertThat(
            assertThrows(
                MobileHarnessException.class,
                () -> androidFileUtil.makeDirectory(SERIAL, dirPathOnDevice)))
        .hasMessageThat()
        .contains("Command Failed");
  }

  @Test
  public void makeDirectory_directoryWithSpace_usesShellEscape() throws Exception {
    String dirPathOnDevice = "/abc/def ghi";
    String escapedDirectory = "'/abc/def ghi'";
    when(adb.runShellWithRetry(
            SERIAL,
            String.format(AndroidFileUtil.ADB_SHELL_TEMPLATE_MAKE_DIRECTORY, escapedDirectory)))
        .thenReturn("");

    androidFileUtil.makeDirectory(SERIAL, dirPathOnDevice);

    verify(adb)
        .runShellWithRetry(
            SERIAL,
            String.format(AndroidFileUtil.ADB_SHELL_TEMPLATE_MAKE_DIRECTORY, escapedDirectory));
  }

  @Test
  public void makeDirectory_noSpaceLeft_satelliteLab() throws Exception {
    String dirPathOnDevice = "/abc";
    when(adb.runShellWithRetry(
            SERIAL,
            String.format(AndroidFileUtil.ADB_SHELL_TEMPLATE_MAKE_DIRECTORY, dirPathOnDevice)))
        .thenThrow(
            new MobileHarnessException(
                AndroidErrorId.ANDROID_ADB_SYNC_CMD_EXECUTION_FAILURE,
                String.format("mkdir: '/abc': %s", AndroidFileUtil.OUTPUT_NO_SPACE)));

    MobileHarnessException e =
        assertThrows(
            MobileHarnessException.class,
            () -> androidFileUtil.makeDirectory(SERIAL, dirPathOnDevice));
    assertThat(e.getErrorId())
        .isEqualTo(AndroidErrorId.ANDROID_FILE_NO_SPACE_TO_MAKE_DIR_IN_SATELLITE_LAB);
  }

  @Test
  public void makeFileExecutable() throws Exception {
    String filePathOnDevice = "/path/to/file";
    when(adb.runShellWithRetry(
            SERIAL,
            String.format(AndroidFileUtil.ADB_SHELL_MAKE_FILE_EXECUTABLE, filePathOnDevice)))
        .thenReturn("")
        .thenThrow(
            new MobileHarnessException(
                AndroidErrorId.ANDROID_ADB_SYNC_CMD_EXECUTION_FAILURE, "Error"));

    androidFileUtil.makeFileExecutable(SERIAL, filePathOnDevice);
    assertThat(
            assertThrows(
                    MobileHarnessException.class,
                    () -> androidFileUtil.makeFileExecutable(SERIAL, filePathOnDevice))
                .getErrorId())
        .isEqualTo(AndroidErrorId.ANDROID_FILE_UTIL_MAKE_FILE_EXECUTABLE_ERROR);
  }

  @Test
  public void makeFileExecutableReadableNonWritable() throws Exception {
    String filePathOnDevice = "/path/to/file";
    when(adb.runShellWithRetry(
            SERIAL,
            String.format(
                AndroidFileUtil.ADB_SHELL_MAKE_FILE_EXECUTABLE_READABLE_NON_WRITEABLE,
                filePathOnDevice)))
        .thenReturn("OK");

    assertThat(androidFileUtil.makeFileExecutableReadableNonWritable(SERIAL, filePathOnDevice))
        .isEqualTo("OK");
  }

  @Test
  public void makeFileExecutableReadableNonWritable_throwsMobileHarnessException()
      throws Exception {
    String filePathOnDevice = "/path/to/file";
    when(adb.runShellWithRetry(
            SERIAL,
            String.format(
                AndroidFileUtil.ADB_SHELL_MAKE_FILE_EXECUTABLE_READABLE_NON_WRITEABLE,
                filePathOnDevice)))
        .thenThrow(
            new MobileHarnessException(
                AndroidErrorId.ANDROID_ADB_SYNC_CMD_EXECUTION_FAILURE, "Error"));

    assertThat(
            assertThrows(
                    MobileHarnessException.class,
                    () ->
                        androidFileUtil.makeFileExecutableReadableNonWritable(
                            SERIAL, filePathOnDevice))
                .getErrorId())
        .isEqualTo(AndroidErrorId.ANDROID_FILE_MAKE_EXECUTABLE_READABLE_NOT_WRITEABLE_ERROR);
  }

  @Test
  public void md5() throws Exception {
    when(adb.runShellWithRetry(SERIAL, AndroidFileUtil.ADB_SHELL_MD5SUM + " " + APK_PATH))
        .thenReturn("9130e3195c42b557e8cf4b532bb92671 " + APK_PATH)
        .thenReturn("No such file or directory")
        .thenReturn("some other error message")
        .thenThrow(
            new MobileHarnessException(
                AndroidErrorId.ANDROID_ADB_SYNC_CMD_EXECUTION_FAILURE, "Error"));

    // Get md5 successfully.
    assertThat(androidFileUtil.md5(SERIAL, APK_PATH)).isEqualTo("9130e3195c42b557e8cf4b532bb92671");
    // Return empty string if APK_PATH doesn't exist.
    assertThat(androidFileUtil.md5(SERIAL, APK_PATH)).isEmpty();
    // Throw exception.
    assertThat(
            assertThrows(MobileHarnessException.class, () -> androidFileUtil.md5(SERIAL, APK_PATH))
                .getErrorId())
        .isEqualTo(AndroidErrorId.ANDROID_FILE_UTIL_INVALID_MD5_OUTPUT);
    assertThat(
            assertThrows(MobileHarnessException.class, () -> androidFileUtil.md5(SERIAL, APK_PATH))
                .getErrorId())
        .isEqualTo(AndroidErrorId.ANDROID_FILE_UTIL_GET_FILE_MD5_ERROR);
  }

  @Test
  public void pull() throws Exception {
    String srcFileOrDirOnDevice = "/sdcard/screenshot";
    String desFileOrDirOnHost = "/var/www/tmp";
    when(adb.runWithRetry(
            eq(SERIAL),
            aryEq(
                new String[] {
                  AndroidFileUtil.ADB_ARG_PULL, srcFileOrDirOnDevice, desFileOrDirOnHost
                })))
        .thenReturn("");
    androidFileUtil.pull(SERIAL, srcFileOrDirOnDevice, desFileOrDirOnHost);
  }

  @Test
  public void push() throws Exception {
    int sdkVersion = 28;
    String desFileOrDirOnDevice = "/sdcard/screenshot";
    String srcFileOrDirOnHost = "/var/www/tmp";

    when(fileUtil.isDirExist(srcFileOrDirOnHost)).thenReturn(false);
    when(adb.runWithRetry(
            eq(SERIAL),
            aryEq(
                new String[] {
                  AndroidFileUtil.ADB_ARG_PUSH, srcFileOrDirOnHost, desFileOrDirOnDevice
                }),
            eq(PUSH_TIME_OUT)))
        .thenReturn("");

    androidFileUtil.push(
        SERIAL, sdkVersion, srcFileOrDirOnHost, desFileOrDirOnDevice, PUSH_TIME_OUT);
  }

  @Test
  public void push_folder() throws Exception {
    int sdkVersion = 28;
    String desFileOrDirParentDirOnDevice = "/sdcard/";
    String desFileOrDirBasenameOnDevice = "www";
    String desFileOrDirOnDevice =
        PathUtil.join(desFileOrDirParentDirOnDevice, desFileOrDirBasenameOnDevice) + "/";
    String srcFileOrDirOnHost = "/var/www/";
    ImmutableList<String> filesInDirOnHost = ImmutableList.of("monkey.jar", "walkman.jar");

    when(fileUtil.isDirExist(srcFileOrDirOnHost)).thenReturn(true);
    when(adb.runShellWithRetry(
            SERIAL, AndroidFileUtil.ADB_SHELL_LIST_FILES + " " + desFileOrDirOnDevice))
        .thenReturn(PathUtil.removeExtraneousSlashes(desFileOrDirOnDevice));
    when(adb.runShell(
            eq(SERIAL),
            eq(AndroidFileUtil.ADB_SHELL_LIST_FILES + " -l " + desFileOrDirParentDirOnDevice),
            eq(AndroidFileUtil.DEFAULT_LS_COMMAND_TIMEOUT),
            any(LineCallback.class)))
        .thenReturn("drwxrwxrwx root   root    2019-07-17 05:28 " + desFileOrDirBasenameOnDevice);
    when(fileUtil.listFilePaths(srcFileOrDirOnHost, true)).thenReturn(filesInDirOnHost);
    when(adb.runWithRetry(eq(SERIAL), any(String[].class))).thenReturn("");

    androidFileUtil.push(
        SERIAL, sdkVersion, srcFileOrDirOnHost, desFileOrDirOnDevice, PUSH_TIME_OUT);
  }

  @Test
  public void push_folder_commandFailed_throwException() throws Exception {
    int sdkVersion = 28;
    String desFileOrDirParentDirOnDevice = "/sdcard/";
    String desFileOrDirBasenameOnDevice = "www";
    String desFileOrDirOnDevice =
        PathUtil.join(desFileOrDirParentDirOnDevice, desFileOrDirBasenameOnDevice) + "/";
    String srcFileOrDirOnHost = "/var/www/";
    ImmutableList<String> filesInDirOnHost = ImmutableList.of("monkey.jar", "walkman.jar");

    when(fileUtil.isDirExist(srcFileOrDirOnHost)).thenReturn(true);
    when(adb.runShellWithRetry(
            SERIAL, AndroidFileUtil.ADB_SHELL_LIST_FILES + " " + desFileOrDirOnDevice))
        .thenReturn(PathUtil.removeExtraneousSlashes(desFileOrDirOnDevice));
    when(adb.runShell(
            eq(SERIAL),
            eq(AndroidFileUtil.ADB_SHELL_LIST_FILES + " -l " + desFileOrDirParentDirOnDevice),
            eq(AndroidFileUtil.DEFAULT_LS_COMMAND_TIMEOUT),
            any(LineCallback.class)))
        .thenReturn("drwxrwxrwx root   root    2019-07-17 05:28 " + desFileOrDirBasenameOnDevice);
    when(fileUtil.listFilePaths(srcFileOrDirOnHost, true))
        .thenReturn(filesInDirOnHost)
        .thenThrow(
            new MobileHarnessException(BasicErrorId.LOCAL_DIR_LIST_FILE_OR_DIRS_ERROR, "Error"));
    when(adb.runWithRetry(eq(SERIAL), any(String[].class), eq(PUSH_TIME_OUT)))
        .thenThrow(
            new MobileHarnessException(
                AndroidErrorId.ANDROID_ADB_SYNC_CMD_EXECUTION_FAILURE, "Error"));

    assertThat(
            assertThrows(
                    MobileHarnessException.class,
                    () ->
                        androidFileUtil.push(
                            SERIAL,
                            sdkVersion,
                            srcFileOrDirOnHost,
                            desFileOrDirOnDevice,
                            PUSH_TIME_OUT))
                .getErrorId())
        .isEqualTo(AndroidErrorId.ANDROID_FILE_UTIL_PUSH_FILE_ADB_ERROR);
    assertThat(
            assertThrows(
                    MobileHarnessException.class,
                    () ->
                        androidFileUtil.push(
                            SERIAL,
                            sdkVersion,
                            srcFileOrDirOnHost,
                            desFileOrDirOnDevice,
                            PUSH_TIME_OUT))
                .getErrorId())
        .isEqualTo(AndroidErrorId.ANDROID_FILE_UTIL_PUSH_FILE_LOCAL_FILE_ERROR);
  }

  @Test
  public void push_toSdcardAndroidDataFails_retriesToTempAndSucceeds() throws Exception {
    int sdkVersion = 30;
    String srcFileOrDirOnHost = "/var/www/infile";
    String desFileOrDirOnDevice = "/sdcard/Android/data/outfile";
    String tmpFileOnDevice = "/data/local/tmp/outfile";

    when(fileUtil.isDirExist(srcFileOrDirOnHost)).thenReturn(false);
    when(adb.runWithRetry(
            eq(SERIAL),
            aryEq(
                new String[] {
                  AndroidFileUtil.ADB_ARG_PUSH, srcFileOrDirOnHost, desFileOrDirOnDevice
                }),
            eq(PUSH_TIME_OUT)))
        .thenThrow(
            new MobileHarnessException(
                AndroidErrorId.ANDROID_ADB_SYNC_CMD_EXECUTION_FAILURE, "remote fchown failed"));
    when(adb.runWithRetry(
            eq(SERIAL),
            aryEq(new String[] {AndroidFileUtil.ADB_ARG_PUSH, srcFileOrDirOnHost, tmpFileOnDevice}),
            eq(PUSH_TIME_OUT)))
        .thenReturn("");
    when(adb.runShellWithRetry(
            eq(SERIAL),
            eq(
                AndroidFileUtil.ADB_SHELL_RENAME_FILES
                    + " "
                    + tmpFileOnDevice
                    + " "
                    + desFileOrDirOnDevice)))
        .thenReturn("");

    androidFileUtil.push(
        SERIAL, sdkVersion, srcFileOrDirOnHost, desFileOrDirOnDevice, PUSH_TIME_OUT);
  }

  @Test
  public void remount_checkResults() throws Exception {
    when(adb.run(eq(SERIAL), aryEq(new String[] {AndroidFileUtil.ADB_ARG_REMOUNT})))
        .thenReturn("remount succeeded")
        .thenReturn("")
        .thenThrow(
            new MobileHarnessException(
                AndroidErrorId.ANDROID_ADB_SYNC_CMD_EXECUTION_FAILURE, "Error"));
    when(androidSystemSpecUtil.isEmulator(eq(SERIAL))).thenReturn(false);

    assertThat(androidFileUtil.remount(SERIAL, true)).isTrue();

    verify(adb).run(eq(SERIAL), aryEq(new String[] {AndroidFileUtil.ADB_ARG_REMOUNT}));
    assertThat(
            assertThrows(MobileHarnessException.class, () -> androidFileUtil.remount(SERIAL, true))
                .getErrorId())
        .isEqualTo(AndroidErrorId.ANDROID_FILE_UTIL_REMOUNT_ERROR);
    assertThat(
            assertThrows(MobileHarnessException.class, () -> androidFileUtil.remount(SERIAL, true))
                .getErrorId())
        .isEqualTo(AndroidErrorId.ANDROID_FILE_UTIL_REMOUNT_ERROR);
  }

  @Test
  public void remount_sdk34_checkResults() throws Exception {
    when(adb.run(eq(SERIAL), aryEq(new String[] {AndroidFileUtil.ADB_ARG_REMOUNT})))
        .thenReturn("Remount succeeded")
        .thenReturn("")
        .thenThrow(
            new MobileHarnessException(
                AndroidErrorId.ANDROID_ADB_SYNC_CMD_EXECUTION_FAILURE, "Error"));
    when(androidSystemSpecUtil.isEmulator(eq(SERIAL))).thenReturn(false);

    assertThat(androidFileUtil.remount(SERIAL, true)).isTrue();

    verify(adb).run(eq(SERIAL), aryEq(new String[] {AndroidFileUtil.ADB_ARG_REMOUNT}));
    assertThat(
            assertThrows(MobileHarnessException.class, () -> androidFileUtil.remount(SERIAL, true))
                .getErrorId())
        .isEqualTo(AndroidErrorId.ANDROID_FILE_UTIL_REMOUNT_ERROR);
    assertThat(
            assertThrows(MobileHarnessException.class, () -> androidFileUtil.remount(SERIAL, true))
                .getErrorId())
        .isEqualTo(AndroidErrorId.ANDROID_FILE_UTIL_REMOUNT_ERROR);
  }

  @Test
  public void remount() throws Exception {
    when(adb.run(eq(SERIAL), aryEq(new String[] {AndroidFileUtil.ADB_ARG_REMOUNT})))
        .thenReturn("")
        .thenThrow(
            new MobileHarnessException(
                AndroidErrorId.ANDROID_ADB_SYNC_CMD_EXECUTION_FAILURE, "Error"));
    when(androidSystemSpecUtil.isEmulator(eq(SERIAL))).thenReturn(false);

    assertThat(androidFileUtil.remount(SERIAL)).isTrue();

    verify(adb).run(eq(SERIAL), aryEq(new String[] {AndroidFileUtil.ADB_ARG_REMOUNT}));
    assertThat(
            assertThrows(MobileHarnessException.class, () -> androidFileUtil.remount(SERIAL))
                .getErrorId())
        .isEqualTo(AndroidErrorId.ANDROID_FILE_UTIL_REMOUNT_ERROR);
  }

  @Test
  public void remount_exitCode11() throws Exception {
    String adbRemountOutput =
        "Failed command with exit_code=11 and success_exit_codes=[0], result=[code=11, out=[Binder"
            + " ioctl to enable oneway spam detection failed: Invalid argument"
            + "Disabling verity for /system"
            + "Disabling verity for /system_ext"
            + "Waited one second for gsiservice (is service started? are binder threads started and"
            + " available?)"
            + "Using overlayfs for /system_ext"
            + "Disabling verity for /vendor"
            + "Using overlayfs for /vendor"
            + "Disabling verity for /product"
            + "Using overlayfs for /product"
            + "Now reboot your device for settings to take effect";
    when(adb.run(eq(SERIAL), aryEq(new String[] {AndroidFileUtil.ADB_ARG_REMOUNT})))
        .thenThrow(
            new MobileHarnessException(
                AndroidErrorId.ANDROID_ADB_SYNC_CMD_EXECUTION_FAILURE, adbRemountOutput));
    when(androidSystemSpecUtil.isEmulator(eq(SERIAL))).thenReturn(false);

    assertThat(androidFileUtil.remount(SERIAL)).isFalse();

    verify(adb).run(eq(SERIAL), aryEq(new String[] {AndroidFileUtil.ADB_ARG_REMOUNT}));
  }

  @Test
  public void remount_exitCode7_noPartitions() throws Exception {
    String adbRemountOutput =
        "Failed command with exit_code=7 and success_exit_codes=[0], result=[code=7, out=[Skipping"
            + " /system for remount\n"
            + "Skipping /system_ext for remount\n"
            + "Skipping /product for remount\n"
            + "Skipping /vendor for remount\n"
            + "remount failed\n"
            + "Skipping /vendor_dlkm for remount\n"
            + "Skipping /odm for remount\n"
            + "Skipping /odm_dlkm for remount\n"
            + "No partitions to remount\n"
            + "], err=[]], command=[adb remount]";
    when(adb.run(eq(SERIAL), aryEq(new String[] {AndroidFileUtil.ADB_ARG_REMOUNT})))
        .thenThrow(
            new MobileHarnessException(
                AndroidErrorId.ANDROID_ADB_SYNC_CMD_EXECUTION_FAILURE, adbRemountOutput));
    when(androidSystemSpecUtil.isEmulator(eq(SERIAL))).thenReturn(false);

    assertThat(androidFileUtil.remount(SERIAL)).isFalse();

    verify(adb).run(eq(SERIAL), aryEq(new String[] {AndroidFileUtil.ADB_ARG_REMOUNT}));
  }

  @Test
  public void remountSDK30Emulator() throws Exception {
    when(adb.run(eq(SERIAL), aryEq(new String[] {"shell", "mount", "-o", "rw,remount", "/"})))
        .thenReturn("")
        .thenThrow(
            new MobileHarnessException(
                AndroidErrorId.ANDROID_ADB_SYNC_CMD_EXECUTION_FAILURE, "Error"));

    when(androidSystemSettingUtil.getDeviceSdkVersion(eq(SERIAL))).thenReturn(30);
    when(androidSystemSpecUtil.isEmulator(eq(SERIAL))).thenReturn(true);

    assertThat(androidFileUtil.remount(SERIAL)).isTrue();

    verify(adb).run(eq(SERIAL), aryEq(new String[] {"shell", "mount", "-o", "rw,remount", "/"}));
    assertThat(
            assertThrows(MobileHarnessException.class, () -> androidFileUtil.remount(SERIAL))
                .getErrorId())
        .isEqualTo(AndroidErrorId.ANDROID_FILE_UTIL_REMOUNT_ERROR);
  }

  @Test
  public void remountSdk33Emulator() throws Exception {
    when(adb.run(eq(SERIAL), aryEq(new String[] {"shell", "remount"})))
        .thenReturn("")
        .thenThrow(
            new MobileHarnessException(
                AndroidErrorId.ANDROID_ADB_SYNC_CMD_EXECUTION_FAILURE, "Error"));

    when(androidSystemSettingUtil.getDeviceSdkVersion(eq(SERIAL))).thenReturn(33);
    when(androidSystemSpecUtil.isEmulator(eq(SERIAL))).thenReturn(true);

    assertThat(androidFileUtil.remount(SERIAL)).isTrue();

    verify(adb).run(eq(SERIAL), aryEq(new String[] {"shell", "remount"}));
    assertThat(
            assertThrows(MobileHarnessException.class, () -> androidFileUtil.remount(SERIAL))
                .getErrorId())
        .isEqualTo(AndroidErrorId.ANDROID_FILE_UTIL_REMOUNT_ERROR);
  }

  @Test
  public void remountSdk36Emulator() throws Exception {
    when(adb.run(eq(SERIAL), aryEq(new String[] {"shell", "remount"})))
        .thenReturn("")
        .thenThrow(
            new MobileHarnessException(
                AndroidErrorId.ANDROID_ADB_SYNC_CMD_EXECUTION_FAILURE, "Error"));

    when(androidSystemSettingUtil.getDeviceSdkVersion(eq(SERIAL))).thenReturn(36);
    when(androidSystemSpecUtil.isEmulator(eq(SERIAL))).thenReturn(true);

    assertThat(androidFileUtil.remount(SERIAL)).isTrue();

    verify(adb).run(eq(SERIAL), aryEq(new String[] {"shell", "remount"}));
    assertThat(
            assertThrows(MobileHarnessException.class, () -> androidFileUtil.remount(SERIAL))
                .getErrorId())
        .isEqualTo(AndroidErrorId.ANDROID_FILE_UTIL_REMOUNT_ERROR);
  }

  @Test
  public void removeFiles() throws Exception {
    String fileOrDirPathPattern = "/sdcard\"'(xxxx";
    String args =
        String.format(
            AndroidFileUtil.ADB_SHELL_TEMPLATE_REMOVE_FILES_PATTERN, "'/sdcard\"'\\''(xxxx'");
    when(adb.runShellWithRetry(SERIAL, args, Duration.ofSeconds(60)))
        .thenReturn("error:" + AndroidFileUtil.OUTPUT_NO_FILE_OR_DIR)
        .thenReturn("error")
        .thenThrow(
            new MobileHarnessException(
                AndroidErrorId.ANDROID_ADB_SYNC_CMD_EXECUTION_FAILURE, "adb error"));

    androidFileUtil.removeFiles(SERIAL, fileOrDirPathPattern);
    assertThrows(
        MobileHarnessException.class,
        () -> androidFileUtil.removeFiles(SERIAL, fileOrDirPathPattern));
    assertThrows(
        MobileHarnessException.class,
        () -> androidFileUtil.removeFiles(SERIAL, fileOrDirPathPattern));
  }

  @Test
  public void removeGlobFiles() throws Exception {
    String fileOrDirPathPattern = "/sdcard/s*";
    String args =
        String.format(
            AndroidFileUtil.ADB_SHELL_TEMPLATE_REMOVE_FILES_PATTERN, fileOrDirPathPattern);
    when(adb.runShellWithRetry(SERIAL, args, Duration.ofSeconds(60)))
        .thenReturn("error:" + AndroidFileUtil.OUTPUT_NO_FILE_OR_DIR)
        .thenReturn("error");

    androidFileUtil.removeFiles(SERIAL, fileOrDirPathPattern);
    assertThrows(
        MobileHarnessException.class,
        () -> androidFileUtil.removeFiles(SERIAL, fileOrDirPathPattern));
  }

  @Test
  public void removeFiles_invalidArgument_throwException() throws Exception {
    String fileOrDirPathPattern = "/sdcard/test_dir/.";
    String args =
        String.format(
            AndroidFileUtil.ADB_SHELL_TEMPLATE_REMOVE_FILES_PATTERN, fileOrDirPathPattern);
    when(adb.runShellWithRetry(SERIAL, args, Duration.ofSeconds(60)))
        .thenThrow(
            new MobileHarnessException(
                AndroidErrorId.ANDROID_ADB_SYNC_CMD_EXECUTION_FAILURE,
                String.format(
                    "rm: %s%s",
                    fileOrDirPathPattern, AndroidFileUtil.INVALID_ARGUMENT_REMOVE_FILES)));

    assertThat(
            assertThrows(
                    MobileHarnessException.class,
                    () -> androidFileUtil.removeFiles(SERIAL, fileOrDirPathPattern))
                .getErrorId())
        .isEqualTo(AndroidErrorId.ANDROID_FILE_UTIL_REMOVE_FILE_INVALID_ARGUMENT);
  }

  @Test
  public void renameFiles() throws Exception {
    String srcFileName = "/sdcard/new_file";
    String desFileName = "/sdcard/old_file";
    when(adb.runShellWithRetry(
            SERIAL, AndroidFileUtil.ADB_SHELL_RENAME_FILES + " " + srcFileName + " " + desFileName))
        .thenReturn(" ")
        .thenReturn("error");

    androidFileUtil.renameFiles(SERIAL, srcFileName, desFileName);
    assertThrows(
        MobileHarnessException.class,
        () -> androidFileUtil.renameFiles(SERIAL, srcFileName, desFileName));
  }

  @Test
  public void createSymlink_retryFails() throws Exception {
    String srcFileOrDirPath = "/sdcard/srcdir";
    String desFileOrDirPath = "/sdcard/symlink/";
    when(adb.runShellWithRetry(
            SERIAL,
            String.format(
                AndroidFileUtil.ADB_SHELL_TEMPLATE_CREATE_SYMLINK,
                srcFileOrDirPath,
                desFileOrDirPath)))
        .thenReturn(" ")
        .thenReturn("error");

    androidFileUtil.createSymlink(SERIAL, srcFileOrDirPath, desFileOrDirPath);
    MobileHarnessException e =
        assertThrows(
            MobileHarnessException.class,
            () -> androidFileUtil.createSymlink(SERIAL, srcFileOrDirPath, desFileOrDirPath));
    assertThat(e.getErrorId()).isEqualTo(AndroidErrorId.ANDROID_FILE_UTIL_CREATE_SYMLINK_ERROR);
    assertThat(e).hasMessageThat().contains("error");
  }

  @Test
  public void createSymlink_retryFails_throwException() throws Exception {
    String srcFileOrDirPath = "/sdcard/srcdir";
    String desFileOrDirPath = "/sdcard/symlink/";
    when(adb.runShellWithRetry(
            SERIAL,
            String.format(
                AndroidFileUtil.ADB_SHELL_TEMPLATE_CREATE_SYMLINK,
                srcFileOrDirPath,
                desFileOrDirPath)))
        .thenReturn("")
        .thenThrow(
            new MobileHarnessException(
                AndroidErrorId.ANDROID_FILE_UTIL_CREATE_SYMLINK_ERROR, "Error"));

    androidFileUtil.createSymlink(SERIAL, srcFileOrDirPath, desFileOrDirPath);
    MobileHarnessException e =
        assertThrows(
            MobileHarnessException.class,
            () -> androidFileUtil.createSymlink(SERIAL, srcFileOrDirPath, desFileOrDirPath));
    assertThat(e.getErrorId()).isEqualTo(AndroidErrorId.ANDROID_FILE_UTIL_CREATE_SYMLINK_ERROR);
    assertThat(e).hasMessageThat().contains("Error");
  }

  @Test
  public void setFileSecurityContext_succeeds() throws Exception {
    String securityContext = "u:object_r:system_file:s0";
    String filePath = "/sdcard/test_file";
    when(adb.runShellWithRetry(SERIAL, String.format("chcon -R %s %s", securityContext, filePath)))
        .thenReturn("something");
    assertThat(androidFileUtil.setFileSecurityContext(SERIAL, filePath, securityContext))
        .isEqualTo("something");
  }

  private void assertListFilesEscapedPath(String inputPath, String expectedEscapedPath)
      throws Exception {
    when(adb.runShellWithRetry(SERIAL, "ls -l " + expectedEscapedPath)).thenReturn("ok");

    assertThat(androidFileUtil.listFiles(SERIAL, inputPath)).isEqualTo("ok");
  }

  private void assertRemoveFilesEscapedPattern(String inputPattern, String expectedEscapedPattern)
      throws Exception {
    String expectedCmd =
        String.format(
            AndroidFileUtil.ADB_SHELL_TEMPLATE_REMOVE_FILES_PATTERN, expectedEscapedPattern);
    when(adb.runShellWithRetry(SERIAL, expectedCmd, Duration.ofSeconds(60))).thenReturn("");

    androidFileUtil.removeFiles(SERIAL, inputPattern);

    verify(adb).runShellWithRetry(SERIAL, expectedCmd, Duration.ofSeconds(60));
  }

  @Test
  public void listFiles_escapesShellMetacharactersAndPreservesGlob() throws Exception {
    assertListFilesEscapedPath("", "''");
    assertListFilesEscapedPath("/sdcard/out.txt", "/sdcard/out.txt");
    assertListFilesEscapedPath("*", "*");
    assertListFilesEscapedPath("**", "**");
    assertListFilesEscapedPath("*a", "*a");
    assertListFilesEscapedPath("*a b", "*'a b'");
    assertListFilesEscapedPath("/data/local/tmp/*.apk", "/data/local/tmp/*.apk");
    assertListFilesEscapedPath("/sdcard/s*", "/sdcard/s*");
    assertListFilesEscapedPath("/sdcard/a $(id)", "'/sdcard/a $(id)'");
    assertListFilesEscapedPath("/sdcard/a b/*.apk", "'/sdcard/a b/'*.apk");
    assertListFilesEscapedPath("/sdcard/*;echo hi", "/sdcard/*';echo hi'");
    assertListFilesEscapedPath("/sdcard/a b/*;echo hi", "'/sdcard/a b/'*';echo hi'");
    assertListFilesEscapedPath("/sdcard/a $(id)/*;echo hi", "'/sdcard/a $(id)/'*';echo hi'");
    assertListFilesEscapedPath("/sdcard/'*'$(id)", "'/sdcard/'\\'''*''\\''$(id)'");
  }

  @Test
  public void listFiles_leadingDashPath_prefixesCurrentDir() throws Exception {
    assertListFilesEscapedPath("-rf*", "./-rf*");
    assertListFilesEscapedPath("-{a*,b*}", "./-{a*,b*}");
    assertListFilesEscapedPath("-i", "./-i");
    assertListFilesEscapedPath("-a b", "'./-a b'");
  }

  @Test
  public void removeFiles_safeBraceGlob_preservesSingleFlatWildcardGroup() throws Exception {
    assertRemoveFilesEscapedPattern(
        "/data/user/0/pkg/files/{ocr*,lens*,inpainting*}",
        "/data/user/0/pkg/files/{ocr*,lens*,inpainting*}");
    assertRemoveFilesEscapedPattern(
        "/sdcard/a b/{ocr*,lens*}/out;id", "'/sdcard/a b/'{ocr*,lens*}'/out;id'");
    assertRemoveFilesEscapedPattern("{ocr*,lens*}", "{ocr*,lens*}");
    assertRemoveFilesEscapedPattern("/dir/{a,b}*", "/dir/{a,b}*");
    assertRemoveFilesEscapedPattern("/dir/{dir1,dir2}/*.pb", "/dir/{dir1,dir2}/*.pb");
    assertRemoveFilesEscapedPattern("/dir/{ocr*,exact_file}", "/dir/{ocr*,exact_file}");
    assertRemoveFilesEscapedPattern("/sdcard/*{.png,.jpg}", "/sdcard/*{.png,.jpg}");
  }

  @Test
  public void removeFiles_unsafeOrLiteralBraces_quotesBraces() throws Exception {
    assertRemoveFilesEscapedPattern("/sdcard/file{1,2}.txt", "'/sdcard/file{1,2}.txt'");
    assertRemoveFilesEscapedPattern("/sdcard/{a*}", "'/sdcard/{a'*'}'");
    assertRemoveFilesEscapedPattern("/sdcard/a{*,/etc/passwd}", "'/sdcard/a{'*',/etc/passwd}'");
    assertRemoveFilesEscapedPattern("/sdcard/{-rf*,a*}", "'/sdcard/{-rf'*,a*'}'");
    assertRemoveFilesEscapedPattern("/sdcard/{a*..b,c*}", "'/sdcard/{a'*..b,c*'}'");
    assertRemoveFilesEscapedPattern("/dir/.{.,a}/*", "'/dir/.{.,a}/'*");
    assertRemoveFilesEscapedPattern("/sdcard/{a*;id,b*}", "'/sdcard/{a'*';id,b'*'}'");
    assertRemoveFilesEscapedPattern("/sdcard/{a*,b*}{c*,d*}", "'/sdcard/{a'*,b*'}{c'*,d*'}'");
  }

  @Test
  public void removeFiles_globWithShellMetacharactersAndLeadingDash_escapesSafely()
      throws Exception {
    assertRemoveFilesEscapedPattern("/sdcard/a b/*;echo hi", "'/sdcard/a b/'*';echo hi'");
    assertRemoveFilesEscapedPattern("-rf*", "./-rf*");
    assertRemoveFilesEscapedPattern("-{a*,b*}", "./-{a*,b*}");
  }

  @Test
  public void getFileInfo_escapesParentDirectoryInLsAndFollowSymlink() throws Exception {
    String targetPath = "/sdcard/dir $(id)/link";
    when(adb.runShell(
            eq(SERIAL),
            eq("ls -l '/sdcard/dir $(id)/'"),
            eq(AndroidFileUtil.DEFAULT_LS_COMMAND_TIMEOUT),
            any(LineCallback.class)))
        .thenReturn("lrwxrwxrwx root   root    2019-07-17 05:28 link -> /sdcard/target");
    when(adb.runShell(
            eq(SERIAL),
            eq("ls -l -L '/sdcard/dir $(id)/'"),
            eq(AndroidFileUtil.DEFAULT_LS_COMMAND_TIMEOUT),
            any(LineCallback.class)))
        .thenReturn("-rw-rw-rw- root   root    2019-07-17 05:28 link");

    assertThat(androidFileUtil.getFileInfo(SERIAL, targetPath, /* followSymlink= */ true))
        .hasValue(
            FileInfo.builder()
                .setPath(targetPath)
                .setType(FileType.SYMLINK)
                .setSymlinkType(FileType.FILE)
                .setPermissions(FilePermissions.from("rwxrwxrwx"))
                .build());
  }

  @Test
  public void renameFiles_escapesSourceAndDestinationPaths() throws Exception {
    when(adb.runShellWithRetry(SERIAL, "mv '/data/local/tmp/a b' '/sdcard/c $(id)'"))
        .thenReturn("");

    androidFileUtil.renameFiles(SERIAL, "/data/local/tmp/a b", "/sdcard/c $(id)");

    verify(adb).runShellWithRetry(SERIAL, "mv '/data/local/tmp/a b' '/sdcard/c $(id)'");
  }

  @Test
  public void catFile_escapesPath() throws Exception {
    when(adb.runShell(SERIAL, "cat '/sdcard/a b;id'")).thenReturn("ok");
    when(adb.runShell(SERIAL, "cat ./-n")).thenReturn("dash");

    assertThat(androidFileUtil.catFile(SERIAL, "/sdcard/a b;id")).isEqualTo("ok");
    assertThat(androidFileUtil.catFile(SERIAL, "-n")).isEqualTo("dash");
  }

  @Test
  public void getSharedPrefs_escapesPackageAndFileName() throws Exception {
    when(adb.runShell(
            SERIAL, "run-as 'com.example;id' cat '/data/data/com.example;id/shared_prefs/a b.xml'"))
        .thenReturn("<map/>");

    assertThat(androidFileUtil.getSharedPrefs(SERIAL, "com.example;id", "a b.xml")).isEmpty();
  }

  @Test
  public void getSharedPrefs_invalidPackageName_throwsException() {
    MobileHarnessException leadingDash =
        assertThrows(
            MobileHarnessException.class,
            () -> androidFileUtil.getSharedPrefs(SERIAL, "--user", "prefs.xml"));
    MobileHarnessException empty =
        assertThrows(
            MobileHarnessException.class,
            () -> androidFileUtil.getSharedPrefs(SERIAL, "", "prefs.xml"));

    assertThat(leadingDash.getErrorId())
        .isEqualTo(AndroidErrorId.ANDROID_FILE_UTIL_ILLEGAL_ARGUMENT);
    assertThat(empty.getErrorId()).isEqualTo(AndroidErrorId.ANDROID_FILE_UTIL_ILLEGAL_ARGUMENT);
    verifyNoInteractions(adb);
  }

  @Test
  public void listFiles_escapesExtraArgsAndSkipsNullOrEmpty() throws Exception {
    when(adb.runShellWithRetry(SERIAL, "ls -l --full-time '/sdcard/a b'")).thenReturn("file1");
    when(adb.runShellWithRetry(SERIAL, "ls -l '--foo;id' /sdcard/out")).thenReturn("file2");
    when(adb.runShellWithRetry(SERIAL, "ls -l --full-time /sdcard/out")).thenReturn("file3");

    assertThat(
            androidFileUtil.listFiles(
                SERIAL, "/sdcard/a b", /* showDetails= */ true, "--full-time"))
        .isEqualTo("file1");
    assertThat(
            androidFileUtil.listFiles(SERIAL, "/sdcard/out", /* showDetails= */ true, "--foo;id"))
        .isEqualTo("file2");
    assertThat(
            androidFileUtil.listFiles(
                SERIAL, "/sdcard/out", /* showDetails= */ true, "", null, "--full-time"))
        .isEqualTo("file3");
  }

  @Test
  public void getStorageInfo_external_escapesExternalStoragePath() throws Exception {
    when(androidSystemSettingUtil.getDeviceSdkVersion(SERIAL)).thenReturn(27);
    when(adb.runShellWithRetry(
            SERIAL,
            AndroidFileUtil.ADB_SHELL_GET_EXTERNAL_STORAGE,
            AndroidFileUtil.SHORT_COMMAND_TIMEOUT))
        .thenReturn("/mnt/sd card;id");
    when(adb.runShell(SERIAL, "df '/mnt/sd card;id'"))
        .thenReturn(
            """
            Filesystem               Size     Used     Free   Blksize
            /mnt/sd_card             2.0G     1.0G     1.0G   4096
            """);

    StorageInfo storageInfo = androidFileUtil.getStorageInfo(SERIAL, /* isExternal= */ true);

    assertThat(storageInfo.freeKB()).isEqualTo(1L << 20);
    assertThat(storageInfo.totalKB()).isEqualTo(2L << 20);
  }

  @Test
  public void makeFileExecutable_escapesPath() throws Exception {
    when(adb.runShellWithRetry(SERIAL, "chmod 777 '/data/local/tmp/a b'")).thenReturn("ok");

    assertThat(androidFileUtil.makeFileExecutable(SERIAL, "/data/local/tmp/a b")).isEqualTo("ok");
  }

  @Test
  public void makeFileExecutableReadableNonWritable_escapesPath() throws Exception {
    when(adb.runShellWithRetry(SERIAL, "chmod 555 '/data/local/tmp/a b'")).thenReturn("ok");

    assertThat(androidFileUtil.makeFileExecutableReadableNonWritable(SERIAL, "/data/local/tmp/a b"))
        .isEqualTo("ok");
  }

  @Test
  public void md5_escapesPath() throws Exception {
    when(adb.runShellWithRetry(SERIAL, "md5sum '/sdcard/a b'"))
        .thenReturn("9130e3195c42b557e8cf4b532bb92671 /sdcard/a b");

    assertThat(androidFileUtil.md5(SERIAL, "/sdcard/a b"))
        .isEqualTo("9130e3195c42b557e8cf4b532bb92671");
  }

  @Test
  public void createSymlink_escapesSourceAndDestinationPaths() throws Exception {
    when(adb.runShellWithRetry(SERIAL, "ln -s '/sdcard/a b' '/sdcard/c;d'")).thenReturn("");

    androidFileUtil.createSymlink(SERIAL, "/sdcard/a b", "/sdcard/c;d");

    verify(adb).runShellWithRetry(SERIAL, "ln -s '/sdcard/a b' '/sdcard/c;d'");
  }

  @Test
  public void setFileSecurityContext_escapesContextAndPath() throws Exception {
    when(adb.runShellWithRetry(SERIAL, "chcon -R 'u:r;id' '/sdcard/a b'")).thenReturn("ok");

    assertThat(androidFileUtil.setFileSecurityContext(SERIAL, "/sdcard/a b", "u:r;id"))
        .isEqualTo("ok");
  }

  @Test
  public void setFileSecurityContext_invalidContext_throwsException() {
    MobileHarnessException leadingDash =
        assertThrows(
            MobileHarnessException.class,
            () -> androidFileUtil.setFileSecurityContext(SERIAL, "/sdcard/a", "--reference=/foo"));
    MobileHarnessException empty =
        assertThrows(
            MobileHarnessException.class,
            () -> androidFileUtil.setFileSecurityContext(SERIAL, "/sdcard/a", ""));

    assertThat(leadingDash.getErrorId())
        .isEqualTo(AndroidErrorId.ANDROID_FILE_UTIL_ILLEGAL_ARGUMENT);
    assertThat(empty.getErrorId()).isEqualTo(AndroidErrorId.ANDROID_FILE_UTIL_ILLEGAL_ARGUMENT);
    verifyNoInteractions(adb);
  }

  @Test
  public void makeDirectory_leadingDashPath_prefixesCurrentDir() throws Exception {
    when(adb.runShellWithRetry(SERIAL, "mkdir -p ./-m0777")).thenReturn("");

    androidFileUtil.makeDirectory(SERIAL, "-m0777");

    verify(adb).runShellWithRetry(SERIAL, "mkdir -p ./-m0777");
  }
}
