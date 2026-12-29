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

package com.google.devtools.mobileharness.shared.util.file.local;

import static com.google.common.base.Throwables.getStackTraceAsString;
import static com.google.common.truth.Truth.assertThat;
import static com.google.common.truth.Truth.assertWithMessage;
import static java.nio.charset.StandardCharsets.UTF_8;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;
import static java.util.concurrent.TimeUnit.SECONDS;
import static java.util.stream.Collectors.joining;
import static org.junit.Assert.assertThrows;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;
import com.google.devtools.mobileharness.api.model.error.BasicErrorId;
import com.google.devtools.mobileharness.api.model.error.MobileHarnessException;
import com.google.devtools.mobileharness.shared.util.command.Command;
import com.google.devtools.mobileharness.shared.util.command.CommandExecutor;
import com.google.devtools.mobileharness.shared.util.command.CommandFailureException;
import com.google.errorprone.annotations.CanIgnoreReturnValue;
import java.io.BufferedWriter;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.jar.Attributes;
import java.util.jar.JarOutputStream;
import java.util.jar.Manifest;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.junit.runners.JUnit4;

@RunWith(JUnit4.class)
public final class LocalFileUtilTest {

  @Rule public final TemporaryFolder tempFolder = new TemporaryFolder();

  // Runs the real operations on real files, so that the tests below describe behavior that callers
  // see and hold for any implementation.
  private final LocalFileUtil fileUtil = new LocalFileUtil();

  @Test
  public void appendToFile_missingDestination_createsFile() throws Exception {
    Path src = writeFile(tempDir().resolve("src.txt"), "hello");
    Path dst = tempDir().resolve("dst.txt");

    fileUtil.appendToFile(src, dst);

    assertThat(Files.readString(dst)).isEqualTo("hello");
    assertThat(hasOpenFdFor(src)).isFalse();
    assertThat(hasOpenFdFor(dst)).isFalse();
  }

  @Test
  public void appendToFile_existingDestination_appendsBytesAndClosesFiles() throws Exception {
    byte[] expected = randomBytes(32 * 1024 + 140);
    Path dst = tempDir().resolve("dst.bin");
    Path src = tempDir().resolve("src.bin");
    Files.write(dst, Arrays.copyOf(expected, 123));
    Files.write(src, Arrays.copyOfRange(expected, 123, expected.length));

    fileUtil.appendToFile(src, dst);

    assertThat(Files.readAllBytes(dst)).isEqualTo(expected);
    assertThat(hasOpenFdFor(src)).isFalse();
    assertThat(hasOpenFdFor(dst)).isFalse();
  }

  @Test
  public void appendToFile_sameFile_throwsWithoutModifyingFile() throws Exception {
    Path file = writeFile(tempDir().resolve("same.txt"), "content");

    MobileHarnessException thrown =
        assertThrows(MobileHarnessException.class, () -> fileUtil.appendToFile(file, file));

    assertThat(thrown.getErrorId()).isEqualTo(BasicErrorId.LOCAL_FILE_APPEND_ERROR);
    assertThat(Files.readString(file)).isEqualTo("content");
  }

  @Test
  public void appendToFile_symlinkToSameFile_throwsWithoutModifyingFile() throws Exception {
    Path file = writeFile(tempDir().resolve("target.txt"), "content");
    Path link = Files.createSymbolicLink(tempDir().resolve("link.txt"), file);

    MobileHarnessException thrown =
        assertThrows(MobileHarnessException.class, () -> fileUtil.appendToFile(file, link));

    assertThat(thrown.getErrorId()).isEqualTo(BasicErrorId.LOCAL_FILE_APPEND_ERROR);
    assertThat(Files.readString(file)).isEqualTo("content");
  }

  @Test
  public void appendToFile_hardLinkToSameFile_throwsWithoutModifyingFile() throws Exception {
    Path file = writeFile(tempDir().resolve("target.txt"), "content");
    Path hardLink = Files.createLink(tempDir().resolve("hard_link.txt"), file);

    MobileHarnessException thrown =
        assertThrows(MobileHarnessException.class, () -> fileUtil.appendToFile(file, hardLink));

    assertThat(thrown.getErrorId()).isEqualTo(BasicErrorId.LOCAL_FILE_APPEND_ERROR);
    assertThat(Files.readString(file)).isEqualTo("content");
  }

  @Test
  public void checkDir_namedPipe_throwsLocalDirIsFile() throws Exception {
    Path fifo = tempDir().resolve("pipe");
    new CommandExecutor().exec(Command.of("mkfifo", "--", fifo.toString()));

    MobileHarnessException thrown =
        assertThrows(MobileHarnessException.class, () -> fileUtil.checkDir(fifo.toString()));

    assertThat(thrown.getErrorId()).isEqualTo(BasicErrorId.LOCAL_DIR_IS_FILE);
  }

  @Test
  public void copyFileOrDir_dirToMissingDestination_copiesTree() throws Exception {
    Path srcDir = tempDir().resolve("src");
    writeFile(srcDir.resolve("file.txt"), "top");
    writeFile(srcDir.resolve("sub/file.txt"), "nested");
    Path dstDir = tempDir().resolve("dst");

    fileUtil.copyFileOrDir(srcDir.toString(), dstDir.toString());

    assertThat(Files.readString(dstDir.resolve("file.txt"))).isEqualTo("top");
    assertThat(Files.readString(dstDir.resolve("sub/file.txt"))).isEqualTo("nested");
  }

  @Test
  public void copyFileOrDir_destinationIsExistingDir_copiesIntoDir() throws Exception {
    Path srcDir = tempDir().resolve("src");
    writeFile(srcDir.resolve("file.txt"), "content");
    Path dstDir = tempFolder.newFolder("dst").toPath();

    fileUtil.copyFileOrDir(srcDir, dstDir);

    assertThat(Files.readString(dstDir.resolve("src/file.txt"))).isEqualTo("content");
  }

  @Test
  public void copyFileOrDir_symlinkInTree_copiesLinkAsLink() throws Exception {
    Path srcDir = tempFolder.newFolder("src").toPath();
    Path target = writeFile(tempDir().resolve("target.txt"), "content");
    Files.createSymbolicLink(srcDir.resolve("link"), target);
    Path dstDir = tempDir().resolve("dst");

    fileUtil.copyFileOrDir(srcDir.toString(), dstDir.toString());

    assertThat(Files.readSymbolicLink(dstDir.resolve("link"))).isEqualTo(target);
  }

  @Test
  public void copyFileOrDirWithOverridingCopyOptions_withTimeout_dereferencesSymlink()
      throws Exception {
    Path target = writeFile(tempDir().resolve("target.txt"), "content");
    Path link = Files.createSymbolicLink(tempDir().resolve("link.txt"), target);
    Path dst = tempDir().resolve("copied.txt");

    fileUtil.copyFileOrDirWithOverridingCopyOptions(
        link, dst, ImmutableList.of("-rf", "-L"), Duration.ofMinutes(1));

    assertThat(Files.isSymbolicLink(dst)).isFalse();
    assertThat(Files.readString(dst)).isEqualTo("content");
  }

  @Test
  public void copyFileOrDirWithOverridingCopyOptions_nullTimeout_throws() {
    Path src = tempDir().resolve("src.txt");
    Path dst = tempDir().resolve("dst.txt");

    NullPointerException thrown =
        assertThrows(
            NullPointerException.class,
            () ->
                fileUtil.copyFileOrDirWithOverridingCopyOptions(
                    src, dst, ImmutableList.of("-rf", "-L"), /* timeout= */ null));

    assertThat(thrown).hasMessageThat().isEqualTo("Copy timeout must not be null");
  }

  @Test
  public void copyFileOrDirWithOverridingCopyOptions_nonPositiveTimeout_throws() {
    Path src = tempDir().resolve("src.txt");
    Path dst = tempDir().resolve("dst.txt");

    assertThrows(
        IllegalArgumentException.class,
        () ->
            fileUtil.copyFileOrDirWithOverridingCopyOptions(
                src, dst, ImmutableList.of("-rf", "-L"), Duration.ZERO));
    assertThrows(
        IllegalArgumentException.class,
        () ->
            fileUtil.copyFileOrDirWithOverridingCopyOptions(
                src, dst, ImmutableList.of("-rf", "-L"), Duration.ofSeconds(-1)));
  }

  @Test
  public void copyFileOrDir_trailingSlashToMissingDestination_copiesTree() throws Exception {
    Path srcDir = tempDir().resolve("src");
    writeFile(srcDir.resolve("file.txt"), "top");
    writeFile(srcDir.resolve("sub/file.txt"), "nested");
    Path missingDst = tempDir().resolve("dst_missing");

    fileUtil.copyFileOrDir(srcDir + "/", missingDst.toString());

    assertThat(Files.readString(missingDst.resolve("file.txt"))).isEqualTo("top");
    assertThat(Files.readString(missingDst.resolve("sub/file.txt"))).isEqualTo("nested");
  }

  @Test
  public void copyFileOrDir_doubledSlashesToExistingDir_copiesIntoDir() throws Exception {
    Path srcDir = tempDir().resolve("src");
    writeFile(srcDir.resolve("file.txt"), "top");
    writeFile(srcDir.resolve("sub/file.txt"), "nested");
    Path existingDst = tempFolder.newFolder("dst_existing").toPath();
    String doubledSrc = srcDir.getParent() + "//" + srcDir.getFileName() + "/";

    fileUtil.copyFileOrDir(doubledSrc, existingDst.toString());

    assertThat(Files.readString(existingDst.resolve("src/file.txt"))).isEqualTo("top");
    assertThat(Files.readString(existingDst.resolve("src/sub/file.txt"))).isEqualTo("nested");
  }

  @Test
  public void copyFileOrDir_invalidSourcePath_throwsCopyError() throws Exception {
    String dstDir = tempFolder.newFolder("dst").toString();

    MobileHarnessException thrown =
        assertThrows(
            MobileHarnessException.class, () -> fileUtil.copyFileOrDir("bad\0src", dstDir));

    assertThat(thrown.getErrorId()).isEqualTo(BasicErrorId.LOCAL_FILE_OR_DIR_COPY_ERROR);
    assertThat(thrown).hasCauseThat().isInstanceOf(InvalidPathException.class);
  }

  @Test
  public void copyFileOrDir_invalidDestinationPath_throwsCopyError() throws Exception {
    String srcDir = tempFolder.newFolder("src").toString();

    MobileHarnessException thrown =
        assertThrows(
            MobileHarnessException.class, () -> fileUtil.copyFileOrDir(srcDir, "bad\0dst"));

    assertThat(thrown.getErrorId()).isEqualTo(BasicErrorId.LOCAL_FILE_OR_DIR_COPY_ERROR);
    assertThat(thrown).hasCauseThat().isInstanceOf(InvalidPathException.class);
  }

  @Test
  public void changeFileOrDirGroup_leadingDashGroup_throwsChangeGroupError() throws Exception {
    String file = writeFile(tempDir().resolve("file.txt"), "hello").toString();
    String refArg = "--reference=" + file;

    MobileHarnessException thrown =
        assertThrows(
            MobileHarnessException.class, () -> fileUtil.changeFileOrDirGroup(file, refArg));

    assertThat(thrown.getErrorId()).isEqualTo(BasicErrorId.LOCAL_FILE_OR_DIR_CHANGE_GROUP_ERROR);
  }

  @Test
  public void changeFileOrDirOwner_leadingDashUser_throwsChangeOwnerError() throws Exception {
    String file = writeFile(tempDir().resolve("file.txt"), "hello").toString();
    String refArg = "--reference=" + file;

    MobileHarnessException thrown =
        assertThrows(
            MobileHarnessException.class, () -> fileUtil.changeFileOrDirOwner(file, refArg));

    assertThat(thrown.getErrorId()).isEqualTo(BasicErrorId.LOCAL_FILE_OR_DIR_CHANGE_OWNER_ERROR);
  }

  @Test
  public void mergeDir_emptyTargetDir_throwsWithoutRemovingSource() throws Exception {
    Path srcDir = tempFolder.newFolder("merge_src").toPath();
    Path srcFile = writeFile(srcDir.resolve("file.txt"), "keep");
    String srcDirPath = srcDir.toString();

    MobileHarnessException thrown =
        assertThrows(MobileHarnessException.class, () -> fileUtil.mergeDir(srcDirPath, ""));

    assertThat(thrown.getErrorId()).isEqualTo(BasicErrorId.LOCAL_DIR_MERGE_ERROR);
    assertThat(thrown).hasMessageThat().contains("targetDirPath");
    assertThat(Files.readString(srcFile)).isEqualTo("keep");
  }

  @Test
  public void extractTarGz_pathsWithSpaces_extractsArchive() throws Exception {
    Path srcDir = tempFolder.newFolder("tar_src").toPath();
    writeFile(srcDir.resolve("nested/file.txt"), "hello");
    Path tarGz = writeTarGz(tempDir().resolve("tar dir/my archive.tar.gz"), srcDir, "nested");
    Path dstDir = tempFolder.newFolder("extract dir").toPath();

    fileUtil.extractTarGz(tarGz, dstDir);

    assertThat(Files.readString(dstDir.resolve("nested/file.txt"))).isEqualTo("hello");
  }

  @Test
  public void extractTarGz_missingArchive_throwsTarExtractError() throws Exception {
    Path missing = tempDir().resolve("missing.tar.gz");
    Path dstDir = tempFolder.newFolder("extract").toPath();

    MobileHarnessException thrown =
        assertThrows(MobileHarnessException.class, () -> fileUtil.extractTarGz(missing, dstDir));

    assertThat(thrown.getErrorId()).isEqualTo(BasicErrorId.LOCAL_FILE_TAR_EXTRACT_ERROR);
  }

  @Test
  public void extractTarGz_invalidPath_throwsTarExtractError() throws Exception {
    String dstDir = tempFolder.newFolder("extract").toString();

    MobileHarnessException thrown =
        assertThrows(
            MobileHarnessException.class, () -> fileUtil.extractTarGz("bad\0.tgz", dstDir));

    assertThat(thrown.getErrorId()).isEqualTo(BasicErrorId.LOCAL_FILE_TAR_EXTRACT_ERROR);
    assertThat(thrown).hasCauseThat().isInstanceOf(InvalidPathException.class);
  }

  @Test
  public void getFileOrDirHumanReadableSize_dirWithFile_returnsSizeWithUnit() throws Exception {
    Path dir = tempFolder.newFolder("dir").toPath();
    Files.write(dir.resolve("file.bin"), randomBytes(100 * 1024));

    String size = fileUtil.getFileOrDirHumanReadableSize(dir.toString());

    assertThat(size).matches("[0-9.,]+[KMG]");
  }

  @Test
  public void getFileOrDirHumanReadableSize_pathWithSpaces_returnsSizeWithUnit() throws Exception {
    Path dir = tempFolder.newFolder("dir with spaces").toPath();
    Path file = dir.resolve("file with spaces.bin");
    Files.write(file, randomBytes(100 * 1024));

    String size = fileUtil.getFileOrDirHumanReadableSize(file.toString());

    assertThat(size).matches("[0-9.,]+[KMG]");
  }

  @Test
  public void getFileOrDirSize_dirWithFile_returnsAtLeastFileSize() throws Exception {
    Path dir = tempFolder.newFolder("dir").toPath();
    Files.write(dir.resolve("file.bin"), randomBytes(100 * 1024));

    long size = fileUtil.getFileOrDirSize(dir.toString());

    assertThat(size).isAtLeast(100 * 1024L);
  }

  @Test
  public void getFileOrDirSize_blocksizeEnv_ignoresBlocksizeAndUsesKibibytes() throws Exception {
    Path file = tempDir().resolve("file.bin");
    Files.write(file, randomBytes(100 * 1024));
    LocalFileUtil blocksize512FileUtil =
        new LocalFileUtil(new CommandExecutor().updateBaseEnvironment("BLOCKSIZE", "512"));
    LocalFileUtil blocksize1024FileUtil =
        new LocalFileUtil(new CommandExecutor().updateBaseEnvironment("BLOCKSIZE", "1024"));

    long size512 = blocksize512FileUtil.getFileOrDirSize(file.toString());
    long size1024 = blocksize1024FileUtil.getFileOrDirSize(file.toString());

    assertThat(size512).isEqualTo(size1024);
    assertThat(size512).isAtLeast(100 * 1024L);
  }

  @Test
  public void grantFileOrDirFullAccessRecursively_nestedTree_grantsFullAccessAtEveryDepth()
      throws Exception {
    Path dir = tempFolder.newFolder("dir").toPath();
    Path deepFile = writeFile(dir.resolve("sub/deep/file.txt"), "content");
    Files.setPosixFilePermissions(deepFile, PosixFilePermissions.fromString("r--------"));
    Files.setPosixFilePermissions(dir, PosixFilePermissions.fromString("rwx------"));

    fileUtil.grantFileOrDirFullAccessRecursively(dir.toString());

    assertThat(permissions(dir)).isEqualTo("rwxrwxrwx");
    assertThat(permissions(deepFile.getParent())).isEqualTo("rwxrwxrwx");
    assertThat(permissions(deepFile)).isEqualTo("rwxrwxrwx");
  }

  @Test
  public void grantFileOrDirFullAccessRecursively_nestedSymlink_keepsLinkTargetPermissions()
      throws Exception {
    Path outsideDir = tempFolder.newFolder("outside").toPath();
    Files.setPosixFilePermissions(outsideDir, PosixFilePermissions.fromString("rwx------"));
    Path dir = tempFolder.newFolder("dir").toPath();
    Files.setPosixFilePermissions(dir, PosixFilePermissions.fromString("rwx------"));
    Files.createSymbolicLink(dir.resolve("link"), outsideDir);

    fileUtil.grantFileOrDirFullAccessRecursively(dir);

    assertThat(permissions(dir)).isEqualTo("rwxrwxrwx");
    assertThat(permissions(outsideDir)).isEqualTo("rwx------");
  }

  @Test
  public void
      grantFileOrDirFullAccessRecursively_topAndDirectChildrenFullAccess_grantsDeepDescendant()
          throws Exception {
    Path dir = tempFolder.newFolder("dir").toPath();
    Path subDir = Files.createDirectory(dir.resolve("sub"));
    Path deepFile = writeFile(subDir.resolve("deep.txt"), "content");
    Files.setPosixFilePermissions(dir, PosixFilePermissions.fromString("rwxrwxrwx"));
    Files.setPosixFilePermissions(subDir, PosixFilePermissions.fromString("rwxrwxrwx"));
    Files.setPosixFilePermissions(deepFile, PosixFilePermissions.fromString("rw-------"));

    fileUtil.grantFileOrDirFullAccessRecursively(dir);

    assertThat(permissions(deepFile)).isEqualTo("rwxrwxrwx");
  }

  @Test
  public void hardLinkFile_newLink_linksToSameFile() throws Exception {
    Path target = writeFile(tempDir().resolve("target.txt"), "content");
    Path link = tempDir().resolve("link");

    fileUtil.hardLinkFile(target.toString(), link.toString());

    assertThat(Files.isSymbolicLink(link)).isFalse();
    assertThat(Files.isSameFile(link, target)).isTrue();
  }

  @Test
  public void hardLinkFile_linkNameIsExistingFile_replacesFile() throws Exception {
    Path target = writeFile(tempDir().resolve("target.txt"), "new");
    Path link = writeFile(tempDir().resolve("link"), "old");

    fileUtil.hardLinkFile(target.toString(), link.toString());

    assertThat(Files.isSameFile(link, target)).isTrue();
  }

  @Test
  public void hardLinkFile_targetIsDir_throwsFileIsDir() throws Exception {
    String targetDir = tempFolder.newFolder("target").toString();
    String link = tempDir().resolve("link").toString();

    MobileHarnessException thrown =
        assertThrows(MobileHarnessException.class, () -> fileUtil.hardLinkFile(targetDir, link));

    assertThat(thrown.getErrorId()).isEqualTo(BasicErrorId.LOCAL_FILE_IS_DIR);
  }

  @Test
  public void isZipFileValid_validZip_returnsTrueAndClosesFile() throws Exception {
    Path zip = writeZipFile(tempDir().resolve("valid.zip"), "entry.txt", "content");

    boolean valid = fileUtil.isZipFileValid(zip.toString());

    assertThat(valid).isTrue();
    assertThat(hasOpenFdFor(zip)).isFalse();
  }

  @Test
  public void isZipFileValid_invalidZip_returnsFalse() throws Exception {
    Path file = writeFile(tempDir().resolve("not_a_zip.txt"), "not a zip");

    boolean valid = fileUtil.isZipFileValid(file.toString());

    assertThat(valid).isFalse();
  }

  @Test
  public void isZipFileValid_missingFile_returnsFalse() {
    boolean valid = fileUtil.isZipFileValid(tempDir().resolve("missing.zip").toString());

    assertThat(valid).isFalse();
  }

  @Test
  public void linkFileOrDir_newLink_createsSymlinkToTarget() throws Exception {
    Path target = writeFile(tempDir().resolve("target.txt"), "content");
    Path link = tempDir().resolve("link");

    fileUtil.linkFileOrDir(target.toString(), link.toString());

    assertThat(Files.readSymbolicLink(link)).isEqualTo(target);
  }

  @Test
  public void linkFileOrDir_relativeTarget_keepsTargetAsWritten() throws Exception {
    // Pins observed ln -sf behavior rather than an intended contract: checkFileOrDir validates a
    // relative target against the working directory, while ln stores the path verbatim (resolved
    // against the link's parent directory, leaving it dangling when the two differ).
    Path target = writeFile(tempDir().resolve("target.txt"), "content");
    Path relativeTarget = Path.of("").toAbsolutePath().relativize(target.toAbsolutePath());
    Path link = tempDir().resolve("link");

    fileUtil.linkFileOrDir(relativeTarget.toString(), link.toString());

    assertThat(Files.readSymbolicLink(link)).isEqualTo(relativeTarget);
  }

  @Test
  public void linkFileOrDir_linkNameIsExistingFile_replacesFileWithLink() throws Exception {
    Path target = writeFile(tempDir().resolve("target.txt"), "content");
    Path link = writeFile(tempDir().resolve("link"), "old");

    fileUtil.linkFileOrDir(target.toString(), link.toString());

    assertThat(Files.readSymbolicLink(link)).isEqualTo(target);
  }

  @Test
  public void linkFileOrDir_linkNameIsDanglingSymlink_replacesLink() throws Exception {
    Path target = writeFile(tempDir().resolve("target.txt"), "content");
    Path link = Files.createSymbolicLink(tempDir().resolve("link"), tempDir().resolve("missing"));

    fileUtil.linkFileOrDir(target.toString(), link.toString());

    assertThat(Files.readSymbolicLink(link)).isEqualTo(target);
  }

  @Test
  public void linkFileOrDir_missingTarget_throwsNotFound() {
    String missingTarget = tempDir().resolve("missing").toString();
    String link = tempDir().resolve("link").toString();

    MobileHarnessException thrown =
        assertThrows(
            MobileHarnessException.class, () -> fileUtil.linkFileOrDir(missingTarget, link));

    assertThat(thrown.getErrorId()).isEqualTo(BasicErrorId.LOCAL_FILE_OR_DIR_NOT_FOUND);
  }

  @Test
  public void listAllFilesBeenLinked_nestedLinks_returnsLinkTargetsAsWritten() throws Exception {
    Path dir = tempFolder.newFolder("dir").toPath();
    Path target = writeFile(tempDir().resolve("target.txt"), "content");
    Files.createSymbolicLink(dir.resolve("absolute_link"), target);
    Files.createDirectory(dir.resolve("sub"));
    Files.createSymbolicLink(dir.resolve("sub/relative_link"), Path.of("../relative_target"));

    Set<String> linkedFiles = fileUtil.listAllFilesBeenLinked(dir.toString());

    assertThat(linkedFiles).containsExactly(target.toString(), "../relative_target");
  }

  @Test
  public void listDirs_withDepthRecursively_excludesRegularFiles() throws Exception {
    Path root = tempFolder.newFolder("root").toPath();
    Path sub1 = Files.createDirectory(root.resolve("sub1"));
    Path sub2 = Files.createDirectory(sub1.resolve("sub2"));
    writeFile(root.resolve("top.txt"), "top");
    writeFile(sub1.resolve("nested.txt"), "nested");

    List<String> dirs =
        fileUtil.listDirs(
            root.toString(), /* depth= */ 2, /* recursively= */ true, /* fileFilter= */ null);

    assertThat(dirs)
        .containsExactly(sub1.toAbsolutePath().toString(), sub2.toAbsolutePath().toString());
  }

  @Test
  public void listDirs_withDepthRecursivelyAndFilter_skipsFilterForRegularFiles() throws Exception {
    Path root = tempFolder.newFolder("root").toPath();
    Path sub = Files.createDirectory(root.resolve("sub"));
    writeFile(root.resolve("top.txt"), "top");
    List<File> visited = new ArrayList<>();

    List<String> dirs =
        fileUtil.listDirs(
            root.toString(),
            /* depth= */ 1,
            /* recursively= */ true,
            entry -> {
              visited.add(entry);
              return true;
            });

    assertThat(dirs).containsExactly(sub.toAbsolutePath().toString());
    assertThat(visited).containsExactly(sub.toFile());
  }

  @Test
  public void listFiles_recursivelyWithDirFilter_appliesFilterAtNestedDepths() throws Exception {
    Path root = tempFolder.newFolder("root").toPath();
    Path topFile = writeFile(root.resolve("top.txt"), "top");
    Path keptNestedFile = writeFile(root.resolve("keep/keep_nested/a.txt"), "a");
    writeFile(root.resolve("keep/skip_nested/b.txt"), "b");
    writeFile(root.resolve("skip/keep_child/c.txt"), "c");

    List<File> files =
        fileUtil.listFiles(
            root.toString(),
            /* recursively= */ true,
            /* fileFilter= */ null,
            dir -> dir.getName().startsWith("keep"));

    assertThat(files).containsExactly(topFile.toFile(), keptNestedFile.toFile());
  }

  @Test
  public void moveFileOrDir_destinationMissing_renamesFile() throws Exception {
    Path src = writeFile(tempDir().resolve("src.txt"), "content");
    Path dst = tempDir().resolve("dst.txt");

    fileUtil.moveFileOrDir(src.toString(), dst.toString());

    assertThat(Files.exists(src)).isFalse();
    assertThat(Files.readString(dst)).isEqualTo("content");
  }

  @Test
  public void moveFileOrDir_destinationIsExistingDir_movesFileIntoDir() throws Exception {
    Path src = writeFile(tempDir().resolve("src.txt"), "content");
    Path dstDir = tempFolder.newFolder("dst").toPath();

    fileUtil.moveFileOrDir(src, dstDir);

    assertThat(Files.exists(src)).isFalse();
    assertThat(Files.readString(dstDir.resolve("src.txt"))).isEqualTo("content");
  }

  @Test
  public void moveFileOrDir_destinationIsExistingFile_overwritesFile() throws Exception {
    Path src = writeFile(tempDir().resolve("src.txt"), "new");
    Path dst = writeFile(tempDir().resolve("dst.txt"), "old");

    fileUtil.moveFileOrDir(src.toString(), dst.toString());

    assertThat(Files.exists(src)).isFalse();
    assertThat(Files.readString(dst)).isEqualTo("new");
  }

  @Test
  public void moveFileOrDir_dirToMissingDestination_renamesDir() throws Exception {
    Path srcDir = tempDir().resolve("src");
    writeFile(srcDir.resolve("file.txt"), "content");
    Path dstDir = tempDir().resolve("dst");

    fileUtil.moveFileOrDir(srcDir.toString(), dstDir.toString());

    assertThat(Files.exists(srcDir)).isFalse();
    assertThat(Files.readString(dstDir.resolve("file.txt"))).isEqualTo("content");
  }

  @Test
  public void moveFileOrDir_dirToExistingDir_movesDirIntoDir() throws Exception {
    Path srcDir = tempDir().resolve("src");
    writeFile(srcDir.resolve("file.txt"), "content");
    Path dstDir = tempFolder.newFolder("dst").toPath();

    fileUtil.moveFileOrDir(srcDir.toString(), dstDir.toString());

    assertThat(Files.exists(srcDir)).isFalse();
    assertThat(Files.readString(dstDir.resolve("src/file.txt"))).isEqualTo("content");
  }

  @Test
  public void readBinaryFile_existingFile_returnsAllBytes() throws Exception {
    byte[] expected = randomBytes(32 * 1024 + 17);
    Path file = tempDir().resolve("data.bin");
    Files.write(file, expected);

    byte[] actual = fileUtil.readBinaryFile(file.toString());

    assertThat(actual).isEqualTo(expected);
    assertThat(hasOpenFdFor(file)).isFalse();
  }

  @Test
  public void readFile_existingFile_returnsContentAndClosesFile() throws Exception {
    Path file = writeFile(tempDir().resolve("file.txt"), "hello\nworld");

    String content = fileUtil.readFile(file.toString());

    assertThat(content).isEqualTo("hello\nworld");
    assertThat(hasOpenFdFor(file)).isFalse();
  }

  @Test
  public void readFileHead_fileLongerThanTenLines_returnsFirstTenLines() throws Exception {
    Path file = writeFile(tempDir().resolve("file.txt"), "1\n2\n3\n4\n5\n6\n7\n8\n9\n10\n11\n12\n");

    String head = fileUtil.readFileHead(file.toString());

    assertThat(head).isEqualTo("1\n2\n3\n4\n5\n6\n7\n8\n9\n10\n");
  }

  @Test
  public void readFileHead_shortFileWithoutTrailingNewline_returnsContentWithoutTrailingNewline()
      throws Exception {
    Path file = writeFile(tempDir().resolve("file.txt"), "a\nb");

    String head = fileUtil.readFileHead(file.toString());

    assertThat(head).isEqualTo("a\nb");
  }

  @Test
  public void readLineListFromFile_existingFile_returnsLinesAndClosesFile() throws Exception {
    Path file = writeFile(tempDir().resolve("lines.txt"), "first\nsecond\nfirst\n");

    List<String> lines = fileUtil.readLineListFromFile(file.toString());

    assertThat(lines).containsExactly("first", "second", "first").inOrder();
    assertThat(hasOpenFdFor(file)).isFalse();
  }

  @Test
  public void readLineListFromFile_missingFile_throwsReadLinesError() {
    String missing = tempDir().resolve("missing.txt").toString();

    MobileHarnessException thrown =
        assertThrows(MobileHarnessException.class, () -> fileUtil.readLineListFromFile(missing));

    assertThat(thrown.getErrorId()).isEqualTo(BasicErrorId.LOCAL_FILE_READ_LINES_FROM_FILE);
  }

  @Test
  public void readLineSetFromFiles_multipleFiles_returnsUniqueLinesAndClosesFiles()
      throws Exception {
    Path first = writeFile(tempDir().resolve("first.txt"), "a\nb\n");
    Path second = writeFile(tempDir().resolve("second.txt"), "b\nc\n");

    Set<String> lines =
        fileUtil.readLineSetFromFiles(ImmutableList.of(first.toString(), second.toString()));

    assertThat(lines).containsExactly("a", "b", "c");
    assertThat(hasOpenFdFor(first)).isFalse();
    assertThat(hasOpenFdFor(second)).isFalse();
  }

  @Test
  public void readLineSetFromFiles_missingFile_throwsReadLinesSetErrorAndClosesPriorFiles()
      throws Exception {
    Path existing = writeFile(tempDir().resolve("existing.txt"), "a\n");
    ImmutableList<String> files =
        ImmutableList.of(existing.toString(), tempDir().resolve("missing.txt").toString());

    MobileHarnessException thrown =
        assertThrows(MobileHarnessException.class, () -> fileUtil.readLineSetFromFiles(files));

    assertThat(thrown.getErrorId()).isEqualTo(BasicErrorId.LOCAL_FILE_READ_LINES_FROM_FILE_SET);
    assertThat(hasOpenFdFor(existing)).isFalse();
  }

  @Test
  public void removeFileOrDir_nestedDirTree_removesTree() throws Exception {
    Path dir = tempDir().resolve("tree");
    writeFile(dir.resolve("sub dir/deep/file 1.txt"), "content");

    fileUtil.removeFileOrDir(dir.toString());

    assertThat(Files.exists(dir)).isFalse();
  }

  @Test
  public void removeFileOrDir_missingPath_succeedsAndKeepsSibling() throws Exception {
    Path sibling = writeFile(tempDir().resolve("sibling.txt"), "content");

    fileUtil.removeFileOrDir(tempDir().resolve("missing").toString());

    assertThat(Files.exists(sibling)).isTrue();
  }

  @Test
  public void removeFileOrDir_emptyPath_removesNothingFromWorkingDir() throws Exception {
    // Runs in a child process rooted at a temp dir so a regression in the empty-path guard cannot
    // delete the test runner's working directory or runfiles.
    Path workDir = tempFolder.newFolder("work").toPath();
    Path sentinel = writeFile(workDir.resolve("sentinel.txt"), "keep");

    ChildResult result = runRemoveEmptyPathInDir(workDir);

    assertWithMessage("child timed out; output:\n%s", result.output())
        .that(result.finished())
        .isTrue();
    assertWithMessage("child output:\n%s", result.output()).that(result.exitCode()).isEqualTo(0);
    assertThat(Files.exists(sentinel)).isTrue();
    assertThat(Files.readString(sentinel)).isEqualTo("keep");
  }

  @Test
  public void removeFileOrDir_symlinkToDir_removesLinkAndKeepsTarget() throws Exception {
    Path targetFile = writeFile(tempDir().resolve("target/file.txt"), "content");
    Path link = Files.createSymbolicLink(tempDir().resolve("link"), targetFile.getParent());

    fileUtil.removeFileOrDir(link);

    assertThat(Files.exists(link, NOFOLLOW_LINKS)).isFalse();
    assertThat(Files.exists(targetFile)).isTrue();
  }

  @Test
  public void removeFileOrDir_danglingSymlink_removesLink() throws Exception {
    Path link = Files.createSymbolicLink(tempDir().resolve("link"), tempDir().resolve("missing"));

    fileUtil.removeFileOrDir(link.toString());

    assertThat(Files.exists(link, NOFOLLOW_LINKS)).isFalse();
  }

  @Test
  public void removeFileOrDir_dirWithReadOnlyFile_removesDir() throws Exception {
    Path dir = tempDir().resolve("dir");
    Path file = writeFile(dir.resolve("read_only.txt"), "content");
    Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("r--r--r--"));

    fileUtil.removeFileOrDir(dir.toString());

    assertThat(Files.exists(dir)).isFalse();
  }

  @Test
  public void resolveFileInPath_bareNameInPath_returnsFirstMatchingFileInPathOrder()
      throws Exception {
    Path firstDir = tempFolder.newFolder("dir_with_subdir_named_adb").toPath();
    Files.createDirectory(firstDir.resolve("adb"));
    Path customSdkToolsDir = tempFolder.newFolder("custom_sdk_tools").toPath();
    Path customAdb = Files.createFile(customSdkToolsDir.resolve("adb"));
    Path sdkToolsDir = tempFolder.newFolder("sdk_tools").toPath();
    Files.createFile(sdkToolsDir.resolve("adb"));
    String pathEnv =
        firstDir
            + File.pathSeparator
            + File.pathSeparator
            + customSdkToolsDir
            + File.pathSeparator
            + sdkToolsDir;
    LocalFileUtil localFileUtil = new LocalFileUtil(new CommandExecutor(), () -> pathEnv);

    assertThat(localFileUtil.resolveFileInPath("adb")).hasValue(customAdb.toAbsolutePath());
    assertThat(localFileUtil.isFileExistInPath("adb")).isTrue();
  }

  @Test
  public void resolveFileInPath_explicitFilePath_doesNotSearchPathWhenMissing() throws Exception {
    Path sdkToolsDir = tempFolder.newFolder("sdk_tools").toPath();
    Path sdkAdb = Files.createFile(sdkToolsDir.resolve("adb"));
    LocalFileUtil localFileUtil = new LocalFileUtil(new CommandExecutor(), sdkToolsDir::toString);

    assertThat(localFileUtil.resolveFileInPath(sdkAdb.toString()))
        .hasValue(sdkAdb.toAbsolutePath());
    assertThat(
            localFileUtil.resolveFileInPath(
                tempFolder.getRoot().toPath().resolve("missing/adb").toString()))
        .isEmpty();

    Path subdir = tempFolder.newFolder("subdir").toPath();
    Path subdirAdb = Files.createFile(subdir.resolve("adb"));
    Path relativeSubdirAdb = Path.of("").toAbsolutePath().relativize(subdirAdb.toAbsolutePath());
    assertThat(relativeSubdirAdb.isAbsolute()).isFalse();
    Optional<Path> resolvedRelative = localFileUtil.resolveFileInPath(relativeSubdirAdb.toString());
    assertThat(resolvedRelative).hasValue(relativeSubdirAdb.toAbsolutePath());
    assertThat(resolvedRelative.get().normalize()).isEqualTo(subdirAdb.toAbsolutePath());
  }

  @Test
  public void resolveFileInPath_missingOrNullPathEnv_returnsEmpty() {
    LocalFileUtil localFileUtil = new LocalFileUtil(new CommandExecutor(), () -> null);

    assertThat(localFileUtil.resolveFileInPath("nonexistent_adb_binary_xyz")).isEmpty();
    assertThat(localFileUtil.resolveFileInPath("")).isEmpty();
    assertThat(localFileUtil.isFileExistInPath("nonexistent_adb_binary_xyz")).isFalse();
  }

  @Test
  public void unzipFile_validZip_extractsContents() throws Exception {
    Path zip = writeZipFile(tempDir().resolve("archive.zip"), "entry.txt", "content");
    Path dstDir = tempDir().resolve("unzipped");

    fileUtil.unzipFile(zip, dstDir);

    assertThat(Files.readString(dstDir.resolve("entry.txt"))).isEqualTo("content");
  }

  @Test
  public void unzipFile_relativeZipPath_extractsIntoTargetDir() throws Exception {
    Path zip = writeZipFile(tempDir().resolve("-rel.zip"), "entry.txt", "content");
    String relativeZip = Path.of("").toAbsolutePath().relativize(zip.toAbsolutePath()).toString();
    Path dstDir = tempDir().resolve("unzipped");

    fileUtil.unzipFile(relativeZip, dstDir.toString());

    assertThat(Files.readString(dstDir.resolve("entry.txt"))).isEqualTo("content");
  }

  @Test
  public void unzipFile_encryptedZipWithPassword_extractsContents() throws Exception {
    String password = "synthetic-zip-password";
    Path srcFile = writeFile(tempDir().resolve("secret.txt"), "encrypted-content");
    Path zip = writeEncryptedZipFile(tempDir().resolve("encrypted.zip"), srcFile, password);
    Path dstDir = tempDir().resolve("unzipped_encrypted");

    fileUtil.unzipFile(zip.toString(), dstDir.toString(), /* timeout= */ null, password);

    assertThat(Files.readString(dstDir.resolve("secret.txt"))).isEqualTo("encrypted-content");
  }

  @Test
  public void unzipFile_encryptedZipWrongPassword_redactsPasswordInExceptionChain()
      throws Exception {
    String correctPassword = "synthetic-correct-password";
    String wrongPassword = "synthetic-wrong-password";
    Path srcFile = writeFile(tempDir().resolve("secret.txt"), "encrypted-content");
    Path zip = writeEncryptedZipFile(tempDir().resolve("encrypted.zip"), srcFile, correctPassword);
    Path dstDir = tempDir().resolve("unzipped_wrong_pw");

    MobileHarnessException thrown =
        assertThrows(
            MobileHarnessException.class,
            () ->
                fileUtil.unzipFile(
                    zip.toString(), dstDir.toString(), /* timeout= */ null, wrongPassword));

    assertThat(thrown.getErrorId()).isEqualTo(BasicErrorId.LOCAL_FILE_UNZIP_ERROR);
    String stackTrace = getStackTraceAsString(thrown);
    assertThat(stackTrace).doesNotContain(wrongPassword);
    assertThat(stackTrace).contains("unzip -P <redacted>");
    assertThat(thrown).hasCauseThat().isInstanceOf(CommandFailureException.class);
    CommandFailureException commandException = (CommandFailureException) thrown.getCause();
    assertThat(commandException.getMetadata("command").orElse("")).contains("unzip -P <redacted>");
    assertThat(commandException.getMetadata("command").orElse("")).doesNotContain(wrongPassword);
  }

  @Test
  public void unzipFiles_matchingNames_extractsRequestedFilesOnly() throws Exception {
    Path zip =
        writeZipEntries(
            tempDir().resolve("multi.zip"), ImmutableMap.of("a.txt", "alpha", "b.txt", "beta"));
    Path dstDir = tempDir().resolve("unzipped");

    fileUtil.unzipFiles(zip.toString(), ImmutableList.of("a.txt"), dstDir.toString());

    assertThat(Files.readString(dstDir.resolve("a.txt"))).isEqualTo("alpha");
    assertThat(Files.exists(dstDir.resolve("b.txt"))).isFalse();
  }

  @Test
  public void unzipFiles_missingEntryName_throwsFilenameNotMatched() throws Exception {
    Path zip = writeZipFile(tempDir().resolve("archive.zip"), "a.txt", "alpha");
    String zipPath = zip.toString();
    String dstPath = tempDir().resolve("unzipped").toString();
    ImmutableList<String> names = ImmutableList.of("missing.txt");

    MobileHarnessException thrown =
        assertThrows(
            MobileHarnessException.class, () -> fileUtil.unzipFiles(zipPath, names, dstPath));

    assertThat(thrown.getErrorId()).isEqualTo(BasicErrorId.LOCAL_FILE_UNZIP_FILENAME_NOT_MATCHED);
  }

  @Test
  public void unzipFiles_leadingDashFileName_throwsErrorWithoutExtractingOutsideTarget()
      throws Exception {
    Path zip = writeZipFile(tempDir().resolve("archive.zip"), "a.txt", "alpha");
    String zipPath = zip.toString();
    String targetPath = tempFolder.newFolder("target").toString();
    Path outsideDir = tempFolder.newFolder("outside").toPath();
    ImmutableList<String> names = ImmutableList.of("-d", outsideDir.toString());

    MobileHarnessException thrown =
        assertThrows(
            MobileHarnessException.class, () -> fileUtil.unzipFiles(zipPath, names, targetPath));

    assertThat(thrown.getErrorId()).isEqualTo(BasicErrorId.LOCAL_FILE_UNZIP_PARTICULAR_FILES_ERROR);
    assertThat(Files.exists(outsideDir.resolve("a.txt"))).isFalse();
  }

  @Test
  public void unzipFiles_escapedLeadingDashFileName_extractsMatchingEntry() throws Exception {
    Path zip =
        writeZipEntries(
            tempDir().resolve("dash.zip"),
            ImmutableMap.of("-dash.txt", "dash", "other.txt", "other"));
    Path dstDir = tempDir().resolve("unzipped");

    fileUtil.unzipFiles(zip.toString(), ImmutableList.of("\\-dash.txt"), dstDir.toString());

    assertThat(Files.readString(dstDir.resolve("-dash.txt"))).isEqualTo("dash");
    assertThat(Files.exists(dstDir.resolve("other.txt"))).isFalse();
  }

  @Test
  public void writeToFile_inputStreamReturnsZeroMidStream_writesAllBytes() throws Exception {
    Path file = tempDir().resolve("out.txt");
    byte[][] chunks = {"hello ".getBytes(UTF_8), new byte[0], "world".getBytes(UTF_8)};
    InputStream stream =
        new InputStream() {
          private int index;

          @Override
          public int read() {
            throw new UnsupportedOperationException("Expected buffered read");
          }

          @Override
          public int read(byte[] b, int off, int len) {
            if (index >= chunks.length) {
              return -1;
            }
            byte[] chunk = chunks[index++];
            System.arraycopy(chunk, 0, b, off, chunk.length);
            return chunk.length;
          }
        };

    long written = fileUtil.writeToFile(file.toString(), stream);

    assertThat(written).isEqualTo(11L);
    assertThat(Files.readString(file)).isEqualTo("hello world");
  }

  @Test
  public void writeToFileWithBufferedWriter_nullWriter_createsAndWritesFile() throws Exception {
    Path file = tempDir().resolve("out.txt");

    try (BufferedWriter writer =
        fileUtil.writeToFileWithBufferedWriter(null, file.toString(), "hello", false)) {
      fileUtil.writeToFileWithBufferedWriter(writer, file.toString(), " world", true);
    }

    assertThat(Files.readString(file)).isEqualTo("hello world");
  }

  @Test
  public void writeToFileWithBufferedWriter_nullWriterAndWriteFails_closesCreatedWriter() {
    AtomicBoolean closed = new AtomicBoolean(false);
    BufferedWriter failingWriter = failingBufferedWriter(closed);
    String outPath = tempDir().resolve("out.txt").toString();

    MobileHarnessException thrown =
        assertThrows(
            MobileHarnessException.class,
            () ->
                LocalFileUtil.writeToFileWithBufferedWriter(
                    null, outPath, "data", () -> failingWriter));

    assertThat(thrown.getErrorId())
        .isEqualTo(BasicErrorId.LOCAL_FILE_WRITE_STREAM_WITH_BUFFER_ERROR);
    assertThat(closed.get()).isTrue();
  }

  @Test
  public void writeToFileWithBufferedWriter_nullWriterAndRuntimeException_closesCreatedWriter() {
    AtomicBoolean closed = new AtomicBoolean(false);
    String outPath = tempDir().resolve("out.txt").toString();
    BufferedWriter failingWriter =
        new BufferedWriter(
            new Writer() {
              @Override
              public void write(char[] cbuf, int off, int len) {
                throw new IllegalStateException("unexpected failure");
              }

              @Override
              public void flush() {
                throw new IllegalStateException("unexpected failure");
              }

              @Override
              public void close() {
                closed.set(true);
              }
            });

    assertThrows(
        IllegalStateException.class,
        () ->
            LocalFileUtil.writeToFileWithBufferedWriter(
                null, outPath, "data", () -> failingWriter));

    assertThat(closed.get()).isTrue();
  }

  @Test
  public void writeToFileWithBufferedWriter_callerWriterAndWriteFails_doesNotCloseCallerWriter() {
    AtomicBoolean closed = new AtomicBoolean(false);
    BufferedWriter failingWriter = failingBufferedWriter(closed);
    String outPath = tempDir().resolve("out.txt").toString();

    MobileHarnessException thrown =
        assertThrows(
            MobileHarnessException.class,
            () -> fileUtil.writeToFileWithBufferedWriter(failingWriter, outPath, "data", false));

    assertThat(thrown.getErrorId())
        .isEqualTo(BasicErrorId.LOCAL_FILE_WRITE_STREAM_WITH_BUFFER_ERROR);
    assertThat(closed.get()).isFalse();
  }

  @Test
  public void zipDir_sortFileWithLeadingDashEntry_includesLeadingDashFile() throws Exception {
    Path srcDir = tempFolder.newFolder("src").toPath();
    writeFile(srcDir.resolve("-dash.txt"), "dash");
    writeFile(srcDir.resolve("normal.txt"), "norm");
    Path zip = tempDir().resolve("sorted.zip");

    fileUtil.zipDir(
        srcDir.toString(),
        zip.toString(),
        /* sortFile= */ true,
        /* storeOnly= */ false,
        /* compressionLevel= */ null,
        /* timeout= */ null,
        /* keepLocalSourceRootBaseName= */ false,
        /* keepFileMetadata= */ false);

    assertThat(readZipEntry(zip, "-dash.txt")).hasValue("dash");
    assertThat(readZipEntry(zip, "normal.txt")).hasValue("norm");
  }

  @Test
  public void zipDir_keepRootBaseNameWithLeadingDashDir_preservesRootName() throws Exception {
    Path srcDir = tempFolder.newFolder("-dash-dir").toPath();
    writeFile(srcDir.resolve("file.txt"), "content");
    Path zip = tempDir().resolve("root.zip");

    fileUtil.zipDir(
        srcDir.toString(),
        zip.toString(),
        /* sortFile= */ false,
        /* storeOnly= */ false,
        /* compressionLevel= */ null,
        /* timeout= */ null,
        /* keepLocalSourceRootBaseName= */ true,
        /* keepFileMetadata= */ false);

    assertThat(readZipEntry(zip, "-dash-dir/file.txt")).hasValue("content");
  }

  @Test
  public void zipDir_relativeZipPath_writesArchiveAtRelativePath() throws Exception {
    Path srcDir = tempFolder.newFolder("src").toPath();
    writeFile(srcDir.resolve("file.txt"), "content");
    Path zip = tempDir().resolve("-out.zip");
    String relativeZip = Path.of("").toAbsolutePath().relativize(zip.toAbsolutePath()).toString();

    fileUtil.zipDir(srcDir.toString(), relativeZip);

    assertThat(readZipEntry(zip, "file.txt")).hasValue("content");
  }

  @Test
  public void zipDir_emptySourceDir_throwsWithoutCreatingZip() throws Exception {
    Path zip = tempDir().resolve("out.zip");
    String zipPath = zip.toString();

    MobileHarnessException thrown =
        assertThrows(MobileHarnessException.class, () -> fileUtil.zipDir("", zipPath));

    assertThat(thrown.getErrorId()).isEqualTo(BasicErrorId.LOCAL_DIR_ZIP_ERROR);
    assertThat(Files.exists(zip)).isFalse();
  }

  @Test
  public void zipDir_withNoCompressSuffixes_storesMatchingCaseAndDeflatesOthers() throws Exception {
    Path srcDir = tempFolder.newFolder("no_compress_src").toPath();
    String repeatedText = "repeating compressible log line for deflate check\n".repeat(400);
    writeFile(srcDir.resolve("log.txt"), repeatedText);
    writeFile(srcDir.resolve("video.mp4"), repeatedText);
    writeFile(srcDir.resolve("CLIP.MP4"), repeatedText);
    writeFile(srcDir.resolve("mixed.Mp4"), repeatedText);
    Path zip = tempDir().resolve("mixed.zip");

    fileUtil.zipDir(
        srcDir.toString(),
        zip.toString(),
        LocalFileUtil.ZipOptions.builder()
            .setSortFile(true)
            .setStoreOnly(false)
            .setCompressionLevel(1)
            .setNoCompressSuffixes(ImmutableSet.of(".mp4", ".MP4"))
            .build());

    try (ZipFile zipFile = new ZipFile(zip.toFile())) {
      assertThat(zipFile.getEntry("log.txt").getMethod()).isEqualTo(ZipEntry.DEFLATED);
      assertThat(zipFile.getEntry("video.mp4").getMethod()).isEqualTo(ZipEntry.STORED);
      assertThat(zipFile.getEntry("CLIP.MP4").getMethod()).isEqualTo(ZipEntry.STORED);
      assertThat(zipFile.getEntry("mixed.Mp4").getMethod()).isEqualTo(ZipEntry.DEFLATED);
    }
  }

  @Test
  public void zipDir_storeOnlyWithNoCompressSuffixes_storesAllEntries() throws Exception {
    Path srcDir = tempFolder.newFolder("store_only_src").toPath();
    String repeatedText = "repeating compressible log line for store-only check\n".repeat(400);
    writeFile(srcDir.resolve("log.txt"), repeatedText);
    writeFile(srcDir.resolve("video.mp4"), repeatedText);
    Path zip = tempDir().resolve("stored.zip");

    fileUtil.zipDir(
        srcDir.toString(),
        zip.toString(),
        LocalFileUtil.ZipOptions.builder()
            .setSortFile(true)
            .setStoreOnly(true)
            .setCompressionLevel(1)
            .setNoCompressSuffixes(ImmutableSet.of(".mp4"))
            .build());

    try (ZipFile zipFile = new ZipFile(zip.toFile())) {
      assertThat(zipFile.getEntry("log.txt").getMethod()).isEqualTo(ZipEntry.STORED);
      assertThat(zipFile.getEntry("video.mp4").getMethod()).isEqualTo(ZipEntry.STORED);
    }
  }

  @Test
  public void zipDir_emptyNoCompressSuffix_throwsLocalDirZipError() throws Exception {
    assertInvalidNoCompressSuffixThrows("");
  }

  @Test
  public void zipDir_colonNoCompressSuffix_throwsLocalDirZipError() throws Exception {
    assertInvalidNoCompressSuffixThrows(".a:b");
  }

  @Test
  public void zipDir_semicolonNoCompressSuffix_throwsLocalDirZipError() throws Exception {
    assertInvalidNoCompressSuffixThrows(".a;b");
  }

  @Test
  public void zipDir_nulNoCompressSuffix_throwsLocalDirZipError() throws Exception {
    assertInvalidNoCompressSuffixThrows(".a\0b");
  }

  private void assertInvalidNoCompressSuffixThrows(String badSuffix) throws Exception {
    Path srcDir = tempFolder.newFolder("invalid_suffix_src").toPath();
    writeFile(srcDir.resolve("log.txt"), "data");
    Path zip = tempDir().resolve("invalid.zip");

    MobileHarnessException thrown =
        assertThrows(
            MobileHarnessException.class,
            () ->
                fileUtil.zipDir(
                    srcDir.toString(),
                    zip.toString(),
                    LocalFileUtil.ZipOptions.builder()
                        .setSortFile(true)
                        .setStoreOnly(false)
                        .setCompressionLevel(1)
                        .setNoCompressSuffixes(ImmutableSet.of(badSuffix))
                        .build()));

    assertThat(thrown.getErrorId()).isEqualTo(BasicErrorId.LOCAL_DIR_ZIP_ERROR);
  }

  private Path tempDir() {
    return tempFolder.getRoot().toPath();
  }

  /** Writes {@code content} to {@code file} after creating its parent directories. */
  @CanIgnoreReturnValue
  private static Path writeFile(Path file, String content) throws IOException {
    Files.createDirectories(file.getParent());
    return Files.writeString(file, content);
  }

  @CanIgnoreReturnValue
  private static Path writeZipFile(Path zipFile, String entryName, String content)
      throws IOException {
    return writeZipEntries(zipFile, ImmutableMap.of(entryName, content));
  }

  @CanIgnoreReturnValue
  private static Path writeEncryptedZipFile(Path zipFile, Path sourceFile, String password)
      throws IOException, MobileHarnessException, InterruptedException {
    Files.createDirectories(zipFile.getParent());
    new CommandExecutor()
        .exec(
            Command.of("zip", "-j")
                .argsAppended("-P")
                .sensitiveArgsAppended(password)
                .argsAppended(
                    zipFile.toAbsolutePath().toString(), sourceFile.toAbsolutePath().toString()));
    return zipFile;
  }

  @CanIgnoreReturnValue
  private static Path writeZipEntries(Path zipFile, ImmutableMap<String, String> entries)
      throws IOException {
    Files.createDirectories(zipFile.getParent());
    try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(zipFile))) {
      for (var entry : entries.entrySet()) {
        out.putNextEntry(new ZipEntry(entry.getKey()));
        out.write(entry.getValue().getBytes(UTF_8));
        out.closeEntry();
      }
    }
    return zipFile;
  }

  private static Optional<String> readZipEntry(Path zipFile, String entryName) throws IOException {
    try (ZipFile zip = new ZipFile(zipFile.toFile())) {
      ZipEntry entry = zip.getEntry(entryName);
      if (entry == null) {
        return Optional.empty();
      }
      try (var in = zip.getInputStream(entry)) {
        return Optional.of(new String(in.readAllBytes(), UTF_8));
      }
    }
  }

  @CanIgnoreReturnValue
  private static Path writeTarGz(Path tarGzFile, Path sourceDir, String entryName)
      throws IOException, MobileHarnessException, InterruptedException {
    Files.createDirectories(tarGzFile.getParent());
    new CommandExecutor()
        .exec(
            Command.of(
                "tar",
                "-zcf",
                tarGzFile.toAbsolutePath().toString(),
                "-C",
                sourceDir.toAbsolutePath().toString(),
                "--",
                entryName));
    return tarGzFile;
  }

  // Checks /proc/self/fd on Linux; returns false where procfs is unavailable.
  private static boolean hasOpenFdFor(Path target) throws IOException {
    Path procFd = Path.of("/proc/self/fd");
    if (!Files.isDirectory(procFd)) {
      return false;
    }
    Path realTarget = target.toRealPath();
    try (Stream<Path> fds = Files.list(procFd)) {
      for (Path fd : fds.toList()) {
        try {
          if (Files.readSymbolicLink(fd).equals(realTarget)) {
            return true;
          }
        } catch (IOException ignored) {
          // Concurrent threads may close unrelated file descriptors while scanning /proc/self/fd.
        }
      }
    }
    return false;
  }

  private static BufferedWriter failingBufferedWriter(AtomicBoolean closed) {
    return new BufferedWriter(
        new Writer() {
          @Override
          public void write(char[] cbuf, int off, int len) throws IOException {
            throw new IOException("write failed");
          }

          @Override
          public void flush() throws IOException {
            throw new IOException("flush failed");
          }

          @Override
          public void close() {
            closed.set(true);
          }
        });
  }

  private ChildResult runRemoveEmptyPathInDir(Path workDir)
      throws IOException, InterruptedException {
    Path classpathJar = writeChildClasspathJar(tempDir().resolve("child-classpath.jar"));
    Path childLog = tempDir().resolve("child.log");
    Process process =
        new ProcessBuilder(
                Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-cp",
                classpathJar.toString(),
                RemoveEmptyPathMain.class.getName())
            .directory(workDir.toFile())
            .redirectErrorStream(true)
            .redirectOutput(childLog.toFile())
            .start();
    boolean finished = false;
    try {
      finished = process.waitFor(30, SECONDS);
      if (!finished) {
        process.destroyForcibly().waitFor();
      }
    } finally {
      if (process.isAlive()) {
        process.destroyForcibly();
      }
    }
    int exitCode = finished ? process.exitValue() : -1;
    String output = Files.exists(childLog) ? Files.readString(childLog) : "";
    return new ChildResult(finished, exitCode, output);
  }

  private static Path writeChildClasspathJar(Path jarPath) throws IOException {
    String classPathAttr =
        Arrays.stream(
                System.getProperty("java.class.path", "").split(Pattern.quote(File.pathSeparator)))
            .filter(entry -> !entry.isEmpty())
            .map(entry -> Path.of(entry).toAbsolutePath().normalize().toUri().toString())
            .collect(joining(" "));
    Manifest manifest = new Manifest();
    manifest.getMainAttributes().put(Attributes.Name.MANIFEST_VERSION, "1.0");
    manifest.getMainAttributes().put(Attributes.Name.CLASS_PATH, classPathAttr);
    try (JarOutputStream ignored = new JarOutputStream(Files.newOutputStream(jarPath), manifest)) {
      // Manifest-only pathing JAR so relative classpath entries resolve after changing cwd.
    }
    return jarPath;
  }

  private static String permissions(Path path) throws IOException {
    return PosixFilePermissions.toString(Files.getPosixFilePermissions(path));
  }

  // Random bytes defeat file system compression so du reports at least the file size.
  private static byte[] randomBytes(int size) {
    byte[] bytes = new byte[size];
    new Random(1).nextBytes(bytes);
    return bytes;
  }

  private record ChildResult(boolean finished, int exitCode, String output) {}

  /** Entry point for running {@link LocalFileUtil#removeFileOrDir} in an isolated temp dir. */
  public static final class RemoveEmptyPathMain {
    public static void main(String[] args) throws Exception {
      new LocalFileUtil().removeFileOrDir("");
    }

    private RemoveEmptyPathMain() {}
  }
}
