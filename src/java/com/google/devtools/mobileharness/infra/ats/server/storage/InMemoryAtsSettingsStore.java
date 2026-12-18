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

package com.google.devtools.mobileharness.infra.ats.server.storage;

import static com.google.common.base.Preconditions.checkNotNull;

import com.google.common.annotations.VisibleForTesting;
import com.google.devtools.mobileharness.infra.ats.server.proto.FileCleanerSettings;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import javax.inject.Inject;
import javax.inject.Singleton;

/** Thread-safe in-memory {@link AtsSettingsStore} for unit tests and local dev runs. */
@Singleton
public final class InMemoryAtsSettingsStore implements AtsSettingsStore {

  private final AtomicReference<FileCleanerSettings> fileCleanerSettings = new AtomicReference<>();

  @Inject
  @VisibleForTesting
  public InMemoryAtsSettingsStore() {}

  @Override
  public Optional<FileCleanerSettings> getFileCleanerSettings() {
    return Optional.ofNullable(fileCleanerSettings.get());
  }

  @Override
  public void putFileCleanerSettings(FileCleanerSettings settings) {
    fileCleanerSettings.set(checkNotNull(settings));
  }

  @Override
  public void deleteFileCleanerSettings() {
    fileCleanerSettings.set(null);
  }
}
