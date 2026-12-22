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

package com.google.devtools.mobileharness.infra.client.api.mode.ats;

import static com.google.common.truth.Truth.assertThat;
import static com.google.common.truth.extensions.proto.ProtoTruth.assertThat;
import static com.google.common.util.concurrent.MoreExecutors.directExecutor;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableListMultimap;
import com.google.common.collect.ImmutableMap;
import com.google.common.net.InetAddresses;
import com.google.devtools.mobileharness.api.model.proto.Device.DeviceCompositeDimension;
import com.google.devtools.mobileharness.api.model.proto.Device.DeviceCondition;
import com.google.devtools.mobileharness.api.model.proto.Device.DeviceDimension;
import com.google.devtools.mobileharness.api.model.proto.Device.DeviceFeature;
import com.google.devtools.mobileharness.api.model.proto.Device.DeviceLocator;
import com.google.devtools.mobileharness.api.model.proto.Device.DeviceStatus;
import com.google.devtools.mobileharness.api.model.proto.Device.TempDimension;
import com.google.devtools.mobileharness.api.model.proto.Lab.HostProperties;
import com.google.devtools.mobileharness.api.model.proto.Lab.HostProperty;
import com.google.devtools.mobileharness.api.model.proto.Lab.LabLocator;
import com.google.devtools.mobileharness.api.model.proto.Lab.LabPort;
import com.google.devtools.mobileharness.api.model.proto.Lab.LabServerFeature;
import com.google.devtools.mobileharness.api.model.proto.Lab.LabServerSetting;
import com.google.devtools.mobileharness.api.model.proto.Lab.LabStatus;
import com.google.devtools.mobileharness.api.model.proto.Lab.PortType;
import com.google.devtools.mobileharness.api.query.proto.FilterProto.DeviceFilter;
import com.google.devtools.mobileharness.api.query.proto.FilterProto.DeviceFilter.DeviceMatchCondition;
import com.google.devtools.mobileharness.api.query.proto.FilterProto.DeviceFilter.DeviceMatchCondition.DecoratorMatchCondition;
import com.google.devtools.mobileharness.api.query.proto.FilterProto.DeviceFilter.DeviceMatchCondition.DeviceUuidMatchCondition;
import com.google.devtools.mobileharness.api.query.proto.FilterProto.DeviceFilter.DeviceMatchCondition.DimensionMatchCondition;
import com.google.devtools.mobileharness.api.query.proto.FilterProto.DeviceFilter.DeviceMatchCondition.DriverMatchCondition;
import com.google.devtools.mobileharness.api.query.proto.FilterProto.DeviceFilter.DeviceMatchCondition.OwnerMatchCondition;
import com.google.devtools.mobileharness.api.query.proto.FilterProto.DeviceFilter.DeviceMatchCondition.StatusMatchCondition;
import com.google.devtools.mobileharness.api.query.proto.FilterProto.DeviceFilter.DeviceMatchCondition.TypeMatchCondition;
import com.google.devtools.mobileharness.api.query.proto.FilterProto.IntegerMatch;
import com.google.devtools.mobileharness.api.query.proto.FilterProto.IntegerMatch.Equal;
import com.google.devtools.mobileharness.api.query.proto.FilterProto.LabFilter;
import com.google.devtools.mobileharness.api.query.proto.FilterProto.LabFilter.LabMatchCondition;
import com.google.devtools.mobileharness.api.query.proto.FilterProto.LabFilter.LabMatchCondition.LabHostNameMatchCondition;
import com.google.devtools.mobileharness.api.query.proto.FilterProto.LabFilter.LabMatchCondition.PropertyMatchCondition;
import com.google.devtools.mobileharness.api.query.proto.FilterProto.StringListMatchCondition;
import com.google.devtools.mobileharness.api.query.proto.FilterProto.StringListMatchCondition.AnyMatch;
import com.google.devtools.mobileharness.api.query.proto.FilterProto.StringListMatchCondition.NoneMatch;
import com.google.devtools.mobileharness.api.query.proto.FilterProto.StringListMatchCondition.SubsetMatch;
import com.google.devtools.mobileharness.api.query.proto.FilterProto.StringMatchCondition;
import com.google.devtools.mobileharness.api.query.proto.FilterProto.StringMatchCondition.Include;
import com.google.devtools.mobileharness.api.query.proto.FilterProto.StringMatchCondition.MatchesRegex;
import com.google.devtools.mobileharness.api.query.proto.FilterProto.StringMultimapMatchCondition;
import com.google.devtools.mobileharness.api.query.proto.LabQueryProto.DeviceInfo;
import com.google.devtools.mobileharness.api.query.proto.LabQueryProto.DeviceList;
import com.google.devtools.mobileharness.api.query.proto.LabQueryProto.LabData;
import com.google.devtools.mobileharness.api.query.proto.LabQueryProto.LabInfo;
import com.google.devtools.mobileharness.api.query.proto.LabQueryProto.LabQuery.Filter;
import com.google.devtools.mobileharness.api.query.proto.LabQueryProto.LabQuery.Mask.DeviceInfoMask;
import com.google.devtools.mobileharness.api.query.proto.LabQueryProto.LabQuery.Mask.DeviceInfoMask.DimensionsMask;
import com.google.devtools.mobileharness.api.query.proto.LabQueryProto.LabQuery.Mask.LabInfoMask;
import com.google.devtools.mobileharness.api.query.proto.LabQueryProto.LabQueryResult.LabView;
import com.google.devtools.mobileharness.infra.client.api.mode.ats.Annotations.AtsModeAbstractScheduler;
import com.google.devtools.mobileharness.infra.client.api.mode.ats.LabRecordManager.DeviceRecordData;
import com.google.devtools.mobileharness.infra.client.api.mode.ats.LabRecordManager.LabRecordData;
import com.google.devtools.mobileharness.infra.controller.scheduler.AbstractScheduler;
import com.google.devtools.mobileharness.infra.master.rpc.proto.LabSyncServiceProto.HeartbeatLabRequest;
import com.google.devtools.mobileharness.infra.master.rpc.proto.LabSyncServiceProto.SignOutDeviceRequest;
import com.google.devtools.mobileharness.infra.master.rpc.proto.LabSyncServiceProto.SignUpLabRequest;
import com.google.devtools.mobileharness.infra.master.rpc.proto.LabSyncServiceProto.SignUpLabRequest.Device;
import com.google.devtools.mobileharness.infra.master.rpc.stub.grpc.LabSyncGrpcStub;
import com.google.devtools.mobileharness.shared.labinfo.DeviceTempRequiredDimensionManager;
import com.google.devtools.mobileharness.shared.labinfo.DeviceTempRequiredDimensionManager.DeviceKey;
import com.google.devtools.mobileharness.shared.labinfo.DeviceTempRequiredDimensionManager.DeviceTempRequiredDimensions;
import com.google.devtools.mobileharness.shared.util.comm.stub.ChannelFactory;
import com.google.devtools.mobileharness.shared.util.comm.stub.MasterGrpcStubHelper;
import com.google.devtools.mobileharness.shared.util.filter.CompiledDeviceInfoMask;
import com.google.devtools.mobileharness.shared.util.filter.CompiledLabInfoMask;
import com.google.devtools.mobileharness.shared.util.inject.CommonModule;
import com.google.devtools.mobileharness.shared.util.port.PortProber;
import com.google.devtools.mobileharness.shared.version.Version;
import com.google.devtools.mobileharness.shared.version.proto.VersionProto.VersionCheckRequest;
import com.google.inject.Guice;
import com.google.inject.testing.fieldbinder.Bind;
import com.google.inject.testing.fieldbinder.BoundFieldModule;
import com.google.inject.util.Modules;
import com.google.protobuf.FieldMask;
import com.google.protobuf.Timestamp;
import com.google.wireless.qa.mobileharness.shared.proto.query.DeviceQuery;
import com.google.wireless.qa.mobileharness.shared.proto.query.DeviceQuery.Dimension;
import com.google.wireless.qa.mobileharness.shared.util.NetUtil;
import io.grpc.netty.NettyServerBuilder;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.time.Instant;
import java.time.InstantSource;
import java.util.Optional;
import javax.inject.Inject;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.JUnit4;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.MockitoJUnit;
import org.mockito.junit.MockitoRule;

@RunWith(JUnit4.class)
public class RemoteDeviceManagerTest {

  @Rule public final MockitoRule mockito = MockitoJUnit.rule();

  private static final Instant NOW = Instant.ofEpochSecond(1_700_000_000L);

  private static final SignUpLabRequest SIGN_UP_LAB_REQUEST =
      SignUpLabRequest.newBuilder()
          .setVersionCheckRequest(
              VersionCheckRequest.newBuilder()
                  .setStubVersion(Version.LAB_VERSION.toString())
                  .setMinServiceVersion(Version.MIN_MASTER_V5_VERSION.toString()))
          .setLabIp("fake_lab_ip")
          .setLabHostName("fake_lab_host_name")
          .setLabServerSetting(
              LabServerSetting.newBuilder()
                  .addPort(LabPort.newBuilder().setType(PortType.LAB_SERVER_HTTP).setNum(1234)))
          .setLabServerFeature(
              LabServerFeature.newBuilder()
                  .setHostProperties(
                      HostProperties.newBuilder()
                          .addHostProperty(
                              HostProperty.newBuilder()
                                  .setKey("fake_property_key")
                                  .setValue("fake_property_value"))))
          .addDevice(
              Device.newBuilder()
                  .setControlId("fake_control_id")
                  .setUuid("fake_uuid")
                  .setStatus(DeviceStatus.IDLE)
                  .setFeature(
                      DeviceFeature.newBuilder()
                          .addOwner("fake_owner")
                          .addType("AndroidRealDevice")
                          .addType("NoOpDevice")
                          .addDriver("NoOpDriver")
                          .addDecorator("NoOpDecorator")
                          .setCompositeDimension(
                              DeviceCompositeDimension.newBuilder()
                                  .addSupportedDimension(
                                      DeviceDimension.newBuilder()
                                          .setName("fake_dimension_name")
                                          .setValue("fake_dimension_value")))))
          .build();

  private static final HeartbeatLabRequest HEARTBEAT_LAB_REQUEST =
      HeartbeatLabRequest.newBuilder()
          .setLabIp("fake_lab_ip")
          .addDevice(
              HeartbeatLabRequest.Device.newBuilder()
                  .setId("fake_uuid")
                  .setStatus(DeviceStatus.IDLE)
                  .setTimestampMs(0L))
          .build();

  private static final LabInfo LAB_INFO =
      LabInfo.newBuilder()
          .setLabLocator(
              LabLocator.newBuilder()
                  .setIp("fake_lab_ip")
                  .setHostName("fake_lab_host_name")
                  .addPort(LabPort.newBuilder().setType(PortType.LAB_SERVER_HTTP).setNum(1234)))
          .setLabStatus(LabStatus.LAB_RUNNING)
          .setLabServerSetting(
              LabServerSetting.newBuilder()
                  .addPort(LabPort.newBuilder().setType(PortType.LAB_SERVER_HTTP).setNum(1234)))
          .setLabServerFeature(
              LabServerFeature.newBuilder()
                  .setHostProperties(
                      HostProperties.newBuilder()
                          .addHostProperty(
                              HostProperty.newBuilder()
                                  .setKey("fake_property_key")
                                  .setValue("fake_property_value"))))
          .build();

  private static final LabInfo LAB_INFO_WITH_OLC =
      LabInfo.newBuilder()
          .setLabLocator(
              LabLocator.newBuilder()
                  .setIp("fake_lab_ip")
                  .setHostName("fake_lab_host_name")
                  .addPort(LabPort.newBuilder().setType(PortType.LAB_SERVER_HTTP).setNum(1234)))
          .setLabStatus(LabStatus.LAB_RUNNING)
          .setLabServerSetting(
              LabServerSetting.newBuilder()
                  .addPort(LabPort.newBuilder().setType(PortType.LAB_SERVER_HTTP).setNum(1234)))
          .setLabServerFeature(
              LabServerFeature.newBuilder()
                  .setHostProperties(
                      HostProperties.newBuilder()
                          .addHostProperty(
                              HostProperty.newBuilder()
                                  .setKey("fake_property_key")
                                  .setValue("fake_property_value"))
                          .addHostProperty(
                              HostProperty.newBuilder()
                                  .setKey("olc_host_name")
                                  .setValue("fake_olc_host_name"))))
          .build();

  private static final DeviceInfo DEVICE_INFO =
      DeviceInfo.newBuilder()
          .setDeviceLocator(
              DeviceLocator.newBuilder()
                  .setId("fake_uuid")
                  .setLabLocator(
                      LabLocator.newBuilder()
                          .setIp("fake_lab_ip")
                          .setHostName("fake_lab_host_name")
                          .addPort(
                              LabPort.newBuilder().setType(PortType.LAB_SERVER_HTTP).setNum(1234))))
          .setDeviceStatus(DeviceStatus.IDLE)
          .setDeviceFeature(
              DeviceFeature.newBuilder()
                  .addOwner("fake_owner")
                  .addType("AndroidRealDevice")
                  .addType("NoOpDevice")
                  .addDriver("NoOpDriver")
                  .addDecorator("NoOpDecorator")
                  .setCompositeDimension(
                      DeviceCompositeDimension.newBuilder()
                          .addRequiredDimension(
                              DeviceDimension.newBuilder()
                                  .setName("temp_dimension")
                                  .setValue("temp_value")
                                  .build())
                          .addSupportedDimension(
                              DeviceDimension.newBuilder()
                                  .setName("fake_dimension_name")
                                  .setValue("fake_dimension_value"))
                          .addSupportedDimension(
                              DeviceDimension.newBuilder()
                                  .setName("host_ip")
                                  .setValue("fake_lab_ip"))
                          .addSupportedDimension(
                              DeviceDimension.newBuilder()
                                  .setName("host_name")
                                  .setValue("fake_lab_host_name"))))
          .setDeviceCondition(
              DeviceCondition.newBuilder()
                  .addTempDimension(
                      TempDimension.newBuilder()
                          .setDimension(
                              DeviceDimension.newBuilder()
                                  .setName("temp_dimension")
                                  .setValue("temp_value"))
                          .setExpireTimestampMs(1000L)
                          .setRequired(true))
                  .setLastUpdateFromLabTime(
                      Timestamp.newBuilder().setSeconds(NOW.getEpochSecond())))
          .build();

  private static final LabView LAB_VIEW_WITH_OLC =
      LabView.newBuilder()
          .setLabTotalCount(1)
          .addLabData(
              LabData.newBuilder()
                  .setLabInfo(LAB_INFO_WITH_OLC)
                  .setDeviceList(
                      DeviceList.newBuilder().setDeviceTotalCount(1).addDeviceInfo(DEVICE_INFO)))
          .build();

  @Bind @Mock @AtsModeAbstractScheduler private AbstractScheduler scheduler;
  @Bind @Mock private LabRecordManager labRecordManager;
  @Bind @Mock private NetUtil netUtil;
  @Bind @Mock private DeviceTempRequiredDimensionManager deviceTempRequiredDimensionManager;
  @Bind private MasterGrpcStubHelper masterGrpcStubHelper;

  /** The time that {@link RemoteDeviceManager} reads from {@link #instantSource}. */
  private Instant now = NOW;

  @Bind private final InstantSource instantSource = () -> now;

  @Inject private RemoteDeviceManager remoteDeviceManager;
  @Inject private LabSyncGrpcStub labSyncGrpcStub;

  @Before
  public void setUp() throws Exception {
    when(netUtil.getLocalHostName()).thenReturn("fake_olc_host_name");
    when(deviceTempRequiredDimensionManager.getDimensions(
            new DeviceKey("fake_lab_host_name", "fake_uuid")))
        .thenReturn(
            Optional.of(
                new DeviceTempRequiredDimensions(
                    ImmutableListMultimap.of("temp_dimension", "temp_value"),
                    Instant.ofEpochMilli(1000L))));

    int grpcPort = PortProber.pickUnusedPort();
    masterGrpcStubHelper =
        new MasterGrpcStubHelper(ChannelFactory.createLocalChannel(grpcPort, directExecutor()));

    Guice.createInjector(
            Modules.override(
                    new CommonModule(ImmutableList.of(), ImmutableMap.of(), ImmutableMap.of()))
                .with(BoundFieldModule.of(this)))
        .injectMembers(this);

    NettyServerBuilder.forPort(grpcPort)
        .addService(remoteDeviceManager.getLabSyncService())
        .build()
        .start();
    remoteDeviceManager.start();
  }

  @Test
  public void getLabInfo() throws Exception {
    labSyncGrpcStub.signUpLab(SIGN_UP_LAB_REQUEST);
    clearInvocations(deviceTempRequiredDimensionManager);

    LabView labInfo = remoteDeviceManager.getLabInfos(Filter.getDefaultInstance());

    assertThat(labInfo).isEqualTo(LAB_VIEW_WITH_OLC);
    verify(deviceTempRequiredDimensionManager)
        .getDimensions(new DeviceKey("fake_lab_host_name", "fake_uuid"));
  }

  @Test
  public void getLabInfo_deviceConditionHasTimeOfLatestUpdateFromLab() throws Exception {
    labSyncGrpcStub.signUpLab(SIGN_UP_LAB_REQUEST);
    now = NOW.plusSeconds(10L);
    labSyncGrpcStub.heartbeatLab(
        HEARTBEAT_LAB_REQUEST.toBuilder().setLabHostName("fake_lab_host_name").build());

    LabView labInfo = remoteDeviceManager.getLabInfos(Filter.getDefaultInstance());

    assertThat(
            labInfo
                .getLabData(0)
                .getDeviceList()
                .getDeviceInfo(0)
                .getDeviceCondition()
                .getLastUpdateFromLabTime())
        .isEqualTo(Timestamp.newBuilder().setSeconds(NOW.getEpochSecond() + 10L).build());
  }

  @Test
  public void getLabInfo_withMask_prunesUnrequestedFieldsAtSource() throws Exception {
    labSyncGrpcStub.signUpLab(SIGN_UP_LAB_REQUEST);
    clearInvocations(deviceTempRequiredDimensionManager);

    DeviceInfoMask deviceInfoMask =
        DeviceInfoMask.newBuilder()
            .setFieldMask(
                FieldMask.newBuilder()
                    .addPaths("device_locator")
                    .addPaths("device_feature.composite_dimension.supported_dimension"))
            .setSupportedDimensionsMask(DimensionsMask.newBuilder().addDimensionNames("host_name"))
            .build();
    LabInfoMask labInfoMask =
        LabInfoMask.newBuilder()
            .setFieldMask(FieldMask.newBuilder().addPaths("lab_locator"))
            .build();

    LabView labInfo =
        remoteDeviceManager.getLabInfos(
            Filter.getDefaultInstance(),
            CompiledLabInfoMask.of(labInfoMask),
            CompiledDeviceInfoMask.of(deviceInfoMask));

    verify(deviceTempRequiredDimensionManager, never()).getDimensions(any());
    assertThat(labInfo.getLabDataCount()).isEqualTo(1);
    LabData labData = labInfo.getLabData(0);

    // Verify LabInfo pruned
    assertThat(labData.getLabInfo().getLabLocator().getHostName()).isEqualTo("fake_lab_host_name");
    assertThat(labData.getLabInfo().hasLabServerFeature()).isFalse();

    // Verify DeviceInfo pruned
    assertThat(labData.getDeviceList().getDeviceInfoCount()).isEqualTo(1);
    DeviceInfo device = labData.getDeviceList().getDeviceInfo(0);
    assertThat(device.getDeviceLocator().getId()).isEqualTo("fake_uuid");
    assertThat(device.getDeviceStatus()).isEqualTo(DeviceStatus.INIT);
    assertThat(device.hasDeviceCondition()).isFalse();
    assertThat(device.getDeviceFeature().getTypeCount()).isEqualTo(0);
    assertThat(device.getDeviceFeature().getDriverCount()).isEqualTo(0);
    assertThat(device.getDeviceFeature().getCompositeDimension().getRequiredDimensionCount())
        .isEqualTo(0);
    assertThat(device.getDeviceFeature().getCompositeDimension().getSupportedDimensionCount())
        .isEqualTo(1);
    assertThat(device.getDeviceFeature().getCompositeDimension().getSupportedDimension(0).getName())
        .isEqualTo("host_name");
  }

  @Test
  public void getLabInfo_withLabFilter_withLabHostNameMatchCondition() throws Exception {
    labSyncGrpcStub.signUpLab(SIGN_UP_LAB_REQUEST);

    LabView labInfo =
        remoteDeviceManager.getLabInfos(
            Filter.newBuilder()
                .setLabFilter(
                    LabFilter.newBuilder()
                        .addLabMatchCondition(
                            LabMatchCondition.newBuilder()
                                .setLabHostNameMatchCondition(
                                    LabHostNameMatchCondition.newBuilder()
                                        .setCondition(
                                            StringMatchCondition.newBuilder()
                                                .setInclude(
                                                    Include.newBuilder()
                                                        .addExpected("fake_lab_HOST_name")
                                                        .addExpected("whatever"))))))
                .build());

    assertThat(labInfo).isEqualTo(LAB_VIEW_WITH_OLC);

    labInfo =
        remoteDeviceManager.getLabInfos(
            Filter.newBuilder()
                .setLabFilter(
                    LabFilter.newBuilder()
                        .addLabMatchCondition(
                            LabMatchCondition.newBuilder()
                                .setLabHostNameMatchCondition(
                                    LabHostNameMatchCondition.newBuilder()
                                        .setCondition(
                                            StringMatchCondition.newBuilder()
                                                .setInclude(
                                                    Include.newBuilder()
                                                        .addExpected("whatever"))))))
                .build());

    assertThat(labInfo)
        .isEqualTo(LAB_VIEW_WITH_OLC.toBuilder().clearLabData().clearLabTotalCount().build());
  }

  @Test
  public void getLabInfo_withLabFilter_withPropertyMatchCondition() throws Exception {
    labSyncGrpcStub.signUpLab(SIGN_UP_LAB_REQUEST);

    LabView labInfo =
        remoteDeviceManager.getLabInfos(
            Filter.newBuilder()
                .setLabFilter(
                    LabFilter.newBuilder()
                        .addLabMatchCondition(
                            LabMatchCondition.newBuilder()
                                .setPropertyMatchCondition(
                                    PropertyMatchCondition.newBuilder()
                                        .setCondition(
                                            StringMultimapMatchCondition.newBuilder()
                                                .setKey("fake_property_key")
                                                .setValueCondition(
                                                    StringListMatchCondition.newBuilder()
                                                        .setAnyMatch(
                                                            AnyMatch.newBuilder()
                                                                .setCondition(
                                                                    StringMatchCondition
                                                                        .newBuilder()
                                                                        .setInclude(
                                                                            Include.newBuilder()
                                                                                .addExpected(
                                                                                    "fake_property_value")))))))))
                .build());

    assertThat(labInfo).isEqualTo(LAB_VIEW_WITH_OLC);

    // Test StringMultimapMatchCondition with key only.
    labInfo =
        remoteDeviceManager.getLabInfos(
            Filter.newBuilder()
                .setLabFilter(
                    LabFilter.newBuilder()
                        .addLabMatchCondition(
                            LabMatchCondition.newBuilder()
                                .setPropertyMatchCondition(
                                    PropertyMatchCondition.newBuilder()
                                        .setCondition(
                                            StringMultimapMatchCondition.newBuilder()
                                                .setKey("fake_property_key")))))
                .build());
    // The lab is not filtered out because the value condition is not set.
    assertThat(labInfo)
        .isEqualTo(LAB_VIEW_WITH_OLC.toBuilder().clearLabData().clearLabTotalCount().build());

    // Test StringMultimapMatchCondition with key and value condition with IntegerMatch.
    labInfo =
        remoteDeviceManager.getLabInfos(
            Filter.newBuilder()
                .setLabFilter(
                    LabFilter.newBuilder()
                        .addLabMatchCondition(
                            LabMatchCondition.newBuilder()
                                .setPropertyMatchCondition(
                                    PropertyMatchCondition.newBuilder()
                                        .setCondition(
                                            StringMultimapMatchCondition.newBuilder()
                                                .setKey("fake_property_key")
                                                .setValueCondition(
                                                    StringListMatchCondition.newBuilder()
                                                        .setLengthMatch(
                                                            IntegerMatch.newBuilder()
                                                                .setEqual(
                                                                    Equal.newBuilder()
                                                                        .setValue(1))))))))
                .build());
    assertThat(labInfo).isEqualTo(LAB_VIEW_WITH_OLC);
  }

  @Test
  public void getLabInfo_withDeviceFilter_withDeviceUuidMatchCondition() throws Exception {
    labSyncGrpcStub.signUpLab(SIGN_UP_LAB_REQUEST);

    // Test StringMatchCondition with MatchesRegex.
    LabView labInfo =
        remoteDeviceManager.getLabInfos(
            Filter.newBuilder()
                .setDeviceFilter(
                    DeviceFilter.newBuilder()
                        .addDeviceMatchCondition(
                            DeviceMatchCondition.newBuilder()
                                .setDeviceUuidMatchCondition(
                                    DeviceUuidMatchCondition.newBuilder()
                                        .setCondition(
                                            StringMatchCondition.newBuilder()
                                                .setMatchesRegex(
                                                    MatchesRegex.newBuilder()
                                                        .setRegex("fake_.*"))))))
                .build());

    assertThat(labInfo).isEqualTo(LAB_VIEW_WITH_OLC);

    labInfo =
        remoteDeviceManager.getLabInfos(
            Filter.newBuilder()
                .setDeviceFilter(
                    DeviceFilter.newBuilder()
                        .addDeviceMatchCondition(
                            DeviceMatchCondition.newBuilder()
                                .setDeviceUuidMatchCondition(
                                    DeviceUuidMatchCondition.newBuilder()
                                        .setCondition(
                                            StringMatchCondition.newBuilder()
                                                .setMatchesRegex(
                                                    MatchesRegex.newBuilder()
                                                        .setRegex("whatever"))))))
                .build());

    LabView.Builder labViewBuilder = LAB_VIEW_WITH_OLC.toBuilder();
    labViewBuilder
        .getLabDataBuilder(0)
        .getDeviceListBuilder()
        .clearDeviceInfo()
        .clearDeviceTotalCount();
    assertThat(labInfo).isEqualTo(labViewBuilder.build());
  }

  @Test
  public void getLabInfo_withDeviceFilter_withStatusMatchCondition() throws Exception {
    labSyncGrpcStub.signUpLab(SIGN_UP_LAB_REQUEST);

    // Test StringMatchCondition with Include.
    LabView labInfo =
        remoteDeviceManager.getLabInfos(
            Filter.newBuilder()
                .setDeviceFilter(
                    DeviceFilter.newBuilder()
                        .addDeviceMatchCondition(
                            DeviceMatchCondition.newBuilder()
                                .setStatusMatchCondition(
                                    StatusMatchCondition.newBuilder()
                                        .setCondition(
                                            StringMatchCondition.newBuilder()
                                                .setInclude(
                                                    Include.newBuilder().addExpected("idle"))))))
                .build());
    assertThat(labInfo).isEqualTo(LAB_VIEW_WITH_OLC);
  }

  @Test
  public void getLabInfo_withDeviceFilter_withTypeMatchCondition() throws Exception {
    labSyncGrpcStub.signUpLab(SIGN_UP_LAB_REQUEST);

    // Test AnyMatch with Include.
    LabView labInfo =
        remoteDeviceManager.getLabInfos(
            Filter.newBuilder()
                .setDeviceFilter(
                    DeviceFilter.newBuilder()
                        .addDeviceMatchCondition(
                            DeviceMatchCondition.newBuilder()
                                .setTypeMatchCondition(
                                    TypeMatchCondition.newBuilder()
                                        .setCondition(
                                            StringListMatchCondition.newBuilder()
                                                .setAnyMatch(
                                                    AnyMatch.newBuilder()
                                                        .setCondition(
                                                            StringMatchCondition.newBuilder()
                                                                .setInclude(
                                                                    Include.newBuilder()
                                                                        .addExpected(
                                                                            "noopDevice"))))))))
                .build());
    assertThat(labInfo).isEqualTo(LAB_VIEW_WITH_OLC);

    // Test SubsetMatch.
    labInfo =
        remoteDeviceManager.getLabInfos(
            Filter.newBuilder()
                .setDeviceFilter(
                    DeviceFilter.newBuilder()
                        .addDeviceMatchCondition(
                            DeviceMatchCondition.newBuilder()
                                .setTypeMatchCondition(
                                    TypeMatchCondition.newBuilder()
                                        .setCondition(
                                            StringListMatchCondition.newBuilder()
                                                .setSubsetMatch(
                                                    SubsetMatch.newBuilder()
                                                        .addExpected("noopDevice")
                                                        .addExpected("AndroidRealDevice"))))))
                .build());
    assertThat(labInfo).isEqualTo(LAB_VIEW_WITH_OLC);

    // Test SubsetMatch.
    labInfo =
        remoteDeviceManager.getLabInfos(
            Filter.newBuilder()
                .setDeviceFilter(
                    DeviceFilter.newBuilder()
                        .addDeviceMatchCondition(
                            DeviceMatchCondition.newBuilder()
                                .setTypeMatchCondition(
                                    TypeMatchCondition.newBuilder()
                                        .setCondition(
                                            StringListMatchCondition.newBuilder()
                                                .setSubsetMatch(
                                                    SubsetMatch.newBuilder()
                                                        .addExpected("AndroidRealDevice"))))))
                .build());
    assertThat(labInfo).isEqualTo(LAB_VIEW_WITH_OLC);
  }

  @Test
  public void getLabInfo_withDeviceFilter_withOwnerMatchCondition() throws Exception {
    labSyncGrpcStub.signUpLab(SIGN_UP_LAB_REQUEST);

    // Test AnyMatch with MatchesRegex.
    LabView labInfo =
        remoteDeviceManager.getLabInfos(
            Filter.newBuilder()
                .setDeviceFilter(
                    DeviceFilter.newBuilder()
                        .addDeviceMatchCondition(
                            DeviceMatchCondition.newBuilder()
                                .setOwnerMatchCondition(
                                    OwnerMatchCondition.newBuilder()
                                        .setCondition(
                                            StringListMatchCondition.newBuilder()
                                                .setAnyMatch(
                                                    AnyMatch.newBuilder()
                                                        .setCondition(
                                                            StringMatchCondition.newBuilder()
                                                                .setMatchesRegex(
                                                                    MatchesRegex.newBuilder()
                                                                        .setRegex("fake_.*"))))))))
                .build());

    assertThat(labInfo).isEqualTo(LAB_VIEW_WITH_OLC);
  }

  @Test
  public void getLabInfo_withDeviceFilter_withDriverMatchCondition() throws Exception {
    labSyncGrpcStub.signUpLab(SIGN_UP_LAB_REQUEST);

    // Test NoneMatch with Include.
    LabView labInfo =
        remoteDeviceManager.getLabInfos(
            Filter.newBuilder()
                .setDeviceFilter(
                    DeviceFilter.newBuilder()
                        .addDeviceMatchCondition(
                            DeviceMatchCondition.newBuilder()
                                .setDriverMatchCondition(
                                    DriverMatchCondition.newBuilder()
                                        .setCondition(
                                            StringListMatchCondition.newBuilder()
                                                .setNoneMatch(
                                                    NoneMatch.newBuilder()
                                                        .setCondition(
                                                            StringMatchCondition.newBuilder()
                                                                .setInclude(
                                                                    Include.newBuilder()
                                                                        .addExpected("none"))))))))
                .build());

    assertThat(labInfo).isEqualTo(LAB_VIEW_WITH_OLC);
  }

  @Test
  public void getLabInfo_withDeviceFilter_withDecoratorMatchCondition() throws Exception {
    labSyncGrpcStub.signUpLab(SIGN_UP_LAB_REQUEST);

    // Test NoneMatch with MatchesRegex.
    LabView labInfo =
        remoteDeviceManager.getLabInfos(
            Filter.newBuilder()
                .setDeviceFilter(
                    DeviceFilter.newBuilder()
                        .addDeviceMatchCondition(
                            DeviceMatchCondition.newBuilder()
                                .setDecoratorMatchCondition(
                                    DecoratorMatchCondition.newBuilder()
                                        .setCondition(
                                            StringListMatchCondition.newBuilder()
                                                .setNoneMatch(
                                                    NoneMatch.newBuilder()
                                                        .setCondition(
                                                            StringMatchCondition.newBuilder()
                                                                .setMatchesRegex(
                                                                    MatchesRegex.newBuilder()
                                                                        .setRegex("fake_.*"))))))))
                .build());

    assertThat(labInfo).isEqualTo(LAB_VIEW_WITH_OLC);

    // Test IntegerMatch with MatchesRegex.
    labInfo =
        remoteDeviceManager.getLabInfos(
            Filter.newBuilder()
                .setDeviceFilter(
                    DeviceFilter.newBuilder()
                        .addDeviceMatchCondition(
                            DeviceMatchCondition.newBuilder()
                                .setDecoratorMatchCondition(
                                    DecoratorMatchCondition.newBuilder()
                                        .setCondition(
                                            StringListMatchCondition.newBuilder()
                                                .setLengthMatch(
                                                    IntegerMatch.newBuilder()
                                                        .setEqual(
                                                            Equal.newBuilder().setValue(1)))))))
                .build());
    assertThat(labInfo).isEqualTo(LAB_VIEW_WITH_OLC);
  }

  @Test
  public void getLabInfo_withDeviceFilter_withDimensionMatchCondition() throws Exception {
    labSyncGrpcStub.signUpLab(SIGN_UP_LAB_REQUEST);

    LabView labInfo =
        remoteDeviceManager.getLabInfos(
            Filter.newBuilder()
                .setDeviceFilter(
                    DeviceFilter.newBuilder()
                        .addDeviceMatchCondition(
                            DeviceMatchCondition.newBuilder()
                                .setDimensionMatchCondition(
                                    DimensionMatchCondition.newBuilder()
                                        .setCondition(
                                            StringMultimapMatchCondition.newBuilder()
                                                .setKey("FAKE_DIMENSION_NAME")
                                                .setValueCondition(
                                                    StringListMatchCondition.newBuilder()
                                                        .setAnyMatch(
                                                            AnyMatch.newBuilder()
                                                                .setCondition(
                                                                    StringMatchCondition
                                                                        .newBuilder()
                                                                        .setInclude(
                                                                            Include.newBuilder()
                                                                                .addExpected(
                                                                                    "FAKE_DIMENSION_VALUE")))))))))
                .build());

    assertThat(labInfo).isEqualTo(LAB_VIEW_WITH_OLC);
  }

  @Test
  public void signUpLab_heartbeatLab_addLabAndDeviceRecord() throws Exception {
    ArgumentCaptor<DeviceRecordData> deviceRecordData1 =
        ArgumentCaptor.forClass(DeviceRecordData.class);
    ArgumentCaptor<LabRecordData> labRecordData1 = ArgumentCaptor.forClass(LabRecordData.class);

    labSyncGrpcStub.signUpLab(SIGN_UP_LAB_REQUEST);

    verify(labRecordManager).addLabRecordIfLabInfoChanged(labRecordData1.capture());
    assertThat(labRecordData1.getValue().toRecordProto().getLabInfo()).isEqualTo(LAB_INFO);

    verify(labRecordManager).addDeviceRecordIfDeviceInfoChanged(deviceRecordData1.capture());
    assertThat(deviceRecordData1.getValue().toRecordProto().getDeviceInfo())
        .isEqualTo(DEVICE_INFO.toBuilder().clearDeviceCondition().build());

    ArgumentCaptor<DeviceRecordData> deviceRecordData2 =
        ArgumentCaptor.forClass(DeviceRecordData.class);
    ArgumentCaptor<LabRecordData> labRecordData2 = ArgumentCaptor.forClass(LabRecordData.class);

    labSyncGrpcStub.heartbeatLab(HEARTBEAT_LAB_REQUEST);

    verify(labRecordManager).addLabRecordIfLabInfoChanged(labRecordData2.capture());
    assertThat(labRecordData2.getValue().toRecordProto().getLabInfo()).isEqualTo(LAB_INFO);

    verify(labRecordManager).addDeviceRecordIfDeviceInfoChanged(deviceRecordData2.capture());
    assertThat(deviceRecordData2.getValue().toRecordProto().getDeviceInfo())
        .isEqualTo(DEVICE_INFO.toBuilder().clearDeviceCondition().build());
  }

  @Test
  public void getDeviceInfos() throws Exception {
    labSyncGrpcStub.signUpLab(SIGN_UP_LAB_REQUEST);
    ImmutableList<DeviceQuery.DeviceInfo> deviceInfos = remoteDeviceManager.getDeviceInfos();
    assertThat(deviceInfos).hasSize(1);
    DeviceQuery.DeviceInfo deviceInfo = deviceInfos.get(0);
    assertThat(deviceInfo.getDimensionList())
        .contains(
            Dimension.newBuilder()
                .setName("host_ip")
                .setValue(SIGN_UP_LAB_REQUEST.getLabIp())
                .build());
    assertThat(deviceInfo.getDimensionList())
        .contains(
            Dimension.newBuilder()
                .setName("host_name")
                .setValue(SIGN_UP_LAB_REQUEST.getLabHostName())
                .build());
  }

  @Test
  public void getDeviceInfos_updateLabAndDevice() throws Exception {
    labSyncGrpcStub.signUpLab(SIGN_UP_LAB_REQUEST);
    labSyncGrpcStub.signUpLab(
        SIGN_UP_LAB_REQUEST.toBuilder()
            .setDevice(0, SIGN_UP_LAB_REQUEST.getDevice(0).toBuilder().setTimestampMs(12345L))
            .build());
    ImmutableList<DeviceQuery.DeviceInfo> deviceInfos = remoteDeviceManager.getDeviceInfos();
    assertThat(deviceInfos).hasSize(1);
    DeviceQuery.DeviceInfo deviceInfo = deviceInfos.get(0);
    assertThat(deviceInfo.getDimensionList())
        .contains(
            Dimension.newBuilder()
                .setName("host_ip")
                .setValue(SIGN_UP_LAB_REQUEST.getLabIp())
                .build());
    assertThat(deviceInfo.getDimensionList())
        .contains(
            Dimension.newBuilder()
                .setName("host_name")
                .setValue(SIGN_UP_LAB_REQUEST.getLabHostName())
                .build());
  }

  @Test
  public void getDeviceInfos_updateDuplicatedDeviceUuidInMultipleLabs_theSecondLabIsRejected()
      throws Exception {
    SignUpLabRequest reqLab1 = SIGN_UP_LAB_REQUEST;
    SignUpLabRequest reqLab2 =
        SIGN_UP_LAB_REQUEST.toBuilder()
            .setLabIp("fake_lab_ip2")
            .setLabHostName("fake_lab_host_name2")
            .build();

    labSyncGrpcStub.signUpLab(reqLab1);
    labSyncGrpcStub.signUpLab(reqLab2);

    ImmutableList<DeviceQuery.DeviceInfo> deviceInfos = remoteDeviceManager.getDeviceInfos();
    assertThat(deviceInfos).hasSize(1);
    DeviceQuery.DeviceInfo deviceInfo = deviceInfos.get(0);
    assertThat(deviceInfo.getDimensionList())
        .contains(Dimension.newBuilder().setName("host_ip").setValue(reqLab1.getLabIp()).build());
    assertThat(deviceInfo.getDimensionList())
        .contains(
            Dimension.newBuilder().setName("host_name").setValue(reqLab1.getLabHostName()).build());
  }

  @Test
  public void getDeviceInfos_moveDeviceToAnotherLab_recordTheSecondLab() throws Exception {
    SignUpLabRequest reqLab1 = SIGN_UP_LAB_REQUEST;
    SignOutDeviceRequest signOutDeviceRequest =
        SignOutDeviceRequest.newBuilder()
            .setDeviceId(reqLab1.getDevice(0).getUuid())
            .setLabHostName(reqLab1.getLabHostName())
            .build();
    SignUpLabRequest reqLab2 =
        SIGN_UP_LAB_REQUEST.toBuilder()
            .setLabIp("fake_lab_ip2")
            .setLabHostName("fake_lab_host_name2")
            .build();

    labSyncGrpcStub.signUpLab(reqLab1);
    labSyncGrpcStub.signOutDevice(signOutDeviceRequest).get();
    labSyncGrpcStub.signUpLab(reqLab2);

    ImmutableList<DeviceQuery.DeviceInfo> deviceInfos = remoteDeviceManager.getDeviceInfos();
    assertThat(deviceInfos).hasSize(1);
    DeviceQuery.DeviceInfo deviceInfo = deviceInfos.get(0);
    assertThat(deviceInfo.getDimensionList())
        .contains(Dimension.newBuilder().setName("host_ip").setValue(reqLab2.getLabIp()).build());
    assertThat(deviceInfo.getDimensionList())
        .contains(
            Dimension.newBuilder().setName("host_name").setValue(reqLab2.getLabHostName()).build());
  }

  @Test
  public void getIp_ipv4_returnsHostAddress() {
    SocketAddress address = new InetSocketAddress(InetAddresses.forString("127.0.0.1"), 12345);
    assertThat(RemoteDeviceManager.getIp(address)).hasValue("127.0.0.1");
  }

  @Test
  public void getIp_ipv6_returnsCanonicalCompressedAddress() throws Exception {
    SocketAddress address =
        new InetSocketAddress(
            InetAddress.getByAddress(new byte[] {0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1}),
            12345);
    assertThat(RemoteDeviceManager.getIp(address)).hasValue("::1");
  }

  @Test
  public void getIp_ipv6NonLoopback_returnsCanonicalCompressedAddress() {
    SocketAddress address =
        new InetSocketAddress(InetAddresses.forString("2001:db8:0:0:0:0:0:1"), 12345);
    assertThat(RemoteDeviceManager.getIp(address)).hasValue("2001:db8::1");
  }

  @Test
  public void getIp_ipv6WithScopeId_returnsCanonicalAddressWithScopeId() throws Exception {
    Inet6Address inet6Address =
        Inet6Address.getByAddress(
            "fe80::1",
            new byte[] {(byte) 0xfe, (byte) 0x80, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1},
            2);
    SocketAddress address = new InetSocketAddress(inet6Address, 12345);
    assertThat(RemoteDeviceManager.getIp(address)).hasValue("fe80::1%2");
  }

  @Test
  public void getIp_unresolvedAddress_returnsEmpty() {
    SocketAddress address = InetSocketAddress.createUnresolved("unresolved.host", 12345);
    assertThat(RemoteDeviceManager.getIp(address)).isEmpty();
  }

  @Test
  public void getIp_nonInetSocketAddress_returnsEmpty() {
    SocketAddress address = new SocketAddress() {};
    assertThat(RemoteDeviceManager.getIp(address)).isEmpty();
  }
}
