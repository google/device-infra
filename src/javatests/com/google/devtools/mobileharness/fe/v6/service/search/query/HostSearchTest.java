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

import static com.google.common.truth.Truth.assertThat;
import static java.util.stream.Collectors.joining;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.devtools.mobileharness.api.model.proto.Device.DeviceFeature;
import com.google.devtools.mobileharness.api.model.proto.Device.DeviceLocator;
import com.google.devtools.mobileharness.api.model.proto.Device.DeviceStatus;
import com.google.devtools.mobileharness.api.model.proto.Lab.HostProperties;
import com.google.devtools.mobileharness.api.model.proto.Lab.HostProperty;
import com.google.devtools.mobileharness.api.model.proto.Lab.LabLocator;
import com.google.devtools.mobileharness.api.model.proto.Lab.LabServerFeature;
import com.google.devtools.mobileharness.api.model.proto.Lab.LabStatus;
import com.google.devtools.mobileharness.api.query.proto.LabQueryProto.DeviceInfo;
import com.google.devtools.mobileharness.api.query.proto.LabQueryProto.DeviceList;
import com.google.devtools.mobileharness.api.query.proto.LabQueryProto.LabData;
import com.google.devtools.mobileharness.api.query.proto.LabQueryProto.LabInfo;
import com.google.devtools.mobileharness.api.query.proto.LabQueryProto.LabQueryResult;
import com.google.devtools.mobileharness.fe.v6.service.proto.search.Cell;
import com.google.devtools.mobileharness.fe.v6.service.proto.search.Column;
import com.google.devtools.mobileharness.fe.v6.service.proto.search.CoverageInfo.DisplayCase;
import com.google.devtools.mobileharness.fe.v6.service.proto.search.Filter;
import com.google.devtools.mobileharness.fe.v6.service.proto.search.FilterValue;
import com.google.devtools.mobileharness.fe.v6.service.proto.search.FleetColumnCatalogEntry;
import com.google.devtools.mobileharness.fe.v6.service.proto.search.FleetColumnCatalogRequest;
import com.google.devtools.mobileharness.fe.v6.service.proto.search.FleetColumnCatalogResponse;
import com.google.devtools.mobileharness.fe.v6.service.proto.search.FleetColumnCatalogSection;
import com.google.devtools.mobileharness.fe.v6.service.proto.search.FleetColumnSort;
import com.google.devtools.mobileharness.fe.v6.service.proto.search.FleetCountedValue;
import com.google.devtools.mobileharness.fe.v6.service.proto.search.FleetFlatResults;
import com.google.devtools.mobileharness.fe.v6.service.proto.search.FleetGroup;
import com.google.devtools.mobileharness.fe.v6.service.proto.search.FleetGroupSort;
import com.google.devtools.mobileharness.fe.v6.service.proto.search.FleetGroupedResults;
import com.google.devtools.mobileharness.fe.v6.service.proto.search.FleetPageRequest;
import com.google.devtools.mobileharness.fe.v6.service.proto.search.FleetValueListResponse;
import com.google.devtools.mobileharness.fe.v6.service.proto.search.Indicator;
import com.google.devtools.mobileharness.fe.v6.service.proto.search.Row;
import com.google.devtools.mobileharness.fe.v6.service.proto.search.SimpleMatch;
import com.google.devtools.mobileharness.fe.v6.service.proto.search.TextCell;
import com.google.devtools.mobileharness.fe.v6.service.proto.search.TextSegment;
import com.google.devtools.mobileharness.fe.v6.service.proto.search.UtilizationCell;
import com.google.devtools.mobileharness.fe.v6.service.search.index.CoreFleetRawData;
import com.google.devtools.mobileharness.fe.v6.service.search.index.DeviceUtilizationCounts;
import com.google.devtools.mobileharness.fe.v6.service.search.index.FleetIndexBuilder;
import com.google.devtools.mobileharness.fe.v6.service.search.index.FleetSnapshot;
import com.google.devtools.mobileharness.fe.v6.service.search.index.HostEnrichment;
import com.google.devtools.mobileharness.fe.v6.service.search.index.LazyPostings;
import com.google.devtools.mobileharness.fe.v6.service.search.schema.HostKeys;
import com.google.devtools.mobileharness.fe.v6.service.util.UniverseScope;
import com.google.inject.Guice;
import java.time.Instant;
import java.util.Optional;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.JUnit4;

/**
 * Host-entity search tests over a {@link HostCorpus}: flat search, group-by, value list, and column
 * catalog. The host index is built by the real {@link FleetIndexBuilder}. Device search behavior is
 * covered by its own tests and is not touched here.
 *
 * <p>Synthetic fleet, one host per lab:
 *
 * <ul>
 *   <li>lab-a: running, host_os debian, lab_type slaas (two ui lab types), two devices.
 *   <li>lab-b: missing, host_os debian, one device.
 *   <li>lab-c: running, no host_os property (defaults to Unknown), no devices.
 * </ul>
 */
@RunWith(JUnit4.class)
public final class HostSearchTest {

  private static final Instant BUILD_TIME = Instant.ofEpochSecond(1_700_000_000L);

  private static final ImmutableList<String> COLUMNS =
      ImmutableList.of(
          "host_field::host_name",
          "host_field::connectivity",
          "host_field::device_count",
          "host_field::lab_server_version",
          "host_property::host_os");

  private final FleetSnapshot snapshot =
      Guice.createInjector().getInstance(FleetIndexBuilder.class).build(fleet(), BUILD_TIME);
  private final HostCorpus corpus =
      new HostCorpus(snapshot, LazyPostings.forHosts(snapshot.hosts()), null);

  private final FleetFlatSearcher flatSearcher =
      Guice.createInjector().getInstance(FleetFlatSearcher.class);
  private final FleetGroupSearcher groupSearcher =
      Guice.createInjector().getInstance(FleetGroupSearcher.class);
  private final FleetValueLister valueLister =
      Guice.createInjector().getInstance(FleetValueLister.class);
  private final FleetColumnCataloger columnCataloger =
      Guice.createInjector().getInstance(FleetColumnCataloger.class);

  // --- Flat search ---

  @Test
  public void flat_returnsHostRowsSortedByHostNameAscending() {
    FleetFlatResults results =
        flatSearcher.searchFlat(
            corpus,
            ImmutableList.of(),
            COLUMNS,
            FleetColumnSort.getDefaultInstance(),
            FleetPageRequest.getDefaultInstance());

    assertThat(rowIds(results)).containsExactly("lab-a", "lab-b", "lab-c").inOrder();
    assertThat(results.getTotal()).isEqualTo(3);
    assertThat(columnKeys(results)).containsExactlyElementsIn(COLUMNS).inOrder();
    assertThat(results.getColumns(0).getDisplayName()).isEqualTo("Host Name");
    assertThat(results.getColumns(2).getDisplayName()).isEqualTo("Device Count");
  }

  @Test
  public void flat_typesHostCellsByKey() {
    FleetFlatResults results =
        flatSearcher.searchFlat(
            corpus,
            ImmutableList.of(simple("host_field::host_name", "lab-a")),
            COLUMNS,
            FleetColumnSort.getDefaultInstance(),
            FleetPageRequest.getDefaultInstance());

    Row row = results.getRows(0);

    // host_name is a link into a HostRef carrying the host name and ip.
    assertThat(row.getCells(0).hasLink()).isTrue();
    assertThat(row.getCells(0).getLink().getText()).isEqualTo("lab-a");
    assertThat(row.getCells(0).getLink().getTarget().getHost().getHostName()).isEqualTo("lab-a");
    assertThat(row.getCells(0).getLink().getTarget().getHost().getHostIp()).isEqualTo("1.1.1.1");
    assertThat(row.getCells(0).getLink().getTarget().getHost().getUniverse()).isEmpty();

    // connectivity is a StatusCell with a green (OK) indicator.
    assertThat(row.getCells(1).hasStatus()).isTrue();
    assertThat(row.getCells(1).getStatus().getText()).isEqualTo("Running");
    assertThat(row.getCells(1).getStatus().getIndicator()).isEqualTo(Indicator.INDICATOR_OK);

    // device_count is a TextCell.
    assertThat(row.getCells(2).hasText()).isTrue();
    assertThat(row.getCells(2).getText().getValue()).isEqualTo("2");

    // lab_server_version is a TextCell from the host version property.
    assertThat(row.getCells(3).hasText()).isTrue();
    assertThat(row.getCells(3).getText().getValue()).isEqualTo("1.0.0");

    // host_os is a TextCell from the host property.
    assertThat(row.getCells(4).hasText()).isTrue();
    assertThat(row.getCells(4).getText().getValue()).isEqualTo("debian");
  }

  @Test
  public void flat_deviceUtilizationColumn_rendersUtilizationCellsSortedByBusyPercentage() {
    HostCorpus enrichedCorpus = deviceUtilizationCorpus();
    ImmutableList<String> columns =
        ImmutableList.of("host_field::host_name", "host_field::device_utilization");

    FleetFlatResults descending =
        flatSearcher.searchFlat(
            enrichedCorpus,
            ImmutableList.of(),
            columns,
            FleetColumnSort.newBuilder()
                .setKey("host_field::device_utilization")
                .setAscending(false)
                .build(),
            FleetPageRequest.getDefaultInstance());
    FleetFlatResults ascending =
        flatSearcher.searchFlat(
            enrichedCorpus,
            ImmutableList.of(),
            columns,
            FleetColumnSort.newBuilder()
                .setKey("host_field::device_utilization")
                .setAscending(true)
                .build(),
            FleetPageRequest.getDefaultInstance());

    // Sorted by the busy percentage, with lab-c last either way.
    assertThat(rowIds(descending)).containsExactly("lab-b", "lab-a", "lab-c").inOrder();
    assertThat(rowIds(ascending)).containsExactly("lab-a", "lab-b", "lab-c").inOrder();
    assertThat(descending.getColumns(1).getDisplayName()).isEqualTo("Device Utilization");
    assertThat(descending.getRows(0).getCells(1).getUtilization())
        .isEqualTo(UtilizationCell.newBuilder().setBusy(1).build());
    assertThat(descending.getRows(1).getCells(1).getUtilization())
        .isEqualTo(UtilizationCell.newBuilder().setOthers(2).build());
    // A host without device counts still gets a utilization cell, one without devices.
    Cell labC = descending.getRows(2).getCells(1);
    assertThat(labC.getKindCase()).isEqualTo(Cell.KindCase.UTILIZATION);
    assertThat(labC.getUtilization()).isEqualTo(UtilizationCell.getDefaultInstance());
  }

  @Test
  public void flat_deviceBreakdownColumn_rendersBreakdownTextSortedByDevicesNotInService() {
    // The synthetic devices are initializing, so none of them is In Service: lab-a has two devices
    // that are not In Service, lab-b one, and lab-c no devices.
    ImmutableList<String> columns =
        ImmutableList.of("host_field::host_name", "host_field::device_breakdown");

    FleetFlatResults descending =
        flatSearcher.searchFlat(
            corpus,
            ImmutableList.of(),
            columns,
            FleetColumnSort.newBuilder()
                .setKey("host_field::device_breakdown")
                .setAscending(false)
                .build(),
            FleetPageRequest.getDefaultInstance());
    FleetFlatResults ascending =
        flatSearcher.searchFlat(
            corpus,
            ImmutableList.of(),
            columns,
            FleetColumnSort.newBuilder()
                .setKey("host_field::device_breakdown")
                .setAscending(true)
                .build(),
            FleetPageRequest.getDefaultInstance());

    assertThat(rowIds(descending)).containsExactly("lab-a", "lab-b", "lab-c").inOrder();
    assertThat(rowIds(ascending)).containsExactly("lab-c", "lab-b", "lab-a").inOrder();
    assertThat(descending.getColumns(1).getDisplayName()).isEqualTo("Device Breakdown");
    // Each cell counts the host's devices in each health category and emphasizes every count.
    assertThat(descending.getRows(0).getCells(1).getText())
        .isEqualTo(
            TextCell.newBuilder()
                .setValue("2 In Transition")
                .addSegments(TextSegment.newBuilder().setText("2").setEmphasized(true))
                .addSegments(TextSegment.newBuilder().setText(" In Transition"))
                .build());
    assertThat(descending.getRows(1).getCells(1).getText())
        .isEqualTo(
            TextCell.newBuilder()
                .setValue("1 In Transition")
                .addSegments(TextSegment.newBuilder().setText("1").setEmphasized(true))
                .addSegments(TextSegment.newBuilder().setText(" In Transition"))
                .build());
    assertThat(descending.getRows(2).getCells(1).getText())
        .isEqualTo(TextCell.newBuilder().setValue("No devices").build());
  }

  @Test
  public void flat_deviceBreakdownColumn_emphasizesEveryCountAcrossCategories() {
    LabQueryResult mixedFleet =
        LabQueryResult.newBuilder()
            .setLabView(
                LabQueryResult.LabView.newBuilder()
                    .setLabTotalCount(1)
                    .addLabData(
                        LabData.newBuilder()
                            .setLabInfo(
                                LabInfo.newBuilder()
                                    .setLabLocator(
                                        LabLocator.newBuilder()
                                            .setHostName("lab-mixed")
                                            .setIp("9.9.9.9"))
                                    .setLabStatus(LabStatus.LAB_RUNNING))
                            .setDeviceList(
                                DeviceList.newBuilder()
                                    .setDeviceTotalCount(4)
                                    .addDeviceInfo(
                                        DeviceInfo.newBuilder()
                                            .setDeviceLocator(
                                                DeviceLocator.newBuilder().setId("d-missing"))
                                            .setDeviceStatus(DeviceStatus.MISSING)
                                            .setDeviceFeature(
                                                DeviceFeature.newBuilder()
                                                    .addType("AndroidRealDevice")))
                                    .addDeviceInfo(
                                        DeviceInfo.newBuilder()
                                            .setDeviceLocator(
                                                DeviceLocator.newBuilder().setId("d-idle-1"))
                                            .setDeviceStatus(DeviceStatus.IDLE)
                                            .setDeviceFeature(
                                                DeviceFeature.newBuilder()
                                                    .addType("AndroidRealDevice")))
                                    .addDeviceInfo(
                                        DeviceInfo.newBuilder()
                                            .setDeviceLocator(
                                                DeviceLocator.newBuilder().setId("d-idle-2"))
                                            .setDeviceStatus(DeviceStatus.IDLE)
                                            .setDeviceFeature(
                                                DeviceFeature.newBuilder()
                                                    .addType("AndroidRealDevice")))
                                    .addDeviceInfo(
                                        DeviceInfo.newBuilder()
                                            .setDeviceLocator(
                                                DeviceLocator.newBuilder().setId("d-busy"))
                                            .setDeviceStatus(DeviceStatus.BUSY)
                                            .setDeviceFeature(
                                                DeviceFeature.newBuilder()
                                                    .addType("AndroidRealDevice"))))))
            .build();
    FleetSnapshot mixedSnapshot =
        Guice.createInjector().getInstance(FleetIndexBuilder.class).build(mixedFleet, BUILD_TIME);
    HostCorpus mixedCorpus =
        new HostCorpus(mixedSnapshot, LazyPostings.forHosts(mixedSnapshot.hosts()), null);

    FleetFlatResults results =
        flatSearcher.searchFlat(
            mixedCorpus,
            ImmutableList.of(),
            ImmutableList.of("host_field::host_name", "host_field::device_breakdown"),
            FleetColumnSort.getDefaultInstance(),
            FleetPageRequest.getDefaultInstance());

    TextCell cell = results.getRows(0).getCells(1).getText();
    assertThat(cell.getValue())
        .isEqualTo("1 Needs Manual Repair, 2 In Service (Idle), 1 In Service (Busy)");
    assertThat(cell.getSegmentsList())
        .containsExactly(
            TextSegment.newBuilder().setText("1").setEmphasized(true).build(),
            TextSegment.newBuilder().setText(" Needs Manual Repair, ").build(),
            TextSegment.newBuilder().setText("2").setEmphasized(true).build(),
            TextSegment.newBuilder().setText(" In Service (Idle), ").build(),
            TextSegment.newBuilder().setText("1").setEmphasized(true).build(),
            TextSegment.newBuilder().setText(" In Service (Busy)").build())
        .inOrder();
    assertThat(cell.getSegmentsList().stream().map(TextSegment::getText).collect(joining()))
        .isEqualTo(cell.getValue());
  }

  @Test
  public void vocabulary_neverResolvesTheColumnOnlyDeviceBreakdown() {
    // Device Breakdown is a column only, so neither a typed name nor its id makes it a filter or
    // group-by key, and long-tail minting refuses to turn its name into a synthetic host property.
    assertThat(corpus.vocabulary().resolve("Device Breakdown")).isEmpty();
    assertThat(corpus.vocabulary().describe(HostKeys.DEVICE_BREAKDOWN.id())).isEmpty();
    assertThat(corpus.vocabulary().discoverableKeys()).doesNotContain(HostKeys.DEVICE_BREAKDOWN);
    assertThat(corpus.vocabulary().mintLongTailKey("Device Breakdown")).isEmpty();
    assertThat(corpus.vocabulary().mintLongTailKey("device breakdown")).isEmpty();
    assertThat(corpus.vocabulary().mintLongTailKey("device_breakdown")).isEmpty();
    // A key a user can filter on still resolves, and ordinary long-tail names still mint.
    assertThat(corpus.vocabulary().resolve("Device Count")).containsExactly(HostKeys.DEVICE_COUNT);
    assertThat(corpus.vocabulary().mintLongTailKey("rack")).isPresent();
  }

  @Test
  public void flat_filterOnColumnOnlyDeviceBreakdown_failsClosed() {
    Filter positive = simple(HostKeys.DEVICE_BREAKDOWN.id(), "2");
    Filter negated =
        Filter.newBuilder()
            .setKey(HostKeys.DEVICE_BREAKDOWN.id())
            .setSimple(
                SimpleMatch.newBuilder()
                    .setNegated(true)
                    .addValues(FilterValue.newBuilder().setValue("2")))
            .build();

    FleetFlatResults positiveResults =
        flatSearcher.searchFlat(
            corpus,
            ImmutableList.of(positive),
            COLUMNS,
            FleetColumnSort.getDefaultInstance(),
            FleetPageRequest.getDefaultInstance());
    FleetFlatResults negatedResults =
        flatSearcher.searchFlat(
            corpus,
            ImmutableList.of(negated),
            COLUMNS,
            FleetColumnSort.getDefaultInstance(),
            FleetPageRequest.getDefaultInstance());

    assertThat(rowIds(positiveResults)).isEmpty();
    assertThat(rowIds(negatedResults)).isEmpty();
  }

  @Test
  public void group_columnOnlyDeviceBreakdown_isDroppedAndForgedGroupIdExpandsEmpty() {
    FleetGroupedResults grouped =
        groupSearcher.searchGrouped(
            corpus,
            ImmutableList.of(),
            ImmutableList.of(HostKeys.DEVICE_BREAKDOWN.id()),
            FleetGroupSort.getDefaultInstance(),
            FleetPageRequest.getDefaultInstance());
    assertThat(grouped.getGroupByKeysList()).isEmpty();
    assertThat(grouped.getGroupsList()).isEmpty();

    String forgedGroupId =
        FleetGroupSearcher.encodeGroupId(
            ImmutableList.of(HostKeys.DEVICE_BREAKDOWN.id()),
            ImmutableList.of(ImmutableList.of("2")));
    FleetFlatResults expanded =
        groupSearcher.expandGroup(
            corpus,
            ImmutableList.of(),
            forgedGroupId,
            COLUMNS,
            FleetColumnSort.getDefaultInstance(),
            FleetPageRequest.getDefaultInstance());
    assertThat(expanded.getRowsList()).isEmpty();
  }

  @Test
  public void valueList_columnOnlyDeviceBreakdown_isEmpty() {
    FleetValueListResponse response =
        valueLister.listValues(corpus, HostKeys.DEVICE_BREAKDOWN.id(), ImmutableList.of());

    assertThat(response.hasCounted()).isTrue();
    assertThat(response.getCounted().getValuesList()).isEmpty();
    assertThat(response.getCounted().hasNoValueEntry()).isFalse();
  }

  @Test
  public void flat_missingConnectivityMapsToErrorIndicator() {
    FleetFlatResults results =
        flatSearcher.searchFlat(
            corpus,
            ImmutableList.of(simple("host_field::host_name", "lab-b")),
            COLUMNS,
            FleetColumnSort.getDefaultInstance(),
            FleetPageRequest.getDefaultInstance());

    Cell connectivityCell = results.getRows(0).getCells(1);
    assertThat(connectivityCell.getStatus().getText()).isEqualTo("Missing");
    assertThat(connectivityCell.getStatus().getIndicator()).isEqualTo(Indicator.INDICATOR_ERROR);
  }

  @Test
  public void flat_zeroDeviceHostRendersUnknownOsAndCountZero() {
    FleetFlatResults results =
        flatSearcher.searchFlat(
            corpus,
            ImmutableList.of(simple("host_field::host_name", "lab-c")),
            COLUMNS,
            FleetColumnSort.getDefaultInstance(),
            FleetPageRequest.getDefaultInstance());

    Row row = results.getRows(0);
    // count is 0
    assertThat(row.getCells(2).getText().getValue()).isEqualTo("0");
    // lab type is empty
    assertThat(row.getCells(3).getText().getValue()).isEmpty();
    // host os defaults to Unknown
    assertThat(row.getCells(4).getText().getValue()).isEqualTo("Unknown");
  }

  @Test
  public void flat_filtersByHostKey() {
    FleetFlatResults results =
        flatSearcher.searchFlat(
            corpus,
            ImmutableList.of(simple("host_field::host_name", "lab-b")),
            COLUMNS,
            FleetColumnSort.getDefaultInstance(),
            FleetPageRequest.getDefaultInstance());

    assertThat(rowIds(results)).containsExactly("lab-b");
  }

  @Test
  public void flat_filtersByLabServerVersion() {
    FleetFlatResults results =
        flatSearcher.searchFlat(
            corpus,
            ImmutableList.of(simple("host_field::lab_server_version", "1.0.0")),
            COLUMNS,
            FleetColumnSort.getDefaultInstance(),
            FleetPageRequest.getDefaultInstance());

    assertThat(rowIds(results)).containsExactly("lab-a");
  }

  @Test
  public void flat_sortsByHostNameDescending() {
    FleetFlatResults results =
        flatSearcher.searchFlat(
            corpus,
            ImmutableList.of(),
            COLUMNS,
            FleetColumnSort.newBuilder()
                .setKey("host_field::host_name")
                .setAscending(false)
                .build(),
            FleetPageRequest.getDefaultInstance());

    assertThat(rowIds(results)).containsExactly("lab-c", "lab-b", "lab-a").inOrder();
  }

  @Test
  public void flat_sortsByHostPropertyCaseInsensitivelyAndMissingLast() {
    LabQueryResult rackFleet =
        LabQueryResult.newBuilder()
            .setLabView(
                LabQueryResult.LabView.newBuilder()
                    .setLabTotalCount(3)
                    .addLabData(
                        hostLab(
                            "lab-a",
                            "1.1.1.1",
                            LabStatus.LAB_RUNNING,
                            hostProperties("rack", "Rack-B"),
                            1))
                    .addLabData(
                        hostLab(
                            "lab-b",
                            "2.2.2.2",
                            LabStatus.LAB_RUNNING,
                            hostProperties("rack", "rack-a"),
                            1))
                    .addLabData(
                        hostLab(
                            "lab-c",
                            "3.3.3.3",
                            LabStatus.LAB_RUNNING,
                            HostProperties.getDefaultInstance(),
                            0)))
            .build();
    FleetSnapshot rackSnapshot =
        Guice.createInjector().getInstance(FleetIndexBuilder.class).build(rackFleet, BUILD_TIME);
    HostCorpus rackCorpus =
        new HostCorpus(rackSnapshot, LazyPostings.forHosts(rackSnapshot.hosts()), null);
    ImmutableList<String> columns =
        ImmutableList.of("host_field::host_name", "host_property::rack");

    FleetFlatResults ascending =
        flatSearcher.searchFlat(
            rackCorpus,
            ImmutableList.of(),
            columns,
            FleetColumnSort.newBuilder().setKey("host_property::rack").setAscending(true).build(),
            FleetPageRequest.getDefaultInstance());
    assertThat(rowIds(ascending)).containsExactly("lab-b", "lab-a", "lab-c").inOrder();

    FleetFlatResults descending =
        flatSearcher.searchFlat(
            rackCorpus,
            ImmutableList.of(),
            columns,
            FleetColumnSort.newBuilder().setKey("host_property::rack").setAscending(false).build(),
            FleetPageRequest.getDefaultInstance());
    assertThat(rowIds(descending)).containsExactly("lab-a", "lab-b", "lab-c").inOrder();
  }

  @Test
  public void flat_sortsByDeviceCountNumerically() {
    LabQueryResult countFleet =
        LabQueryResult.newBuilder()
            .setLabView(
                LabQueryResult.LabView.newBuilder()
                    .setLabTotalCount(4)
                    .addLabData(
                        hostLab(
                            "lab-nine",
                            "1.1.1.1",
                            LabStatus.LAB_RUNNING,
                            HostProperties.getDefaultInstance(),
                            9))
                    .addLabData(
                        hostLab(
                            "lab-twelve",
                            "2.2.2.2",
                            LabStatus.LAB_RUNNING,
                            HostProperties.getDefaultInstance(),
                            12))
                    .addLabData(
                        hostLab(
                            "lab-zero",
                            "3.3.3.3",
                            LabStatus.LAB_RUNNING,
                            HostProperties.getDefaultInstance(),
                            0))
                    .addLabData(
                        hostLab(
                            "lab-two",
                            "4.4.4.4",
                            LabStatus.LAB_RUNNING,
                            HostProperties.getDefaultInstance(),
                            2)))
            .build();
    FleetSnapshot countSnapshot =
        Guice.createInjector().getInstance(FleetIndexBuilder.class).build(countFleet, BUILD_TIME);
    HostCorpus countCorpus =
        new HostCorpus(countSnapshot, LazyPostings.forHosts(countSnapshot.hosts()), null);

    FleetFlatResults ascending =
        flatSearcher.searchFlat(
            countCorpus,
            ImmutableList.of(),
            COLUMNS,
            FleetColumnSort.newBuilder()
                .setKey("host_field::device_count")
                .setAscending(true)
                .build(),
            FleetPageRequest.getDefaultInstance());
    assertThat(rowIds(ascending))
        .containsExactly("lab-zero", "lab-two", "lab-nine", "lab-twelve")
        .inOrder();

    FleetFlatResults descending =
        flatSearcher.searchFlat(
            countCorpus,
            ImmutableList.of(),
            COLUMNS,
            FleetColumnSort.newBuilder()
                .setKey("host_field::device_count")
                .setAscending(false)
                .build(),
            FleetPageRequest.getDefaultInstance());
    assertThat(rowIds(descending))
        .containsExactly("lab-twelve", "lab-nine", "lab-two", "lab-zero")
        .inOrder();
  }

  @Test
  public void flat_hostLinkCarriesUniverseWhenAtsControllerIdPresent() {
    CoreFleetRawData raw =
        CoreFleetRawData.builder()
            .setLabData(fleet())
            .setHostEnrichments(
                ImmutableMap.of(
                    "lab-a",
                    HostEnrichment.builder().setAtsControllerId(Optional.of("oppo")).build()))
            .build();
    FleetSnapshot enriched =
        Guice.createInjector().getInstance(FleetIndexBuilder.class).build(raw, BUILD_TIME);
    HostCorpus enrichedCorpus =
        new HostCorpus(enriched, LazyPostings.forHosts(enriched.hosts()), null);

    FleetFlatResults results =
        flatSearcher.searchFlat(
            enrichedCorpus,
            ImmutableList.of(simple("host_field::host_name", "lab-a")),
            COLUMNS,
            FleetColumnSort.getDefaultInstance(),
            FleetPageRequest.getDefaultInstance());

    Row row = results.getRows(0);
    assertThat(row.getId()).isEqualTo("oppo:lab-a");
    assertThat(row.getCells(0).getLink().getTarget().getHost().getUniverse()).isEqualTo("oppo");
  }

  @Test
  public void flat_emptyHostNameFallsBackToIpOrIndexInRecordId() {
    LabQueryResult emptyHostNameFleet =
        LabQueryResult.newBuilder()
            .setLabView(
                LabQueryResult.LabView.newBuilder()
                    .setLabTotalCount(2)
                    .addLabData(
                        hostLab(
                            "",
                            "10.0.0.1",
                            LabStatus.LAB_RUNNING,
                            HostProperties.getDefaultInstance(),
                            0))
                    .addLabData(
                        hostLab(
                            "", "", LabStatus.LAB_RUNNING, HostProperties.getDefaultInstance(), 0)))
            .build();
    UniverseScope oppo = new UniverseScope.RoutedUniverse("oppo");
    CoreFleetRawData raw =
        CoreFleetRawData.builder()
            .setLabDataByUniverse(ImmutableMap.of(oppo, emptyHostNameFleet))
            .setUniverseHostEnrichments(
                ImmutableMap.of(
                    oppo, HostEnrichment.builder().setAtsControllerId(Optional.of("oppo")).build()))
            .build();
    FleetSnapshot enriched =
        Guice.createInjector().getInstance(FleetIndexBuilder.class).build(raw, BUILD_TIME);
    HostCorpus enrichedCorpus =
        new HostCorpus(enriched, LazyPostings.forHosts(enriched.hosts()), null);

    FleetFlatResults results =
        flatSearcher.searchFlat(
            enrichedCorpus,
            ImmutableList.of(),
            COLUMNS,
            FleetColumnSort.getDefaultInstance(),
            FleetPageRequest.getDefaultInstance());

    assertThat(rowIds(results)).containsExactly("oppo:1", "oppo:10.0.0.1").inOrder();
  }

  // --- Group by ---

  @Test
  public void group_bucketsByHostKeyWithNoUtilization() {
    FleetGroupedResults results =
        groupSearcher.searchGrouped(
            corpus,
            ImmutableList.of(),
            ImmutableList.of("host_property::host_os"),
            FleetGroupSort.getDefaultInstance(),
            FleetPageRequest.getDefaultInstance());

    assertThat(results.getTotalGroups()).isEqualTo(2);
    assertThat(results.getTotalItems()).isEqualTo(3);
    // Groups sort by item count descending: debian (two hosts) before Unknown (one host).
    FleetGroup debian = results.getGroups(0);
    assertThat(debian.getValuesList()).containsExactly("debian");
    assertThat(debian.getItemCount()).isEqualTo(2);
    FleetGroup unknown = results.getGroups(1);
    assertThat(unknown.getValuesList()).containsExactly("Unknown");
    assertThat(unknown.getItemCount()).isEqualTo(1);
    // Utilization is a device concept, so host groups omit it.
    for (FleetGroup group : results.getGroupsList()) {
      assertThat(group.hasUtilization()).isFalse();
    }
  }

  // --- Value list ---

  @Test
  public void valueList_hostNameIsPlainWithoutCounts() {
    FleetValueListResponse response =
        valueLister.listValues(corpus, "host_field::host_name", ImmutableList.of());

    assertThat(response.hasPlain()).isTrue();
    ImmutableList.Builder<String> values = ImmutableList.builder();
    response.getPlain().getValuesList().forEach(value -> values.add(value.getValue()));
    assertThat(values.build()).containsExactly("lab-a", "lab-b", "lab-c").inOrder();
  }

  @Test
  public void valueList_deviceCountIsCounted() {
    FleetValueListResponse response =
        valueLister.listValues(corpus, "host_field::device_count", ImmutableList.of());

    assertThat(response.hasCounted()).isTrue();
    assertThat(totalFor(response, "0")).isEqualTo(1);
    assertThat(totalFor(response, "1")).isEqualTo(1);
    assertThat(totalFor(response, "2")).isEqualTo(1);
  }

  @Test
  public void valueList_connectivityIsCounted() {
    FleetValueListResponse response =
        valueLister.listValues(corpus, "host_field::connectivity", ImmutableList.of());

    assertThat(response.hasCounted()).isTrue();
    int running = totalFor(response, "Running");
    int missing = totalFor(response, "Missing");
    assertThat(running).isEqualTo(2);
    assertThat(missing).isEqualTo(1);
  }

  // --- Column catalog ---

  @Test
  public void columnCatalog_listsHostBuiltinKeys() {
    FleetColumnCatalogResponse response =
        columnCataloger.getColumnCatalog(corpus, FleetColumnCatalogRequest.getDefaultInstance());

    FleetColumnCatalogSection builtin = sectionByHeading(response, "Built-in fields");
    ImmutableList.Builder<String> keys = ImmutableList.builder();
    for (FleetColumnCatalogEntry entry : builtin.getEntriesList()) {
      keys.add(entry.getKey());
    }
    assertThat(keys.build())
        .containsAtLeast(
            "host_field::host_name",
            "host_field::host_ip",
            "host_field::connectivity",
            "host_field::device_count",
            "host_field::device_breakdown",
            "host_field::lab_server_version");
    // The device count column is offered and named; host catalog entries do not show coverage.
    FleetColumnCatalogEntry deviceCount = entryByKey(builtin, "host_field::device_count");
    assertThat(deviceCount.getDisplayName()).isEqualTo("Device Count");
    assertThat(deviceCount.getCoverage().getDisplayCase()).isEqualTo(DisplayCase.NOT_SHOWN);
    // The device breakdown column is offered with the description of what it shows.
    FleetColumnCatalogEntry deviceBreakdown = entryByKey(builtin, "host_field::device_breakdown");
    assertThat(deviceBreakdown.getDisplayName()).isEqualTo("Device Breakdown");
    assertThat(deviceBreakdown.getDescription()).contains("not In Service");
  }

  @Test
  public void columnCatalog_listsDeviceUtilizationButNotTheDeviceCountsBehindIt() {
    FleetColumnCatalogResponse response =
        columnCataloger.getColumnCatalog(
            deviceUtilizationCorpus(), FleetColumnCatalogRequest.getDefaultInstance());

    ImmutableList.Builder<String> keys = ImmutableList.builder();
    for (FleetColumnCatalogSection section : response.getSectionsList()) {
      for (FleetColumnCatalogEntry entry : section.getEntriesList()) {
        keys.add(entry.getKey());
      }
    }
    assertThat(keys.build()).contains("host_field::device_utilization");
    // The device counts behind it are not host fields, so they are not columns either.
    assertThat(keys.build())
        .containsNoneOf(
            "host_field::busy_device_count",
            "host_field::idle_device_count",
            "host_field::other_device_count");
  }

  @Test
  public void grouped_byIdThatIsNotAKey_isDropped() {
    // The device counts behind the device utilization are not indexed, so grouping by one of their
    // former IDs is dropped like any unknown key instead of failing.
    FleetGroupedResults results =
        groupSearcher.searchGrouped(
            deviceUtilizationCorpus(),
            ImmutableList.of(),
            ImmutableList.of("host_field::busy_device_count"),
            FleetGroupSort.getDefaultInstance(),
            FleetPageRequest.getDefaultInstance());

    assertThat(results.getGroupByKeysList()).isEmpty();
    assertThat(results.getGroupsList()).isEmpty();
  }

  // --- Helpers ---

  private static ImmutableList<String> rowIds(FleetFlatResults results) {
    ImmutableList.Builder<String> ids = ImmutableList.builder();
    for (Row row : results.getRowsList()) {
      ids.add(row.getId());
    }
    return ids.build();
  }

  /**
   * The host corpus with the ATS data source's device utilization: lab-a's two devices are out of
   * service, lab-b's one device is busy, and lab-c has no device utilization.
   */
  private static HostCorpus deviceUtilizationCorpus() {
    CoreFleetRawData raw =
        CoreFleetRawData.builder()
            .setLabData(fleet())
            .setHostEnrichments(
                ImmutableMap.of(
                    "lab-a",
                    deviceUtilization(
                        /* busyPercent= */ 0, /* busy= */ 0, /* idle= */ 0, /* others= */ 2),
                    "lab-b",
                    deviceUtilization(
                        /* busyPercent= */ 100, /* busy= */ 1, /* idle= */ 0, /* others= */ 0)))
            .build();
    FleetSnapshot enriched =
        Guice.createInjector().getInstance(FleetIndexBuilder.class).build(raw, BUILD_TIME);
    return new HostCorpus(enriched, LazyPostings.forHosts(enriched.hosts()), null);
  }

  /** The device utilization that the ATS data source enriches a host with. */
  private static HostEnrichment deviceUtilization(int busyPercent, int busy, int idle, int others) {
    return HostEnrichment.builder()
        .setHostFields(
            ImmutableMap.of(
                "host_field::device_utilization", ImmutableList.of(String.valueOf(busyPercent))))
        .setDeviceUtilization(Optional.of(new DeviceUtilizationCounts(busy, idle, others)))
        .build();
  }

  private static ImmutableList<String> columnKeys(FleetFlatResults results) {
    ImmutableList.Builder<String> keys = ImmutableList.builder();
    for (Column column : results.getColumnsList()) {
      keys.add(column.getKey());
    }
    return keys.build();
  }

  private static int totalFor(FleetValueListResponse response, String value) {
    for (FleetCountedValue counted : response.getCounted().getValuesList()) {
      if (counted.getValue().equals(value)) {
        return counted.getTotal();
      }
    }
    return -1;
  }

  private static FleetColumnCatalogSection sectionByHeading(
      FleetColumnCatalogResponse response, String heading) {
    for (FleetColumnCatalogSection section : response.getSectionsList()) {
      if (section.getHeading().equals(heading)) {
        return section;
      }
    }
    throw new AssertionError("No section with heading: " + heading);
  }

  private static FleetColumnCatalogEntry entryByKey(FleetColumnCatalogSection section, String key) {
    for (FleetColumnCatalogEntry entry : section.getEntriesList()) {
      if (entry.getKey().equals(key)) {
        return entry;
      }
    }
    throw new AssertionError("No entry with key: " + key);
  }

  private static Filter simple(String key, String value) {
    return Filter.newBuilder()
        .setKey(key)
        .setSimple(SimpleMatch.newBuilder().addValues(FilterValue.newBuilder().setValue(value)))
        .build();
  }

  // --- Synthetic fleet ---

  private static LabQueryResult fleet() {
    return LabQueryResult.newBuilder()
        .setLabView(
            LabQueryResult.LabView.newBuilder()
                .setLabTotalCount(3)
                .addLabData(
                    hostLab(
                        "lab-a",
                        "1.1.1.1",
                        LabStatus.LAB_RUNNING,
                        hostProperties("host_os", "debian", "host_version", "1.0.0"),
                        2))
                .addLabData(
                    hostLab(
                        "lab-b",
                        "2.2.2.2",
                        LabStatus.LAB_MISSING,
                        hostProperties("host_os", "debian"),
                        1))
                .addLabData(
                    hostLab(
                        "lab-c",
                        "3.3.3.3",
                        LabStatus.LAB_RUNNING,
                        HostProperties.getDefaultInstance(),
                        0)))
        .build();
  }

  private static LabData hostLab(
      String hostName, String ip, LabStatus status, HostProperties properties, int deviceCount) {
    DeviceList.Builder deviceList = DeviceList.newBuilder().setDeviceTotalCount(deviceCount);
    for (int i = 0; i < deviceCount; i++) {
      deviceList.addDeviceInfo(
          DeviceInfo.newBuilder()
              .setDeviceLocator(DeviceLocator.newBuilder().setId(hostName + "-device-" + i)));
    }
    return LabData.newBuilder()
        .setLabInfo(
            LabInfo.newBuilder()
                .setLabLocator(LabLocator.newBuilder().setHostName(hostName).setIp(ip))
                .setLabStatus(status)
                .setLabServerFeature(LabServerFeature.newBuilder().setHostProperties(properties)))
        .setDeviceList(deviceList)
        .build();
  }

  private static HostProperties hostProperties(String... keyValues) {
    HostProperties.Builder properties = HostProperties.newBuilder();
    for (int i = 0; i + 1 < keyValues.length; i += 2) {
      properties.addHostProperty(
          HostProperty.newBuilder().setKey(keyValues[i]).setValue(keyValues[i + 1]));
    }
    return properties.build();
  }
}
