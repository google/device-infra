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

package com.google.devtools.mobileharness.fe.v6.service.search.query;

import com.google.common.base.Ascii;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableSet;
import com.google.devtools.mobileharness.fe.v6.service.proto.search.Cell;
import com.google.devtools.mobileharness.fe.v6.service.proto.search.Column;
import com.google.devtools.mobileharness.fe.v6.service.proto.search.FleetUtilization;
import com.google.devtools.mobileharness.fe.v6.service.proto.search.SearchEntity;
import com.google.devtools.mobileharness.fe.v6.service.search.index.FleetIndex;
import com.google.devtools.mobileharness.fe.v6.service.search.index.FleetIndexBuilder;
import com.google.devtools.mobileharness.fe.v6.service.search.index.FleetSnapshot;
import com.google.devtools.mobileharness.fe.v6.service.search.index.HostRecord;
import com.google.devtools.mobileharness.fe.v6.service.search.index.Postings;
import com.google.devtools.mobileharness.fe.v6.service.search.schema.AtsHostKeyRegistry;
import com.google.devtools.mobileharness.fe.v6.service.search.schema.HostKeyDescriptor;
import com.google.devtools.mobileharness.fe.v6.service.search.schema.HostKeyRegistry;
import com.google.devtools.mobileharness.fe.v6.service.search.schema.HostKeys;
import java.util.List;
import java.util.Optional;
import javax.annotation.Nullable;

/**
 * The host projection of a {@link FleetSnapshot} for the query classes.
 *
 * <p>Records are the snapshot's hosts, identified by host name. The value projection delegates to
 * {@link com.google.devtools.mobileharness.fe.v6.service.search.index.HostRecord#normalizedValues}
 * (lowercased sets), {@link
 * com.google.devtools.mobileharness.fe.v6.service.search.index.HostRecord#values} (sort keys), and
 * {@link HostCellMapper} (headers, typed cells), so it mirrors exactly what the host index builder
 * recorded. Utilization is a device concept, so a host group carries no utilization breakdown and
 * {@link #utilization} returns empty.
 */
public final class HostCorpus implements SearchCorpus {

  private static final ImmutableSet<String> HOST_IDENTIFIER_KEYS =
      ImmutableSet.of(HostKeys.HOST_NAME.id());

  private final FleetSnapshot snapshot;
  private final Postings postings;
  @Nullable private final ScenarioCuration curation;
  private final HostKeyRegistry registry;
  private final KeyVocabulary vocabulary;
  private final HostCellMapper cellMapper = new HostCellMapper();

  /**
   * The production constructor, used by {@link SearchCorpusFactory}, which owns the fleet-scoped
   * collaborators and passes them to every corpus of that fleet.
   */
  HostCorpus(
      FleetSnapshot snapshot,
      Postings postings,
      @Nullable ScenarioCuration curation,
      HostKeyRegistry registry,
      KeyAliasTable aliases) {
    this.snapshot = snapshot;
    this.postings = postings;
    this.curation = curation;
    this.registry = registry;
    this.vocabulary = new HostKeyVocabulary(registry, aliases, snapshot.hostIndex(), curation);
  }

  /** Builds the fleet-scoped collaborators itself; for tests and one-off corpora. */
  public HostCorpus(
      FleetSnapshot snapshot, Postings postings, @Nullable ScenarioCuration curation) {
    this(snapshot, postings, curation, registryFor(curation));
  }

  private HostCorpus(
      FleetSnapshot snapshot,
      Postings postings,
      @Nullable ScenarioCuration curation,
      HostKeyRegistry registry) {
    this(snapshot, postings, curation, registry, KeyAliasTable.of(registry.builtInKeys()));
  }

  /** The curation's registry, or the standalone ATS registry before a curation is installed. */
  static HostKeyRegistry registryFor(@Nullable ScenarioCuration curation) {
    return curation != null ? curation.hostKeyRegistry() : new AtsHostKeyRegistry();
  }

  @Override
  public FleetIndex index() {
    return snapshot.hostIndex();
  }

  @Override
  public Postings postings() {
    return postings;
  }

  @Override
  public int recordCount() {
    return snapshot.hostCount();
  }

  @Override
  public String recordId(int index) {
    HostRecord host = snapshot.hosts().get(index);
    String baseId = host.hostName();
    if (baseId.isEmpty()) {
      ImmutableList<String> ips = host.values(HostKeys.HOST_IP.id());
      baseId = ips.isEmpty() ? Integer.toString(index) : ips.get(0);
    }
    ImmutableList<String> controllers = host.values(FleetIndexBuilder.HOST_FIELD_ATS_CONTROLLER_ID);
    return controllers.isEmpty() ? baseId : controllers.get(0) + ":" + baseId;
  }

  @Override
  public SearchEntity entity() {
    return SearchEntity.SEARCH_ENTITY_HOST;
  }

  @Override
  public String identifierKey() {
    return HostKeys.HOST_NAME.id();
  }

  @Override
  public boolean isIdentifierKey(String keyId) {
    return HOST_IDENTIFIER_KEYS.contains(keyId);
  }

  @Override
  public boolean isColumnOnly(String keyId) {
    return registry.getKey(keyId).map(HostKeyDescriptor::isColumnOnly).orElse(false);
  }

  @Override
  public ImmutableSet<String> valuesForKey(int index, String keyId) {
    return snapshot.hosts().get(index).normalizedValues(keyId);
  }

  @Override
  public String firstSortKey(int index, String keyId) {
    ImmutableList<String> values = snapshot.hosts().get(index).values(keyId);
    return values.isEmpty() ? "" : Ascii.toLowerCase(values.get(0));
  }

  public HostKeyRegistry hostKeyRegistry() {
    return registry;
  }

  public Optional<HostKeyDescriptor> getKey(String keyId) {
    return registry.getKey(keyId);
  }

  @Override
  public Column column(String keyId) {
    HostKeyDescriptor desc =
        registry
            .getKey(keyId)
            .orElseThrow(() -> new IllegalArgumentException("Unknown host key: " + keyId));
    return Column.newBuilder()
        .setKey(keyId)
        .setDisplayName(HostKeyDisplays.standardDisplayName(desc))
        .setDescription(desc.display().description())
        .build();
  }

  @Override
  public Cell cell(int index, String keyId) {
    return cellMapper.cell(keyId, snapshot.hosts().get(index), snapshot);
  }

  /**
   * Hosts have no utilization concept, so a host group carries no utilization breakdown. Returning
   * empty makes the group searcher omit the field, matching the proto contract that utilization is
   * present only for device search.
   */
  @Override
  public Optional<FleetUtilization> utilization(List<Integer> memberIndices) {
    return Optional.empty();
  }

  @Override
  @Nullable
  public ScenarioCuration curation() {
    return curation;
  }

  @Override
  public KeyVocabulary vocabulary() {
    return vocabulary;
  }
}
