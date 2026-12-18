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

import com.google.common.collect.ImmutableList;
import com.google.devtools.mobileharness.infra.ats.server.proto.DeviceAction;
import com.google.devtools.mobileharness.infra.ats.server.proto.FileCleanerSettings;
import com.google.devtools.mobileharness.infra.ats.server.proto.NodeConfig;
import com.google.devtools.mobileharness.infra.ats.server.proto.TestDefinition;
import java.util.Optional;
import javax.annotation.Nullable;

/** Persistence abstraction for ATS backend settings entities. */
public interface AtsSettingsStore {

  String KIND_NODE_CONFIG = "NODE_CONFIG";
  String KIND_FILE_CLEANER_SETTINGS = "FILE_CLEANER_SETTINGS";
  String KIND_TEST = "TEST";
  String KIND_DEVICE_ACTION = "DEVICE_ACTION";

  String SINGLETON_ID = "default";

  /** Maximum character length of an entity ID matching {@code ats_config_entity.id}. */
  int MAX_ENTITY_ID_LENGTH = 640;

  /**
   * Maximum character length of an owning config set URL matching {@code
   * ats_config_entity.config_set}.
   */
  int MAX_CONFIG_SET_URL_LENGTH = 512;

  /** Returns the owning config set URL for {@code (kind, id)}, if any. */
  Optional<String> getEntityConfigSet(String kind, String id);

  /** Returns persisted {@link NodeConfig}, or empty if none has been stored. */
  Optional<NodeConfig> getNodeConfig();

  /** Stores or replaces the singleton {@link NodeConfig} document. */
  void putNodeConfig(NodeConfig config);

  /** Returns persisted {@link FileCleanerSettings}, or empty if none have been stored. */
  Optional<FileCleanerSettings> getFileCleanerSettings();

  /** Stores or replaces the singleton {@link FileCleanerSettings} document. */
  void putFileCleanerSettings(FileCleanerSettings settings);

  /** Deletes the persisted singleton {@link FileCleanerSettings} document if present. */
  void deleteFileCleanerSettings();

  /** Lists all persisted {@link TestDefinition} entities ordered by ID. */
  ImmutableList<TestDefinition> listTests();

  /** Returns the persisted {@link TestDefinition} with {@code id}, or empty if absent. */
  Optional<TestDefinition> getTest(String id);

  /** Stores or replaces {@code test} with optional owning {@code configSetUrl}. */
  void putTest(TestDefinition test, @Nullable String configSetUrl);

  /** Deletes the {@link TestDefinition} with {@code id}, returning {@code true} if it existed. */
  boolean deleteTest(String id);

  /** Lists all persisted {@link DeviceAction} entities ordered by ID. */
  ImmutableList<DeviceAction> listDeviceActions();

  /** Returns the persisted {@link DeviceAction} with {@code id}, or empty if absent. */
  Optional<DeviceAction> getDeviceAction(String id);

  /** Stores or replaces {@code action} with optional owning {@code configSetUrl}. */
  void putDeviceAction(DeviceAction action, @Nullable String configSetUrl);

  /** Deletes the {@link DeviceAction} with {@code id}, returning {@code true} if it existed. */
  boolean deleteDeviceAction(String id);
}
