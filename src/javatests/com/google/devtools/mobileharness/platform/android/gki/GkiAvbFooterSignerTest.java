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
import static org.junit.Assert.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.common.flogger.FluentLogger;
import com.google.devtools.mobileharness.api.model.error.AndroidErrorId;
import com.google.devtools.mobileharness.api.model.error.BasicErrorId;
import com.google.devtools.mobileharness.api.model.error.MobileHarnessException;
import com.google.devtools.mobileharness.platform.android.gki.GkiAvbFooterSigner.AvbImageInfo;
import com.google.devtools.mobileharness.platform.android.gki.GkiAvbFooterSigner.AvbSigningConfig;
import com.google.devtools.mobileharness.shared.util.command.Command;
import com.google.devtools.mobileharness.shared.util.command.CommandException;
import com.google.devtools.mobileharness.shared.util.command.CommandExecutor;
import com.google.devtools.mobileharness.shared.util.command.CommandFailureException;
import com.google.devtools.mobileharness.shared.util.command.CommandTimeoutException;
import com.google.devtools.mobileharness.shared.util.command.testing.FakeCommandResult;
import com.google.devtools.mobileharness.shared.util.file.local.LocalFileUtil;
import com.google.errorprone.annotations.CanIgnoreReturnValue;
import com.google.testing.junit.testparameterinjector.TestParameter;
import com.google.testing.junit.testparameterinjector.TestParameterInjector;
import com.google.wireless.qa.mobileharness.shared.model.job.out.Log;
import com.google.wireless.qa.mobileharness.shared.model.job.out.Log.Api;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.Mockito;
import org.mockito.junit.MockitoJUnit;
import org.mockito.junit.MockitoRule;

@RunWith(TestParameterInjector.class)
public final class GkiAvbFooterSignerTest {

  private static final File DEFAULT_OTATOOLS_ZIP = new File("/path/to/otatools.zip");

  @Rule public final MockitoRule mocks = MockitoJUnit.rule();
  @Rule public final TemporaryFolder tempFolder = new TemporaryFolder();

  @Mock private CommandExecutor mockCommandExecutor;
  @Mock private LocalFileUtil mockLocalFileUtil;
  @Mock private Log mockLog;
  @Mock private Api mockApi;

  private Path tmpDir;
  private GkiArtifactResolver artifactResolver;

  @Before
  public void setUp() throws Exception {
    tmpDir = tempFolder.newFolder("tmp").toPath().toRealPath();
    artifactResolver = new GkiArtifactResolver(mockLocalFileUtil);
    when(mockLog.atInfo()).thenReturn(mockApi);
    when(mockLog.atWarning()).thenReturn(mockApi);
    when(mockApi.alsoTo(any(FluentLogger.class))).thenReturn(mockApi);
    when(mockApi.withCause(any(Throwable.class))).thenReturn(mockApi);
  }

  private GkiAvbFooterSigner createSigner(AvbSigningConfig config) {
    return new GkiAvbFooterSigner(mockCommandExecutor, mockLocalFileUtil, artifactResolver, config);
  }

  private GkiAvbFooterSigner createSignerWithRealLocalFileUtil(AvbSigningConfig config) {
    LocalFileUtil realLocalFileUtil = new LocalFileUtil();
    return new GkiAvbFooterSigner(
        mockCommandExecutor, realLocalFileUtil, new GkiArtifactResolver(realLocalFileUtil), config);
  }

  enum ParseAvbInfoCase {
    HASH_DESCRIPTOR(
        """
        Footer version:          1.0
        Image size:              67108864 bytes
        Original image size:     33554432 bytes
        Algorithm:               SHA256_RSA2048
        Rollback Index:          1700000000
        Descriptors:
            Hash descriptor:
              Image Size:            33554432 bytes
              Hash Algorithm:        sha256
              Partition Name:        boot
            Prop: com.android.build.boot.os_version -> '16'
            Prop: com.android.build.boot.security_patch -> '2026-01-05'
        """,
        "add_hash_footer",
        Optional.of("67108864"),
        Optional.of("SHA256_RSA2048"),
        ImmutableList.of(
            "--hash_algorithm",
            "sha256",
            "--prop",
            "com.android.build.boot.os_version:16",
            "--prop",
            "com.android.build.boot.security_patch:2026-01-05",
            "--rollback_index",
            "1700000000")),
    NONE_ALGORITHM_ZERO_ROLLBACK_CRLF(
        """
        Image size:              33554432 bytes
        Algorithm:               NONE
        Rollback Index:          0
        Descriptors:
            Hash descriptor:
              Image Size:            16777216 bytes
            Prop: com.android.build.vendor_boot.os_version -> '16'
        """
            .replace("\n", "\r\n"),
        "add_hash_footer",
        Optional.of("33554432"),
        Optional.empty(),
        ImmutableList.of("--prop", "com.android.build.vendor_boot.os_version:16")),
    HASHTREE_DESCRIPTOR_AND_PROPS(
        """
        Image size:              16777216 bytes
        Algorithm:               SHA256_RSA4096
        Rollback Index:          0
        Descriptors:
            Hashtree descriptor:
              Image Size:            8388608 bytes
              Hash Algorithm:        sha256
            Prop: com.android.build.system_dlkm.fingerprint -> 'google/foo:16'
            Prop: empty_val -> ''
            Prop: -> 'no_key'
        """,
        "add_hashtree_footer",
        Optional.of("16777216"),
        Optional.of("SHA256_RSA4096"),
        ImmutableList.of(
            "--hash_algorithm",
            "sha256",
            "--prop",
            "com.android.build.system_dlkm.fingerprint:google/foo:16")),
    EMPTY("", "add_hash_footer", Optional.empty(), Optional.empty(), ImmutableList.of());

    final String stdout;
    final String expectedFooterSubCmd;
    final Optional<String> expectedPartitionSize;
    final Optional<String> expectedAlgorithm;
    final ImmutableList<String> expectedFooterArgs;

    ParseAvbInfoCase(
        String stdout,
        String expectedFooterSubCmd,
        Optional<String> expectedPartitionSize,
        Optional<String> expectedAlgorithm,
        ImmutableList<String> expectedFooterArgs) {
      this.stdout = stdout;
      this.expectedFooterSubCmd = expectedFooterSubCmd;
      this.expectedPartitionSize = expectedPartitionSize;
      this.expectedAlgorithm = expectedAlgorithm;
      this.expectedFooterArgs = expectedFooterArgs;
    }
  }

  @Test
  public void parseAvbInfoImage_parsesAllCases(@TestParameter ParseAvbInfoCase testCase) {
    AvbImageInfo info = GkiAvbFooterSigner.parseAvbInfoImage(testCase.stdout);

    assertThat(info.footerSubCmd()).isEqualTo(testCase.expectedFooterSubCmd);
    assertThat(Optional.ofNullable(info.partitionSize())).isEqualTo(testCase.expectedPartitionSize);
    assertThat(Optional.ofNullable(info.algorithm())).isEqualTo(testCase.expectedAlgorithm);
    assertThat(info.footerArgs()).containsExactlyElementsIn(testCase.expectedFooterArgs).inOrder();
  }

  @Test
  public void parseMiscInfoProperties_ignoresMalformedLinesAndKeepsFirstDuplicate() {
    ImmutableMap<String, String> properties =
        GkiAvbFooterSigner.parseMiscInfoProperties(
            ImmutableList.of(
                "# comment line without equals",
                "# commented_key=ignored",
                "  # indented_comment=ignored",
                "line_without_equals",
                "=missing_key",
                "  boot_size = 67108864  ",
                "boot_size=99999999",
                "avb_boot_add_hash_footer_args = --prop com.android.build.boot.key=val=extra"));

    assertThat(properties)
        .containsExactly(
            "boot_size",
            "67108864",
            "avb_boot_add_hash_footer_args",
            "--prop com.android.build.boot.key=val=extra");
  }

  @Test
  public void extractAvbtool_extractsAvbtoolAndAvbOpensslExecutable() throws Exception {
    Path destDirPath = tempFolder.newFolder("otatools_extracted").toPath().toRealPath();
    Path binDir = Files.createDirectories(destDirPath.resolve("bin"));
    Path avbtoolPath = Files.createFile(binDir.resolve("avbtool"));
    Path avbOpensslPath = Files.createFile(binDir.resolve("avb_openssl"));
    avbtoolPath.toFile().setExecutable(false, false);
    avbOpensslPath.toFile().setExecutable(false, false);
    when(mockLocalFileUtil.createTempDir(tmpDir, "otatools.zip_")).thenReturn(destDirPath);
    when(mockLocalFileUtil.isFileExist(avbtoolPath)).thenReturn(true);
    when(mockLocalFileUtil.isFileExist(avbOpensslPath)).thenReturn(true);
    GkiAvbFooterSigner signer = createSigner(defaultConfigBuilder().build());

    File result = signer.extractAvbtool(tmpDir, DEFAULT_OTATOOLS_ZIP, mockLog);

    assertThat(result).isEqualTo(avbtoolPath.toFile());
    assertThat(avbtoolPath.toFile().canExecute()).isTrue();
    assertThat(avbOpensslPath.toFile().canExecute()).isTrue();
  }

  @Test
  public void extractAvbtool_missingAvbOpenssl_returnsExecutableAvbtool() throws Exception {
    Path destDirPath = tempFolder.newFolder("otatools_missing_openssl").toPath().toRealPath();
    Path binDir = Files.createDirectories(destDirPath.resolve("bin"));
    Path avbtoolPath = Files.createFile(binDir.resolve("avbtool"));
    avbtoolPath.toFile().setExecutable(false, false);
    when(mockLocalFileUtil.createTempDir(tmpDir, "otatools.zip_")).thenReturn(destDirPath);
    when(mockLocalFileUtil.isFileExist(avbtoolPath)).thenReturn(true);
    GkiAvbFooterSigner signer = createSigner(defaultConfigBuilder().build());

    File result = signer.extractAvbtool(tmpDir, DEFAULT_OTATOOLS_ZIP, mockLog);

    assertThat(result).isEqualTo(avbtoolPath.toFile());
    assertThat(avbtoolPath.toFile().canExecute()).isTrue();
  }

  @Test
  public void extractAvbtool_unsafeAvbOpenssl_propagatesResolverException() throws Exception {
    Path otaToolsDir = tempFolder.newFolder("otatools_escaping").toPath();
    Path binDir = Files.createDirectories(otaToolsDir.resolve("bin"));
    Files.writeString(binDir.resolve("avbtool"), "avbtool");
    Path outsideSecret = Files.writeString(tempFolder.newFile("secret_openssl").toPath(), "secret");
    Files.createSymbolicLink(binDir.resolve("avb_openssl"), outsideSecret);
    GkiAvbFooterSigner signer = createSignerWithRealLocalFileUtil(defaultConfigBuilder().build());

    MobileHarnessException exception =
        assertThrows(
            MobileHarnessException.class,
            () -> signer.extractAvbtool(tmpDir, otaToolsDir.toFile(), mockLog));

    assertThat(exception.getErrorId()).isEqualTo(AndroidErrorId.ANDROID_GKI_ARTIFACT_PATH_ESCAPE);
  }

  @Test
  public void extractAvbtool_plainFile_returnsExecutableFile() throws Exception {
    File plainAvbtool = tempFolder.newFile("avbtool");
    plainAvbtool.setExecutable(false, false);
    GkiAvbFooterSigner signer = createSignerWithRealLocalFileUtil(defaultConfigBuilder().build());

    File result = signer.extractAvbtool(tmpDir, plainAvbtool, mockLog);

    assertThat(result).isEqualTo(plainAvbtool);
    assertThat(result.canExecute()).isTrue();
  }

  @Test
  public void addHashFooters_noMetadataSource_returnsOriginalImages() throws Exception {
    File bootImg = new File("/images/boot.img");
    GkiAvbFooterSigner signer = createSigner(defaultConfigBuilder().build());

    ImmutableMap<String, File> result =
        signer.addHashFooters(tmpDir, ImmutableMap.of("boot", bootImg), mockLog);

    assertThat(result).containsExactly("boot", bootImg);
  }

  @Test
  public void addHashFooters_miscInfoMultiPartitionSignedAndUnsigned() throws Exception {
    Path otaDestDir = stubOtaToolsExtracted(DEFAULT_OTATOOLS_ZIP);
    Path bootKeyPath = otaDestDir.resolve("keys/boot.pem");
    Path miscInfoPath = Path.of("/path/to/misc_info.txt");
    Path copiedBoot = stubTempImageCopy("boot");
    Path copiedVendorBoot = stubTempImageCopy("vendor_boot");
    Path copiedVendorKernelBoot = stubTempImageCopy("vendor_kernel_boot");
    Path copiedDtbo = stubTempImageCopy("dtbo");
    when(mockLocalFileUtil.isFileExist(bootKeyPath)).thenReturn(true);
    when(mockLocalFileUtil.isFileExist(Path.of("/images/boot.img"))).thenReturn(true);
    when(mockLocalFileUtil.isFileExist(Path.of("/images/vendor_boot.img"))).thenReturn(true);
    when(mockLocalFileUtil.isFileExist(Path.of("/images/vendor_kernel_boot.img"))).thenReturn(true);
    when(mockLocalFileUtil.isFileExist(Path.of("/images/dtbo.img"))).thenReturn(true);
    stubMiscInfoFile(
        miscInfoPath,
        ImmutableList.of(
            "boot_size=67108864",
            "avb_boot_add_hash_footer_args=--prop com.android.build.boot.os_version:16",
            "avb_boot_algorithm=SHA256_RSA2048",
            "avb_boot_key_path=keys/boot.pem",
            "vendor_boot_size=33554432",
            "avb_vendor_boot_add_hash_footer_args=--prop"
                + " com.android.build.vendor_boot.os_version:16",
            "vendor_kernel_boot_size=16777216",
            "avb_vendor_kernel_boot_add_hash_footer_args=--rollback_index 5",
            "dtbo_size=8388608",
            "avb_dtbo_add_hash_footer_args=--prop"
                + " com.android.build.dtbo.security_patch:2026-01-05"));
    ArgumentCaptor<Command> commandCaptor = captureAvbCommands();
    GkiAvbFooterSigner signer =
        createSigner(defaultConfigBuilder().setMiscInfoFile(miscInfoPath.toFile()).build());

    ImmutableMap<String, File> updated =
        signer.addHashFooters(
            tmpDir,
            ImmutableMap.of(
                "boot",
                new File("/images/boot.img"),
                "vendor_boot",
                new File("/images/vendor_boot.img"),
                "vendor_kernel_boot",
                new File("/images/vendor_kernel_boot.img"),
                "dtbo",
                new File("/images/dtbo.img")),
            mockLog);

    assertThat(updated)
        .containsExactly(
            "boot",
            copiedBoot.toFile(),
            "vendor_boot",
            copiedVendorBoot.toFile(),
            "vendor_kernel_boot",
            copiedVendorKernelBoot.toFile(),
            "dtbo",
            copiedDtbo.toFile())
        .inOrder();
    List<Command> cmds = commandCaptor.getAllValues();
    assertThat(cmds).hasSize(4);
    assertThat(cmds.get(0).getArguments())
        .containsExactly(
            "add_hash_footer",
            "--image",
            copiedBoot.toString(),
            "--partition_size",
            "67108864",
            "--partition_name",
            "boot",
            "--prop",
            "com.android.build.boot.os_version:16",
            "--algorithm",
            "SHA256_RSA2048",
            "--key",
            bootKeyPath.toString())
        .inOrder();
    assertThat(cmds.get(1).getArguments())
        .containsExactly(
            "add_hash_footer",
            "--image",
            copiedVendorBoot.toString(),
            "--partition_size",
            "33554432",
            "--partition_name",
            "vendor_boot",
            "--prop",
            "com.android.build.vendor_boot.os_version:16")
        .inOrder();
    assertThat(cmds.get(2).getArguments())
        .containsExactly(
            "add_hash_footer",
            "--image",
            copiedVendorKernelBoot.toString(),
            "--partition_size",
            "16777216",
            "--partition_name",
            "vendor_kernel_boot",
            "--rollback_index",
            "5")
        .inOrder();
    assertThat(cmds.get(3).getArguments())
        .containsExactly(
            "add_hash_footer",
            "--image",
            copiedDtbo.toString(),
            "--partition_size",
            "8388608",
            "--partition_name",
            "dtbo",
            "--prop",
            "com.android.build.dtbo.security_patch:2026-01-05")
        .inOrder();
  }

  @Test
  public void addHashFooters_multiplePartitions_readsMiscInfoOnce() throws Exception {
    stubOtaToolsExtracted(DEFAULT_OTATOOLS_ZIP);
    Path miscInfoPath = Path.of("/path/to/misc_info.txt");
    Path unusedBootCopy = stubTempImageCopy("boot");
    Path unusedDtboCopy = stubTempImageCopy("dtbo");
    when(mockLocalFileUtil.isFileExist(Path.of("/images/boot.img"))).thenReturn(true);
    when(mockLocalFileUtil.isFileExist(Path.of("/images/dtbo.img"))).thenReturn(true);
    stubMiscInfoFile(
        miscInfoPath,
        ImmutableList.of(
            "boot_size=67108864",
            "avb_boot_add_hash_footer_args=--prop com.android.build.boot.os_version:16",
            "dtbo_size=8388608",
            "avb_dtbo_add_hash_footer_args=--prop"
                + " com.android.build.dtbo.security_patch:2026-01-05"));
    when(mockCommandExecutor.exec(any(Command.class))).thenReturn(FakeCommandResult.of("", "", 0));
    GkiAvbFooterSigner signer =
        createSigner(defaultConfigBuilder().setMiscInfoFile(miscInfoPath.toFile()).build());

    ImmutableMap<String, File> unused =
        signer.addHashFooters(
            tmpDir,
            ImmutableMap.of(
                "boot", new File("/images/boot.img"), "dtbo", new File("/images/dtbo.img")),
            mockLog);

    verify(mockLocalFileUtil, times(1)).readLineListFromFile(miscInfoPath.toString());
  }

  @Test
  public void addHashFooters_miscInfoHashtreeSystemAndVendorDlkm() throws Exception {
    Path otaDestDir = stubOtaToolsExtracted(DEFAULT_OTATOOLS_ZIP);
    Path rsa4096KeyPath = otaDestDir.resolve("external/avb/test/data/testkey_rsa4096.pem");
    Path miscInfoPath = Path.of("/path/to/misc_info.txt");
    Path copiedSystemDlkm = stubTempImageCopy("system_dlkm");
    Path copiedVendorDlkm = stubTempImageCopy("vendor_dlkm");
    when(mockLocalFileUtil.isFileExist(rsa4096KeyPath)).thenReturn(true);
    when(mockLocalFileUtil.isFileExist(Path.of("/images/system_dlkm.img"))).thenReturn(true);
    when(mockLocalFileUtil.isFileExist(Path.of("/images/vendor_dlkm.img"))).thenReturn(true);
    stubMiscInfoFile(
        miscInfoPath,
        ImmutableList.of(
            "avb_system_dlkm_hashtree_enable=true",
            "system_dlkm_size=16777216",
            "avb_system_dlkm_add_hashtree_footer_args=--hash_algorithm sha256",
            "avb_vendor_dlkm_hashtree_enable=true",
            "avb_vendor_dlkm_add_hashtree_footer_args=--hash_algorithm sha256"
                + " --prop com.android.build.vendor_dlkm.os_version:16",
            "avb_vendor_dlkm_algorithm=SHA256_RSA4096"));
    ArgumentCaptor<Command> commandCaptor = captureAvbCommands();
    File bootImage = new File("/images/boot.img");
    GkiAvbFooterSigner signer =
        createSigner(defaultConfigBuilder().setMiscInfoFile(miscInfoPath.toFile()).build());

    ImmutableMap<String, File> updated =
        signer.addHashFooters(
            tmpDir,
            ImmutableMap.of(
                "boot",
                bootImage,
                "system_dlkm",
                new File("/images/system_dlkm.img"),
                "vendor_dlkm",
                new File("/images/vendor_dlkm.img")),
            mockLog);

    assertThat(updated.get("boot")).isSameInstanceAs(bootImage);
    assertThat(updated.get("system_dlkm")).isEqualTo(copiedSystemDlkm.toFile());
    assertThat(updated.get("vendor_dlkm")).isEqualTo(copiedVendorDlkm.toFile());
    List<Command> cmds = commandCaptor.getAllValues();
    assertThat(cmds).hasSize(2);
    assertThat(cmds.get(0).getArguments())
        .containsExactly(
            "add_hashtree_footer",
            "--do_not_generate_fec",
            "--image",
            copiedSystemDlkm.toString(),
            "--partition_name",
            "system_dlkm",
            "--hash_algorithm",
            "sha256")
        .inOrder();
    assertThat(cmds.get(1).getArguments())
        .containsExactly(
            "add_hashtree_footer",
            "--do_not_generate_fec",
            "--image",
            copiedVendorDlkm.toString(),
            "--partition_name",
            "vendor_dlkm",
            "--hash_algorithm",
            "sha256",
            "--prop",
            "com.android.build.vendor_dlkm.os_version:16",
            "--algorithm",
            "SHA256_RSA4096",
            "--key",
            rsa4096KeyPath.toString())
        .inOrder();
  }

  @Test
  public void addHashFooters_fromDeviceImage_bootAndSystemDlkm() throws Exception {
    Path otaDestDir = stubOtaToolsExtracted(DEFAULT_OTATOOLS_ZIP);
    Path rsa2048KeyPath = otaDestDir.resolve("external/avb/test/data/testkey_rsa2048.pem");
    File deviceImageZip = new File("/path/to/device_image.zip");
    Path deviceImageDestDir = tempFolder.newFolder("device_image_extracted").toPath();
    Path deviceBootImg = deviceImageDestDir.resolve("boot.img");
    Path deviceSystemDlkmImg = deviceImageDestDir.resolve("system_dlkm.img");
    when(mockLocalFileUtil.createTempDir(tmpDir, "device_image.zip_"))
        .thenReturn(deviceImageDestDir);
    Path copiedBoot = stubTempImageCopy("boot");
    Path copiedSystemDlkm = stubTempImageCopy("system_dlkm");
    when(mockLocalFileUtil.isFileExist(rsa2048KeyPath)).thenReturn(true);
    when(mockLocalFileUtil.isFileExist(Path.of("/gki/boot.img"))).thenReturn(true);
    when(mockLocalFileUtil.isFileExist(Path.of("/gki/system_dlkm.img"))).thenReturn(true);
    when(mockLocalFileUtil.isFileExist(deviceBootImg)).thenReturn(false, true);
    when(mockLocalFileUtil.isFileExist(deviceSystemDlkmImg)).thenReturn(false, true);
    ArgumentCaptor<Command> commandCaptor = ArgumentCaptor.forClass(Command.class);
    when(mockCommandExecutor.exec(commandCaptor.capture()))
        .thenReturn(
            FakeCommandResult.of(
                """
                Image size:              67108864 bytes
                Algorithm:               SHA256_RSA2048
                Rollback Index:          10
                    Prop: com.android.build.boot.os_version -> '16'
                """,
                "",
                0),
            FakeCommandResult.of("", "", 0),
            FakeCommandResult.of(
                """
                Image size:              16777216 bytes
                Algorithm:               NONE
                    Hashtree descriptor:
                      Hash Algorithm:        sha256
                """,
                "",
                0),
            FakeCommandResult.of("", "", 0));
    GkiAvbFooterSigner signer =
        createSigner(defaultConfigBuilder().setDeviceImage(deviceImageZip).build());

    ImmutableMap<String, File> updated =
        signer.addHashFooters(
            tmpDir,
            ImmutableMap.of(
                "boot", new File("/gki/boot.img"), "system_dlkm", new File("/gki/system_dlkm.img")),
            mockLog);

    assertThat(updated)
        .containsExactly("boot", copiedBoot.toFile(), "system_dlkm", copiedSystemDlkm.toFile())
        .inOrder();
    List<Command> cmds = commandCaptor.getAllValues();
    assertThat(cmds).hasSize(4);
    assertThat(cmds.get(0).getArguments())
        .containsExactly("info_image", "--image", deviceBootImg.toString())
        .inOrder();
    assertThat(cmds.get(1).getArguments())
        .containsExactly(
            "add_hash_footer",
            "--image",
            copiedBoot.toString(),
            "--partition_size",
            "67108864",
            "--partition_name",
            "boot",
            "--prop",
            "com.android.build.boot.os_version:16",
            "--rollback_index",
            "10",
            "--algorithm",
            "SHA256_RSA2048",
            "--key",
            rsa2048KeyPath.toString())
        .inOrder();
    assertThat(cmds.get(2).getArguments())
        .containsExactly("info_image", "--image", deviceSystemDlkmImg.toString())
        .inOrder();
    assertThat(cmds.get(3).getArguments())
        .containsExactly(
            "add_hashtree_footer",
            "--do_not_generate_fec",
            "--image",
            copiedSystemDlkm.toString(),
            "--partition_name",
            "system_dlkm",
            "--hash_algorithm",
            "sha256")
        .inOrder();
  }

  @Test
  public void addHashFooters_fromDeviceImage_unsignedInfoImageFailureSkipsCleanly()
      throws Exception {
    stubOtaToolsExtracted(DEFAULT_OTATOOLS_ZIP);
    File deviceImageDir = tempFolder.newFolder("device_images");
    Path deviceBootImg = deviceImageDir.toPath().resolve("boot.img");
    File inputBootImage = new File("/gki/boot.img");
    when(mockLocalFileUtil.isDirExist(deviceImageDir.getPath())).thenReturn(true);
    when(mockLocalFileUtil.isFileExist(deviceBootImg)).thenReturn(true);
    CommandFailureException mockFailure = Mockito.mock(CommandFailureException.class);
    ArgumentCaptor<Command> commandCaptor = ArgumentCaptor.forClass(Command.class);
    when(mockCommandExecutor.exec(commandCaptor.capture())).thenThrow(mockFailure);
    GkiAvbFooterSigner signer =
        createSigner(defaultConfigBuilder().setDeviceImage(deviceImageDir).build());

    ImmutableMap<String, File> result =
        signer.addHashFooters(tmpDir, ImmutableMap.of("boot", inputBootImage), mockLog);

    assertThat(result).containsEntry("boot", inputBootImage);
    assertThat(commandCaptor.getAllValues()).hasSize(1);
    assertThat(commandCaptor.getValue().getArguments())
        .containsExactly("info_image", "--image", deviceBootImg.toString())
        .inOrder();
  }

  @Test
  public void addHashFooters_nonDirectoryNonZipDeviceImage_skipsAvbtool() throws Exception {
    File regularDeviceImage = tempFolder.newFile("single_boot.img");
    File inputBootImage = tempFolder.newFile("boot.img");
    GkiAvbFooterSigner signer =
        createSignerWithRealLocalFileUtil(
            defaultConfigBuilder().setDeviceImage(regularDeviceImage).build());

    ImmutableMap<String, File> unused =
        signer.addHashFooters(tmpDir, ImmutableMap.of("boot", inputBootImage), mockLog);

    verify(mockCommandExecutor, never()).exec(any(Command.class));
  }

  @Test
  public void addHashFooters_missingEntryInDeviceImageZip_skipsCleanly() throws Exception {
    File deviceImageZip = new File("/path/to/device_image.zip");
    Path deviceImageDestDir = tempFolder.newFolder("device_image_missing_entry").toPath();
    File inputBootImage = new File("/gki/boot.img");
    when(mockLocalFileUtil.createTempDir(tmpDir, "device_image.zip_"))
        .thenReturn(deviceImageDestDir);
    when(mockLocalFileUtil.unzipFile(
            deviceImageZip.toString(), "boot.img", deviceImageDestDir.toString()))
        .thenThrow(
            new MobileHarnessException(
                BasicErrorId.LOCAL_FILE_UNZIP_FILENAME_NOT_MATCHED, "filename not matched"));
    GkiAvbFooterSigner signer =
        createSigner(defaultConfigBuilder().setDeviceImage(deviceImageZip).build());

    ImmutableMap<String, File> result =
        signer.addHashFooters(tmpDir, ImmutableMap.of("boot", inputBootImage), mockLog);

    assertThat(result).containsEntry("boot", inputBootImage);
  }

  @Test
  public void addHashFooters_explicitBootKeyAndAlgorithm_overridesMiscInfo() throws Exception {
    Path otaDestDir = stubOtaToolsExtracted(DEFAULT_OTATOOLS_ZIP);
    Path explicitKeyPath = otaDestDir.resolve("explicit/boot_key.pem");
    Path miscInfoPath = Path.of("/path/to/misc_info.txt");
    Path copiedBoot = stubTempImageCopy("boot");
    when(mockLocalFileUtil.isFileExist(explicitKeyPath)).thenReturn(true);
    when(mockLocalFileUtil.isFileExist(Path.of("/images/boot.img"))).thenReturn(true);
    stubMiscInfoFile(
        miscInfoPath,
        ImmutableList.of(
            "boot_size=67108864",
            "avb_boot_add_hash_footer_args=--prop com.android.build.boot.os_version:16",
            "avb_boot_algorithm=SHA256_RSA2048",
            "avb_boot_key_path=misc_boot.pem"));
    ArgumentCaptor<Command> commandCaptor = captureAvbCommands();
    GkiAvbFooterSigner signer =
        createSigner(
            defaultConfigBuilder()
                .setMiscInfoFile(miscInfoPath.toFile())
                .setBootImgKeyPath("explicit/boot_key.pem")
                .setBootImgAlgorithm("SHA256_RSA4096")
                .build());

    ImmutableMap<String, File> updated =
        signer.addHashFooters(
            tmpDir, ImmutableMap.of("boot", new File("/images/boot.img")), mockLog);

    assertThat(updated).containsEntry("boot", copiedBoot.toFile());
    assertThat(commandCaptor.getValue().getArguments())
        .containsExactly(
            "add_hash_footer",
            "--image",
            copiedBoot.toString(),
            "--partition_size",
            "67108864",
            "--partition_name",
            "boot",
            "--prop",
            "com.android.build.boot.os_version:16",
            "--algorithm",
            "SHA256_RSA4096",
            "--key",
            explicitKeyPath.toString())
        .inOrder();
  }

  enum BootAlgorithmOverrideCase {
    DIFFERENT_ALGORITHM_USES_DEFAULT_KEY(
        "SHA256_RSA4096", "external/avb/test/data/testkey_rsa4096.pem", "keys/rsa2048.pem"),
    SAME_ALGORITHM_PRESERVES_METADATA_KEY(
        "SHA256_RSA2048", "keys/rsa2048.pem", "external/avb/test/data/testkey_rsa2048.pem");

    final String overrideAlgorithm;
    final String expectedKeyRelativePath;
    final String alternateKeyRelativePath;

    BootAlgorithmOverrideCase(
        String overrideAlgorithm, String expectedKeyRelativePath, String alternateKeyRelativePath) {
      this.overrideAlgorithm = overrideAlgorithm;
      this.expectedKeyRelativePath = expectedKeyRelativePath;
      this.alternateKeyRelativePath = alternateKeyRelativePath;
    }
  }

  @Test
  public void addHashFooters_bootAlgorithmOverrideWithoutKey_selectsMatchingKey(
      @TestParameter BootAlgorithmOverrideCase testCase) throws Exception {
    Path otaDestDir = stubOtaToolsExtracted(DEFAULT_OTATOOLS_ZIP);
    Path expectedKeyPath = otaDestDir.resolve(testCase.expectedKeyRelativePath);
    Path alternateKeyPath = otaDestDir.resolve(testCase.alternateKeyRelativePath);
    Path miscInfoPath = Path.of("/path/to/misc_info.txt");
    Path copiedBoot = stubTempImageCopy("boot");
    when(mockLocalFileUtil.isFileExist(expectedKeyPath)).thenReturn(true);
    when(mockLocalFileUtil.isFileExist(alternateKeyPath)).thenReturn(true);
    when(mockLocalFileUtil.isFileExist(Path.of("/images/boot.img"))).thenReturn(true);
    stubMiscInfoFile(
        miscInfoPath,
        ImmutableList.of(
            "boot_size=67108864",
            "avb_boot_add_hash_footer_args=--prop com.android.build.boot.os_version:16",
            "avb_boot_algorithm=SHA256_RSA2048",
            "avb_boot_key_path=keys/rsa2048.pem"));
    ArgumentCaptor<Command> commandCaptor = captureAvbCommands();
    GkiAvbFooterSigner signer =
        createSigner(
            defaultConfigBuilder()
                .setMiscInfoFile(miscInfoPath.toFile())
                .setBootImgAlgorithm(testCase.overrideAlgorithm)
                .build());

    ImmutableMap<String, File> updated =
        signer.addHashFooters(
            tmpDir, ImmutableMap.of("boot", new File("/images/boot.img")), mockLog);

    assertThat(updated).containsEntry("boot", copiedBoot.toFile());
    assertThat(commandCaptor.getValue().getArguments())
        .containsExactly(
            "add_hash_footer",
            "--image",
            copiedBoot.toString(),
            "--partition_size",
            "67108864",
            "--partition_name",
            "boot",
            "--prop",
            "com.android.build.boot.os_version:16",
            "--algorithm",
            testCase.overrideAlgorithm,
            "--key",
            expectedKeyPath.toString())
        .inOrder();
  }

  @Test
  public void resolveAvbKeyPath_matchingBootAlgorithm_usesExplicitBootKey() throws Exception {
    Path otaDestDir = stubOtaToolsExtracted(DEFAULT_OTATOOLS_ZIP);
    Path explicitKeyPath = otaDestDir.resolve("explicit/boot_key.pem");
    when(mockLocalFileUtil.isFileExist(explicitKeyPath)).thenReturn(true);
    GkiAvbFooterSigner signer =
        createSigner(
            defaultConfigBuilder()
                .setBootImgKeyPath("explicit/boot_key.pem")
                .setBootImgAlgorithm("SHA256_RSA4096")
                .build());

    String resolved =
        signer.resolveAvbKeyPath(
            tmpDir, "dtbo", "SHA256_RSA4096", /* metadataKeyPath= */ null, mockLog);

    assertThat(resolved).isEqualTo(explicitKeyPath.toString());
  }

  @Test
  public void resolveAvbKeyPath_differentAlgorithm_fallsBackToAlgorithmDefaultKey()
      throws Exception {
    Path otaDestDir = stubOtaToolsExtracted(DEFAULT_OTATOOLS_ZIP);
    Path rsa8192DefaultKey = otaDestDir.resolve("external/avb/test/data/testkey_rsa8192.pem");
    when(mockLocalFileUtil.isFileExist(rsa8192DefaultKey)).thenReturn(true);
    GkiAvbFooterSigner signer =
        createSigner(
            defaultConfigBuilder()
                .setBootImgKeyPath("explicit/boot_key.pem")
                .setBootImgAlgorithm("SHA256_RSA4096")
                .build());

    String resolved =
        signer.resolveAvbKeyPath(
            tmpDir, "system_dlkm", "SHA256_RSA8192", /* metadataKeyPath= */ null, mockLog);

    assertThat(resolved).isEqualTo(rsa8192DefaultKey.toString());
  }

  @Test
  public void resolveAvbKeyPath_customImageKeyFile_resolvesKeysSeparatelyFromOtaToolsZip()
      throws Exception {
    File customKeysZip = new File("/path/to/custom_keys.zip");
    Path keysDestDir = tempFolder.newFolder("custom_keys_extracted").toPath();
    Path customKeyPath = keysDestDir.resolve("external/avb/test/data/testkey_rsa2048.pem");
    when(mockLocalFileUtil.createTempDir(tmpDir, "custom_keys.zip_")).thenReturn(keysDestDir);
    when(mockLocalFileUtil.isFileExist(customKeyPath)).thenReturn(true);
    GkiAvbFooterSigner signer =
        createSigner(defaultConfigBuilder().setImageKeyFile(customKeysZip).build());

    String resolved =
        signer.resolveAvbKeyPath(
            tmpDir, "boot", "SHA256_RSA2048", /* metadataKeyPath= */ null, mockLog);

    assertThat(resolved).isEqualTo(customKeyPath.toString());
  }

  enum DefaultAvbAlgorithmKeyCase {
    SHA256_RSA2048("external/avb/test/data/testkey_rsa2048.pem"),
    SHA256_RSA4096("external/avb/test/data/testkey_rsa4096.pem"),
    SHA256_RSA8192("external/avb/test/data/testkey_rsa8192.pem"),
    SHA256_MLDSA65("external/avb/test/data/testkey_mldsa65.pem"),
    SHA512_MLDSA87("external/avb/test/data/testkey_mldsa87.pem");

    final String expectedKeyRelativePath;

    DefaultAvbAlgorithmKeyCase(String expectedKeyRelativePath) {
      this.expectedKeyRelativePath = expectedKeyRelativePath;
    }
  }

  @Test
  public void resolveAvbKeyPath_defaultKeysForRsaAndMldsaAlgorithms(
      @TestParameter DefaultAvbAlgorithmKeyCase testCase) throws Exception {
    Path otaDestDir = stubOtaToolsExtracted(DEFAULT_OTATOOLS_ZIP);
    Path expectedKey = otaDestDir.resolve(testCase.expectedKeyRelativePath);
    when(mockLocalFileUtil.isFileExist(expectedKey)).thenReturn(true);
    GkiAvbFooterSigner signer = createSigner(defaultConfigBuilder().build());

    String resolved =
        signer.resolveAvbKeyPath(
            tmpDir, "boot", testCase.name(), /* metadataKeyPath= */ null, mockLog);

    assertThat(resolved).isEqualTo(expectedKey.toString());
  }

  @Test
  public void resolveAvbKeyPath_singlePemImageKeyFile_reusesSamePemKeyForPartitions(
      @TestParameter({"boot", "vendor_dlkm"}) String partition) throws Exception {
    Path singlePemKey = Files.writeString(tempFolder.newFile("single_key.pem").toPath(), "pem");
    GkiAvbFooterSigner signer =
        createSignerWithRealLocalFileUtil(
            defaultConfigBuilder()
                .setImageKeyFile(singlePemKey.toFile())
                .setBootImgKeyPath("ignored/boot_key_typo.pem")
                .setBootImgAlgorithm("SHA256_RSA2048")
                .build());

    String resolved =
        signer.resolveAvbKeyPath(
            tmpDir, partition, "SHA256_RSA4096", "ignored/metadata_key.pem", mockLog);

    assertThat(resolved).isEqualTo(singlePemKey.toString());
  }

  enum MissingExplicitImageKeyFileCase {
    MISSING_FILE {
      @Override
      File create(TemporaryFolder tempFolder) {
        return tempFolder.getRoot().toPath().resolve("missing_key.pem").toFile();
      }
    },
    BROKEN_SYMLINK {
      @Override
      File create(TemporaryFolder tempFolder) throws IOException {
        Path brokenLink = tempFolder.getRoot().toPath().resolve("broken_key.pem");
        Path missingTarget = tempFolder.getRoot().toPath().resolve("missing_target.pem");
        return Files.createSymbolicLink(brokenLink, missingTarget).toFile();
      }
    };

    abstract File create(TemporaryFolder tempFolder) throws IOException;
  }

  @Test
  public void resolveAvbKeyPath_missingExplicitNonZipImageKeyFile_throwsNotFound(
      @TestParameter MissingExplicitImageKeyFileCase testCase) throws Exception {
    File missingImageKeyFile = testCase.create(tempFolder);
    GkiAvbFooterSigner signer =
        createSignerWithRealLocalFileUtil(
            defaultConfigBuilder().setImageKeyFile(missingImageKeyFile).build());

    MobileHarnessException exception =
        assertThrows(
            MobileHarnessException.class,
            () ->
                signer.resolveAvbKeyPath(
                    tmpDir, "boot", "SHA256_RSA2048", /* metadataKeyPath= */ null, mockLog));

    assertThat(exception.getErrorId()).isEqualTo(AndroidErrorId.ANDROID_GKI_ARTIFACT_NOT_FOUND);
  }

  @Test
  public void addHashFooters_plainAvbtoolWithoutImageKeyFile_doesNotUseAvbtoolAsKey()
      throws Exception {
    File plainAvbtool = tempFolder.newFile("avbtool");
    Path bootImg = Files.writeString(tempFolder.newFile("boot.img").toPath(), "boot");
    Path miscInfoPath =
        Files.writeString(
            tempFolder.newFile("misc_info_plain_avbtool.txt").toPath(),
            """
            boot_size=67108864
            avb_boot_add_hash_footer_args=--prop com.android.build.boot.os_version:16
            avb_boot_algorithm=SHA256_RSA2048
            """);
    ArgumentCaptor<Command> commandCaptor = captureAvbCommands();
    GkiAvbFooterSigner signer =
        createSignerWithRealLocalFileUtil(
            AvbSigningConfig.builder()
                .setOtaToolsZip(plainAvbtool)
                .setMiscInfoFile(miscInfoPath.toFile())
                .build());

    ImmutableMap<String, File> result =
        signer.addHashFooters(tmpDir, ImmutableMap.of("boot", bootImg.toFile()), mockLog);

    assertThat(commandCaptor.getValue().getArguments())
        .containsExactly(
            "add_hash_footer",
            "--image",
            result.get("boot").getAbsolutePath(),
            "--partition_size",
            "67108864",
            "--partition_name",
            "boot",
            "--prop",
            "com.android.build.boot.os_version:16")
        .inOrder();
  }

  @Test
  public void resolveAvbKeyPath_unknownAlgorithm_returnsNull() throws Exception {
    File keysDir = tempFolder.newFolder("unknown_algo_keys_dir");
    when(mockLocalFileUtil.isDirExist(keysDir.getPath())).thenReturn(true);
    GkiAvbFooterSigner signer =
        createSigner(defaultConfigBuilder().setImageKeyFile(keysDir).build());

    String resolved =
        signer.resolveAvbKeyPath(
            tmpDir, "boot", "SHA256_UNKNOWN_ALGO", /* metadataKeyPath= */ null, mockLog);

    assertThat(resolved).isNull();
  }

  @Test
  public void resolveAvbKeyPath_missingExplicitBootImageKeyPath_throwsNotFound(
      @TestParameter({"boot", "dtbo"}) String partition) throws Exception {
    File keysDir = tempFolder.newFolder("explicit_keys_dir");
    GkiAvbFooterSigner signer =
        createSignerWithRealLocalFileUtil(
            defaultConfigBuilder()
                .setImageKeyFile(keysDir)
                .setBootImgKeyPath("missing/boot_key.pem")
                .setBootImgAlgorithm("SHA256_RSA4096")
                .build());

    MobileHarnessException exception =
        assertThrows(
            MobileHarnessException.class,
            () ->
                signer.resolveAvbKeyPath(
                    tmpDir, partition, "SHA256_RSA4096", /* metadataKeyPath= */ null, mockLog));

    assertThat(exception.getErrorId()).isEqualTo(AndroidErrorId.ANDROID_GKI_ARTIFACT_NOT_FOUND);
  }

  @Test
  public void resolveAvbKeyPath_invalidOrUnmatchedMetadataKey_returnsNull(
      @TestParameter({"/abs/key.pem", "../escape.pem", "[unclosed_regex.pem"}) String keyPath)
      throws Exception {
    File keysDir = tempFolder.newFolder("invalid_metadata_key_dir");
    GkiAvbFooterSigner signer =
        createSignerWithRealLocalFileUtil(defaultConfigBuilder().setImageKeyFile(keysDir).build());

    String resolved = signer.resolveAvbKeyPath(tmpDir, "boot", "SHA256_RSA2048", keyPath, mockLog);

    assertThat(resolved).isNull();
  }

  @Test
  public void resolveAvbKeyPath_invalidExplicitBootKeyName_throwsInvalidName() throws Exception {
    File keysDir = tempFolder.newFolder("invalid_explicit_key_dir");
    GkiAvbFooterSigner signer =
        createSignerWithRealLocalFileUtil(
            defaultConfigBuilder()
                .setImageKeyFile(keysDir)
                .setBootImgKeyPath("../escape.pem")
                .setBootImgAlgorithm("SHA256_RSA4096")
                .build());

    MobileHarnessException exception =
        assertThrows(
            MobileHarnessException.class,
            () ->
                signer.resolveAvbKeyPath(
                    tmpDir, "boot", "SHA256_RSA4096", /* metadataKeyPath= */ null, mockLog));

    assertThat(exception.getErrorId()).isEqualTo(AndroidErrorId.ANDROID_GKI_ARTIFACT_INVALID_NAME);
  }

  @Test
  public void resolveAvbKeyPath_escapingSymlinkMetadataKey_throwsPathEscape() throws Exception {
    Path keysDir = tempFolder.newFolder("symlink_escape_keys_dir").toPath();
    Path outsideKey = Files.writeString(tempFolder.newFile("outside_key.pem").toPath(), "pem");
    Files.createSymbolicLink(keysDir.resolve("escape.pem"), outsideKey);
    GkiAvbFooterSigner signer =
        createSignerWithRealLocalFileUtil(
            defaultConfigBuilder().setImageKeyFile(keysDir.toFile()).build());

    MobileHarnessException exception =
        assertThrows(
            MobileHarnessException.class,
            () ->
                signer.resolveAvbKeyPath(tmpDir, "boot", "SHA256_RSA2048", "escape.pem", mockLog));

    assertThat(exception.getErrorId()).isEqualTo(AndroidErrorId.ANDROID_GKI_ARTIFACT_PATH_ESCAPE);
  }

  @Test
  public void resolveAvbKeyPath_bootAbsent_lazilyLoadsBootAlgorithmFromMiscInfo() throws Exception {
    File keysDir = tempFolder.newFolder("keys_dir_misc");
    Path bootOverrideKey = keysDir.toPath().resolve("override/boot_key.pem");
    Path miscInfoPath = Path.of("/path/to/misc_info.txt");
    when(mockLocalFileUtil.isDirExist(keysDir.getPath())).thenReturn(true);
    when(mockLocalFileUtil.isFileExist(bootOverrideKey)).thenReturn(true);
    stubMiscInfoFile(miscInfoPath, ImmutableList.of("avb_boot_algorithm=SHA256_RSA2048"));
    GkiAvbFooterSigner signer =
        createSigner(
            defaultConfigBuilder()
                .setImageKeyFile(keysDir)
                .setBootImgKeyPath("override/boot_key.pem")
                .setMiscInfoFile(miscInfoPath.toFile())
                .build());

    String resolved =
        signer.resolveAvbKeyPath(
            tmpDir, "dtbo", "SHA256_RSA2048", /* metadataKeyPath= */ null, mockLog);

    assertThat(resolved).isEqualTo(bootOverrideKey.toString());
  }

  @Test
  public void resolveAvbKeyPath_bootAbsent_lazilyLoadsBootAlgorithmFromDeviceImage()
      throws Exception {
    stubOtaToolsExtracted(DEFAULT_OTATOOLS_ZIP);
    File keysDir = tempFolder.newFolder("keys_dir_device");
    Path bootOverrideKey = keysDir.toPath().resolve("override/boot_key.pem");
    File deviceDir = tempFolder.newFolder("device_images");
    Path deviceBootImg = deviceDir.toPath().resolve("boot.img");
    when(mockLocalFileUtil.isDirExist(keysDir.getPath())).thenReturn(true);
    when(mockLocalFileUtil.isFileExist(bootOverrideKey)).thenReturn(true);
    when(mockLocalFileUtil.isDirExist(deviceDir.getPath())).thenReturn(true);
    when(mockLocalFileUtil.isFileExist(deviceBootImg)).thenReturn(true);
    when(mockCommandExecutor.exec(
            argThat(cmd ->
                cmd.getArguments()
                    .equals(ImmutableList.of("info_image", "--image", deviceBootImg.toString())))))
        .thenReturn(FakeCommandResult.of("Algorithm:                SHA256_RSA2048\n", "", 0));
    GkiAvbFooterSigner signer =
        createSigner(
            defaultConfigBuilder()
                .setImageKeyFile(keysDir)
                .setBootImgKeyPath("override/boot_key.pem")
                .setDeviceImage(deviceDir)
                .build());

    String resolved =
        signer.resolveAvbKeyPath(
            tmpDir, "dtbo", "SHA256_RSA2048", /* metadataKeyPath= */ null, mockLog);

    assertThat(resolved).isEqualTo(bootOverrideKey.toString());
  }

  @Test
  public void addHashFooters_missingMiscInfoFile_returnsOriginalImages() throws Exception {
    Path missingMiscInfo = Path.of("/path/to/missing_misc_info.txt");
    File inputBootImage = new File("/images/boot.img");
    when(mockLocalFileUtil.isFileExist(missingMiscInfo)).thenReturn(false);
    Mockito.lenient()
        .when(mockLocalFileUtil.readLineListFromFile(missingMiscInfo.toString()))
        .thenThrow(new AssertionError("Should not read missing misc_info.txt"));
    GkiAvbFooterSigner signer =
        createSigner(defaultConfigBuilder().setMiscInfoFile(missingMiscInfo.toFile()).build());

    ImmutableMap<String, File> result =
        signer.addHashFooters(tmpDir, ImmutableMap.of("boot", inputBootImage), mockLog);

    assertThat(result).containsExactly("boot", inputBootImage);
  }

  @Test
  public void addHashFooters_unreadableMiscInfoFile_returnsOriginalImages() throws Exception {
    Path unreadableMiscInfo = Path.of("/path/to/unreadable_misc_info.txt");
    File inputBootImage = new File("/images/boot.img");
    when(mockLocalFileUtil.isFileExist(unreadableMiscInfo)).thenReturn(true);
    when(mockLocalFileUtil.readLineListFromFile(unreadableMiscInfo.toString()))
        .thenThrow(
            new MobileHarnessException(
                BasicErrorId.LOCAL_FILE_READ_LINES_FROM_FILE, "permission denied"));
    GkiAvbFooterSigner signer =
        createSigner(defaultConfigBuilder().setMiscInfoFile(unreadableMiscInfo.toFile()).build());

    ImmutableMap<String, File> result =
        signer.addHashFooters(tmpDir, ImmutableMap.of("boot", inputBootImage), mockLog);

    assertThat(result).containsExactly("boot", inputBootImage);
  }

  @Test
  public void addHashFooters_missingSigningKey_signsUnsigned() throws Exception {
    stubOtaToolsExtracted(DEFAULT_OTATOOLS_ZIP);
    Path miscInfoPath = Path.of("/path/to/misc_info.txt");
    Path copiedBoot = stubTempImageCopy("boot");
    when(mockLocalFileUtil.isFileExist(Path.of("/images/boot.img"))).thenReturn(true);
    stubMiscInfoFile(
        miscInfoPath,
        ImmutableList.of(
            "boot_size=67108864",
            "avb_boot_add_hash_footer_args=--prop com.android.build.boot.os_version:16",
            "avb_boot_algorithm=SHA256_RSA2048",
            "avb_boot_key_path=non/existent/key.pem"));
    ArgumentCaptor<Command> commandCaptor = captureAvbCommands();
    GkiAvbFooterSigner signer =
        createSigner(defaultConfigBuilder().setMiscInfoFile(miscInfoPath.toFile()).build());

    ImmutableMap<String, File> result =
        signer.addHashFooters(
            tmpDir, ImmutableMap.of("boot", new File("/images/boot.img")), mockLog);

    assertThat(result).containsEntry("boot", copiedBoot.toFile());
    assertThat(commandCaptor.getValue().getArguments())
        .containsExactly(
            "add_hash_footer",
            "--image",
            copiedBoot.toString(),
            "--partition_size",
            "67108864",
            "--partition_name",
            "boot",
            "--prop",
            "com.android.build.boot.os_version:16")
        .inOrder();
  }

  @Test
  public void addHashFooters_noneAlgorithmWithExplicitBootKey_signsUnsigned() throws Exception {
    stubOtaToolsExtracted(DEFAULT_OTATOOLS_ZIP);
    Path miscInfoPath = Path.of("/path/to/misc_info.txt");
    Path copiedBoot = stubTempImageCopy("boot");
    when(mockLocalFileUtil.isFileExist(Path.of("/images/boot.img"))).thenReturn(true);
    stubMiscInfoFile(
        miscInfoPath,
        ImmutableList.of(
            "boot_size=67108864",
            "avb_boot_add_hash_footer_args=--prop com.android.build.boot.os_version:16",
            "avb_boot_algorithm=NONE"));
    ArgumentCaptor<Command> commandCaptor = captureAvbCommands();
    GkiAvbFooterSigner signer =
        createSigner(
            defaultConfigBuilder()
                .setMiscInfoFile(miscInfoPath.toFile())
                .setBootImgKeyPath("explicit/boot_key.pem")
                .build());

    ImmutableMap<String, File> result =
        signer.addHashFooters(
            tmpDir, ImmutableMap.of("boot", new File("/images/boot.img")), mockLog);

    assertThat(result).containsEntry("boot", copiedBoot.toFile());
    assertThat(commandCaptor.getValue().getArguments())
        .containsExactly(
            "add_hash_footer",
            "--image",
            copiedBoot.toString(),
            "--partition_size",
            "67108864",
            "--partition_name",
            "boot",
            "--prop",
            "com.android.build.boot.os_version:16")
        .inOrder();
  }

  enum MissingFooterMetadataCase {
    MISSING_FOOTER_ARGS("boot_size=67108864"),
    MISSING_PARTITION_SIZE(
        "avb_boot_add_hash_footer_args=--prop com.android.build.boot.os_version:16");

    final String miscInfoLine;

    MissingFooterMetadataCase(String miscInfoLine) {
      this.miscInfoLine = miscInfoLine;
    }
  }

  @Test
  public void addHashFooters_missingFooterMetadataForHashFooter_skipsCleanly(
      @TestParameter MissingFooterMetadataCase testCase) throws Exception {
    Path miscInfoPath = Path.of("/path/to/misc_info.txt");
    File inputBootImage = new File("/images/boot.img");
    stubMiscInfoFile(miscInfoPath, ImmutableList.of(testCase.miscInfoLine));
    GkiAvbFooterSigner signer =
        createSigner(defaultConfigBuilder().setMiscInfoFile(miscInfoPath.toFile()).build());

    ImmutableMap<String, File> result =
        signer.addHashFooters(tmpDir, ImmutableMap.of("boot", inputBootImage), mockLog);

    assertThat(result).containsExactly("boot", inputBootImage);
  }

  enum DisallowedAvbFooterArgsCase {
    SIGNING_HELPER(
        GkiAvbFooterSigner.AVB_ADD_HASH_FOOTER, ImmutableList.of("--signing_helper", "/bin/evil")),
    SIGNING_HELPER_WITH_FILES(
        GkiAvbFooterSigner.AVB_ADD_HASH_FOOTER,
        ImmutableList.of("--signing_helper_with_files=/bin/evil")),
    PREFIX_ABBREVIATION(
        GkiAvbFooterSigner.AVB_ADD_HASH_FOOTER, ImmutableList.of("--signing_h", "/bin/evil")),
    PROP_FROM_FILE(
        GkiAvbFooterSigner.AVB_ADD_HASH_FOOTER,
        ImmutableList.of("--prop_from_file", "k:/etc/passwd")),
    OUTPUT_VBMETA_IMAGE(
        GkiAvbFooterSigner.AVB_ADD_HASH_FOOTER,
        ImmutableList.of("--output_vbmeta_image", "/tmp/out")),
    IMAGE(GkiAvbFooterSigner.AVB_ADD_HASH_FOOTER, ImmutableList.of("--image", "/tmp/other.img")),
    KEY(GkiAvbFooterSigner.AVB_ADD_HASH_FOOTER, ImmutableList.of("--key", "/tmp/other.pem")),
    ALGORITHM(
        GkiAvbFooterSigner.AVB_ADD_HASH_FOOTER, ImmutableList.of("--algorithm", "SHA256_RSA2048")),
    HASHTREE_ONLY_FLAG_ON_HASH_FOOTER(
        GkiAvbFooterSigner.AVB_ADD_HASH_FOOTER, ImmutableList.of("--block_size", "4096")),
    HASHTREE_ONLY_BOOLEAN_FLAG_ON_HASH_FOOTER(
        GkiAvbFooterSigner.AVB_ADD_HASH_FOOTER, ImmutableList.of("--no_hashtree")),
    MISSING_VALUE(GkiAvbFooterSigner.AVB_ADD_HASH_FOOTER, ImmutableList.of("--prop")),
    FLAG_LIKE_VALUE(
        GkiAvbFooterSigner.AVB_ADD_HASH_FOOTER, ImmutableList.of("--prop", "--signing_helper")),
    EMPTY_EQUALS_VALUE(GkiAvbFooterSigner.AVB_ADD_HASH_FOOTER, ImmutableList.of("--prop=")),
    VALUE_ON_BOOLEAN_FLAG(
        GkiAvbFooterSigner.AVB_ADD_HASHTREE_FOOTER, ImmutableList.of("--do_not_generate_fec=true"));

    final String footerSubCmd;
    final ImmutableList<String> footerArgs;

    DisallowedAvbFooterArgsCase(String footerSubCmd, ImmutableList<String> footerArgs) {
      this.footerSubCmd = footerSubCmd;
      this.footerArgs = footerArgs;
    }
  }

  @Test
  public void validateAvbFooterArgs_disallowedOrMalformedArgs_throws(
      @TestParameter DisallowedAvbFooterArgsCase testCase) {
    MobileHarnessException exception =
        assertThrows(
            MobileHarnessException.class,
            () ->
                GkiAvbFooterSigner.validateAvbFooterArgs(
                    testCase.footerArgs, testCase.footerSubCmd));

    assertThat(exception.getErrorId())
        .isEqualTo(AndroidErrorId.ANDROID_GKI_AVB_INVALID_FOOTER_ARGS);
  }

  enum AllowedAvbFooterArgsCase {
    HASH_FOOTER(
        "boot",
        ImmutableList.of(
            "boot_size=67108864",
            "avb_boot_add_hash_footer_args=--prop com.android.build.boot.os_version:14"
                + " --hash_algorithm=sha256 --rollback_index 1 --use_persistent_digest"),
        ImmutableList.of("add_hash_footer"),
        ImmutableList.of(
            "--partition_size",
            "67108864",
            "--partition_name",
            "boot",
            "--prop",
            "com.android.build.boot.os_version:14",
            "--hash_algorithm=sha256",
            "--rollback_index",
            "1",
            "--use_persistent_digest")),
    HASHTREE_FOOTER(
        "system_dlkm",
        ImmutableList.of(
            "avb_system_dlkm_hashtree_enable=true",
            "avb_system_dlkm_add_hashtree_footer_args=--fec_num_roots 2 --block_size=4096"
                + " --do_not_generate_fec"),
        ImmutableList.of("add_hashtree_footer", "--do_not_generate_fec"),
        ImmutableList.of(
            "--partition_name",
            "system_dlkm",
            "--fec_num_roots",
            "2",
            "--block_size=4096",
            "--do_not_generate_fec"));

    final String partition;
    final ImmutableList<String> miscInfoLines;
    final ImmutableList<String> leadingArgs;
    final ImmutableList<String> trailingArgs;

    AllowedAvbFooterArgsCase(
        String partition,
        ImmutableList<String> miscInfoLines,
        ImmutableList<String> leadingArgs,
        ImmutableList<String> trailingArgs) {
      this.partition = partition;
      this.miscInfoLines = miscInfoLines;
      this.leadingArgs = leadingArgs;
      this.trailingArgs = trailingArgs;
    }
  }

  @Test
  public void addHashFooters_allowedFooterArgs_forwardsToAvbtool(
      @TestParameter AllowedAvbFooterArgsCase testCase) throws Exception {
    stubOtaToolsExtracted(DEFAULT_OTATOOLS_ZIP);
    Path miscInfoPath = Path.of("/path/to/misc_info.txt");
    Path imagePath = Path.of("/images/" + testCase.partition + ".img");
    Path copiedPath = stubTempImageCopy(testCase.partition);
    when(mockLocalFileUtil.isFileExist(imagePath)).thenReturn(true);
    stubMiscInfoFile(miscInfoPath, testCase.miscInfoLines);
    ArgumentCaptor<Command> commandCaptor = captureAvbCommands();
    GkiAvbFooterSigner signer =
        createSigner(defaultConfigBuilder().setMiscInfoFile(miscInfoPath.toFile()).build());

    ImmutableMap<String, File> result =
        signer.addHashFooters(
            tmpDir, ImmutableMap.of(testCase.partition, imagePath.toFile()), mockLog);

    assertThat(result).containsEntry(testCase.partition, copiedPath.toFile());
    ImmutableList<String> expectedArgs =
        ImmutableList.<String>builder()
            .addAll(testCase.leadingArgs)
            .add("--image", copiedPath.toString())
            .addAll(testCase.trailingArgs)
            .build();
    assertThat(commandCaptor.getValue().getArguments())
        .containsExactlyElementsIn(expectedArgs)
        .inOrder();
  }

  private record CopySourceFixture(Path inputImage, Path immutableSource, String expectedContent) {}

  enum CopySourceKind {
    READ_ONLY_REGULAR_FILE {
      @Override
      CopySourceFixture create(Path cacheDir) throws IOException {
        Path cachedBoot = Files.writeString(cacheDir.resolve("boot.img"), "original-cache-bytes");
        Files.setPosixFilePermissions(cachedBoot, PosixFilePermissions.fromString("r--r--r--"));
        return new CopySourceFixture(cachedBoot, cachedBoot, "original-cache-bytes");
      }
    },
    SYMLINK_TO_READ_ONLY_FILE {
      @Override
      CopySourceFixture create(Path cacheDir) throws IOException {
        Path cachedBoot = Files.writeString(cacheDir.resolve("boot.img"), "original-cache-bytes");
        Files.setPosixFilePermissions(cachedBoot, PosixFilePermissions.fromString("r--r--r--"));
        Path symlinkBoot = Files.createSymbolicLink(cacheDir.resolve("boot_link.img"), cachedBoot);
        return new CopySourceFixture(symlinkBoot, cachedBoot, "original-cache-bytes");
      }
    };

    abstract CopySourceFixture create(Path cacheDir) throws IOException;
  }

  @Test
  public void addHashFooters_alwaysCopiesToWritableTempAndLeavesOriginalIntact(
      @TestParameter CopySourceKind sourceKind) throws Exception {
    Path avbTmpDir = tempFolder.newFolder("avb_tmp").toPath();
    Path cacheDir = tempFolder.newFolder("read_only_cache").toPath();
    CopySourceFixture fixture = sourceKind.create(cacheDir);
    Path otaDir = tempFolder.newFolder("otatools_real").toPath();
    Path binDir = Files.createDirectories(otaDir.resolve("bin"));
    Files.writeString(binDir.resolve("avbtool"), "avbtool");
    Path miscInfoPath =
        Files.writeString(
            tempFolder.newFile("misc_info.txt").toPath(),
            "boot_size=67108864\navb_boot_add_hash_footer_args=--prop os:16\n");
    AtomicReference<Path> capturedSignedPath = new AtomicReference<>();
    AtomicReference<String> capturedPreSignContent = new AtomicReference<>();
    AtomicBoolean capturedWritable = new AtomicBoolean(false);
    when(mockCommandExecutor.exec(any(Command.class)))
        .thenAnswer(invocation -> {
          Command cmd = invocation.getArgument(0);
          int imageIdx = cmd.getArguments().indexOf("--image");
          Path targetImage = Path.of(cmd.getArguments().get(imageIdx + 1));
          capturedSignedPath.set(targetImage);
          capturedPreSignContent.set(Files.readString(targetImage));
          capturedWritable.set(Files.isWritable(targetImage));
          Files.writeString(targetImage, "signed-copy-bytes");
          return FakeCommandResult.of("", "", 0);
        });
    GkiAvbFooterSigner signer =
        createSignerWithRealLocalFileUtil(
            AvbSigningConfig.builder()
                .setOtaToolsZip(otaDir.toFile())
                .setMiscInfoFile(miscInfoPath.toFile())
                .build());

    File signedFile =
        signer
            .addHashFooters(
                avbTmpDir, ImmutableMap.of("boot", fixture.inputImage().toFile()), mockLog)
            .get("boot");

    assertThat(capturedWritable.get()).isTrue();
    assertThat(capturedPreSignContent.get()).isEqualTo(fixture.expectedContent());
    assertThat(signedFile.toPath()).isEqualTo(capturedSignedPath.get());
    assertThat(signedFile.toPath().startsWith(avbTmpDir)).isTrue();
    assertThat(signedFile.toPath()).isNotEqualTo(fixture.inputImage());
    assertThat(signedFile.toPath()).isNotEqualTo(fixture.immutableSource());
    assertThat(Files.readString(signedFile.toPath())).isEqualTo("signed-copy-bytes");
    assertThat(Files.readString(fixture.inputImage())).isEqualTo(fixture.expectedContent());
    assertThat(Files.readString(fixture.immutableSource())).isEqualTo(fixture.expectedContent());
  }

  @Test
  public void addHashFooters_missingSource_throwsNotFound() throws Exception {
    Path avbTmpDir = tempFolder.newFolder("avb_missing_src").toPath();
    Path missingBoot = avbTmpDir.resolve("missing_boot.img");
    Path miscInfoPath =
        Files.writeString(
            tempFolder.newFile("misc_info_missing_src.txt").toPath(),
            "boot_size=67108864\navb_boot_add_hash_footer_args=--prop os:16\n");
    GkiAvbFooterSigner signer =
        createSignerWithRealLocalFileUtil(
            defaultConfigBuilder().setMiscInfoFile(miscInfoPath.toFile()).build());

    MobileHarnessException exception =
        assertThrows(
            MobileHarnessException.class,
            () ->
                signer.addHashFooters(
                    avbTmpDir, ImmutableMap.of("boot", missingBoot.toFile()), mockLog));

    assertThat(exception.getErrorId()).isEqualTo(AndroidErrorId.ANDROID_GKI_ARTIFACT_NOT_FOUND);
  }

  @Test
  public void addHashFooters_brokenSymlink_throwsNotFound() throws Exception {
    Path avbTmpDir = tempFolder.newFolder("avb_broken_symlink").toPath();
    Path brokenSymlink =
        Files.createSymbolicLink(avbTmpDir.resolve("broken_boot.img"), Path.of("nonexistent.img"));
    Path miscInfoPath =
        Files.writeString(
            tempFolder.newFile("misc_info_broken_symlink.txt").toPath(),
            "boot_size=67108864\navb_boot_add_hash_footer_args=--prop os:16\n");
    GkiAvbFooterSigner signer =
        createSignerWithRealLocalFileUtil(
            defaultConfigBuilder().setMiscInfoFile(miscInfoPath.toFile()).build());

    MobileHarnessException exception =
        assertThrows(
            MobileHarnessException.class,
            () ->
                signer.addHashFooters(
                    avbTmpDir, ImmutableMap.of("boot", brokenSymlink.toFile()), mockLog));

    assertThat(exception.getErrorId()).isEqualTo(AndroidErrorId.ANDROID_GKI_ARTIFACT_NOT_FOUND);
  }

  enum AvbtoolCommandErrorCase {
    COMMAND_FAILURE(CommandFailureException.class),
    COMMAND_TIMEOUT(CommandTimeoutException.class);

    final Class<? extends CommandException> exceptionClass;

    AvbtoolCommandErrorCase(Class<? extends CommandException> exceptionClass) {
      this.exceptionClass = exceptionClass;
    }
  }

  @Test
  public void addHashFooters_avbtoolCommandException_throwsAvbToolCommandError(
      @TestParameter AvbtoolCommandErrorCase testCase) throws Exception {
    stubOtaToolsExtracted(DEFAULT_OTATOOLS_ZIP);
    Path miscInfoPath = Path.of("/path/to/misc_info.txt");
    Path imagePath = Path.of("/images/boot.img");
    Path unusedCopy = stubTempImageCopy("boot");
    when(mockLocalFileUtil.isFileExist(imagePath)).thenReturn(true);
    stubMiscInfoFile(
        miscInfoPath,
        ImmutableList.of(
            "boot_size=67108864",
            "avb_boot_add_hash_footer_args=--prop com.android.build.boot.os_version:16"));
    CommandException commandException = Mockito.mock(testCase.exceptionClass);
    when(mockCommandExecutor.exec(any(Command.class))).thenThrow(commandException);
    GkiAvbFooterSigner signer =
        createSigner(defaultConfigBuilder().setMiscInfoFile(miscInfoPath.toFile()).build());

    MobileHarnessException exception =
        assertThrows(
            MobileHarnessException.class,
            () ->
                signer.addHashFooters(
                    tmpDir, ImmutableMap.of("boot", imagePath.toFile()), mockLog));

    assertThat(exception.getErrorId()).isEqualTo(AndroidErrorId.ANDROID_GKI_AVB_TOOL_COMMAND_ERROR);
    assertThat(exception).hasCauseThat().isSameInstanceAs(commandException);
    assertThat(exception).hasMessageThat().contains("add_hash_footer");
  }

  private AvbSigningConfig.Builder defaultConfigBuilder() {
    return AvbSigningConfig.builder().setOtaToolsZip(DEFAULT_OTATOOLS_ZIP);
  }

  private Path stubTempImageCopy(String partitionName) throws Exception {
    Path copiedPath = tmpDir.resolve(partitionName + "_copy.img");
    when(mockLocalFileUtil.createTempFile(tmpDir, partitionName + "_", ".img"))
        .thenReturn(copiedPath);
    return copiedPath;
  }

  private void stubMiscInfoFile(Path miscInfoPath, List<String> lines) throws Exception {
    when(mockLocalFileUtil.isFileExist(miscInfoPath)).thenReturn(true);
    when(mockLocalFileUtil.readLineListFromFile(miscInfoPath.toString())).thenReturn(lines);
  }

  @CanIgnoreReturnValue
  private Path stubOtaToolsExtracted(File otaToolsZip) throws Exception {
    Path destDirPath = tmpDir.resolve("otatools_extracted");
    Path binDir = Files.createDirectories(destDirPath.resolve("bin"));
    Path avbtoolPath = Files.writeString(binDir.resolve("avbtool"), "");
    Path avbOpensslPath = Files.writeString(binDir.resolve("avb_openssl"), "");
    when(mockLocalFileUtil.createTempDir(tmpDir, otaToolsZip.getName() + "_"))
        .thenReturn(destDirPath);
    when(mockLocalFileUtil.isFileExist(avbtoolPath)).thenReturn(true);
    when(mockLocalFileUtil.isFileExist(avbOpensslPath)).thenReturn(true);
    return destDirPath;
  }

  private ArgumentCaptor<Command> captureAvbCommands() throws Exception {
    ArgumentCaptor<Command> commandCaptor = ArgumentCaptor.forClass(Command.class);
    when(mockCommandExecutor.exec(commandCaptor.capture()))
        .thenReturn(FakeCommandResult.of("", "", 0));
    return commandCaptor;
  }
}
