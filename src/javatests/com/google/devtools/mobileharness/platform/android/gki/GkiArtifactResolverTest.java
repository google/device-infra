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

import static com.google.common.truth.Truth.assertThat;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.Assert.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.google.common.collect.ImmutableList;
import com.google.devtools.mobileharness.api.model.error.AndroidErrorId;
import com.google.devtools.mobileharness.api.model.error.BasicErrorId;
import com.google.devtools.mobileharness.api.model.error.MobileHarnessException;
import com.google.devtools.mobileharness.shared.util.file.local.LocalFileUtil;
import com.google.testing.junit.testparameterinjector.TestParameter;
import com.google.testing.junit.testparameterinjector.TestParameterInjector;
import java.io.File;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.regex.PatternSyntaxException;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.mockito.Mock;
import org.mockito.junit.MockitoJUnit;
import org.mockito.junit.MockitoRule;

@RunWith(TestParameterInjector.class)
public final class GkiArtifactResolverTest {

  @Rule public final MockitoRule mocks = MockitoJUnit.rule();
  @Rule public final TemporaryFolder tempFolder = new TemporaryFolder();

  @Mock private LocalFileUtil mockLocalFileUtil;

  private Path tmpDir;
  private GkiArtifactResolver resolver;
  private GkiArtifactResolver realResolver;

  @Before
  public void setUp() throws Exception {
    tmpDir = tempFolder.newFolder("tmp").toPath();
    resolver = new GkiArtifactResolver(mockLocalFileUtil);
    realResolver = new GkiArtifactResolver(new LocalFileUtil());
  }

  @Test
  public void getRequestedFile_repeatedZipLookups_unzipsOnce() throws Exception {
    File sourceZip = new File("/path/to/otatools.zip");
    Path destDirPath = tempFolder.newFolder("otatools_extracted").toPath();
    Path avbtoolPath = destDirPath.resolve("bin/avbtool");
    Path keyPath = destDirPath.resolve("external/avb/test/data/testkey_rsa4096.pem");

    when(mockLocalFileUtil.createTempDir(tmpDir, "otatools.zip_")).thenReturn(destDirPath);
    when(mockLocalFileUtil.isFileExist(avbtoolPath)).thenReturn(true);
    when(mockLocalFileUtil.isFileExist(keyPath)).thenReturn(true);

    File unusedAvbtool = resolver.getRequestedFile(tmpDir, "bin/avbtool", sourceZip);
    File unusedKey =
        resolver.getRequestedFile(tmpDir, "external/avb/test/data/testkey_rsa4096.pem", sourceZip);

    verify(mockLocalFileUtil).unzipFile(sourceZip.toPath(), destDirPath);
  }

  @Test
  public void getRequestedFile_twoZipsWithSameBasename_extractToDistinctDirsWithoutCollision()
      throws Exception {
    File zip1 = new File("/dir1/otatools.zip");
    File zip2 = new File("/dir2/otatools.zip");
    Path destDir1 = tempFolder.newFolder("otatools_1").toPath();
    Path destDir2 = tempFolder.newFolder("otatools_2").toPath();
    Path avbtool1 = destDir1.resolve("bin/avbtool");
    Path avbtool2 = destDir2.resolve("bin/avbtool");

    when(mockLocalFileUtil.createTempDir(tmpDir, "otatools.zip_")).thenReturn(destDir1, destDir2);
    when(mockLocalFileUtil.isFileExist(avbtool1)).thenReturn(true);
    when(mockLocalFileUtil.isFileExist(avbtool2)).thenReturn(true);

    File result1 = resolver.getRequestedFile(tmpDir, "bin/avbtool", zip1);
    File result2 = resolver.getRequestedFile(tmpDir, "bin/avbtool", zip2);

    assertThat(result1).isEqualTo(avbtool1.toFile());
    assertThat(result2).isEqualTo(avbtool2.toFile());
  }

  @Test
  public void getRequestedFile_failedUnzip_doesNotPoisonExtractionCache() throws Exception {
    File sourceZip = new File("/path/to/otatools.zip");
    Path destDir1 = tempFolder.newFolder("otatools_attempt1").toPath();
    Path destDir2 = tempFolder.newFolder("otatools_attempt2").toPath();
    Path avbtoolPath = destDir2.resolve("bin/avbtool");

    when(mockLocalFileUtil.createTempDir(tmpDir, "otatools.zip_")).thenReturn(destDir1, destDir2);
    doThrow(new MobileHarnessException(BasicErrorId.LOCAL_FILE_UNZIP_ERROR, "unzip failed"))
        .when(mockLocalFileUtil)
        .unzipFile(sourceZip.toPath(), destDir1);
    when(mockLocalFileUtil.isFileExist(avbtoolPath)).thenReturn(true);
    try {
      File unused = resolver.getRequestedFile(tmpDir, "bin/avbtool", sourceZip);
    } catch (MobileHarnessException ignored) {
      // Arrange: seed a failed unzip attempt before exercising the retry.
    }

    File result = resolver.getRequestedFile(tmpDir, "bin/avbtool", sourceZip);

    assertThat(result).isEqualTo(avbtoolPath.toFile());
  }

  @Test
  public void getRequestedFile_zipSubdirRegex_matchesRelativePath() throws Exception {
    File sourceZip = new File("/path/to/keys.zip");
    Path destDirPath = tempFolder.newFolder("keys_extracted").toPath();
    Path matchingKeyPath = destDirPath.resolve("other/testkey_rsa4096.pem");

    when(mockLocalFileUtil.createTempDir(tmpDir, "keys.zip_")).thenReturn(destDirPath);
    when(mockLocalFileUtil.isFileExist(matchingKeyPath)).thenReturn(true);
    stubListFilesWithCandidates(
        destDirPath,
        ImmutableList.of(destDirPath.resolve("a_wrong/testkey_rsa4096.pem"), matchingKeyPath));

    File result = resolver.getRequestedFile(tmpDir, "other/testkey_.*\\.pem", sourceZip);

    assertThat(result).isEqualTo(matchingKeyPath.toFile());
  }

  @Test
  public void getRequestedFile_zipSubdirNonExistentPath_doesNotMatchBasename() throws Exception {
    File sourceZip = new File("/path/to/keys.zip");
    Path destDirPath = tempFolder.newFolder("keys_extracted").toPath();
    Path matchingKeyPath = destDirPath.resolve("other/testkey_rsa4096.pem");

    when(mockLocalFileUtil.createTempDir(tmpDir, "keys.zip_")).thenReturn(destDirPath);
    stubListFilesWithCandidates(
        destDirPath,
        ImmutableList.of(destDirPath.resolve("a_wrong/testkey_rsa4096.pem"), matchingKeyPath));

    assertGetRequestedFileError(
        resolver,
        "non/existent/testkey_rsa4096.pem",
        sourceZip,
        AndroidErrorId.ANDROID_GKI_ARTIFACT_NOT_FOUND);
  }

  @Test
  public void getRequestedFile_invalidOrTraversalPathInZip_throwsInvalidName(
      @TestParameter({
            "../escape.img",
            "/abs/path.img",
            "\\\\abs\\\\path.img",
            "sub/../../escape.img",
            "sub/../escape.img",
            "./boot.img",
            "sub/./boot.img",
            "",
            "."
          })
          String badPath) {
    File sourceZip = new File("/path/to/otatools.zip");

    assertGetRequestedFileError(
        resolver, badPath, sourceZip, AndroidErrorId.ANDROID_GKI_ARTIFACT_INVALID_NAME);
  }

  @Test
  public void getRequestedFile_invalidOrTraversalPathInDir_throwsInvalidName() throws Exception {
    File sourceDir = tempFolder.newFolder("boot_dir");

    assertGetRequestedFileError(
        realResolver, "../escape.img", sourceDir, AndroidErrorId.ANDROID_GKI_ARTIFACT_INVALID_NAME);
  }

  @Test
  public void getRequestedFile_plainFile_ignoresRequestedFileName(
      @TestParameter({"", "../escape.img"}) String requestedFileName) throws Exception {
    Path plainFile = Files.writeString(tempFolder.newFile("boot.img").toPath(), "boot-bytes");

    File result = realResolver.getRequestedFile(tmpDir, requestedFileName, plainFile.toFile());

    assertThat(result).isEqualTo(plainFile.toFile());
  }

  @Test
  public void getRequestedFile_missingPlainFile_throwsNotFound() {
    File missingFile = tempFolder.getRoot().toPath().resolve("missing.img").toFile();

    assertGetRequestedFileError(
        realResolver, "", missingFile, AndroidErrorId.ANDROID_GKI_ARTIFACT_NOT_FOUND);
  }

  @Test
  public void getRequestedFile_directSymlinkPointingOutsideBaseDir_throwsPathEscape()
      throws Exception {
    Path baseDir = tempFolder.newFolder("base_dir").toPath();
    Path outsideDir = tempFolder.newFolder("outside_dir").toPath();
    Path outsideFile = Files.writeString(outsideDir.resolve("secret.img"), "secret");
    Files.createSymbolicLink(baseDir.resolve("boot.img"), outsideFile);

    assertGetRequestedFileError(
        realResolver,
        "boot.img",
        baseDir.toFile(),
        AndroidErrorId.ANDROID_GKI_ARTIFACT_PATH_ESCAPE);
  }

  @Test
  public void getRequestedFile_symlinkIntermediateSubdirPointingOutsideBaseDir_throwsPathEscape()
      throws Exception {
    Path baseDir = tempFolder.newFolder("base_dir_subdir").toPath();
    Path outsideDir = tempFolder.newFolder("outside_dir_subdir").toPath();
    Files.writeString(outsideDir.resolve("boot.img"), "outside");
    Files.createSymbolicLink(baseDir.resolve("linked_sub"), outsideDir);

    assertGetRequestedFileError(
        realResolver,
        "linked_sub/boot.img",
        baseDir.toFile(),
        AndroidErrorId.ANDROID_GKI_ARTIFACT_PATH_ESCAPE);
  }

  @Test
  public void getRequestedFile_regexMatchedSymlinkPointingOutsideBaseDir_throwsPathEscape()
      throws Exception {
    Path baseDir = tempFolder.newFolder("base_dir_regex").toPath();
    Path outsideDir = tempFolder.newFolder("outside_dir_regex").toPath();
    Path outsideFile = Files.writeString(outsideDir.resolve("boot-6.12.img"), "outside");
    Files.createSymbolicLink(baseDir.resolve("boot-6.12.img"), outsideFile);

    assertGetRequestedFileError(
        realResolver,
        "boot(.*)\\.img",
        baseDir.toFile(),
        AndroidErrorId.ANDROID_GKI_ARTIFACT_PATH_ESCAPE);
  }

  @Test
  public void getRequestedFile_realDirectoryValidRegularFile_resolvesCleanly(
      @TestParameter({"nested/boot-6.12.img", "boot-.*\\.img"}) String requestedFileName)
      throws Exception {
    Path baseDir = tempFolder.newFolder("base_dir_valid").toPath();
    Path nestedDir = Files.createDirectories(baseDir.resolve("nested"));
    Path validFile = Files.writeString(nestedDir.resolve("boot-6.12.img"), "valid-boot");

    File result = realResolver.getRequestedFile(tmpDir, requestedFileName, baseDir.toFile());

    assertThat(result).isEqualTo(validFile.toFile());
  }

  @Test
  public void getRequestedFile_safeInTreeSymlink_allowed() throws Exception {
    Path baseDir = tempFolder.newFolder("base_dir_safe_symlink").toPath();
    Path targetFile = Files.writeString(baseDir.resolve("boot-6.12.img"), "boot-bytes");
    Path symlink = Files.createSymbolicLink(baseDir.resolve("boot.img"), targetFile.getFileName());

    File result = realResolver.getRequestedFile(tmpDir, "boot.img", baseDir.toFile());

    assertThat(result).isEqualTo(symlink.toFile());
  }

  @Test
  public void getRequestedFile_danglingSymlink_throwsResolveRealPathError() throws Exception {
    Path baseDir = tempFolder.newFolder("base_dir_dangling").toPath();
    Files.createSymbolicLink(baseDir.resolve("boot.img"), Path.of("nonexistent.img"));

    assertGetRequestedFileError(
        realResolver,
        "boot.img",
        baseDir.toFile(),
        AndroidErrorId.ANDROID_GKI_ARTIFACT_RESOLVE_REAL_PATH_ERROR);
  }

  @Test
  public void getRequestedFile_cyclicSymlinkInDir_regexResolvesRegularFile() throws Exception {
    Path baseDir = tempFolder.newFolder("base_dir_cyclic").toPath();
    Files.createSymbolicLink(baseDir.resolve("loop"), Path.of("."));
    Path bootFile = Files.writeString(baseDir.resolve("boot-6.12.img"), "boot-bytes");

    File matched = realResolver.getRequestedFile(tmpDir, "boot-.*\\.img", baseDir.toFile());

    assertThat(matched).isEqualTo(bootFile.toFile());
  }

  @Test
  public void getRequestedFile_cyclicSymlinkExactSubpath_resolvesFileInBaseDir() throws Exception {
    Path baseDir = tempFolder.newFolder("base_dir_cyclic_subpath").toPath();
    Files.createSymbolicLink(baseDir.resolve("loop"), Path.of("."));
    Files.writeString(baseDir.resolve("boot-6.12.img"), "boot-bytes");

    File viaLoop = realResolver.getRequestedFile(tmpDir, "loop/boot-6.12.img", baseDir.toFile());

    assertThat(viaLoop).isEqualTo(baseDir.resolve("loop/boot-6.12.img").toFile());
  }

  @Test
  public void getRequestedFile_cyclicSymlinkToBaseDirItself_throwsPathEscape() throws Exception {
    Path baseDir = tempFolder.newFolder("base_dir_cyclic_root").toPath();
    Files.createSymbolicLink(baseDir.resolve("loop"), Path.of("."));

    assertGetRequestedFileError(
        realResolver, "loop", baseDir.toFile(), AndroidErrorId.ANDROID_GKI_ARTIFACT_PATH_ESCAPE);
  }

  @Test
  public void getRequestedFile_symlinkedRootDirectory_regexResolvesInTreeFile() throws Exception {
    Path targetDir = tempFolder.newFolder("target_root").toPath();
    Path validBoot = Files.writeString(targetDir.resolve("boot-6.12.img"), "boot-bytes");
    Path linkedParent = tempFolder.newFolder("linked_parent").toPath();
    Path linkedDir = Files.createSymbolicLink(linkedParent.resolve("linked_dir"), targetDir);

    File resolved = realResolver.getRequestedFile(tmpDir, "boot.*\\.img", linkedDir.toFile());

    assertThat(resolved).isEqualTo(validBoot.toRealPath().toFile());
  }

  @Test
  public void getRequestedFile_symlinkedRootDirectory_escapingSymlinkThrowsPathEscape()
      throws Exception {
    Path targetDir = tempFolder.newFolder("target_root_escape").toPath();
    Path outsideDir = tempFolder.newFolder("outside_root").toPath();
    Path outsideFile = Files.writeString(outsideDir.resolve("secret.img"), "secret");
    Path linkedParent = tempFolder.newFolder("linked_parent_escape").toPath();
    Path linkedDir = Files.createSymbolicLink(linkedParent.resolve("linked_dir"), targetDir);
    Files.createSymbolicLink(linkedDir.resolve("evil.img"), outsideFile);

    assertGetRequestedFileError(
        realResolver,
        "evil\\.img",
        linkedDir.toFile(),
        AndroidErrorId.ANDROID_GKI_ARTIFACT_PATH_ESCAPE);
  }

  @Test
  public void getRequestedFile_regexMatchesMultipleFiles_returnsDeterministicSortedFirst()
      throws Exception {
    File sourceDir = tempFolder.newFolder("boot_dir");
    Path secondMatch = sourceDir.toPath().resolve("b/boot-2.img");
    Path firstMatch = sourceDir.toPath().resolve("a/boot-1.img");

    when(mockLocalFileUtil.isDirExist(sourceDir.getAbsolutePath())).thenReturn(true);
    when(mockLocalFileUtil.isFileExist(firstMatch)).thenReturn(true);
    stubListFilesWithCandidates(sourceDir.toPath(), ImmutableList.of(secondMatch, firstMatch));

    File result = resolver.getRequestedFile(tmpDir, ".*/boot-.*\\.img", sourceDir);

    assertThat(result).isEqualTo(firstMatch.toFile());
  }

  @Test
  public void getRequestedFile_regexMatchesValidFirstAndInvalidLaterSymlink_returnsFirstMatch()
      throws Exception {
    Path baseDir = tempFolder.newFolder("base_dir_first_valid").toPath();
    Path outsideDir = tempFolder.newFolder("outside_dir_later").toPath();
    Path outsideFile = Files.writeString(outsideDir.resolve("secret.img"), "secret");
    Path validFirst = Files.writeString(baseDir.resolve("boot-a.img"), "boot-a-bytes");
    Files.createSymbolicLink(baseDir.resolve("boot-y.img"), Path.of("missing.img"));
    Files.createSymbolicLink(baseDir.resolve("boot-z.img"), outsideFile);

    File result = realResolver.getRequestedFile(tmpDir, "boot-.*\\.img", baseDir.toFile());

    assertThat(result).isEqualTo(validFirst.toFile());
  }

  @Test
  public void getRequestedFile_regexSkipsInTreeDirectorySymlink_returnsNextRegularFile()
      throws Exception {
    Path baseDir = tempFolder.newFolder("base_dir_dir_symlink").toPath();
    Path subDir = Files.createDirectories(baseDir.resolve("subdir"));
    Files.createSymbolicLink(baseDir.resolve("boot-a.img"), subDir);
    Path validBoot = Files.writeString(baseDir.resolve("boot-b.img"), "boot-b-bytes");

    File result = realResolver.getRequestedFile(tmpDir, "boot-.*\\.img", baseDir.toFile());

    assertThat(result).isEqualTo(validBoot.toFile());
  }

  @Test
  public void getRequestedFile_regexDoesNotFollowEscapingDirectorySymlink_throwsNotFound()
      throws Exception {
    Path baseDir = tempFolder.newFolder("base_dir_escape_dir").toPath();
    Path outsideDir = tempFolder.newFolder("outside_dir_escape_dir").toPath();
    Files.writeString(outsideDir.resolve("boot-secret.img"), "secret");
    Files.createSymbolicLink(baseDir.resolve("linked_dir"), outsideDir);

    assertGetRequestedFileError(
        realResolver,
        "boot-.*\\.img",
        baseDir.toFile(),
        AndroidErrorId.ANDROID_GKI_ARTIFACT_NOT_FOUND);
  }

  @Test
  public void getRequestedFile_malformedRegex_throwsInvalidRegex() throws Exception {
    File sourceDir = tempFolder.newFolder("boot_dir");
    when(mockLocalFileUtil.isDirExist(sourceDir.getAbsolutePath())).thenReturn(true);

    MobileHarnessException exception =
        assertThrows(
            MobileHarnessException.class,
            () -> resolver.getRequestedFile(tmpDir, "[unclosed", sourceDir));

    assertThat(exception.getErrorId()).isEqualTo(AndroidErrorId.ANDROID_GKI_ARTIFACT_INVALID_REGEX);
    assertThat(exception).hasCauseThat().isInstanceOf(PatternSyntaxException.class);
  }

  @Test
  public void getRequestedFile_realZipExtractionEndToEnd_resolvesExactEntry() throws Exception {
    Path zipFile = tempFolder.getRoot().toPath().resolve("otatools_exact.zip");
    try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(zipFile))) {
      zos.putNextEntry(new ZipEntry("bin/avbtool"));
      zos.write("#!/bin/sh\n".getBytes(UTF_8));
      zos.closeEntry();
    }

    File avbtool = realResolver.getRequestedFile(tmpDir, "bin/avbtool", zipFile.toFile());

    assertThat(Files.readString(avbtool.toPath())).isEqualTo("#!/bin/sh\n");
  }

  @Test
  public void getRequestedFile_realZipExtractionEndToEnd_resolvesRegexEntry() throws Exception {
    Path zipFile = tempFolder.getRoot().toPath().resolve("otatools_regex.zip");
    try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(zipFile))) {
      zos.putNextEntry(new ZipEntry("nested/boot-6.12.img"));
      zos.write("boot-image-content".getBytes(UTF_8));
      zos.closeEntry();
    }

    File bootImg = realResolver.getRequestedFile(tmpDir, "boot-.*\\.img", zipFile.toFile());

    assertThat(Files.readString(bootImg.toPath())).isEqualTo("boot-image-content");
  }

  @Test
  public void resolveSourceDir_zip_returnsExtractedDir() throws Exception {
    File sourceZip = new File("/path/to/otatools.zip");
    Path extractedDir = tempFolder.newFolder("otatools_extracted_dir").toPath();
    when(mockLocalFileUtil.createTempDir(tmpDir, "otatools.zip_")).thenReturn(extractedDir);

    Optional<Path> result = resolver.resolveSourceDir(tmpDir, sourceZip);

    assertThat(result).hasValue(extractedDir);
  }

  @Test
  public void resolveSourceDir_repeatedZipWithDifferentTmpDir_returnsCachedFirstDir()
      throws Exception {
    File sourceZip = new File("/path/to/otatools.zip");
    Path otherTmpDir = tempFolder.newFolder("other_tmp").toPath();
    Path extractedDir = tempFolder.newFolder("otatools_cached").toPath();
    when(mockLocalFileUtil.createTempDir(tmpDir, "otatools.zip_")).thenReturn(extractedDir);
    Optional<Path> unusedFirstDir = resolver.resolveSourceDir(tmpDir, sourceZip);

    Optional<Path> secondZipDir = resolver.resolveSourceDir(otherTmpDir, sourceZip);

    assertThat(secondZipDir).hasValue(extractedDir);
  }

  @Test
  public void resolveSourceDir_repeatedZipWithDifferentTmpDir_unzipsOnceInFirstTmpDir()
      throws Exception {
    File sourceZip = new File("/path/to/otatools.zip");
    Path otherTmpDir = tempFolder.newFolder("other_tmp_verify").toPath();
    Path extractedDir = tempFolder.newFolder("otatools_cached_verify").toPath();
    when(mockLocalFileUtil.createTempDir(tmpDir, "otatools.zip_")).thenReturn(extractedDir);

    Optional<Path> unusedFirstDir = resolver.resolveSourceDir(tmpDir, sourceZip);
    Optional<Path> unusedSecondDir = resolver.resolveSourceDir(otherTmpDir, sourceZip);

    verify(mockLocalFileUtil).unzipFile(sourceZip.toPath(), extractedDir);
    verify(mockLocalFileUtil, never()).createTempDir(otherTmpDir, "otatools.zip_");
  }

  @Test
  public void resolveSourceDir_directory_returnsDirectoryPath() throws Exception {
    File sourceDir = tempFolder.newFolder("source_dir");

    Optional<Path> dirResult = realResolver.resolveSourceDir(tmpDir, sourceDir);

    assertThat(dirResult).hasValue(sourceDir.toPath());
  }

  @Test
  public void resolveSourceDir_plainFile_returnsEmpty() throws Exception {
    File plainFile = tempFolder.newFile("boot.img");

    Optional<Path> plainResult = realResolver.resolveSourceDir(tmpDir, plainFile);

    assertThat(plainResult).isEmpty();
  }

  @Test
  public void resolveSourceDir_missingPath_returnsEmpty() throws Exception {
    File missingFile = tempFolder.getRoot().toPath().resolve("missing.img").toFile();

    Optional<Path> missingResult = realResolver.resolveSourceDir(tmpDir, missingFile);

    assertThat(missingResult).isEmpty();
  }

  @Test
  public void resolveExactFileInDir_existingRegularFile_returnsPath() throws Exception {
    Path baseDir = tempFolder.newFolder("exact_base").toPath();
    Path binDir = Files.createDirectories(baseDir.resolve("bin"));
    Path avbtool = Files.writeString(binDir.resolve("avbtool"), "avbtool");
    File diagnosticSource = new File("/diag/otatools.zip");

    Optional<Path> result =
        realResolver.resolveExactFileInDir(baseDir, "bin/avbtool", diagnosticSource);

    assertThat(result).hasValue(avbtool);
  }

  @Test
  public void resolveExactFileInDir_missingOrDirectory_returnsEmpty(
      @TestParameter({"bin/missing", "bin"}) String requestedPath) throws Exception {
    Path baseDir = tempFolder.newFolder("exact_base_empty").toPath();
    Files.createDirectories(baseDir.resolve("bin"));
    File diagnosticSource = new File("/diag/otatools.zip");

    Optional<Path> result =
        realResolver.resolveExactFileInDir(baseDir, requestedPath, diagnosticSource);

    assertThat(result).isEmpty();
  }

  @Test
  public void resolveExactFileInDir_invalidName_throwsInvalidName() throws Exception {
    Path baseDir = tempFolder.newFolder("exact_base_invalid").toPath();
    File diagnosticSource = new File("/diag/otatools.zip");

    MobileHarnessException exception =
        assertThrows(
            MobileHarnessException.class,
            () -> realResolver.resolveExactFileInDir(baseDir, "../escape", diagnosticSource));

    assertThat(exception.getErrorId()).isEqualTo(AndroidErrorId.ANDROID_GKI_ARTIFACT_INVALID_NAME);
  }

  @Test
  public void findFileInArchiveOrDir_realZipEndToEnd_extractsOnlyRequestedEntry() throws Exception {
    Path zipFile = tempFolder.getRoot().toPath().resolve("device_image_selective.zip");
    try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(zipFile))) {
      zos.putNextEntry(new ZipEntry("boot.img"));
      zos.write("boot-bytes".getBytes(UTF_8));
      zos.closeEntry();
      zos.putNextEntry(new ZipEntry("system.img"));
      zos.write("system-bytes".getBytes(UTF_8));
      zos.closeEntry();
    }

    Optional<File> result =
        realResolver.findFileInArchiveOrDir(tmpDir, "boot.img", zipFile.toFile());

    assertThat(result).isPresent();
    assertThat(Files.readString(result.get().toPath())).isEqualTo("boot-bytes");
    assertThat(Files.exists(result.get().toPath().resolveSibling("system.img"))).isFalse();
  }

  @Test
  public void findFileInArchiveOrDir_repeatedZipLookup_reusesExtractedFile() throws Exception {
    File deviceImageZip = new File("/path/to/device_image.zip");
    Path deviceImageDestDir = tempFolder.newFolder("device_image_cached").toPath();
    Path deviceBootImg = deviceImageDestDir.resolve("boot.img");
    when(mockLocalFileUtil.createTempDir(tmpDir, "device_image.zip_"))
        .thenReturn(deviceImageDestDir);
    when(mockLocalFileUtil.isFileExist(deviceBootImg)).thenReturn(false, true, true);

    Optional<File> unusedFirst =
        resolver.findFileInArchiveOrDir(tmpDir, "boot.img", deviceImageZip);
    Optional<File> unusedSecond =
        resolver.findFileInArchiveOrDir(tmpDir, "boot.img", deviceImageZip);

    verify(mockLocalFileUtil)
        .unzipFile(deviceImageZip.toString(), "boot.img", deviceImageDestDir.toString());
  }

  @Test
  public void findFileInArchiveOrDir_missingFirstZipEntry_reusesExtractTempDir() throws Exception {
    File deviceImageZip = new File("/path/to/device_image.zip");
    Path deviceImageDestDir = tempFolder.newFolder("device_image_reuse").toPath();
    Path deviceVendorDlkmImg = deviceImageDestDir.resolve("vendor_dlkm.img");
    when(mockLocalFileUtil.createTempDir(tmpDir, "device_image.zip_"))
        .thenReturn(deviceImageDestDir);
    when(mockLocalFileUtil.unzipFile(
            deviceImageZip.toString(), "boot.img", deviceImageDestDir.toString()))
        .thenThrow(
            new MobileHarnessException(
                BasicErrorId.LOCAL_FILE_UNZIP_FILENAME_NOT_MATCHED, "filename not matched"));
    when(mockLocalFileUtil.isFileExist(deviceVendorDlkmImg)).thenReturn(false, true);

    Optional<File> unusedMissing =
        resolver.findFileInArchiveOrDir(tmpDir, "boot.img", deviceImageZip);
    Optional<File> unusedPresent =
        resolver.findFileInArchiveOrDir(tmpDir, "vendor_dlkm.img", deviceImageZip);

    verify(mockLocalFileUtil).createTempDir(tmpDir, "device_image.zip_");
  }

  @Test
  public void findFileInArchiveOrDir_missingZipEntry_returnsEmpty() throws Exception {
    Path zipFile = tempFolder.getRoot().toPath().resolve("device_image_missing.zip");
    try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(zipFile))) {
      zos.putNextEntry(new ZipEntry("dtbo.img"));
      zos.write("dtbo".getBytes(UTF_8));
      zos.closeEntry();
    }

    Optional<File> result =
        realResolver.findFileInArchiveOrDir(tmpDir, "boot.img", zipFile.toFile());

    assertThat(result).isEmpty();
  }

  @Test
  public void findFileInArchiveOrDir_corruptZip_throwsUnzipError() throws Exception {
    File deviceImageZip = new File("/path/to/device_image.zip");
    Path deviceImageDestDir = tempFolder.newFolder("device_image_corrupt").toPath();
    when(mockLocalFileUtil.createTempDir(tmpDir, "device_image.zip_"))
        .thenReturn(deviceImageDestDir);
    when(mockLocalFileUtil.unzipFile(
            deviceImageZip.toString(), "boot.img", deviceImageDestDir.toString()))
        .thenThrow(
            new MobileHarnessException(
                BasicErrorId.LOCAL_FILE_UNZIP_PARTICULAR_FILES_ERROR, "corrupt zip"));

    MobileHarnessException exception =
        assertThrows(
            MobileHarnessException.class,
            () -> resolver.findFileInArchiveOrDir(tmpDir, "boot.img", deviceImageZip));

    assertThat(exception.getErrorId())
        .isEqualTo(BasicErrorId.LOCAL_FILE_UNZIP_PARTICULAR_FILES_ERROR);
  }

  @Test
  public void findFileInArchiveOrDir_escapingSymlinkInZipExtractDir_throwsPathEscape()
      throws Exception {
    Path deviceImageDestDir = tempFolder.newFolder("device_image_escape").toPath();
    Path outsideSecret = Files.writeString(tempFolder.newFile("secret_boot.img").toPath(), "bad");
    Files.createSymbolicLink(deviceImageDestDir.resolve("boot.img"), outsideSecret);
    when(mockLocalFileUtil.createTempDir(tmpDir, "device_image.zip_"))
        .thenReturn(deviceImageDestDir);

    MobileHarnessException exception =
        assertThrows(
            MobileHarnessException.class,
            () ->
                resolver.findFileInArchiveOrDir(
                    tmpDir, "boot.img", new File("/path/to/device_image.zip")));

    assertThat(exception.getErrorId()).isEqualTo(AndroidErrorId.ANDROID_GKI_ARTIFACT_PATH_ESCAPE);
  }

  @Test
  public void findFileInArchiveOrDir_directoryExistingFile_returnsFile() throws Exception {
    Path deviceImageDir = tempFolder.newFolder("device_image_dir_hit").toPath();
    Path bootImg = Files.writeString(deviceImageDir.resolve("boot.img"), "boot");

    Optional<File> result =
        realResolver.findFileInArchiveOrDir(tmpDir, "boot.img", deviceImageDir.toFile());

    assertThat(result).hasValue(bootImg.toFile());
  }

  @Test
  public void findFileInArchiveOrDir_directoryMissingFile_returnsEmpty() throws Exception {
    File deviceImageDir = tempFolder.newFolder("device_image_dir_miss");

    Optional<File> result = realResolver.findFileInArchiveOrDir(tmpDir, "boot.img", deviceImageDir);

    assertThat(result).isEmpty();
  }

  @Test
  public void findFileInArchiveOrDir_regularFile_returnsEmpty() throws Exception {
    File regularDeviceImage = tempFolder.newFile("single_boot.img");

    Optional<File> result =
        realResolver.findFileInArchiveOrDir(tmpDir, "boot.img", regularDeviceImage);

    assertThat(result).isEmpty();
  }

  @Test
  public void findFileInArchiveOrDir_zipWildcardOrOptionName_throwsInvalidName(
      @TestParameter({"*.img", "boot?.img", "boot[1].img", "-x", "boot\\1.img"})
          String requestedFileName) {
    File deviceImageZip = new File("/path/to/device_image.zip");

    MobileHarnessException exception =
        assertThrows(
            MobileHarnessException.class,
            () -> realResolver.findFileInArchiveOrDir(tmpDir, requestedFileName, deviceImageZip));

    assertThat(exception.getErrorId()).isEqualTo(AndroidErrorId.ANDROID_GKI_ARTIFACT_INVALID_NAME);
  }

  private void assertGetRequestedFileError(
      GkiArtifactResolver targetResolver,
      String requestedFileName,
      File sourceFile,
      AndroidErrorId expectedErrorId) {
    MobileHarnessException exception =
        assertThrows(
            MobileHarnessException.class,
            () -> targetResolver.getRequestedFile(tmpDir, requestedFileName, sourceFile));
    assertThat(exception.getErrorId()).isEqualTo(expectedErrorId);
  }

  private void stubListFilesWithCandidates(Path dirPath, List<Path> candidates) throws Exception {
    when(mockLocalFileUtil.listFilePaths(eq(dirPath), eq(true), any()))
        .thenAnswer(invocation -> {
          DirectoryStream.Filter<Path> filter = invocation.getArgument(2);
          ImmutableList.Builder<Path> matched = ImmutableList.builder();
          for (Path candidatePath : candidates) {
            if (filter.accept(candidatePath)) {
              matched.add(candidatePath);
            }
          }
          return matched.build();
        });
  }
}
