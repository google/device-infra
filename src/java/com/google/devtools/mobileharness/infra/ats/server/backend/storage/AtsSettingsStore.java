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

package com.google.devtools.mobileharness.infra.ats.server.backend.storage;

import com.google.devtools.mobileharness.infra.ats.server.backend.proto.FileCleanerSettings;
import java.util.Optional;

/** Persistence abstraction for ATS backend settings entities. */
public interface AtsSettingsStore {

  String KIND_FILE_CLEANER_SETTINGS = "FILE_CLEANER_SETTINGS";
  String SINGLETON_ID = "default";

  /** Returns persisted {@link FileCleanerSettings}, or empty if none have been stored. */
  Optional<FileCleanerSettings> getFileCleanerSettings();

  /** Stores or replaces the singleton {@link FileCleanerSettings} document. */
  void putFileCleanerSettings(FileCleanerSettings settings);

  /** Deletes the persisted singleton {@link FileCleanerSettings} document if present. */
  void deleteFileCleanerSettings();
}
