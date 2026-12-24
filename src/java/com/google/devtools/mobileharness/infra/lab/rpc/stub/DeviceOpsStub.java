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

package com.google.devtools.mobileharness.infra.lab.rpc.stub;

import com.google.common.util.concurrent.ListenableFuture;
import com.google.devtools.common.metrics.stability.rpc.RpcExceptionWithErrorId;
import com.google.devtools.mobileharness.shared.constant.closeable.NonThrowingAutoCloseable;
import com.google.wireless.qa.mobileharness.lab.proto.DeviceOpsServ.GetDeviceDebugInfoRequest;
import com.google.wireless.qa.mobileharness.lab.proto.DeviceOpsServ.GetDeviceDebugInfoResponse;
import com.google.wireless.qa.mobileharness.lab.proto.DeviceOpsServ.GetDeviceLogRequest;
import com.google.wireless.qa.mobileharness.lab.proto.DeviceOpsServ.GetDeviceLogResponse;
import com.google.wireless.qa.mobileharness.lab.proto.DeviceOpsServ.PrepareDevicesRequest;
import com.google.wireless.qa.mobileharness.lab.proto.DeviceOpsServ.PrepareDevicesResponse;
import com.google.wireless.qa.mobileharness.lab.proto.DeviceOpsServ.RunTroubleshootScriptRequest;
import com.google.wireless.qa.mobileharness.lab.proto.DeviceOpsServ.RunTroubleshootScriptResponse;
import com.google.wireless.qa.mobileharness.lab.proto.DeviceOpsServ.TakeScreenshotRequest;
import com.google.wireless.qa.mobileharness.lab.proto.DeviceOpsServ.TakeScreenshotResponse;
import javax.annotation.Nullable;

/** RPC stub interface for talking to Lab Server for DeviceOpsService. */
public interface DeviceOpsStub extends NonThrowingAutoCloseable {

  TakeScreenshotResponse takeScreenshot(TakeScreenshotRequest request)
      throws RpcExceptionWithErrorId;

  default TakeScreenshotResponse takeScreenshot(
      TakeScreenshotRequest request, @Nullable String impersonationUser)
      throws RpcExceptionWithErrorId {
    return takeScreenshot(request);
  }

  /** Takes a screenshot of a device asynchronously. */
  ListenableFuture<TakeScreenshotResponse> takeScreenshotAsync(TakeScreenshotRequest request);

  /** Takes a screenshot of a device asynchronously with optional client RPC authority. */
  default ListenableFuture<TakeScreenshotResponse> takeScreenshotAsync(
      TakeScreenshotRequest request, boolean useClientRpcAuthority) {
    return takeScreenshotAsync(request);
  }

  GetDeviceLogResponse getDeviceLog(GetDeviceLogRequest request) throws RpcExceptionWithErrorId;

  default GetDeviceLogResponse getDeviceLog(
      GetDeviceLogRequest request, @Nullable String impersonationUser)
      throws RpcExceptionWithErrorId {
    return getDeviceLog(request);
  }

  /** Gets the device log asynchronously. */
  ListenableFuture<GetDeviceLogResponse> getDeviceLogAsync(GetDeviceLogRequest request);

  /** Gets the device log asynchronously with optional client RPC authority. */
  default ListenableFuture<GetDeviceLogResponse> getDeviceLogAsync(
      GetDeviceLogRequest request, boolean useClientRpcAuthority) {
    return getDeviceLogAsync(request);
  }

  GetDeviceDebugInfoResponse getDeviceDebugInfo(GetDeviceDebugInfoRequest request)
      throws RpcExceptionWithErrorId;

  default GetDeviceDebugInfoResponse getDeviceDebugInfo(
      GetDeviceDebugInfoRequest request, @Nullable String impersonationUser)
      throws RpcExceptionWithErrorId {
    return getDeviceDebugInfo(request);
  }

  /** Gets the device debug info asynchronously. */
  ListenableFuture<GetDeviceDebugInfoResponse> getDeviceDebugInfoAsync(
      GetDeviceDebugInfoRequest request);

  /** Gets the device debug info asynchronously with optional client RPC authority. */
  default ListenableFuture<GetDeviceDebugInfoResponse> getDeviceDebugInfoAsync(
      GetDeviceDebugInfoRequest request, boolean useClientRpcAuthority) {
    return getDeviceDebugInfoAsync(request);
  }

  RunTroubleshootScriptResponse runTroubleshootScript(RunTroubleshootScriptRequest request)
      throws RpcExceptionWithErrorId;

  default RunTroubleshootScriptResponse runTroubleshootScript(
      RunTroubleshootScriptRequest request, @Nullable String impersonationUser)
      throws RpcExceptionWithErrorId {
    return runTroubleshootScript(request);
  }

  /** Runs a troubleshoot script asynchronously. */
  ListenableFuture<RunTroubleshootScriptResponse> runTroubleshootScriptAsync(
      RunTroubleshootScriptRequest request);

  /**
   * Asks the lab to pull the latest config and prepare the given devices again. Returns after the
   * lab looks up the devices: the response says whether each device is accepted, skipped or not
   * found. The accepted devices are prepared in the background.
   */
  PrepareDevicesResponse prepareDevices(PrepareDevicesRequest request)
      throws RpcExceptionWithErrorId;

  /**
   * Same as {@link #prepareDevices(PrepareDevicesRequest)}, impersonating the given user. A null
   * {@code impersonationUser} means no impersonation: the call uses the stub's own identity.
   * Implementations that can't impersonate throw {@link UnsupportedOperationException} for a
   * non-null {@code impersonationUser}, instead of sending the request under their own identity.
   */
  PrepareDevicesResponse prepareDevices(
      PrepareDevicesRequest request, @Nullable String impersonationUser)
      throws RpcExceptionWithErrorId;

  /** Asynchronous version of {@link #prepareDevices(PrepareDevicesRequest)}. */
  ListenableFuture<PrepareDevicesResponse> prepareDevicesAsync(PrepareDevicesRequest request);

  /**
   * Same as {@link #prepareDevicesAsync(PrepareDevicesRequest)}, using the client RPC authority if
   * {@code useClientRpcAuthority} is true. Implementations that don't support the client RPC
   * authority throw {@link UnsupportedOperationException} when it is true, instead of sending the
   * request under their own identity.
   */
  ListenableFuture<PrepareDevicesResponse> prepareDevicesAsync(
      PrepareDevicesRequest request, boolean useClientRpcAuthority);
}
