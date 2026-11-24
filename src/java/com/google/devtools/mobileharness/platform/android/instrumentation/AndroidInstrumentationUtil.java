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

package com.google.devtools.mobileharness.platform.android.instrumentation;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static java.nio.charset.StandardCharsets.UTF_8;

import com.google.auto.value.AutoValue;
import com.google.common.annotations.VisibleForTesting;
import com.google.common.base.Joiner;
import com.google.common.base.Strings;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;
import com.google.common.escape.Escaper;
import com.google.common.flogger.FluentLogger;
import com.google.common.net.PercentEscaper;
import com.google.devtools.deviceinfra.platform.android.lightning.internal.sdk.adb.Adb;
import com.google.devtools.mobileharness.api.model.error.AndroidErrorId;
import com.google.devtools.mobileharness.api.model.error.MobileHarnessException;
import com.google.devtools.mobileharness.api.model.job.out.Warnings;
import com.google.devtools.mobileharness.api.model.proto.Test;
import com.google.devtools.mobileharness.api.model.proto.Test.TestResult;
import com.google.devtools.mobileharness.platform.android.file.AndroidFileUtil;
import com.google.devtools.mobileharness.platform.android.instrumentation.androidx.AndroidxDependencies;
import com.google.devtools.mobileharness.platform.android.lightning.apkfile.ApkAnalyzer;
import com.google.devtools.mobileharness.platform.android.lightning.apkfile.ApkAnalyzer.InstrumentationInfo;
import com.google.devtools.mobileharness.platform.android.lightning.apkinstaller.ApkInstallArgs;
import com.google.devtools.mobileharness.platform.android.lightning.apkinstaller.ApkInstaller;
import com.google.devtools.mobileharness.platform.android.lightning.systemstate.SystemStateManager;
import com.google.devtools.mobileharness.platform.android.sdktool.adb.AndroidAdbUtil;
import com.google.devtools.mobileharness.platform.android.sdktool.adb.AndroidService;
import com.google.devtools.mobileharness.platform.android.sdktool.adb.AndroidVersion;
import com.google.devtools.mobileharness.platform.android.shared.constant.Splitters;
import com.google.devtools.mobileharness.platform.android.systemsetting.AndroidSystemSettingUtil;
import com.google.devtools.mobileharness.platform.android.systemsetting.AppOperationMode;
import com.google.devtools.mobileharness.platform.android.testing.proto.TestArgsProto.TestArgumentPb;
import com.google.devtools.mobileharness.platform.android.testing.proto.TestArgsProto.TestArgumentsPb;
import com.google.devtools.mobileharness.platform.android.user.AndroidUserUtil;
import com.google.devtools.mobileharness.shared.util.base.StrUtil;
import com.google.devtools.mobileharness.shared.util.command.Command;
import com.google.devtools.mobileharness.shared.util.command.CommandException;
import com.google.devtools.mobileharness.shared.util.command.CommandExecutor;
import com.google.devtools.mobileharness.shared.util.command.CommandProcess;
import com.google.devtools.mobileharness.shared.util.command.LineCallback;
import com.google.devtools.mobileharness.shared.util.concurrent.retry.RetryException;
import com.google.devtools.mobileharness.shared.util.concurrent.retry.RetryStrategy;
import com.google.devtools.mobileharness.shared.util.concurrent.retry.RetryingCallable;
import com.google.devtools.mobileharness.shared.util.error.MoreThrowables;
import com.google.devtools.mobileharness.shared.util.file.local.LocalFileUtil;
import com.google.devtools.mobileharness.shared.util.file.local.ResUtil;
import com.google.devtools.mobileharness.shared.util.path.PathUtil;
import com.google.devtools.mobileharness.shared.util.shell.ShellUtils;
import com.google.devtools.mobileharness.shared.util.time.Sleeper;
import com.google.errorprone.annotations.CanIgnoreReturnValue;
import com.google.wireless.qa.mobileharness.shared.android.Aapt;
import com.google.wireless.qa.mobileharness.shared.api.device.Device;
import com.google.wireless.qa.mobileharness.shared.api.spec.AndroidInstrumentationDriverSpec;
import com.google.wireless.qa.mobileharness.shared.api.spec.EntryDelimiterSpec;
import com.google.wireless.qa.mobileharness.shared.api.spec.SplitMethodSpec;
import com.google.wireless.qa.mobileharness.shared.constant.DirCommon;
import com.google.wireless.qa.mobileharness.shared.constant.PropertyName.Test.AndroidInstrumentation;
import com.google.wireless.qa.mobileharness.shared.model.job.JobInfo;
import com.google.wireless.qa.mobileharness.shared.model.job.TestInfo;
import com.google.wireless.qa.mobileharness.shared.model.job.out.Log;
import com.google.wireless.qa.mobileharness.shared.proto.spec.driver.AndroidInstrumentationSpec;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.ObjectInputFilter;
import java.io.ObjectInputStream;
import java.io.OutputStream;
import java.net.URLDecoder;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Map.Entry;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.logging.Level;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.annotation.Nullable;

/**
 * Util class for Android Instrumentation Test.
 *
 * <p>For command output, Adb uses "\r\n" as line separator on SDK<=23, while uses "\n" as line
 * separator on SDK>23. It's callers' responsibility to parse it correctly.
 */
public class AndroidInstrumentationUtil {

  private static final FluentLogger logger = FluentLogger.forEnclosingClass();

  /** Handler for handling APP installation start event. */
  @FunctionalInterface
  public interface AppInstallStartHandler {

    void onAppInstallStart(TestInfo testInfo, String packageName);
  }

  /** Handler for handling APP installation finish event. */
  @FunctionalInterface
  public interface AppInstallFinishHandler {

    void onAppInstallFinish(TestInfo testInfo, String packageName);
  }

  /** ADB shell command to run instrumentation test. Should be followed with test specific args. */
  @VisibleForTesting static final String ADB_SHELL_INSTRUMENT = "am instrument";

  /** ADB shell command to set instrumentation classpath */
  @VisibleForTesting
  static final String ADB_SHELL_INSTRUMENT_CLASSPATH_TEMPLATE =
      "CLASSPATH=$(pm path %s androidx.test.services)";

  /** ADB Shell command to disable isolated-storage for instrumentation. */
  @VisibleForTesting
  static final String ADB_SHELL_INSTRUMENT_NO_ISOLATED_STORAGE = " --no-isolated-storage";

  /** ADB shell command to set instrumentation shell service */
  @VisibleForTesting
  static final String ADB_SHELL_INSTRUMENT_SHELL_SERVICE =
      "app_process / androidx.test.services.shellexecutor.ShellMain";

  /** ADB shell command for listing all the instrumentation info of device. */
  @VisibleForTesting static final String ADB_SHELL_LIST_INSTRUMENTATION = "pm list instrumentation";

  /** ADB shell command argument for nohup run. Should be followed with actual command. */
  static final String ADB_SHELL_NOHUP_START = "nohup >/dev/null 2>&1 sh -c \"";

  /** ADB shell command argument for nohup run. Should be followed with actual command. */
  static final String ADB_SHELL_NOHUP_END = "\"";

  /** Internal use device path for AndroidX test library. */
  @VisibleForTesting
  static final String ANDROID_TEST_DEVICE_PATH_INTERNAL_USE =
      TestStorageConstants.ON_DEVICE_PATH_INTERNAL_USE;

  /** Test running files device path for AndroidX test library. */
  private static final String ANDROID_TEST_DEVICE_PATH_TEST_RUNFILES =
      TestStorageConstants.ON_DEVICE_TEST_RUNFILES;

  /** Device directory for storing AndroidJUnitRunner test filter files. */
  @VisibleForTesting static final String ANDROID_TEST_FILTER_DIR_ON_DEVICE = "/data/local/tmp/ajur";

  /** Test output files device path for AndroidX test library. */
  @VisibleForTesting
  static final String ANDROID_TEST_DEVICE_PATH_TEST_OUTPUT =
      TestStorageConstants.ON_DEVICE_PATH_TEST_OUTPUT;

  /** Test property files device path for AndroidX test library. */
  @VisibleForTesting
  static final String ANDROID_TEST_DEVICE_PATH_TEST_PROPERTIES =
      TestStorageConstants.ON_DEVICE_PATH_TEST_PROPERTIES;

  /** Test argument file name for AndroidX test library. */
  private static final String ANDROID_TEST_TEST_ARGS_FILE_NAME =
      TestStorageConstants.TEST_ARGS_FILE_NAME;

  @VisibleForTesting static final String APP_OP_MANAGE_EXTERNAL_STORAGE = "MANAGE_EXTERNAL_STORAGE";

  private static final Pattern CONTENT_QUERY_ROW_PREFIX_PATTERN =
      Pattern.compile("^Row:\\s+\\d+\\s+name=");

  private static final Pattern CONTENT_QUERY_CHILD_PATTERN =
      Pattern.compile("^(?<NAME>[^/,]+),\\stype=(?<TYPE>[^,\\s]+),\\ssize=");

  /** ADB shell content command return output for no result. */
  private static final String CONTENT_QUERY_OUTPUT_NO_RESULT = "No result found";

  /** Max folder depth when recursively reading content from the test storage on device. */
  @VisibleForTesting static final int MAX_CONTENT_FOLDER_DEPTH = 32;

  /** Path segments which are not allowed in content names returned by the device. */
  private static final ImmutableSet<String> INVALID_CONTENT_NAME_SEGMENTS =
      ImmutableSet.of("", ".", "..");

  /** Escapes a URI path segment exactly like {@code android.net.Uri#encode(String)}. */
  private static final Escaper URI_SEGMENT_ESCAPER =
      new PercentEscaper("_-!.~'()*", /* plusForSpace= */ false);

  // 4 MiB limits for reading test property files to prevent OutOfMemoryError.
  private static final long MAX_TEST_PROPERTY_FILE_BYTES = 4L * 1024 * 1024;
  private static final long MAX_TOTAL_TEST_PROPERTY_CHARS = 4L * 1024 * 1024;

  /**
   * Deserialization filter for test property files, which come from the device under test and are
   * untrusted. Only allows a {@code HashMap} with simple value types ({@code Map$Entry} is required
   * by {@code HashMap.readObject()}). Requires maxdepth=3 instead of maxdepth=2 because
   * java.io.ObjectInputStream checks the superclass descriptors (e.g. java.lang.Number for Integer
   * and Double) recursively.
   */
  private static final ObjectInputFilter TEST_PROPERTY_FILE_FILTER =
      ObjectInputFilter.Config.createFilter(
          "maxdepth=3;maxrefs=100000;maxarray=100000;maxbytes="
              + MAX_TEST_PROPERTY_FILE_BYTES
              + ";java.util.HashMap;java.util.Map$Entry;"
              + "java.lang.String;java.lang.Boolean;java.lang.Character;java.lang.Number;"
              + "java.lang.Byte;java.lang.Short;java.lang.Integer;java.lang.Long;"
              + "java.lang.Float;java.lang.Double;!*");

  /** Default value of parameter of forcing to install basic service apk. */
  @VisibleForTesting static final boolean DEFAULT_FORCE_REINSTALL_BASIC_SERVICE_APK = true;

  /** TODO: remove this magic sdk version once b/128948778 got fixed. */
  @VisibleForTesting static final int MAGIC_SDK_VERSION = 100;

  /** Prefix out the output lines of the "adb shell pm list instrumentation" command. */
  private static final String OUTPUT_INSTRUMENTATION_PREFIX = "instrumentation:";

  /** Suffix out the output lines of the "adb shell pm list instrumentation" command. */
  private static final String OUTPUT_INSTRUMENTATION_SUFFIX = " (target=";

  /**
   * Property on TestInfo to skip reading test_args from jobInfo and use test-specific args (and
   * {@link #PROPERTY_JOB_TEST_ARGS_OVERRIDE} if set) instead. When true, duplicate keys are
   * resolved last-wins (test-specific args override job args, and the gen-file-dir arg takes final
   * precedence) instead of failing.
   */
  public static final String PROPERTY_TEST_ARGS_OVERRIDE =
      "android_instrumentation_test_args_override";

  /**
   * Raw comma-delimited job test_args string for a sub-test, read instead of jobInfo {@code
   * test_args} when {@link #PROPERTY_TEST_ARGS_OVERRIDE} is true.
   */
  public static final String PROPERTY_JOB_TEST_ARGS_OVERRIDE =
      "android_instrumentation_job_test_args_override";

  /** The name of the test arg which contains the relative path of the test gen file dir. */
  private static final String TEST_ARG_GEN_FILE_DIR_RELATIVE_PATH =
      DirCommon.KEY_NAME_OF_TEST_GEN_FILE_DIR_RELATIVE_PATH;

  /* Device reconnect configuration parameters. */
  private static final int DEVICE_RECONNECT_MAX_RETRIES = 3;
  private static final Duration DEVICE_RECONNECT_INITIAL_DELAY = Duration.ofSeconds(5);
  private static final int DEVICE_RECONNECT_DELAY_MULTIPLIER = 3;

  /** Wait time for MediaProvider to reindex files after clearing its data. */
  private static final Duration MEDIA_PROVIDER_REINDEX_DELAY = Duration.ofSeconds(10);

  /** The result of the gtest process result. */
  @AutoValue
  public abstract static class GtestResult {
    /** The result of the gtest process. */
    public abstract TestResult testResult();

    /** The error message of the gtest process. */
    public abstract Optional<String> errorMessage();

    public static GtestResult of(TestResult testResult, Optional<String> errorMessage) {
      return new AutoValue_AndroidInstrumentationUtil_GtestResult(testResult, errorMessage);
    }
  }

  /** Android SDK ADB command line tools executor. */
  private final Adb adb;

  private final AndroidAdbUtil adbUtil;

  /** Android File utility class to manage file on device. */
  private final AndroidFileUtil androidFileUtil;

  /** Android User utility class to manage user information on device. */
  private final AndroidUserUtil androidUserUtil;

  /** Android utility class to query device setting. */
  private final AndroidSystemSettingUtil settingUtil;

  private final CommandExecutor commandExecutor;

  /** {@code Clock} for getting current system time. */
  private final Clock clock;

  /** File utility class to manage file on host machine. */
  private final LocalFileUtil localFileUtil;

  private final ApkAnalyzer apkAnalyzer;

  private final SystemStateManager systemStateManager;

  private final ResUtil resUtil;

  private final Aapt aapt;

  private final ApkInstaller apkInstaller;

  private final Sleeper sleeper;

  private final AndroidxDependencies androidxDependencies;

  /** Creates a util for Android device operations. */
  public AndroidInstrumentationUtil() {
    this(
        new Adb(),
        new AndroidAdbUtil(),
        new CommandExecutor(),
        Clock.systemUTC(),
        new LocalFileUtil(),
        new AndroidFileUtil(),
        new AndroidSystemSettingUtil(),
        new AndroidUserUtil(),
        new ApkAnalyzer(),
        new SystemStateManager(),
        new ResUtil(),
        new Aapt(),
        new ApkInstaller(),
        Sleeper.defaultSleeper(),
        new AndroidxDependencies());
  }

  /** Constructor for unit tests only. */
  @VisibleForTesting
  protected AndroidInstrumentationUtil(
      Adb adb,
      AndroidAdbUtil adbUtil,
      CommandExecutor commandExecutor,
      Clock clock,
      LocalFileUtil localFileUtil,
      AndroidFileUtil androidFileUtil,
      AndroidSystemSettingUtil settingUtil,
      AndroidUserUtil androidUserUtil,
      ApkAnalyzer apkAnalyzer,
      SystemStateManager systemStateManager,
      ResUtil resUtil,
      Aapt aapt,
      ApkInstaller apkInstaller,
      Sleeper sleeper,
      AndroidxDependencies androidxDependencies) {
    this.adb = adb;
    this.adbUtil = adbUtil;
    this.commandExecutor = commandExecutor;
    this.clock = clock;
    this.localFileUtil = localFileUtil;
    this.androidFileUtil = androidFileUtil;
    this.settingUtil = settingUtil;
    this.androidUserUtil = androidUserUtil;
    this.apkAnalyzer = apkAnalyzer;
    this.systemStateManager = systemStateManager;
    this.resUtil = resUtil;
    this.aapt = aapt;
    this.apkInstaller = apkInstaller;
    this.sleeper = sleeper;
    this.androidxDependencies = androidxDependencies;
  }

  /**
   * Runs instrument command within the time limited.
   *
   * <p>For command output, Adb uses "\r\n" as line separator on SDK<=23, while uses "\n" as line
   * separator on SDK>23. It's callers' responsibility to parse it correctly.
   *
   * @param serial serial number of the device
   * @param deviceSdkVersion sdk version of the device, to determine whether nohup is supported when
   *     user want to async run instrument
   * @param instrumentationSetting arguments to run "am instrument" command
   * @param timeout max execution time
   * @return std/err output
   * @throws MobileHarnessException if fails to execute the commands or timeout
   * @throws InterruptedException if the thread executing the commands is interrupted
   * @see <a href="https://developer.android.com/studio/command-line/adb#am">Instrument options</a>
   */
  @CanIgnoreReturnValue
  public String instrument(
      String serial,
      @Nullable Integer deviceSdkVersion,
      AndroidInstrumentationSetting instrumentationSetting,
      Duration timeout)
      throws MobileHarnessException, InterruptedException {
    return instrument(
        serial, deviceSdkVersion, instrumentationSetting, timeout, /* lineCallbackFactory= */ null);
  }

  /**
   * Runs instrument command within the time limited.
   *
   * <p>For command output, Adb uses "\r\n" as line separator on SDK<=23, while uses "\n" as line
   * separator on SDK>23. It's callers' responsibility to parse it correctly.
   *
   * @param serial serial number of the device
   * @param deviceSdkVersion sdk version of the device, to determine whether nohup is supported when
   *     user want to async run instrument
   * @param instrumentationSetting arguments to run "am instrument" command
   * @param timeout max execution time
   * @param lineCallbackFactory a factory to create a callback to be called when a line is received
   *     from the adb instrument command execution.
   * @return std/err output
   * @throws MobileHarnessException if fails to execute the commands or timeout
   * @throws InterruptedException if the thread executing the commands is interrupted
   * @see <a href="https://developer.android.com/studio/command-line/adb#am">Instrument options</a>
   */
  @CanIgnoreReturnValue
  public String instrument(
      String serial,
      @Nullable Integer deviceSdkVersion,
      AndroidInstrumentationSetting instrumentationSetting,
      Duration timeout,
      @Nullable Supplier<LineCallback> lineCallbackFactory)
      throws MobileHarnessException, InterruptedException {
    StringBuilder command = new StringBuilder();
    String packageName = instrumentationSetting.packageName();
    String runnerName = instrumentationSetting.runnerName();
    String className = instrumentationSetting.className();
    Map<String, String> otherOptions = instrumentationSetting.otherOptions();
    boolean async = instrumentationSetting.async();
    boolean showRawResults = instrumentationSetting.showRawResults();
    boolean prefixAndroidTest = instrumentationSetting.prefixAndroidTest();
    boolean noIsolatedStorage = instrumentationSetting.noIsolatedStorage();
    boolean useTestStorageService = instrumentationSetting.useTestStorageService();
    boolean enableCoverage = instrumentationSetting.enableCoverage();
    boolean useOrchestrator = instrumentationSetting.useOrchestrator();
    boolean instrumentInPrivateComputeCore =
        instrumentationSetting.instrumentInPrivateComputeCore()
            && deviceSdkVersion != null
            && deviceSdkVersion >= AndroidVersion.ANDROID_17.getStartSdkVersion();
    LineCallback instrumentationResultCallback =
        (lineCallbackFactory != null) ? lineCallbackFactory.get() : null;

    if (async) {
      command.append(ADB_SHELL_NOHUP_START);
    }

    if (prefixAndroidTest || useOrchestrator) {
      /*
       According to the Javadoc of ShellCommandClient in
       //depot/google3/third_party/android/androidx_test/services/shellexecutor/java/androidx/test/services/shellexecutor/ShellCommandClient.java
       Need to prefix below parameter before start am instrumentation.
      */
      String userId = getCurrentUser(serial, deviceSdkVersion).orElse(null);
      command
          .append(
              String.format(
                  ADB_SHELL_INSTRUMENT_CLASSPATH_TEMPLATE,
                  userId == null ? "" : String.format("--user %s", userId)))
          .append(" ");
      command.append(ADB_SHELL_INSTRUMENT_SHELL_SERVICE).append(" ");
    }

    command.append(ADB_SHELL_INSTRUMENT);
    // No isolated storage flag is only supported after Android Q.
    if (noIsolatedStorage
        && deviceSdkVersion != null
        && deviceSdkVersion > AndroidVersion.PI.getEndSdkVersion()) {
      command.append(ADB_SHELL_INSTRUMENT_NO_ISOLATED_STORAGE);
    }
    command.append(" -w");
    if (showRawResults) {
      command.append(" -r");
    }
    if (!StrUtil.isEmptyOrWhitespace(className)) {
      command.append(" -e class ");
      command.append(ShellUtils.shellEscapeIfNotQuoted(className));
    }

    if (otherOptions != null && !otherOptions.isEmpty()) {
      for (Entry<String, String> entry : otherOptions.entrySet()) {
        command.append(" -e ");
        command.append(ShellUtils.shellEscapeIfNotQuoted(entry.getKey()));
        command.append(' ');
        command.append(ShellUtils.shellEscapeIfNotQuoted(entry.getValue()));
      }
    }

    if (useTestStorageService) {
      command.append(" -e useTestStorageService true");
    }

    if (enableCoverage) {
      command.append(" -e coverage true");
      command.append(" -e coverageFile ").append(convertClassNameToCoverageFileName(className));
    }

    final String testRunner;
    if (useOrchestrator) {
      if (instrumentInPrivateComputeCore) {
        command.append(" -e orchestratorInstrumentationArgs --instrument-in-pcc");
      }
      command
          .append(" -e targetInstrumentation ")
          .append(packageName)
          .append("/")
          .append(runnerName);
      testRunner = "androidx.test.orchestrator/androidx.test.orchestrator.AndroidTestOrchestrator";
    } else {
      if (instrumentInPrivateComputeCore) {
        command.append(" --instrument-in-pcc");
      }
      testRunner = packageName + "/" + runnerName;
    }
    command.append(" ").append(testRunner);

    if (async) {
      command.append(ADB_SHELL_NOHUP_END);
    }

    logger.atInfo().log("Running adb instrumentation: %s", command);
    long begin = clock.instant().toEpochMilli();
    try {
      if (async) {
        var unused = adb.runShellAsync(serial, command.toString(), timeout);
        return "";
      } else {
        String output =
            adb.runShell(serial, command.toString(), timeout, instrumentationResultCallback).trim();
        if (output.endsWith("=") && clock.instant().minusMillis(begin).toEpochMilli() < 3 * 1000) {
          if (lineCallbackFactory != null) {
            instrumentationResultCallback = lineCallbackFactory.get();
          }
          logger.atWarning().log("Instrument acts unexpectedly: %s%nTry again.", output);
          output =
              adb.runShell(serial, command.toString(), timeout, instrumentationResultCallback)
                  .trim();
        }
        return output;
      }
    } catch (MobileHarnessException e) {
      AndroidErrorId newId;
      if (e.getErrorId() == AndroidErrorId.ANDROID_ADB_SYNC_CMD_START_ERROR
          || e.getErrorId() == AndroidErrorId.ANDROID_ADB_ASYNC_CMD_START_ERROR) {
        newId = AndroidErrorId.ANDROID_INSTRUMENTATION_COMMAND_START_ERROR;
      } else if (e.getErrorId() == AndroidErrorId.ANDROID_ADB_SYNC_CMD_EXECUTION_TIMEOUT) {
        newId = AndroidErrorId.ANDROID_INSTRUMENTATION_COMMAND_EXEC_TIMEOUT;
      } else if (e.getMessage() != null
          && e.getMessage().contains("does not have a signature matching the target")) {
        newId = AndroidErrorId.ANDROID_INSTRUMENTATION_SIGNATURE_MISMATCH;
      } else {
        newId = AndroidErrorId.ANDROID_INSTRUMENTATION_COMMAND_EXEC_FAILED;
      }
      throw new MobileHarnessException(
          newId,
          String.format(
              "%s to execute instrumentation command [%s]",
              (newId == AndroidErrorId.ANDROID_INSTRUMENTATION_COMMAND_EXEC_TIMEOUT
                  ? "Timeout"
                  : "Failed"),
              command),
          e);
    }
  }

  /**
   * Adds test specific test_args. Note it only works with AndroidInstrumentation driver, when the
   * test specific test_args are added before the driver runs the instrumentation test.
   */
  public void addTestSpecificTestArg(TestInfo testInfo, String name, String value) {
    Map<String, String> testArgMap = new HashMap<>(getTestSpecificTestArgs(testInfo));
    testArgMap.put(name, value);
    testInfo
        .properties()
        .add(
            AndroidInstrumentation.TEST_SPECIFIC_TEST_ARGS,
            Joiner.on(getEntryDelimiter(testInfo.jobInfo()))
                .withKeyValueSeparator(StrUtil.DEFAULT_KEY_VALUE_DELIMITER)
                .join(testArgMap));
  }

  /** Clean the external storage on device before test. */
  public Optional<String> cleanTestStorageOnDevice(
      TestInfo testInfo, String deviceId, int deviceSdkVersion) throws InterruptedException {
    String externalStoragePath = null;
    try {
      externalStoragePath = androidFileUtil.getExternalStoragePath(deviceId, deviceSdkVersion);
      String deviceGooglePath =
          PathUtil.join(externalStoragePath, TestStorageConstants.ON_DEVICE_PATH_ROOT);
      if (androidFileUtil.isFileOrDirExisted(deviceId, deviceGooglePath)) {
        testInfo.log().atInfo().alsoTo(logger).log("Clean directory: %s", deviceGooglePath);
        String tmpDeviceGooglePath =
            PathUtil.join(
                PathUtil.dirname(deviceGooglePath),
                PathUtil.basename(deviceGooglePath) + "_" + testInfo.locator().getId());
        // Renames the dir before deleting it. See b/20096164 for detail.
        androidFileUtil.renameFiles(deviceId, deviceGooglePath, tmpDeviceGooglePath);
        androidFileUtil.removeFiles(deviceId, tmpDeviceGooglePath);
      }
    } catch (MobileHarnessException e) {
      testInfo
          .warnings()
          .addAndLog(
              new MobileHarnessException(
                  AndroidErrorId.ANDROID_INSTRUMENTATION_CLEAN_TEST_STORAGE_ERROR, e.getMessage()),
              logger);
    }
    return Optional.ofNullable(externalStoragePath);
  }

  /**
   * Disable isolated-storage feature for APK which will fall back to P stage. This API works for
   * both root and non-root device
   */
  public void enableLegacyStorageForApk(String deviceId, String packageName)
      throws MobileHarnessException, InterruptedException {
    try {
      boolean isIsolatedStorageEnabled = settingUtil.isIsolatedStorageEnabled(deviceId);
      if (isIsolatedStorageEnabled) {
        settingUtil.setPackageLegacyStorageMode(deviceId, packageName, /* enable= */ true);
      } else {
        logger.atInfo().log(
            "Skip setting package %s to legacy storage mode, since system isolated storage is not "
                + "enabled.",
            packageName);
      }
    } catch (MobileHarnessException e) {
      throw new MobileHarnessException(
          AndroidErrorId.ANDROID_INSTRUMENTATION_ENABLE_LEGACY_STORAGE_ERROR,
          String.format("Failed to enable legacy storage feature for package %s", packageName),
          e);
    }
  }

  /** Gets the build apks used in an instrumentation. */
  public ImmutableList<String> getBuildApks(TestInfo testInfo)
      throws MobileHarnessException, InterruptedException {
    AndroidInstrumentationSpec androidInstrumentationSpec;
    try {
      androidInstrumentationSpec =
          testInfo.jobInfo().combinedSpecOfClass(AndroidInstrumentationSpec.class);
    } catch (MobileHarnessException e) {
      throw new MobileHarnessException(
          AndroidErrorId.ANDROID_INSTRUMENTATION_SPEC_PARSE_ERROR,
          "Failed to parse Android Instrumentation Spec",
          e);
    }
    return androidInstrumentationSpec.getBuildApkList().stream()
        .flatMap(file -> file.getOutputList().stream())
        .distinct()
        .collect(toImmutableList());
  }

  /** Gets test args for Android instrumentation. */
  public ImmutableMap<String, String> getTestArgs(TestInfo testInfo) throws MobileHarnessException {
    boolean testArgsOverride =
        testInfo.properties().getBoolean(PROPERTY_TEST_ARGS_OVERRIDE).orElse(false);
    String rawJobTestArgs =
        testArgsOverride
            ? testInfo.properties().get(PROPERTY_JOB_TEST_ARGS_OVERRIDE)
            : testInfo.jobInfo().params().get(AndroidInstrumentationDriverSpec.PARAM_TEST_ARGS);
    Map<String, String> jobTestArgs =
        StrUtil.toMap(rawJobTestArgs, /* allowDelimiterInValue= */ true);
    Map<String, String> testSpecificArgs = getTestSpecificTestArgs(testInfo);
    String genFileDirVal =
        PathUtil.makeRelative(
            testInfo.jobInfo().setting().getGenFileDir(), testInfo.getGenFileDir());
    ImmutableMap.Builder<String, String> builder =
        ImmutableMap.<String, String>builder()
            .putAll(jobTestArgs)
            .putAll(testSpecificArgs)
            .put(TEST_ARG_GEN_FILE_DIR_RELATIVE_PATH, genFileDirVal);
    // When PROPERTY_TEST_ARGS_OVERRIDE is set, later entries (test-specific args, then the
    // gen-file-dir arg) replace earlier ones; otherwise duplicate keys fail fast.
    if (!testArgsOverride) {
      return builder.buildOrThrow();
    }
    logTestArgOverrides(testInfo, jobTestArgs, testSpecificArgs, genFileDirVal);
    return builder.buildKeepingLast();
  }

  private static void logTestArgOverrides(
      TestInfo testInfo,
      Map<String, String> jobTestArgs,
      Map<String, String> testSpecificArgs,
      String genFileDirVal) {
    Map<String, String> seenValues = new HashMap<>(jobTestArgs);
    Map<String, String> seenSources = new HashMap<>();
    for (String key : jobTestArgs.keySet()) {
      seenSources.put(key, "job test_args");
    }
    putAndLogOverrides(
        testInfo, seenValues, seenSources, testSpecificArgs, "test-specific args", Level.INFO);
    putAndLogOverrides(
        testInfo,
        seenValues,
        seenSources,
        ImmutableMap.of(TEST_ARG_GEN_FILE_DIR_RELATIVE_PATH, genFileDirVal),
        "gen-file-dir",
        Level.WARNING);
  }

  private static void putAndLogOverrides(
      TestInfo testInfo,
      Map<String, String> seenValues,
      Map<String, String> seenSources,
      Map<String, String> entries,
      String newSource,
      Level level) {
    for (Map.Entry<String, String> entry : entries.entrySet()) {
      String key = entry.getKey();
      String newValue = entry.getValue();
      if (seenValues.containsKey(key) && !seenValues.get(key).equals(newValue)) {
        testInfo
            .log()
            .at(level)
            .alsoTo(logger)
            .log(
                "Overriding test_arg '%s': old value='%s' (from %s), new value='%s' (from %s).",
                key, seenValues.get(key), seenSources.get(key), newValue, newSource);
      }
      seenValues.put(key, newValue);
      seenSources.put(key, newSource);
    }
  }

  /**
   * Gets the test runner used in an instrumentation.
   *
   * @param analyzeApk if true, will use "{@code aapt dump xmltree}" to read AndroidManifest.xml in
   *     the test APK; if false, will use "{@code adb shell pm list instrumentation}" instead
   */
  public String getTestRunnerClassName(
      TestInfo testInfo,
      String serial,
      String testPackageName,
      String testApkPath,
      boolean analyzeApk)
      throws MobileHarnessException, InterruptedException {
    if (testInfo.jobInfo().params().has(AndroidInstrumentationDriverSpec.PARAM_RUNNER)) {
      return testInfo.jobInfo().params().get(AndroidInstrumentationDriverSpec.PARAM_RUNNER);
    }
    // If the runner is not specified, uses the first runner defined in the test apk.
    try {
      List<String> instrumentations;
      if (analyzeApk) {
        instrumentations = apkAnalyzer.getTestApkTestRunnerClassName(testApkPath);
        if (instrumentations.isEmpty()) {
          throw new MobileHarnessException(
              AndroidErrorId.ANDROID_INSTRUMENTATION_RUNNER_NOT_FOUND_FOR_PKG,
              "Can not find instrumentation test runners in test apk " + testApkPath);
        }
      } else {
        instrumentations = listInstrumentations(serial, testPackageName);
      }

      String runnerName = instrumentations.get(0);
      String output =
          instrumentations.size() > 1
              ? String.format(
                  "Get the instrumentation test runners of the test apk: \n - %s "
                      + "\nUse the first runner by default.",
                  Joiner.on("\n - ").join(instrumentations))
              : String.format(
                  "Use the instrumentation test runner of the test apk: %s", runnerName);
      testInfo.log().atInfo().alsoTo(logger).log("%s", output);
      return runnerName;
    } catch (MobileHarnessException e) {
      throw new MobileHarnessException(
          AndroidErrorId.ANDROID_INSTRUMENTATION_RUNNER_NOT_FOUND,
          "Instrumentation test runner not found",
          e);
    }
  }

  /**
   * Gets the target package name for the specified instrumentation runner from {@code
   * AndroidManifest.xml} in the test APK.
   */
  public String getInstrumentationTargetPackage(
      String testApkPath, String testPackageName, String runnerName)
      throws MobileHarnessException, InterruptedException {
    String fullRunnerName = runnerName.startsWith(".") ? testPackageName + runnerName : runnerName;
    ImmutableList<InstrumentationInfo> instrumentations =
        apkAnalyzer.parseInstrumentation(testApkPath, testPackageName);
    for (InstrumentationInfo info : instrumentations) {
      if (info.name().equals(fullRunnerName)) {
        return info.targetPackage();
      }
    }
    throw new MobileHarnessException(
        AndroidErrorId.ANDROID_INSTRUMENTATION_TARGET_PACKAGE_NOT_FOUND,
        String.format(
            "Cannot find target package for instrumentation runner %s in test apk %s",
            runnerName, testApkPath));
  }

  /**
   * Configures the Private Compute Core sandbox for the given package.
   *
   * @param serial the device serial number
   * @param targetPackage the target package name
   * @param enableTrustInstrumentedClients whether to enable trust for instrumented clients that
   *     communicate with the target package
   */
  public void configurePccSandbox(
      String serial, String targetPackage, boolean enableTrustInstrumentedClients)
      throws MobileHarnessException, InterruptedException {
    String escapedTargetPackage = ShellUtils.shellEscape(targetPackage);
    try {
      var unused =
          adbUtil.cmd(
              serial,
              AndroidService.PCC_SANDBOX,
              new String[] {"add-allowed-package", escapedTargetPackage});
      if (enableTrustInstrumentedClients) {
        unused =
            adbUtil.cmd(
                serial,
                AndroidService.PCC_SANDBOX,
                new String[] {"enable-trust-instrumented-clients", escapedTargetPackage});
      }
    } catch (MobileHarnessException e) {
      throw new MobileHarnessException(
          AndroidErrorId.ANDROID_INSTRUMENTATION_CONFIGURE_PCC_SANDBOX_ERROR,
          String.format(
              "Failed to configure Private Compute Core sandbox for package %s", targetPackage),
          e);
    }
  }

  /**
   * Best-effort cleanup of the Private Compute Core sandbox on the device after running
   * instrumentation.
   */
  public void cleanupPccSandbox(
      String serial, String targetPackage, boolean disableTrustInstrumentedClients)
      throws InterruptedException {
    String escapedTargetPackage = ShellUtils.shellEscape(targetPackage);
    if (disableTrustInstrumentedClients) {
      try {
        var unused =
            adbUtil.cmd(
                serial,
                AndroidService.PCC_SANDBOX,
                new String[] {"disable-trust-instrumented-clients", escapedTargetPackage});
      } catch (MobileHarnessException e) {
        logger.atWarning().withCause(e).log(
            "Failed to disable trust instrumented clients in Private Compute Core sandbox"
                + " for package %s",
            targetPackage);
      }
    }
    try {
      var unused =
          adbUtil.cmd(
              serial,
              AndroidService.PCC_SANDBOX,
              new String[] {"remove-allowed-package", escapedTargetPackage});
    } catch (MobileHarnessException e) {
      logger.atWarning().withCause(e).log(
          "Failed to remove allowed package from Private Compute Core sandbox for package %s",
          targetPackage);
    }
  }

  /**
   * Gets test specific test_args. Note it is only meaningful with AndroidInstrumentation driver.
   *
   * @return immutable map
   */
  public Map<String, String> getTestSpecificTestArgs(TestInfo testInfo) {
    return StrUtil.toMap(
        testInfo.properties().get(AndroidInstrumentation.TEST_SPECIFIC_TEST_ARGS),
        getEntryDelimiter(testInfo.jobInfo()),
        StrUtil.DEFAULT_KEY_VALUE_DELIMITER,
        true);
  }

  /**
   * Gets the instrumentation test runners of the given package in the device. The test apk should
   * be installed before using this method.
   *
   * <p>It lists all test packages across multi-user, as "pm list instrumentation" doesn't accept
   * --user.
   *
   * @param serial serial number of the device
   * @param packageName the Android package name of the test package, which is defined in the test
   *     package's manifest file.
   * @return a list of the instrumentation test runner, never be null or empty
   * @throws MobileHarnessException if fail to get the instrumentation test runners of the given
   *     package from the device
   * @throws InterruptedException if the thread executing the commands is interrupted
   */
  public List<String> listInstrumentations(String serial, String packageName)
      throws MobileHarnessException, InterruptedException {
    ImmutableList.Builder<String> instrBuilder = ImmutableList.builder();
    String output;
    try {
      output = adb.runShellWithRetry(serial, ADB_SHELL_LIST_INSTRUMENTATION);
    } catch (MobileHarnessException e) {
      throw new MobileHarnessException(
          AndroidErrorId.ANDROID_INSTRUMENTATION_LIST_INSTRUMENTATION_ERROR, e.getMessage(), e);
    }
    // Sample output:
    // instrumentation:com.google...utilities/.AddAccount (target=com.google....utilities)
    // instrumentation:com.google...test/android.test.InstrumentationTestRunner (target=...)
    String prefix = OUTPUT_INSTRUMENTATION_PREFIX + packageName + "/";
    int startIdx = prefix.length();
    int endIdx;
    for (String line : Splitters.LINE_SPLITTER.split(output)) {
      if (line.startsWith(prefix)
          && (endIdx = line.indexOf(OUTPUT_INSTRUMENTATION_SUFFIX)) > startIdx) {
        instrBuilder.add(line.substring(startIdx, endIdx));
      }
    }
    ImmutableList<String> instrumentations = instrBuilder.build();
    if (instrumentations.isEmpty()) {
      throw new MobileHarnessException(
          AndroidErrorId.ANDROID_INSTRUMENTATION_RUNNER_NOT_FOUND_FOR_PKG,
          String.format(
              "Can not find the instrumentation test runners for package %s, command_output=[%s]",
              packageName, output));
    }
    return instrumentations;
  }

  /** Prepares basic services apk, test services apk, and orchestrator apk on the device. */
  public void prepareServicesApks(
      TestInfo testInfo,
      Device device,
      int deviceSdkVersion,
      @Nullable AppInstallStartHandler appInstallStartHandler,
      @Nullable AppInstallFinishHandler appInstallFinishHandler)
      throws MobileHarnessException, InterruptedException {
    // Installs the basic_services.apk to support AndroidTestUtil methods.
    String basicServiceApkPath =
        testInfo
                .jobInfo()
                .inputFiles()
                .get(AndroidInstrumentationDriverSpec.TAG_BASIC_SERVICES_APK)
                .isEmpty()
            ? getResourceFile(AndroidInstrumentationDriverSpec.BASIC_SERVICE_APK_PATH)
            : testInfo
                .jobInfo()
                .inputFiles()
                .getSingle(AndroidInstrumentationDriverSpec.TAG_BASIC_SERVICES_APK);
    String basicServicePackageName = aapt.getApkPackageName(basicServiceApkPath);
    ApkInstallArgs basicServiceApkInstallArgs =
        createServiceApkInstallArgs(basicServiceApkPath, deviceSdkVersion, testInfo);
    installServiceApk(
        device,
        basicServiceApkInstallArgs,
        testInfo,
        basicServicePackageName,
        appInstallStartHandler,
        appInstallFinishHandler);

    // Installs the test_services.apk to support AndroidTestUtil methods.
    String orchestratorVersion =
        testInfo
            .jobInfo()
            .params()
            .get(AndroidInstrumentationDriverSpec.PARAM_ORCHESTRATOR_VERSION);
    String testServicesApkPath;
    if (!StrUtil.isEmptyOrWhitespace(orchestratorVersion)) {
      testServicesApkPath = androidxDependencies.getTestServicesApkPath(orchestratorVersion);
    } else if (!testInfo
        .jobInfo()
        .inputFiles()
        .get(AndroidInstrumentationDriverSpec.TAG_TEST_SERVICES_APK)
        .isEmpty()) {
      testServicesApkPath =
          testInfo
              .jobInfo()
              .inputFiles()
              .getSingle(AndroidInstrumentationDriverSpec.TAG_TEST_SERVICES_APK);
    } else {
      testServicesApkPath =
          getResourceFile(AndroidInstrumentationDriverSpec.TEST_SERVICES_APK_PATH);
    }
    String testServicePackageName = aapt.getApkPackageName(testServicesApkPath);
    ApkInstallArgs testServicesApkInstallArgs =
        createServiceApkInstallArgs(testServicesApkPath, deviceSdkVersion, testInfo);
    installServiceApk(
        device,
        testServicesApkInstallArgs,
        testInfo,
        testServicePackageName,
        appInstallStartHandler,
        appInstallFinishHandler);

    // Install the orchestrator apk if it is set.
    String orchestratorApkPath = null;
    if (!StrUtil.isEmptyOrWhitespace(orchestratorVersion)) {
      orchestratorApkPath = androidxDependencies.getOrchestratorApkPath(orchestratorVersion);
    } else if (!testInfo
        .jobInfo()
        .inputFiles()
        .get(AndroidInstrumentationDriverSpec.TAG_ORCHESTRATOR_APK)
        .isEmpty()) {
      orchestratorApkPath =
          testInfo
              .jobInfo()
              .inputFiles()
              .getSingle(AndroidInstrumentationDriverSpec.TAG_ORCHESTRATOR_APK);
    }
    if (orchestratorApkPath != null) {
      var orchestratorPackageName = aapt.getApkPackageName(orchestratorApkPath);
      var orchestratorApkInstallArgs =
          createServiceApkInstallArgs(orchestratorApkPath, deviceSdkVersion, testInfo);
      installServiceApk(
          device,
          orchestratorApkInstallArgs,
          testInfo,
          orchestratorPackageName,
          appInstallStartHandler,
          appInstallFinishHandler);
    }

    if (testInfo
        .jobInfo()
        .params()
        .getBool(AndroidInstrumentationDriverSpec.PARAM_DISABLE_ISOLATED_STORAGE_FOR_APK, true)) {
      // Disable isolated-storage for basic service apk which provides content provider to test.
      enableLegacyStorageForApk(device.getDeviceId(), basicServicePackageName);
      if (deviceSdkVersion >= AndroidVersion.ANDROID_11.getStartSdkVersion()) {
        // Enable MANAGE_EXTERNAL_STORAGE for test service apk to grant AndroidTestUtil permission
        // to access files (b/170517865)
        enableManageExternalStorageForApk(device.getDeviceId(), testServicePackageName);
      }
    }
  }

  private void installServiceApk(
      Device device,
      ApkInstallArgs apkInstallArgs,
      TestInfo testInfo,
      String packageName,
      @Nullable AppInstallStartHandler appInstallStartHandler,
      @Nullable AppInstallFinishHandler appInstallFinishHandler)
      throws MobileHarnessException, InterruptedException {
    if (appInstallStartHandler != null) {
      appInstallStartHandler.onAppInstallStart(testInfo, packageName);
    }
    apkInstaller.installApk(device, apkInstallArgs, testInfo.log());
    if (appInstallFinishHandler != null) {
      appInstallFinishHandler.onAppInstallFinish(testInfo, packageName);
    }
  }

  private ApkInstallArgs createServiceApkInstallArgs(
      String apkPath, int deviceSdkVersion, TestInfo testInfo) {
    ApkInstallArgs.Builder builder =
        ApkInstallArgs.builder()
            .setApkPath(apkPath)
            .setGrantPermissions(true)
            .setSkipDowngrade(false);

    /*
     * Install (or force a re-install for) basic services and test services app depending on
     * AndroidInstrumentationDriverSpec.PARAM_FORCE_REINSTALL_BASIC_SERVICE_APK. Some other apps
     * will access test files via this service app by ContentProvider in last test run. Forcing
     * service app reinstall will break such access to make it easier for cleaning the googletest
     * folder later. Related story: b/20096164 (hard to clean), b/24283449 (caused by cleaning
     * failing in MNC).
     */
    if (testInfo
        .jobInfo()
        .params()
        .getBool(
            AndroidInstrumentationDriverSpec.PARAM_FORCE_REINSTALL_BASIC_SERVICE_APK,
            DEFAULT_FORCE_REINSTALL_BASIC_SERVICE_APK)) {
      builder.setSkipIfCached(false);
    }
    if (deviceSdkVersion >= AndroidVersion.ANDROID_11.getStartSdkVersion()) {
      builder.setForceQueryable(true);
    }
    return builder.build();
  }

  /**
   * Makes the given test args accessible to {@code
   * com.google.android.apps.common.testing.util.AndroidTestUtil#getTestArgs} from the device.
   * Relies on {@code androidx.test.services.storage.TestArgsContentProvider} being used in the test
   * runner.
   *
   * @param params the parameters for preparing test args
   * @throws MobileHarnessException if fails to execute the commands or timeout
   * @throws InterruptedException if the thread executing the commands is interrupted
   */
  public void prepareTestArgs(PrepareTestArgsParams params)
      throws MobileHarnessException, InterruptedException {
    String serial = params.serial();
    ImmutableMap<String, String> testArgs = params.testArgs();
    @Nullable String deviceExternalStoragePath = params.deviceExternalStoragePath().orElse(null);
    String hostTmpFileDir = params.hostTmpFileDir();
    Log log = params.log();
    Warnings warnings = params.warnings();
    boolean forceAdbPush = params.forceAdbPush();
    boolean skipClearMediaProviderForMultiUserCase =
        params.skipClearMediaProviderForMultiUserCase();

    // An empty line to separate the log.
    log.append("\n");
    if (deviceExternalStoragePath == null) {
      if (!testArgs.isEmpty()) {
        warnings.addAndLog(
            new MobileHarnessException(
                AndroidErrorId.ANDROID_INSTRUMENTATION_TEST_ARGS_NOT_SET,
                "Test arg not set because no writable external storage"),
            logger);
      }
      // No external storage, no action required.
      return;
    }

    // Creates new test arg files if specified.
    if (!testArgs.isEmpty()) {
      TestArgumentsPb.Builder builder = TestArgumentsPb.newBuilder();
      for (Entry<String, String> arg : testArgs.entrySet()) {
        builder.addArg(
            TestArgumentPb.newBuilder().setName(arg.getKey()).setValue(arg.getValue()).build());
      }
      TestArgumentsPb testArgsPb = builder.build();

      String hostFilePath = PathUtil.join(hostTmpFileDir, ANDROID_TEST_TEST_ARGS_FILE_NAME);
      log.atInfo().alsoTo(logger).log("Create test args file: \n%s", testArgsPb.toString().trim());
      try {
        localFileUtil.writeToFile(hostFilePath, testArgsPb.toByteArray());
        log.atInfo()
            .alsoTo(logger)
            .log("Push test args file to device (forceAdbPush: %s)", forceAdbPush);
        int sdkVersion = getDeviceSdkVersion(warnings, serial);

        // Multi user special case, try to use "adb push" to push "test_args.dat" file to device
        // instead of using "content write", see AndroidFileUtil#getExternalStoragePath.
        boolean isMultiUserSpecialCase =
            deviceExternalStoragePath.startsWith(
                AndroidFileUtil.MULTI_USER_EXTERNAL_STORAGE_PATH_PREFIX);

        // "adb shell content write" is only available from Android Q.
        if (sdkVersion > AndroidVersion.PI.getEndSdkVersion()
            && !isMultiUserSpecialCase
            && !forceAdbPush) {
          // ContentProvider for FileHost.TEST_ARGS does not support read/write.
          // Use TestStorageConstants.INTERNAL_USE_PROVIDER_AUTHORITY + TEST_ARGS_FILE_NAME
          // which point to the same folder.
          String testArgsContentUri =
              String.format(
                  "content://%s/%s",
                  TestStorageConstants.INTERNAL_USE_PROVIDER_AUTHORITY,
                  ANDROID_TEST_TEST_ARGS_FILE_NAME);
          contentWrite(
              serial,
              testArgsContentUri,
              getCurrentUser(serial, sdkVersion).orElse(null),
              hostFilePath);
        } else {
          // Fall back to "adb push" for Android Q- and multi-user special case.
          if (sdkVersion == 0) {
            // Try to get device SDK version again
            sdkVersion = settingUtil.getDeviceSdkVersion(serial);
          }
          String deviceFilePath =
              PathUtil.join(
                  deviceExternalStoragePath,
                  ANDROID_TEST_DEVICE_PATH_INTERNAL_USE + ANDROID_TEST_TEST_ARGS_FILE_NAME);
          androidFileUtil.push(serial, sdkVersion, hostFilePath, deviceFilePath);
          if (isMultiUserSpecialCase && !skipClearMediaProviderForMultiUserCase) {
            // Based on b/406931839#comment3, try to force sync. But for case in b/447394794, users
            // want to skip this step.
            String forceSyncCommand =
                "pm clear "
                    + (sdkVersion <= AndroidVersion.ANDROID_12L.getEndSdkVersion()
                        ? "com.android.providers.media.module"
                        : "com.google.android.providers.media.module");
            try {
              String output = adb.runShell(serial, forceSyncCommand);
              logger.atInfo().log(
                  "Force sync by running '%s' output: %s", forceSyncCommand, output);
              // Give MediaProvider time to reindex the newly pushed test args file before the
              // instrumentation test starts.
              logger.atInfo().log(
                  "Sleeping for %d seconds for MediaProvider to reindex files...",
                  MEDIA_PROVIDER_REINDEX_DELAY.toSeconds());
              sleeper.sleep(MEDIA_PROVIDER_REINDEX_DELAY);
            } catch (MobileHarnessException e) {
              logger.atWarning().log(
                  "Failed to force sync by running '%s':%s",
                  forceSyncCommand, MoreThrowables.shortDebugString(e));
            }
          }
        }
      } catch (MobileHarnessException e) {
        throw new MobileHarnessException(
            AndroidErrorId.ANDROID_INSTRUMENTATION_PREPARE_TEST_ARGS_ERROR,
            "Failed to create test args file: " + e.getMessage(),
            e);
      }
    }
  }

  /**
   * Processes the test instrument output files generated by {@code
   * AndroidTestUtil.getTestOutputStream()}. Pulls them out from device and will be sent to Sponge
   * at the end of the whole processing workflow.
   *
   * @param testInfo The target {@code testInfo} of this test
   * @param deviceId The related Android device
   * @param externalStoragePath External storage path of the generated files
   * @throws MobileHarnessException if fails to execute the commands or timeout
   * @throws InterruptedException InterruptedException when adb pull gets interrupted
   * @since Lab Server 4.68.0
   */
  public void processInstrumentOutputFiles(
      TestInfo testInfo, String deviceId, String externalStoragePath)
      throws InterruptedException, MobileHarnessException {
    processInstrumentOutputAndCoverageFiles(
        testInfo, deviceId, externalStoragePath, /* isCoverageFile= */ false);
  }

  /**
   * Processes the test instrument coverage files generated when coverage is enabled. Pulls them out
   * from device and will be sent to Sponge at the end of the whole processing workflow.
   *
   * @param testInfo The target {@code testInfo} of this test
   * @param deviceId The related Android device
   * @param externalStoragePath External storage path of the generated files
   * @throws MobileHarnessException if fails to execute the commands or timeout
   * @throws InterruptedException InterruptedException when adb pull gets interrupted
   */
  public void processInstrumentCoverageFiles(
      TestInfo testInfo, String deviceId, String externalStoragePath)
      throws InterruptedException, MobileHarnessException {
    processInstrumentOutputAndCoverageFiles(
        testInfo, deviceId, externalStoragePath, /* isCoverageFile= */ true);
  }

  /**
   * Processes the test instrument files, including test output files and test coverage files
   * generated by {@code AndroidTestUtil.getTestOutputStream()}, controlled by {@code
   * isCoverageFile} to indicate whether to process coverage files or output files. Pulls them out
   * from device and will be sent to Sponge at the end of the whole processing workflow.
   *
   * @param testInfo The target {@code testInfo} of this test
   * @param deviceId The related Android device
   * @param externalStoragePath External storage path of the generated files
   * @param isCoverageFile Whether to process coverage files or output files
   * @throws MobileHarnessException if fails to execute the commands or timeout
   * @throws InterruptedException InterruptedException when adb pull gets interrupted
   */
  private void processInstrumentOutputAndCoverageFiles(
      TestInfo testInfo, String deviceId, String externalStoragePath, boolean isCoverageFile)
      throws InterruptedException, MobileHarnessException {
    if (isNullExternalStoragePath(testInfo, externalStoragePath)) {
      return;
    }

    int deviceSdkVersion = getDeviceSdkVersion(testInfo.warnings(), deviceId);
    if (deviceSdkVersion == 0) {
      return;
    }

    String tmpHostDir = PathUtil.join(testInfo.getTmpFileDir(), "pull_" + UUID.randomUUID());
    boolean hasFile;
    try {
      if (deviceSdkVersion > AndroidVersion.PI.getEndSdkVersion()) {
        // Use content read for Android Q and above.
        hasFile =
            contentReadFolder(
                deviceId,
                String.format(
                    "content://%s",
                    isCoverageFile
                        ? TestStorageConstants.INTERNAL_USE_PROVIDER_AUTHORITY
                        : TestStorageConstants.TEST_OUTPUT_PROVIDER_AUTHORITY),
                tmpHostDir,
                getCurrentUser(deviceId, deviceSdkVersion).orElse(null));
      } else {
        // Use adb pull for Android Q-.
        // For Android P-, there is no isolated-storage feature, so no need to check sandbox folder.
        String devicePath =
            PathUtil.join(
                externalStoragePath,
                isCoverageFile
                    ? ANDROID_TEST_DEVICE_PATH_INTERNAL_USE
                    : ANDROID_TEST_DEVICE_PATH_TEST_OUTPUT);
        // Do not create the host folder before pull files.
        // Pulls the device output folder /sdcard/googletest/test_outputfiles/, to new TMP_FILE host
        // folder which doesn't exist, to make sure it doesn't create the sub-directory
        // test_outputfiles under it. See b/32065697.
        hasFile =
            pullInstrumentFiles(
                testInfo, deviceId, devicePath, tmpHostDir, /* shouldCreateFolder= */ false);
      }

      if (!hasFile) {
        testInfo
            .log()
            .atInfo()
            .alsoTo(logger)
            .log(
                "Skip pulling instrumentation files from device %s as directory doesn't exist,"
                    + " isCoverageFile: %s",
                deviceId, isCoverageFile);
        return;
      }

      String desHostDir = testInfo.getGenFileDir();
      // Moves the content of the tmp dir to test GEN_FILE dir.
      for (File subFileOrDir : localFileUtil.listFilesOrDirs(tmpHostDir)) {
        String subFileOrDirPath = subFileOrDir.getPath();
        if (!isCoverageFile || subFileOrDirPath.endsWith(".ec")) {
          localFileUtil.moveFileOrDir(subFileOrDirPath, desHostDir);
          testInfo
              .log()
              .atInfo()
              .alsoTo(logger)
              .log(
                  "Moved test output file/dir %s to GEN_FILE dir %s, isCoverageFile: %s",
                  subFileOrDirPath, desHostDir, isCoverageFile);
        }
      }
      // Leaves the tmp dir alone, MH framework will clean it up after the test.
    } catch (MobileHarnessException e) {
      testInfo
          .warnings()
          .addAndLog(
              new MobileHarnessException(
                  isCoverageFile
                      ? AndroidErrorId.ANDROID_INSTRUMENTATION_PROCESS_TEST_COVERAGE_FILE_ERROR
                      : AndroidErrorId.ANDROID_INSTRUMENTATION_PROCESS_TEST_OUTPUT_ERROR,
                  "Failed to pull test output file from device: " + e.getMessage(),
                  e),
              logger);
      // Fail the test if it's a coverage file pulling failure.
      if (isCoverageFile) {
        testInfo.resultWithCause().setNonPassing(TestResult.ERROR, e);
      }
    }
  }

  /**
   * Processes the test instrument property files generated by {@code
   * AndroidTestUtil.addStatsToSponge()}. This will be pulled out from the device and then parsed to
   * Sponge as properties at the end of the whole processing workflow.
   *
   * @param testInfo The target {@code testInfo} of this test
   * @param deviceId The related Android device
   * @param externalStoragePath External storage path of the generated files
   * @throws MobileHarnessException if fails to execute the commands or timeout
   * @throws InterruptedException InterruptedException when adb pull gets interrupted
   * @since Lab Server 4.68.0
   */
  public void processInstrumentPropertyFiles(
      TestInfo testInfo, String deviceId, String externalStoragePath)
      throws MobileHarnessException, InterruptedException {
    if (isNullExternalStoragePath(testInfo, externalStoragePath)) {
      return;
    }

    int deviceSdkVersion = getDeviceSdkVersion(testInfo.warnings(), deviceId);
    if (deviceSdkVersion == 0) {
      return;
    }

    String hostPropertyDir =
        PathUtil.join(testInfo.getTmpFileDir(), ANDROID_TEST_DEVICE_PATH_TEST_PROPERTIES);
    boolean hasOutputFile;
    try {
      if (deviceSdkVersion > AndroidVersion.PI.getEndSdkVersion()) {
        // Use content read for Android Q.
        hasOutputFile =
            contentReadFolder(
                deviceId,
                String.format(
                    "content://%s", TestStorageConstants.OUTPUT_PROPERTIES_PROVIDER_AUTHORITY),
                hostPropertyDir,
                getCurrentUser(deviceId, deviceSdkVersion).orElse(null));
      } else {
        // Use adb pull for Android Q-.
        // For Android P-, there is no isolated-storage feature, so no need to check sandbox folder.
        String devicePath =
            PathUtil.join(externalStoragePath, ANDROID_TEST_DEVICE_PATH_TEST_PROPERTIES);
        hasOutputFile =
            pullInstrumentFiles(
                testInfo, deviceId, devicePath, hostPropertyDir, /* shouldCreateFolder= */ true);
      }
    } catch (MobileHarnessException e) {
      throw new MobileHarnessException(
          AndroidErrorId.ANDROID_INSTRUMENTATION_PULL_TEST_PROPERTY_ERROR,
          String.format("Failed to pull property files from device %s", deviceId),
          e);
    }

    if (!hasOutputFile) {
      testInfo
          .log()
          .atInfo()
          .alsoTo(logger)
          .log(
              "Skip pulling instrumentation property files from device %s as output doesn't exist",
              deviceId);
      return;
    }

    long remainingChars = MAX_TOTAL_TEST_PROPERTY_CHARS;
    for (File propertyFile : localFileUtil.listFiles(hostPropertyDir, true)) {
      try {
        ImmutableMap<String, String> properties = readTestPropertyFile(propertyFile);
        remainingChars -=
            properties.entrySet().stream()
                .mapToLong(e -> (long) e.getKey().length() + e.getValue().length())
                .sum();
        if (remainingChars < 0) {
          throw new IOException(
              "Test properties exceed " + MAX_TOTAL_TEST_PROPERTY_CHARS + " characters");
        }
        properties.forEach(testInfo.properties()::add);
      } catch (IOException | ClassNotFoundException e) {
        testInfo
            .warnings()
            .addAndLog(
                new MobileHarnessException(
                    AndroidErrorId.ANDROID_INSTRUMENTATION_PROCESS_TEST_PROPERTY_ERROR,
                    "Failed to parse test property file "
                        + propertyFile.getPath()
                        + ": "
                        + e.getMessage(),
                    e),
                logger);
      }
    }
  }

  /**
   * Reads a test property file written by AndroidX {@code TestStorage.addOutputProperties()} as a
   * serialized {@code HashMap<String, Serializable>}.
   */
  private static ImmutableMap<String, String> readTestPropertyFile(File propertyFile)
      throws IOException, ClassNotFoundException {
    // ObjectInputStream.readString() does not invoke ObjectInputFilter on TC_LONGSTRING.
    if (propertyFile.length() > MAX_TEST_PROPERTY_FILE_BYTES) {
      throw new IOException(
          "Test property file exceeds " + MAX_TEST_PROPERTY_FILE_BYTES + " bytes");
    }
    try (ObjectInputStream in = new ObjectInputStream(new FileInputStream(propertyFile))) {
      in.setObjectInputFilter(TEST_PROPERTY_FILE_FILTER);
      Object properties;
      try {
        properties = in.readObject();
      } catch (StackOverflowError e) {
        throw new IOException("Malformed test property file", e);
      }
      if (!(properties instanceof Map<?, ?> map)) {
        throw new IOException(
            "Expected a map in test property file but got "
                + (properties == null ? "null" : properties.getClass().getName()));
      }
      ImmutableMap.Builder<String, String> builder =
          ImmutableMap.builderWithExpectedSize(map.size());
      for (Map.Entry<?, ?> entry : map.entrySet()) {
        Object value = entry.getValue();
        if (!(entry.getKey() instanceof String key) || !isAllowedPropertyValue(value)) {
          throw new IOException("Property contains disallowed nested type or non-String key");
        }
        builder.put(key, String.valueOf(value));
      }
      return builder.buildKeepingLast();
    }
  }

  private static boolean isAllowedPropertyValue(@Nullable Object value) {
    return value == null
        || value instanceof String
        || value instanceof Number
        || value instanceof Boolean
        || value instanceof Character;
  }

  public void pullInstrumentationFilesFromDevice(
      String deviceId, TestInfo testInfo, @Nullable String externalStoragePath)
      throws InterruptedException {
    // b/132998532. Device may be disconnected within instrumentation test, so ensure device is
    // online before pulling files from it.
    boolean isDeviceOnline = false;
    try {
      isDeviceOnline =
          RetryingCallable.newBuilder(
                  () -> {
                    boolean isOnline = false;
                    try {
                      isOnline = systemStateManager.isOnline(deviceId);
                    } catch (MobileHarnessException e) {
                      throw new MobileHarnessException(
                          AndroidErrorId.ANDROID_INSTRUMENTATION_GET_ONLINE_DEVICES_ERROR,
                          e.getMessage(),
                          e);
                    }
                    if (!isOnline) {
                      throw new MobileHarnessException(
                          AndroidErrorId.ANDROID_INSTRUMENTATION_GET_ONLINE_DEVICES_ERROR,
                          String.format("Device %s is not online", deviceId));
                    }
                    return true;
                  },
                  RetryStrategy.exponentialBackoff(
                      DEVICE_RECONNECT_INITIAL_DELAY,
                      DEVICE_RECONNECT_DELAY_MULTIPLIER,
                      DEVICE_RECONNECT_MAX_RETRIES))
              .setSleeper(sleeper)
              .setPredicate(e -> e instanceof MobileHarnessException)
              .build()
              .call();
      if (isDeviceOnline) {
        processInstrumentOutputFiles(testInfo, deviceId, externalStoragePath);
        processInstrumentPropertyFiles(testInfo, deviceId, externalStoragePath);

        // Only process coverage files when the enable_coverage is true.
        if (testInfo
            .jobInfo()
            .params()
            .getBool(AndroidInstrumentationDriverSpec.PARAM_ENABLE_COVERAGE, false)) {
          processInstrumentCoverageFiles(testInfo, deviceId, externalStoragePath);
        }
      } else {
        testInfo
            .log()
            .atInfo()
            .alsoTo(logger)
            .log(
                "Device %s is not online after %d retries, skip pulling instrumentation files from"
                    + " it",
                deviceId, DEVICE_RECONNECT_MAX_RETRIES);
      }
    } catch (RetryException | MobileHarnessException e) {
      testInfo
          .warnings()
          .addAndLog(
              new MobileHarnessException(
                  AndroidErrorId.ANDROID_INSTRUMENTATION_PULL_FILE_ERROR,
                  String.format(
                      "Failed to check if device %s is online after %d retries",
                      deviceId, DEVICE_RECONNECT_MAX_RETRIES),
                  e),
              logger);
    }
  }

  /**
   * Pushes the test data to device.
   *
   * <p>The test data is specified by the {@code AndroidInstrumentationDriverSpec.TAG_TEST_DATA}. It
   * should be rooted at google3.
   *
   * <p>The test data can be accessed by {@code AndroidTestUtil.getTestDataInputStream}.
   *
   * @param testInfo The target {@code testInfo} of this test
   * @param deviceId The related Android device
   * @param testDataFiles Data files to be pushed to device for this test
   * @param externalStoragePath External storage path of the generated files
   * @throws InterruptedException InterruptedException when adb pull gets interrupted
   */
  public void pushTestData(
      TestInfo testInfo,
      String deviceId,
      Set<String> testDataFiles,
      @Nullable String externalStoragePath)
      throws InterruptedException {
    if (isNullExternalStoragePath(testInfo, externalStoragePath)) {
      return;
    }

    int deviceSdkVersion = getDeviceSdkVersion(testInfo.warnings(), deviceId);
    if (deviceSdkVersion == 0) {
      return;
    }

    for (String testDataPathOnHost : testDataFiles) {
      try {
        // Gets Google3 relative path.
        int lastIndex = testDataPathOnHost.lastIndexOf("/google3/");
        if (lastIndex < 0) {
          testInfo
              .warnings()
              .addAndLog(
                  new MobileHarnessException(
                      AndroidErrorId.ANDROID_INSTRUMENTATION_INVALID_TEST_DATA,
                      testDataPathOnHost + " is not a google3 data file/dir, ignored"),
                  logger);
          continue;
        }

        String testDataRelativePath = testDataPathOnHost.substring(lastIndex);

        // Pushing test data thru "adb push" until bug (b/128948778) fixed.
        // Currently androidx.test.services.storage intend to disable insert/update operation.
        // See
        // third_party/android/androidx_test/services/storage/java/androidx/test/services/storage/provider/AbstractFileContentProvider.java.
        if (deviceSdkVersion > MAGIC_SDK_VERSION) {
          String contentUri =
              String.format(
                  "content://%s%s",
                  TestStorageConstants.TEST_RUNFILES_PROVIDER_AUTHORITY, testDataRelativePath);
          contentWrite(
              deviceId,
              contentUri,
              getCurrentUser(deviceId, deviceSdkVersion).orElse(null),
              testDataPathOnHost);
        } else {
          String testDataDirOnDevice =
              PathUtil.join(externalStoragePath, ANDROID_TEST_DEVICE_PATH_TEST_RUNFILES);
          // Pushes the file.
          String output =
              androidFileUtil.push(
                  deviceId,
                  deviceSdkVersion,
                  testDataPathOnHost,
                  PathUtil.join(testDataDirOnDevice, testDataRelativePath));
          logger.atInfo().log(
              "Push test data to %s:\n %s",
              PathUtil.join(testDataDirOnDevice, testDataRelativePath), output);
        }
      } catch (MobileHarnessException e) {
        testInfo
            .warnings()
            .addAndLog(
                new MobileHarnessException(
                    AndroidErrorId.ANDROID_INSTRUMENTATION_PUSH_TEST_DATA_ERROR, e.getMessage(), e),
                logger);
      }
    }
  }

  /**
   * Pushes a test filter file from the host to the device and returns the device file path to pass
   * via {@code -e testFile} or {@code -e notTestFile}.
   */
  public String pushTestFile(
      TestInfo testInfo,
      String deviceId,
      int deviceSdkVersion,
      String hostFilePath,
      String deviceRelativeFilePath,
      @Nullable String externalStoragePath)
      throws MobileHarnessException, InterruptedException {
    boolean useTestStorageService =
        testInfo
            .jobInfo()
            .params()
            .getBool(AndroidInstrumentationDriverSpec.PARAM_USE_TEST_STORAGE_SERVICE, true);
    if (useTestStorageService && isNullExternalStoragePath(testInfo, externalStoragePath)) {
      throw new MobileHarnessException(
          AndroidErrorId.ANDROID_INSTRUMENTATION_EXTERNAL_STORAGE_NOT_FOUND,
          "Cannot push test file to test storage because no writable external storage was"
              + " found on device "
              + deviceId);
    }
    String deviceFilePath =
        PathUtil.join(ANDROID_TEST_FILTER_DIR_ON_DEVICE, deviceRelativeFilePath);
    try {
      String output =
          androidFileUtil.push(deviceId, deviceSdkVersion, hostFilePath, deviceFilePath);
      testInfo
          .log()
          .atInfo()
          .alsoTo(logger)
          .log("Push test file to %s:\n%s", deviceFilePath, output);
      if (useTestStorageService) {
        // RunnerArgs.parseTestFile strips the leading '/' from deviceFilePath and passes it to
        // TestStorage.openInputFile, which TestDataContentProvider resolves relative to
        // testRunfilesDirOnDevice.
        String testRunfilesDirOnDevice =
            PathUtil.join(externalStoragePath, ANDROID_TEST_DEVICE_PATH_TEST_RUNFILES);
        String testStorageFilePath = PathUtil.join(testRunfilesDirOnDevice, deviceFilePath);
        String testStorageOutput =
            androidFileUtil.push(deviceId, deviceSdkVersion, hostFilePath, testStorageFilePath);
        testInfo
            .log()
            .atInfo()
            .alsoTo(logger)
            .log(
                "Push test file for TestStorage to %s:\n%s",
                testStorageFilePath, testStorageOutput);
      }
      return deviceFilePath;
    } catch (MobileHarnessException e) {
      throw new MobileHarnessException(
          AndroidErrorId.ANDROID_INSTRUMENTATION_PUSH_FILE_ERROR,
          String.format("Failed to push test file %s to device %s", hostFilePath, deviceId),
          e);
    }
  }

  /**
   * Checks if need to show raw results for the "am instrument" command call.
   *
   * @param testInfo The target {@code testInfo} of this test
   */
  public boolean showRawResultsIfNeeded(TestInfo testInfo)
      throws MobileHarnessException, InterruptedException {
    boolean showRawResults = false;
    if (testInfo.jobInfo().params().isTrue(AndroidInstrumentationDriverSpec.PARAM_SPLIT_METHODS)) {
      testInfo
          .properties()
          .add(
              SplitMethodSpec.PROPERTY_METHOD_DELIMITER,
              AndroidInstrumentationDriverSpec.METHODS_DELIMITER);
      showRawResults = true;
    }
    if (testInfo
        .jobInfo()
        .params()
        .isTrue(AndroidInstrumentationDriverSpec.PARAM_SHOW_RAW_RESULT)) {
      showRawResults = true;
    }
    return showRawResults;
  }

  /**
   * Gets the test result from the testInfo and check if the individual test cases passed.
   *
   * @param deviceId The related Android device
   * @param testInfo The target {@code testInfo} of this test
   * @param gtestXmlFile The gtest XML file path with the file name (e.g.
   *     /sdcard/Download/test_results.xml)
   * @param exception returns the exception after parsing the gtest XML files
   */
  public GtestResult processGtestResult(
      String deviceId,
      TestInfo testInfo,
      String gtestXmlFile,
      @Nullable MobileHarnessException exception)
      throws InterruptedException {
    // Handle the CommandException exception first
    if (exception != null) {
      if (exception.getErrorId() == AndroidErrorId.ANDROID_INSTRUMENTATION_COMMAND_EXEC_TIMEOUT) {
        return GtestResult.of(TestResult.TIMEOUT, Optional.of(exception.getMessage()));
      } else {
        return GtestResult.of(TestResult.ERROR, Optional.of(exception.getMessage()));
      }
    }

    // Ensure device is online before pulling files from it.
    try {
      boolean isDeviceOnline = systemStateManager.isOnline(deviceId);
      if (!isDeviceOnline) {
        return GtestResult.of(
            TestResult.ERROR, Optional.of(String.format("Device %s is not online", deviceId)));
      }
    } catch (MobileHarnessException e) {
      return GtestResult.of(TestResult.ERROR, Optional.of(e.getMessage()));
    }

    boolean hasTestFailures =
        testInfo.subTests().getAll().values().stream()
            .anyMatch(AndroidInstrumentationUtil::isTestFailedOrError);
    if (hasTestFailures) {
      return GtestResult.of(TestResult.FAIL, Optional.of("Test cases failed."));
    }

    // The tests passed.
    return GtestResult.of(TestResult.PASS, Optional.empty());
  }

  private static boolean isTestFailedOrError(TestInfo subTest) {
    return subTest.resultWithCause().get().type() == Test.TestResult.FAIL
        || subTest.resultWithCause().get().type() == Test.TestResult.ERROR;
  }

  /** Check the external storage path is not null. */
  private static boolean isNullExternalStoragePath(TestInfo testInfo, String externalStoragePath) {
    if (externalStoragePath == null) {
      testInfo
          .warnings()
          .addAndLog(
              new MobileHarnessException(
                  AndroidErrorId.ANDROID_INSTRUMENTATION_EXTERNAL_STORAGE_NOT_FOUND,
                  "No writable external storage"),
              logger);
      return true;
    }
    return false;
  }

  /** A provider folder: its content URI, decoded provider path, and host directory. */
  private record ContentFolder(String uri, String providerPath, Path hostDir, int depth) {
    String childUri(String name) {
      return uri + "/" + URI_SEGMENT_ESCAPER.escape(name);
    }

    ContentFolder child(String name, Path childHostDir) {
      return new ContentFolder(childUri(name), providerPath + "/" + name, childHostDir, depth + 1);
    }
  }

  /** A single entry returned by {@code adb shell content query}, with its decoded child name. */
  @VisibleForTesting
  record ContentRow(String name, String type) {
    boolean isDirectory() {
      return type.equals(AndroidTestContent.FileType.DIRECTORY.getType());
    }

    boolean isFile() {
      return type.equals(AndroidTestContent.FileType.FILE.getType());
    }
  }

  /** Content read does not support folder, so iteratively query folders and read regular files. */
  private boolean contentReadFolder(
      String deviceId, String contentUri, String tmpHostDir, @Nullable String userId)
      throws MobileHarnessException, InterruptedException {
    Deque<ContentFolder> folders = new ArrayDeque<>();
    folders.push(
        new ContentFolder(
            contentUri, /* providerPath= */ "", Path.of(tmpHostDir).normalize(), /* depth= */ 0));
    boolean hasOutput = false;
    while (!folders.isEmpty()) {
      ContentFolder folder = folders.pop();
      if (folder.depth() > MAX_CONTENT_FOLDER_DEPTH) {
        logger.atWarning().log(
            "Skip content folder %s which exceeds max depth %d",
            folder.uri(), MAX_CONTENT_FOLDER_DEPTH);
        continue;
      }
      String output = contentQuery(deviceId, folder.uri(), userId);
      logger.atInfo().log("Query content %s output: %s", folder.uri(), output);
      for (ContentRow row : parseChildRows(output, folder.providerPath())) {
        Optional<Path> hostPath = resolveChildHostPath(folder.hostDir(), row.name());
        if (hostPath.isEmpty()) {
          logger.atWarning().log("Skip invalid content name [%s] in %s", row.name(), folder.uri());
          continue;
        }
        if (row.isDirectory()) {
          folders.push(folder.child(row.name(), hostPath.get()));
        } else if (row.isFile()) {
          contentReadFile(deviceId, folder.childUri(row.name()), userId, hostPath.get());
          hasOutput = true;
        } else {
          logger.atWarning().log(
              "Skip unsupported content type [%s] in %s", row.type(), folder.uri());
        }
      }
    }
    return hasOutput;
  }

  /**
   * Parses direct child rows under {@code providerPath} from {@code adb shell content query}
   * output.
   *
   * <p>{@code AbstractFileContentProvider.query()} emits each row's {@code name} as {@code
   * uri.getPath() + "/" + Uri.encode(child.getName())}: the parent prefix {@code providerPath} is
   * URI-decoded, while only the direct child segment is percent-encoded:
   *
   * <pre>
   * $ adb shell content query --uri content://outputfiles
   * Row: 0 name=/test.txt, type=f, size=15, _data=/test.txt, _display_name=test.txt, _size=15
   * Row: 1 name=/my%20folder, type=d, size=1, _data=/my folder, _display_name=my folder, _size=4096
   * $ adb shell content query --uri content://outputfiles/my%20folder
   * Row: 0 name=/my folder/sub%20file.txt, type=f, size=0, _data=/my folder/sub file.txt, _size=0
   * </pre>
   */
  @VisibleForTesting
  static ImmutableList<ContentRow> parseChildRows(String output, String providerPath) {
    if (output.trim().startsWith(CONTENT_QUERY_OUTPUT_NO_RESULT)) {
      return ImmutableList.of();
    }
    String expectedPrefix = providerPath + "/";
    Matcher rowPrefixMatcher = CONTENT_QUERY_ROW_PREFIX_PATTERN.matcher("");
    Matcher childMatcher = CONTENT_QUERY_CHILD_PATTERN.matcher("");
    ImmutableList.Builder<ContentRow> rows = ImmutableList.builder();
    for (String line : Splitters.LINE_SPLITTER.split(output)) {
      if (!rowPrefixMatcher.reset(line).find()) {
        continue;
      }
      if (!line.startsWith(expectedPrefix, rowPrefixMatcher.end())
          || !childMatcher
              .reset(line.substring(rowPrefixMatcher.end() + expectedPrefix.length()))
              .find()) {
        logger.atWarning().log("Skip invalid content row [%s] under [%s]", line, providerPath);
        continue;
      }
      decodeUriSegment(childMatcher.group("NAME"))
          .ifPresentOrElse(
              name -> rows.add(new ContentRow(name, childMatcher.group("TYPE"))),
              () ->
                  logger.atWarning().log(
                      "Skip malformed content name [%s] under [%s]",
                      childMatcher.group("NAME"), providerPath));
    }
    return rows.build();
  }

  /**
   * Resolves a decoded single-segment child name under normalized {@code hostFolder}, rejecting
   * empty/dot/dot-dot segments, path separators, and control characters.
   */
  @VisibleForTesting
  static Optional<Path> resolveChildHostPath(Path hostFolder, String childName) {
    if (INVALID_CONTENT_NAME_SEGMENTS.contains(childName)
        || childName.indexOf('/') >= 0
        || childName.indexOf('\\') >= 0) {
      return Optional.empty();
    }
    try {
      return Optional.of(hostFolder.resolve(childName).normalize())
          .filter(path ->
              childName.chars().noneMatch(Character::isISOControl)
                  && hostFolder.equals(path.getParent()));
    } catch (InvalidPathException e) {
      return Optional.empty();
    }
  }

  /** Decodes a {@code Uri.encode()}d path segment; returns empty for malformed escapes. */
  private static Optional<String> decodeUriSegment(String segment) {
    try {
      return Optional.of(URLDecoder.decode(segment.replace("+", "%2B"), UTF_8));
    } catch (IllegalArgumentException e) {
      return Optional.empty();
    }
  }

  /** Reads a content file to the host path, creating its parent folder if needed. */
  private void contentReadFile(String deviceId, String uri, @Nullable String userId, Path hostPath)
      throws MobileHarnessException, InterruptedException {
    try {
      localFileUtil.prepareDir(hostPath.getParent().toString());
      contentRead(deviceId, uri, userId, hostPath);
      logger.atInfo().log("Read content %s to %s", uri, hostPath);
    } catch (MobileHarnessException e) {
      throw new MobileHarnessException(
          AndroidErrorId.ANDROID_INSTRUMENTATION_CONTENT_READ_FOLDER_ERROR,
          String.format("Failed to read content %s from folder.", uri),
          e);
    }
  }

  /**
   * Simple version of "adb shell content read" with output redirect to host file.
   *
   * @param deviceId device serial number
   * @param uri uri address for content
   * @param userId which user to read the content
   * @param desFilePath file path on host machine as output
   */
  private void contentRead(String deviceId, String uri, @Nullable String userId, Path desFilePath)
      throws MobileHarnessException, InterruptedException {
    // Redirect the output directly into a file in host machine which is recommended way.
    // See b/126805032 for detail.
    Command command =
        getAdbContentCommand(deviceId, "read", uri, userId)
            .redirectStderr(false)
            .writeStdoutTo(desFilePath);
    try {
      var unused = commandExecutor.run(command);
    } catch (CommandException e) {
      throw new MobileHarnessException(
          AndroidErrorId.ANDROID_INSTRUMENTATION_CONTENT_READ_ERROR,
          String.format("Failed to read content with command: %s", command),
          e);
    }
  }

  /**
   * Simple version of "adb shell content write" with input redirect from host file.
   *
   * @param deviceId device serial number
   * @param uri uri address for content
   * @param userId which user to read the content
   * @param srcFilePath file path on host machine as input
   */
  private void contentWrite(
      String deviceId, String uri, @Nullable String userId, String srcFilePath)
      throws MobileHarnessException, InterruptedException {
    // Redirect the input directly from a file in host machine which is recommended way.
    // See b/126805032 for detail.
    Command command = getAdbContentCommand(deviceId, "write", uri, userId);
    try (InputStream input = new FileInputStream(srcFilePath)) {
      CommandProcess process = commandExecutor.start(command);
      // Closing stdin sends EOF to adb.
      try (OutputStream stdin = process.stdinStream()) {
        input.transferTo(stdin);
      }
      logger.atInfo().log("Executed command [%s]: [%s]", command, process.await().stdout());
    } catch (IOException | CommandException e) {
      throw new MobileHarnessException(
          AndroidErrorId.ANDROID_INSTRUMENTATION_CONTENT_WRITE_ERROR,
          String.format("Failed to write content from %s with command: %s", srcFilePath, command),
          e);
    }
  }

  /**
   * Simple version of "adb shell content query".
   *
   * @param deviceId device serial number
   * @param uri uri address for content
   * @param userId which user to read the content
   * @return output of command execution
   */
  private String contentQuery(String deviceId, String uri, @Nullable String userId)
      throws MobileHarnessException, InterruptedException {
    String contentCommand = getContentShellCommand("query", uri, userId);

    try {
      return adb.runShell(deviceId, contentCommand);
    } catch (MobileHarnessException e) {
      throw new MobileHarnessException(
          AndroidErrorId.ANDROID_INSTRUMENTATION_CONTENT_QUERY_ERROR,
          String.format("Failed to query content with command: %s", contentCommand),
          e);
    }
  }

  /**
   * Gets the "adb shell content ..." command. It runs adb directly rather than through a host
   * shell, since the uri may come from the device.
   */
  private Command getAdbContentCommand(
      String deviceId, String action, String uri, @Nullable String userId) {
    return Command.of(
        adb.getAdbPath(), "-s", deviceId, "shell", getContentShellCommand(action, uri, userId));
  }

  /** Gets the "content ..." command for the device shell, with all arguments shell-escaped. */
  private static String getContentShellCommand(String action, String uri, @Nullable String userId) {
    return String.format("content %s --uri %s", action, ShellUtils.shellEscape(uri))
        + (userId == null ? "" : " --user " + ShellUtils.shellEscape(userId));
  }

  /**
   * Enables MANAGE_EXTERNAL_STORAGE for package. This API only works for both root and non-root
   * device with SDK >= 30.
   */
  @VisibleForTesting
  void enableManageExternalStorageForApk(String deviceId, String packageName)
      throws MobileHarnessException, InterruptedException {
    try {
      Optional<AppOperationMode> appOperationMode =
          settingUtil.getPackageOperationMode(
              deviceId, packageName, APP_OP_MANAGE_EXTERNAL_STORAGE);
      logger.atInfo().log(
          "App operation mode for %s on device %s is: %s",
          APP_OP_MANAGE_EXTERNAL_STORAGE, deviceId, appOperationMode);
      if (appOperationMode.orElse(null) != AppOperationMode.ALLOW) {
        settingUtil.setPackageOperationMode(
            deviceId, packageName, APP_OP_MANAGE_EXTERNAL_STORAGE, AppOperationMode.ALLOW);
      }
    } catch (MobileHarnessException e) {
      throw new MobileHarnessException(
          AndroidErrorId.ANDROID_INSTRUMENTATION_ENABLE_MANAGE_EXTERNAL_STORAGE_ERROR,
          String.format(
              "Failed to enable %s for package %s", APP_OP_MANAGE_EXTERNAL_STORAGE, packageName),
          e);
    }
  }

  /**
   * Sets mock location enabled for the device.
   *
   * @param deviceId device serial number
   * @param packageName package name of the test app to be set as mock location provider
   * @param sdkVersion SDK version of the device
   */
  public void setMockLocationEnabled(String deviceId, String packageName, int sdkVersion)
      throws MobileHarnessException, InterruptedException {
    logger.atInfo().log("Enable mock location for device %s and package %s", deviceId, packageName);
    var unused = settingUtil.allowMockLocation(deviceId);
    if (sdkVersion >= AndroidVersion.MARSHMALLOW.getStartSdkVersion()) {
      settingUtil.setDefaultMockLocationProvider(deviceId, packageName);
    }
  }

  private Optional<String> getCurrentUser(String deviceId, @Nullable Integer deviceSdkVersion)
      throws MobileHarnessException, InterruptedException {
    if (deviceSdkVersion != null
        && deviceSdkVersion >= AndroidVersion.NOUGAT.getStartSdkVersion()) {
      return Optional.of(
          Integer.toString(androidUserUtil.getCurrentUser(deviceId, deviceSdkVersion)));
    }
    return Optional.empty();
  }

  /** Return actual sdk version or 0 if failed to read. */
  private int getDeviceSdkVersion(Warnings warnings, String deviceId) throws InterruptedException {
    int deviceSdkVersion = 0;
    try {
      deviceSdkVersion = settingUtil.getDeviceSdkVersion(deviceId);
    } catch (MobileHarnessException e) {
      warnings.addAndLog(
          new MobileHarnessException(
              AndroidErrorId.ANDROID_INSTRUMENTATION_GET_SDK_VERSION_ERROR,
              String.format("Failed to read device sdk version from device %s", deviceId)),
          logger);
    }
    return deviceSdkVersion;
  }

  /** Gets the entry delimiter of JobInfo. */
  private static String getEntryDelimiter(JobInfo job) {
    return job.params()
        .get(EntryDelimiterSpec.PARAM_ENTRY_DELIMITER, StrUtil.DEFAULT_ENTRY_DELIMITER);
  }

  /** Pulls the instrument output/property files from device to host machine. */
  private boolean pullInstrumentFiles(
      TestInfo testInfo,
      String deviceId,
      String filePathOnDevice,
      String filePathOnHost,
      boolean shouldCreateFolder)
      throws InterruptedException {
    try {
      if (!androidFileUtil.isFileOrDirExisted(deviceId, filePathOnDevice)) {
        testInfo
            .log()
            .atInfo()
            .alsoTo(logger)
            .log(
                "Skip pulling files from directory '%s' on device %s as directory doesn't exist",
                filePathOnDevice, deviceId);
        return false;
      }

      if (shouldCreateFolder) {
        localFileUtil.prepareDir(filePathOnHost);
      }

      String output = androidFileUtil.pull(deviceId, filePathOnDevice, filePathOnHost);
      if (!output.isEmpty()) {
        testInfo
            .log()
            .atInfo()
            .alsoTo(logger)
            .log("\nPulled test output files from device:\n%s", output);
      }
      return true;
    } catch (MobileHarnessException e) {
      testInfo
          .warnings()
          .addAndLog(
              new MobileHarnessException(
                  AndroidErrorId.ANDROID_INSTRUMENTATION_PULL_FILE_ERROR,
                  "Failed to pull instrument files from device: " + e.getMessage(),
                  e),
              logger);
    }
    return false;
  }

  private String getResourceFile(String resPath) throws MobileHarnessException {
    Optional<String> externalResFile = resUtil.getExternalResourceFile(resPath);
    if (externalResFile.isPresent()) {
      return externalResFile.get();
    }
    return resUtil.getResourceFile(this.getClass(), resPath);
  }

  /**
   * Converts a test class name to a valid coverage file name.
   *
   * <p>The dots and hashes are replaced with underscores. The extension is set to ".ec". For
   * example, "com.google.codelab.mobileharness.android.hellomobileharness#testMethod" will be
   * converted to "com_google_codelab_mobileharness_android_hellomobileharness_testMethod.ec".
   */
  @VisibleForTesting
  static String convertClassNameToCoverageFileName(@Nullable String str) {
    if (Strings.isNullOrEmpty(str)) {
      return "coverage.ec";
    }
    return str.replace('.', '_').replace('#', '_') + ".ec";
  }
}
