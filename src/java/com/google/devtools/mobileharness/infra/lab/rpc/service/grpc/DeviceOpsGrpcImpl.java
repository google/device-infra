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

package com.google.devtools.mobileharness.infra.lab.rpc.service.grpc;

import com.google.devtools.common.metrics.stability.rpc.grpc.GrpcServiceUtil;
import com.google.devtools.mobileharness.infra.controller.device.LocalDeviceManager;
import com.google.devtools.mobileharness.infra.lab.rpc.service.DeviceOpsServiceImpl;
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
import com.google.wireless.qa.mobileharness.lab.proto.DeviceOpsServiceGrpc;
import com.google.wireless.qa.mobileharness.lab.proto.DeviceOpsServiceGrpc.DeviceOpsServiceImplBase;
import io.grpc.stub.StreamObserver;

/** gRPC service class for DeviceOpsService. */
public class DeviceOpsGrpcImpl extends DeviceOpsServiceImplBase {

  private final DeviceOpsServiceImpl base;

  public DeviceOpsGrpcImpl(LocalDeviceManager deviceManager) {
    this(new DeviceOpsServiceImpl(deviceManager));
  }

  /** Creates the gRPC service on a service logic instance that may be shared with Stubby. */
  public DeviceOpsGrpcImpl(DeviceOpsServiceImpl base) {
    this.base = base;
  }

  @Override
  public void takeScreenshot(
      TakeScreenshotRequest req, StreamObserver<TakeScreenshotResponse> responseObserver) {
    GrpcServiceUtil.invoke(
        req,
        responseObserver,
        base::takeScreenshot,
        DeviceOpsServiceGrpc.getServiceDescriptor(),
        DeviceOpsServiceGrpc.getTakeScreenshotMethod());
  }

  @Override
  public void getDeviceLog(
      GetDeviceLogRequest req, StreamObserver<GetDeviceLogResponse> responseObserver) {
    GrpcServiceUtil.invoke(
        req,
        responseObserver,
        base::getDeviceLog,
        DeviceOpsServiceGrpc.getServiceDescriptor(),
        DeviceOpsServiceGrpc.getGetDeviceLogMethod());
  }

  @Override
  public void getDeviceDebugInfo(
      GetDeviceDebugInfoRequest req, StreamObserver<GetDeviceDebugInfoResponse> responseObserver) {
    GrpcServiceUtil.invoke(
        req,
        responseObserver,
        base::getDeviceDebugInfo,
        DeviceOpsServiceGrpc.getServiceDescriptor(),
        DeviceOpsServiceGrpc.getGetDeviceDebugInfoMethod());
  }

  @Override
  public void runTroubleshootScript(
      RunTroubleshootScriptRequest req,
      StreamObserver<RunTroubleshootScriptResponse> responseObserver) {
    GrpcServiceUtil.invoke(
        req,
        responseObserver,
        base::runTroubleshootScript,
        DeviceOpsServiceGrpc.getServiceDescriptor(),
        DeviceOpsServiceGrpc.getRunTroubleshootScriptMethod());
  }

  @Override
  public void prepareDevices(
      PrepareDevicesRequest req, StreamObserver<PrepareDevicesResponse> responseObserver) {
    GrpcServiceUtil.invoke(
        req,
        responseObserver,
        base::prepareDevices,
        DeviceOpsServiceGrpc.getServiceDescriptor(),
        DeviceOpsServiceGrpc.getPrepareDevicesMethod());
  }
}
