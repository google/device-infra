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

import static com.google.devtools.mobileharness.platform.android.dropbox.DropboxTag.SYSTEM_TOMBSTONE;

import com.google.common.collect.ImmutableList;
import com.google.common.flogger.FluentLogger;
import com.google.devtools.mobileharness.shared.util.command.LineCallback;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;

/** Parser for dumpsys dropbox output which should used on a single command. */
class DropboxParser implements LineCallback {
  private static final FluentLogger logger = FluentLogger.forEnclosingClass();
  private static final DateTimeFormatter DATE_TIME_FORMATTER =
      DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

  // Source:
  // https://cs.android.com/android/platform/superproject/+/master:frameworks/base/services/core/java/com/android/server/DropBoxManagerService.java
  private static final Pattern DROPBOX_ENTRY_SEPARATOR = Pattern.compile("^={40}$");
  private static final Pattern DROPBOX_ENTRY_PROCESS_LINE = Pattern.compile("^Process: (.+)");
  private static final Pattern DROPBOX_ENTRY_TOMBSTONE_PID_PREFIX =
      Pattern.compile("^pid: \\d+, (?:ppid: \\d+, )?tid: \\d+, name: ");
  private static final String TOMBSTONE_PROCESS_START = " >>> ";
  private static final String TOMBSTONE_PROCESS_END = " <<<";
  private static final String TOMBSTONE_CMDLINE_PREFIX = "Cmdline:";

  private final List<DropboxEntry> entries = new ArrayList<>();

  // Variables below hold state to distinguish between different dropbox entries as dropbox can
  // contain multiple values.
  private boolean entryDetected = false;
  private boolean entrySeparatorDetected = false;
  private List<String> entryLines = new ArrayList<>();
  private Optional<String> entryProcessName = Optional.empty();
  // Process name from the "Cmdline:" line of a tombstone. Used only when the tombstone has no
  // matching "pid:" line.
  private Optional<String> entryCmdlineProcessName = Optional.empty();
  private Optional<LocalDateTime> entryTimestamp = Optional.empty();

  private final DropboxTag tag;
  private final Pattern firstEntryLinePattern;

  DropboxParser(DropboxTag tag) {
    this.tag = tag;
    this.firstEntryLinePattern = firstEntryLineRegex(tag);
  }

  private static Pattern firstEntryLineRegex(DropboxTag tag) {
    return Pattern.compile(String.format("^([\\d\\-]+ [\\d\\:]+) %s .*", tag));
  }

  private void addEntryAndResetState() {
    Optional<String> processName = entryProcessName.or(() -> entryCmdlineProcessName);
    if (entryTimestamp.isEmpty() || processName.isEmpty() || entryLines.isEmpty()) {
      logger.atWarning().log(
          "Parsing entry failed. Ignoring entry."
              + "\nTimestamp: %s\nprocessName: %s\nentrySize=%d",
          entryTimestamp.orElse(LocalDateTime.MIN),
          processName.orElse("Absent process name"),
          entryLines.size());
    } else {
      entries.add(
          new DropboxEntry(
              entryTimestamp.get(), processName.get(), tag, ImmutableList.copyOf(entryLines)));
    }
    entryDetected = false;
    entryTimestamp = Optional.empty();
    entryLines = new ArrayList<>();
    entryProcessName = Optional.empty();
    entryCmdlineProcessName = Optional.empty();
  }

  @Override
  public Response onLine(String line) {
    if (DROPBOX_ENTRY_SEPARATOR.matcher(line).matches()) {
      if (entrySeparatorDetected) { // New entry
        addEntryAndResetState();
        return Response.empty();
      }
      entrySeparatorDetected = true; // First entry
    }
    var firstEntryLineMatcher = firstEntryLinePattern.matcher(line);
    if (entrySeparatorDetected && firstEntryLineMatcher.matches()) {
      entryDetected = true;
      String timestamp = firstEntryLineMatcher.group(1);
      try {
        entryTimestamp = Optional.of(LocalDateTime.parse(timestamp, DATE_TIME_FORMATTER));
      } catch (DateTimeParseException ex) {
        logger.atWarning().withCause(ex).log(
            "Error parsing datetime from dropbox line: %s. Entry will be not be processed. Line:"
                + " %s",
            timestamp, line);
      }
      entryLines.add(line);
      return Response.empty();
    }
    if (entryDetected) {
      // Tombstone entries do not have an explicit "Process: <process name>" line. The process name
      // is in the first "pid:" line, or else in the first "Cmdline:" line.
      if (tag == SYSTEM_TOMBSTONE) {
        if (entryProcessName.isEmpty()) {
          entryProcessName = parseTombstoneProcess(line);
          if (entryProcessName.isEmpty() && entryCmdlineProcessName.isEmpty()) {
            entryCmdlineProcessName = parseTombstoneCmdline(line);
          }
        }
      } else if (entryProcessName.isEmpty()) {
        // All other tags, such as data_app_crash and data_app_native_recoverable_crash, have a
        // "Process: <process name>" line in their entry. Only the first match counts, so a later
        // line in the entry body cannot replace it.
        var matcher = DROPBOX_ENTRY_PROCESS_LINE.matcher(line);
        if (matcher.matches()) {
          entryProcessName = Optional.of(matcher.group(1));
        }
      }
      entryLines.add(line);
    }
    return Response.empty();
  }

  ImmutableList<DropboxEntry> getDropboxEntries() {
    // Last entry needs to be explicitly added.
    if (entryDetected) {
      addEntryAndResetState();
    }
    return ImmutableList.copyOf(entries);
  }

  private static Optional<String> parseTombstoneProcess(String line) {
    if (!line.endsWith(TOMBSTONE_PROCESS_END)) {
      return Optional.empty();
    }
    var prefixMatcher = DROPBOX_ENTRY_TOMBSTONE_PID_PREFIX.matcher(line);
    if (!prefixMatcher.lookingAt()) {
      return Optional.empty();
    }
    int processEnd = line.length() - TOMBSTONE_PROCESS_END.length();
    int maxArrowStart = processEnd - TOMBSTONE_PROCESS_START.length();
    int arrowStart = line.lastIndexOf(TOMBSTONE_PROCESS_START, maxArrowStart);
    if (arrowStart <= prefixMatcher.end()) {
      return Optional.empty();
    }
    String processName =
        line.substring(arrowStart + TOMBSTONE_PROCESS_START.length(), processEnd).strip();
    return processName.isEmpty() ? Optional.empty() : Optional.of(processName);
  }

  private static Optional<String> parseTombstoneCmdline(String line) {
    if (!line.startsWith(TOMBSTONE_CMDLINE_PREFIX)) {
      return Optional.empty();
    }
    String cmdline = line.substring(TOMBSTONE_CMDLINE_PREFIX.length()).stripLeading();
    if (cmdline.isEmpty()) {
      return Optional.empty();
    }
    int tokenEnd = 0;
    while (tokenEnd < cmdline.length() && !Character.isWhitespace(cmdline.charAt(tokenEnd))) {
      tokenEnd++;
    }
    return Optional.of(cmdline.substring(0, tokenEnd));
  }
}
