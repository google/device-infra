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

package com.google.devtools.mobileharness.fe.v6.service.shared;

import static com.google.common.util.concurrent.Futures.immediateFuture;
import static com.google.common.util.concurrent.MoreExecutors.directExecutor;

import com.google.common.util.concurrent.ListenableFuture;
import com.google.devtools.mobileharness.fe.v6.service.config.util.BatchDeviceConfigPolicy;
import com.google.devtools.mobileharness.fe.v6.service.config.util.ConfigPusherHelper;
import com.google.devtools.mobileharness.fe.v6.service.config.util.ConfigServiceCapabilityFactory;
import com.google.devtools.mobileharness.fe.v6.service.config.util.NoOpConfigPusherHelper;
import com.google.devtools.mobileharness.fe.v6.service.config.util.OssBatchDeviceConfigPolicy;
import com.google.devtools.mobileharness.fe.v6.service.device.handlers.LogcatActionHelper;
import com.google.devtools.mobileharness.fe.v6.service.device.handlers.NoOpLogcatActionHelper;
import com.google.devtools.mobileharness.fe.v6.service.device.handlers.NoOpPrepareDeviceActionHelper;
import com.google.devtools.mobileharness.fe.v6.service.device.handlers.NoOpScreenshotActionHelper;
import com.google.devtools.mobileharness.fe.v6.service.device.handlers.OssTestbedConfigBuilderImpl;
import com.google.devtools.mobileharness.fe.v6.service.device.handlers.PrepareDeviceActionHelper;
import com.google.devtools.mobileharness.fe.v6.service.device.handlers.ScreenshotActionHelper;
import com.google.devtools.mobileharness.fe.v6.service.device.handlers.TestbedConfigBuilder;
import com.google.devtools.mobileharness.fe.v6.service.device.provider.DeviceOpsStubProvider;
import com.google.devtools.mobileharness.fe.v6.service.device.provider.DeviceTestHistoryProvider;
import com.google.devtools.mobileharness.fe.v6.service.device.provider.NoOpDeviceOpsStubProvider;
import com.google.devtools.mobileharness.fe.v6.service.device.provider.NoOpDeviceTestHistoryProvider;
import com.google.devtools.mobileharness.fe.v6.service.device.provider.NoOpRunningTestInfoProvider;
import com.google.devtools.mobileharness.fe.v6.service.device.provider.RunningTestInfoProvider;
import com.google.devtools.mobileharness.fe.v6.service.host.builder.NoOpRemoteControlUrlBuilder;
import com.google.devtools.mobileharness.fe.v6.service.host.builder.RemoteControlUrlBuilder;
import com.google.devtools.mobileharness.fe.v6.service.host.handlers.AtsDeviceSummaryCustomizer;
import com.google.devtools.mobileharness.fe.v6.service.host.handlers.BatchPreflightLabServerReleaseActionHelper;
import com.google.devtools.mobileharness.fe.v6.service.host.handlers.BatchReleaseLabServersActionHelper;
import com.google.devtools.mobileharness.fe.v6.service.host.handlers.DeviceSummaryCustomizer;
import com.google.devtools.mobileharness.fe.v6.service.host.handlers.NoOpBatchPreflightLabServerReleaseActionHelper;
import com.google.devtools.mobileharness.fe.v6.service.host.handlers.NoOpBatchReleaseLabServersActionHelper;
import com.google.devtools.mobileharness.fe.v6.service.host.handlers.NoOpPreflightLabServerLifecycleActionHelper;
import com.google.devtools.mobileharness.fe.v6.service.host.handlers.NoOpPreflightLabServerReleaseActionHelper;
import com.google.devtools.mobileharness.fe.v6.service.host.handlers.NoOpReleaseLabServerActionHelper;
import com.google.devtools.mobileharness.fe.v6.service.host.handlers.NoOpRestartLabServerActionHelper;
import com.google.devtools.mobileharness.fe.v6.service.host.handlers.NoOpStartLabServerActionHelper;
import com.google.devtools.mobileharness.fe.v6.service.host.handlers.NoOpStopLabServerActionHelper;
import com.google.devtools.mobileharness.fe.v6.service.host.handlers.NoOpUpdatePassThroughFlagsActionHelper;
import com.google.devtools.mobileharness.fe.v6.service.host.handlers.PreflightLabServerLifecycleActionHelper;
import com.google.devtools.mobileharness.fe.v6.service.host.handlers.PreflightLabServerReleaseActionHelper;
import com.google.devtools.mobileharness.fe.v6.service.host.handlers.ReleaseLabServerActionHelper;
import com.google.devtools.mobileharness.fe.v6.service.host.handlers.RestartLabServerActionHelper;
import com.google.devtools.mobileharness.fe.v6.service.host.handlers.StartLabServerActionHelper;
import com.google.devtools.mobileharness.fe.v6.service.host.handlers.StopLabServerActionHelper;
import com.google.devtools.mobileharness.fe.v6.service.host.handlers.UpdatePassThroughFlagsActionHelper;
import com.google.devtools.mobileharness.fe.v6.service.host.provider.HostAuxiliaryInfoProvider;
import com.google.devtools.mobileharness.fe.v6.service.host.provider.HostLatestVersionProvider;
import com.google.devtools.mobileharness.fe.v6.service.host.provider.NoOpHostLatestVersionProviderImpl;
import com.google.devtools.mobileharness.fe.v6.service.host.provider.OssHostAuxiliaryInfoProviderImpl;
import com.google.devtools.mobileharness.fe.v6.service.shared.auth.GroupMembershipProvider;
import com.google.devtools.mobileharness.fe.v6.service.shared.auth.IamPermissionChecker;
import com.google.devtools.mobileharness.fe.v6.service.shared.providers.ConfigurationProvider;
import com.google.devtools.mobileharness.fe.v6.service.shared.providers.ConfigurationProviderImpl;
import com.google.devtools.mobileharness.fe.v6.service.shared.providers.LabInfoProvider;
import com.google.devtools.mobileharness.fe.v6.service.shared.providers.LabInfoProviderImpl;
import com.google.devtools.mobileharness.fe.v6.service.shared.providers.NoOpConfigurationProvider;
import com.google.devtools.mobileharness.fe.v6.service.shared.providers.NoOpRoutedUniverseLabInfoStubFactory;
import com.google.devtools.mobileharness.fe.v6.service.shared.providers.NoOpWifiCredentialsStore;
import com.google.devtools.mobileharness.fe.v6.service.shared.providers.RoutedUniverseLabInfoStubFactory;
import com.google.devtools.mobileharness.fe.v6.service.shared.providers.WifiCredentialsStore;
import com.google.devtools.mobileharness.fe.v6.service.util.FeatureManagerFactory;
import com.google.devtools.mobileharness.fe.v6.service.util.UniverseScope;
import com.google.devtools.mobileharness.infra.master.rpc.stub.JobSyncStub;
import com.google.devtools.mobileharness.infra.master.rpc.stub.LabInfoStub;
import com.google.devtools.mobileharness.infra.master.rpc.stub.LabSyncStub;
import com.google.devtools.mobileharness.infra.master.rpc.stub.grpc.JobSyncGrpcStub;
import com.google.devtools.mobileharness.infra.master.rpc.stub.grpc.LabInfoGrpcStub;
import com.google.devtools.mobileharness.infra.master.rpc.stub.grpc.LabSyncGrpcStub;
import com.google.devtools.mobileharness.service.deviceconfig.rpc.stub.Annotation.DeviceConfigGrpcStub;
import com.google.devtools.mobileharness.service.deviceconfig.rpc.stub.DeviceConfigStub;
import com.google.devtools.mobileharness.service.deviceconfig.rpc.stub.grpc.DeviceConfigGrpcStubModule;
import com.google.devtools.mobileharness.shared.util.comm.stub.ChannelFactory;
import com.google.devtools.mobileharness.shared.util.comm.stub.MasterGrpcStubHelper;
import com.google.devtools.mobileharness.shared.util.flags.Flags;
import com.google.inject.AbstractModule;
import com.google.inject.Key;
import com.google.inject.assistedinject.FactoryModuleBuilder;
import io.grpc.ManagedChannel;
import io.grpc.alts.AltsChannelBuilder;
import java.util.List;
import javax.inject.Singleton;

/** Module for providing OSS (gRPC) stubs. */
public final class OssStubsModule extends AbstractModule {
  @Override
  protected void configure() {
    ManagedChannel olcServerChannel =
        Flags.useAlts.getNonNull()
            ? AltsChannelBuilder.forTarget("dns:///localhost:" + Flags.olcServerPort.getNonNull())
                .executor(directExecutor())
                .build()
            : ChannelFactory.createLocalChannel(Flags.olcServerPort.getNonNull(), directExecutor());
    System.out.println("olcServerChannel: " + olcServerChannel);
    bind(MasterGrpcStubHelper.class).toInstance(new MasterGrpcStubHelper(olcServerChannel));
    bind(LabInfoStub.class).to(LabInfoGrpcStub.class).in(Singleton.class);
    bind(JobSyncStub.class).to(JobSyncGrpcStub.class).in(Singleton.class);
    bind(LabSyncStub.class).to(LabSyncGrpcStub.class).in(Singleton.class);

    if (Flags.feConnectToConfigServer.getNonNull()) {

      install(new DeviceConfigGrpcStubModule());

      bind(ConfigurationProvider.class).to(ConfigurationProviderImpl.class).in(Singleton.class);
      bind(DeviceConfigStub.class)
          .to(Key.get(DeviceConfigStub.class, DeviceConfigGrpcStub.class))
          .in(Singleton.class);
    } else {
      bind(ConfigurationProvider.class).to(NoOpConfigurationProvider.class).in(Singleton.class);
    }

    install(new FactoryModuleBuilder().build(ConfigServiceCapabilityFactory.class));
    install(new FactoryModuleBuilder().build(FeatureManagerFactory.class));

    bind(LabInfoProvider.class).to(LabInfoProviderImpl.class).in(Singleton.class);
    bind(RoutedUniverseLabInfoStubFactory.class)
        .to(NoOpRoutedUniverseLabInfoStubFactory.class)
        .in(Singleton.class);

    bind(HostAuxiliaryInfoProvider.class).to(OssHostAuxiliaryInfoProviderImpl.class);
    bind(HostLatestVersionProvider.class)
        .to(NoOpHostLatestVersionProviderImpl.class)
        .in(Singleton.class);
    bind(PreflightLabServerLifecycleActionHelper.class)
        .to(NoOpPreflightLabServerLifecycleActionHelper.class)
        .in(Singleton.class);
    bind(PreflightLabServerReleaseActionHelper.class)
        .to(NoOpPreflightLabServerReleaseActionHelper.class)
        .in(Singleton.class);
    bind(BatchPreflightLabServerReleaseActionHelper.class)
        .to(NoOpBatchPreflightLabServerReleaseActionHelper.class)
        .in(Singleton.class);
    bind(UpdatePassThroughFlagsActionHelper.class)
        .to(NoOpUpdatePassThroughFlagsActionHelper.class)
        .in(Singleton.class);
    bind(ReleaseLabServerActionHelper.class)
        .to(NoOpReleaseLabServerActionHelper.class)
        .in(Singleton.class);
    bind(BatchReleaseLabServersActionHelper.class)
        .to(NoOpBatchReleaseLabServersActionHelper.class)
        .in(Singleton.class);
    bind(StartLabServerActionHelper.class)
        .to(NoOpStartLabServerActionHelper.class)
        .in(Singleton.class);
    bind(RestartLabServerActionHelper.class)
        .to(NoOpRestartLabServerActionHelper.class)
        .in(Singleton.class);
    bind(StopLabServerActionHelper.class)
        .to(NoOpStopLabServerActionHelper.class)
        .in(Singleton.class);
    bind(DeviceSummaryCustomizer.class).to(AtsDeviceSummaryCustomizer.class).in(Singleton.class);
    bind(LogcatActionHelper.class).to(NoOpLogcatActionHelper.class).in(Singleton.class);
    bind(DeviceOpsStubProvider.class).to(NoOpDeviceOpsStubProvider.class).in(Singleton.class);
    bind(RunningTestInfoProvider.class).to(NoOpRunningTestInfoProvider.class).in(Singleton.class);
    bind(DeviceTestHistoryProvider.class)
        .to(NoOpDeviceTestHistoryProvider.class)
        .in(Singleton.class);
    bind(RemoteControlUrlBuilder.class).to(NoOpRemoteControlUrlBuilder.class);
    bind(ScreenshotActionHelper.class).to(NoOpScreenshotActionHelper.class).in(Singleton.class);
    bind(PrepareDeviceActionHelper.class)
        .to(NoOpPrepareDeviceActionHelper.class)
        .in(Singleton.class);
    bind(WifiCredentialsStore.class).to(NoOpWifiCredentialsStore.class).in(Singleton.class);
    bind(GroupMembershipProvider.class).to(NoOpGroupMembershipProvider.class).in(Singleton.class);
    bind(IamPermissionChecker.class).to(NoOpIamPermissionChecker.class).in(Singleton.class);
    bind(TestbedConfigBuilder.class).to(OssTestbedConfigBuilderImpl.class).in(Singleton.class);
    bind(ConfigPusherHelper.class).to(NoOpConfigPusherHelper.class).in(Singleton.class);
    bind(BatchDeviceConfigPolicy.class).to(OssBatchDeviceConfigPolicy.class).in(Singleton.class);
  }

  private static final class NoOpGroupMembershipProvider implements GroupMembershipProvider {
    @Override
    public ListenableFuture<Boolean> isMemberOfAny(String username, List<String> groupNames) {
      return immediateFuture(false);
    }
  }

  private static final class NoOpIamPermissionChecker implements IamPermissionChecker {
    @Override
    public ListenableFuture<Boolean> canConfigDevice(String deviceId, UniverseScope universe) {
      return immediateFuture(true);
    }

    @Override
    public ListenableFuture<Boolean> canConfigHost(String hostName, UniverseScope universe) {
      return immediateFuture(true);
    }

    @Override
    public ListenableFuture<Boolean> canExecHost(String hostName, UniverseScope universe) {
      return immediateFuture(true);
    }
  }
}
