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

package com.google.devtools.mobileharness.infra.controller.device.provider;

import com.google.common.base.CharMatcher;
import com.google.common.collect.ImmutableList;
import com.google.devtools.mobileharness.api.model.error.InfraErrorId;
import com.google.devtools.mobileharness.api.model.error.MobileHarnessException;
import com.google.devtools.mobileharness.api.model.lab.DeviceId;
import com.google.devtools.mobileharness.api.model.lab.DeviceInfo;
import com.google.devtools.mobileharness.api.model.lab.LiteDeviceInfoFactory;
import com.google.devtools.mobileharness.api.model.proto.Device.DeviceDimension;
import com.google.devtools.mobileharness.api.model.proto.Device.DeviceFeature;
import com.google.wireless.qa.mobileharness.shared.api.ClassUtil;
import com.google.wireless.qa.mobileharness.shared.api.device.Device;
import com.google.wireless.qa.mobileharness.shared.api.device.DeviceFactory;
import com.google.wireless.qa.mobileharness.shared.constant.Dimension;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;
import javax.inject.Inject;

/** Provides devices created from DeviceFeatures. */
public class AllocatedDeviceProvider implements DeviceProvider {

  private static final Pattern LEGAL_DEVICE_ID_PATTERN = Pattern.compile("^[a-zA-Z0-9_\\-.:]*$");

  private final DeviceFactory deviceFactory;

  @Inject
  AllocatedDeviceProvider(DeviceFactory deviceFactory) {
    this.deviceFactory = deviceFactory;
  }

  @Override
  public ImmutableList<Device> getDevices(
      List<String> deviceIds, List<DeviceFeature> deviceFeatures) throws MobileHarnessException {
    if (deviceIds.size() != deviceFeatures.size()) {
      throw new MobileHarnessException(
          InfraErrorId.LAB_DEVICE_PROVIDER_DEVICE_FEATURE_SIZE_MISMATCH,
          "deviceIds and deviceFeatures size mismatch");
    }
    ImmutableList.Builder<Device> devices = ImmutableList.builder();
    for (int i = 0; i < deviceIds.size(); i++) {
      devices.add(createDeviceFromFeature(deviceIds.get(i), deviceFeatures.get(i)));
    }
    return devices.build();
  }

  private Device createDeviceFromFeature(String deviceId, DeviceFeature feature)
      throws MobileHarnessException {
    if (deviceId.isEmpty() || !isLegalIdentifier(deviceId)) {
      throw new MobileHarnessException(
          InfraErrorId.LAB_DEVICE_PROVIDER_GET_DEVICE_ERROR,
          String.format(
              "Device ID '%s' unsupported.",
              CharMatcher.javaIsoControl().replaceFrom(deviceId, '?')));
    }
    String deviceClassName =
        findSupportedDimension(feature, Dimension.Name.DEVICE_CLASS_NAME)
            .orElseThrow(() ->
                new MobileHarnessException(
                    InfraErrorId.LAB_DEVICE_PROVIDER_GET_DEVICE_ERROR,
                    String.format(
                        "Dimension 'device_class_name' missing from DeviceFeature:\n%s", feature)));
    String controlId =
        findSupportedDimension(feature, Dimension.Name.CONTROL_ID)
            .filter(value -> !value.isEmpty() && isLegalIdentifier(value))
            .orElse(deviceId);
    boolean isUuidVolatile =
        findSupportedDimension(feature, Dimension.Name.UUID_VOLATILE)
            .map(Boolean::parseBoolean)
            .orElse(false);

    Class<? extends Device> deviceClass = ClassUtil.getDeviceClass(deviceClassName);
    DeviceInfo isolatedInfo =
        LiteDeviceInfoFactory.create(DeviceId.of(controlId, /* uuid= */ deviceId, isUuidVolatile));
    isolatedInfo.deviceTypes().addAll(feature.getTypeList());
    isolatedInfo.supportedDrivers().addAll(feature.getDriverList());
    isolatedInfo.supportedDecorators().addAll(feature.getDecoratorList());
    feature
        .getCompositeDimension()
        .getSupportedDimensionList()
        .forEach(d -> isolatedInfo.dimensions().supported().add(d.getName(), d.getValue()));
    feature
        .getCompositeDimension()
        .getRequiredDimensionList()
        .forEach(d -> isolatedInfo.dimensions().required().add(d.getName(), d.getValue()));
    feature
        .getProperties()
        .getPropertyList()
        .forEach(p -> isolatedInfo.properties().put(p.getName(), p.getValue()));

    return deviceFactory.createDevice(deviceClass, controlId, isolatedInfo);
  }

  private static Optional<String> findSupportedDimension(
      DeviceFeature feature, Dimension.Name dimensionName) {
    String name = dimensionName.lowerCaseName();
    return feature.getCompositeDimension().getSupportedDimensionList().stream()
        .filter(d -> d.getName().equals(name))
        .findFirst()
        .map(DeviceDimension::getValue);
  }

  private static boolean isLegalIdentifier(String value) {
    return LEGAL_DEVICE_ID_PATTERN.matcher(value).matches()
        && !value.equals(".")
        && !value.contains("..");
  }
}
