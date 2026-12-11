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

import static com.google.common.base.Preconditions.checkArgument;
import static com.google.common.base.Strings.isNullOrEmpty;
import static com.google.common.base.Strings.nullToEmpty;
import static java.nio.charset.StandardCharsets.UTF_8;
import static java.util.stream.Collectors.toCollection;

import com.google.auto.value.AutoValue;
import com.google.common.annotations.VisibleForTesting;
import com.google.common.base.Ascii;
import com.google.common.base.Splitter;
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
import com.google.devtools.mobileharness.api.testrunner.step.android.InitializationArgs;
import com.google.devtools.mobileharness.platform.android.file.AndroidFileUtil;
import com.google.devtools.mobileharness.platform.android.lightning.apkinstaller.ApkInstaller;
import com.google.devtools.mobileharness.platform.android.sdktool.adb.AndroidAdbUtil;
import com.google.devtools.mobileharness.platform.android.sdktool.adb.AndroidProperty;
import com.google.devtools.mobileharness.platform.android.sdktool.adb.RebootMode;
import com.google.devtools.mobileharness.platform.android.systemsetting.AndroidSystemSettingUtil;
import com.google.devtools.mobileharness.platform.android.systemsetting.PostSetDmVerityDeviceOp;
import com.google.devtools.mobileharness.platform.android.systemstate.AndroidSystemStateUtil;
import com.google.devtools.mobileharness.shared.util.command.Command;
import com.google.devtools.mobileharness.shared.util.command.CommandException;
import com.google.devtools.mobileharness.shared.util.command.CommandExecutor;
import com.google.devtools.mobileharness.shared.util.command.CommandFailureException;
import com.google.devtools.mobileharness.shared.util.command.CommandResult;
import com.google.devtools.mobileharness.shared.util.command.CommandTimeoutException;
import com.google.devtools.mobileharness.shared.util.command.LineCallback;
import com.google.devtools.mobileharness.shared.util.file.local.LocalFileUtil;
import com.google.devtools.mobileharness.shared.util.quota.QuotaManager;
import com.google.devtools.mobileharness.shared.util.quota.QuotaManager.Lease;
import com.google.devtools.mobileharness.shared.util.quota.proto.Quota.QuotaKey;
import com.google.devtools.mobileharness.shared.util.time.Sleeper;
import com.google.errorprone.annotations.CanIgnoreReturnValue;
import com.google.wireless.qa.mobileharness.shared.api.annotation.DecoratorAnnotation;
import com.google.wireless.qa.mobileharness.shared.api.annotation.StepAnnotation;
import com.google.wireless.qa.mobileharness.shared.api.decorator.base.LifecycleDecorator;
import com.google.wireless.qa.mobileharness.shared.api.decorator.base.LifecycleDecorator.SetupContext;
import com.google.wireless.qa.mobileharness.shared.api.decorator.base.LifecycleDecorator.SetupResult;
import com.google.wireless.qa.mobileharness.shared.api.decorator.base.LifecycleDecorator.TeardownContext;
import com.google.wireless.qa.mobileharness.shared.api.device.Device;
import com.google.wireless.qa.mobileharness.shared.api.driver.Driver;
import com.google.wireless.qa.mobileharness.shared.model.job.TestInfo;
import com.google.wireless.qa.mobileharness.shared.model.job.in.spec.SpecConfigable;
import com.google.wireless.qa.mobileharness.shared.proto.spec.decorator.AndroidFlashGkiDecoratorSpec;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;
import javax.annotation.Nullable;
import javax.inject.Inject;

/** Flashes the GKI images after the base platform flash. */
@DecoratorAnnotation(help = "Flashes the GKI images after the base platform flash.")
public class AndroidFlashGkiDecorator extends LifecycleDecorator
    implements SpecConfigable<AndroidFlashGkiDecoratorSpec> {
  @AutoValue
  abstract static class FlashImages {
    abstract Optional<File> vendorBootImage();

    abstract Optional<File> vendorKernelBootImage();

    abstract Optional<File> dtbImage();

    abstract Optional<File> initramfsImage();

    abstract Optional<File> dtboImage();

    abstract File gkiBootImage();

    abstract Optional<File> vendorDlkmImage();

    abstract Optional<File> systemDlkmImage();

    abstract Optional<File> vbmetaImage();

    static Builder builder() {
      return new AutoValue_AndroidFlashGkiDecorator_FlashImages.Builder();
    }

    abstract Builder toBuilder();

    @AutoValue.Builder
    abstract static class Builder {
      abstract Builder setVendorBootImage(File value);

      abstract Builder setVendorKernelBootImage(File value);

      abstract Builder setDtbImage(File value);

      abstract Builder setInitramfsImage(File value);

      abstract Builder setDtboImage(File value);

      abstract Builder setGkiBootImage(File value);

      abstract Builder setVendorDlkmImage(File value);

      abstract Builder setSystemDlkmImage(File value);

      abstract Builder setVbmetaImage(File value);

      abstract FlashImages build();
    }
  }

  private static final class PathContainmentException extends MobileHarnessException {
    private PathContainmentException(String message) {
      super(AndroidErrorId.ANDROID_FLASH_GKI_DECORATOR_FILE_NOT_FOUND, message);
    }

    private PathContainmentException(String message, Throwable cause) {
      super(AndroidErrorId.ANDROID_FLASH_GKI_DECORATOR_FILE_NOT_FOUND, message, cause);
    }
  }

  /** Holds AVB footer metadata parsed from misc_info.txt or avbtool info_image output. */
  @VisibleForTesting
  static final class AvbImageInfo {
    String footerSubCmd = "add_hash_footer";
    @Nullable String partitionSize;
    final List<String> footerArgs = new ArrayList<>();
    @Nullable String algorithm;
    @Nullable String keyPath;
  }

  /** Holds per-setUp AVB signing inputs and lazily cached algorithm/misc_info metadata. */
  @VisibleForTesting
  static final class AvbContext {
    @Nullable final File otaToolsZip;
    @Nullable final File imageKeyFile;
    @Nullable File avbtool;
    @Nullable final File miscInfoFile;
    @Nullable final File deviceImage;
    @Nullable File vbmetaImage;
    @Nullable final String bootImgKeyPath;
    @Nullable String bootImgAlgorithm;
    @Nullable final String vbmetaImgKeyPath;
    @Nullable String vbmetaImgAlgorithm;
    @Nullable ImmutableMap<String, String> miscInfoProperties;

    private AvbContext(Builder builder) {
      this.otaToolsZip = builder.otaToolsZip;
      this.imageKeyFile = builder.imageKeyFile;
      this.avbtool = builder.avbtool;
      this.miscInfoFile = builder.miscInfoFile;
      this.deviceImage = builder.deviceImage;
      this.vbmetaImage = builder.vbmetaImage;
      this.bootImgKeyPath = builder.bootImgKeyPath;
      this.bootImgAlgorithm = builder.bootImgAlgorithm;
      this.vbmetaImgKeyPath = builder.vbmetaImgKeyPath;
      this.vbmetaImgAlgorithm = builder.vbmetaImgAlgorithm;
    }

    static Builder builder() {
      return new Builder();
    }

    static final class Builder {
      @Nullable private File otaToolsZip;
      @Nullable private File imageKeyFile;
      @Nullable private File avbtool;
      @Nullable private File miscInfoFile;
      @Nullable private File deviceImage;
      @Nullable private File vbmetaImage;
      @Nullable private String bootImgKeyPath;
      @Nullable private String bootImgAlgorithm;
      @Nullable private String vbmetaImgKeyPath;
      @Nullable private String vbmetaImgAlgorithm;

      @CanIgnoreReturnValue
      Builder setOtaToolsZip(@Nullable File otaToolsZip) {
        this.otaToolsZip = otaToolsZip;
        return this;
      }

      @CanIgnoreReturnValue
      Builder setImageKeyFile(@Nullable File imageKeyFile) {
        this.imageKeyFile = imageKeyFile;
        return this;
      }

      @CanIgnoreReturnValue
      Builder setAvbtool(@Nullable File avbtool) {
        this.avbtool = avbtool;
        return this;
      }

      @CanIgnoreReturnValue
      Builder setMiscInfoFile(@Nullable File miscInfoFile) {
        this.miscInfoFile = miscInfoFile;
        return this;
      }

      @CanIgnoreReturnValue
      Builder setDeviceImage(@Nullable File deviceImage) {
        this.deviceImage = deviceImage;
        return this;
      }

      @CanIgnoreReturnValue
      Builder setVbmetaImage(@Nullable File vbmetaImage) {
        this.vbmetaImage = vbmetaImage;
        return this;
      }

      @CanIgnoreReturnValue
      Builder setBootImgKeyPath(@Nullable String bootImgKeyPath) {
        this.bootImgKeyPath = bootImgKeyPath;
        return this;
      }

      @CanIgnoreReturnValue
      Builder setBootImgAlgorithm(@Nullable String bootImgAlgorithm) {
        this.bootImgAlgorithm = bootImgAlgorithm;
        return this;
      }

      @CanIgnoreReturnValue
      Builder setVbmetaImgKeyPath(@Nullable String vbmetaImgKeyPath) {
        this.vbmetaImgKeyPath = vbmetaImgKeyPath;
        return this;
      }

      @CanIgnoreReturnValue
      Builder setVbmetaImgAlgorithm(@Nullable String vbmetaImgAlgorithm) {
        this.vbmetaImgAlgorithm = vbmetaImgAlgorithm;
        return this;
      }

      AvbContext build() {
        return new AvbContext(this);
      }
    }
  }

  private static final FluentLogger logger = FluentLogger.forEnclosingClass();

  private static final String AVBTOOL = "bin/avbtool";
  private static final String AVB_OPENSSL = "bin/avb_openssl";
  private static final String MKBOOTIMG = "bin/mkbootimg";
  private static final String MISC_INFO_TXT = "misc_info.txt";
  private static final String RSA2048_KEY_PATH = "external/avb/test/data/testkey_rsa2048.pem";
  private static final String RSA4096_KEY_PATH = "external/avb/test/data/testkey_rsa4096.pem";
  private static final String RSA8192_KEY_PATH = "external/avb/test/data/testkey_rsa8192.pem";
  private static final String MLDSA65_KEY_PATH = "external/avb/test/data/testkey_mldsa65.pem";
  private static final String MLDSA87_KEY_PATH = "external/avb/test/data/testkey_mldsa87.pem";
  private static final String DEFAULT_VBMETA_ALGORITHM = "SHA256_RSA4096";
  private static final String TEMP_VBMETA_DUMP_DIR = "/data/local/tmp/";
  private static final String TEMP_VBMETA_DUMP_TEMPLATE = "/data/local/tmp/vbmeta_adb_dump.XXXXXX";
  private static final Pattern TEMP_VBMETA_DUMP_PATH_PATTERN =
      Pattern.compile("^/data/local/tmp/vbmeta_adb_dump\\.[a-zA-Z0-9_-]+$");
  private static final String NO_MATCHING_DESCRIPTOR_STDERR =
      "Given image does not contain a hash or hashtree descriptor matching the given partition"
          + " image";
  // Wait time for device state to stabilize in millisecond
  private static final Duration STATE_STABILIZATION_WAIT_TIME = Duration.ofSeconds(10);
  private static final Pattern STRING_PATTERN = Pattern.compile("\\s+");
  private static final Pattern LINE_SEPARATOR_PATTERN = Pattern.compile("\\r?\\n");
  private static final Pattern SLOT_SUFFIX_PATTERN = Pattern.compile("^[a-zA-Z0-9]+$");
  private static final Pattern ADDRESS_PATTERN = Pattern.compile("^fastboot://localhost:(\\d+)$");
  private static final Pattern KERNEL_VERSION_PATTERN =
      Pattern.compile("(\\d+\\.\\d+)\\.(\\d+)(?:-rc\\d+)?-(android\\d+|mainline)-.*-ab(\\w+)");

  private final CommandExecutor commandExecutor;
  private final LocalFileUtil localFileUtil;
  private final AndroidFileUtil androidFileUtil;
  private final AndroidSystemStateUtil androidSystemStateUtil;
  private final AndroidSystemSettingUtil androidSystemSettingUtil;
  private final Fastboot fastboot;
  private final Sleeper sleeper;
  private final AndroidAdbUtil androidAdbUtil;
  private final Adb adb;
  private final ApkInstaller apkInstaller;
  private final QuotaManager quotaManager;
  private final DeviceCache deviceCache;
  private final Set<Path> extractedZipDirs = new HashSet<>();

  private ArrayList<String> flashOptions = new ArrayList<>();

  @StepAnnotation DeviceInitializationStep deviceInitializationStep;

  @Inject
  AndroidFlashGkiDecorator(
      Driver decoratedDriver,
      TestInfo testInfo,
      CommandExecutor commandExecutor,
      LocalFileUtil localFileUtil,
      AndroidFileUtil androidFileUtil,
      AndroidSystemStateUtil androidSystemStateUtil,
      AndroidSystemSettingUtil androidSystemSettingUtil,
      Fastboot fastboot,
      Sleeper sleeper,
      AndroidAdbUtil androidAdbUtil,
      Adb adb,
      ApkInstaller apkInstaller,
      DeviceInitializationStep deviceInitializationStep) {
    this(
        decoratedDriver,
        testInfo,
        commandExecutor,
        localFileUtil,
        androidFileUtil,
        androidSystemStateUtil,
        androidSystemSettingUtil,
        fastboot,
        sleeper,
        androidAdbUtil,
        adb,
        apkInstaller,
        QuotaManager.getInstance(),
        DeviceCache.getInstance(),
        deviceInitializationStep);
  }

  @VisibleForTesting
  AndroidFlashGkiDecorator(
      Driver decoratedDriver,
      TestInfo testInfo,
      CommandExecutor commandExecutor,
      LocalFileUtil localFileUtil,
      AndroidFileUtil androidFileUtil,
      AndroidSystemStateUtil androidSystemStateUtil,
      AndroidSystemSettingUtil androidSystemSettingUtil,
      Fastboot fastboot,
      Sleeper sleeper,
      AndroidAdbUtil androidAdbUtil,
      Adb adb,
      ApkInstaller apkInstaller,
      QuotaManager quotaManager,
      DeviceCache deviceCache,
      DeviceInitializationStep deviceInitializationStep) {
    super(decoratedDriver, testInfo);
    this.commandExecutor = commandExecutor;
    this.localFileUtil = localFileUtil;
    this.androidFileUtil = androidFileUtil;
    this.androidSystemStateUtil = androidSystemStateUtil;
    this.androidSystemSettingUtil = androidSystemSettingUtil;
    this.fastboot = fastboot;
    this.sleeper = sleeper;
    this.androidAdbUtil = androidAdbUtil;
    this.adb = adb;
    this.apkInstaller = apkInstaller;
    this.quotaManager = quotaManager;
    this.deviceCache = deviceCache;
    this.deviceInitializationStep = deviceInitializationStep;
  }

  @Override
  protected SetupResult setUp(SetupContext context)
      throws MobileHarnessException, InterruptedException {
    extractedZipDirs.clear();
    TestInfo testInfo = context.testInfo();
    Device device = getDevice();
    String deviceId = device.getDeviceId();
    AndroidFlashGkiDecoratorSpec spec = testInfo.jobInfo().combinedSpec(this, deviceId);
    validateLegacySpecFields(spec);

    flashOptions =
        spec.getFastbootFlashOptionsList().stream()
            .map(String::trim)
            .collect(toCollection(ArrayList::new));
    AvbContext avbContext = createAvbContext(spec);
    FlashImages flashImages = prepareFlashImages(testInfo, spec, deviceId, avbContext);
    validateKernelVersion(testInfo, spec, deviceId, flashImages);
    if (spec.getUpdateHashFooters()) {
      flashImages = addHashFooters(testInfo, avbContext, flashImages);
    }
    if (spec.getUpdateVbmetaImage()) {
      if (avbContext.otaToolsZip == null || avbContext.imageKeyFile == null) {
        testInfo
            .log()
            .atWarning()
            .alsoTo(logger)
            .log("otatools_zip or image_key_file is not provided. Can not update vbmeta image.");
      } else {
        updateVbmetaDescriptors(testInfo, avbContext, flashImages);
      }
    }
    flashGki(testInfo, spec, flashImages);
    return SetupResult.continueDecorated();
  }

  @SuppressWarnings("deprecation") // Validates deprecated legacy spec fields until callers migrate.
  private static void validateLegacySpecFields(AndroidFlashGkiDecoratorSpec spec)
      throws MobileHarnessException {
    if (spec.getAddHashFooter()
        && (!spec.getUpdateHashFooters()
            || (spec.getMiscInfoTxt().isEmpty() && spec.getDeviceImage().isEmpty()))) {
      throw new MobileHarnessException(
          AndroidErrorId.ANDROID_FLASH_GKI_DECORATOR_INVALID_SPEC_ERROR,
          "Legacy spec field add_hash_footer is deprecated and requires update_hash_footers=true"
              + " with either misc_info_txt or device_image.");
    }
    if (!spec.getSecurityPatchLevel().isEmpty()) {
      throw new MobileHarnessException(
          AndroidErrorId.ANDROID_FLASH_GKI_DECORATOR_INVALID_SPEC_ERROR,
          "Legacy spec field security_patch_level is deprecated and no longer supported.");
    }
  }

  @Override
  protected void tearDown(TeardownContext context)
      throws MobileHarnessException, InterruptedException {
    TestInfo testInfo = context.testInfo();
    Device device = getDevice();
    String deviceId = device.getDeviceId();
    invalidateCacheDevice(deviceId);
    testInfo
        .log()
        .atInfo()
        .alsoTo(logger)
        .log("Finished AndroidFlashGkiDecorator on device %s", deviceId);
  }

  @VisibleForTesting
  FlashImages prepareFlashImages(
      TestInfo testInfo, AndroidFlashGkiDecoratorSpec spec, String deviceId, AvbContext avbContext)
      throws MobileHarnessException, InterruptedException {
    FlashImages.Builder flashImagesBuilder =
        FlashImages.builder().setGkiBootImage(getOrBuildGkiBootImg(testInfo, spec));

    if (!spec.getVendorBootImage().isEmpty()) {
      flashImagesBuilder.setVendorBootImage(new File(spec.getVendorBootImage()));
    }
    if (!spec.getVendorKernelBootImage().isEmpty()) {
      flashImagesBuilder.setVendorKernelBootImage(new File(spec.getVendorKernelBootImage()));
    }
    if (!spec.getDtbImage().isEmpty()) {
      flashImagesBuilder.setDtbImage(new File(spec.getDtbImage()));
    }
    if (!spec.getInitramfsImage().isEmpty()) {
      flashImagesBuilder.setInitramfsImage(new File(spec.getInitramfsImage()));
    }
    if (!spec.getDtboImage().isEmpty()) {
      flashImagesBuilder.setDtboImage(new File(spec.getDtboImage()));
    }
    if (!spec.getVendorDlkmImage().isEmpty()) {
      flashImagesBuilder.setVendorDlkmImage(new File(spec.getVendorDlkmImage()));
    }
    if (!spec.getSystemDlkmImage().isEmpty()) {
      flashImagesBuilder.setSystemDlkmImage(new File(spec.getSystemDlkmImage()));
    }
    if (spec.getUpdateVbmetaImage()) {
      File vbmetaImage = null;
      if (!spec.getVbmetaImage().isEmpty()) {
        File sourceVbmetaFile = new File(spec.getVbmetaImage());
        if (sourceVbmetaFile.getName().toLowerCase(Locale.ROOT).endsWith(".zip")
            || localFileUtil.isDirExist(sourceVbmetaFile.getPath())) {
          sourceVbmetaFile = getRequestedFile(testInfo, "vbmeta.img", sourceVbmetaFile);
        }
        Path sourceVbmetaPath = sourceVbmetaFile.toPath();
        if (Files.isSymbolicLink(sourceVbmetaPath)) {
          try {
            sourceVbmetaPath = sourceVbmetaPath.toRealPath();
          } catch (IOException e) {
            throw new MobileHarnessException(
                AndroidErrorId.ANDROID_FLASH_GKI_DECORATOR_FILE_NOT_FOUND,
                String.format("Failed to resolve symlinked vbmeta image %s.", sourceVbmetaPath),
                e);
          }
        }
        if (!localFileUtil.isFileExist(sourceVbmetaPath)) {
          throw new MobileHarnessException(
              AndroidErrorId.ANDROID_FLASH_GKI_DECORATOR_FILE_NOT_FOUND,
              String.format("Provided vbmeta image does not exist: %s", sourceVbmetaPath));
        }
        Path copiedVbmetaPath =
            localFileUtil.createTempFile(Path.of(testInfo.getTmpFileDir()), "vbmeta", ".img");
        localFileUtil.copyFileOrDir(sourceVbmetaPath, copiedVbmetaPath);
        vbmetaImage = copiedVbmetaPath.toFile();
        vbmetaImage.setWritable(/* writable= */ true, /* ownerOnly= */ true);
      } else if (avbContext.otaToolsZip != null && avbContext.imageKeyFile != null) {
        vbmetaImage =
            localFileUtil
                .createTempFile(Path.of(testInfo.getTmpFileDir()), "vbmeta", ".img")
                .toFile();
        pullVbmetaFromAdb(testInfo, deviceId, vbmetaImage);
      } else {
        testInfo
            .log()
            .atWarning()
            .alsoTo(logger)
            .log("otatools_zip or image_key_file is not provided; skipping ADB vbmeta pull.");
      }
      if (vbmetaImage != null) {
        flashImagesBuilder.setVbmetaImage(vbmetaImage);
        avbContext.vbmetaImage = vbmetaImage;
      }
    }

    return flashImagesBuilder.build();
  }

  private File getOrBuildGkiBootImg(TestInfo testInfo, AndroidFlashGkiDecoratorSpec spec)
      throws MobileHarnessException, InterruptedException {
    String gkiBootImagePath = spec.getGkiBootImage();
    String bootImageFileName = spec.getBootImageFile();
    File gkiBootImage = null;
    if (!gkiBootImagePath.isEmpty() && !bootImageFileName.isEmpty()) {
      gkiBootImage =
          getRequestedFile(testInfo, bootImageFileName, Path.of(gkiBootImagePath).toFile());
      return gkiBootImage;
    }

    String kernelImagePath = spec.getKernelImage();
    if (kernelImagePath.isEmpty()) {
      throw new MobileHarnessException(
          AndroidErrorId.ANDROID_FLASH_GKI_DECORATOR_FILE_NOT_FOUND,
          "kernel_image is not provided. Can not generate GKI boot.img.");
    }

    String ramdiskImagePath = spec.getRamdiskImage();
    if (ramdiskImagePath.isEmpty()) {
      throw new MobileHarnessException(
          AndroidErrorId.ANDROID_FLASH_GKI_DECORATOR_FILE_NOT_FOUND,
          "ramdisk_image is not provided. Can not generate GKI boot.img.");
    }

    String otatoolsZipPath = spec.getOtatoolsZip();
    if (otatoolsZipPath.isEmpty()) {
      throw new MobileHarnessException(
          AndroidErrorId.ANDROID_FLASH_GKI_DECORATOR_FILE_NOT_FOUND,
          "otatools_zip is not provided. Can not generate GKI boot.img.");
    }

    File mkbootimg = getRequestedFile(testInfo, MKBOOTIMG, Path.of(otatoolsZipPath).toFile());
    File tmpDir = new File(testInfo.getTmpFileDir());
    mkbootimg.setExecutable(true, false);
    gkiBootImage =
        new File(localFileUtil.createTempFile(tmpDir.toPath(), "boot", ".img").toString());
    CommandResult unusedResult =
        executeHostCommand(
            testInfo,
            mkbootimg.getPath(),
            "--kernel",
            kernelImagePath,
            "--header_version",
            String.valueOf(spec.getBootHeaderVersion()),
            "--base",
            "0x00000000",
            "--pagesize",
            "4096",
            "--ramdisk",
            ramdiskImagePath,
            "-o",
            gkiBootImage.getPath());
    long gkiBootImageSize = localFileUtil.getFileSize(gkiBootImage.toPath());
    testInfo.log().atInfo().alsoTo(logger).log("The GKI boot.img is of size %d", gkiBootImageSize);

    if (gkiBootImageSize == 0) {
      throw new MobileHarnessException(
          AndroidErrorId.ANDROID_FLASH_GKI_DECORATOR_GENERATE_GKI_BOOT_IMG_ERROR,
          "The mkbootimg tool didn't generate a valid boot.img.");
    }
    return gkiBootImage;
  }

  @VisibleForTesting
  AvbContext createAvbContext(AndroidFlashGkiDecoratorSpec spec) {
    File otaToolsZip =
        spec.getOtatoolsZip().isEmpty() ? null : Path.of(spec.getOtatoolsZip()).toFile();
    File imageKeyFile =
        spec.getImageKeyFile().isEmpty() ? otaToolsZip : Path.of(spec.getImageKeyFile()).toFile();
    File miscInfoFile =
        spec.getMiscInfoTxt().isEmpty() ? null : Path.of(spec.getMiscInfoTxt()).toFile();
    File deviceImage =
        spec.getDeviceImage().isEmpty() ? null : Path.of(spec.getDeviceImage()).toFile();
    // Guard proto2 default values so unset overrides do not mask misc_info.txt or device_image.
    String bootImgKeyPath =
        spec.hasBootImageKeyPath() && !spec.getBootImageKeyPath().isEmpty()
            ? spec.getBootImageKeyPath()
            : null;
    String bootImgAlgorithm =
        spec.hasBootImageAlgorithm() && !spec.getBootImageAlgorithm().isEmpty()
            ? spec.getBootImageAlgorithm()
            : null;
    String vbmetaImgKeyPath =
        spec.hasVbmetaImageKeyPath() && !spec.getVbmetaImageKeyPath().isEmpty()
            ? spec.getVbmetaImageKeyPath()
            : null;
    String vbmetaImgAlgorithm =
        spec.hasVbmetaImageAlgorithm() && !spec.getVbmetaImageAlgorithm().isEmpty()
            ? spec.getVbmetaImageAlgorithm()
            : null;
    return AvbContext.builder()
        .setOtaToolsZip(otaToolsZip)
        .setImageKeyFile(imageKeyFile)
        .setMiscInfoFile(miscInfoFile)
        .setDeviceImage(deviceImage)
        .setBootImgKeyPath(bootImgKeyPath)
        .setBootImgAlgorithm(bootImgAlgorithm)
        .setVbmetaImgKeyPath(vbmetaImgKeyPath)
        .setVbmetaImgAlgorithm(vbmetaImgAlgorithm)
        .build();
  }

  @VisibleForTesting
  FlashImages addHashFooters(TestInfo testInfo, AvbContext avbContext, FlashImages flashImages)
      throws MobileHarnessException, InterruptedException {
    testInfo.log().atInfo().alsoTo(logger).log("Adding hash footer to images");
    if (avbContext.miscInfoFile == null && avbContext.deviceImage == null) {
      testInfo
          .log()
          .atWarning()
          .alsoTo(logger)
          .log(
              "Will not add hash footer since neither %s nor device image is found", MISC_INFO_TXT);
      return flashImages;
    }
    if (avbContext.otaToolsZip == null) {
      testInfo
          .log()
          .atWarning()
          .alsoTo(logger)
          .log("otatools_zip is not provided. Can not add hash footer to GKI images.");
      return flashImages;
    }
    File unusedAvbtool = ensureAvbtool(testInfo, avbContext);

    FlashImages.Builder updatedImages = flashImages.toBuilder();
    updatedImages.setGkiBootImage(
        addAvbFooterToImage(
            testInfo,
            avbContext,
            "boot",
            flashImages.gkiBootImage(),
            /* fallbackPartitionSize= */ 0L));

    if (flashImages.vendorBootImage().isPresent()) {
      updatedImages.setVendorBootImage(
          addAvbFooterToImage(
              testInfo,
              avbContext,
              "vendor_boot",
              flashImages.vendorBootImage().get(),
              /* fallbackPartitionSize= */ 0L));
    }

    if (flashImages.vendorKernelBootImage().isPresent()) {
      updatedImages.setVendorKernelBootImage(
          addAvbFooterToImage(
              testInfo,
              avbContext,
              "vendor_kernel_boot",
              flashImages.vendorKernelBootImage().get(),
              /* fallbackPartitionSize= */ 0L));
    }

    if (flashImages.dtboImage().isPresent()) {
      updatedImages.setDtboImage(
          addAvbFooterToImage(
              testInfo,
              avbContext,
              "dtbo",
              flashImages.dtboImage().get(),
              /* fallbackPartitionSize= */ 0L));
    }

    if (flashImages.systemDlkmImage().isPresent()) {
      updatedImages.setSystemDlkmImage(
          addAvbFooterToImage(
              testInfo,
              avbContext,
              "system_dlkm",
              flashImages.systemDlkmImage().get(),
              /* fallbackPartitionSize= */ 0L));
    }

    if (flashImages.vendorDlkmImage().isPresent()) {
      updatedImages.setVendorDlkmImage(
          addAvbFooterToImage(
              testInfo,
              avbContext,
              "vendor_dlkm",
              flashImages.vendorDlkmImage().get(),
              /* fallbackPartitionSize= */ 0L));
    }

    return updatedImages.build();
  }

  @VisibleForTesting
  File addAvbFooterToImage(
      TestInfo testInfo,
      AvbContext avbContext,
      String partitionName,
      File imageFile,
      long fallbackPartitionSize)
      throws MobileHarnessException, InterruptedException {
    if (avbContext.avbtool == null || !localFileUtil.isFileExist(avbContext.avbtool.toPath())) {
      throw new MobileHarnessException(
          AndroidErrorId.ANDROID_FLASH_GKI_DECORATOR_FILE_NOT_FOUND,
          String.format(
              "Requested file with file_name %s does not exist in provided %s.",
              AVBTOOL, avbContext.otaToolsZip));
    }
    AvbImageInfo avbInfo =
        avbContext.miscInfoFile != null
            ? readAvbFooterInfoFromInfoFile(testInfo, avbContext, partitionName)
            : readAvbFooterInfoFromDeviceImage(testInfo, avbContext, partitionName);
    if (partitionName.equals("boot")) {
      if (!isNullOrEmpty(avbContext.bootImgAlgorithm)) {
        avbInfo.algorithm = avbContext.bootImgAlgorithm;
      } else {
        avbContext.bootImgAlgorithm = nullToEmpty(avbInfo.algorithm);
      }
    }

    if (avbInfo.footerArgs.isEmpty() && fallbackPartitionSize <= 0) {
      testInfo
          .log()
          .atWarning()
          .alsoTo(logger)
          .log(
              "Will not add footer to %s since footer args are not found in %s or device image",
              partitionName, MISC_INFO_TXT);
      return imageFile;
    }
    if (isNullOrEmpty(avbInfo.partitionSize) && fallbackPartitionSize > 0) {
      avbInfo.partitionSize = String.valueOf(fallbackPartitionSize);
    }
    if (isNullOrEmpty(avbInfo.partitionSize)
        && !avbInfo.footerSubCmd.equals("add_hashtree_footer")) {
      testInfo
          .log()
          .atWarning()
          .alsoTo(logger)
          .log(
              "Will not add %s to %s since %s_size is not found in %s or device image",
              avbInfo.footerSubCmd, partitionName, partitionName, MISC_INFO_TXT);
      return imageFile;
    }

    avbInfo.keyPath = resolveAvbKeyPath(testInfo, avbContext, partitionName, avbInfo);

    File writableImage = prepareWritableImageCopy(testInfo, imageFile, partitionName);
    List<String> cmdArgs = new ArrayList<>();
    cmdArgs.add(avbInfo.footerSubCmd);
    if (avbInfo.footerSubCmd.equals("add_hashtree_footer")) {
      cmdArgs.add("--do_not_generate_fec");
    }
    cmdArgs.add("--image");
    cmdArgs.add(writableImage.getAbsolutePath());
    if (!isNullOrEmpty(avbInfo.partitionSize)
        && !avbInfo.footerSubCmd.equals("add_hashtree_footer")) {
      cmdArgs.add("--partition_size");
      cmdArgs.add(avbInfo.partitionSize);
    }
    cmdArgs.add("--partition_name");
    cmdArgs.add(partitionName);
    cmdArgs.addAll(avbInfo.footerArgs);
    if (!isNullOrEmpty(avbInfo.keyPath)) {
      cmdArgs.add("--algorithm");
      cmdArgs.add(avbInfo.algorithm);
      cmdArgs.add("--key");
      cmdArgs.add(avbInfo.keyPath);
    }
    CommandResult unusedResult =
        executeHostCommand(
            testInfo, avbContext.avbtool.getAbsolutePath(), cmdArgs.toArray(new String[0]));
    return writableImage;
  }

  private File prepareWritableImageCopy(TestInfo testInfo, File imageFile, String partitionName)
      throws MobileHarnessException, InterruptedException {
    Path tmpDir = Path.of(testInfo.getTmpFileDir()).toAbsolutePath().normalize();
    Path imagePath = imageFile.toPath();
    Path normalizedImagePath = imagePath.toAbsolutePath().normalize();
    if (normalizedImagePath.startsWith(tmpDir) && !Files.isSymbolicLink(imagePath)) {
      boolean inRealTmpDir = true;
      if (Files.exists(imagePath) && Files.exists(tmpDir)) {
        try {
          inRealTmpDir = imagePath.toRealPath().startsWith(tmpDir.toRealPath());
        } catch (IOException e) {
          inRealTmpDir = false;
        }
      }
      if (inRealTmpDir) {
        if (Files.exists(imagePath)) {
          imageFile.setWritable(/* writable= */ true, /* ownerOnly= */ true);
        }
        return imageFile;
      }
    }
    Path sourcePath = imagePath;
    if (Files.isSymbolicLink(imagePath)) {
      try {
        sourcePath = imagePath.toRealPath();
      } catch (IOException e) {
        throw new MobileHarnessException(
            AndroidErrorId.ANDROID_FLASH_GKI_DECORATOR_FILE_NOT_FOUND,
            String.format("Failed to resolve symlinked image %s.", imagePath),
            e);
      }
    }
    if (!localFileUtil.isFileExist(sourcePath)) {
      throw new MobileHarnessException(
          AndroidErrorId.ANDROID_FLASH_GKI_DECORATOR_FILE_NOT_FOUND,
          String.format("Image file %s does not exist.", imagePath));
    }
    Path copiedPath =
        localFileUtil.createTempFile(
            Path.of(testInfo.getTmpFileDir()), partitionName + "_", ".img");
    localFileUtil.copyFileOrDir(sourcePath, copiedPath);
    File copiedFile = copiedPath.toFile();
    copiedFile.setWritable(/* writable= */ true, /* ownerOnly= */ true);
    return copiedFile;
  }

  @VisibleForTesting
  AvbImageInfo readAvbFooterInfoFromInfoFile(
      TestInfo testInfo, AvbContext avbContext, String partitionName) {
    ImmutableMap<String, String> properties = getMiscInfoProperties(testInfo, avbContext);
    AvbImageInfo avbInfo = new AvbImageInfo();
    String hashtreeEnable = properties.get(String.format("avb_%s_hashtree_enable", partitionName));
    if (hashtreeEnable != null && Ascii.equalsIgnoreCase(hashtreeEnable, "true")) {
      avbInfo.footerSubCmd = "add_hashtree_footer";
    }
    String footerArgsKey = String.format("avb_%s_%s_args", partitionName, avbInfo.footerSubCmd);
    String rawFooterArgs = properties.get(footerArgsKey);
    if (!isNullOrEmpty(rawFooterArgs)) {
      avbInfo.footerArgs.addAll(
          Splitter.on(STRING_PATTERN).omitEmptyStrings().splitToList(rawFooterArgs));
    }
    avbInfo.partitionSize = properties.get(partitionName + "_size");
    avbInfo.algorithm = properties.get(String.format("avb_%s_algorithm", partitionName));
    avbInfo.keyPath = properties.get(String.format("avb_%s_key_path", partitionName));
    return avbInfo;
  }

  private AvbImageInfo readAvbFooterInfoFromDeviceImage(
      TestInfo testInfo, AvbContext avbContext, String partitionName)
      throws MobileHarnessException, InterruptedException {
    if (avbContext.deviceImage == null || avbContext.avbtool == null) {
      return new AvbImageInfo();
    }
    File devicePartitionImg = extractDevicePartitionImage(testInfo, avbContext, partitionName);
    if (devicePartitionImg != null && localFileUtil.isFileExist(devicePartitionImg.toPath())) {
      return inspectDeviceAvbImageInfo(testInfo, avbContext.avbtool, devicePartitionImg);
    }
    return new AvbImageInfo();
  }

  @Nullable
  private File extractDevicePartitionImage(
      TestInfo testInfo, AvbContext avbContext, String partitionName)
      throws MobileHarnessException, InterruptedException {
    File deviceImage = avbContext.deviceImage;
    if (deviceImage == null) {
      return null;
    }
    String fileName = partitionName + ".img";
    if (deviceImage.getName().toLowerCase(Locale.ROOT).endsWith(".zip")) {
      Path normalizedZip = deviceImage.toPath().toAbsolutePath().normalize();
      Path destDirPath = getZipExtractDir(testInfo, deviceImage);
      Path extractedImgPath = resolveContainedPath(destDirPath, fileName, deviceImage);
      try {
        if (!localFileUtil.isFileExist(extractedImgPath)) {
          localFileUtil.prepareDir(destDirPath);
          localFileUtil.unzipFile(normalizedZip.toString(), fileName, destDirPath.toString());
        }
        validatePathWithinBaseDir(destDirPath, extractedImgPath, deviceImage);
      } catch (PathContainmentException e) {
        throw e;
      } catch (MobileHarnessException e) {
        if (e.getErrorId() != BasicErrorId.LOCAL_FILE_UNZIP_FILENAME_NOT_MATCHED) {
          throw e;
        }
        testInfo
            .log()
            .atWarning()
            .alsoTo(logger)
            .log("Could not find %s in device build image: %s", fileName, e.getMessage());
        return null;
      }
      return localFileUtil.isFileExist(extractedImgPath) ? extractedImgPath.toFile() : null;
    }
    if (!localFileUtil.isDirExist(deviceImage.getPath())) {
      testInfo
          .log()
          .atWarning()
          .alsoTo(logger)
          .log(
              "Device build image %s is not a .zip archive or directory; skipping %s lookup.",
              deviceImage.getPath(), fileName);
      return null;
    }
    try {
      return getRequestedFile(testInfo, fileName, deviceImage);
    } catch (PathContainmentException e) {
      throw e;
    } catch (MobileHarnessException e) {
      if (e.getErrorId() != AndroidErrorId.ANDROID_FLASH_GKI_DECORATOR_FILE_NOT_FOUND) {
        throw e;
      }
      testInfo
          .log()
          .atWarning()
          .alsoTo(logger)
          .log("Could not find %s in device build image: %s", fileName, e.getMessage());
      return null;
    }
  }

  private String getBootImgAlgorithm(TestInfo testInfo, AvbContext avbContext)
      throws MobileHarnessException, InterruptedException {
    if (avbContext.bootImgAlgorithm == null) {
      AvbImageInfo bootInfo =
          avbContext.miscInfoFile != null
              ? readAvbFooterInfoFromInfoFile(testInfo, avbContext, "boot")
              : readAvbFooterInfoFromDeviceImage(testInfo, avbContext, "boot");
      avbContext.bootImgAlgorithm = nullToEmpty(bootInfo.algorithm);
    }
    return avbContext.bootImgAlgorithm;
  }

  private String getVbmetaImgAlgorithm(TestInfo testInfo, AvbContext avbContext)
      throws MobileHarnessException, InterruptedException {
    if (avbContext.vbmetaImgAlgorithm == null) {
      String algorithm = null;
      if (avbContext.miscInfoFile != null) {
        algorithm = readAvbFooterInfoFromInfoFile(testInfo, avbContext, "vbmeta").algorithm;
      }
      if (isNullOrEmpty(algorithm)
          && avbContext.vbmetaImage != null
          && localFileUtil.isFileExist(avbContext.vbmetaImage.toPath())
          && avbContext.avbtool != null) {
        algorithm =
            inspectDeviceAvbImageInfo(testInfo, avbContext.avbtool, avbContext.vbmetaImage)
                .algorithm;
      }
      if (isNullOrEmpty(algorithm)) {
        algorithm = readAvbFooterInfoFromDeviceImage(testInfo, avbContext, "vbmeta").algorithm;
      }
      avbContext.vbmetaImgAlgorithm = nullToEmpty(algorithm);
    }
    return avbContext.vbmetaImgAlgorithm;
  }

  /** Runs avbtool info_image on the device partition image and extracts its AVB footer info. */
  @VisibleForTesting
  AvbImageInfo inspectDeviceAvbImageInfo(TestInfo testInfo, File avbtool, File devicePartitionImg)
      throws InterruptedException {
    try {
      CommandResult infoResult =
          executeHostCommand(
              testInfo,
              avbtool.getAbsolutePath(),
              "info_image",
              "--image",
              devicePartitionImg.getAbsolutePath());
      return parseAvbInfoImage(infoResult.stdout());
    } catch (MobileHarnessException e) {
      testInfo
          .log()
          .atWarning()
          .alsoTo(logger)
          .log("Failed to get AVB info from %s: %s", devicePartitionImg.getName(), e.getMessage());
      return new AvbImageInfo();
    }
  }

  /** Parses avbtool info_image stdout and extracts AVB footer parameters. */
  @VisibleForTesting
  AvbImageInfo parseAvbInfoImage(@Nullable String infoStdout) {
    AvbImageInfo info = new AvbImageInfo();
    if (isNullOrEmpty(infoStdout)) {
      return info;
    }
    String rollbackIndex = null;
    for (String rawLine : Splitter.on(LINE_SEPARATOR_PATTERN).split(infoStdout)) {
      String line = rawLine.trim();
      if (line.startsWith("Image size:")) {
        String imageSize = line.substring("Image size:".length()).replace("bytes", "").trim();
        if (!imageSize.isEmpty()) {
          info.partitionSize = imageSize;
        }
      } else if (line.startsWith("Algorithm:")) {
        String algorithm = line.substring("Algorithm:".length()).trim();
        if (!algorithm.isEmpty() && !Ascii.equalsIgnoreCase(algorithm, "NONE")) {
          info.algorithm = algorithm;
        }
      } else if (line.startsWith("Rollback Index:")) {
        String rollbackIndexValue = line.substring("Rollback Index:".length()).trim();
        if (!rollbackIndexValue.isEmpty() && !rollbackIndexValue.equals("0")) {
          rollbackIndex = rollbackIndexValue;
        }
      } else if (line.startsWith("Hashtree descriptor")) {
        info.footerSubCmd = "add_hashtree_footer";
      } else if (line.startsWith("Hash Algorithm:")) {
        String hashAlgorithm = line.substring("Hash Algorithm:".length()).trim();
        if (!hashAlgorithm.isEmpty()) {
          info.footerArgs.add("--hash_algorithm");
          info.footerArgs.add(hashAlgorithm);
        }
      } else if (line.startsWith("Prop:")) {
        String propPart = line.substring("Prop:".length()).trim();
        int arrowIdx = propPart.indexOf("->");
        if (arrowIdx > 0) {
          String propKey = propPart.substring(0, arrowIdx).trim();
          String propVal = propPart.substring(arrowIdx + 2).trim();
          if (propVal.length() >= 2 && propVal.startsWith("'") && propVal.endsWith("'")) {
            propVal = propVal.substring(1, propVal.length() - 1);
          }
          if (!propKey.isEmpty() && !propVal.isEmpty()) {
            info.footerArgs.add("--prop");
            info.footerArgs.add(propKey + ":" + propVal);
          }
        }
      }
    }
    if (!isNullOrEmpty(rollbackIndex)) {
      info.footerArgs.add("--rollback_index");
      info.footerArgs.add(rollbackIndex);
    }
    logger.atInfo().log(
        "Parsed AVB image info: partitionSize=%s, footerArgs=%s, algorithm=%s, keyPath=%s",
        info.partitionSize, info.footerArgs, info.algorithm, info.keyPath);
    return info;
  }

  @VisibleForTesting
  @Nullable
  String resolveAvbKeyPath(
      TestInfo testInfo, AvbContext avbContext, String partitionName, AvbImageInfo avbInfo)
      throws MobileHarnessException, InterruptedException {
    if (!isNullOrEmpty(avbContext.bootImgKeyPath)) {
      validateRequestedFileName(avbContext.bootImgKeyPath, avbContext.imageKeyFile);
    }
    if (!isNullOrEmpty(avbContext.vbmetaImgKeyPath)) {
      validateRequestedFileName(avbContext.vbmetaImgKeyPath, avbContext.imageKeyFile);
    }
    if (isNullOrEmpty(avbInfo.algorithm) || Ascii.equalsIgnoreCase(avbInfo.algorithm, "NONE")) {
      return null;
    }
    String keyPath = avbInfo.keyPath;
    boolean explicitKeyOverride = false;
    if (partitionName.equals("boot") && !isNullOrEmpty(avbContext.bootImgKeyPath)) {
      keyPath = avbContext.bootImgKeyPath;
      explicitKeyOverride = true;
    } else if (partitionName.equals("vbmeta") && !isNullOrEmpty(avbContext.vbmetaImgKeyPath)) {
      keyPath = avbContext.vbmetaImgKeyPath;
      explicitKeyOverride = true;
    } else if (!isNullOrEmpty(avbContext.bootImgKeyPath)
        && avbInfo.algorithm.equals(getBootImgAlgorithm(testInfo, avbContext))) {
      keyPath = avbContext.bootImgKeyPath;
      explicitKeyOverride = true;
    } else if (!isNullOrEmpty(avbContext.vbmetaImgKeyPath)
        && avbInfo.algorithm.equals(getVbmetaImgAlgorithm(testInfo, avbContext))) {
      keyPath = avbContext.vbmetaImgKeyPath;
      explicitKeyOverride = true;
    } else if (isNullOrEmpty(keyPath)) {
      if (avbInfo.algorithm.contains("RSA2048")) {
        keyPath = RSA2048_KEY_PATH;
      } else if (avbInfo.algorithm.contains("RSA4096")) {
        keyPath = RSA4096_KEY_PATH;
      } else if (avbInfo.algorithm.contains("RSA8192")) {
        keyPath = RSA8192_KEY_PATH;
      } else if (avbInfo.algorithm.contains("MLDSA65")) {
        keyPath = MLDSA65_KEY_PATH;
      } else if (avbInfo.algorithm.contains("MLDSA87")) {
        keyPath = MLDSA87_KEY_PATH;
      }
    }
    if (isNullOrEmpty(keyPath)) {
      return null;
    }
    validateRequestedFileName(keyPath, avbContext.imageKeyFile);
    if (avbContext.imageKeyFile == null) {
      if (explicitKeyOverride) {
        throw new MobileHarnessException(
            AndroidErrorId.ANDROID_FLASH_GKI_DECORATOR_FILE_NOT_FOUND,
            String.format(
                "image_key_file is not provided. Could not find explicit signing key %s.",
                keyPath));
      }
      testInfo
          .log()
          .atWarning()
          .alsoTo(logger)
          .log("image_key_file is not provided. Could not find signing key %s.", keyPath);
      return null;
    }
    try {
      File signingKey = getRequestedFile(testInfo, keyPath, avbContext.imageKeyFile);
      if (signingKey != null && localFileUtil.isFileExist(signingKey.toPath())) {
        return signingKey.getAbsolutePath();
      }
    } catch (PathContainmentException e) {
      throw e;
    } catch (MobileHarnessException e) {
      if (explicitKeyOverride) {
        throw new MobileHarnessException(
            AndroidErrorId.ANDROID_FLASH_GKI_DECORATOR_FILE_NOT_FOUND,
            String.format(
                "Could not find explicit signing key %s in %s.", keyPath, avbContext.imageKeyFile),
            e);
      }
      testInfo
          .log()
          .atWarning()
          .alsoTo(logger)
          .log(
              "Could not find signing key %s in %s: %s",
              keyPath, avbContext.imageKeyFile, e.getMessage());
      return null;
    }
    if (explicitKeyOverride) {
      throw new MobileHarnessException(
          AndroidErrorId.ANDROID_FLASH_GKI_DECORATOR_FILE_NOT_FOUND,
          String.format(
              "Could not find explicit signing key %s in %s.", keyPath, avbContext.imageKeyFile));
    }
    return null;
  }

  private ImmutableMap<String, String> getMiscInfoProperties(
      TestInfo testInfo, AvbContext avbContext) {
    if (avbContext.miscInfoProperties != null) {
      return avbContext.miscInfoProperties;
    }
    File file = avbContext.miscInfoFile;
    if (file == null || !localFileUtil.isFileExist(file.toPath())) {
      avbContext.miscInfoProperties = ImmutableMap.of();
      return avbContext.miscInfoProperties;
    }
    Map<String, String> properties = new LinkedHashMap<>();
    try {
      List<String> lines = localFileUtil.readLineListFromFile(file.getPath());
      for (String rawLine : lines) {
        String line = rawLine.trim();
        int eqIndex = line.indexOf('=');
        if (eqIndex > 0) {
          String key = line.substring(0, eqIndex).trim();
          String value = line.substring(eqIndex + 1).trim();
          properties.putIfAbsent(key, value);
        }
      }
    } catch (MobileHarnessException e) {
      testInfo
          .log()
          .atWarning()
          .alsoTo(logger)
          .log(
              "Failed to read properties from file %s: %s", file.getAbsolutePath(), e.getMessage());
    }
    avbContext.miscInfoProperties = ImmutableMap.copyOf(properties);
    return avbContext.miscInfoProperties;
  }

  @VisibleForTesting
  File extractAvbtool(TestInfo testInfo, File otaToolsZip)
      throws MobileHarnessException, InterruptedException {
    File avbtool = getRequestedFile(testInfo, AVBTOOL, otaToolsZip);
    avbtool.setExecutable(/* executable= */ true, /* ownerOnly= */ false);
    try {
      File avbOpenssl = getRequestedFile(testInfo, AVB_OPENSSL, otaToolsZip);
      avbOpenssl.setExecutable(/* executable= */ true, /* ownerOnly= */ false);
    } catch (PathContainmentException e) {
      throw e;
    } catch (MobileHarnessException e) {
      testInfo
          .log()
          .atWarning()
          .alsoTo(logger)
          .log("Could not get %s from %s: %s", AVB_OPENSSL, otaToolsZip.getName(), e.getMessage());
    }
    return avbtool;
  }

  private File ensureAvbtool(TestInfo testInfo, AvbContext avbContext)
      throws MobileHarnessException, InterruptedException {
    if (avbContext.avbtool == null) {
      if (avbContext.otaToolsZip == null) {
        throw new MobileHarnessException(
            AndroidErrorId.ANDROID_FLASH_GKI_DECORATOR_FILE_NOT_FOUND,
            "otatools_zip is not provided.");
      }
      avbContext.avbtool = extractAvbtool(testInfo, avbContext.otaToolsZip);
    }
    if (!localFileUtil.isFileExist(avbContext.avbtool.toPath())) {
      throw new MobileHarnessException(
          AndroidErrorId.ANDROID_FLASH_GKI_DECORATOR_FILE_NOT_FOUND,
          String.format(
              "Requested file with file_name %s does not exist in provided %s.",
              AVBTOOL, avbContext.otaToolsZip));
    }
    return avbContext.avbtool;
  }

  @VisibleForTesting
  void pullVbmetaFromAdb(TestInfo testInfo, String deviceId, File destFile)
      throws MobileHarnessException, InterruptedException {
    if (!androidSystemStateUtil.becomeRoot(deviceId)) {
      throw new MobileHarnessException(
          AndroidErrorId.ANDROID_FLASH_GKI_DECORATOR_PULL_VBMETA_ERROR,
          String.format("Failed to enable adb root for vbmeta pull on %s", deviceId));
    }
    String slotSuffix =
        nullToEmpty(androidAdbUtil.getProperty(deviceId, ImmutableList.of("ro.boot.slot_suffix")))
            .trim();
    String slot = slotSuffix.startsWith("_") ? slotSuffix.substring(1) : slotSuffix;
    if (!slot.isEmpty() && !SLOT_SUFFIX_PATTERN.matcher(slot).matches()) {
      throw new MobileHarnessException(
          AndroidErrorId.ANDROID_FLASH_GKI_DECORATOR_PULL_VBMETA_ERROR,
          "Invalid slot suffix: " + slot);
    }
    String remotePath = "/dev/block/by-name/vbmeta" + (slot.isEmpty() ? "" : "_" + slot);
    if (!androidFileUtil.isFileOrDirExisted(deviceId, remotePath)) {
      String altPath = "/dev/block/bootdevice/by-name/vbmeta" + (slot.isEmpty() ? "" : "_" + slot);
      if (androidFileUtil.isFileOrDirExisted(deviceId, altPath)) {
        remotePath = altPath;
      }
    }
    testInfo
        .log()
        .atInfo()
        .alsoTo(logger)
        .log(
            "Pulling vbmeta partition from device path: %s to %s",
            remotePath, destFile.getAbsolutePath());
    boolean pulled = false;
    try {
      androidFileUtil.pull(deviceId, remotePath, destFile.getAbsolutePath());
      pulled =
          localFileUtil.isFileExist(destFile.toPath())
              && localFileUtil.getFileSize(destFile.toPath()) > 0;
    } catch (MobileHarnessException e) {
      testInfo
          .log()
          .atWarning()
          .alsoTo(logger)
          .withCause(e)
          .log("Direct pull of %s failed, falling back to dd.", remotePath);
    }
    if (!pulled) {
      String tempDumpPath;
      try {
        tempDumpPath =
            nullToEmpty(adb.runShellWithRetry(deviceId, "mktemp " + TEMP_VBMETA_DUMP_TEMPLATE))
                .trim();
      } catch (MobileHarnessException e) {
        throw new MobileHarnessException(
            AndroidErrorId.ANDROID_FLASH_GKI_DECORATOR_PULL_VBMETA_ERROR,
            String.format("Failed to create temporary vbmeta dump file on device %s.", deviceId),
            e);
      }
      if (tempDumpPath.isEmpty()
          || !tempDumpPath.startsWith(TEMP_VBMETA_DUMP_DIR)
          || !TEMP_VBMETA_DUMP_PATH_PATTERN.matcher(tempDumpPath).matches()) {
        throw new MobileHarnessException(
            AndroidErrorId.ANDROID_FLASH_GKI_DECORATOR_PULL_VBMETA_ERROR,
            String.format(
                "Invalid temporary vbmeta dump path '%s' returned by mktemp on device %s.",
                tempDumpPath, deviceId));
      }
      try {
        boolean ddSucceeded = false;
        try {
          String unused =
              adb.runShellWithRetry(
                  deviceId, String.format("dd if=%s of=%s bs=4096", remotePath, tempDumpPath));
          ddSucceeded = true;
        } catch (MobileHarnessException e) {
          testInfo
              .log()
              .atWarning()
              .alsoTo(logger)
              .withCause(e)
              .log("dd dump of %s failed.", remotePath);
        }
        if (ddSucceeded) {
          try {
            androidFileUtil.pull(deviceId, tempDumpPath, destFile.getAbsolutePath());
            pulled =
                localFileUtil.isFileExist(destFile.toPath())
                    && localFileUtil.getFileSize(destFile.toPath()) > 0;
          } catch (MobileHarnessException e) {
            testInfo
                .log()
                .atWarning()
                .alsoTo(logger)
                .withCause(e)
                .log(
                    "Failed to pull temporary vbmeta dump %s from device %s.",
                    tempDumpPath, deviceId);
          }
        }
      } finally {
        try {
          androidFileUtil.removeFiles(deviceId, tempDumpPath);
        } catch (MobileHarnessException e) {
          testInfo
              .log()
              .atWarning()
              .alsoTo(logger)
              .withCause(e)
              .log(
                  "Failed to remove temporary vbmeta dump %s on device %s.",
                  tempDumpPath, deviceId);
        }
      }
    }
    if (!pulled) {
      throw new MobileHarnessException(
          AndroidErrorId.ANDROID_FLASH_GKI_DECORATOR_PULL_VBMETA_ERROR,
          String.format(
              "Failed to pull vbmeta partition from %s to %s",
              remotePath, destFile.getAbsolutePath()));
    }
  }

  @VisibleForTesting
  void updateVbmetaDescriptors(TestInfo testInfo, AvbContext avbContext, FlashImages flashImages)
      throws MobileHarnessException, InterruptedException {
    if (flashImages.vbmetaImage().isEmpty()
        || !localFileUtil.isFileExist(flashImages.vbmetaImage().get().toPath())) {
      throw new MobileHarnessException(
          AndroidErrorId.ANDROID_FLASH_GKI_DECORATOR_FILE_NOT_FOUND,
          "Cannot update vbmeta descriptors: vbmeta image is missing.");
    }
    if (avbContext.otaToolsZip == null) {
      throw new MobileHarnessException(
          AndroidErrorId.ANDROID_FLASH_GKI_DECORATOR_FILE_NOT_FOUND,
          "Cannot update vbmeta descriptors: otatools_zip is not provided.");
    }
    if (avbContext.imageKeyFile == null) {
      throw new MobileHarnessException(
          AndroidErrorId.ANDROID_FLASH_GKI_DECORATOR_FILE_NOT_FOUND,
          "Cannot update vbmeta descriptors: image_key_file is not provided.");
    }
    File avbtool = ensureAvbtool(testInfo, avbContext);

    File vbmetaImg = flashImages.vbmetaImage().get();
    AvbImageInfo vbmetaInfo =
        avbContext.miscInfoFile != null
            ? readAvbFooterInfoFromInfoFile(testInfo, avbContext, "vbmeta")
            : inspectDeviceAvbImageInfo(testInfo, avbtool, vbmetaImg);
    if (isNullOrEmpty(avbContext.vbmetaImgAlgorithm)
        && isNullOrEmpty(vbmetaInfo.algorithm)
        && avbContext.miscInfoFile != null) {
      vbmetaInfo.algorithm = inspectDeviceAvbImageInfo(testInfo, avbtool, vbmetaImg).algorithm;
    }
    if (!isNullOrEmpty(avbContext.vbmetaImgAlgorithm)) {
      vbmetaInfo.algorithm = avbContext.vbmetaImgAlgorithm;
    } else if (!isNullOrEmpty(vbmetaInfo.algorithm)) {
      avbContext.vbmetaImgAlgorithm = vbmetaInfo.algorithm;
    } else {
      vbmetaInfo.algorithm = DEFAULT_VBMETA_ALGORITHM;
    }

    vbmetaInfo.keyPath = resolveAvbKeyPath(testInfo, avbContext, "vbmeta", vbmetaInfo);
    if (isNullOrEmpty(vbmetaInfo.keyPath)) {
      throw new MobileHarnessException(
          AndroidErrorId.ANDROID_FLASH_GKI_DECORATOR_FILE_NOT_FOUND,
          String.format(
              "Could not find signing key for vbmeta in provided %s.", avbContext.imageKeyFile));
    }
    File signingKey = new File(vbmetaInfo.keyPath);

    for (File partImg : getVbmetaPartitionImages(flashImages)) {
      updateVbmetaPartitionDescriptor(
          testInfo, avbtool, vbmetaImg, partImg, signingKey, vbmetaInfo.algorithm);
    }
  }

  private ImmutableList<File> getVbmetaPartitionImages(FlashImages flashImages) {
    ImmutableList.Builder<File> partitionImages = ImmutableList.builder();
    ImmutableList<Optional<File>> candidates =
        ImmutableList.of(
            Optional.of(flashImages.gkiBootImage()),
            flashImages.vendorBootImage(),
            flashImages.vendorKernelBootImage(),
            flashImages.dtboImage(),
            flashImages.systemDlkmImage(),
            flashImages.vendorDlkmImage());
    for (Optional<File> candidate : candidates) {
      if (candidate.isPresent() && localFileUtil.isFileExist(candidate.get().toPath())) {
        partitionImages.add(candidate.get());
      }
    }
    return partitionImages.build();
  }

  @VisibleForTesting
  void updateVbmetaPartitionDescriptor(
      TestInfo testInfo,
      File avbtool,
      File vbmetaImg,
      File partitionImg,
      File keyFile,
      String algorithm)
      throws MobileHarnessException, InterruptedException {
    Path updatedVbmetaPath =
        localFileUtil.createTempFile(Path.of(testInfo.getTmpFileDir()), "vbmeta_updated_", ".img");
    try {
      try {
        CommandResult unusedResult =
            executeHostCommand(
                testInfo,
                avbtool.getAbsolutePath(),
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
                algorithm);
      } catch (MobileHarnessException e) {
        Throwable cause = e.getCause();
        if (cause instanceof CommandFailureException failure) {
          String stderr = nullToEmpty(failure.result().stderr());
          if (stderr.contains(NO_MATCHING_DESCRIPTOR_STDERR)) {
            testInfo
                .log()
                .atWarning()
                .alsoTo(logger)
                .log(
                    "Skipping vbmeta descriptor update for %s: %s does not contain a matching hash"
                        + " or hashtree descriptor.",
                    partitionImg.getName(), vbmetaImg.getName());
            return;
          }
          throw new MobileHarnessException(
              AndroidErrorId.ANDROID_FLASH_GKI_DECORATOR_UPDATE_VBMETA_ERROR,
              String.format(
                  "Failed to update vbmeta descriptor for %s: exitCode=%d, stderr=%s",
                  partitionImg.getName(), failure.result().exitCode(), stderr),
              failure);
        }
        throw new MobileHarnessException(
            AndroidErrorId.ANDROID_FLASH_GKI_DECORATOR_UPDATE_VBMETA_ERROR,
            String.format("Failed to update vbmeta descriptor for %s.", partitionImg.getName()),
            cause != null ? cause : e);
      }
      if (!localFileUtil.isFileExist(updatedVbmetaPath)
          || localFileUtil.getFileSize(updatedVbmetaPath) <= 0) {
        throw new MobileHarnessException(
            AndroidErrorId.ANDROID_FLASH_GKI_DECORATOR_UPDATE_VBMETA_ERROR,
            String.format(
                "Updated vbmeta image is missing or empty after updating descriptor for %s.",
                partitionImg.getName()));
      }
      try {
        localFileUtil.copyFileOrDir(updatedVbmetaPath, vbmetaImg.toPath());
      } catch (MobileHarnessException e) {
        throw new MobileHarnessException(
            AndroidErrorId.ANDROID_FLASH_GKI_DECORATOR_UPDATE_VBMETA_ERROR,
            String.format(
                "Failed to copy updated vbmeta image for %s to %s.",
                partitionImg.getName(), vbmetaImg.getAbsolutePath()),
            e);
      }
      testInfo
          .log()
          .atInfo()
          .alsoTo(logger)
          .log(
              "Updated vbmeta partition descriptor from %s in %s",
              partitionImg.getName(), vbmetaImg.getAbsolutePath());
    } finally {
      if (localFileUtil.isFileExist(updatedVbmetaPath)) {
        try {
          localFileUtil.removeFileOrDir(updatedVbmetaPath);
        } catch (MobileHarnessException e) {
          testInfo
              .log()
              .atWarning()
              .alsoTo(logger)
              .withCause(e)
              .log("Failed to remove temporary updated vbmeta file %s.", updatedVbmetaPath);
        }
      }
    }
  }

  private void validateKernelVersion(
      TestInfo testInfo,
      AndroidFlashGkiDecoratorSpec spec,
      String deviceId,
      FlashImages flashImages)
      throws MobileHarnessException, InterruptedException {
    if (spec.getGkiInfoTxt().isEmpty() || !localFileUtil.isFileExist(spec.getGkiInfoTxt())) {
      testInfo
          .log()
          .atWarning()
          .alsoTo(logger)
          .log("Will not validate kernel version since gki-info.txt is not provided.");
      return;
    }
    File gkiInfoTxt = new File(spec.getGkiInfoTxt());
    String[] bootImgKernelVersion = getKernelVersionFromImage(testInfo, gkiInfoTxt);
    if (bootImgKernelVersion == null) {
      throw new MobileHarnessException(
          AndroidErrorId.ANDROID_FLASH_GKI_DECORATOR_GET_KERNEL_VERSION_ERROR,
          "Could not extract kernel version from " + gkiInfoTxt.getName());
    }

    if (flashImages.vendorBootImage() == null
        && flashImages.vendorKernelBootImage() == null
        && flashImages.initramfsImage() == null) {
      String[] deviceKernelVersion = getDeviceKernelVersion(testInfo, deviceId);
      if (deviceKernelVersion != null) {
        validateKernelCompatibility(
            testInfo, spec, "Device", deviceKernelVersion, bootImgKernelVersion);
      } else {
        // Some device has non-compatible kernel version string
        if (spec.getValidateDeviceKernelVersion()) {
          throw new MobileHarnessException(
              AndroidErrorId.ANDROID_FLASH_GKI_DECORATOR_GET_KERNEL_VERSION_ERROR,
              "Could not get kernel version from " + deviceId);
        }
      }
    }

    ImmutableList<Optional<File>> imagesToValidate =
        ImmutableList.of(
            flashImages.vendorBootImage(),
            flashImages.vendorKernelBootImage(),
            flashImages.initramfsImage(),
            flashImages.vendorDlkmImage(),
            flashImages.systemDlkmImage());

    for (Optional<File> image : imagesToValidate) {
      if (image.isPresent() && localFileUtil.isFileExist(image.get().toPath())) {
        String[] imgKernelVersion = getKernelVersionFromImage(testInfo, image.get());
        if (imgKernelVersion == null) {
          throw new MobileHarnessException(
              AndroidErrorId.ANDROID_FLASH_GKI_DECORATOR_GET_KERNEL_VERSION_ERROR,
              "Could not extract kernel version from " + image.get().getName());
        }
        validateKernelCompatibility(
            testInfo, spec, image.get().getName(), imgKernelVersion, bootImgKernelVersion);
      }
    }
  }

  @VisibleForTesting
  protected void validateKernelCompatibility(
      TestInfo testInfo,
      AndroidFlashGkiDecoratorSpec spec,
      String imageName,
      String[] imageVersion,
      String[] bootVersion)
      throws MobileHarnessException {
    if (!bootVersion[0].equals(imageVersion[0]) || !bootVersion[2].equals(imageVersion[2])) {
      throw new MobileHarnessException(
          AndroidErrorId.ANDROID_FLASH_GKI_DECORATOR_KERNEL_NOT_COMPATIBLE,
          String.format(
              "Boot image kernel version %s doesn't match %s kernel version %s",
              Arrays.toString(bootVersion), imageName, Arrays.toString(imageVersion)));
    }
    if (!spec.getValidateKernelVersionPatchLevel()) {
      return;
    }

    try {
      int bootPatchLevel = Integer.parseInt(bootVersion[1]);
      int imagePatchLevel = Integer.parseInt(imageVersion[1]);
      if (bootPatchLevel < imagePatchLevel) {
        throw new MobileHarnessException(
            AndroidErrorId.ANDROID_FLASH_GKI_DECORATOR_KERNEL_NOT_COMPATIBLE,
            String.format(
                "Boot image kernel patch level %d is less than %s kernel patch" + " level %d",
                bootPatchLevel, imageName, imagePatchLevel));
      }
    } catch (NumberFormatException e) {
      testInfo
          .log()
          .atWarning()
          .alsoTo(logger)
          .log("Could not parse patch level: %s or %s", bootVersion[1], imageVersion[1]);
    }
  }

  @VisibleForTesting
  @Nullable
  protected String[] getKernelVersionFromImage(TestInfo testInfo, File image)
      throws InterruptedException {
    // Android kernel version pattern in the boot/vendor_boot/system_dlkm/vendor_dlkm image
    // files
    // For example: 6.12.63-android16-6-gf2758f0da7bc-ab14892992-4k
    CommandResult result = null;
    try {
      String cmd =
          String.format(
              "strings %s | grep -E -o"
                  + " '[0-9].[0-9]+.[0-9]+(-rc[0-9]+)?-(android|mainline).*-ab.*' | awk"
                  + " 'length($0) > max {max = length($0); line = $0} END {print line}'",
              image.getAbsolutePath());
      result =
          commandExecutor.exec(Command.of("/bin/bash", "-c", cmd).timeout(Duration.ofMinutes(5)));
    } catch (MobileHarnessException e) {
      testInfo
          .log()
          .atWarning()
          .alsoTo(logger)
          .log("Could not extract kernel version from %s", image.getAbsolutePath());
      return null;
    }

    return parseKernelVersion(testInfo, image.getAbsolutePath(), result.stdout().trim());
  }

  @VisibleForTesting
  @Nullable
  protected String[] getDeviceKernelVersion(TestInfo testInfo, String deviceId)
      throws MobileHarnessException, InterruptedException {
    String kernelInfo = adb.runShellWithRetry(deviceId, "uname -a");
    if (kernelInfo.isEmpty()) {
      return null;
    }
    return parseKernelVersion(testInfo, deviceId, kernelInfo.trim());
  }

  @VisibleForTesting
  @Nullable
  protected String[] parseKernelVersion(
      TestInfo testInfo, String source, String kernelVersionString) {
    testInfo
        .log()
        .atInfo()
        .alsoTo(logger)
        .log("%s has kernel version string: %s", source, kernelVersionString);
    Matcher matcher = KERNEL_VERSION_PATTERN.matcher(kernelVersionString);
    if (matcher.find()) {
      String kernelVersion = matcher.group(3);
      if (!kernelVersion.equals("mainline")) {
        kernelVersion += "-" + matcher.group(1);
      } else {
        kernelVersion = "android-mainline";
      }
      String patchLevel = matcher.group(2);
      String buildId = matcher.group(4);
      String pageSize = "16k";
      if (kernelVersionString.contains("-4k")
          || kernelVersion.startsWith("android12-")
          || kernelVersion.startsWith("android13-")
          || kernelVersion.startsWith("android14-")) {
        pageSize = "4k";
      }
      testInfo
          .log()
          .atInfo()
          .alsoTo(logger)
          .log(
              "%s has kernel version: %s, patchLevel: %s, buildId: %s, pageSize: %s",
              source, kernelVersion, patchLevel, buildId, pageSize);
      return new String[] {kernelVersion, patchLevel, pageSize};
    }
    testInfo
        .log()
        .atWarning()
        .alsoTo(logger)
        .log("%s has invalid kernel version string: %s", source, kernelVersionString);
    return null;
  }

  private void flashGki(
      TestInfo testInfo, AndroidFlashGkiDecoratorSpec spec, FlashImages flashImages)
      throws MobileHarnessException, InterruptedException {
    Device device = getDevice();
    String deviceId = device.getDeviceId();
    String physicalSerial = deviceId;
    boolean flashLogicalPartitionFirst = spec.getFlashLogicalPartitionFirst();
    if (isRemoteProxyDevice(deviceId)) {
      physicalSerial = androidAdbUtil.getProperty(deviceId, AndroidProperty.SERIAL);
    }
    testInfo.log().atInfo().alsoTo(logger).log("Flashing GKI images");
    if (androidSystemStateUtil.isOnline(deviceId)) {
      if (spec.getDisableVerity()) {
        androidSystemStateUtil.becomeRoot(deviceId);
        PostSetDmVerityDeviceOp unusedOp =
            androidSystemSettingUtil.setDmVerityChecking(deviceId, /* enabled= */ false);
      }
    } else {
      // Only flash logical partition first if the device boot up in user space properly before we
      // start.
      flashLogicalPartitionFirst = false;
    }

    // Ensure snapuserd isn't running
    waitForSnapuserd(deviceId, Duration.ofMinutes(10));

    boolean quotaAcquired = false;
    testInfo.log().atInfo().alsoTo(logger).log("Acquiring fastboot flash device quota.");
    try (Lease ignored = quotaManager.acquire(QuotaKey.FASTBOOT_FLASH_DEVICE, 1)) {
      testInfo
          .log()
          .atInfo()
          .alsoTo(logger)
          .log("Device %s acquired a flash quota. Allocated %d tokens.", physicalSerial, 1);
      quotaAcquired = true;
      cacheDevice(deviceId, Duration.ofMinutes(30).toMillis());

      testInfo.log().atInfo().alsoTo(logger).log("Rebooting to bootloader");
      androidSystemStateUtil.reboot(deviceId, RebootMode.BOOTLOADER);
      // Wait for device to show in pontis.
      sleeper.sleep(Duration.ofSeconds(10));

      String fastbootSerial = findFastbootSerial(testInfo, deviceId, physicalSerial);
      if (spec.getWipeDeviceBeforeGkiFlash()) {
        apkInstaller.clearInstalledApkProperties(device);
        String unused = fastboot.wipe(fastbootSerial, null);
        sleeper.sleep(STATE_STABILIZATION_WAIT_TIME);
      }
      if (spec.getOemDisableVerity()) {
        // Run oem disable-verity command at best effort
        try {
          String unused = executeFastbootCommand(testInfo, fastbootSerial, "oem", "disable-verity");
        } catch (MobileHarnessException e) {
          testInfo
              .log()
              .atWarning()
              .alsoTo(logger)
              .log("fastboot oem disable-verity not supported.");
        }
      }
      if (spec.getDisableVerification()) {
        // Run fastboot oem disable-verification command at best effort
        try {
          String unused =
              executeFastbootCommand(testInfo, fastbootSerial, "oem", "disable-verification");
        } catch (MobileHarnessException e) {
          testInfo
              .log()
              .atWarning()
              .alsoTo(logger)
              .log("fastboot oem disable-verification not supported.");
          if (!flashOptions.contains("--disable-verification")) {
            flashOptions.add("--disable-verification");
          }
        }
      }

      // Run additional fastboot command
      for (String cmd : spec.getAdditionalFastbootCommandList()) {
        cmd = cmd.trim();
        if (cmd.isEmpty()) {
          continue;
        }
        try {
          String unused = executeFastbootCommand(testInfo, fastbootSerial, cmd.split("\\s+"));
        } catch (MobileHarnessException e) {
          testInfo
              .log()
              .atWarning()
              .alsoTo(logger)
              .withCause(e)
              .log("fastboot command %s is not supported.", cmd);
        }
      }

      if (flashLogicalPartitionFirst) {
        flashLogicalPartitions(testInfo, spec, fastbootSerial, flashImages);
      }

      String unused2 =
          executeFastbootCommand(
              testInfo, fastbootSerial, "flash", "boot", flashImages.gkiBootImage().getPath());
      if (flashImages.vendorBootImage().isPresent()) {
        String unused =
            executeFastbootCommand(
                testInfo,
                fastbootSerial,
                "flash",
                "vendor_boot",
                flashImages.vendorBootImage().get().getPath());
      }
      if (flashImages.vendorKernelBootImage().isPresent()) {
        String unused =
            executeFastbootCommand(
                testInfo,
                fastbootSerial,
                "flash",
                "vendor_kernel_boot",
                flashImages.vendorKernelBootImage().get().getPath());
      }
      if (flashImages.dtbImage().isPresent() && flashImages.initramfsImage().isPresent()) {
        String unused =
            executeFastbootCommand(
                testInfo,
                fastbootSerial,
                "flash",
                "--dtb",
                flashImages.dtbImage().get().getPath(),
                "vendor_boot:dlkm",
                flashImages.initramfsImage().get().getPath());
      }
      if (flashImages.dtboImage().isPresent()) {
        String unused =
            executeFastbootCommand(
                testInfo, fastbootSerial, "flash", "dtbo", flashImages.dtboImage().get().getPath());
      }
      if (spec.getUpdateVbmetaImage() && flashImages.vbmetaImage().isPresent()) {
        String unused =
            executeFastbootCommand(
                testInfo,
                fastbootSerial,
                "flash",
                "vbmeta",
                flashImages.vbmetaImage().get().getPath());
      }

      if (!flashLogicalPartitionFirst) {
        flashLogicalPartitions(testInfo, spec, fastbootSerial, flashImages);
      }

      if (spec.getPostRebootDeviceIntoUserSpace()) {
        // Wait some time after flashing the image.
        sleeper.sleep(STATE_STABILIZATION_WAIT_TIME);
        fastboot.reboot(fastbootSerial);
        initializeDevice(device, testInfo);
        if (androidSystemStateUtil.becomeRoot(deviceId)) {
          androidSystemSettingUtil.setSystemTimeToHost(deviceId);
        }
        // postBootSetup
        androidSystemStateUtil.becomeRoot(deviceId);
      }
    } catch (InterruptedException e) {
      if (quotaAcquired) {
        testInfo
            .log()
            .atWarning()
            .alsoTo(logger)
            .log("Failed to acquire fastboot flash device quota.");
      }
      throw e;
    }
  }

  private void waitForSnapuserd(String deviceId, Duration timeout)
      throws MobileHarnessException, InterruptedException {
    long startTime = InstantSource.system().instant().toEpochMilli();
    while (Instant.now()
        .minusMillis(startTime)
        .isBefore(Instant.ofEpochMilli(timeout.toMillis()))) {
      try {
        String unused = adb.runShell(deviceId, "ps -ef | grep [s]napuserd");
        sleeper.sleep(Duration.ofMillis(2500));
      } catch (MobileHarnessException e) {
        // snapuserd is not running.
        return;
      }
    }
    throw new MobileHarnessException(
        AndroidErrorId.ANDROID_FLASH_GKI_DECORATOR_SNAPUSERD_NOT_STOPPED,
        "snapuserd is still running after timeout.");
  }

  void cacheDevice(String deviceId, long expireTimeMs) {
    deviceCache.cache(
        deviceId, getDevice().getClass().getSimpleName(), Duration.ofMillis(expireTimeMs));
  }

  void invalidateCacheDevice(String deviceId) {
    deviceCache.invalidateCache(deviceId);
  }

  private String findFastbootSerial(TestInfo testInfo, String deviceId, String physicalSerial)
      throws MobileHarnessException, InterruptedException {
    if (!isRemoteProxyDevice(deviceId)) {
      return physicalSerial;
    }

    String fastbootSerial = null;
    List<String> stdoutLines = new ArrayList<>();
    Command command =
        Command.of("pontis", "trackdevices")
            .timeout(Duration.ofSeconds(5))
            .onStdout(LineCallback.does(stdoutLines::add))
            .redirectStderr(false);
    try {
      CommandResult unusedResult = commandExecutor.exec(command);
    } catch (CommandTimeoutException e) {
      // Process killed after timeout, normal behavior.
      for (int i = 0; i + 2 < stdoutLines.size(); i += 3) {
        String label = stdoutLines.get(i).trim();
        String serial = stdoutLines.get(i + 1).trim(); // physical serial
        String address = stdoutLines.get(i + 2).trim();
        if (serial.equals(physicalSerial) && label.contains("fastboot")) {
          testInfo.log().atInfo().alsoTo(logger).log("  Device address: %s", address);
          Matcher matcher = ADDRESS_PATTERN.matcher(address);
          if (matcher.matches()) {
            fastbootSerial = "tcp:127.0.0.1:" + matcher.group(1);
            testInfo.log().atInfo().alsoTo(logger).log("  Fastboot serial: %s", fastbootSerial);
            break;
          }
        }
      }
    } catch (CommandException e) {
      testInfo
          .log()
          .atWarning()
          .alsoTo(logger)
          .withCause(e)
          .log("Failed to start pontis trackdevices process");
    }
    if (fastbootSerial == null) {
      throw new MobileHarnessException(
          AndroidErrorId.ANDROID_FLASH_GKI_DECORATOR_FASTBOOT_SERIAL_NOT_FOUND,
          "Failed to find fastboot serial for device " + physicalSerial);
    }
    return fastbootSerial;
  }

  private static boolean isRemoteProxyDevice(String deviceId) {
    return deviceId.contains("localhost") || deviceId.contains("127.0.0.1");
  }

  private boolean isInFastbootdState(String fastbootSerial)
      throws MobileHarnessException, InterruptedException {
    String output = fastboot.getVar(fastbootSerial, FastbootProperty.IS_USERSPACE).trim();
    return output.contains("yes");
  }

  private void initializeDevice(Device device, TestInfo testInfo)
      throws MobileHarnessException, InterruptedException {
    deviceInitializationStep.initializeDevice(
        device,
        testInfo,
        /* skipUpdateDevicePropertiesAndDimensions= */ false,
        /* skipCacheDevice= */ true,
        InitializationArgs.builder().setSkipSetupWizard(true).build());
  }

  private void flashLogicalPartitions(
      TestInfo testInfo,
      AndroidFlashGkiDecoratorSpec spec,
      String fastbootSerial,
      FlashImages flashImages)
      throws MobileHarnessException, InterruptedException {
    List<String> additionalFastbootdCommands = spec.getAdditionalFastbootdCommandList();
    if (flashImages.vendorDlkmImage().isEmpty()
        && flashImages.systemDlkmImage().isEmpty()
        && additionalFastbootdCommands.isEmpty()) {
      return;
    }

    if (flashImages.vendorDlkmImage().isPresent()) {
      if (spec.getSupportFastbootd() && !isInFastbootdState(fastbootSerial)) {
        String unused = executeFastbootCommand(testInfo, fastbootSerial, "reboot", "fastboot");
      }
      String unused =
          executeFastbootCommand(
              testInfo,
              fastbootSerial,
              "flash",
              "vendor_dlkm",
              flashImages.vendorDlkmImage().get().getPath());
    }
    if (flashImages.systemDlkmImage().isPresent()) {
      if (spec.getSupportFastbootd() && !isInFastbootdState(fastbootSerial)) {
        String unused = executeFastbootCommand(testInfo, fastbootSerial, "reboot", "fastboot");
      }
      String unused =
          executeFastbootCommand(
              testInfo,
              fastbootSerial,
              "flash",
              "system_dlkm",
              flashImages.systemDlkmImage().get().getPath());
    }

    // Run additional fastbootd commands.
    if (!additionalFastbootdCommands.isEmpty()) {
      if (spec.getSupportFastbootd() && !isInFastbootdState(fastbootSerial)) {
        String unused = executeFastbootCommand(testInfo, fastbootSerial, "reboot", "fastboot");
      }
      for (String cmd : additionalFastbootdCommands) {
        cmd = cmd.trim();
        if (cmd.isEmpty()) {
          continue;
        }
        try {
          String unused2 = executeFastbootCommand(testInfo, fastbootSerial, cmd.split("\\s+"));
        } catch (MobileHarnessException e) {
          testInfo
              .log()
              .atWarning()
              .alsoTo(logger)
              .withCause(e)
              .log("fastbootd command %s is not supported.", cmd);
        }
      }
    }

    String unused2 = executeFastbootCommand(testInfo, fastbootSerial, "reboot", "bootloader");
    // Wait for device to show in pontis.
    sleeper.sleep(Duration.ofSeconds(10));
  }

  @VisibleForTesting
  File getRequestedFile(TestInfo testInfo, String requestedFileName, File sourceFile)
      throws MobileHarnessException, InterruptedException {
    validateRequestedFileName(requestedFileName, sourceFile);
    Path requestedFilePath;

    if (sourceFile.getName().toLowerCase(Locale.ROOT).endsWith(".zip")) {
      Path normalizedSourceFile = sourceFile.toPath().toAbsolutePath().normalize();
      Path destDirPath = getZipExtractDir(testInfo, sourceFile);
      requestedFilePath = resolveContainedPath(destDirPath, requestedFileName, sourceFile);
      if (!extractedZipDirs.contains(destDirPath)) {
        localFileUtil.prepareDir(destDirPath);
        localFileUtil.unzipFile(normalizedSourceFile, destDirPath);
        extractedZipDirs.add(destDirPath);
      }
      validatePathWithinBaseDir(destDirPath, requestedFilePath, sourceFile);
      if (!localFileUtil.isFileExist(requestedFilePath)) {
        requestedFilePath =
            findMatchingFileInDir(destDirPath, requestedFileName, "zip archive", sourceFile);
      }
    } else if (localFileUtil.isDirExist(sourceFile.getPath())) {
      Path exactPath = resolveContainedPath(sourceFile.toPath(), requestedFileName, sourceFile);
      if (localFileUtil.isFileExist(exactPath)) {
        requestedFilePath = exactPath;
      } else {
        requestedFilePath =
            findMatchingFileInDir(sourceFile.toPath(), requestedFileName, "directory", sourceFile);
      }
    } else {
      requestedFilePath = sourceFile.toPath();
    }
    if (requestedFilePath == null || !localFileUtil.isFileExist(requestedFilePath)) {
      throw new MobileHarnessException(
          AndroidErrorId.ANDROID_FLASH_GKI_DECORATOR_FILE_NOT_FOUND,
          String.format(
              "Requested file with file_name %s does not exist in provided %s.",
              requestedFileName, sourceFile.getPath()));
    }
    return requestedFilePath.toFile();
  }

  private static Path getZipExtractDir(TestInfo testInfo, File sourceFile)
      throws MobileHarnessException {
    String normalizedSourcePath = sourceFile.toPath().toAbsolutePath().normalize().toString();
    byte[] digest;
    try {
      digest = MessageDigest.getInstance("SHA-256").digest(normalizedSourcePath.getBytes(UTF_8));
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException("SHA-256 algorithm is not available", e);
    }
    String hashPrefix = HexFormat.of().formatHex(digest, /* fromIndex= */ 0, /* toIndex= */ 8);
    return Path.of(testInfo.getTmpFileDir())
        .resolve(sourceFile.getName() + "_" + hashPrefix + "_zip");
  }

  private static void validateRequestedFileName(String requestedFileName, @Nullable File sourceFile)
      throws MobileHarnessException {
    if (isNullOrEmpty(requestedFileName)
        || requestedFileName.trim().isEmpty()
        || requestedFileName.startsWith("/")
        || requestedFileName.startsWith("\\")
        || requestedFileName.equals(".")
        || containsParentTraversalSegment(requestedFileName)) {
      throw new PathContainmentException(
          formatInvalidRequestedFileNameMessage(requestedFileName, sourceFile));
    }
    try {
      Path requestedPath = Path.of(requestedFileName);
      if (requestedPath.isAbsolute()) {
        throw new PathContainmentException(
            formatInvalidRequestedFileNameMessage(requestedFileName, sourceFile));
      }
      for (Path segment : requestedPath) {
        String segmentName = segment.toString();
        if (segmentName.equals(".") || segmentName.equals("..")) {
          throw new PathContainmentException(
              formatInvalidRequestedFileNameMessage(requestedFileName, sourceFile));
        }
      }
    } catch (InvalidPathException e) {
      throw new PathContainmentException(
          formatInvalidRequestedFileNameMessage(requestedFileName, sourceFile), e);
    }
  }

  private static boolean containsParentTraversalSegment(String requestedFileName) {
    int idx = requestedFileName.indexOf("..");
    while (idx >= 0) {
      boolean leftBounded =
          idx == 0
              || requestedFileName.charAt(idx - 1) == '/'
              || requestedFileName.charAt(idx - 1) == '\\';
      int afterIdx = idx + 2;
      boolean rightBounded =
          afterIdx == requestedFileName.length()
              || requestedFileName.charAt(afterIdx) == '/'
              || requestedFileName.charAt(afterIdx) == '\\';
      if (leftBounded && rightBounded) {
        return true;
      }
      idx = requestedFileName.indexOf("..", idx + 1);
    }
    return false;
  }

  private static String formatInvalidRequestedFileNameMessage(
      String requestedFileName, @Nullable File sourceFile) {
    return sourceFile != null
        ? String.format(
            "Invalid requested file name '%s' for source '%s'.",
            requestedFileName, sourceFile.getPath())
        : String.format("Invalid requested file name '%s'.", requestedFileName);
  }

  private static Path resolveContainedPath(Path baseDir, String requestedFileName, File sourceFile)
      throws MobileHarnessException {
    validateRequestedFileName(requestedFileName, sourceFile);
    Path candidate = baseDir.resolve(requestedFileName);
    validatePathWithinBaseDir(baseDir, candidate, sourceFile);
    return candidate.normalize();
  }

  private static void validatePathWithinBaseDir(Path baseDir, Path candidate, File sourceFile)
      throws MobileHarnessException {
    Path normalizedBaseDir = baseDir.toAbsolutePath().normalize();
    Path normalizedCandidate = candidate.toAbsolutePath().normalize();
    if (!normalizedCandidate.startsWith(normalizedBaseDir)
        || normalizedCandidate.equals(normalizedBaseDir)) {
      throw new PathContainmentException(
          String.format(
              "Requested file '%s' escapes base directory '%s' for source '%s'.",
              candidate, normalizedBaseDir, sourceFile.getPath()));
    }
    if (Files.exists(baseDir, LinkOption.NOFOLLOW_LINKS)) {
      try {
        Path realBaseDir = baseDir.toRealPath();
        Path current = normalizedBaseDir;
        for (Path segment : normalizedBaseDir.relativize(normalizedCandidate)) {
          current = current.resolve(segment);
          if (Files.isSymbolicLink(current)) {
            Path realCurrent = current.toRealPath();
            if (!realCurrent.startsWith(realBaseDir)) {
              throw new PathContainmentException(
                  String.format(
                      "Requested file '%s' traverses symbolic link '%s' outside base directory"
                          + " '%s' for source '%s'.",
                      candidate, current, realBaseDir, sourceFile.getPath()));
            }
          }
        }
        if (Files.exists(candidate, LinkOption.NOFOLLOW_LINKS)) {
          Path realCandidate = candidate.toRealPath();
          if (!realCandidate.startsWith(realBaseDir) || realCandidate.equals(realBaseDir)) {
            throw new PathContainmentException(
                String.format(
                    "Requested file '%s' resolves outside base directory '%s' for source '%s'.",
                    candidate, realBaseDir, sourceFile.getPath()));
          }
        }
      } catch (PathContainmentException e) {
        throw e;
      } catch (IOException e) {
        throw new PathContainmentException(
            String.format(
                "Failed to resolve real path for '%s' within base directory '%s' for source"
                    + " '%s'.",
                candidate, baseDir, sourceFile.getPath()),
            e);
      }
    }
  }

  private Path findMatchingFileInDir(
      Path searchDir, String requestedFileName, String sourceType, File sourceFile)
      throws MobileHarnessException {
    validateRequestedFileName(requestedFileName, sourceFile);
    boolean matchRelativePath = requestedFileName.contains("/");
    String patternString =
        matchRelativePath ? requestedFileName : new File(requestedFileName).getName();
    Pattern pattern;
    try {
      pattern = Pattern.compile(patternString);
    } catch (PatternSyntaxException e) {
      throw new MobileHarnessException(
          AndroidErrorId.ANDROID_FLASH_GKI_DECORATOR_FILE_NOT_FOUND,
          String.format(
              "Invalid regex pattern '%s' when searching %s '%s'.",
              patternString, sourceType, sourceFile.getPath()),
          e);
    }
    Path normalizedSearchDir = searchDir.toAbsolutePath().normalize();
    List<Path> foundPaths =
        localFileUtil.listFilePaths(
            searchDir,
            /* recursively= */ true,
            path -> {
              Path normalizedFile = path.toAbsolutePath().normalize();
              if (!normalizedFile.startsWith(normalizedSearchDir)) {
                return false;
              }
              String candidate =
                  matchRelativePath
                      ? normalizedSearchDir
                          .relativize(normalizedFile)
                          .toString()
                          .replace(File.separatorChar, '/')
                      : Optional.ofNullable(path.getFileName()).map(Path::toString).orElse("");
              return pattern.matcher(candidate).matches();
            });
    if (foundPaths.isEmpty()) {
      throw new MobileHarnessException(
          AndroidErrorId.ANDROID_FLASH_GKI_DECORATOR_FILE_NOT_FOUND,
          String.format(
              "Could not find any file matching regex '%s' within %s '%s'",
              patternString, sourceType, sourceFile.getPath()));
    }
    ImmutableList<Path> sortedPaths =
        foundPaths.stream()
            .sorted(
                Comparator.comparing(p ->
                    normalizedSearchDir
                        .relativize(p.toAbsolutePath().normalize())
                        .toString()
                        .replace(File.separatorChar, '/')))
            .collect(ImmutableList.toImmutableList());
    for (Path foundPath : sortedPaths) {
      validatePathWithinBaseDir(searchDir, foundPath, sourceFile);
    }
    return sortedPaths.get(0);
  }

  @VisibleForTesting
  CommandResult executeHostCommand(TestInfo testInfo, String executable, String... args)
      throws MobileHarnessException, InterruptedException {
    checkArgument(!isNullOrEmpty(executable), "executable must not be empty");
    ImmutableList<String> commandArgs =
        ImmutableList.<String>builder().add(executable).add(args).build();
    String commandString = String.join(" ", commandArgs);
    Command command = Command.of(commandArgs).timeout(Duration.ofMinutes(5)).redirectStderr(false);
    try {
      CommandResult result = commandExecutor.exec(command);
      testInfo
          .log()
          .atInfo()
          .alsoTo(logger)
          .log(
              "Command %s finished successfully, stdout = [%s].",
              commandString, nullToEmpty(result.stdout()).trim());
      return result;
    } catch (CommandFailureException e) {
      CommandResult result = e.result();
      throw new MobileHarnessException(
          AndroidErrorId.ANDROID_FLASH_GKI_DECORATOR_EXECUTE_HOST_COMMAND_ERROR,
          String.format(
              "Command %s failed, stdout = [%s], stderr = [%s].",
              commandString,
              nullToEmpty(result.stdout()).trim(),
              nullToEmpty(result.stderr()).trim()),
          e);
    } catch (CommandException e) {
      throw new MobileHarnessException(
          AndroidErrorId.ANDROID_FLASH_GKI_DECORATOR_EXECUTE_HOST_COMMAND_ERROR,
          String.format("Command %s failed.", commandString),
          e);
    }
  }

  private String executeFastbootCommand(TestInfo testInfo, String fastbootSerial, String... cmdArgs)
      throws MobileHarnessException, InterruptedException {
    List<String> fastbootCmdArgs = new ArrayList<>();
    if (cmdArgs[0].equals("flash")) {
      fastbootCmdArgs.addAll(flashOptions);
    }
    Collections.addAll(fastbootCmdArgs, cmdArgs);
    testInfo
        .log()
        .atInfo()
        .alsoTo(logger)
        .log(
            "Executing fastboot command: %s on %s",
            String.join(" ", fastbootCmdArgs), fastbootSerial);
    String output =
        fastboot.runWithRetry(
            fastbootSerial,
            fastbootCmdArgs.toArray(new String[0]),
            /* timeout= */ Duration.ofMinutes(10),
            false);
    if (output.contains("FAILED")) {
      throw new MobileHarnessException(
          AndroidErrorId.ANDROID_FLASH_GKI_DECORATOR_EXECUTE_FASTBOOT_COMMAND_ERROR,
          String.format("Fastboot return 0 but output indicates failure: %s", output));
    }
    return output;
  }
}
