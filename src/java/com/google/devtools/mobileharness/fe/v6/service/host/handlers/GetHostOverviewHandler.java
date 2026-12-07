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

package com.google.devtools.mobileharness.fe.v6.service.host.handlers;

import static com.google.common.collect.ImmutableMap.toImmutableMap;
import static com.google.common.util.concurrent.Futures.immediateFuture;

import com.google.common.collect.ImmutableMap;
import com.google.common.flogger.FluentLogger;
import com.google.common.util.concurrent.Futures;
import com.google.common.util.concurrent.ListenableFuture;
import com.google.common.util.concurrent.ListeningExecutorService;
import com.google.devtools.mobileharness.api.model.error.MobileHarnessException;
import com.google.devtools.mobileharness.api.model.proto.Lab.HostProperty;
import com.google.devtools.mobileharness.api.query.proto.FilterProto.LabFilter;
import com.google.devtools.mobileharness.api.query.proto.FilterProto.StringMatchCondition;
import com.google.devtools.mobileharness.api.query.proto.FilterProto.StringMatchCondition.Include;
import com.google.devtools.mobileharness.api.query.proto.LabQueryProto.LabData;
import com.google.devtools.mobileharness.api.query.proto.LabQueryProto.LabInfo;
import com.google.devtools.mobileharness.api.query.proto.LabQueryProto.LabQuery;
import com.google.devtools.mobileharness.api.query.proto.LabQueryProto.LabQuery.Filter;
import com.google.devtools.mobileharness.api.query.proto.LabQueryProto.LabQuery.LabViewRequest;
import com.google.devtools.mobileharness.fe.v6.service.errors.FeServiceException;
import com.google.devtools.mobileharness.fe.v6.service.host.provider.HostAuxiliaryInfoProvider;
import com.google.devtools.mobileharness.fe.v6.service.host.provider.HostLatestVersionProvider;
import com.google.devtools.mobileharness.fe.v6.service.host.provider.HostReleaseInfo;
import com.google.devtools.mobileharness.fe.v6.service.host.util.DaemonStatuses;
import com.google.devtools.mobileharness.fe.v6.service.host.util.HostConnectivityStatuses;
import com.google.devtools.mobileharness.fe.v6.service.host.util.HostTypes;
import com.google.devtools.mobileharness.fe.v6.service.host.util.HostVersionUtil;
import com.google.devtools.mobileharness.fe.v6.service.host.util.LabActivities;
import com.google.devtools.mobileharness.fe.v6.service.proto.host.DaemonServerInfo;
import com.google.devtools.mobileharness.fe.v6.service.proto.host.DiagnosticLink;
import com.google.devtools.mobileharness.fe.v6.service.proto.host.GetHostOverviewRequest;
import com.google.devtools.mobileharness.fe.v6.service.proto.host.HostConnectivityStatus;
import com.google.devtools.mobileharness.fe.v6.service.proto.host.HostHeaderInfo;
import com.google.devtools.mobileharness.fe.v6.service.proto.host.HostOverview;
import com.google.devtools.mobileharness.fe.v6.service.proto.host.HostOverviewPageData;
import com.google.devtools.mobileharness.fe.v6.service.proto.host.LabServerInfo;
import com.google.devtools.mobileharness.fe.v6.service.proto.host.LabServerReleaseStatus;
import com.google.devtools.mobileharness.fe.v6.service.shared.providers.LabInfoProvider;
import com.google.devtools.mobileharness.fe.v6.service.util.UniverseScope;
import com.google.devtools.mobileharness.shared.labinfo.proto.LabInfoServiceProto.GetLabInfoRequest;
import com.google.devtools.mobileharness.shared.labinfo.proto.LabInfoServiceProto.GetLabInfoResponse;
import com.google.devtools.mobileharness.shared.version.Version;
import com.google.protobuf.FieldMask;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import javax.inject.Inject;
import javax.inject.Singleton;

/** Handler for the GetHostOverview RPC. */
@Singleton
public final class GetHostOverviewHandler {
  private static final FluentLogger logger = FluentLogger.forEnclosingClass();

  private final LabInfoProvider labInfoProvider;
  private final HostAuxiliaryInfoProvider hostAuxiliaryInfoProvider;
  private final ListeningExecutorService executor;
  private final HostHeaderInfoBuilder hostHeaderInfoBuilder;
  private final LabServerActionsBuilder labServerActionsBuilder;
  private final HostLatestVersionProvider hostLatestVersionProvider;

  @Inject
  GetHostOverviewHandler(
      LabInfoProvider labInfoProvider,
      HostAuxiliaryInfoProvider hostAuxiliaryInfoProvider,
      ListeningExecutorService executor,
      HostHeaderInfoBuilder hostHeaderInfoBuilder,
      LabServerActionsBuilder labServerActionsBuilder,
      HostLatestVersionProvider hostLatestVersionProvider) {
    this.labInfoProvider = labInfoProvider;
    this.hostAuxiliaryInfoProvider = hostAuxiliaryInfoProvider;
    this.executor = executor;
    this.hostHeaderInfoBuilder = hostHeaderInfoBuilder;
    this.labServerActionsBuilder = labServerActionsBuilder;
    this.hostLatestVersionProvider = hostLatestVersionProvider;
  }

  public ListenableFuture<HostOverviewPageData> getHostOverview(
      GetHostOverviewRequest request, UniverseScope universe) {
    logger.atInfo().log("Getting host overview for %s", request.getHostName());
    String hostName = request.getHostName();

    ListenableFuture<GetLabInfoResponse> labInfoFuture =
        labInfoProvider.getLabInfoAsync(createGetLabInfoRequest(hostName), universe);

    ListenableFuture<Optional<HostReleaseInfo>> hostReleaseInfoFuture =
        hostAuxiliaryInfoProvider.getHostReleaseInfo(hostName, universe);

    ListenableFuture<Optional<String>> passThroughFlagsFuture =
        hostAuxiliaryInfoProvider.getPassThroughFlags(hostName, universe);

    ListenableFuture<List<DiagnosticLink>> logLinksFuture =
        Futures.transformAsync(
            hostReleaseInfoFuture,
            hostReleaseInfoOpt ->
                hostAuxiliaryInfoProvider.getDiagnosticLinks(
                    hostName, hostReleaseInfoOpt.flatMap(HostReleaseInfo::labType), universe),
            executor);

    // Only fetch the latest version for the self universe, as the routed universe(like vivo) is not
    // supported.
    ListenableFuture<Optional<String>> latestVersionFuture =
        universe instanceof UniverseScope.SelfUniverse
            ? hostLatestVersionProvider.getLatestVersion(hostName, universe)
            : immediateFuture(Optional.empty());

    return Futures.whenAllSucceed(
            labInfoFuture,
            hostReleaseInfoFuture,
            passThroughFlagsFuture,
            logLinksFuture,
            latestVersionFuture)
        .call(
            () -> {
              GetLabInfoResponse labInfoResponse = Futures.getDone(labInfoFuture);
              Optional<HostReleaseInfo> hostReleaseInfoOpt = Futures.getDone(hostReleaseInfoFuture);
              Optional<String> passThroughFlagsOpt = Futures.getDone(passThroughFlagsFuture);
              List<DiagnosticLink> diagnosticLinks = Futures.getDone(logLinksFuture);
              Optional<String> latestVersionOpt = Futures.getDone(latestVersionFuture);

              Optional<LabInfo> labInfoOpt =
                  labInfoResponse.getLabQueryResult().getLabView().getLabDataList().stream()
                      .map(LabData::getLabInfo)
                      .findFirst();

              // A host is considered to exist iff it has a LabInfoService entry. Unknown hosts
              // (no labInfo) surface as NOT_FOUND instead of an empty 200 response.
              if (labInfoOpt.isEmpty()) {
                throw FeServiceException.notFound(String.format("Host %s not found.", hostName));
              }

              Optional<String> currentVersionOpt =
                  HostVersionUtil.resolveCurrentVersion(labInfoOpt, hostReleaseInfoOpt);

              Optional<HostReleaseInfo.ComponentInfo> labReleaseOpt =
                  hostReleaseInfoOpt.flatMap(HostReleaseInfo::labServerReleaseInfo);
              boolean isCoreLab =
                  HostTypes.isCoreLab(
                      labInfoOpt, hostReleaseInfoOpt.flatMap(HostReleaseInfo::labType));
              LabServerReleaseStatus releaseStatus = LabActivities.create(labReleaseOpt, isCoreLab);

              LabServerInfo labServerInfo =
                  buildLabServerInfo(
                      labInfoOpt,
                      hostReleaseInfoOpt,
                      passThroughFlagsOpt,
                      currentVersionOpt,
                      universe,
                      releaseStatus);

              boolean canUpgrade =
                  (universe instanceof UniverseScope.SelfUniverse)
                      && calculateCanUpgrade(currentVersionOpt, latestVersionOpt, labServerInfo);

              HostOverview overview =
                  buildHostOverview(
                      hostName,
                      labInfoOpt,
                      hostReleaseInfoOpt,
                      diagnosticLinks,
                      labServerInfo,
                      canUpgrade,
                      releaseStatus);

              Optional<String> labTypeOpt = hostReleaseInfoOpt.flatMap(HostReleaseInfo::labType);

              Optional<HostReleaseInfo.ComponentInfo> daemonReleaseOpt =
                  hostReleaseInfoOpt.flatMap(HostReleaseInfo::daemonServerReleaseInfo);
              DaemonServerInfo.Status daemonStatus = DaemonStatuses.create(daemonReleaseOpt);

              HostHeaderInfo headerInfo =
                  hostHeaderInfoBuilder.build(
                      hostName,
                      universe,
                      labInfoOpt,
                      labTypeOpt,
                      daemonStatus,
                      labServerInfo.getConnectivity());

              return HostOverviewPageData.newBuilder()
                  .setHeaderInfo(headerInfo)
                  .setOverviewContent(overview)
                  .build();
            },
            executor);
  }

  private GetLabInfoRequest createGetLabInfoRequest(String hostName) {
    return GetLabInfoRequest.newBuilder()
        .setLabQuery(
            LabQuery.newBuilder()
                .setFilter(
                    Filter.newBuilder()
                        .setLabFilter(
                            LabFilter.newBuilder()
                                .addLabMatchCondition(
                                    LabFilter.LabMatchCondition.newBuilder()
                                        .setLabHostNameMatchCondition(
                                            LabFilter.LabMatchCondition.LabHostNameMatchCondition
                                                .newBuilder()
                                                .setCondition(
                                                    StringMatchCondition.newBuilder()
                                                        .setInclude(
                                                            Include.newBuilder()
                                                                .addExpected(hostName)))))))
                .setMask(
                    LabQuery.Mask.newBuilder()
                        .setDeviceInfoMask(
                            LabQuery.Mask.DeviceInfoMask.newBuilder()
                                .setFieldMask(FieldMask.getDefaultInstance())))
                .setLabViewRequest(LabViewRequest.getDefaultInstance()))
        .build();
  }

  private HostOverview buildHostOverview(
      String hostName,
      Optional<LabInfo> labInfoOpt,
      Optional<HostReleaseInfo> hostReleaseInfoOpt,
      List<DiagnosticLink> diagnosticLinks,
      LabServerInfo labServerInfo,
      boolean canUpgrade,
      LabServerReleaseStatus releaseStatus) {
    HostOverview.Builder builder = HostOverview.newBuilder().setHostName(hostName);

    ImmutableMap<String, String> properties =
        labInfoOpt
            .map(labInfo ->
                labInfo.getLabServerFeature().getHostProperties().getHostPropertyList().stream()
                    .sorted(Comparator.comparing(HostProperty::getKey))
                    .collect(
                        toImmutableMap(
                            HostProperty::getKey, HostProperty::getValue, (v1, v2) -> v1)))
            .orElse(ImmutableMap.of());
    builder.putAllProperties(properties);

    labInfoOpt.ifPresent(labInfo -> {
      String ip = labInfo.getLabLocator().getIp();
      // If the IP is not set, fallback to use the master detected IP.
      if (ip.isEmpty() && labInfo.getLabLocator().hasMasterDetectedIp()) {
        ip = labInfo.getLabLocator().getMasterDetectedIp();
      }
      builder.setIp(ip);
    });

    builder.setOs(properties.getOrDefault("host_os", "Unknown")).setCanUpgrade(canUpgrade);

    Optional<String> labTypeOpt = hostReleaseInfoOpt.flatMap(HostReleaseInfo::labType);
    HostTypes.determineLabType(labInfoOpt, labTypeOpt).ifPresent(builder::setLabType);
    populateLegacyLabTypes(builder, labInfoOpt, labTypeOpt);
    String deviceManagerType = HostTypes.determineDeviceManagerType(labInfoOpt, labTypeOpt);
    boolean isAte = HostTypes.isAteLab(labTypeOpt);
    boolean isCoreOrFusion = HostTypes.isCoreOrFusion(labInfoOpt, labTypeOpt);

    return builder
        .setDeviceManagerType(deviceManagerType)
        .setIsAte(isAte)
        .setShowPassThroughFlags(!isCoreOrFusion)
        .setLabServer(labServerInfo)
        .setDaemonServer(buildDaemonServerInfo(labInfoOpt, hostReleaseInfoOpt, releaseStatus))
        .addAllDiagnosticLinks(diagnosticLinks)
        .build();
  }

  // Intentionally populates deprecated fields for backward compatibility with older frontends.
  @SuppressWarnings("deprecation")
  private static void populateLegacyLabTypes(
      HostOverview.Builder builder, Optional<LabInfo> labInfoOpt, Optional<String> labTypeOpt) {
    builder
        .addAllLabTypeDisplayNames(HostTypes.determineLabTypeDisplayNames(labInfoOpt, labTypeOpt))
        .addAllUiLabTypes(HostTypes.determineUiLabTypes(labInfoOpt, labTypeOpt));
  }

  private boolean calculateCanUpgrade(
      Optional<String> currentVersionOpt,
      Optional<String> latestVersionOpt,
      LabServerInfo labServerInfo) {
    if (currentVersionOpt.isEmpty() || latestVersionOpt.isEmpty()) {
      return false;
    }
    try {
      Version currentVersion =
          new Version(HostVersionUtil.normalizeVersion(currentVersionOpt.get()));
      Version latestVersion = new Version(HostVersionUtil.normalizeVersion(latestVersionOpt.get()));
      return latestVersion.compareTo(currentVersion) > 0
          && labServerInfo.getActions().getRelease().getVisible();
    } catch (IllegalArgumentException | MobileHarnessException e) {
      logger.atWarning().withCause(e).log(
          "Failed to parse versions for comparison: current=%s, latest=%s",
          currentVersionOpt.get(), latestVersionOpt.get());
      return false;
    }
  }

  private LabServerInfo buildLabServerInfo(
      Optional<LabInfo> labInfoOpt,
      Optional<HostReleaseInfo> hostReleaseInfoOpt,
      Optional<String> passThroughFlagsOpt,
      Optional<String> currentVersionOpt,
      UniverseScope universe,
      LabServerReleaseStatus releaseStatus) {
    LabServerInfo.Builder builder = LabServerInfo.newBuilder();

    HostConnectivityStatus connectivityStatus = HostConnectivityStatuses.create(labInfoOpt);
    builder.setConnectivity(connectivityStatus);

    currentVersionOpt.ifPresent(builder::setVersion);

    passThroughFlagsOpt.ifPresent(builder::setPassThroughFlags);

    Optional<String> labTypeOpt = hostReleaseInfoOpt.flatMap(HostReleaseInfo::labType);

    Optional<HostReleaseInfo.ComponentInfo> daemonReleaseOpt =
        hostReleaseInfoOpt.flatMap(HostReleaseInfo::daemonServerReleaseInfo);
    DaemonServerInfo.Status daemonStatus = DaemonStatuses.create(daemonReleaseOpt);

    return builder
        .setActions(
            labServerActionsBuilder.build(
                universe, labInfoOpt, labTypeOpt, releaseStatus, connectivityStatus, daemonStatus))
        .build();
  }

  private DaemonServerInfo buildDaemonServerInfo(
      Optional<LabInfo> labInfoOpt,
      Optional<HostReleaseInfo> hostReleaseInfoOpt,
      LabServerReleaseStatus releaseStatus) {
    DaemonServerInfo.Builder builder = DaemonServerInfo.newBuilder();

    Optional<HostReleaseInfo.ComponentInfo> daemonReleaseOpt =
        hostReleaseInfoOpt.flatMap(HostReleaseInfo::daemonServerReleaseInfo);

    if (daemonReleaseOpt.isPresent()) {
      daemonReleaseOpt.get().version().ifPresent(builder::setVersion);
    }

    DaemonServerInfo.Status status = DaemonStatuses.create(daemonReleaseOpt);
    Optional<String> labTypeOpt = hostReleaseInfoOpt.flatMap(HostReleaseInfo::labType);
    boolean showMissingDaemonWarning =
        status.getState() == DaemonServerInfo.State.MISSING
            && HostTypes.isSatelliteLab(labInfoOpt, labTypeOpt);

    return builder
        .setStatus(status)
        .setLabServerReleaseStatus(releaseStatus)
        .setShowMissingDaemonWarning(showMissingDaemonWarning)
        .build();
  }
}
