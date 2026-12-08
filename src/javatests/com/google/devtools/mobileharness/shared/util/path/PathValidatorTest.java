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

import static com.google.common.truth.Truth.assertThat;
import static org.junit.Assert.assertThrows;

import com.google.common.collect.ImmutableList;
import com.google.testing.junit.testparameterinjector.TestParameter;
import com.google.testing.junit.testparameterinjector.TestParameterInjector;
import java.nio.file.Path;
import java.util.Collections;
import java.util.Optional;
import org.junit.Test;
import org.junit.runner.RunWith;

/** Unit tests for {@link PathValidator}. */
@RunWith(TestParameterInjector.class)
public final class PathValidatorTest {

  @Test
  public void hasParentDirSegment_withParentDir_returnsTrue(
      @TestParameter({
            "..",
            "../a",
            "a/..",
            "/sdcard/a/../b",
            "..\\outside",
            " ../outside ",
            "\u2003../escape",
            "\u2003\u0000../escape",
            "a/..\u0001\u2003",
          })
          String path) {
    assertThat(PathValidator.hasParentDirSegment(path)).isTrue();
  }

  @Test
  public void hasParentDirSegment_withoutParentDir_returnsFalse(
      @TestParameter({
            "",
            "   ",
            "/sdcard/output.txt",
            "/sdcard/report..2026.log",
            "/sdcard/..hidden",
            "/sdcard/./a",
          })
          String path) {
    assertThat(PathValidator.hasParentDirSegment(path)).isFalse();
  }

  @Test
  public void parentDirSegmentErrorMessage_includesPathAndParameterName() {
    assertThat(PathValidator.parentDirSegmentErrorMessage("../out", "pulled_file_dir"))
        .isEqualTo("Path [../out] in parameter pulled_file_dir must not contain '..' segments.");
  }

  @Test
  public void hasDotSegment_stringWithDotOrParentDir_returnsTrue(
      @TestParameter({
            ".",
            "..",
            "./a",
            "../a",
            "a/.",
            "a/..",
            "a/./b",
            "a/../b",
            "in/../in/mhf.bin",
            "a//..//b",
            "/./",
          })
          String path) {
    assertThat(PathValidator.hasDotSegment(path)).isTrue();
  }

  @Test
  public void hasDotSegment_withoutDotSegments_returnsFalse(
      @TestParameter({
            "",
            "/",
            "///",
            ".hidden",
            "..hidden",
            "...",
            "foo..bar",
            "dir/.config/file.txt",
            "dir//file.txt",
            "dir/",
          })
          String path) {
    assertThat(PathValidator.hasDotSegment(path)).isFalse();
  }

  @Test
  public void isStrictlyWithin_strictDescendants_returnsTrue() {
    assertThat(PathValidator.isStrictlyWithin(Path.of("/var"), Path.of("/var/bucket"))).isTrue();
    assertThat(
            PathValidator.isStrictlyWithin(Path.of("/var/bucket"), Path.of("/var/bucket/a/b.txt")))
        .isTrue();
    assertThat(PathValidator.isStrictlyWithin(Path.of("/var/a/../b"), Path.of("/var/b/file.txt")))
        .isTrue();
    assertThat(PathValidator.isStrictlyWithin(Path.of("rel/base"), Path.of("rel/base/child")))
        .isTrue();
  }

  @Test
  public void isStrictlyWithin_sameSiblingOrEscapingPath_returnsFalse() {
    assertThat(PathValidator.isStrictlyWithin(Path.of("/var/bucket"), Path.of("/var/bucket")))
        .isFalse();
    assertThat(PathValidator.isStrictlyWithin(Path.of("/var/bucket"), Path.of("/var/bucket/")))
        .isFalse();
    assertThat(PathValidator.isStrictlyWithin(Path.of("/var/bucket"), Path.of("/var/bucket/.")))
        .isFalse();
    assertThat(PathValidator.isStrictlyWithin(Path.of("/var/bucket"), Path.of("/var/bucket2/file")))
        .isFalse();
    assertThat(
            PathValidator.isStrictlyWithin(
                Path.of("/var/bucket"), Path.of("/var/bucket/../../etc/passwd")))
        .isFalse();
    assertThat(PathValidator.isStrictlyWithin(Path.of("rel/base"), Path.of("/etc/passwd")))
        .isFalse();
  }

  @Test
  public void validateDevicePath_validPaths_returnsEmpty(
      @TestParameter({
            "/sdcard",
            "/storage/emulated/0/report..2026.log",
            "/data/local/tmp/my-file_1.2+a.txt",
            "/data/local/tmp/dir/out/",
            "/sdcard/.hidden",
            "//sdcard//out",
          })
          String path) {
    assertThat(
            PathValidator.validateDevicePath(
                path, "Device path", PathValidator.ANDROID_USER_STORAGE_PREFIXES))
        .isEmpty();
  }

  @Test
  public void validateDevicePath_maxValidBoundaries_returnsEmpty() {
    String maxDepthPath = "/sdcard/" + String.join("/", Collections.nCopies(31, "d"));
    String maxSegmentPath = "/sdcard/" + "a".repeat(254);
    String maxLengthPath =
        "/sdcard/"
            + String.join("/", Collections.nCopies(16, "a".repeat(254)))
            + "/"
            + "b".repeat(7);
    assertThat(maxLengthPath).hasLength(4095);

    assertThat(
            PathValidator.validateDevicePath(
                maxDepthPath, "Device path", PathValidator.ANDROID_USER_STORAGE_PREFIXES))
        .isEmpty();
    assertThat(
            PathValidator.validateDevicePath(
                maxSegmentPath, "Device path", PathValidator.ANDROID_USER_STORAGE_PREFIXES))
        .isEmpty();
    assertThat(
            PathValidator.validateDevicePath(
                maxLengthPath, "Device path", PathValidator.ANDROID_USER_STORAGE_PREFIXES))
        .isEmpty();
  }

  @Test
  public void validateDevicePath_empty_returnsError() {
    assertThat(
            PathValidator.validateDevicePath(
                "", "Device path", PathValidator.ANDROID_USER_STORAGE_PREFIXES))
        .hasValue("Device path must not be empty.");
  }

  @Test
  public void validateDevicePath_pathTooLongAtBoundary_returnsErrorWithoutEchoingPath() {
    String tooLongPath =
        "/sdcard/"
            + String.join("/", Collections.nCopies(16, "a".repeat(254)))
            + "/"
            + "b".repeat(8);
    assertThat(tooLongPath).hasLength(4096);

    assertThat(
            PathValidator.validateDevicePath(
                tooLongPath, "Device path", PathValidator.ANDROID_USER_STORAGE_PREFIXES))
        .hasValue("Device path exceeds maximum length of 4095 characters.");
  }

  @Test
  public void validateDevicePath_oversizedWithSpaces_returnsErrorWithoutEchoingPath() {
    String oversized = " ".repeat(5000) + "/sdcard/a";

    assertThat(
            PathValidator.validateDevicePath(
                oversized, "Device path", PathValidator.ANDROID_USER_STORAGE_PREFIXES))
        .hasValue("Device path exceeds maximum length of 4095 characters.");
  }

  @Test
  public void validateDevicePath_illegalCharacters_returnsErrorWithoutEchoingPath(
      @TestParameter({
            " /sdcard/out",
            "/sdcard/out ",
            "/sdcard/a b",
            "/sdcard/out;id",
            "/sdcard/$(id)",
            "/sdcard/a,/sdcard/b",
            "/sdcard/a\u0000",
            "/sdcard/\uFF0Ffile",
          })
          String path) {
    assertThat(
            PathValidator.validateDevicePath(
                path, "Device path", PathValidator.ANDROID_USER_STORAGE_PREFIXES))
        .hasValue(
            "Device path contains illegal characters. Only a-z, A-Z, 0-9 and '_-.+/' are"
                + " allowed.");
  }

  @Test
  public void validateDevicePath_relativePath_returnsError() {
    Optional<String> error =
        PathValidator.validateDevicePath(
            "sdcard/output.txt", "Device path", PathValidator.ANDROID_USER_STORAGE_PREFIXES);

    assertThat(error).isPresent();
    assertThat(error.get()).contains("must be an absolute path");
  }

  @Test
  public void validateDevicePath_dotSegments_returnsError(
      @TestParameter({"/sdcard/a/../b", "/sdcard/./a", "/./sdcard/a"}) String path) {
    Optional<String> error =
        PathValidator.validateDevicePath(
            path, "Device path", PathValidator.ANDROID_USER_STORAGE_PREFIXES);

    assertThat(error).isPresent();
    assertThat(error.get()).contains("must not contain '.' or '..' segments");
  }

  @Test
  public void validateDevicePath_tooDeep_returnsError() {
    String tooDeepPath = "/sdcard/" + String.join("/", Collections.nCopies(32, "d"));
    Optional<String> error =
        PathValidator.validateDevicePath(
            tooDeepPath, "Device path", PathValidator.ANDROID_USER_STORAGE_PREFIXES);

    assertThat(error).isPresent();
    assertThat(error.get()).contains("exceeds maximum depth of 32");
  }

  @Test
  public void validateDevicePath_segmentTooLong_returnsError() {
    Optional<String> error =
        PathValidator.validateDevicePath(
            "/sdcard/" + "a".repeat(255),
            "Device path",
            PathValidator.ANDROID_USER_STORAGE_PREFIXES);

    assertThat(error).isPresent();
    assertThat(error.get()).contains("longer than 254 characters");
  }

  @Test
  public void validateDevicePath_disallowedOrSiblingPrefix_returnsError(
      @TestParameter({
            "/etc/passwd",
            "/",
            "/data/local",
            "/sdcard2/output.txt",
            "/data/local/tmp2/output.txt",
          })
          String path) {
    Optional<String> error =
        PathValidator.validateDevicePath(
            path, "Device path", PathValidator.ANDROID_USER_STORAGE_PREFIXES);

    assertThat(error).isPresent();
    assertThat(error.get()).contains("not under an allowed directory");
  }

  @Test
  public void validateDevicePath_customAllowedPrefixes_enforced() {
    ImmutableList<String> iosPrefixes = ImmutableList.of("/Documents", "/Library/Caches");

    assertThat(PathValidator.validateDevicePath("/Documents/out.txt", "iOS path", iosPrefixes))
        .isEmpty();
    assertThat(PathValidator.validateDevicePath("/sdcard/out.txt", "iOS path", iosPrefixes))
        .isPresent();
  }

  @Test
  public void validateDevicePath_emptyAllowedPrefixes_throwsIllegalArgumentException() {
    assertThrows(
        IllegalArgumentException.class,
        () -> PathValidator.validateDevicePath("/sdcard/a", "Device path", ImmutableList.of()));
  }

  @Test
  public void validateDevicePath_invalidAllowedPrefix_throwsIllegalArgumentException(
      @TestParameter({"", "/", "/sdcard/", "//sdcard", "sdcard", "/sdcard/..", "/sdcard/."})
          String invalidPrefix) {
    assertThrows(
        IllegalArgumentException.class,
        () ->
            PathValidator.validateDevicePath(
                "/sdcard/a", "Device path", ImmutableList.of(invalidPrefix)));
  }
}
