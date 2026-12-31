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

import com.google.common.util.concurrent.ListenableFuture;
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
import java.util.Optional;

/** Interface for the core logic of the Host Service. */
public interface HostServiceLogic {
  ListenableFuture<HostHeaderInfo> getHostHeaderInfo(GetHostHeaderInfoRequest request);

  ListenableFuture<HostOverviewPageData> getHostOverview(GetHostOverviewRequest request);

  ListenableFuture<GetHostDeviceSummariesResponse> getHostDeviceSummaries(
      GetHostDeviceSummariesRequest request);

  ListenableFuture<GetHostDebugInfoResponse> getHostDebugInfo(GetHostDebugInfoRequest request);

  ListenableFuture<GetPopularFlagsResponse> getPopularFlags(GetPopularFlagsRequest request);

  ListenableFuture<UpdatePassThroughFlagsResponse> updatePassThroughFlags(
      UpdatePassThroughFlagsRequest request);

  ListenableFuture<PreflightLabServerReleaseResponse> preflightLabServerRelease(
      PreflightLabServerReleaseRequest request, Optional<String> username);

  ListenableFuture<PreflightLabServerLifecycleResponse> preflightLabServerLifecycle(
      PreflightLabServerLifecycleRequest request, Optional<String> username);

  ListenableFuture<DecommissionMissingDevicesResponse> decommissionMissingDevices(
      DecommissionMissingDevicesRequest request);

  ListenableFuture<CheckRemoteControlEligibilityResponse> checkRemoteControlEligibility(
      CheckRemoteControlEligibilityRequest request, Optional<String> username);

  ListenableFuture<RemoteControlDevicesResponse> remoteControlDevices(
      RemoteControlDevicesRequest request, Optional<String> username);

  ListenableFuture<DecommissionHostResponse> decommissionHost(DecommissionHostRequest request);

  ListenableFuture<ReleaseLabServerResponse> releaseLabServer(ReleaseLabServerRequest request);

  ListenableFuture<StartLabServerResponse> startLabServer(StartLabServerRequest request);

  ListenableFuture<RestartLabServerResponse> restartLabServer(RestartLabServerRequest request);

  ListenableFuture<StopLabServerResponse> stopLabServer(StopLabServerRequest request);

  ListenableFuture<RunTroubleshootScriptResponse> runTroubleshootScript(
      RunTroubleshootScriptRequest request);

  ListenableFuture<ListTroubleshootScriptsResponse> listTroubleshootScripts(
      ListTroubleshootScriptsRequest request);

  ListenableFuture<BatchPreflightLabServerReleaseResponse> batchPreflightLabServerRelease(
      BatchPreflightLabServerReleaseRequest request, Optional<String> username);

  ListenableFuture<BatchReleaseLabServersResponse> batchReleaseLabServers(
      BatchReleaseLabServersRequest request, Optional<String> username);

  ListenableFuture<ReinitializeDevicesResponse> reinitializeDevices(
      ReinitializeDevicesRequest request);
}
