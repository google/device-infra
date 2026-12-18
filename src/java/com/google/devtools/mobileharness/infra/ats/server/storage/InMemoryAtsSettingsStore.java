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

import static com.google.common.base.Preconditions.checkArgument;
import static com.google.common.base.Preconditions.checkNotNull;
import static com.google.common.base.Strings.emptyToNull;
import static com.google.common.base.Strings.isNullOrEmpty;
import static com.google.common.collect.ImmutableList.toImmutableList;

import com.google.common.annotations.VisibleForTesting;
import com.google.common.collect.ImmutableList;
import com.google.devtools.mobileharness.infra.ats.server.proto.DeviceAction;
import com.google.devtools.mobileharness.infra.ats.server.proto.FileCleanerSettings;
import com.google.devtools.mobileharness.infra.ats.server.proto.NodeConfig;
import com.google.devtools.mobileharness.infra.ats.server.proto.TestDefinition;
import com.google.errorprone.annotations.CanIgnoreReturnValue;
import com.google.protobuf.ByteString;
import com.google.protobuf.ExtensionRegistry;
import com.google.protobuf.InvalidProtocolBufferException;
import com.google.protobuf.MessageLite;
import com.google.protobuf.Parser;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import javax.annotation.Nullable;
import javax.inject.Inject;
import javax.inject.Singleton;

/** Thread-safe in-memory {@link AtsSettingsStore} for unit tests and local dev runs. */
@Singleton
public final class InMemoryAtsSettingsStore implements AtsSettingsStore {

  private record EntityKey(String kind, String id) {}

  private record Entry(@Nullable String configSet, ByteString payload) {}

  private final Object lock = new Object();
  private final Map<EntityKey, Entry> entities = new LinkedHashMap<>();

  @Inject
  @VisibleForTesting
  public InMemoryAtsSettingsStore() {}

  private static void validateEntityKeys(String id, @Nullable String configSet) {
    checkNotNull(id, "Entity ID must not be null");
    checkArgument(!id.isEmpty(), "Entity ID must not be empty");
    checkArgument(id.equals(id.trim()), "Entity ID must not have leading or trailing whitespace");
    checkArgument(
        id.length() <= MAX_ENTITY_ID_LENGTH,
        "Entity ID length %s exceeds max %s",
        id.length(),
        MAX_ENTITY_ID_LENGTH);
    if (!isNullOrEmpty(configSet)) {
      checkArgument(
          configSet.equals(configSet.trim()),
          "configSetUrl must not have leading or trailing whitespace");
      checkArgument(
          configSet.length() <= MAX_CONFIG_SET_URL_LENGTH,
          "configSetUrl length %s exceeds max %s",
          configSet.length(),
          MAX_CONFIG_SET_URL_LENGTH);
    }
  }

  private void put(String kind, String id, @Nullable String configSet, MessageLite message) {
    checkNotNull(message);
    validateEntityKeys(id, configSet);
    String normalizedConfigSet = emptyToNull(configSet);
    synchronized (lock) {
      entities.put(new EntityKey(kind, id), new Entry(normalizedConfigSet, message.toByteString()));
    }
  }

  private <T extends MessageLite> Optional<T> get(String kind, String id, Parser<T> parser) {
    ByteString payload;
    synchronized (lock) {
      Entry entry = entities.get(new EntityKey(kind, id));
      if (entry == null) {
        return Optional.empty();
      }
      payload = entry.payload();
    }
    return Optional.of(parseUnchecked(parser, payload));
  }

  private <T extends MessageLite> ImmutableList<T> list(String kind, Parser<T> parser) {
    ImmutableList<ByteString> payloads;
    synchronized (lock) {
      payloads =
          entities.entrySet().stream()
              .filter(entry -> entry.getKey().kind().equals(kind))
              .sorted(Comparator.comparing(entry -> entry.getKey().id()))
              .map(entry -> entry.getValue().payload())
              .collect(toImmutableList());
    }
    return payloads.stream()
        .map(payload -> parseUnchecked(parser, payload))
        .collect(toImmutableList());
  }

  @CanIgnoreReturnValue
  private boolean delete(String kind, String id) {
    synchronized (lock) {
      return entities.remove(new EntityKey(kind, id)) != null;
    }
  }

  private static <T extends MessageLite> T parseUnchecked(Parser<T> parser, ByteString payload) {
    try {
      return parser.parseFrom(payload, ExtensionRegistry.getEmptyRegistry());
    } catch (InvalidProtocolBufferException e) {
      throw new IllegalStateException("Corrupted in-memory protobuf payload", e);
    }
  }

  @Override
  public Optional<String> getEntityConfigSet(String kind, String id) {
    synchronized (lock) {
      Entry entry = entities.get(new EntityKey(kind, id));
      if (entry == null || isNullOrEmpty(entry.configSet())) {
        return Optional.empty();
      }
      return Optional.of(entry.configSet());
    }
  }

  @Override
  public Optional<NodeConfig> getNodeConfig() {
    return get(KIND_NODE_CONFIG, SINGLETON_ID, NodeConfig.parser());
  }

  @Override
  public void putNodeConfig(NodeConfig config) {
    put(KIND_NODE_CONFIG, SINGLETON_ID, /* configSet= */ null, config);
  }

  @Override
  public Optional<FileCleanerSettings> getFileCleanerSettings() {
    return get(KIND_FILE_CLEANER_SETTINGS, SINGLETON_ID, FileCleanerSettings.parser());
  }

  @Override
  public void putFileCleanerSettings(FileCleanerSettings settings) {
    put(KIND_FILE_CLEANER_SETTINGS, SINGLETON_ID, /* configSet= */ null, settings);
  }

  @Override
  public void deleteFileCleanerSettings() {
    delete(KIND_FILE_CLEANER_SETTINGS, SINGLETON_ID);
  }

  @Override
  public ImmutableList<TestDefinition> listTests() {
    return list(KIND_TEST, TestDefinition.parser());
  }

  @Override
  public Optional<TestDefinition> getTest(String id) {
    return get(KIND_TEST, id, TestDefinition.parser());
  }

  @Override
  public void putTest(TestDefinition test, @Nullable String configSetUrl) {
    put(KIND_TEST, checkNotNull(test).getId(), configSetUrl, test);
  }

  @Override
  public boolean deleteTest(String id) {
    return delete(KIND_TEST, id);
  }

  @Override
  public ImmutableList<DeviceAction> listDeviceActions() {
    return list(KIND_DEVICE_ACTION, DeviceAction.parser());
  }

  @Override
  public Optional<DeviceAction> getDeviceAction(String id) {
    return get(KIND_DEVICE_ACTION, id, DeviceAction.parser());
  }

  @Override
  public void putDeviceAction(DeviceAction action, @Nullable String configSetUrl) {
    put(KIND_DEVICE_ACTION, checkNotNull(action).getId(), configSetUrl, action);
  }

  @Override
  public boolean deleteDeviceAction(String id) {
    return delete(KIND_DEVICE_ACTION, id);
  }
}
