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

import static com.google.common.collect.ImmutableList.toImmutableList;

import com.google.common.annotations.VisibleForTesting;
import com.google.common.base.Splitter;
import com.google.common.base.Throwables;
import com.google.common.collect.ImmutableList;
import com.google.common.flogger.FluentLogger;
import com.google.devtools.mobileharness.api.model.error.AndroidErrorId;
import com.google.devtools.mobileharness.api.model.error.MobileHarnessException;
import com.google.devtools.mobileharness.api.model.proto.Diagnostic.Finding.Severity;
import com.google.devtools.mobileharness.api.model.proto.Test;
import com.google.devtools.mobileharness.platform.android.file.AndroidFileUtil;
import com.google.devtools.mobileharness.platform.android.sdktool.adb.AndroidAdbUtil;
import com.google.devtools.mobileharness.shared.util.file.local.LocalFileUtil;
import com.google.devtools.mobileharness.shared.util.path.PathUtil;
import com.google.devtools.mobileharness.shared.util.path.PathValidator;
import com.google.wireless.qa.mobileharness.shared.api.annotation.DecoratorAnnotation;
import com.google.wireless.qa.mobileharness.shared.api.decorator.base.LifecycleDecorator;
import com.google.wireless.qa.mobileharness.shared.api.decorator.base.LifecycleDecorator.SetupContext;
import com.google.wireless.qa.mobileharness.shared.api.decorator.base.LifecycleDecorator.SetupResult;
import com.google.wireless.qa.mobileharness.shared.api.decorator.base.LifecycleDecorator.TeardownContext;
import com.google.wireless.qa.mobileharness.shared.api.driver.Driver;
import com.google.wireless.qa.mobileharness.shared.api.spec.AndroidFilePullerSpec;
import com.google.wireless.qa.mobileharness.shared.model.job.JobInfo;
import com.google.wireless.qa.mobileharness.shared.model.job.TestInfo;
import com.google.wireless.qa.mobileharness.shared.model.job.in.spec.SpecConfigable;
import com.google.wireless.qa.mobileharness.shared.proto.spec.decorator.AndroidFilePullerDecoratorSpec;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Driver decorator for pulling generated files on device to PUBLIC_TMP directory of the test after
 * test finished. MobileHarness client will automatically retrieve these files and send them to
 * Sponge. If there are files existing under the given device directory before running test, by
 * default they will be cleaned up first.
 */
@DecoratorAnnotation(
    help = "For pulling generated files on device and send them back to client or " + "Sponge.")
public class AndroidFilePullerDecorator extends LifecycleDecorator
    implements AndroidFilePullerSpec, SpecConfigable<AndroidFilePullerDecoratorSpec> {

  private static final FluentLogger logger = FluentLogger.forEnclosingClass();

  /** Finding metadata key of the missing paths, joined by {@link #PATH_DELIMITER}. */
  private static final String FINDING_METADATA_KEY_PATHS = "paths";

  private static final Duration FILE_EXISTS_TIMEOUT = Duration.ofSeconds(30);

  private record PullTarget(String devicePath, Path hostPath) {}

  private final AndroidFileUtil androidFileUtil;
  private final LocalFileUtil localFileUtil;
  private final AndroidAdbUtil androidAdbUtil;

  private AndroidFilePullerDecoratorSpec spec;
  private ImmutableList<PullTarget> pullTargets;

  private boolean ignoreFilesNotExist = true;
  private boolean needTeardown = false;

  /**
   * Constructor. Do NOT modify the parameter list. This constructor is required by the lab server
   * framework.
   */
  public AndroidFilePullerDecorator(Driver decoratedDriver, TestInfo testInfo) {
    this(
        decoratedDriver,
        testInfo,
        new AndroidFileUtil(),
        new LocalFileUtil(),
        new AndroidAdbUtil());
  }

  /** Constructor for testing only. */
  @VisibleForTesting
  public AndroidFilePullerDecorator(
      Driver decoratedDriver,
      TestInfo testInfo,
      AndroidFileUtil androidFileUtil,
      LocalFileUtil localFileUtil,
      AndroidAdbUtil androidAdbUtil) {
    super(decoratedDriver, testInfo);
    this.androidFileUtil = androidFileUtil;
    this.localFileUtil = localFileUtil;
    this.androidAdbUtil = androidAdbUtil;
  }

  @Override
  protected SetupResult setUp(SetupContext context)
      throws MobileHarnessException, InterruptedException {
    TestInfo testInfo = context.testInfo();
    String deviceId = getDevice().getDeviceId();
    JobInfo jobInfo = testInfo.jobInfo();
    spec = jobInfo.combinedSpec(this, deviceId);

    if (!matchProperties(deviceId, spec.getPropertyMap(), testInfo)) {
      needTeardown = false;
      return SetupResult.continueDecorated();
    }

    // Rejects '..' path traversal before changing device files or running the decorated driver.
    Path genFileDir = toNormalizedPath(testInfo.getGenFileDir());
    pullTargets = resolvePullTargets(spec, genFileDir);
    needTeardown = true;

    // If the parameter is not set, or not equals to false, cleans up existing files under given
    // device path.
    boolean removeFilesBeforeTest = true;
    if (spec.hasRemoveFilesBeforeTest()) {
      removeFilesBeforeTest = spec.getRemoveFilesBeforeTest();
    }
    if (removeFilesBeforeTest) {
      for (PullTarget target : pullTargets) {
        String path = target.devicePath();
        try {
          androidFileUtil.removeFiles(deviceId, path);
          testInfo.log().atInfo().alsoTo(logger).log("Remove file/dir in device: %s", path);
        } catch (MobileHarnessException e) {
          testInfo
              .log()
              .atWarning()
              .alsoTo(logger)
              .withCause(e)
              .log("Failed to remove file/dir %s on device before test.", path);
          if (!spec.getIgnoreRemovingFilesError()) {
            throw e;
          }
        }
      }
    }
    if (spec.hasSkipPullingNonExistFiles()) {
      ignoreFilesNotExist = spec.getSkipPullingNonExistFiles();
    }
    return SetupResult.continueDecorated();
  }

  @Override
  protected void tearDown(TeardownContext context)
      throws MobileHarnessException, InterruptedException {
    TestInfo testInfo = context.testInfo();
    if (!needTeardown) {
      return;
    }
    String deviceId = getDevice().getDeviceId();
    // Pulls the device files to PUBLIC_TMP dir of the test. MobileHarness client will get and
    // send them to Sponge automatically.
    List<String> missingPaths = new ArrayList<>();
    for (int i = 0; i < pullTargets.size(); i++) {
      PullTarget target = pullTargets.get(i);
      String path = target.devicePath();
      String targetPath = target.hostPath().toString();
      boolean isPathExist = false;

      // First check if file existed on device.
      try {
        isPathExist = androidFileUtil.isFileOrDirExisted(deviceId, path, FILE_EXISTS_TIMEOUT);
      } catch (MobileHarnessException e) {
        if (hasAdbTimeout(e)) {
          testInfo
              .log()
              .atWarning()
              .alsoTo(logger)
              .withCause(e)
              .log(
                  "Timed out checking if file %s existed after %s; skipping current and %d"
                      + " remaining path(s).",
                  path, FILE_EXISTS_TIMEOUT, pullTargets.size() - i - 1);
          for (PullTarget remaining : pullTargets.subList(i, pullTargets.size())) {
            missingPaths.add(remaining.devicePath());
          }
          break;
        }
        testInfo.log().atInfo().alsoTo(logger).withCause(e).log("Failed to check if file existed");
      }
      if (!isPathExist) {
        missingPaths.add(path);
        continue;
      }

      // Now pull existing files from device.
      try {
        localFileUtil.prepareParentDir(targetPath);
        String info = androidFileUtil.pull(deviceId, path, targetPath);
        testInfo.log().atInfo().alsoTo(logger).log("%s", info);
      } catch (MobileHarnessException e) {
        MobileHarnessException exception =
            new MobileHarnessException(
                AndroidErrorId.ANDROID_FILE_PULLER_DECORATOR_PULL_FILE_ERROR,
                "Failed to pull file/dir from device directory [" + path + "]",
                e);
        boolean ignorePullingError = spec.getIgnorePullingExistFilesError();
        // Log the error message when failed to pull files.
        testInfo
            .findings()
            .addAndLog(ignorePullingError ? Severity.WARNING : Severity.SEVERE, exception, logger);
        if (!ignorePullingError) {
          testInfo.resultWithCause().setNonPassing(Test.TestResult.FAIL, exception);
          break;
        }
      }
    }
    // Reports all the missing paths.
    if (!missingPaths.isEmpty()) {
      MobileHarnessException exception =
          new MobileHarnessException(
              AndroidErrorId.ANDROID_PULL_OUTPUT_FILE_NOT_FOUND,
              "Skipped pulling files/dirs that do not exist on the device.");
      exception.addMetadata(FINDING_METADATA_KEY_PATHS, String.join(PATH_DELIMITER, missingPaths));
      testInfo
          .log()
          .atWarning()
          .alsoTo(logger)
          .log("%s. Non-existent paths: %s", exception.getMessage(), missingPaths);
      if (ignoreFilesNotExist) {
        testInfo.findings().add(Severity.WARNING, exception);
      } else {
        testInfo.resultWithCause().setNonPassing(Test.TestResult.FAIL, exception);
      }
    }
  }

  private static boolean hasAdbTimeout(Throwable throwable) {
    for (Throwable cause : Throwables.getCausalChain(throwable)) {
      if (cause instanceof MobileHarnessException mhException
          && mhException
              .getErrorId()
              .equals(AndroidErrorId.ANDROID_ADB_SYNC_CMD_EXECUTION_TIMEOUT)) {
        return true;
      }
    }
    return false;
  }

  /** Returns the device/host pull targets, rejecting {@code ..} segments in all path parameters. */
  private static ImmutableList<PullTarget> resolvePullTargets(
      AndroidFilePullerDecoratorSpec spec, Path genFileDir) throws MobileHarnessException {
    ImmutableList<String> devicePaths =
        Splitter.on(PATH_DELIMITER)
            .splitToStream(spec.getFilePathOnDevice())
            .map(String::trim)
            .collect(toImmutableList());
    ImmutableList<String> pulledFilePaths =
        spec.hasPulledFilePaths()
            ? Splitter.on(PATH_DELIMITER)
                .trimResults()
                .splitToStream(spec.getPulledFilePaths())
                .collect(toImmutableList())
            : ImmutableList.of();
    rejectParentDirSegment(spec.getPulledFileDir(), "pulled_file_dir");
    for (String pulledPath : pulledFilePaths) {
      rejectParentDirSegment(pulledPath, "pulled_file_paths");
    }
    ImmutableList.Builder<PullTarget> targets = ImmutableList.builder();
    for (int i = 0; i < devicePaths.size(); i++) {
      String devicePath = devicePaths.get(i);
      rejectParentDirSegment(devicePath, "file_path_on_device");
      String relativeDir;
      if (pulledFilePaths.isEmpty()) {
        relativeDir = spec.getPulledFileDir();
      } else {
        relativeDir = i < pulledFilePaths.size() ? pulledFilePaths.get(i) : "";
      }
      String rawTarget =
          spec.getPreserveAbsolutePath()
              ? PathUtil.join(genFileDir.toString(), relativeDir, devicePath)
              : PathUtil.join(genFileDir.toString(), relativeDir);
      Path hostPath = toNormalizedPath(rawTarget);
      // Defense-in-depth backstop in case a normalized target still escapes genFileDir.
      if (!hostPath.startsWith(genFileDir)) {
        throw new MobileHarnessException(
            AndroidErrorId.ANDROID_FILE_PULLER_DECORATOR_INVALID_PATH,
            String.format(
                "Target path [%s] escapes allowed base directory [%s].", hostPath, genFileDir));
      }
      targets.add(new PullTarget(devicePath, hostPath));
    }
    return targets.build();
  }

  private static void rejectParentDirSegment(String path, String parameterName)
      throws MobileHarnessException {
    if (PathValidator.hasParentDirSegment(path)) {
      throw new MobileHarnessException(
          AndroidErrorId.ANDROID_FILE_PULLER_DECORATOR_INVALID_PATH,
          PathValidator.parentDirSegmentErrorMessage(path, parameterName));
    }
  }

  private static Path toNormalizedPath(String path) throws MobileHarnessException {
    try {
      return Path.of(path).toAbsolutePath().normalize();
    } catch (InvalidPathException e) {
      throw new MobileHarnessException(
          AndroidErrorId.ANDROID_FILE_PULLER_DECORATOR_INVALID_PATH,
          String.format("Invalid path [%s].", path),
          e);
    }
  }

  /**
   * Checks if the device properties match the expected values specified in the property map.
   *
   * <p>This method fetches properties from the device one by one for each entry in the map. If any
   * property does not match, it returns false. If an exception occurs while fetching properties, it
   * logs a warning, adds a warning to the test info, and returns false.
   *
   * @param deviceId the ID of the device to check
   * @param propertyMap a map of property keys to expected values
   * @param testInfo the test info for logging and reporting warnings
   * @return {@code true} if all properties match or if the map is empty; {@code false} otherwise
   * @throws InterruptedException if the thread is interrupted during ADB calls
   */
  private boolean matchProperties(
      String deviceId, Map<String, String> propertyMap, TestInfo testInfo)
      throws InterruptedException {
    if (propertyMap.isEmpty()) {
      return true;
    }
    for (Map.Entry<String, String> entry : propertyMap.entrySet()) {
      String key = entry.getKey();
      String expectedValue = entry.getValue();
      try {
        String actualValue = androidAdbUtil.getProperty(deviceId, ImmutableList.of(key));
        if (!expectedValue.equals(actualValue)) {
          testInfo
              .log()
              .atInfo()
              .alsoTo(logger)
              .log(
                  "Property match failed for %s: expected %s, but got %s. Skipping file pull.",
                  key, expectedValue, actualValue);
          return false;
        }
      } catch (MobileHarnessException e) {
        testInfo
            .log()
            .atWarning()
            .alsoTo(logger)
            .withCause(e)
            .log("Failed to get property %s from device. Skipping file pull.", key);
        testInfo
            .findings()
            .addAndLog(
                Severity.WARNING,
                new MobileHarnessException(
                    AndroidErrorId.ANDROID_ADB_UTIL_GET_DEVICE_PROPERTY_ERROR,
                    "Failed to check property " + key,
                    e),
                logger);
        return false;
      }
    }
    return true;
  }
}
