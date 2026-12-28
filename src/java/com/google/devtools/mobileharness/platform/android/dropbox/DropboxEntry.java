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

import com.google.common.collect.ImmutableList;
import java.time.LocalDateTime;

/**
 * One entry from the output of {@code dumpsys dropbox --print <tag>}.
 *
 * @param timestamp the time in the entry header line, in whole seconds
 * @param processName the name of the process that made the entry, such as {@code com.foo:remote}
 * @param tag the DropBox tag of the entry
 * @param data the lines of the entry, starting with its header line
 */
public record DropboxEntry(
    LocalDateTime timestamp, String processName, DropboxTag tag, ImmutableList<String> data) {}
