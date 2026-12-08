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

package com.google.devtools.mobileharness.shared.util.path;

import static com.google.common.base.Preconditions.checkArgument;
import static com.google.common.base.Preconditions.checkNotNull;

import com.google.common.base.CharMatcher;
import com.google.common.base.Joiner;
import com.google.common.base.Splitter;
import com.google.common.collect.ImmutableList;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

/** Validation helpers for file and directory paths. */
public final class PathValidator {

  /** Allowed Android user-storage directory prefixes for device paths. */
  public static final ImmutableList<String> ANDROID_USER_STORAGE_PREFIXES =
      ImmutableList.of("/sdcard", "/storage", "/data/local/tmp");

  private static final int MAX_DEVICE_PATH_LENGTH = 4095;
  private static final int MAX_DEVICE_PATH_SEGMENT_LENGTH = 254;
  private static final int MAX_DEVICE_PATH_SEGMENTS = 32;
  private static final String ALLOWED_DEVICE_PATH_PUNCTUATION = "_-.+/";

  private static final CharMatcher OUTER_TRIM_CHAR =
      CharMatcher.whitespace().or(CharMatcher.inRange('\0', ' '));
  private static final Splitter PARENT_DIR_SEGMENT_SPLITTER = Splitter.on(CharMatcher.anyOf("/\\"));
  private static final Splitter UNIX_SEGMENT_SPLITTER = Splitter.on('/').omitEmptyStrings();
  private static final CharMatcher ALLOWED_DEVICE_PATH_CHAR =
      CharMatcher.inRange('a', 'z')
          .or(CharMatcher.inRange('A', 'Z'))
          .or(CharMatcher.inRange('0', '9'))
          .or(CharMatcher.anyOf(ALLOWED_DEVICE_PATH_PUNCTUATION));

  /**
   * Returns whether {@code path} contains a {@code ..} path segment, trimming leading/trailing
   * whitespace and ASCII control characters and treating both {@code /} and {@code \} as segment
   * separators.
   */
  public static boolean hasParentDirSegment(String path) {
    checkNotNull(path);
    return PARENT_DIR_SEGMENT_SPLITTER
        .splitToStream(OUTER_TRIM_CHAR.trimFrom(path))
        .anyMatch(".."::equals);
  }

  /** Returns the validation error message for a path containing a {@code ..} segment. */
  public static String parentDirSegmentErrorMessage(String path, String parameterName) {
    return String.format(
        "Path [%s] in parameter %s must not contain '..' segments.", path, parameterName);
  }

  /**
   * Returns whether {@code path} contains a {@code .} or {@code ..} path segment when split on
   * {@code /}. Repeated and trailing slashes are ignored.
   */
  public static boolean hasDotSegment(String path) {
    checkNotNull(path);
    return UNIX_SEGMENT_SPLITTER
        .splitToStream(path)
        .anyMatch(segment -> segment.equals(".") || segment.equals(".."));
  }

  /**
   * Returns whether {@code candidatePath} resolves strictly beneath {@code baseDir} after lexical
   * absolute-path normalization. Does not perform filesystem I/O or resolve symlinks.
   */
  public static boolean isStrictlyWithin(Path baseDir, Path candidatePath) {
    checkNotNull(baseDir);
    checkNotNull(candidatePath);
    Path normalizedBase = baseDir.toAbsolutePath().normalize();
    Path normalizedCandidate = candidatePath.toAbsolutePath().normalize();
    return normalizedCandidate.startsWith(normalizedBase)
        && !normalizedCandidate.equals(normalizedBase);
  }

  /**
   * Validates an absolute device path without trimming.
   *
   * <p>Enforces length, ASCII character allowlist, absolute path, no {@code .} or {@code ..}
   * segments, segment depth/length, and {@code allowedPrefixes} containment (each prefix must be a
   * normalized absolute path without a trailing slash, e.g. {@code /sdcard}). Returns an empty
   * {@link Optional} if valid, or a user-facing error message naming {@code pathLabel} (without
   * echoing oversized or illegal-character input) if invalid.
   */
  public static Optional<String> validateDevicePath(
      String path, String pathLabel, List<String> allowedPrefixes) {
    checkNotNull(path);
    checkNotNull(pathLabel);
    checkNotNull(allowedPrefixes);
    checkArgument(!allowedPrefixes.isEmpty(), "allowedPrefixes must not be empty.");
    for (String prefix : allowedPrefixes) {
      checkNotNull(prefix, "Allowed prefix must not be null.");
      checkArgument(
          isNormalizedDirectoryPrefix(prefix),
          "Allowed prefix '%s' must be a normalized absolute path without a trailing slash.",
          prefix);
    }

    if (path.isEmpty()) {
      return Optional.of(String.format("%s must not be empty.", pathLabel));
    }
    // Checked before any message echoes the path, so an oversized path is never reflected.
    if (path.length() > MAX_DEVICE_PATH_LENGTH) {
      return Optional.of(
          String.format(
              "%s exceeds maximum length of %d characters.", pathLabel, MAX_DEVICE_PATH_LENGTH));
    }
    if (!ALLOWED_DEVICE_PATH_CHAR.matchesAllOf(path)) {
      return Optional.of(
          String.format(
              "%s contains illegal characters. Only a-z, A-Z, 0-9 and '%s' are allowed.",
              pathLabel, ALLOWED_DEVICE_PATH_PUNCTUATION));
    }
    if (!path.startsWith("/")) {
      return Optional.of(String.format("%s '%s' must be an absolute path.", pathLabel, path));
    }
    // Repeated and trailing slashes are harmless downstream, so empty segments are ignored.
    List<String> segments = UNIX_SEGMENT_SPLITTER.splitToList(path);
    if (segments.stream().anyMatch(segment -> segment.equals(".") || segment.equals(".."))) {
      return Optional.of(
          String.format("%s '%s' must not contain '.' or '..' segments.", pathLabel, path));
    }
    if (segments.size() > MAX_DEVICE_PATH_SEGMENTS) {
      return Optional.of(
          String.format(
              "%s '%s' exceeds maximum depth of %d segments.",
              pathLabel, path, MAX_DEVICE_PATH_SEGMENTS));
    }
    if (segments.stream().anyMatch(segment -> segment.length() > MAX_DEVICE_PATH_SEGMENT_LENGTH)) {
      return Optional.of(
          String.format(
              "%s '%s' contains a segment longer than %d characters.",
              pathLabel, path, MAX_DEVICE_PATH_SEGMENT_LENGTH));
    }
    String normalizedPath = "/" + Joiner.on('/').join(segments);
    boolean isAllowedPrefix =
        allowedPrefixes.stream()
            .anyMatch(
                prefix -> normalizedPath.equals(prefix) || normalizedPath.startsWith(prefix + "/"));
    if (!isAllowedPrefix) {
      return Optional.of(
          String.format(
              "%s '%s' is not under an allowed directory (%s).",
              pathLabel, path, Joiner.on(", ").join(allowedPrefixes)));
    }
    return Optional.empty();
  }

  private static boolean isNormalizedDirectoryPrefix(String prefix) {
    if (!prefix.startsWith("/") || prefix.endsWith("/")) {
      return false;
    }
    List<String> segments = UNIX_SEGMENT_SPLITTER.splitToList(prefix);
    if (segments.stream().anyMatch(segment -> segment.equals(".") || segment.equals(".."))) {
      return false;
    }
    return ("/" + Joiner.on('/').join(segments)).equals(prefix);
  }

  private PathValidator() {}
}
