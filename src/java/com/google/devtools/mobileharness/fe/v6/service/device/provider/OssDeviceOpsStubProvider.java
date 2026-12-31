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

package com.google.devtools.mobileharness.fe.v6.service.device.provider;

import static com.google.common.util.concurrent.Futures.immediateFailedFuture;

import com.google.common.annotations.VisibleForTesting;
import com.google.common.flogger.FluentLogger;
import com.google.common.util.concurrent.Futures;
import com.google.common.util.concurrent.ListenableFuture;
import com.google.common.util.concurrent.ListeningExecutorService;
import com.google.devtools.mobileharness.api.model.proto.Lab.LabLocator;
import com.google.devtools.mobileharness.api.model.proto.Lab.PortType;
import com.google.devtools.mobileharness.api.query.proto.FilterProto.LabFilter;
import com.google.devtools.mobileharness.api.query.proto.FilterProto.StringMatchCondition;
import com.google.devtools.mobileharness.api.query.proto.LabQueryProto.LabData;
import com.google.devtools.mobileharness.api.query.proto.LabQueryProto.LabInfo;
import com.google.devtools.mobileharness.api.query.proto.LabQueryProto.LabQuery;
import com.google.devtools.mobileharness.fe.v6.service.errors.FeServiceException;
import com.google.devtools.mobileharness.fe.v6.service.shared.providers.LabInfoProvider;
import com.google.devtools.mobileharness.fe.v6.service.util.UniverseScope;
import com.google.devtools.mobileharness.infra.client.api.util.stub.StubUtils;
import com.google.devtools.mobileharness.infra.lab.rpc.stub.DeviceOpsStub;
import com.google.devtools.mobileharness.infra.lab.rpc.stub.grpc.DeviceOpsGrpcStub;
import com.google.devtools.mobileharness.shared.labinfo.proto.LabInfoServiceProto.GetLabInfoRequest;
import com.google.devtools.mobileharness.shared.labinfo.proto.LabInfoServiceProto.GetLabInfoResponse;
import com.google.devtools.mobileharness.shared.util.comm.stub.ChannelManager;
import com.google.devtools.mobileharness.shared.util.comm.stub.ManagedChannelSupplier;
import com.google.protobuf.FieldMask;
import io.grpc.ManagedChannel;
import java.util.function.Function;
import javax.inject.Inject;
import javax.inject.Singleton;

/** OSS/ATS gRPC implementation of {@link DeviceOpsStubProvider}. */
@Singleton
public final class OssDeviceOpsStubProvider implements DeviceOpsStubProvider {

  private static final FluentLogger logger = FluentLogger.forEnclosingClass();

  private static final FieldMask LAB_LOCATOR_MASK =
      FieldMask.newBuilder().addPaths("lab_locator").addPaths("lab_server_setting").build();

  private final LabInfoProvider labInfoProvider;
  private final ListeningExecutorService executor;
  private final ChannelManager channelManager;
  private final Function<String, ? extends ManagedChannel> managedChannelSupplier;

  @Inject
  OssDeviceOpsStubProvider(LabInfoProvider labInfoProvider, ListeningExecutorService executor) {
    this(
        labInfoProvider,
        executor,
        ChannelManager.getInstance(),
        ManagedChannelSupplier.getInstance());
  }

  @VisibleForTesting
  OssDeviceOpsStubProvider(
      LabInfoProvider labInfoProvider,
      ListeningExecutorService executor,
      ChannelManager channelManager,
      Function<String, ? extends ManagedChannel> managedChannelSupplier) {
    this.labInfoProvider = labInfoProvider;
    this.executor = executor;
    this.channelManager = channelManager;
    this.managedChannelSupplier = managedChannelSupplier;
  }

  @Override
  public DeviceOpsStub createStub(String hostName, UniverseScope universe) {
    throw new UnsupportedOperationException(
        "Use createStubAsync or createStub(LabLocator, UniverseScope) in OSS.");
  }

  @Override
  public DeviceOpsStub createStub(LabLocator labLocator, UniverseScope universe) {
    if (!(universe instanceof UniverseScope.SelfUniverse)) {
      throw new UnsupportedOperationException("Unsupported universe: " + universe);
    }
    if (!hasGrpcPort(labLocator)) {
      throw FeServiceException.failedPrecondition(
          String.format("Lab server %s does not advertise a gRPC port.", labLocator.getHostName()));
    }
    String target = StubUtils.getLabServerGrpcTarget(labLocator);
    logger.atFine().log(
        "Creating OSS DeviceOpsGrpcStub for host %s targeting %s",
        labLocator.getHostName(), target);
    return channelManager.createStub(
        target, () -> managedChannelSupplier.apply(target), DeviceOpsGrpcStub::new);
  }

  @Override
  public ListenableFuture<DeviceOpsStub> createStubAsync(String hostName, UniverseScope universe) {
    if (!(universe instanceof UniverseScope.SelfUniverse)) {
      return immediateFailedFuture(
          new UnsupportedOperationException("Unsupported universe: " + universe));
    }
    if (hostName == null || hostName.isBlank()) {
      return immediateFailedFuture(
          FeServiceException.invalidArgument("Host name must not be empty."));
    }
    return Futures.transform(
        labInfoProvider.getLabInfoAsync(createGetLabInfoRequest(hostName), universe),
        response -> createStubFromLabInfoResponse(response, hostName, universe),
        executor);
  }

  private DeviceOpsStub createStubFromLabInfoResponse(
      GetLabInfoResponse response, String hostName, UniverseScope universe) {
    LabInfo labInfo =
        response.getLabQueryResult().getLabView().getLabDataList().stream()
            .map(LabData::getLabInfo)
            .filter(info -> hostName.equals(info.getLabLocator().getHostName()))
            .findFirst()
            .orElseThrow(() -> FeServiceException.notFound("Host not found: " + hostName));
    LabLocator labLocator = mergeServerSettingPortsIfNeeded(labInfo);
    return createStub(labLocator, universe);
  }

  private static LabLocator mergeServerSettingPortsIfNeeded(LabInfo labInfo) {
    LabLocator labLocator = labInfo.getLabLocator();
    if (hasGrpcPort(labLocator) || labInfo.getLabServerSetting().getPortList().isEmpty()) {
      return labLocator;
    }
    return labLocator.toBuilder().addAllPort(labInfo.getLabServerSetting().getPortList()).build();
  }

  private static boolean hasGrpcPort(LabLocator labLocator) {
    return labLocator.getPortList().stream()
        .anyMatch(port -> port.getType() == PortType.LAB_SERVER_GRPC && port.getNum() > 0);
  }

  private static GetLabInfoRequest createGetLabInfoRequest(String hostName) {
    return GetLabInfoRequest.newBuilder()
        .setLabQuery(
            LabQuery.newBuilder()
                .setFilter(
                    LabQuery.Filter.newBuilder()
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
                                                            StringMatchCondition.Include
                                                                .newBuilder()
                                                                .addExpected(hostName)))))))
                .setMask(
                    LabQuery.Mask.newBuilder()
                        .setLabInfoMask(
                            LabQuery.Mask.LabInfoMask.newBuilder().setFieldMask(LAB_LOCATOR_MASK))
                        .setDeviceInfoMask(
                            LabQuery.Mask.DeviceInfoMask.newBuilder()
                                .setFieldMask(FieldMask.getDefaultInstance())))
                .setLabViewRequest(LabQuery.LabViewRequest.getDefaultInstance()))
        .build();
  }
}
