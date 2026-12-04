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

import static com.google.common.collect.ImmutableList.toImmutableList;
import static com.google.common.collect.ImmutableMap.toImmutableMap;
import static com.google.common.collect.ImmutableSet.toImmutableSet;
import static com.google.common.util.concurrent.Futures.immediateFuture;
import static com.google.common.util.concurrent.MoreExecutors.directExecutor;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;
import com.google.common.collect.Sets;
import com.google.common.util.concurrent.Futures;
import com.google.common.util.concurrent.ListenableFuture;
import com.google.common.util.concurrent.ListeningExecutorService;
import com.google.devtools.mobileharness.api.query.proto.FilterProto;
import com.google.devtools.mobileharness.api.query.proto.LabQueryProto.DeviceInfo;
import com.google.devtools.mobileharness.api.query.proto.LabQueryProto.LabQuery;
import com.google.devtools.mobileharness.fe.v6.service.proto.common.DeviceDimension;
import com.google.devtools.mobileharness.fe.v6.service.proto.device.DeviceType;
import com.google.devtools.mobileharness.fe.v6.service.proto.device.SubDeviceInfo;
import com.google.devtools.mobileharness.fe.v6.service.proto.host.CheckRemoteControlEligibilityRequest;
import com.google.devtools.mobileharness.fe.v6.service.proto.host.CheckRemoteControlEligibilityRequest.DeviceTarget;
import com.google.devtools.mobileharness.fe.v6.service.proto.host.CheckRemoteControlEligibilityResponse;
import com.google.devtools.mobileharness.fe.v6.service.proto.host.DeviceEligibilityResult;
import com.google.devtools.mobileharness.fe.v6.service.proto.host.DeviceProxyType;
import com.google.devtools.mobileharness.fe.v6.service.proto.host.EligibilityStatus;
import com.google.devtools.mobileharness.fe.v6.service.proto.host.IneligibilityReasonCode;
import com.google.devtools.mobileharness.fe.v6.service.proto.host.RunAsCandidate;
import com.google.devtools.mobileharness.fe.v6.service.proto.host.SessionOptions;
import com.google.devtools.mobileharness.fe.v6.service.shared.DeviceInfoUtil;
import com.google.devtools.mobileharness.fe.v6.service.shared.SubDeviceInfoListFactory;
import com.google.devtools.mobileharness.fe.v6.service.shared.providers.LabInfoProvider;
import com.google.devtools.mobileharness.fe.v6.service.shared.remotecontrol.RemoteControlEligibilityChecker;
import com.google.devtools.mobileharness.fe.v6.service.shared.remotecontrol.RemoteControlEligibilityContext;
import com.google.devtools.mobileharness.fe.v6.service.shared.remotecontrol.RemoteControlEligibilityResult;
import com.google.devtools.mobileharness.fe.v6.service.util.UniverseScope;
import com.google.devtools.mobileharness.shared.labinfo.proto.LabInfoServiceProto.GetLabInfoRequest;
import com.google.devtools.mobileharness.shared.labinfo.proto.LabInfoServiceProto.GetLabInfoResponse;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import javax.inject.Inject;
import javax.inject.Singleton;

/**
 * Handler for the CheckRemoteControlEligibility RPC.
 *
 * <p>Retrieves lab info, checks each target on its own using {@link
 * RemoteControlEligibilityChecker}, and then decides which eligible targets can start together.
 */
@Singleton
public final class CheckRemoteControlEligibilityHandler {

  private static final String DIMENSION_POOL = "pool";
  private static final String SHARED_POOL_KEYWORD = "shared";
  private static final int SHARED_POOL_MAX_DURATION_HOURS = 3;
  private static final int DEFAULT_MAX_DURATION_HOURS = 12;

  private static final String TYPE_ANDROID_REAL_DEVICE = "AndroidRealDevice";
  private static final String TYPE_TESTBED_DEVICE = "TestbedDevice";
  private static final String REASON_NOT_ANDROID_REAL_DEVICE = "Not AndroidRealDevice";
  private static final String REASON_TESTBED_ALONE = "Testbed runs alone";

  private final LabInfoProvider labInfoProvider;
  private final RemoteControlEligibilityChecker remoteControlEligibilityChecker;
  private final SubDeviceInfoListFactory subDeviceInfoListFactory;
  private final ListeningExecutorService executor;

  @Inject
  CheckRemoteControlEligibilityHandler(
      LabInfoProvider labInfoProvider,
      RemoteControlEligibilityChecker remoteControlEligibilityChecker,
      SubDeviceInfoListFactory subDeviceInfoListFactory,
      ListeningExecutorService executor) {
    this.labInfoProvider = labInfoProvider;
    this.remoteControlEligibilityChecker = remoteControlEligibilityChecker;
    this.subDeviceInfoListFactory = subDeviceInfoListFactory;
    this.executor = executor;
  }

  public ListenableFuture<CheckRemoteControlEligibilityResponse> checkRemoteControlEligibility(
      CheckRemoteControlEligibilityRequest request,
      Optional<String> username,
      UniverseScope universe) {
    List<DeviceTarget> targets = request.getTargetsList();

    // If there are no targets, return an empty response.
    if (targets.isEmpty()) {
      return immediateFuture(CheckRemoteControlEligibilityResponse.getDefaultInstance());
    }

    // If the username is missing or empty, return a permission denied response.
    if (username.filter(u -> !u.isEmpty()).isEmpty()) {
      return immediateFuture(
          CheckRemoteControlEligibilityResponse.newBuilder()
              .setStatus(EligibilityStatus.BLOCK_ALL_PERMISSION_DENIED)
              .build());
    }

    return Futures.transformAsync(
        labInfoProvider.getLabInfoAsync(createGetLabInfoRequest(request.getHostName()), universe),
        response -> processLabInfoResponse(response, targets, username.get()),
        executor);
  }

  private ListenableFuture<CheckRemoteControlEligibilityResponse> processLabInfoResponse(
      GetLabInfoResponse response, List<DeviceTarget> targets, String username) {
    // Get all devices from the lab info response.
    ImmutableMap<String, DeviceInfo> devices =
        response.getLabQueryResult().getLabView().getLabDataList().stream()
            .flatMap(labData -> labData.getDeviceList().getDeviceInfoList().stream())
            .collect(toImmutableMap(d -> d.getDeviceLocator().getId(), d -> d, (v1, v2) -> v1));

    // Phase 1 (synchronous, zero RPCs): resolve each target locally, run technical eligibility
    // checks, and apply multi-session rules before issuing any async MDB group RPCs.
    ImmutableList<LocalTargetEvaluation> localEvaluations =
        targets.stream()
            .map(target -> evaluateTargetLocally(target, devices, username))
            .collect(toImmutableList());
    ImmutableList<DeviceEligibilityResult> localResults = applyMultiSessionRules(localEvaluations);

    // Phase 2 (async): only resolve proxies, Run as candidates, and testbed sub-device summaries
    // for targets that actually remain eligible after multi-session rules. When no target remains
    // eligible, no RPC is issued.
    ImmutableList<ListenableFuture<DeviceEligibilityResult>> resultFutures =
        IntStream.range(0, targets.size())
            .mapToObj(i -> {
              DeviceEligibilityResult localResult = localResults.get(i);
              if (!localResult.getIsEligible()) {
                return immediateFuture(localResult);
              }
              return enrichEligibleTarget(localEvaluations.get(i));
            })
            .collect(toImmutableList());

    return Futures.transform(
        Futures.allAsList(resultFutures),
        results -> aggregateResults(results, calculateMaxDurationHours(localEvaluations, results)),
        directExecutor());
  }

  /**
   * Decides which of the targets that are eligible on their own can start together.
   *
   * <p>Each device gets its own ACID session URL, but the request has a single proxy type and the
   * multi-device view groups only non-testbed devices. So several devices can start together only
   * when they are AndroidRealDevice and not testbeds. Any other device, such as a testbed, can only
   * be controlled alone. It never starts next to another eligible target, and no target is picked
   * for the user: when no selected device can start with another, nothing starts and the user has
   * to select one of them.
   *
   * <p>The rules look only at the eligible targets:
   *
   * <ul>
   *   <li>At most one eligible target: nothing changes.
   *   <li>Two or more eligible targets: the multi-device capable ones stay eligible and all the
   *       others become ineligible. When none of them is multi-device capable, no target stays
   *       eligible.
   * </ul>
   *
   * <p>A target that becomes ineligible here gets the code {@code DEVICE_TYPE_NOT_SUPPORTED}.
   *
   * @param evaluations the local evaluation of each requested target, in request order
   * @return the final results, in the same order as {@code evaluations}
   */
  private static ImmutableList<DeviceEligibilityResult> applyMultiSessionRules(
      List<LocalTargetEvaluation> evaluations) {
    long eligibleCount =
        evaluations.stream().filter(e -> e.initialResult().getIsEligible()).count();
    if (eligibleCount <= 1) {
      return evaluations.stream()
          .map(LocalTargetEvaluation::initialResult)
          .collect(toImmutableList());
    }

    return evaluations.stream()
        .map(evaluation -> {
          DeviceEligibilityResult result = evaluation.initialResult();
          if (!result.getIsEligible() || evaluation.isMultiDeviceCapable()) {
            return result;
          }
          String reason =
              evaluation.isTestbed() ? REASON_TESTBED_ALONE : REASON_NOT_ANDROID_REAL_DEVICE;
          return ineligibleResult(
              result.getDeviceId(), IneligibilityReasonCode.DEVICE_TYPE_NOT_SUPPORTED, reason);
        })
        .collect(toImmutableList());
  }

  /**
   * Returns the maximum session duration in hours, which is shorter when an eligible target is in a
   * shared pool.
   *
   * <p>Ineligible targets are skipped by the dialog, so they do not shorten the duration of the
   * eligible ones.
   */
  private static int calculateMaxDurationHours(
      List<LocalTargetEvaluation> evaluations, List<DeviceEligibilityResult> results) {
    boolean anyEligibleTargetInSharedPool =
        IntStream.range(0, evaluations.size())
            .anyMatch(i -> results.get(i).getIsEligible() && evaluations.get(i).inSharedPool());
    return anyEligibleTargetInSharedPool
        ? SHARED_POOL_MAX_DURATION_HOURS
        : DEFAULT_MAX_DURATION_HOURS;
  }

  /**
   * Returns whether the device is a shared (MnM) device, whose "pool" dimension contains "shared".
   */
  private static boolean isInSharedPool(ImmutableMap<String, String> dimensions) {
    return dimensions.getOrDefault(DIMENSION_POOL, "").contains(SHARED_POOL_KEYWORD);
  }

  /**
   * What phase 1 learns about one target without any RPC.
   *
   * @param device the device that the target is on; absent when the device or the sub-device was
   *     not found
   * @param subDevices the sub-devices of a testbed target; empty for any other target
   * @param context the input of the eligibility checks; absent when the device or the sub-device
   *     was not found
   * @param initialResult the result of the technical checks, before the multi-session rules
   */
  private record LocalTargetEvaluation(
      Optional<DeviceInfo> device,
      boolean inSharedPool,
      boolean isTestbed,
      boolean isMultiDeviceCapable,
      ImmutableList<SubDeviceInfo> subDevices,
      Optional<RemoteControlEligibilityContext> context,
      DeviceEligibilityResult initialResult) {

    /** Returns the evaluation of a target whose device or sub-device does not exist. */
    static LocalTargetEvaluation notFound(String deviceId, String message) {
      return new LocalTargetEvaluation(
          Optional.empty(),
          /* inSharedPool= */ false,
          /* isTestbed= */ false,
          /* isMultiDeviceCapable= */ false,
          ImmutableList.of(),
          Optional.empty(),
          ineligibleResult(deviceId, IneligibilityReasonCode.DEVICE_NOT_FOUND, message));
    }
  }

  private LocalTargetEvaluation evaluateTargetLocally(
      DeviceTarget target, ImmutableMap<String, DeviceInfo> devices, String username) {
    DeviceInfo device = devices.get(target.getDeviceId());
    if (device == null) {
      return LocalTargetEvaluation.notFound(
          target.getDeviceId(),
          String.format("Device %s not found in Lab Info.", target.getDeviceId()));
    }

    ImmutableMap<String, String> dimensions = DeviceInfoUtil.getDimensions(device);

    if (!target.getSubDeviceId().isEmpty()) {
      return evaluateSubDeviceTargetLocally(
          target.getDeviceId(), target.getSubDeviceId(), device, dimensions, username);
    }

    return evaluateDeviceTargetLocally(device, dimensions, username);
  }

  private LocalTargetEvaluation evaluateSubDeviceTargetLocally(
      String deviceId,
      String subDeviceId,
      DeviceInfo device,
      ImmutableMap<String, String> dimensions,
      String username) {
    Optional<SubDeviceInfo> sub =
        subDeviceInfoListFactory.create(dimensions).stream()
            .filter(s -> s.getId().equals(subDeviceId))
            .findFirst();
    if (sub.isEmpty()) {
      return LocalTargetEvaluation.notFound(
          deviceId, String.format("SubDevice %s of device %s not found.", subDeviceId, deviceId));
    }

    RemoteControlEligibilityContext context = buildSubDeviceContext(device, sub.get(), username);
    RemoteControlEligibilityResult technicalResult =
        remoteControlEligibilityChecker.checkTechnicalEligibility(context);
    return new LocalTargetEvaluation(
        Optional.of(device),
        isInSharedPool(dimensions),
        device.getDeviceFeature().getTypeList().contains(TYPE_TESTBED_DEVICE),
        /* isMultiDeviceCapable= */ false,
        ImmutableList.of(),
        Optional.of(context),
        mapToDeviceProto(subDeviceId, technicalResult));
  }

  private LocalTargetEvaluation evaluateDeviceTargetLocally(
      DeviceInfo device, ImmutableMap<String, String> dimensions, String username) {
    String deviceId = device.getDeviceLocator().getId();
    List<String> types = device.getDeviceFeature().getTypeList();
    boolean isTestbed = types.contains(TYPE_TESTBED_DEVICE);
    boolean isMultiDeviceCapable = types.contains(TYPE_ANDROID_REAL_DEVICE) && !isTestbed;
    // Parse sub-devices once and reuse them for both hasCommSub and sub-device summary enrichment.
    ImmutableList<SubDeviceInfo> subDevices =
        isTestbed ? subDeviceInfoListFactory.create(dimensions) : ImmutableList.of();
    boolean hasCommSub =
        subDevices.stream()
            .anyMatch(sub ->
                sub.getDimensionsList().stream()
                    .anyMatch(d -> d.getName().equals("communication_type")));

    RemoteControlEligibilityContext context =
        RemoteControlEligibilityContext.builder()
            .setIsSubDevice(false)
            .setHasCommSubDevice(hasCommSub)
            .setDeviceStatus(device.getDeviceStatus())
            .setDrivers(ImmutableSet.copyOf(device.getDeviceFeature().getDriverList()))
            .setTypes(ImmutableSet.copyOf(types))
            .setDimensions(dimensions)
            .setUsername(username)
            .setOwnersAndExecutors(ownersAndExecutors(device))
            .build();

    RemoteControlEligibilityResult technicalResult =
        remoteControlEligibilityChecker.checkTechnicalEligibility(context);
    return new LocalTargetEvaluation(
        Optional.of(device),
        isInSharedPool(dimensions),
        isTestbed,
        isMultiDeviceCapable,
        subDevices,
        Optional.of(context),
        mapToDeviceProto(deviceId, technicalResult));
  }

  private ListenableFuture<DeviceEligibilityResult> enrichEligibleTarget(
      LocalTargetEvaluation evaluation) {
    RemoteControlEligibilityContext context = evaluation.context().orElseThrow();
    return Futures.transform(
        remoteControlEligibilityChecker.enrichEligibleResult(context),
        checkerResult -> {
          DeviceEligibilityResult.Builder resultBuilder =
              DeviceEligibilityResult.newBuilder()
                  .setDeviceId(evaluation.initialResult().getDeviceId())
                  .setIsEligible(true)
                  .addAllSupportedProxyTypes(checkerResult.supportedProxyTypes())
                  .addAllRunAsOptions(checkerResult.runAsCandidates());

          // If it's a testbed device with sub-devices, enrich with sub-device results summary.
          // Sub-device summaries only report technical eligibility and ineligibility reason,
          // so skip async Run as candidate resolution and proxy calculation.
          if (!evaluation.subDevices().isEmpty()) {
            DeviceInfo device = evaluation.device().orElseThrow();
            ImmutableList<DeviceEligibilityResult.SubDeviceEligibilityResult> subResults =
                evaluation.subDevices().stream()
                    .map(sub ->
                        mapToSubDeviceProto(
                            sub.getId(),
                            remoteControlEligibilityChecker.checkTechnicalEligibility(
                                buildSubDeviceContext(device, sub, context.username()))))
                    .collect(toImmutableList());
            resultBuilder.addAllSubDeviceResults(subResults);
          }
          return resultBuilder.build();
        },
        directExecutor());
  }

  private static DeviceEligibilityResult ineligibleResult(
      String deviceId, IneligibilityReasonCode code, String message) {
    return DeviceEligibilityResult.newBuilder()
        .setDeviceId(deviceId)
        .setIsEligible(false)
        .setIneligibilityReason(
            DeviceEligibilityResult.IneligibilityReason.newBuilder()
                .setCode(code)
                .setMessage(message))
        .build();
  }

  private static DeviceEligibilityResult mapToDeviceProto(
      String deviceId, RemoteControlEligibilityResult result) {
    DeviceEligibilityResult.Builder builder =
        DeviceEligibilityResult.newBuilder()
            .setDeviceId(deviceId)
            .setIsEligible(result.isEligible());

    createIneligibilityReason(result).ifPresent(builder::setIneligibilityReason);

    return builder.build();
  }

  private static DeviceEligibilityResult.SubDeviceEligibilityResult mapToSubDeviceProto(
      String id, RemoteControlEligibilityResult result) {
    DeviceEligibilityResult.SubDeviceEligibilityResult.Builder builder =
        DeviceEligibilityResult.SubDeviceEligibilityResult.newBuilder()
            .setDeviceId(id)
            .setIsEligible(result.isEligible());

    createIneligibilityReason(result).ifPresent(builder::setIneligibilityReason);

    return builder.build();
  }

  private static Optional<DeviceEligibilityResult.IneligibilityReason> createIneligibilityReason(
      RemoteControlEligibilityResult result) {
    if (result.isEligible()) {
      return Optional.empty();
    }

    return Optional.of(
        DeviceEligibilityResult.IneligibilityReason.newBuilder()
            .setCode(
                result
                    .reasonCode()
                    .orElse(IneligibilityReasonCode.INELIGIBILITY_REASON_CODE_UNSPECIFIED))
            .setMessage(result.reasonMessage().orElse(""))
            .build());
  }

  private static RemoteControlEligibilityContext buildSubDeviceContext(
      DeviceInfo device, SubDeviceInfo sub, String username) {
    return RemoteControlEligibilityContext.builder()
        .setIsSubDevice(true)
        .setUsername(username)
        .setDeviceStatus(device.getDeviceStatus())
        .setDrivers(ImmutableSet.copyOf(device.getDeviceFeature().getDriverList()))
        .setTypes(sub.getTypesList().stream().map(DeviceType::getType).collect(toImmutableSet()))
        .setDimensions(flattenSubDimensions(sub))
        .setOwnersAndExecutors(ownersAndExecutors(device))
        .build();
  }

  private static ImmutableList<String> ownersAndExecutors(DeviceInfo device) {
    return ImmutableList.<String>builder()
        .addAll(device.getDeviceFeature().getOwnerList())
        .addAll(device.getDeviceFeature().getExecutorList())
        .build();
  }

  private static ImmutableMap<String, String> flattenSubDimensions(SubDeviceInfo sub) {
    return sub.getDimensionsList().stream()
        .collect(
            toImmutableMap(DeviceDimension::getName, DeviceDimension::getValue, (v1, v2) -> v1));
  }

  /**
   * Builds the response from the per-target results.
   *
   * <p>The status is decided in this order:
   *
   * <ol>
   *   <li>{@code BLOCK_DEVICES_INELIGIBLE} when no target is eligible.
   *   <li>{@code BLOCK_NO_COMMON_PROXY} when the eligible targets share no proxy type.
   *   <li>{@code READY} otherwise. Ineligible targets stay in the results so the dialog can show
   *       them as skipped, and the session options cover the eligible targets only.
   * </ol>
   *
   * @param results the eligibility results of all targets; never empty
   * @param maxDurationHours the maximum session duration for the eligible targets
   */
  private static CheckRemoteControlEligibilityResponse aggregateResults(
      List<DeviceEligibilityResult> results, int maxDurationHours) {
    CheckRemoteControlEligibilityResponse.Builder responseBuilder =
        CheckRemoteControlEligibilityResponse.newBuilder().addAllResults(results);

    // Block only when no selected device is eligible; partial eligibility proceeds to READY so
    // the dialog can show skipped devices and start sessions on the eligible ones.
    ImmutableList<DeviceEligibilityResult> eligibleResults =
        results.stream().filter(DeviceEligibilityResult::getIsEligible).collect(toImmutableList());
    if (eligibleResults.isEmpty()) {
      return responseBuilder.setStatus(EligibilityStatus.BLOCK_DEVICES_INELIGIBLE).build();
    }

    ImmutableSet<DeviceProxyType> commonProxies =
        intersectAll(
            eligibleResults.stream().map(DeviceEligibilityResult::getSupportedProxyTypesList));
    if (commonProxies.isEmpty()) {
      return responseBuilder.setStatus(EligibilityStatus.BLOCK_NO_COMMON_PROXY).build();
    }

    // The Run as candidates that every eligible target has. With one eligible target, these are
    // its own candidates.
    ImmutableList<RunAsCandidate> commonRunAsCandidates = intersectRunAsCandidates(eligibleResults);

    return responseBuilder
        .setStatus(EligibilityStatus.READY)
        .setSessionOptions(
            SessionOptions.newBuilder()
                .addAllCommonProxyTypes(commonProxies)
                .addAllCommonRunAsOptions(commonRunAsCandidates)
                .setMaxDurationHours(maxDurationHours)
                .build())
        .build();
  }

  /**
   * Returns the Run as candidates that every result has, in the order of the first result.
   *
   * <p>Candidates are compared by name: for one caller, a name always has the same type and
   * tooltip.
   *
   * @param results the eligible results; never empty
   */
  private static ImmutableList<RunAsCandidate> intersectRunAsCandidates(
      List<DeviceEligibilityResult> results) {
    ImmutableSet<String> commonNames =
        intersectAll(results.stream().map(result -> getNames(result.getRunAsOptionsList())));
    return results.get(0).getRunAsOptionsList().stream()
        .filter(candidate -> commonNames.contains(candidate.getName()))
        .collect(toImmutableList());
  }

  /** Returns the names of the candidates, in the same order. */
  private static ImmutableList<String> getNames(List<RunAsCandidate> candidates) {
    return candidates.stream().map(RunAsCandidate::getName).collect(toImmutableList());
  }

  /** Returns the elements that every collection contains, in the order of the first one. */
  private static <T> ImmutableSet<T> intersectAll(Stream<? extends Collection<T>> collections) {
    return collections
        .<Set<T>>map(ImmutableSet::copyOf)
        .reduce(Sets::intersection)
        .map(ImmutableSet::copyOf)
        .orElse(ImmutableSet.of());
  }

  private static GetLabInfoRequest createGetLabInfoRequest(String hostName) {
    return GetLabInfoRequest.newBuilder()
        .setLabQuery(LabQuery.newBuilder().setFilter(createLabQueryFilter(hostName)))
        .build();
  }

  private static LabQuery.Filter createLabQueryFilter(String hostName) {
    return LabQuery.Filter.newBuilder()
        .setLabFilter(
            FilterProto.LabFilter.newBuilder()
                .addLabMatchCondition(
                    FilterProto.LabFilter.LabMatchCondition.newBuilder()
                        .setLabHostNameMatchCondition(
                            FilterProto.LabFilter.LabMatchCondition.LabHostNameMatchCondition
                                .newBuilder()
                                .setCondition(
                                    FilterProto.StringMatchCondition.newBuilder()
                                        .setInclude(
                                            FilterProto.StringMatchCondition.Include.newBuilder()
                                                .addExpected(hostName))))))
        .build();
  }
}
