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

package com.google.devtools.mobileharness.platform.android.dropbox;

import static com.google.common.truth.Truth.assertThat;

import com.google.common.collect.ImmutableList;
import com.google.devtools.mobileharness.shared.util.runfiles.RunfilesUtil;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.List;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.JUnit4;

@RunWith(JUnit4.class)
public class DropboxParserTest {

  private static final String SYSTEM_TOMBSTONE_FILE =
      "javatests/com/google/devtools/mobileharness/platform/android/dropbox/testdata/system_tombstone.txt";
  private static final String SYSTEM_TOMBSTONE_37_FILE =
      "javatests/com/google/devtools/mobileharness/platform/android/dropbox/testdata/system_tombstone_37.txt";
  private static final String DATA_APP_ANR_FILE =
      "javatests/com/google/devtools/mobileharness/platform/android/dropbox/testdata/data_app_anr.txt";
  private static final String DATA_APP_CRASH_FILE =
      "javatests/com/google/devtools/mobileharness/platform/android/dropbox/testdata/data_app_crash.txt";
  private static final String DATA_APP_NATIVE_CRASH_FILE =
      "javatests/com/google/devtools/mobileharness/platform/android/dropbox/testdata/data_app_native_crash.txt";

  @Test
  public void getDropboxEntries_dataAppNativeCrash() throws Exception {
    var parser = new DropboxParser(DropboxTag.DATA_APP_NATIVE_CRASH);
    List<String> lines =
        Files.readAllLines(Path.of(RunfilesUtil.getRunfilesLocation(DATA_APP_NATIVE_CRASH_FILE)));
    for (String line : lines) {
      var unused = parser.onLine(line);
    }

    ImmutableList<DropboxEntry> entries = parser.getDropboxEntries();
    assertThat(entries).hasSize(2);

    assertThat(entries.get(0).tag()).isEqualTo(DropboxTag.DATA_APP_NATIVE_CRASH);
    assertThat(entries.get(0).timestamp()).isEqualTo(LocalDateTime.of(2025, 10, 24, 15, 13, 55));
    assertThat(entries.get(0).processName()).isEqualTo("com.test.app.native");

    assertThat(entries.get(1).tag()).isEqualTo(DropboxTag.DATA_APP_NATIVE_CRASH);
    assertThat(entries.get(1).timestamp()).isEqualTo(LocalDateTime.of(2025, 10, 24, 15, 46, 14));
    assertThat(entries.get(1).processName()).isEqualTo("com.test.app.native1");
  }

  @Test
  public void getDropboxEntries_dataAppCrash() throws Exception {
    var parser = new DropboxParser(DropboxTag.DATA_APP_CRASH);
    List<String> lines =
        Files.readAllLines(Path.of(RunfilesUtil.getRunfilesLocation(DATA_APP_CRASH_FILE)));
    for (String line : lines) {
      var unused = parser.onLine(line);
    }

    ImmutableList<DropboxEntry> entries = parser.getDropboxEntries();
    assertThat(entries).hasSize(2);

    assertThat(entries.get(0).tag()).isEqualTo(DropboxTag.DATA_APP_CRASH);
    assertThat(entries.get(0).timestamp()).isEqualTo(LocalDateTime.of(2025, 10, 24, 16, 33, 24));
    assertThat(entries.get(0).processName()).isEqualTo("com.test.app.jetpack");

    assertThat(entries.get(1).tag()).isEqualTo(DropboxTag.DATA_APP_CRASH);
    assertThat(entries.get(1).timestamp()).isEqualTo(LocalDateTime.of(2025, 10, 24, 17, 33, 24));
    assertThat(entries.get(1).processName()).isEqualTo("com.test.app.jetpack1");
  }

  @Test
  public void getDropboxEntries_dataAppAnr() throws Exception {
    var parser = new DropboxParser(DropboxTag.DATA_APP_ANR);
    List<String> lines =
        Files.readAllLines(Path.of(RunfilesUtil.getRunfilesLocation(DATA_APP_ANR_FILE)));
    for (String line : lines) {
      var unused = parser.onLine(line);
    }

    ImmutableList<DropboxEntry> entries = parser.getDropboxEntries();
    assertThat(entries).hasSize(2);

    assertThat(entries.get(0).tag()).isEqualTo(DropboxTag.DATA_APP_ANR);
    assertThat(entries.get(0).timestamp()).isEqualTo(LocalDateTime.of(2025, 10, 24, 14, 11, 11));
    assertThat(entries.get(0).processName()).isEqualTo("com.test.app.anr");

    assertThat(entries.get(1).tag()).isEqualTo(DropboxTag.DATA_APP_ANR);
    assertThat(entries.get(1).timestamp()).isEqualTo(LocalDateTime.of(2023, 2, 13, 14, 51, 11));
    assertThat(entries.get(1).processName()).isEqualTo("com.test.app.anr2");
  }

  @Test
  public void getDropboxEntries_systemTombstone() throws Exception {
    var parser = new DropboxParser(DropboxTag.SYSTEM_TOMBSTONE);
    List<String> lines =
        Files.readAllLines(Path.of(RunfilesUtil.getRunfilesLocation(SYSTEM_TOMBSTONE_FILE)));
    for (String line : lines) {
      var unused = parser.onLine(line);
    }

    ImmutableList<DropboxEntry> entries = parser.getDropboxEntries();
    assertThat(entries).hasSize(2);

    assertThat(entries.get(0).tag()).isEqualTo(DropboxTag.SYSTEM_TOMBSTONE);
    assertThat(entries.get(0).timestamp()).isEqualTo(LocalDateTime.of(2025, 10, 24, 14, 11, 35));
    assertThat(entries.get(0).processName()).isEqualTo("com.test.app.nativecrasher");

    assertThat(entries.get(1).tag()).isEqualTo(DropboxTag.SYSTEM_TOMBSTONE);
    assertThat(entries.get(1).timestamp()).isEqualTo(LocalDateTime.of(2025, 10, 24, 15, 9, 8));
    assertThat(entries.get(1).processName()).isEqualTo("com.test.app.nativecrasher2");
  }

  @Test
  public void getDropboxEntries_systemTombstoneWithPpid() throws Exception {
    var parser = new DropboxParser(DropboxTag.SYSTEM_TOMBSTONE);
    List<String> lines =
        Files.readAllLines(Path.of(RunfilesUtil.getRunfilesLocation(SYSTEM_TOMBSTONE_37_FILE)));
    for (String line : lines) {
      var unused = parser.onLine(line);
    }

    ImmutableList<DropboxEntry> entries = parser.getDropboxEntries();
    assertThat(entries).hasSize(1);

    assertThat(entries.get(0).tag()).isEqualTo(DropboxTag.SYSTEM_TOMBSTONE);
    assertThat(entries.get(0).timestamp()).isEqualTo(LocalDateTime.of(2026, 10, 8, 4, 11, 17));
    assertThat(entries.get(0).processName()).isEqualTo("com.test.app.nativecrasher");
  }

  @Test
  public void getDropboxEntries_otherTags_hasNoEntry() {
    var parser = new DropboxParser(DropboxTag.DATA_APP_CRASH);
    var lines =
        ImmutableList.of(
            "Drop box contents: 140 entries",
            "Max entries: 1000",
            "========================================",
            "2025-10-24 16:33:24 random_tag (text, 1836 bytes)",
            "Process: com.test.app.jetpack",
            "PID: 9667",
            "UID: 10172",
            "fake info");

    for (String line : lines) {
      var unused = parser.onLine(line);
    }

    assertThat(parser.getDropboxEntries()).isEmpty();
  }

  @Test
  public void getDropboxEntries_dataAppNativeRecoverableCrash() {
    ImmutableList<DropboxEntry> entries =
        parse(
            DropboxTag.DATA_APP_NATIVE_RECOVERABLE_CRASH,
            ImmutableList.of(
                "Searching for: data_app_native_recoverable_crash",
                "========================================",
                "2026-12-01 09:30:15 data_app_native_recoverable_crash (text, 2048 bytes)",
                "Process: com.test.app.recoverable:remote",
                "PID: 1234",
                "Foreground: Yes",
                "",
                "*** *** *** *** *** *** *** *** *** *** *** *** *** *** *** ***"));

    assertThat(entries)
        .containsExactly(
            new DropboxEntry(
                LocalDateTime.of(2026, 12, 1, 9, 30, 15),
                "com.test.app.recoverable:remote",
                DropboxTag.DATA_APP_NATIVE_RECOVERABLE_CRASH,
                ImmutableList.of(
                    "2026-12-01 09:30:15 data_app_native_recoverable_crash (text, 2048 bytes)",
                    "Process: com.test.app.recoverable:remote",
                    "PID: 1234",
                    "Foreground: Yes",
                    "",
                    "*** *** *** *** *** *** *** *** *** *** *** *** *** *** *** ***")));
  }

  @Test
  public void getDropboxEntries_systemAppNativeRecoverableCrash() {
    ImmutableList<DropboxEntry> entries =
        parse(
            DropboxTag.SYSTEM_APP_NATIVE_RECOVERABLE_CRASH,
            ImmutableList.of(
                "========================================",
                "2026-12-01 10:00:00 system_app_native_recoverable_crash (text, 1024 bytes)",
                "Process: com.test.system.app",
                "PID: 5678"));

    assertThat(entries).hasSize(1);
    assertThat(entries.get(0).tag()).isEqualTo(DropboxTag.SYSTEM_APP_NATIVE_RECOVERABLE_CRASH);
    assertThat(entries.get(0).timestamp()).isEqualTo(LocalDateTime.of(2026, 12, 1, 10, 0, 0));
    assertThat(entries.get(0).processName()).isEqualTo("com.test.system.app");
  }

  @Test
  public void getDropboxEntries_systemTombstoneWithOneSpaceBeforeArrows() {
    ImmutableList<DropboxEntry> entries =
        parse(
            DropboxTag.SYSTEM_TOMBSTONE,
            ImmutableList.of(
                "========================================",
                "2026-12-01 11:00:00 SYSTEM_TOMBSTONE (compressed text, 4096 bytes)",
                "pid: 4321, tid: 4330, name: RenderThread >>> com.test.app.onespace <<<",
                "signal 11 (SIGSEGV), code 1 (SEGV_MAPERR), fault addr 0x0"));

    assertThat(entries).hasSize(1);
    assertThat(entries.get(0).processName()).isEqualTo("com.test.app.onespace");
  }

  @Test
  public void getDropboxEntries_systemTombstoneWithOnlyCmdline_usesCmdline() {
    ImmutableList<DropboxEntry> entries =
        parse(
            DropboxTag.SYSTEM_TOMBSTONE,
            ImmutableList.of(
                "========================================",
                "2026-12-01 12:00:00 SYSTEM_TOMBSTONE (compressed text, 4096 bytes)",
                "Kernel: Linux version 6.1.0",
                "",
                "Cmdline: com.test.app.cmdline:service",
                "signal 6 (SIGABRT), code -1 (SI_QUEUE), fault addr --------"));

    assertThat(entries).hasSize(1);
    assertThat(entries.get(0).processName()).isEqualTo("com.test.app.cmdline:service");
  }

  @Test
  public void getDropboxEntries_systemTombstoneWithPidAndCmdline_prefersPidLine() {
    ImmutableList<DropboxEntry> entries =
        parse(
            DropboxTag.SYSTEM_TOMBSTONE,
            ImmutableList.of(
                "========================================",
                "2026-12-01 13:00:00 SYSTEM_TOMBSTONE (compressed text, 4096 bytes)",
                "Cmdline: com.test.app.cmdline",
                "pid: 4321, ppid: 700, tid: 4321, name: test.app.pid  >>> com.test.app.pid <<<"));

    assertThat(entries).hasSize(1);
    assertThat(entries.get(0).processName()).isEqualTo("com.test.app.pid");
  }

  @Test
  public void getDropboxEntries_systemTombstoneCmdline_doesNotLeakIntoNextEntry() {
    ImmutableList<DropboxEntry> entries =
        parse(
            DropboxTag.SYSTEM_TOMBSTONE,
            ImmutableList.of(
                "========================================",
                "2026-12-01 14:00:00 SYSTEM_TOMBSTONE (compressed text, 4096 bytes)",
                "Cmdline: com.test.app.first",
                "========================================",
                "2026-12-01 14:05:00 SYSTEM_TOMBSTONE (compressed text, 4096 bytes)",
                "signal 11 (SIGSEGV), code 1 (SEGV_MAPERR), fault addr 0x0"));

    assertThat(entries).hasSize(1);
    assertThat(entries.get(0).processName()).isEqualTo("com.test.app.first");
  }

  @Test
  public void getDropboxEntries_laterProcessLineInBody_keepsFirstProcessLine() {
    ImmutableList<DropboxEntry> entries =
        parse(
            DropboxTag.DATA_APP_CRASH,
            ImmutableList.of(
                "========================================",
                "2026-12-01 15:00:00 data_app_crash (text, 2048 bytes)",
                "Process: com.test.app.first",
                "PID: 1234",
                "",
                "--------- beginning of crash",
                "Process: com.test.app.later"));

    assertThat(entries).hasSize(1);
    assertThat(entries.get(0).processName()).isEqualTo("com.test.app.first");
  }

  @Test
  public void getDropboxEntries_systemTombstoneWithLaterPidLine_keepsFirstPidLine() {
    ImmutableList<DropboxEntry> entries =
        parse(
            DropboxTag.SYSTEM_TOMBSTONE,
            ImmutableList.of(
                "========================================",
                "2026-12-01 16:00:00 SYSTEM_TOMBSTONE (compressed text, 4096 bytes)",
                "pid: 4321, tid: 4321, name: test.app.first  >>> com.test.app.first <<<",
                "--- --- --- --- --- --- --- --- --- --- --- --- --- --- --- ---",
                "pid: 9999, tid: 9999, name: test.app.later  >>> com.test.app.later <<<"));

    assertThat(entries).hasSize(1);
    assertThat(entries.get(0).processName()).isEqualTo("com.test.app.first");
  }

  @Test
  public void getDropboxEntries_systemTombstoneWithSpacedThreadName_parsesProcessName() {
    ImmutableList<DropboxEntry> entries =
        parse(
            DropboxTag.SYSTEM_TOMBSTONE,
            ImmutableList.of(
                "========================================",
                "2026-12-01 16:30:00 SYSTEM_TOMBSTONE (compressed text, 4096 bytes)",
                "pid: 4321, tid: 4330, name: AsyncTask #1  >>> com.test.app.spacedthread <<<"));

    assertThat(entries).hasSize(1);
    assertThat(entries.get(0).processName()).isEqualTo("com.test.app.spacedthread");
  }

  @Test
  public void getDropboxEntries_systemTombstoneWithMalformedPidLines_ignoresThemInLinearTime() {
    ImmutableList<DropboxEntry> entries =
        parse(
            DropboxTag.SYSTEM_TOMBSTONE,
            ImmutableList.of(
                "========================================",
                "2026-12-01 17:00:00 SYSTEM_TOMBSTONE (compressed text, 4096 bytes)",
                "pid: 1, tid: 1, name: " + " ".repeat(50_000),
                "pid: 1, tid: 1, name: " + " ".repeat(50_000) + " <<<",
                "pid: 1, tid: 1, name: " + " >>> ".repeat(10_000),
                "pid: 1, tid: 1, name:  >>> com.test.app.emptythread <<<",
                "pid: 1, tid: 1, name: RenderThread  >>>  <<<",
                "pid: 1, tid: 1, name: RenderThread  >>>   <<<",
                "pid: 1, tid: 1, name: foo >>> bar  >>>  <<<"));

    assertThat(entries).isEmpty();
  }

  @Test
  public void getDropboxEntries_systemTombstoneWithBlankPidArrows_keepsCmdline() {
    ImmutableList<DropboxEntry> entries =
        parse(
            DropboxTag.SYSTEM_TOMBSTONE,
            ImmutableList.of(
                "========================================",
                "2026-12-01 17:15:00 SYSTEM_TOMBSTONE (compressed text, 4096 bytes)",
                "Cmdline: com.test.app.cmdline",
                "pid: 1, tid: 1, name: RenderThread  >>>   <<<"));

    assertThat(entries).hasSize(1);
    assertThat(entries.get(0).processName()).isEqualTo("com.test.app.cmdline");
  }

  @Test
  public void getDropboxEntries_systemTombstoneWithLaterCmdline_keepsFirstCmdline() {
    ImmutableList<DropboxEntry> entries =
        parse(
            DropboxTag.SYSTEM_TOMBSTONE,
            ImmutableList.of(
                "========================================",
                "2026-12-01 17:20:00 SYSTEM_TOMBSTONE (compressed text, 4096 bytes)",
                "Cmdline: com.test.app.first",
                "--- --- --- --- --- --- --- --- --- --- --- --- --- --- --- ---",
                "Cmdline: com.test.app.later"));

    assertThat(entries).hasSize(1);
    assertThat(entries.get(0).processName()).isEqualTo("com.test.app.first");
  }

  @Test
  public void getDropboxEntries_systemTombstoneWithCmdlineArgsAndWhitespace_keepsFirstToken() {
    ImmutableList<DropboxEntry> entries =
        parse(
            DropboxTag.SYSTEM_TOMBSTONE,
            ImmutableList.of(
                "========================================",
                "2026-12-01 17:30:00 SYSTEM_TOMBSTONE (compressed text, 4096 bytes)",
                "Cmdline:   ",
                "Cmdline:" + " ".repeat(50_000),
                "Cmdline:  com.test.app.cmdline --arg1 --arg2  ",
                "========================================",
                "2026-12-01 17:35:00 SYSTEM_TOMBSTONE (compressed text, 4096 bytes)",
                "Cmdline: a" + " ".repeat(50_000) + "b   "));

    assertThat(entries).hasSize(2);
    assertThat(entries.get(0).processName()).isEqualTo("com.test.app.cmdline");
    assertThat(entries.get(1).processName()).isEqualTo("a");
  }

  private static ImmutableList<DropboxEntry> parse(DropboxTag tag, List<String> lines) {
    var parser = new DropboxParser(tag);
    for (String line : lines) {
      var unused = parser.onLine(line);
    }
    return parser.getDropboxEntries();
  }
}
