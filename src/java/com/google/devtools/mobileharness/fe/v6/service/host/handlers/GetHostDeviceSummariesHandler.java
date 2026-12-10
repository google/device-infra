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
import static java.util.stream.Collectors.joining;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;
import com.google.common.util.concurrent.Futures;
import com.google.common.util.concurrent.ListenableFuture;
import com.google.common.util.concurrent.ListeningExecutorService;
import com.google.devtools.mobileharness.api.query.proto.FilterProto;
import com.google.devtools.mobileharness.api.query.proto.LabQueryProto.DeviceInfo;
import com.google.devtools.mobileharness.api.query.proto.LabQueryProto.LabQuery;
import com.google.devtools.mobileharness.fe.v6.service.device.handlers.DeviceActionsBuilder;
import com.google.devtools.mobileharness.fe.v6.service.device.handlers.HealthAndActivityBuilder;
import com.google.devtools.mobileharness.fe.v6.service.proto.common.DeviceDimension;
import com.google.devtools.mobileharness.fe.v6.service.proto.device.DeviceActions;
import com.google.devtools.mobileharness.fe.v6.service.proto.device.DeviceType;
import com.google.devtools.mobileharness.fe.v6.service.proto.device.HealthAndActivityInfo;
import com.google.devtools.mobileharness.fe.v6.service.proto.device.RemoteControlInfo;
import com.google.devtools.mobileharness.fe.v6.service.proto.host.DeviceHealthState;
import com.google.devtools.mobileharness.fe.v6.service.proto.host.DeviceSummary;
import com.google.devtools.mobileharness.fe.v6.service.proto.host.GetHostDeviceSummariesRequest;
import com.google.devtools.mobileharness.fe.v6.service.proto.host.GetHostDeviceSummariesResponse;
import com.google.devtools.mobileharness.fe.v6.service.shared.DeviceInfoUtil;
import com.google.devtools.mobileharness.fe.v6.service.shared.SubDeviceInfoListFactory;
import com.google.devtools.mobileharness.fe.v6.service.shared.providers.LabInfoProvider;
import com.google.devtools.mobileharness.fe.v6.service.shared.remotecontrol.RemoteControlEligibilityChecker;
import com.google.devtools.mobileharness.fe.v6.service.shared.remotecontrol.RemoteControlEligibilityContext;
import com.google.devtools.mobileharness.fe.v6.service.shared.remotecontrol.RemoteControlEligibilityResult;
import com.google.devtools.mobileharness.fe.v6.service.util.UniverseScope;
import com.google.devtools.mobileharness.shared.labinfo.proto.LabInfoServiceProto.GetLabInfoRequest;
import com.google.devtools.mobileharness.shared.labinfo.proto.LabInfoServiceProto.GetLabInfoResponse;
import com.google.protobuf.FieldMask;
import javax.inject.Inject;
import javax.inject.Singleton;

/** Handler for the GetHostDeviceSummaries RPC. */
@Singleton
public final class GetHostDeviceSummariesHandler {

  private static final String DIMENSION_LABEL = "label";
  private static final String DIMENSION_MODEL = "model";

  private final LabInfoProvider labInfoProvider;
  private final HealthAndActivityBuilder healthAndActivityBuilder;
  private final SubDeviceInfoListFactory subDeviceInfoListFactory;
  private final RemoteControlEligibilityChecker remoteControlEligibilityChecker;
  private final DeviceActionsBuilder deviceActionsBuilder;
  private final DeviceHealthBreakdownBuilder deviceHealthBreakdownBuilder;
  private final DeviceSummaryCustomizer deviceSummaryCustomizer;
  private final ListeningExecutorService executor;

  @Inject
  GetHostDeviceSummariesHandler(
      LabInfoProvider labInfoProvider,
      HealthAndActivityBuilder healthAndActivityBuilder,
      SubDeviceInfoListFactory subDeviceInfoListFactory,
      RemoteControlEligibilityChecker remoteControlEligibilityChecker,
      DeviceActionsBuilder deviceActionsBuilder,
      DeviceHealthBreakdownBuilder deviceHealthBreakdownBuilder,
      DeviceSummaryCustomizer deviceSummaryCustomizer,
      ListeningExecutorService executor) {
    this.labInfoProvider = labInfoProvider;
    this.healthAndActivityBuilder = healthAndActivityBuilder;
    this.subDeviceInfoListFactory = subDeviceInfoListFactory;
    this.remoteControlEligibilityChecker = remoteControlEligibilityChecker;
    this.deviceActionsBuilder = deviceActionsBuilder;
    this.deviceHealthBreakdownBuilder = deviceHealthBreakdownBuilder;
    this.deviceSummaryCustomizer = deviceSummaryCustomizer;
    this.executor = executor;
  }

  /** Gets host device summaries. */
  public ListenableFuture<GetHostDeviceSummariesResponse> getHostDeviceSummaries(
      GetHostDeviceSummariesRequest request, UniverseScope universe) {

    GetLabInfoRequest getLabInfoRequest = createGetLabInfoRequest(request.getHostName());
    return Futures.transform(
        labInfoProvider.getLabInfoAsync(getLabInfoRequest, universe),
        response -> processLabInfoResponse(response, universe),
        executor);
  }

  private GetHostDeviceSummariesResponse processLabInfoResponse(
      GetLabInfoResponse response, UniverseScope universe) {
    ImmutableList<DeviceInfo> deviceInfos =
        response.getLabQueryResult().getLabView().getLabDataList().stream()
            .flatMap(labData -> labData.getDeviceList().getDeviceInfoList().stream())
            .collect(toImmutableList());
    ImmutableList<DeviceSummary> deviceSummaries =
        deviceInfos.stream()
            .map(deviceInfo -> createDeviceSummary(deviceInfo, universe))
            .collect(toImmutableList());
    return GetHostDeviceSummariesResponse.newBuilder()
        .addAllDeviceSummaries(deviceSummaries)
        .setHealthBreakdown(deviceHealthBreakdownBuilder.build(deviceInfos))
        .build();
  }

  private DeviceSummary createDeviceSummary(DeviceInfo deviceInfo, UniverseScope universe) {
    HealthAndActivityInfo healthAndActivityInfo =
        healthAndActivityBuilder.buildHealthAndActivityInfoWithoutRunningTest(deviceInfo);

    ImmutableMap<String, String> dimensions = DeviceInfoUtil.getDimensions(deviceInfo);

    String requiredDims =
        deviceInfo.getDeviceFeature().getCompositeDimension().getRequiredDimensionList().stream()
            .map(d -> d.getName() + ":" + d.getValue())
            .collect(joining(", "));

    DeviceSummary.Builder deviceSummaryBuilder =
        DeviceSummary.newBuilder()
            .setId(deviceInfo.getDeviceLocator().getId())
            .setHealthState(
                DeviceHealthState.newBuilder()
                    .setHealth(healthAndActivityInfo.getState())
                    .setTitle(healthAndActivityInfo.getTitle())
                    .setTooltip(healthAndActivityInfo.getSubtitle()))
            .addAllTypes(healthAndActivityInfo.getDeviceTypesList())
            .setDeviceStatus(healthAndActivityInfo.getDeviceStatus())
            .setLabel(dimensions.getOrDefault(DIMENSION_LABEL, ""))
            .setRequiredDims(requiredDims)
            .setModel(dimensions.getOrDefault(DIMENSION_MODEL, ""))
            .setVersion(DeviceInfoUtil.getVersion(dimensions))
            .setActions(createDeviceActions(deviceInfo, universe))
            .setHasDeviceError(healthAndActivityInfo.getHasDeviceError());

    // The fields only some deployments show, e.g. the standalone ATS legacy host page's columns.
    deviceSummaryCustomizer.customize(deviceInfo, deviceSummaryBuilder);

    // If it is a testbed device, decode sub-device information.
    boolean isTestbed = deviceInfo.getDeviceFeature().getTypeList().contains("TestbedDevice");
    if (isTestbed) {
      deviceSummaryBuilder.addAllSubDevices(
          subDeviceInfoListFactory.create(dimensions).stream()
              .map(subDeviceInfo -> {
                RemoteControlEligibilityContext context =
                    RemoteControlEligibilityContext.builder()
                        .setIsSubDevice(true)
                        .setDeviceStatus(deviceInfo.getDeviceStatus())
                        .setDrivers(
                            ImmutableSet.copyOf(deviceInfo.getDeviceFeature().getDriverList()))
                        .setTypes(
                            subDeviceInfo.getTypesList().stream()
                                .map(DeviceType::getType)
                                .collect(toImmutableSet()))
                        .setDimensions(
                            subDeviceInfo.getDimensionsList().stream()
                                .collect(
                                    toImmutableMap(
                                        DeviceDimension::getName,
                                        DeviceDimension::getValue,
                                        (v1, v2) -> v1)))
                        .build();

                RemoteControlEligibilityResult result =
                    remoteControlEligibilityChecker.checkTechnicalEligibility(context);

                RemoteControlInfo remoteControlInfo =
                    RemoteControlInfo.newBuilder()
                        .setIsSupported(result.isEligible())
                        .setUnsupportedReason(result.reasonMessage().orElse(""))
                        .build();

                return subDeviceInfo.toBuilder().setRemoteControl(remoteControlInfo).build();
              })
              .collect(toImmutableList()));
    }

    return deviceSummaryBuilder.build();
  }

  private DeviceActions createDeviceActions(DeviceInfo deviceInfo, UniverseScope universe) {
    return deviceActionsBuilder.buildDeviceActions(deviceInfo, universe);
  }

  /** Creates a {@link GetLabInfoRequest} to filter labs by host name. */
  private static GetLabInfoRequest createGetLabInfoRequest(String hostName) {
    return GetLabInfoRequest.newBuilder()
        .setLabQuery(
            LabQuery.newBuilder()
                .setFilter(createLabQueryFilter(hostName))
                .setMask(
                    LabQuery.Mask.newBuilder()
                        .setLabInfoMask(
                            LabQuery.Mask.LabInfoMask.newBuilder()
                                .setFieldMask(FieldMask.getDefaultInstance()))))
        .build();
  }

  /** Creates a {@link LabQuery.Filter} to filter labs by host name. */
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
