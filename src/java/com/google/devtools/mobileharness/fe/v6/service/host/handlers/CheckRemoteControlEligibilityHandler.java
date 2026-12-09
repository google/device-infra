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

  private static final String DIMENSION_COMMUNICATION_TYPE = "communication_type";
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
        response ->
            processLabInfoResponse(
                response, targets, username.get(), request.getAllowPartialEligibility()),
        executor);
  }

  private ListenableFuture<CheckRemoteControlEligibilityResponse> processLabInfoResponse(
      GetLabInfoResponse response,
      List<DeviceTarget> targets,
      String username,
      boolean allowPartialEligibility) {
    // Get all devices from the lab info response.
    ImmutableMap<String, DeviceInfo> devices =
        response.getLabQueryResult().getLabView().getLabDataList().stream()
            .flatMap(labData -> labData.getDeviceList().getDeviceInfoList().stream())
            .collect(toImmutableMap(d -> d.getDeviceLocator().getId(), d -> d, (v1, v2) -> v1));

    // 1. Check each target independently before deciding which eligible targets can start together.
    ImmutableList<ListenableFuture<DeviceEligibilityResult>> resultFutures =
        targets.stream()
            .map(target -> resolveTarget(target, devices, username))
            .collect(toImmutableList());

    return Futures.transform(
        Futures.allAsList(resultFutures),
        singleTargetResults -> {
          // 2. Apply multi-session rules across targets that passed individual checks.
          ImmutableList<DeviceEligibilityResult> results =
              applyMultiSessionRules(targets, singleTargetResults, devices);
          // 3. Compute max duration strictly from targets that remain eligible.
          int maxDurationHours = calculateMaxDurationHours(targets, results, devices);
          // 4. Aggregate final status and shared session options.
          return aggregateResults(results, maxDurationHours, allowPartialEligibility);
        },
        executor);
  }

  /**
   * Decides which individually eligible targets can start together in one request.
   *
   * <ul>
   *   <li>0 or 1 eligible target: unchanged (a single testbed or non-Android device can start even
   *       when selected alongside ineligible devices).
   *   <li>2+ eligible targets: only multi-device capable targets stay eligible; the rest become
   *       ineligible with {@code DEVICE_TYPE_NOT_SUPPORTED}. If none stays eligible (e.g., two
   *       testbeds), {@link #aggregateResults} blocks the request so the user picks one.
   * </ul>
   */
  private static ImmutableList<DeviceEligibilityResult> applyMultiSessionRules(
      List<DeviceTarget> targets,
      List<DeviceEligibilityResult> results,
      ImmutableMap<String, DeviceInfo> devices) {
    long eligibleCount = results.stream().filter(DeviceEligibilityResult::getIsEligible).count();
    if (eligibleCount <= 1) {
      return ImmutableList.copyOf(results);
    }

    return IntStream.range(0, targets.size())
        .mapToObj(i -> {
          DeviceEligibilityResult result = results.get(i);
          if (!result.getIsEligible()) {
            return result;
          }
          DeviceTarget target = targets.get(i);
          // Eligible targets are guaranteed to exist in `devices`.
          DeviceInfo device = devices.get(target.getDeviceId());
          if (isMultiDeviceCapable(target, device)) {
            return result;
          }
          String reason = isTestbed(device) ? REASON_TESTBED_ALONE : REASON_NOT_ANDROID_REAL_DEVICE;
          return ineligibleResult(
              result.getDeviceId(), IneligibilityReasonCode.DEVICE_TYPE_NOT_SUPPORTED, reason);
        })
        .collect(toImmutableList());
  }

  /**
   * Returns whether a target can participate in a multi-device session: only top-level
   * AndroidRealDevice (non-testbed) targets are supported together.
   */
  private static boolean isMultiDeviceCapable(DeviceTarget target, DeviceInfo device) {
    return target.getSubDeviceId().isEmpty()
        && !isTestbed(device)
        && device.getDeviceFeature().getTypeList().contains(TYPE_ANDROID_REAL_DEVICE);
  }

  private static boolean isTestbed(DeviceInfo device) {
    return device.getDeviceFeature().getTypeList().contains(TYPE_TESTBED_DEVICE);
  }

  /**
   * Returns the maximum session duration in hours: 3 if any eligible target is in a shared pool
   * ("pool" dimension contains "shared"), otherwise 12. Skipped/ineligible targets are ignored.
   */
  private static int calculateMaxDurationHours(
      List<DeviceTarget> targets,
      List<DeviceEligibilityResult> results,
      ImmutableMap<String, DeviceInfo> devices) {
    boolean anyEligibleTargetInSharedPool =
        IntStream.range(0, targets.size())
            .filter(i -> results.get(i).getIsEligible())
            .mapToObj(i -> devices.get(targets.get(i).getDeviceId()))
            .map(DeviceInfoUtil::getDimensions)
            .anyMatch(dims -> dims.getOrDefault(DIMENSION_POOL, "").contains(SHARED_POOL_KEYWORD));
    return anyEligibleTargetInSharedPool
        ? SHARED_POOL_MAX_DURATION_HOURS
        : DEFAULT_MAX_DURATION_HOURS;
  }

  private ListenableFuture<DeviceEligibilityResult> resolveTarget(
      DeviceTarget target, ImmutableMap<String, DeviceInfo> devices, String username) {
    DeviceInfo device = devices.get(target.getDeviceId());
    if (device == null) {
      return immediateFuture(
          ineligibleResult(
              target.getDeviceId(),
              IneligibilityReasonCode.DEVICE_NOT_FOUND,
              String.format("Device %s not found in Lab Info.", target.getDeviceId())));
    }

    ImmutableMap<String, String> dimensions = DeviceInfoUtil.getDimensions(device);

    if (!target.getSubDeviceId().isEmpty()) {
      return resolveSubDeviceTarget(
          target.getDeviceId(), target.getSubDeviceId(), device, dimensions, username);
    }

    return resolveDeviceTarget(device, dimensions, username);
  }

  private ListenableFuture<DeviceEligibilityResult> resolveSubDeviceTarget(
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
      return immediateFuture(
          ineligibleResult(
              deviceId,
              IneligibilityReasonCode.DEVICE_NOT_FOUND,
              String.format("SubDevice %s of device %s not found.", subDeviceId, deviceId)));
    }

    return Futures.transform(
        remoteControlEligibilityChecker.checkEligibility(
            buildSubDeviceContext(device, sub.get(), username)),
        result -> mapToDeviceProto(subDeviceId, result),
        directExecutor());
  }

  private ListenableFuture<DeviceEligibilityResult> resolveDeviceTarget(
      DeviceInfo device, ImmutableMap<String, String> dimensions, String username) {
    String deviceId = device.getDeviceLocator().getId();
    boolean isTestbed = isTestbed(device);
    // Parse sub-devices once and reuse them for both hasCommSub and sub-device summary enrichment.
    ImmutableList<SubDeviceInfo> subDevices =
        isTestbed ? subDeviceInfoListFactory.create(dimensions) : ImmutableList.of();
    boolean hasCommSub =
        subDevices.stream()
            .anyMatch(sub ->
                sub.getDimensionsList().stream()
                    .anyMatch(d -> d.getName().equals(DIMENSION_COMMUNICATION_TYPE)));

    RemoteControlEligibilityContext context =
        RemoteControlEligibilityContext.builder()
            .setIsSubDevice(false)
            .setHasCommSubDevice(hasCommSub)
            .setDeviceStatus(device.getDeviceStatus())
            .setDrivers(ImmutableSet.copyOf(device.getDeviceFeature().getDriverList()))
            .setTypes(ImmutableSet.copyOf(device.getDeviceFeature().getTypeList()))
            .setDimensions(dimensions)
            .setUsername(username)
            .setOwnersAndExecutors(ownersAndExecutors(device))
            .build();

    return Futures.transform(
        remoteControlEligibilityChecker.checkEligibility(context),
        result -> {
          DeviceEligibilityResult.Builder resultBuilder =
              mapToDeviceProto(deviceId, result).toBuilder();
          // If it's an eligible testbed device with sub-devices, enrich with sub-device results
          // summary. Sub-device summaries only report technical eligibility and ineligibility
          // reason, so skip async Run as candidate resolution and proxy calculation.
          if (result.isEligible() && !subDevices.isEmpty()) {
            ImmutableList<DeviceEligibilityResult.SubDeviceEligibilityResult> subResults =
                subDevices.stream()
                    .map(sub ->
                        mapToSubDeviceProto(
                            sub.getId(),
                            remoteControlEligibilityChecker.checkTechnicalEligibility(
                                buildSubDeviceContext(device, sub, username))))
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

  @SuppressWarnings("deprecation") // Dual-populate deprecated run_as_candidates for old FE.
  private static DeviceEligibilityResult mapToDeviceProto(
      String deviceId, RemoteControlEligibilityResult result) {
    DeviceEligibilityResult.Builder builder =
        DeviceEligibilityResult.newBuilder()
            .setDeviceId(deviceId)
            .setIsEligible(result.isEligible())
            .addAllSupportedProxyTypes(result.supportedProxyTypes())
            .addAllRunAsOptions(result.runAsCandidates())
            .addAllRunAsCandidates(candidateNames(result.runAsCandidates()));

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
   *   <li>{@code BLOCK_DEVICES_INELIGIBLE} when no target is eligible, or when {@code
   *       allowPartialEligibility} is false and any target is ineligible.
   *   <li>{@code BLOCK_NO_COMMON_PROXY} when the eligible targets share no proxy type.
   *   <li>{@code READY} otherwise. When {@code allowPartialEligibility} is true, ineligible targets
   *       stay in the results so the dialog can show them as skipped, and the session options cover
   *       the eligible targets only.
   * </ol>
   *
   * @param results the eligibility results of all targets; never empty
   * @param maxDurationHours the maximum session duration for the eligible targets
   * @param allowPartialEligibility whether partial-eligibility selections may proceed to READY
   */
  @SuppressWarnings("deprecation") // Dual-populate deprecated common_run_as_candidates for old FE.
  private static CheckRemoteControlEligibilityResponse aggregateResults(
      List<DeviceEligibilityResult> results,
      int maxDurationHours,
      boolean allowPartialEligibility) {
    CheckRemoteControlEligibilityResponse.Builder responseBuilder =
        CheckRemoteControlEligibilityResponse.newBuilder().addAllResults(results);

    boolean anyIneligible = results.stream().anyMatch(r -> !r.getIsEligible());
    ImmutableList<DeviceEligibilityResult> eligibleResults =
        results.stream().filter(DeviceEligibilityResult::getIsEligible).collect(toImmutableList());
    if (eligibleResults.isEmpty() || (!allowPartialEligibility && anyIneligible)) {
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
                .addAllCommonRunAsCandidates(candidateNames(commonRunAsCandidates))
                .setMaxDurationHours(maxDurationHours)
                .build())
        .build();
  }

  private static ImmutableList<String> candidateNames(List<RunAsCandidate> candidates) {
    return candidates.stream().map(RunAsCandidate::getName).collect(toImmutableList());
  }

  /**
   * Returns the Run as candidates shared by every eligible result, preserving the order of the
   * first eligible result (caller first, then MDB groups).
   */
  private static ImmutableList<RunAsCandidate> intersectRunAsCandidates(
      List<DeviceEligibilityResult> results) {
    ImmutableSet<String> commonNames =
        intersectAll(
            results.stream()
                .map(result ->
                    result.getRunAsOptionsList().stream()
                        .map(RunAsCandidate::getName)
                        .collect(toImmutableList())));
    return results.get(0).getRunAsOptionsList().stream()
        .filter(candidate -> commonNames.contains(candidate.getName()))
        .collect(toImmutableList());
  }

  /** Returns the elements present in every collection, preserving iteration order of the first. */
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
