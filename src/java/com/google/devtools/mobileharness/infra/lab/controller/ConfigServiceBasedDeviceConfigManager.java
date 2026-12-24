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

package com.google.devtools.mobileharness.infra.lab.controller;

import static com.google.common.collect.ImmutableList.toImmutableList;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.common.flogger.FluentLogger;
import com.google.devtools.common.metrics.stability.rpc.RpcExceptionWithErrorId;
import com.google.devtools.mobileharness.api.deviceconfig.proto.Basic.BasicDeviceConfig;
import com.google.devtools.mobileharness.api.deviceconfig.proto.Basic.WifiConfig;
import com.google.devtools.mobileharness.api.deviceconfig.proto.Device.DeviceConfig;
import com.google.devtools.mobileharness.api.deviceconfig.proto.Device.DeviceLocator;
import com.google.devtools.mobileharness.api.deviceconfig.proto.Device.DeviceLocatorConfigPair;
import com.google.devtools.mobileharness.api.deviceconfig.proto.DeviceConfigServiceProto.GetDeviceConfigsRequest;
import com.google.devtools.mobileharness.api.deviceconfig.proto.DeviceConfigServiceProto.GetGlobalConfigRequest;
import com.google.devtools.mobileharness.api.deviceconfig.proto.DeviceConfigServiceProto.GetLabConfigRequest;
import com.google.devtools.mobileharness.api.deviceconfig.proto.DeviceConfigServiceProto.GetLabConfigResponse;
import com.google.devtools.mobileharness.api.deviceconfig.proto.DeviceConfigServiceProto.UpdateDeviceConfigsRequest;
import com.google.devtools.mobileharness.api.deviceconfig.proto.DeviceConfigServiceProto.UpdateDeviceConfigsResponse;
import com.google.devtools.mobileharness.api.deviceconfig.proto.Lab.LabConfig;
import com.google.devtools.mobileharness.api.model.error.InfraErrorId;
import com.google.devtools.mobileharness.api.model.error.MobileHarnessException;
import com.google.devtools.mobileharness.api.model.proto.Device.DeviceCompositeDimension;
import com.google.devtools.mobileharness.infra.controller.device.DeviceIdManager;
import com.google.devtools.mobileharness.infra.controller.device.LocalDeviceManager;
import com.google.devtools.mobileharness.infra.controller.device.config.ApiConfig;
import com.google.devtools.mobileharness.service.deviceconfig.rpc.stub.DeviceConfigStub;
import com.google.errorprone.annotations.CanIgnoreReturnValue;
import java.util.List;
import java.util.Optional;

/** The device config manager based on Device Config service. */
public class ConfigServiceBasedDeviceConfigManager extends DeviceConfigManager {
  private static final FluentLogger logger = FluentLogger.forEnclosingClass();
  private final DeviceConfigStub deviceConfigStub;

  public ConfigServiceBasedDeviceConfigManager(
      LocalDeviceManager localDeviceManager,
      DeviceIdManager deviceIdManager,
      ApiConfig apiConfig,
      String hostName,
      DeviceConfigStub deviceConfigStub) {
    super(localDeviceManager, deviceIdManager, apiConfig, hostName);
    this.deviceConfigStub = deviceConfigStub;
  }

  @Override
  protected Optional<LabConfig> loadLabConfig(String hostName) throws MobileHarnessException {
    logger.atInfo().log("Load lab config from config service.");
    GetLabConfigResponse labConfigResponse;
    try {
      labConfigResponse =
          deviceConfigStub.getLabConfig(
              GetLabConfigRequest.newBuilder().setLabHost(hostName).build());
    } catch (RpcExceptionWithErrorId e) {
      throw new MobileHarnessException(
          InfraErrorId.LAB_GET_CONFIG_FROM_CONFIG_SERVER_ERROR,
          String.format("Failed to get lab config for host %s.", hostName),
          e);
    }
    return labConfigResponse.hasLabConfig()
        ? Optional.of(labConfigResponse.getLabConfig())
        : Optional.empty();
  }

  @Override
  protected void storeLabConfig(LabConfig labConfig) throws MobileHarnessException {}

  @Override
  protected List<DeviceConfig> loadDeviceConfigs(List<DeviceLocator> deviceLocators)
      throws MobileHarnessException {
    GetDeviceConfigsRequest deviceConfigsRequest =
        GetDeviceConfigsRequest.newBuilder().addAllDeviceLocator(deviceLocators).build();
    logger.atInfo().log("GetDeviceConfigs: %s", deviceConfigsRequest);
    try {
      return deviceConfigStub.getDeviceConfigs(deviceConfigsRequest).getDeviceConfigList();
    } catch (RpcExceptionWithErrorId e) {
      throw new MobileHarnessException(
          InfraErrorId.LAB_GET_CONFIG_FROM_CONFIG_SERVER_ERROR,
          String.format("Failed to get device config for devices: %s", deviceConfigsRequest),
          e);
    }
  }

  @Override
  protected Optional<BasicDeviceConfig> loadDeviceConfigTemplate() throws MobileHarnessException {
    BasicDeviceConfig deviceConfigTemplate;
    try {
      deviceConfigTemplate =
          deviceConfigStub
              .getGlobalConfig(GetGlobalConfigRequest.getDefaultInstance())
              .getGlobalConfig()
              .getDeviceConfigTemplate();
    } catch (RpcExceptionWithErrorId e) {
      throw new MobileHarnessException(
          InfraErrorId.LAB_GET_CONFIG_FROM_CONFIG_SERVER_ERROR,
          "Failed to get global config for device config template.",
          e);
    }
    return isEmptyTemplate(deviceConfigTemplate)
        ? Optional.empty()
        : Optional.of(deviceConfigTemplate);
  }

  @SuppressWarnings("deprecation") // Checks deprecated default_wifi submessage for emptiness.
  private static boolean isEmptyTemplate(BasicDeviceConfig template) {
    if (template.equals(BasicDeviceConfig.getDefaultInstance())) {
      return true;
    }
    BasicDeviceConfig.Builder normalized = template.toBuilder();
    if (template.hasCompositeDimension()
        && template.getCompositeDimension().equals(DeviceCompositeDimension.getDefaultInstance())) {
      normalized.clearCompositeDimension();
    }
    if (template.hasDefaultWifi()
        && template.getDefaultWifi().equals(WifiConfig.getDefaultInstance())) {
      normalized.clearDefaultWifi();
    }
    return normalized.build().equals(BasicDeviceConfig.getDefaultInstance());
  }

  @Override
  protected void storeDeviceConfigs(List<DeviceLocatorConfigPair> deviceConfigs)
      throws MobileHarnessException {
    // In OSS (and when using the external config service in Google3), lab servers do not store
    // lab-default or fallback device configs here; only template copies (via
    // storeDeviceConfigsFromTemplate) are stored by the lab server. Outside the lab server, users
    // and Lab Console can still store device configs directly against the Device Config service.
  }

  @Override
  protected ImmutableMap<String, String> storeDeviceConfigsFromTemplate(
      List<DeviceLocatorConfigPair> deviceConfigs) throws MobileHarnessException {
    return ImmutableMap.copyOf(updateDeviceConfigs(deviceConfigs).getErrorMessageMap());
  }

  @CanIgnoreReturnValue
  private UpdateDeviceConfigsResponse updateDeviceConfigs(
      List<DeviceLocatorConfigPair> deviceConfigs) throws MobileHarnessException {
    UpdateDeviceConfigsRequest request =
        UpdateDeviceConfigsRequest.newBuilder()
            .setClient("lab")
            .addAllDeviceLocatorConfig(deviceConfigs)
            .build();
    ImmutableList<String> deviceUuids =
        deviceConfigs.stream()
            .map(pair -> pair.getDeviceLocator().getDeviceUuid())
            .collect(toImmutableList());
    logger.atInfo().log(
        "Update device configs to device config service (count=%d, devices=%s).",
        deviceUuids.size(), deviceUuids);
    try {
      return deviceConfigStub.updateDeviceConfigs(request);
    } catch (RpcExceptionWithErrorId e) {
      throw new MobileHarnessException(
          InfraErrorId.LAB_STORE_CONFIG_TO_CONFIG_SERVER_ERROR,
          String.format(
              "Failed to store device configs (count=%d, devices=%s).",
              deviceUuids.size(), deviceUuids),
          e);
    }
  }

  @Override
  protected void onDeviceConfigUpdatedToLocal()
      throws MobileHarnessException, InterruptedException {}
}
