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

package com.google.devtools.mobileharness.fe.v6.service.host;

import static com.google.common.util.concurrent.Futures.immediateFailedFuture;
import static com.google.common.util.concurrent.Futures.immediateFuture;

import com.google.common.util.concurrent.ListenableFuture;
import com.google.devtools.mobileharness.fe.v6.service.errors.FeServiceException;
import com.google.devtools.mobileharness.fe.v6.service.host.handlers.CheckRemoteControlEligibilityHandler;
import com.google.devtools.mobileharness.fe.v6.service.host.handlers.DecommissionHostHandler;
import com.google.devtools.mobileharness.fe.v6.service.host.handlers.DecommissionMissingDevicesHandler;
import com.google.devtools.mobileharness.fe.v6.service.host.handlers.GetHostDebugInfoHandler;
import com.google.devtools.mobileharness.fe.v6.service.host.handlers.GetHostDeviceSummariesHandler;
import com.google.devtools.mobileharness.fe.v6.service.host.handlers.GetHostHeaderInfoHandler;
import com.google.devtools.mobileharness.fe.v6.service.host.handlers.GetHostOverviewHandler;
import com.google.devtools.mobileharness.fe.v6.service.host.handlers.PreflightLabServerLifecycleHandler;
import com.google.devtools.mobileharness.fe.v6.service.host.handlers.PreflightLabServerReleaseHandler;
import com.google.devtools.mobileharness.fe.v6.service.host.handlers.ReinitializeDevicesHandler;
import com.google.devtools.mobileharness.fe.v6.service.host.handlers.ReleaseLabServerHandler;
import com.google.devtools.mobileharness.fe.v6.service.host.handlers.RemoteControlDevicesHandler;
import com.google.devtools.mobileharness.fe.v6.service.host.handlers.RestartLabServerHandler;
import com.google.devtools.mobileharness.fe.v6.service.host.handlers.StartLabServerHandler;
import com.google.devtools.mobileharness.fe.v6.service.host.handlers.StopLabServerHandler;
import com.google.devtools.mobileharness.fe.v6.service.host.handlers.TroubleshootScriptHandler;
import com.google.devtools.mobileharness.fe.v6.service.host.handlers.UpdatePassThroughFlagsHandler;
import com.google.devtools.mobileharness.fe.v6.service.proto.host.BatchPreflightLabServerReleaseRequest;
import com.google.devtools.mobileharness.fe.v6.service.proto.host.BatchPreflightLabServerReleaseResponse;
import com.google.devtools.mobileharness.fe.v6.service.proto.host.BatchReleaseLabServersRequest;
import com.google.devtools.mobileharness.fe.v6.service.proto.host.BatchReleaseLabServersResponse;
import com.google.devtools.mobileharness.fe.v6.service.proto.host.CheckRemoteControlEligibilityRequest;
import com.google.devtools.mobileharness.fe.v6.service.proto.host.CheckRemoteControlEligibilityResponse;
import com.google.devtools.mobileharness.fe.v6.service.proto.host.DecommissionHostRequest;
import com.google.devtools.mobileharness.fe.v6.service.proto.host.DecommissionHostResponse;
import com.google.devtools.mobileharness.fe.v6.service.proto.host.DecommissionMissingDevicesRequest;
import com.google.devtools.mobileharness.fe.v6.service.proto.host.DecommissionMissingDevicesResponse;
import com.google.devtools.mobileharness.fe.v6.service.proto.host.GetHostDebugInfoRequest;
import com.google.devtools.mobileharness.fe.v6.service.proto.host.GetHostDebugInfoResponse;
import com.google.devtools.mobileharness.fe.v6.service.proto.host.GetHostDeviceSummariesRequest;
import com.google.devtools.mobileharness.fe.v6.service.proto.host.GetHostDeviceSummariesResponse;
import com.google.devtools.mobileharness.fe.v6.service.proto.host.GetHostHeaderInfoRequest;
import com.google.devtools.mobileharness.fe.v6.service.proto.host.GetHostOverviewRequest;
import com.google.devtools.mobileharness.fe.v6.service.proto.host.GetPopularFlagsRequest;
import com.google.devtools.mobileharness.fe.v6.service.proto.host.GetPopularFlagsResponse;
import com.google.devtools.mobileharness.fe.v6.service.proto.host.HostHeaderInfo;
import com.google.devtools.mobileharness.fe.v6.service.proto.host.HostOverviewPageData;
import com.google.devtools.mobileharness.fe.v6.service.proto.host.ListTroubleshootScriptsRequest;
import com.google.devtools.mobileharness.fe.v6.service.proto.host.ListTroubleshootScriptsResponse;
import com.google.devtools.mobileharness.fe.v6.service.proto.host.PreflightLabServerLifecycleRequest;
import com.google.devtools.mobileharness.fe.v6.service.proto.host.PreflightLabServerLifecycleResponse;
import com.google.devtools.mobileharness.fe.v6.service.proto.host.PreflightLabServerReleaseRequest;
import com.google.devtools.mobileharness.fe.v6.service.proto.host.PreflightLabServerReleaseResponse;
import com.google.devtools.mobileharness.fe.v6.service.proto.host.ReinitializeDevicesRequest;
import com.google.devtools.mobileharness.fe.v6.service.proto.host.ReinitializeDevicesResponse;
import com.google.devtools.mobileharness.fe.v6.service.proto.host.ReleaseLabServerRequest;
import com.google.devtools.mobileharness.fe.v6.service.proto.host.ReleaseLabServerResponse;
import com.google.devtools.mobileharness.fe.v6.service.proto.host.RemoteControlDevicesRequest;
import com.google.devtools.mobileharness.fe.v6.service.proto.host.RemoteControlDevicesResponse;
import com.google.devtools.mobileharness.fe.v6.service.proto.host.RestartLabServerRequest;
import com.google.devtools.mobileharness.fe.v6.service.proto.host.RestartLabServerResponse;
import com.google.devtools.mobileharness.fe.v6.service.proto.host.RunTroubleshootScriptRequest;
import com.google.devtools.mobileharness.fe.v6.service.proto.host.RunTroubleshootScriptResponse;
import com.google.devtools.mobileharness.fe.v6.service.proto.host.StartLabServerRequest;
import com.google.devtools.mobileharness.fe.v6.service.proto.host.StartLabServerResponse;
import com.google.devtools.mobileharness.fe.v6.service.proto.host.StopLabServerRequest;
import com.google.devtools.mobileharness.fe.v6.service.proto.host.StopLabServerResponse;
import com.google.devtools.mobileharness.fe.v6.service.proto.host.UpdatePassThroughFlagsRequest;
import com.google.devtools.mobileharness.fe.v6.service.proto.host.UpdatePassThroughFlagsResponse;
import com.google.devtools.mobileharness.fe.v6.service.util.Environment;
import com.google.devtools.mobileharness.fe.v6.service.util.UniverseFactory;
import com.google.devtools.mobileharness.fe.v6.service.util.UniverseScope;
import java.util.Optional;
import javax.inject.Inject;
import javax.inject.Singleton;

/** Common implementation of {@link HostServiceLogic}. */
@Singleton
public final class HostServiceLogicImpl implements HostServiceLogic {

  private static final String BATCH_RELEASE_UNIMPLEMENTED_MESSAGE =
      "Batch Lab Server release is not implemented yet";

  private final GetHostOverviewHandler getHostOverviewHandler;
  private final GetHostDeviceSummariesHandler getHostDeviceSummariesHandler;
  private final CheckRemoteControlEligibilityHandler checkRemoteControlEligibilityHandler;
  private final RemoteControlDevicesHandler remoteControlDevicesHandler;
  private final GetHostHeaderInfoHandler getHostHeaderInfoHandler;
  private final DecommissionHostHandler decommissionHostHandler;
  private final DecommissionMissingDevicesHandler decommissionMissingDevicesHandler;
  private final PreflightLabServerLifecycleHandler preflightLabServerLifecycleHandler;
  private final PreflightLabServerReleaseHandler preflightLabServerReleaseHandler;
  private final ReleaseLabServerHandler releaseLabServerHandler;
  private final StartLabServerHandler startLabServerHandler;
  private final RestartLabServerHandler restartLabServerHandler;
  private final StopLabServerHandler stopLabServerHandler;
  private final UpdatePassThroughFlagsHandler updatePassThroughFlagsHandler;
  private final TroubleshootScriptHandler troubleshootScriptHandler;
  private final GetHostDebugInfoHandler getHostDebugInfoHandler;
  private final ReinitializeDevicesHandler reinitializeDevicesHandler;
  private final Environment environment;
  private final UniverseFactory universeFactory;

  @Inject
  HostServiceLogicImpl(
      GetHostOverviewHandler getHostOverviewHandler,
      GetHostDeviceSummariesHandler getHostDeviceSummariesHandler,
      CheckRemoteControlEligibilityHandler checkRemoteControlEligibilityHandler,
      RemoteControlDevicesHandler remoteControlDevicesHandler,
      GetHostHeaderInfoHandler getHostHeaderInfoHandler,
      DecommissionHostHandler decommissionHostHandler,
      DecommissionMissingDevicesHandler decommissionMissingDevicesHandler,
      PreflightLabServerLifecycleHandler preflightLabServerLifecycleHandler,
      PreflightLabServerReleaseHandler preflightLabServerReleaseHandler,
      ReleaseLabServerHandler releaseLabServerHandler,
      StartLabServerHandler startLabServerHandler,
      RestartLabServerHandler restartLabServerHandler,
      StopLabServerHandler stopLabServerHandler,
      UpdatePassThroughFlagsHandler updatePassThroughFlagsHandler,
      TroubleshootScriptHandler troubleshootScriptHandler,
      GetHostDebugInfoHandler getHostDebugInfoHandler,
      ReinitializeDevicesHandler reinitializeDevicesHandler,
      Environment environment,
      UniverseFactory universeFactory) {
    this.getHostOverviewHandler = getHostOverviewHandler;
    this.getHostDeviceSummariesHandler = getHostDeviceSummariesHandler;
    this.checkRemoteControlEligibilityHandler = checkRemoteControlEligibilityHandler;
    this.remoteControlDevicesHandler = remoteControlDevicesHandler;
    this.getHostHeaderInfoHandler = getHostHeaderInfoHandler;
    this.decommissionHostHandler = decommissionHostHandler;
    this.decommissionMissingDevicesHandler = decommissionMissingDevicesHandler;
    this.preflightLabServerLifecycleHandler = preflightLabServerLifecycleHandler;
    this.preflightLabServerReleaseHandler = preflightLabServerReleaseHandler;
    this.releaseLabServerHandler = releaseLabServerHandler;
    this.startLabServerHandler = startLabServerHandler;
    this.restartLabServerHandler = restartLabServerHandler;
    this.stopLabServerHandler = stopLabServerHandler;
    this.updatePassThroughFlagsHandler = updatePassThroughFlagsHandler;
    this.troubleshootScriptHandler = troubleshootScriptHandler;
    this.getHostDebugInfoHandler = getHostDebugInfoHandler;
    this.reinitializeDevicesHandler = reinitializeDevicesHandler;
    this.environment = environment;
    this.universeFactory = universeFactory;
  }

  @Override
  public ListenableFuture<HostHeaderInfo> getHostHeaderInfo(GetHostHeaderInfoRequest request) {
    UniverseScope universe;
    try {
      universe = universeFactory.create(request.getUniverse());
    } catch (IllegalArgumentException e) {
      return immediateFailedFuture(e);
    }
    return getHostHeaderInfoHandler.getHostHeaderInfo(request, universe);
  }

  @Override
  public ListenableFuture<HostOverviewPageData> getHostOverview(GetHostOverviewRequest request) {
    UniverseScope universe;
    try {
      universe = universeFactory.create(request.getUniverse());
    } catch (IllegalArgumentException e) {
      return immediateFailedFuture(e);
    }
    return getHostOverviewHandler.getHostOverview(request, universe);
  }

  @Override
  public ListenableFuture<GetHostDeviceSummariesResponse> getHostDeviceSummaries(
      GetHostDeviceSummariesRequest request) {
    UniverseScope universe;
    try {
      universe = universeFactory.create(request.getUniverse());
    } catch (IllegalArgumentException e) {
      return immediateFailedFuture(e);
    }
    return getHostDeviceSummariesHandler.getHostDeviceSummaries(request, universe);
  }

  @Override
  public ListenableFuture<GetHostDebugInfoResponse> getHostDebugInfo(
      GetHostDebugInfoRequest request) {
    UniverseScope universe;
    try {
      universe = universeFactory.create(request.getUniverse());
    } catch (IllegalArgumentException e) {
      return immediateFailedFuture(e);
    }
    return getHostDebugInfoHandler.getHostDebugInfo(request, universe);
  }

  @Override
  public ListenableFuture<GetPopularFlagsResponse> getPopularFlags(GetPopularFlagsRequest request) {
    // TODO: Use the universe parameter.
    @SuppressWarnings("unused")
    String universe = request.getUniverse();
    // TODO: Implement this method.
    return immediateFuture(GetPopularFlagsResponse.getDefaultInstance());
  }

  @Override
  public ListenableFuture<UpdatePassThroughFlagsResponse> updatePassThroughFlags(
      UpdatePassThroughFlagsRequest request) {
    UniverseScope universe;
    try {
      universe = universeFactory.create(request.getUniverse());
    } catch (IllegalArgumentException e) {
      return immediateFailedFuture(e);
    }
    return updatePassThroughFlagsHandler.updatePassThroughFlags(request, universe);
  }

  @Override
  public ListenableFuture<PreflightLabServerReleaseResponse> preflightLabServerRelease(
      PreflightLabServerReleaseRequest request, Optional<String> username) {
    UniverseScope universe;
    try {
      universe = universeFactory.create(request.getUniverse());
    } catch (IllegalArgumentException e) {
      return immediateFailedFuture(e);
    }
    return preflightLabServerReleaseHandler.preflightLabServerRelease(request, universe, username);
  }

  @Override
  public ListenableFuture<PreflightLabServerLifecycleResponse> preflightLabServerLifecycle(
      PreflightLabServerLifecycleRequest request, Optional<String> username) {
    UniverseScope universe;
    try {
      universe = universeFactory.create(request.getUniverse());
    } catch (IllegalArgumentException e) {
      return immediateFailedFuture(e);
    }
    return preflightLabServerLifecycleHandler.preflightLabServerLifecycle(
        request, universe, username);
  }

  @Override
  public ListenableFuture<DecommissionMissingDevicesResponse> decommissionMissingDevices(
      DecommissionMissingDevicesRequest request) {
    UniverseScope universe;
    try {
      universe = universeFactory.create(request.getUniverse());
    } catch (IllegalArgumentException e) {
      return immediateFailedFuture(e);
    }
    return decommissionMissingDevicesHandler.decommissionMissingDevices(request, universe);
  }

  @Override
  public ListenableFuture<CheckRemoteControlEligibilityResponse> checkRemoteControlEligibility(
      CheckRemoteControlEligibilityRequest request, Optional<String> username) {
    UniverseScope universe;
    try {
      universe = universeFactory.create(request.getUniverse());
    } catch (IllegalArgumentException e) {
      return immediateFailedFuture(e);
    }

    return checkRemoteControlEligibilityHandler.checkRemoteControlEligibility(
        request, username, universe);
  }

  @Override
  public ListenableFuture<RemoteControlDevicesResponse> remoteControlDevices(
      RemoteControlDevicesRequest request, Optional<String> username) {
    UniverseScope universe;
    try {
      universe = universeFactory.create(request.getUniverse());
    } catch (IllegalArgumentException e) {
      return immediateFailedFuture(e);
    }
    return remoteControlDevicesHandler.remoteControlDevices(request, universe, username);
  }

  @Override
  public ListenableFuture<DecommissionHostResponse> decommissionHost(
      DecommissionHostRequest request) {
    UniverseScope universe;
    try {
      universe = universeFactory.create(request.getUniverse());
    } catch (IllegalArgumentException e) {
      return immediateFailedFuture(e);
    }
    return decommissionHostHandler.decommissionHost(request, universe);
  }

  @Override
  public ListenableFuture<ReleaseLabServerResponse> releaseLabServer(
      ReleaseLabServerRequest request) {
    UniverseScope universe;
    try {
      universe = universeFactory.create(request.getUniverse());
    } catch (IllegalArgumentException e) {
      return immediateFailedFuture(e);
    }
    return releaseLabServerHandler.releaseLabServer(request, universe);
  }

  @Override
  public ListenableFuture<StartLabServerResponse> startLabServer(StartLabServerRequest request) {
    UniverseScope universe;
    try {
      universe = universeFactory.create(request.getUniverse());
    } catch (IllegalArgumentException e) {
      return immediateFailedFuture(e);
    }
    return startLabServerHandler.startLabServer(request, universe);
  }

  @Override
  public ListenableFuture<RestartLabServerResponse> restartLabServer(
      RestartLabServerRequest request) {
    UniverseScope universe;
    try {
      universe = universeFactory.create(request.getUniverse());
    } catch (IllegalArgumentException e) {
      return immediateFailedFuture(e);
    }
    return restartLabServerHandler.restartLabServer(request, universe);
  }

  @Override
  public ListenableFuture<StopLabServerResponse> stopLabServer(StopLabServerRequest request) {
    UniverseScope universe;
    try {
      universe = universeFactory.create(request.getUniverse());
    } catch (IllegalArgumentException e) {
      return immediateFailedFuture(e);
    }
    return stopLabServerHandler.stopLabServer(request, universe);
  }

  @Override
  public ListenableFuture<RunTroubleshootScriptResponse> runTroubleshootScript(
      RunTroubleshootScriptRequest request) {
    UniverseScope universe;
    try {
      universe = universeFactory.create(request.getUniverse());
    } catch (IllegalArgumentException e) {
      return immediateFailedFuture(e);
    }
    return troubleshootScriptHandler.runTroubleshootScript(request, universe);
  }

  @Override
  public ListenableFuture<ListTroubleshootScriptsResponse> listTroubleshootScripts(
      ListTroubleshootScriptsRequest request) {
    UniverseScope universe;
    try {
      universe = universeFactory.create(request.getUniverse());
    } catch (IllegalArgumentException e) {
      return immediateFailedFuture(e);
    }

    return troubleshootScriptHandler.listTroubleshootScripts(request, universe);
  }

  @Override
  public ListenableFuture<BatchPreflightLabServerReleaseResponse> batchPreflightLabServerRelease(
      BatchPreflightLabServerReleaseRequest request, Optional<String> username) {
    return immediateFailedFuture(
        FeServiceException.unimplemented(BATCH_RELEASE_UNIMPLEMENTED_MESSAGE));
  }

  @Override
  public ListenableFuture<BatchReleaseLabServersResponse> batchReleaseLabServers(
      BatchReleaseLabServersRequest request, Optional<String> username) {
    return immediateFailedFuture(
        FeServiceException.unimplemented(BATCH_RELEASE_UNIMPLEMENTED_MESSAGE));
  }

  @Override
  public ListenableFuture<ReinitializeDevicesResponse> reinitializeDevices(
      ReinitializeDevicesRequest request) {
    if (!environment.isAts()) {
      return immediateFailedFuture(
          FeServiceException.unimplemented("ReinitializeDevices is available only in ATS."));
    }
    UniverseScope universe;
    try {
      universe = universeFactory.create(request.getUniverse());
    } catch (IllegalArgumentException e) {
      return immediateFailedFuture(e);
    }
    return reinitializeDevicesHandler.reinitializeDevices(request, universe);
  }
}
