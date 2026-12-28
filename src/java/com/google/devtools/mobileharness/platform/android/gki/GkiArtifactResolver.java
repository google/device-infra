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
import static java.util.Comparator.comparing;

import com.google.devtools.mobileharness.api.model.error.AndroidErrorId;
import com.google.devtools.mobileharness.api.model.error.BasicErrorId;
import com.google.devtools.mobileharness.api.model.error.MobileHarnessException;
import com.google.devtools.mobileharness.shared.util.file.local.LocalFileUtil;
import com.google.devtools.mobileharness.shared.util.path.PathValidator;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * Resolves and validates artifact files from plain files, directories, or zip archives.
 *
 * <p>Instances are not thread-safe and cache both full-archive extractions and selective per-entry
 * zip extractions per source archive for their lifetime (the first {@code tmpFileDir} used wins).
 */
public final class GkiArtifactResolver {

  /** Returns whether {@code sourceFile} has a {@code .zip} filename suffix (case-insensitive). */
  private static boolean isZipFile(File sourceFile) {
    return sourceFile.getName().toLowerCase(Locale.ROOT).endsWith(".zip");
  }

  private final LocalFileUtil localFileUtil;
  private final Map<Path, Path> extractedZipDirs = new HashMap<>();
  private final Map<Path, Path> selectiveZipExtractDirs = new HashMap<>();

  public GkiArtifactResolver(LocalFileUtil localFileUtil) {
    this.localFileUtil = localFileUtil;
  }

  /**
   * Resolves a requested artifact file from a plain file, directory, or zip archive.
   *
   * <p>Contracts:
   *
   * <ul>
   *   <li>If {@code sourceFile} is an existing regular file (neither a {@code .zip} archive nor a
   *       directory), returns {@code sourceFile} as-is and ignores {@code requestedFileName}.
   *   <li>If {@code sourceFile} is a {@code .zip} archive, extracts it under {@code tmpFileDir} at
   *       most once per {@code GkiArtifactResolver} instance and caches the extracted directory.
   *   <li>For zip and directory sources, tries the exact relative path before regex fallback
   *       (matching the normalized relative POSIX path when {@code requestedFileName} contains
   *       {@code '/'}, or the basename otherwise).
   *   <li>Rejects invalid requested file names, escaping paths, and escaping or broken symlinks.
   * </ul>
   */
  public File getRequestedFile(Path tmpFileDir, String requestedFileName, File sourceFile)
      throws MobileHarnessException, InterruptedException {
    return findRequestedFile(tmpFileDir, requestedFileName, sourceFile)
        .orElseThrow(() ->
            new MobileHarnessException(
                AndroidErrorId.ANDROID_GKI_ARTIFACT_NOT_FOUND,
                String.format(
                    "Requested file with file_name %s does not exist in provided %s.",
                    requestedFileName, sourceFile.getPath())));
  }

  private Optional<File> findRequestedFile(
      Path tmpFileDir, String requestedFileName, File sourceFile)
      throws MobileHarnessException, InterruptedException {
    boolean isZip = isZipFile(sourceFile);
    boolean isDir = !isZip && localFileUtil.isDirExist(sourceFile.getAbsolutePath());
    if (!isZip && !isDir) {
      return localFileUtil.isFileExist(sourceFile.toPath())
          ? Optional.of(sourceFile)
          : Optional.empty();
    }
    validateRequestedFileName(requestedFileName, sourceFile);
    Path baseDir = isZip ? extractZipToCachedDir(tmpFileDir, sourceFile) : sourceFile.toPath();
    return findFileInDir(
        baseDir, requestedFileName, isZip ? "zip archive" : "directory", sourceFile);
  }

  /**
   * Resolves a single entry from a {@code .zip} archive or directory without treating a plain
   * regular file as a match.
   *
   * <p>For {@code .zip} archives, extracts only {@code requestedFileName} into a per-archive cached
   * directory under {@code tmpFileDir} (the first {@code tmpFileDir} used wins) and returns empty
   * if the entry is not in the archive. For directories, falls back to exact-then-regex lookup. For
   * regular non-zip files or missing paths, returns empty.
   */
  public Optional<File> findFileInArchiveOrDir(
      Path tmpFileDir, String requestedFileName, File sourceFile)
      throws MobileHarnessException, InterruptedException {
    if (isZipFile(sourceFile)) {
      validateExactZipEntryName(requestedFileName, sourceFile);
      Path normalizedZip = sourceFile.toPath().toAbsolutePath().normalize();
      Path destDirPath = selectiveZipExtractDirs.get(normalizedZip);
      if (destDirPath == null) {
        destDirPath = localFileUtil.createTempDir(tmpFileDir, sourceFile.getName() + "_");
        selectiveZipExtractDirs.put(normalizedZip, destDirPath);
      }
      Optional<Path> existing =
          resolveValidatedExactFileInDir(destDirPath, requestedFileName, sourceFile);
      if (existing.isPresent()) {
        return Optional.of(existing.get().toFile());
      }
      try {
        localFileUtil.unzipFile(
            normalizedZip.toString(), requestedFileName, destDirPath.toString());
      } catch (MobileHarnessException e) {
        if (e.getErrorId() != BasicErrorId.LOCAL_FILE_UNZIP_FILENAME_NOT_MATCHED) {
          throw e;
        }
        return Optional.empty();
      }
      return resolveValidatedExactFileInDir(destDirPath, requestedFileName, sourceFile)
          .map(Path::toFile);
    }
    if (!localFileUtil.isDirExist(sourceFile.getAbsolutePath())) {
      return Optional.empty();
    }
    validateRequestedFileName(requestedFileName, sourceFile);
    return findFileInDir(sourceFile.toPath(), requestedFileName, "directory", sourceFile);
  }

  private Optional<File> findFileInDir(
      Path baseDir, String requestedFileName, String sourceType, File sourceFile)
      throws MobileHarnessException {
    Optional<Path> exact = resolveValidatedExactFileInDir(baseDir, requestedFileName, sourceFile);
    if (exact.isPresent()) {
      return Optional.of(exact.get().toFile());
    }
    return findMatchingFileInDir(baseDir, requestedFileName, sourceType, sourceFile)
        .map(Path::toFile);
  }

  /**
   * Resolves {@code sourceFile} to a directory path for directory or zip sources.
   *
   * <p>Extracts and caches {@code .zip} archives under {@code tmpFileDir} (the first {@code
   * tmpFileDir} used wins), returns existing directories as-is, and returns empty for plain files
   * or missing paths.
   */
  public Optional<Path> resolveSourceDir(Path tmpFileDir, File sourceFile)
      throws MobileHarnessException, InterruptedException {
    if (isZipFile(sourceFile)) {
      return Optional.of(extractZipToCachedDir(tmpFileDir, sourceFile));
    }
    if (localFileUtil.isDirExist(sourceFile.getAbsolutePath())) {
      return Optional.of(sourceFile.toPath());
    }
    return Optional.empty();
  }

  /**
   * Resolves an exact relative file inside {@code baseDir}.
   *
   * <p>Validates {@code requestedFileName} and containment within {@code baseDir}, returns empty
   * when the target is absent or a directory, and uses {@code sourceFile} for error diagnostics
   * only.
   */
  public Optional<Path> resolveExactFileInDir(
      Path baseDir, String requestedFileName, File sourceFile) throws MobileHarnessException {
    validateRequestedFileName(requestedFileName, sourceFile);
    return resolveValidatedExactFileInDir(baseDir, requestedFileName, sourceFile);
  }

  private Optional<Path> resolveValidatedExactFileInDir(
      Path baseDir, String requestedFileName, File sourceFile) throws MobileHarnessException {
    Path exactPath = baseDir.resolve(requestedFileName).normalize();
    validatePathWithinBaseDir(baseDir, exactPath, sourceFile);
    return localFileUtil.isFileExist(exactPath) ? Optional.of(exactPath) : Optional.empty();
  }

  private static void validateExactZipEntryName(String requestedFileName, File sourceFile)
      throws MobileHarnessException {
    validateRequestedFileName(requestedFileName, sourceFile);
    boolean hasDisallowedChar =
        requestedFileName.startsWith("-")
            || requestedFileName
                .chars()
                .anyMatch(ch ->
                    ch == '*'
                        || ch == '?'
                        || ch == '['
                        || ch == ']'
                        || ch == '\\'
                        || Character.isISOControl(ch));
    if (hasDisallowedChar) {
      throw new MobileHarnessException(
          AndroidErrorId.ANDROID_GKI_ARTIFACT_INVALID_NAME,
          String.format(
              "Invalid zip entry name '%s' for source '%s'.",
              requestedFileName, sourceFile.getPath()));
    }
  }

  private static void validateRequestedFileName(String requestedFileName, File sourceFile)
      throws MobileHarnessException {
    String errorMessage =
        String.format(
            "Invalid requested file name '%s' for source '%s'.",
            requestedFileName, sourceFile.getPath());
    if (isNullOrEmpty(requestedFileName)
        || requestedFileName.trim().isEmpty()
        || requestedFileName.startsWith("/")
        || requestedFileName.startsWith("\\")
        || PathValidator.hasDotSegment(requestedFileName)) {
      throw new MobileHarnessException(
          AndroidErrorId.ANDROID_GKI_ARTIFACT_INVALID_NAME, errorMessage);
    }
    try {
      if (Path.of(requestedFileName).isAbsolute()) {
        throw new MobileHarnessException(
            AndroidErrorId.ANDROID_GKI_ARTIFACT_INVALID_NAME, errorMessage);
      }
    } catch (InvalidPathException e) {
      throw new MobileHarnessException(
          AndroidErrorId.ANDROID_GKI_ARTIFACT_INVALID_NAME, errorMessage, e);
    }
  }

  private static void validatePathWithinBaseDir(Path baseDir, Path candidate, File sourceFile)
      throws MobileHarnessException {
    if (!Files.exists(candidate, LinkOption.NOFOLLOW_LINKS)) {
      return;
    }
    try {
      Path realBaseDir = baseDir.toRealPath();
      Path realCandidate = candidate.toRealPath();
      if (!PathValidator.isStrictlyWithin(realBaseDir, realCandidate)) {
        throw new MobileHarnessException(
            AndroidErrorId.ANDROID_GKI_ARTIFACT_PATH_ESCAPE,
            String.format(
                "Requested file '%s' resolves outside base directory '%s' for source '%s'.",
                candidate, realBaseDir, sourceFile.getPath()));
      }
    } catch (IOException e) {
      throw new MobileHarnessException(
          AndroidErrorId.ANDROID_GKI_ARTIFACT_RESOLVE_REAL_PATH_ERROR,
          String.format(
              "Failed to resolve real path for '%s' within base directory '%s' for source '%s'.",
              candidate, baseDir, sourceFile.getPath()),
          e);
    }
  }

  private Path extractZipToCachedDir(Path tmpFileDir, File sourceFile)
      throws MobileHarnessException, InterruptedException {
    Path normalizedSourceFile = sourceFile.toPath().toAbsolutePath().normalize();
    Path destDirPath = extractedZipDirs.get(normalizedSourceFile);
    if (destDirPath == null) {
      destDirPath = localFileUtil.createTempDir(tmpFileDir, sourceFile.getName() + "_");
      localFileUtil.unzipFile(normalizedSourceFile, destDirPath);
      extractedZipDirs.put(normalizedSourceFile, destDirPath);
    }
    return destDirPath;
  }

  private Optional<Path> findMatchingFileInDir(
      Path searchDir, String requestedFileName, String sourceType, File sourceFile)
      throws MobileHarnessException {
    boolean matchRelativePath = requestedFileName.contains("/");
    Pattern pattern;
    try {
      pattern = Pattern.compile(requestedFileName);
    } catch (PatternSyntaxException e) {
      throw new MobileHarnessException(
          AndroidErrorId.ANDROID_GKI_ARTIFACT_INVALID_REGEX,
          String.format(
              "Invalid regex pattern '%s' when searching %s '%s'.",
              requestedFileName, sourceType, sourceFile.getPath()),
          e);
    }
    Path effectiveSearchDir = searchDir;
    if (Files.isSymbolicLink(searchDir)) {
      // Resolve a symlinked search root because LocalFileUtil.listFilePaths walks with
      // Files.walkFileTree without FOLLOW_LINKS and would otherwise not descend into it.
      try {
        effectiveSearchDir = searchDir.toRealPath();
      } catch (IOException e) {
        throw new MobileHarnessException(
            AndroidErrorId.ANDROID_GKI_ARTIFACT_RESOLVE_REAL_PATH_ERROR,
            String.format(
                "Failed to resolve symbolic link search directory '%s' for source '%s'.",
                searchDir, sourceFile.getPath()),
            e);
      }
    }
    Path normalizedSearchDir = effectiveSearchDir.toAbsolutePath().normalize();
    List<Path> foundPaths =
        localFileUtil.listFilePaths(
            effectiveSearchDir,
            /* recursively= */ true,
            path -> {
              String candidate =
                  matchRelativePath
                      ? toUnixRelativePath(normalizedSearchDir, path)
                      : Optional.ofNullable(path.getFileName()).map(Path::toString).orElse("");
              return pattern.matcher(candidate).matches();
            });
    if (foundPaths.isEmpty()) {
      return Optional.empty();
    }
    List<Path> sortedPaths =
        foundPaths.stream()
            .sorted(comparing(path -> toUnixRelativePath(normalizedSearchDir, path)))
            .toList();
    // Sorted order is significant: in-tree non-regular matches (e.g. directory symlinks) are
    // skipped, whereas escaping or broken symlinks reached before the first regular file fail.
    for (Path candidate : sortedPaths) {
      validatePathWithinBaseDir(effectiveSearchDir, candidate, sourceFile);
      if (localFileUtil.isFileExist(candidate)) {
        return Optional.of(candidate);
      }
    }
    return Optional.empty();
  }

  private static String toUnixRelativePath(Path normalizedBaseDir, Path path) {
    return normalizedBaseDir
        .relativize(path.toAbsolutePath().normalize())
        .toString()
        .replace(File.separatorChar, '/');
  }
}
