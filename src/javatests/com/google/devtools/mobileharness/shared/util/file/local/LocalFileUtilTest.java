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

import static com.google.common.truth.Truth.assertThat;
import static com.google.common.truth.Truth.assertWithMessage;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;
import static java.util.concurrent.TimeUnit.SECONDS;
import static java.util.stream.Collectors.joining;
import static org.junit.Assert.assertThrows;

import com.google.devtools.mobileharness.api.model.error.BasicErrorId;
import com.google.devtools.mobileharness.api.model.error.MobileHarnessException;
import com.google.devtools.mobileharness.shared.util.command.CommandExecutor;
import com.google.errorprone.annotations.CanIgnoreReturnValue;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.Arrays;
import java.util.Optional;
import java.util.Random;
import java.util.Set;
import java.util.jar.Attributes;
import java.util.jar.JarOutputStream;
import java.util.jar.Manifest;
import java.util.regex.Pattern;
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
  public void getFileOrDirHumanReadableSize_dirWithFile_returnsSizeWithUnit() throws Exception {
    Path dir = tempFolder.newFolder("dir").toPath();
    Files.write(dir.resolve("file.bin"), randomBytes(100 * 1024));

    String size = fileUtil.getFileOrDirHumanReadableSize(dir.toString());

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

  private Path tempDir() {
    return tempFolder.getRoot().toPath();
  }

  /** Writes {@code content} to {@code file} after creating its parent directories. */
  @CanIgnoreReturnValue
  private static Path writeFile(Path file, String content) throws IOException {
    Files.createDirectories(file.getParent());
    return Files.writeString(file, content);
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
