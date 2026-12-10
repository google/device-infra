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

package com.google.devtools.mobileharness.platform.android.gki;

import static com.google.common.base.Strings.isNullOrEmpty;
import static com.google.common.base.Strings.nullToEmpty;

import com.google.auto.value.AutoValue;
import com.google.common.annotations.VisibleForTesting;
import com.google.common.base.Ascii;
import com.google.common.base.Splitter;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;
import com.google.common.flogger.FluentLogger;
import com.google.devtools.mobileharness.api.model.error.AndroidErrorId;
import com.google.devtools.mobileharness.api.model.error.MobileHarnessException;
import com.google.devtools.mobileharness.shared.util.command.Command;
import com.google.devtools.mobileharness.shared.util.command.CommandException;
import com.google.devtools.mobileharness.shared.util.command.CommandExecutor;
import com.google.devtools.mobileharness.shared.util.command.CommandResult;
import com.google.devtools.mobileharness.shared.util.file.local.LocalFileUtil;
import com.google.errorprone.annotations.CanIgnoreReturnValue;
import com.google.wireless.qa.mobileharness.shared.log.LogCollector;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;
import javax.annotation.Nullable;

/**
 * Resolves AVB metadata, extracts {@code avbtool}, and signs GKI partition images.
 *
 * <p>Instances are not thread-safe and are intended for a single signing run, caching extracted
 * {@code avbtool}, {@code misc_info.txt} properties, and the lazily resolved boot algorithm.
 */
public final class GkiAvbFooterSigner {

  @VisibleForTesting static final String AVB_ADD_HASH_FOOTER = "add_hash_footer";
  @VisibleForTesting static final String AVB_ADD_HASHTREE_FOOTER = "add_hashtree_footer";

  /** AVB footer metadata parsed from {@code misc_info.txt} or {@code avbtool info_image}. */
  @VisibleForTesting
  record AvbImageInfo(
      String footerSubCmd,
      @Nullable String partitionSize,
      ImmutableList<String> footerArgs,
      @Nullable String algorithm,
      @Nullable String keyPath) {
    static final AvbImageInfo EMPTY =
        new AvbImageInfo(AVB_ADD_HASH_FOOTER, null, ImmutableList.of(), null, null);
  }

  /** Immutable inputs controlling AVB metadata lookup and key selection for a signing run. */
  @AutoValue
  public abstract static class AvbSigningConfig {

    public abstract File otaToolsZip();

    public abstract File imageKeyFile();

    @Nullable
    public abstract File miscInfoFile();

    @Nullable
    public abstract File deviceImage();

    @Nullable
    public abstract String bootImgKeyPath();

    @Nullable
    public abstract String bootImgAlgorithm();

    abstract boolean hasExplicitImageKeyFile();

    public static Builder builder() {
      return new AutoValue_GkiAvbFooterSigner_AvbSigningConfig.Builder();
    }

    /** Builder for {@link AvbSigningConfig}. */
    @AutoValue.Builder
    public abstract static class Builder {
      public abstract Builder setOtaToolsZip(File otaToolsZip);

      public abstract Builder setImageKeyFile(File imageKeyFile);

      public abstract Builder setMiscInfoFile(@Nullable File miscInfoFile);

      public abstract Builder setDeviceImage(@Nullable File deviceImage);

      public abstract Builder setBootImgKeyPath(@Nullable String bootImgKeyPath);

      public abstract Builder setBootImgAlgorithm(@Nullable String bootImgAlgorithm);

      abstract Builder setHasExplicitImageKeyFile(boolean hasExplicitImageKeyFile);

      abstract File otaToolsZip();

      abstract Optional<File> imageKeyFile();

      abstract AvbSigningConfig autoBuild();

      public AvbSigningConfig build() {
        if (imageKeyFile().isEmpty()) {
          setImageKeyFile(otaToolsZip());
          setHasExplicitImageKeyFile(false);
        } else {
          setHasExplicitImageKeyFile(true);
        }
        return autoBuild();
      }
    }
  }

  private static final FluentLogger logger = FluentLogger.forEnclosingClass();

  private static final String AVBTOOL = "bin/avbtool";
  private static final String AVB_OPENSSL = "bin/avb_openssl";
  private static final String MISC_INFO_TXT = "misc_info.txt";

  private static final ImmutableSet<String> ALLOWED_AVB_FOOTER_VALUE_FLAGS =
      ImmutableSet.of(
          "--hash_algorithm",
          "--salt",
          "--prop",
          "--rollback_index",
          "--rollback_index_location",
          "--flags",
          "--append_to_release_string",
          "--kernel_cmdline");
  private static final ImmutableSet<String> ALLOWED_AVB_HASHTREE_ONLY_VALUE_FLAGS =
      ImmutableSet.of("--block_size", "--fec_num_roots");
  private static final ImmutableSet<String> ALLOWED_AVB_FOOTER_BOOLEAN_FLAGS =
      ImmutableSet.of(
          "--use_persistent_digest",
          "--do_not_use_ab",
          "--set_hashtree_disabled_flag",
          "--set_verification_disabled_flag");
  private static final ImmutableSet<String> ALLOWED_AVB_HASHTREE_ONLY_BOOLEAN_FLAGS =
      ImmutableSet.of(
          "--do_not_generate_fec",
          "--generate_fec",
          "--setup_as_rootfs_from_kernel",
          "--no_hashtree",
          "--check_at_most_once");
  private static final ImmutableMap<String, String> DEFAULT_KEY_PATHS =
      ImmutableMap.of(
          "RSA2048", "external/avb/test/data/testkey_rsa2048.pem",
          "RSA4096", "external/avb/test/data/testkey_rsa4096.pem",
          "RSA8192", "external/avb/test/data/testkey_rsa8192.pem",
          "MLDSA65", "external/avb/test/data/testkey_mldsa65.pem",
          "MLDSA87", "external/avb/test/data/testkey_mldsa87.pem");
  private static final Pattern WHITESPACE_PATTERN = Pattern.compile("\\s+");
  private static final Pattern LINE_SEPARATOR_PATTERN = Pattern.compile("\\r?\\n");

  @VisibleForTesting
  static ImmutableMap<String, String> parseMiscInfoProperties(List<String> lines) {
    Map<String, String> properties = new LinkedHashMap<>();
    for (String rawLine : lines) {
      String line = rawLine.trim();
      if (line.startsWith("#")) {
        continue;
      }
      int eqIndex = line.indexOf('=');
      if (eqIndex > 0) {
        String key = line.substring(0, eqIndex).trim();
        String value = line.substring(eqIndex + 1).trim();
        // Keep the first matching entry to match Tradefed GkiDeviceFlashPreparer.getValueFromFile.
        properties.putIfAbsent(key, value);
      }
    }
    return ImmutableMap.copyOf(properties);
  }

  @VisibleForTesting
  static AvbImageInfo parseAvbInfoImage(String infoStdout) {
    if (infoStdout.isEmpty()) {
      return AvbImageInfo.EMPTY;
    }
    String footerSubCmd = AVB_ADD_HASH_FOOTER;
    String partitionSize = null;
    ImmutableList.Builder<String> footerArgs = ImmutableList.builder();
    String algorithm = null;
    String rollbackIndex = null;
    for (String rawLine : Splitter.on(LINE_SEPARATOR_PATTERN).split(infoStdout)) {
      String line = rawLine.trim();
      if (line.startsWith("Image size:")) {
        String imageSize = line.substring("Image size:".length()).replace("bytes", "").trim();
        if (!imageSize.isEmpty()) {
          partitionSize = imageSize;
        }
      } else if (line.startsWith("Algorithm:")) {
        String parsedAlgorithm = line.substring("Algorithm:".length()).trim();
        if (!parsedAlgorithm.isEmpty() && !Ascii.equalsIgnoreCase(parsedAlgorithm, "NONE")) {
          algorithm = parsedAlgorithm;
        }
      } else if (line.startsWith("Rollback Index:")) {
        String rollbackIndexValue = line.substring("Rollback Index:".length()).trim();
        if (!rollbackIndexValue.isEmpty() && !rollbackIndexValue.equals("0")) {
          rollbackIndex = rollbackIndexValue;
        }
      } else if (line.startsWith("Hashtree descriptor")) {
        footerSubCmd = AVB_ADD_HASHTREE_FOOTER;
      } else if (line.startsWith("Hash Algorithm:")) {
        String hashAlgorithm = line.substring("Hash Algorithm:".length()).trim();
        if (!hashAlgorithm.isEmpty()) {
          footerArgs.add("--hash_algorithm", hashAlgorithm);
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
            footerArgs.add("--prop", propKey + ":" + propVal);
          }
        }
      }
    }
    if (!isNullOrEmpty(rollbackIndex)) {
      footerArgs.add("--rollback_index", rollbackIndex);
    }
    ImmutableList<String> builtArgs = footerArgs.build();
    logger.atInfo().log(
        "Parsed AVB image info: partitionSize=%s, footerArgs=%s, algorithm=%s",
        partitionSize, builtArgs, algorithm);
    return new AvbImageInfo(footerSubCmd, partitionSize, builtArgs, algorithm, /* keyPath= */ null);
  }

  @VisibleForTesting
  static void validateAvbFooterArgs(List<String> footerArgs, String footerSubCmd)
      throws MobileHarnessException {
    for (int i = 0; i < footerArgs.size(); i++) {
      String token = footerArgs.get(i);
      int eqIndex = token.indexOf('=');
      if (eqIndex >= 0) {
        String flag = token.substring(0, eqIndex);
        String value = token.substring(eqIndex + 1);
        if (!isAllowedAvbFooterValueFlag(flag, footerSubCmd) || value.isEmpty()) {
          throw new MobileHarnessException(
              AndroidErrorId.ANDROID_GKI_AVB_INVALID_FOOTER_ARGS,
              String.format(
                  "Disallowed or malformed AVB %s footer argument: %s", footerSubCmd, token));
        }
        continue;
      }
      if (isAllowedAvbFooterBooleanFlag(token, footerSubCmd)) {
        continue;
      }
      if (isAllowedAvbFooterValueFlag(token, footerSubCmd)) {
        if (i + 1 >= footerArgs.size()) {
          throw new MobileHarnessException(
              AndroidErrorId.ANDROID_GKI_AVB_INVALID_FOOTER_ARGS,
              String.format("Missing value for AVB %s footer argument: %s", footerSubCmd, token));
        }
        String value = footerArgs.get(++i);
        if (value.startsWith("-")) {
          throw new MobileHarnessException(
              AndroidErrorId.ANDROID_GKI_AVB_INVALID_FOOTER_ARGS,
              String.format(
                  "Malformed value %s for AVB %s footer argument: %s", value, footerSubCmd, token));
        }
        continue;
      }
      throw new MobileHarnessException(
          AndroidErrorId.ANDROID_GKI_AVB_INVALID_FOOTER_ARGS,
          String.format("Disallowed AVB %s footer argument: %s", footerSubCmd, token));
    }
  }

  private static boolean isAllowedAvbFooterValueFlag(String flag, String footerSubCmd) {
    return ALLOWED_AVB_FOOTER_VALUE_FLAGS.contains(flag)
        || (footerSubCmd.equals(AVB_ADD_HASHTREE_FOOTER)
            && ALLOWED_AVB_HASHTREE_ONLY_VALUE_FLAGS.contains(flag));
  }

  private static boolean isAllowedAvbFooterBooleanFlag(String flag, String footerSubCmd) {
    return ALLOWED_AVB_FOOTER_BOOLEAN_FLAGS.contains(flag)
        || (footerSubCmd.equals(AVB_ADD_HASHTREE_FOOTER)
            && ALLOWED_AVB_HASHTREE_ONLY_BOOLEAN_FLAGS.contains(flag));
  }

  private final CommandExecutor commandExecutor;
  private final LocalFileUtil localFileUtil;
  private final GkiArtifactResolver artifactResolver;
  private final AvbSigningConfig config;

  @Nullable private File cachedAvbtool;
  @Nullable private String cachedBootImgAlgorithm;
  @Nullable private ImmutableMap<String, String> cachedMiscInfoProperties;

  public GkiAvbFooterSigner(
      CommandExecutor commandExecutor,
      LocalFileUtil localFileUtil,
      GkiArtifactResolver artifactResolver,
      AvbSigningConfig config) {
    this.commandExecutor = commandExecutor;
    this.localFileUtil = localFileUtil;
    this.artifactResolver = artifactResolver;
    this.config = config;
  }

  /**
   * Signs each partition image in {@code partitionImages} and returns a map of the signed files.
   */
  public ImmutableMap<String, File> addHashFooters(
      Path tmpFileDir, Map<String, File> partitionImages, LogCollector<?> log)
      throws MobileHarnessException, InterruptedException {
    log.atInfo().alsoTo(logger).log("Adding hash footer to images");
    if (config.miscInfoFile() == null && config.deviceImage() == null) {
      log.atWarning()
          .alsoTo(logger)
          .log(
              "Will not add hash footer since neither %s nor device image is found", MISC_INFO_TXT);
      return ImmutableMap.copyOf(partitionImages);
    }

    ImmutableMap.Builder<String, File> updatedImages = ImmutableMap.builder();
    for (Map.Entry<String, File> entry : partitionImages.entrySet()) {
      updatedImages.put(
          entry.getKey(), addAvbFooterToImage(tmpFileDir, entry.getKey(), entry.getValue(), log));
    }
    return updatedImages.buildOrThrow();
  }

  /**
   * Adds an AVB hash or hashtree footer to a writable per-run copy of {@code imageFile}, or returns
   * {@code imageFile} unchanged if required metadata is absent.
   */
  private File addAvbFooterToImage(
      Path tmpFileDir, String partitionName, File imageFile, LogCollector<?> log)
      throws MobileHarnessException, InterruptedException {
    AvbImageInfo avbInfo = readAvbFooterInfo(tmpFileDir, partitionName, log);
    String algorithm = avbInfo.algorithm();
    String metadataKeyPath = avbInfo.keyPath();
    if (partitionName.equals("boot")) {
      if (!isNullOrEmpty(config.bootImgAlgorithm())) {
        if (!config.bootImgAlgorithm().equals(algorithm)) {
          metadataKeyPath = null;
        }
        algorithm = config.bootImgAlgorithm();
      } else {
        cachedBootImgAlgorithm = nullToEmpty(algorithm);
      }
    }

    if (avbInfo.footerArgs().isEmpty()) {
      log.atWarning()
          .alsoTo(logger)
          .log(
              "Will not add footer to %s since footer args are not found in %s or device image",
              partitionName, MISC_INFO_TXT);
      return imageFile;
    }
    if (isNullOrEmpty(avbInfo.partitionSize())
        && !avbInfo.footerSubCmd().equals(AVB_ADD_HASHTREE_FOOTER)) {
      log.atWarning()
          .alsoTo(logger)
          .log(
              "Will not add %s to %s since %s_size is not found in %s or device image",
              avbInfo.footerSubCmd(), partitionName, partitionName, MISC_INFO_TXT);
      return imageFile;
    }

    validateAvbFooterArgs(avbInfo.footerArgs(), avbInfo.footerSubCmd());
    String resolvedKeyPath =
        resolveAvbKeyPath(tmpFileDir, partitionName, algorithm, metadataKeyPath, log);

    File writableImage = prepareWritableImageCopy(tmpFileDir, imageFile, partitionName);
    List<String> cmdArgs = new ArrayList<>();
    cmdArgs.add(avbInfo.footerSubCmd());
    if (avbInfo.footerSubCmd().equals(AVB_ADD_HASHTREE_FOOTER)) {
      cmdArgs.add("--do_not_generate_fec");
    }
    cmdArgs.add("--image");
    cmdArgs.add(writableImage.getAbsolutePath());
    if (!avbInfo.footerSubCmd().equals(AVB_ADD_HASHTREE_FOOTER)) {
      cmdArgs.add("--partition_size");
      cmdArgs.add(avbInfo.partitionSize());
    }
    cmdArgs.add("--partition_name");
    cmdArgs.add(partitionName);
    cmdArgs.addAll(avbInfo.footerArgs());
    if (!isNullOrEmpty(resolvedKeyPath)) {
      cmdArgs.add("--algorithm");
      cmdArgs.add(algorithm);
      cmdArgs.add("--key");
      cmdArgs.add(resolvedKeyPath);
    }
    executeAvbtool(ensureAvbtool(tmpFileDir, log), log, cmdArgs);
    return writableImage;
  }

  /** Extracts {@code bin/avbtool} (and sibling {@code bin/avb_openssl} when present). */
  @VisibleForTesting
  File extractAvbtool(Path tmpFileDir, File otaToolsZip, LogCollector<?> log)
      throws MobileHarnessException, InterruptedException {
    File avbtool = artifactResolver.getRequestedFile(tmpFileDir, AVBTOOL, otaToolsZip);
    avbtool.setExecutable(/* executable= */ true, /* ownerOnly= */ true);
    Optional<Path> otaToolsDir = artifactResolver.resolveSourceDir(tmpFileDir, otaToolsZip);
    if (otaToolsDir.isEmpty()) {
      return avbtool;
    }
    // avbtool invokes bin/avb_openssl when present, whereas older otatools.zip archives omit it.
    // Only inspect that exact path; escaping or broken symlinks fail hard.
    Optional<Path> avbOpensslPath =
        artifactResolver.resolveExactFileInDir(otaToolsDir.get(), AVB_OPENSSL, otaToolsZip);
    if (avbOpensslPath.isPresent()) {
      avbOpensslPath.get().toFile().setExecutable(/* executable= */ true, /* ownerOnly= */ true);
    } else {
      log.atWarning()
          .alsoTo(logger)
          .log(
              "Could not find %s in %s; avbtool will fall back to system openssl.",
              AVB_OPENSSL, otaToolsZip.getName());
    }
    return avbtool;
  }

  /** Always copies {@code imageFile} into {@code tmpFileDir} so cached inputs are never mutated. */
  private File prepareWritableImageCopy(Path tmpFileDir, File imageFile, String partitionName)
      throws MobileHarnessException, InterruptedException {
    Path imagePath = imageFile.toPath();
    Path sourcePath = imagePath;
    if (Files.isSymbolicLink(imagePath)) {
      try {
        sourcePath = imagePath.toRealPath();
      } catch (IOException e) {
        throw new MobileHarnessException(
            AndroidErrorId.ANDROID_GKI_ARTIFACT_NOT_FOUND,
            String.format("Failed to resolve symlinked image %s.", imagePath),
            e);
      }
    }
    if (!localFileUtil.isFileExist(sourcePath)) {
      throw new MobileHarnessException(
          AndroidErrorId.ANDROID_GKI_ARTIFACT_NOT_FOUND,
          String.format("Image file %s does not exist.", imagePath));
    }
    Path copiedPath = localFileUtil.createTempFile(tmpFileDir, partitionName + "_", ".img");
    localFileUtil.copyFileOrDir(sourcePath, copiedPath);
    File copiedFile = copiedPath.toFile();
    copiedFile.setWritable(/* writable= */ true, /* ownerOnly= */ true);
    return copiedFile;
  }

  private AvbImageInfo readAvbFooterInfoFromInfoFile(String partitionName, LogCollector<?> log) {
    ImmutableMap<String, String> properties = getMiscInfoProperties(log);
    String hashtreeEnable = properties.get(String.format("avb_%s_hashtree_enable", partitionName));
    String footerSubCmd =
        hashtreeEnable != null && Ascii.equalsIgnoreCase(hashtreeEnable, "true")
            ? AVB_ADD_HASHTREE_FOOTER
            : AVB_ADD_HASH_FOOTER;
    String footerArgsKey = String.format("avb_%s_%s_args", partitionName, footerSubCmd);
    String rawFooterArgs = properties.get(footerArgsKey);
    ImmutableList<String> footerArgs =
        isNullOrEmpty(rawFooterArgs)
            ? ImmutableList.of()
            : ImmutableList.copyOf(
                Splitter.on(WHITESPACE_PATTERN).omitEmptyStrings().splitToList(rawFooterArgs));
    return new AvbImageInfo(
        footerSubCmd,
        properties.get(partitionName + "_size"),
        footerArgs,
        properties.get(String.format("avb_%s_algorithm", partitionName)),
        properties.get(String.format("avb_%s_key_path", partitionName)));
  }

  @VisibleForTesting
  @Nullable
  String resolveAvbKeyPath(
      Path tmpFileDir,
      String partitionName,
      @Nullable String algorithm,
      @Nullable String metadataKeyPath,
      LogCollector<?> log)
      throws MobileHarnessException, InterruptedException {
    if (isNullOrEmpty(algorithm) || Ascii.equalsIgnoreCase(algorithm, "NONE")) {
      return null;
    }
    String keyPath = metadataKeyPath;
    boolean explicitKeyOverride = false;
    if (!isNullOrEmpty(config.bootImgKeyPath())
        && (partitionName.equals("boot")
            || algorithm.equals(getBootImgAlgorithm(tmpFileDir, log)))) {
      keyPath = config.bootImgKeyPath();
      explicitKeyOverride = true;
    } else if (isNullOrEmpty(keyPath)) {
      keyPath = findDefaultKeyPath(algorithm);
    }
    if (isNullOrEmpty(keyPath)) {
      return null;
    }
    Optional<File> found;
    try {
      Optional<Path> imageKeyDir =
          artifactResolver.resolveSourceDir(tmpFileDir, config.imageKeyFile());
      if (imageKeyDir.isPresent()) {
        found =
            artifactResolver
                .resolveExactFileInDir(imageKeyDir.get(), keyPath, config.imageKeyFile())
                .map(Path::toFile);
      } else if (config.hasExplicitImageKeyFile()) {
        if (!localFileUtil.isFileExist(config.imageKeyFile().toPath())) {
          throw new MobileHarnessException(
              AndroidErrorId.ANDROID_GKI_ARTIFACT_NOT_FOUND,
              String.format(
                  "Explicit image_key_file %s does not exist.", config.imageKeyFile().getPath()));
        }
        found = Optional.of(config.imageKeyFile());
      } else {
        found = Optional.empty();
      }
    } catch (MobileHarnessException e) {
      if (!explicitKeyOverride
          && e.getErrorId() == AndroidErrorId.ANDROID_GKI_ARTIFACT_INVALID_NAME) {
        log.atWarning()
            .alsoTo(logger)
            .withCause(e)
            .log(
                "Ignoring invalid signing key path %s from metadata for %s.",
                keyPath, partitionName);
        return null;
      }
      throw e;
    }
    if (found.isPresent()) {
      return found.get().getAbsolutePath();
    }
    if (explicitKeyOverride) {
      throw new MobileHarnessException(
          AndroidErrorId.ANDROID_GKI_ARTIFACT_NOT_FOUND,
          String.format(
              "Could not find explicit signing key %s in %s.", keyPath, config.imageKeyFile()));
    }
    log.atWarning()
        .alsoTo(logger)
        .log("Could not find signing key %s in %s.", keyPath, config.imageKeyFile());
    return null;
  }

  @Nullable
  private static String findDefaultKeyPath(String algorithm) {
    for (Map.Entry<String, String> entry : DEFAULT_KEY_PATHS.entrySet()) {
      if (algorithm.contains(entry.getKey())) {
        return entry.getValue();
      }
    }
    return null;
  }

  private File ensureAvbtool(Path tmpFileDir, LogCollector<?> log)
      throws MobileHarnessException, InterruptedException {
    if (cachedAvbtool == null) {
      cachedAvbtool = extractAvbtool(tmpFileDir, config.otaToolsZip(), log);
    }
    return cachedAvbtool;
  }

  private AvbImageInfo readAvbFooterInfo(Path tmpFileDir, String partitionName, LogCollector<?> log)
      throws MobileHarnessException, InterruptedException {
    if (config.miscInfoFile() != null) {
      return readAvbFooterInfoFromInfoFile(partitionName, log);
    }
    return readAvbFooterInfoFromDeviceImage(tmpFileDir, partitionName, log);
  }

  private AvbImageInfo readAvbFooterInfoFromDeviceImage(
      Path tmpFileDir, String partitionName, LogCollector<?> log)
      throws MobileHarnessException, InterruptedException {
    String fileName = partitionName + ".img";
    Optional<File> devicePartitionImg =
        artifactResolver.findFileInArchiveOrDir(tmpFileDir, fileName, config.deviceImage());
    if (devicePartitionImg.isEmpty()) {
      log.atWarning()
          .alsoTo(logger)
          .log(
              "Could not find %s in device build image %s.",
              fileName, config.deviceImage().getPath());
      return AvbImageInfo.EMPTY;
    }
    return inspectDeviceAvbImageInfo(ensureAvbtool(tmpFileDir, log), devicePartitionImg.get(), log);
  }

  private String getBootImgAlgorithm(Path tmpFileDir, LogCollector<?> log)
      throws MobileHarnessException, InterruptedException {
    if (!isNullOrEmpty(config.bootImgAlgorithm())) {
      return config.bootImgAlgorithm();
    }
    if (cachedBootImgAlgorithm == null) {
      cachedBootImgAlgorithm = nullToEmpty(readAvbFooterInfo(tmpFileDir, "boot", log).algorithm());
    }
    return cachedBootImgAlgorithm;
  }

  private AvbImageInfo inspectDeviceAvbImageInfo(
      File avbtool, File devicePartitionImg, LogCollector<?> log) throws InterruptedException {
    try {
      CommandResult infoResult =
          executeAvbtool(
              avbtool,
              log,
              ImmutableList.of("info_image", "--image", devicePartitionImg.getAbsolutePath()));
      return parseAvbInfoImage(infoResult.stdout());
    } catch (MobileHarnessException e) {
      log.atWarning()
          .alsoTo(logger)
          .withCause(e.getCause())
          .log("Failed to get AVB info from %s.", devicePartitionImg.getName());
      return AvbImageInfo.EMPTY;
    }
  }

  private ImmutableMap<String, String> getMiscInfoProperties(LogCollector<?> log) {
    if (cachedMiscInfoProperties != null) {
      return cachedMiscInfoProperties;
    }
    File file = config.miscInfoFile();
    if (!localFileUtil.isFileExist(file.toPath())) {
      log.atWarning()
          .alsoTo(logger)
          .log(
              "%s file %s does not exist; skipping AVB footer signing.",
              MISC_INFO_TXT, file.getAbsolutePath());
      cachedMiscInfoProperties = ImmutableMap.of();
      return cachedMiscInfoProperties;
    }
    try {
      cachedMiscInfoProperties =
          parseMiscInfoProperties(localFileUtil.readLineListFromFile(file.getPath()));
    } catch (MobileHarnessException e) {
      log.atWarning()
          .alsoTo(logger)
          .log(
              "Failed to read properties from file %s: %s", file.getAbsolutePath(), e.getMessage());
      cachedMiscInfoProperties = ImmutableMap.of();
    }
    return cachedMiscInfoProperties;
  }

  @CanIgnoreReturnValue
  private CommandResult executeAvbtool(File avbtool, LogCollector<?> log, List<String> args)
      throws MobileHarnessException, InterruptedException {
    Command command =
        Command.of(avbtool.getAbsolutePath(), args)
            .timeout(Duration.ofMinutes(5))
            .redirectStderr(false);
    try {
      CommandResult result = commandExecutor.exec(command);
      log.atInfo()
          .alsoTo(logger)
          .log("Command %s finished successfully, stdout = [%s].", command, result.stdout().trim());
      return result;
    } catch (CommandException e) {
      throw new MobileHarnessException(
          AndroidErrorId.ANDROID_GKI_AVB_TOOL_COMMAND_ERROR,
          String.format("Command %s failed.", command),
          e);
    }
  }
}
