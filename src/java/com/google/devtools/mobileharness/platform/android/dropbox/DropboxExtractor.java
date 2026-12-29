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

import static com.google.common.collect.ImmutableList.toImmutableList;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableSet;
import com.google.devtools.deviceinfra.platform.android.lightning.internal.sdk.adb.Adb;
import com.google.devtools.mobileharness.api.model.error.MobileHarnessException;
import com.google.devtools.mobileharness.shared.util.file.local.LocalFileUtil;
import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.Locale;
import javax.inject.Inject;

/** Class to extract dropbox entries from the device. */
public class DropboxExtractor {
  public static final int DEFAULT_MAX_ENTRIES = 10;
  private static final Duration DUMPSYS_COMMAND_TIMEOUT = Duration.ofSeconds(30);

  private final Adb adb;
  private final LocalFileUtil fileUtil;

  @Inject
  DropboxExtractor(Adb adb, LocalFileUtil fileUtil) {
    this.adb = adb;
    this.fileUtil = fileUtil;
  }

  /**
   * Extract up to {@code maxEntries} dropbox entries generated on the device.
   *
   * @param deviceId UDID of the device
   * @param packagestoMonitor list of packages which generated dropbox entries
   * @param tags list of dropbox tags to scan for
   * @param minimumTimestamp look for entries generated at or after this time, in the device's local
   *     time zone; truncated down to whole seconds to match dropbox header precision
   * @param outputDir directory on the host to write the dropbox entries
   * @param maxEntries maximum number of matching dropbox entries to write
   */
  public void extract(
      String deviceId,
      ImmutableSet<String> packagestoMonitor,
      ImmutableSet<DropboxTag> tags,
      LocalDateTime minimumTimestamp,
      Path outputDir,
      int maxEntries)
      throws InterruptedException, MobileHarnessException {
    if (maxEntries <= 0 || packagestoMonitor.isEmpty()) {
      return;
    }
    var filteredEntries =
        extractEntries(deviceId, tags, minimumTimestamp).stream()
            .filter(entry -> packagestoMonitor.contains(entry.processName()))
            .limit(maxEntries)
            .collect(toImmutableList());

    for (var i = 0; i < filteredEntries.size(); i++) {
      var entry = filteredEntries.get(i);
      var fileName =
          String.format(
              Locale.ENGLISH,
              "%s_%d_%s.txt",
              entry.tag(),
              i,
              entry.processName().replace('.', '_'));
      var fullPath = outputDir.resolve(fileName);
      fileUtil.writeToFile(fullPath.toString(), String.join(System.lineSeparator(), entry.data()));
    }
  }

  /**
   * Returns the dropbox entries generated on the device at or after {@code minimumTimestamp}.
   *
   * <p>Unlike {@link #extract}, this method keeps entries from all processes and writes no files.
   * It runs one {@code dumpsys dropbox --print <tag>} command for each tag. The entries are grouped
   * by tag in the iteration order of {@code tags}, and keep the dumpsys order within each tag.
   *
   * @param deviceId UDID of the device
   * @param tags list of dropbox tags to scan for
   * @param minimumTimestamp look for entries generated at or after this time, in the device's local
   *     time zone; truncated down to whole seconds to match dropbox header precision
   */
  public ImmutableList<DropboxEntry> extractEntries(
      String deviceId, ImmutableSet<DropboxTag> tags, LocalDateTime minimumTimestamp)
      throws InterruptedException, MobileHarnessException {
    // Dropbox entry headers only carry second-level precision (yyyy-MM-dd HH:mm:ss), so truncate
    // `minimumTimestamp` to whole seconds to avoid dropping crashes from the starting second.
    LocalDateTime minimumTimestampSeconds = minimumTimestamp.truncatedTo(ChronoUnit.SECONDS);
    var entries = ImmutableList.<DropboxEntry>builder();
    for (DropboxTag tag : tags) {
      for (DropboxEntry entry : extractForTag(deviceId, tag)) {
        if (!entry.timestamp().isBefore(minimumTimestampSeconds)) {
          entries.add(entry);
        }
      }
    }
    return entries.build();
  }

  private ImmutableList<DropboxEntry> extractForTag(String deviceId, DropboxTag tag)
      throws InterruptedException, MobileHarnessException {
    var dropboxParser = new DropboxParser(tag);
    String unused =
        adb.runShell(
            deviceId, "dumpsys dropbox --print " + tag, DUMPSYS_COMMAND_TIMEOUT, dropboxParser);
    return dropboxParser.getDropboxEntries();
  }
}
