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

package com.google.devtools.mobileharness.shared.util.comm.filetransfer.cloud.rpc.service;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static java.util.concurrent.TimeUnit.MINUTES;

import com.google.common.collect.ImmutableList;
import com.google.common.flogger.FluentLogger;
import com.google.devtools.mobileharness.api.model.error.InfraErrorId;
import com.google.devtools.mobileharness.api.model.error.MobileHarnessException;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.DirectoryIteratorException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashSet;
import java.util.Optional;
import java.util.Set;

/**
 * Path containment and symbolic link validation helpers for {@link CloudFileTransferServiceImpl}.
 */
final class CloudFileTransferPathGuard {

  private static final FluentLogger logger = FluentLogger.forEnclosingClass();

  private static final int MAX_IN_MEMORY_FILE_BYTES = Integer.MAX_VALUE - 9;

  private static final int MAX_SYMLINK_HOPS = 40;

  private record AllowedRoot(Path normalized, Path canonical) {}

  private static final class HopBudget {
    private int remaining;

    private HopBudget(int initial) {
      this.remaining = initial;
    }

    private void consume(String rawPath, Throwable cause) throws MobileHarnessException {
      if (remaining <= 0) {
        throw new MobileHarnessException(
            InfraErrorId.FT_FILE_PATH_ERROR,
            "Failed to resolve symbolic link chain: " + rawPath,
            cause);
      }
      remaining--;
    }
  }

  /** Resolved path together with the canonicalized allowed root directories. */
  record ResolvedPath(Path path, ImmutableList<Path> canonicalRoots) {}

  /** Resolved {@code ListFiles} directory together with the normalized and canonical public dir. */
  record ResolvedPublicDirectory(
      Path directory, Path normalizedPublicDir, Path canonicalPublicDir) {}

  /**
   * Resolves {@code rawPath} for {@code GetFile} or {@code UploadFile}. When {@code
   * enforceContainment} is {@code false}, preserves legacy uncontained path lookup with a warning.
   */
  static ResolvedPath resolveReadPath(
      String rawPath,
      Path publicDir,
      ImmutableList<Path> additionalAllowedReadDirs,
      boolean enforceContainment)
      throws MobileHarnessException {
    if (!enforceContainment) {
      Path parsed = parsePath(rawPath);
      logger.atWarning().atMostEvery(1, MINUTES).log(
          "Skipping path containment check for [%s] because enforcement is disabled", rawPath);
      if (!Files.exists(parsed)) {
        throw new MobileHarnessException(
            InfraErrorId.FT_FILE_NOT_EXIST, "File doesn't exist: " + rawPath);
      }
      return new ResolvedPath(parsed, ImmutableList.of());
    }
    ImmutableList<AllowedRoot> allowedRoots =
        canonicalizeAllowedRoots(publicDir, additionalAllowedReadDirs);
    Path normalized = parseAndCheckLexicallyContained(rawPath, allowedRoots);
    ImmutableList<Path> canonicalRoots = canonicalPaths(allowedRoots);
    Path realPath =
        resolveExistingRealPath(
            normalized,
            allowedRoots,
            canonicalRoots,
            rawPath,
            /* checkMissingEscape= */ true,
            "File doesn't exist: " + rawPath);
    if (!isContainedInAny(realPath, canonicalRoots)) {
      throw new MobileHarnessException(
          InfraErrorId.FT_FILE_PATH_ERROR,
          "Permission denied: path resolves outside allowed directories: " + rawPath);
    }
    return new ResolvedPath(realPath, canonicalRoots);
  }

  /**
   * Fails fast on disallowed paths before scheduling an async upload, while deferring missing files
   * inside allowed directories to the upload task so {@link InfraErrorId#FT_FILE_NOT_EXIST}
   * continues to surface via {@code GetProcessStatus}.
   */
  static void validateReadPathBeforeAsyncUpload(
      String rawPath,
      Path publicDir,
      ImmutableList<Path> additionalAllowedReadDirs,
      boolean enforceContainment)
      throws MobileHarnessException {
    if (!enforceContainment) {
      return;
    }
    ImmutableList<AllowedRoot> allowedRoots =
        canonicalizeAllowedRoots(publicDir, additionalAllowedReadDirs);
    Path normalized = parseAndCheckLexicallyContained(rawPath, allowedRoots);
    ImmutableList<Path> canonicalRoots = canonicalPaths(allowedRoots);
    Path realPath;
    try {
      realPath = normalized.toRealPath();
    } catch (NoSuchFileException e) {
      rejectIfMissingPathEscapesRoots(
          normalized, allowedRoots, canonicalRoots, rawPath, new HopBudget(MAX_SYMLINK_HOPS));
      return;
    } catch (IOException e) {
      throw new MobileHarnessException(
          InfraErrorId.FT_FILE_PATH_ERROR, "Failed to resolve path: " + rawPath, e);
    }
    if (!isContainedInAny(realPath, canonicalRoots)) {
      throw new MobileHarnessException(
          InfraErrorId.FT_FILE_PATH_ERROR,
          "Permission denied: path resolves outside allowed directories: " + rawPath);
    }
  }

  /**
   * Resolves {@code rawPath} for {@code ListFiles}, strictly under {@code publicDir}. Returns the
   * normalized request path so listed entries stay in the caller's path namespace (for example when
   * {@code publicDir} is accessed through a symbolic link), while verifying containment against the
   * canonical target when {@code enforceContainment} is {@code true}.
   */
  static ResolvedPublicDirectory resolvePublicDirectory(
      String rawPath, Path publicDir, boolean enforceContainment) throws MobileHarnessException {
    AllowedRoot publicRoot = canonicalizeRequiredRoot(publicDir);
    ImmutableList<AllowedRoot> allowedRoots = ImmutableList.of(publicRoot);
    Path normalized = parseAndCheckLexicallyContained(rawPath, allowedRoots);
    ImmutableList<Path> canonicalRoots = ImmutableList.of(publicRoot.canonical());
    Path realPath =
        resolveExistingRealPath(
            normalized,
            allowedRoots,
            canonicalRoots,
            rawPath,
            /* checkMissingEscape= */ enforceContainment,
            "Required path doesn't exist: " + rawPath);
    if (!realPath.startsWith(publicRoot.canonical())) {
      if (enforceContainment) {
        throw new MobileHarnessException(
            InfraErrorId.FT_FILE_PATH_ERROR,
            "Permission denied: path resolves outside allowed directories: " + rawPath);
      }
      logger.atWarning().atMostEvery(1, MINUTES).log(
          "Allowing path [%s -> %s] outside allowed directories %s because enforcement is disabled",
          rawPath, realPath, canonicalRoots);
    }
    if (!Files.isDirectory(realPath)) {
      throw new MobileHarnessException(
          InfraErrorId.FT_FILE_NOT_EXIST, "Required path doesn't exist: " + rawPath);
    }
    return new ResolvedPublicDirectory(normalized, publicRoot.normalized(), publicRoot.canonical());
  }

  /** Returns whether a {@code ListFiles} entry resolves inside {@code canonicalPublicDir}. */
  static boolean isEntryContainedInPublicDir(
      String rawEntryPath, Path normalizedPublicDir, Path canonicalPublicDir) {
    try {
      Path entryPath = Path.of(rawEntryPath);
      if (!entryPath.isAbsolute()) {
        return false;
      }
      Path normalized = entryPath.normalize();
      return (normalized.startsWith(normalizedPublicDir)
              || normalized.startsWith(canonicalPublicDir))
          && entryPath.toRealPath().startsWith(canonicalPublicDir);
    } catch (InvalidPathException | IOException e) {
      return false;
    }
  }

  /**
   * Reads a regular file without following symbolic links, returning empty if the file exceeds
   * {@code sizeLimitBytes}.
   */
  static Optional<byte[]> readSingleFileNoFollow(Path resolvedFile, long sizeLimitBytes)
      throws MobileHarnessException {
    if (sizeLimitBytes < 0) {
      return Optional.empty();
    }
    try {
      BasicFileAttributes attrs =
          Files.readAttributes(resolvedFile, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
      if (attrs.isSymbolicLink() || !attrs.isRegularFile()) {
        throw new MobileHarnessException(
            InfraErrorId.FT_FILE_PATH_ERROR,
            "Permission denied: target is not a regular file: " + resolvedFile);
      }
      long effectiveLimit = Math.min(sizeLimitBytes, MAX_IN_MEMORY_FILE_BYTES);
      if (attrs.size() > effectiveLimit) {
        return Optional.empty();
      }
      int maxRead = (int) effectiveLimit + 1;
      try (InputStream in = Files.newInputStream(resolvedFile, LinkOption.NOFOLLOW_LINKS)) {
        byte[] bytes = in.readNBytes(maxRead);
        return bytes.length > effectiveLimit ? Optional.empty() : Optional.of(bytes);
      }
    } catch (NoSuchFileException e) {
      throw new MobileHarnessException(
          InfraErrorId.FT_FILE_NOT_EXIST, "File doesn't exist: " + resolvedFile, e);
    } catch (IOException e) {
      throw new MobileHarnessException(
          InfraErrorId.FT_FILE_PATH_ERROR, "Failed to read file: " + resolvedFile, e);
    }
  }

  /**
   * Iteratively traverses {@code rootDir} to ensure all symbolic links followed during directory
   * compression or upload stay inside {@code canonicalAllowedDirs}, tolerating ancestor cycles and
   * dangling links.
   *
   * <p>Best-effort pre-check: downstream {@code LocalFileUtil.zipDir} and {@code
   * GcsFileManager.upload} re-walk the tree and follow symbolic links without pinned file
   * descriptors, so concurrent local link swaps cannot be prevented here.
   */
  static void checkDirectoryTreeContained(Path rootDir, ImmutableList<Path> canonicalAllowedDirs)
      throws MobileHarnessException {
    Path realRootDir;
    BasicFileAttributes rootAttrs;
    try {
      realRootDir = rootDir.toRealPath();
      rootAttrs = Files.readAttributes(realRootDir, BasicFileAttributes.class);
    } catch (IOException e) {
      throw new MobileHarnessException(
          InfraErrorId.FT_FILE_PATH_ERROR,
          "Failed to resolve directory before transfer: " + rootDir,
          e);
    }
    if (!isContainedInAny(realRootDir, canonicalAllowedDirs)) {
      throw new MobileHarnessException(
          InfraErrorId.FT_FILE_PATH_ERROR,
          "Permission denied: directory resolves outside allowed directories: " + rootDir);
    }

    Set<Object> visitedDirKeys = new HashSet<>();
    Deque<Path> pendingDirs = new ArrayDeque<>();
    visitedDirKeys.add(dirKey(realRootDir, rootAttrs));
    pendingDirs.addLast(realRootDir);

    while (!pendingDirs.isEmpty()) {
      Path currentDir = pendingDirs.removeFirst();
      try (DirectoryStream<Path> entries = Files.newDirectoryStream(currentDir)) {
        for (Path entry : entries) {
          inspectDirectoryEntry(entry, canonicalAllowedDirs, visitedDirKeys, pendingDirs);
        }
      } catch (NoSuchFileException e) {
        // Directory removed concurrently; skip.
      } catch (DirectoryIteratorException e) {
        throw new MobileHarnessException(
            InfraErrorId.FT_FILE_PATH_ERROR,
            "Failed to inspect directory before transfer: " + currentDir,
            e.getCause());
      } catch (IOException e) {
        throw new MobileHarnessException(
            InfraErrorId.FT_FILE_PATH_ERROR,
            "Failed to inspect directory before transfer: " + currentDir,
            e);
      }
    }
  }

  private static void inspectDirectoryEntry(
      Path entry,
      ImmutableList<Path> canonicalAllowedDirs,
      Set<Object> visitedDirKeys,
      Deque<Path> pendingDirs)
      throws MobileHarnessException {
    BasicFileAttributes linkAttrs;
    try {
      linkAttrs = Files.readAttributes(entry, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
    } catch (NoSuchFileException e) {
      return;
    } catch (IOException e) {
      throw new MobileHarnessException(
          InfraErrorId.FT_FILE_PATH_ERROR, "Failed to inspect entry before transfer: " + entry, e);
    }

    if (linkAttrs.isSymbolicLink()) {
      Path targetReal;
      try {
        targetReal = entry.toRealPath();
      } catch (NoSuchFileException e) {
        // Skip dangling symbolic links; zip skips them and they have no readable target.
        return;
      } catch (IOException e) {
        throw new MobileHarnessException(
            InfraErrorId.FT_FILE_PATH_ERROR,
            "Failed to resolve symbolic link before transfer: " + entry,
            e);
      }
      if (!isContainedInAny(targetReal, canonicalAllowedDirs)) {
        throw new MobileHarnessException(
            InfraErrorId.FT_FILE_PATH_ERROR,
            "Permission denied: directory contains symbolic link resolving outside allowed"
                + " directories: "
                + entry);
      }
      BasicFileAttributes targetAttrs;
      try {
        targetAttrs = Files.readAttributes(targetReal, BasicFileAttributes.class);
      } catch (NoSuchFileException e) {
        return;
      } catch (IOException e) {
        throw new MobileHarnessException(
            InfraErrorId.FT_FILE_PATH_ERROR,
            "Failed to inspect symbolic link target before transfer: " + entry,
            e);
      }
      if (targetAttrs.isDirectory() && visitedDirKeys.add(dirKey(targetReal, targetAttrs))) {
        pendingDirs.addLast(targetReal);
      }
    } else if (linkAttrs.isDirectory() && visitedDirKeys.add(dirKey(entry, linkAttrs))) {
      pendingDirs.addLast(entry);
    }
  }

  private static Path parseAndCheckLexicallyContained(
      String rawPath, ImmutableList<AllowedRoot> allowedRoots) throws MobileHarnessException {
    Path parsed = parsePath(rawPath);
    if (!parsed.isAbsolute()) {
      throw new MobileHarnessException(
          InfraErrorId.FT_FILE_PATH_ERROR, "Path is not absolute: " + rawPath);
    }
    Path normalized = parsed.normalize();
    if (!isLexicallyContainedInAny(normalized, allowedRoots)) {
      throw new MobileHarnessException(
          InfraErrorId.FT_FILE_PATH_ERROR,
          "Permission denied: path is outside allowed directories: " + rawPath);
    }
    return normalized;
  }

  private static Path resolveExistingRealPath(
      Path normalized,
      ImmutableList<AllowedRoot> allowedRoots,
      ImmutableList<Path> canonicalRoots,
      String rawPath,
      boolean checkMissingEscape,
      String missingMessage)
      throws MobileHarnessException {
    try {
      return normalized.toRealPath();
    } catch (NoSuchFileException e) {
      if (checkMissingEscape) {
        rejectIfMissingPathEscapesRoots(
            normalized, allowedRoots, canonicalRoots, rawPath, new HopBudget(MAX_SYMLINK_HOPS));
      }
      throw new MobileHarnessException(InfraErrorId.FT_FILE_NOT_EXIST, missingMessage, e);
    } catch (IOException e) {
      throw new MobileHarnessException(
          InfraErrorId.FT_FILE_PATH_ERROR, "Failed to resolve path: " + rawPath, e);
    }
  }

  private static void rejectIfMissingPathEscapesRoots(
      Path normalized,
      ImmutableList<AllowedRoot> allowedRoots,
      ImmutableList<Path> canonicalRoots,
      String rawPath,
      HopBudget hopBudget)
      throws MobileHarnessException {
    if (!isLexicallyContainedInAny(normalized, allowedRoots)) {
      throw new MobileHarnessException(
          InfraErrorId.FT_FILE_PATH_ERROR,
          "Permission denied: path resolves outside allowed directories: " + rawPath);
    }
    // Walk ancestors strictly within allowedRoots so missing targets under an escaping symlink
    // directory or multi-hop dangling symlink fail with FT_FILE_PATH_ERROR instead of
    // FT_FILE_NOT_EXIST.
    for (Path cursor = normalized;
        cursor != null && isLexicallyContainedInAny(cursor, allowedRoots);
        cursor = cursor.getParent()) {
      try {
        Path existingReal = cursor.toRealPath();
        if (!isContainedInAny(existingReal, canonicalRoots)) {
          throw new MobileHarnessException(
              InfraErrorId.FT_FILE_PATH_ERROR,
              "Permission denied: path resolves outside allowed directories: " + rawPath);
        }
        return;
      } catch (NoSuchFileException e) {
        // Follow dangling symbolic links under a shared hop budget before continuing up to parent
        // segments.
        if (Files.isSymbolicLink(cursor)) {
          hopBudget.consume(rawPath, e);
          Path resolvedTarget =
              resolveSymlinkTarget(cursor, allowedRoots, canonicalRoots, rawPath, hopBudget);
          rejectIfMissingPathEscapesRoots(
              resolvedTarget, allowedRoots, canonicalRoots, rawPath, hopBudget);
        }
      } catch (IOException e) {
        throw new MobileHarnessException(
            InfraErrorId.FT_FILE_PATH_ERROR, "Failed to resolve path: " + rawPath, e);
      }
    }
  }

  private static Path resolveSymlinkTarget(
      Path symlink,
      ImmutableList<AllowedRoot> allowedRoots,
      ImmutableList<Path> canonicalRoots,
      String rawPath,
      HopBudget hopBudget)
      throws MobileHarnessException {
    try {
      Path rawTarget = Files.readSymbolicLink(symlink);
      Path parent = symlink.getParent();
      Path current =
          rawTarget.isAbsolute()
              ? rawTarget.getRoot()
              : (parent != null ? parent.toRealPath() : symlink.getRoot());
      for (Path part : rawTarget) {
        String name = part.toString();
        if (name.equals(".")) {
          continue;
        }
        if (name.equals("..")) {
          // Resolve symlinks before applying ".." so escape_dir/.. does not collapse lexically
          // back inside allowed roots.
          try {
            current = current.toRealPath();
            if (!isContainedInAny(current, canonicalRoots)) {
              throw new MobileHarnessException(
                  InfraErrorId.FT_FILE_PATH_ERROR,
                  "Permission denied: path resolves outside allowed directories: " + rawPath);
            }
          } catch (NoSuchFileException e) {
            hopBudget.consume(rawPath, e);
            rejectIfMissingPathEscapesRoots(
                current.normalize(), allowedRoots, canonicalRoots, rawPath, hopBudget);
          }
          Path parentDir = current.getParent();
          current = parentDir != null ? parentDir : current;
        } else {
          current = current.resolve(part);
        }
      }
      return current.normalize();
    } catch (IOException e) {
      throw new MobileHarnessException(
          InfraErrorId.FT_FILE_PATH_ERROR, "Failed to resolve path: " + rawPath, e);
    }
  }

  private static Path parsePath(String rawPath) throws MobileHarnessException {
    try {
      return Path.of(rawPath);
    } catch (InvalidPathException e) {
      throw new MobileHarnessException(
          InfraErrorId.FT_FILE_PATH_ERROR, "Invalid file path: " + rawPath, e);
    }
  }

  private static ImmutableList<AllowedRoot> canonicalizeAllowedRoots(
      Path primaryDir, ImmutableList<Path> additionalDirs) throws MobileHarnessException {
    ImmutableList.Builder<AllowedRoot> builder = ImmutableList.builder();
    builder.add(canonicalizeRequiredRoot(primaryDir));
    for (Path additionalDir : additionalDirs) {
      canonicalizeOptionalRoot(additionalDir).ifPresent(builder::add);
    }
    return builder.build();
  }

  private static AllowedRoot canonicalizeRequiredRoot(Path dir) throws MobileHarnessException {
    Path normalized = dir.toAbsolutePath().normalize();
    try {
      return new AllowedRoot(normalized, normalized.toRealPath());
    } catch (NoSuchFileException e) {
      return new AllowedRoot(normalized, normalized);
    } catch (IOException e) {
      throw new MobileHarnessException(
          InfraErrorId.FT_FILE_PATH_ERROR, "Failed to resolve allowed directory: " + normalized, e);
    }
  }

  private static Optional<AllowedRoot> canonicalizeOptionalRoot(Path dir) {
    Path normalized = dir.toAbsolutePath().normalize();
    try {
      return Optional.of(new AllowedRoot(normalized, normalized.toRealPath()));
    } catch (NoSuchFileException e) {
      return Optional.of(new AllowedRoot(normalized, normalized));
    } catch (IOException e) {
      logger.atWarning().withCause(e).atMostEvery(1, MINUTES).log(
          "Skipping unreadable additional allowed directory: %s", normalized);
      return Optional.empty();
    }
  }

  private static ImmutableList<Path> canonicalPaths(ImmutableList<AllowedRoot> allowedRoots) {
    return allowedRoots.stream().map(AllowedRoot::canonical).collect(toImmutableList());
  }

  private static boolean isLexicallyContainedInAny(
      Path normalizedPath, ImmutableList<AllowedRoot> allowedRoots) {
    for (AllowedRoot root : allowedRoots) {
      if (normalizedPath.startsWith(root.normalized())
          || normalizedPath.startsWith(root.canonical())) {
        return true;
      }
    }
    return false;
  }

  private static boolean isContainedInAny(Path realPath, ImmutableList<Path> canonicalRoots) {
    for (Path canonicalDir : canonicalRoots) {
      if (realPath.startsWith(canonicalDir)) {
        return true;
      }
    }
    return false;
  }

  private static Object dirKey(Path canonicalDir, BasicFileAttributes attrs) {
    Object key = attrs.fileKey();
    return key != null ? key : canonicalDir;
  }

  private CloudFileTransferPathGuard() {}
}
