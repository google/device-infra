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

import static com.google.common.util.concurrent.Futures.immediateFuture;

import com.google.common.util.concurrent.ListenableFuture;
import com.google.devtools.mobileharness.api.model.proto.Lab.LabLocator;
import com.google.devtools.mobileharness.fe.v6.service.util.UniverseScope;
import com.google.devtools.mobileharness.infra.lab.rpc.stub.DeviceOpsStub;

/** Provider for creating {@link DeviceOpsStub}. */
public interface DeviceOpsStubProvider {

  /** Creates a {@link DeviceOpsStub} for the given host name. */
  DeviceOpsStub createStub(String hostName, UniverseScope universe);

  /**
   * Creates a {@link DeviceOpsStub} from an already-resolved {@link LabLocator}.
   *
   * <p>Avoids an extra lab lookup when the caller already fetched the host's {@link LabLocator}.
   */
  default DeviceOpsStub createStub(LabLocator labLocator, UniverseScope universe) {
    return createStub(labLocator.getHostName(), universe);
  }

  /**
   * Asynchronously creates a {@link DeviceOpsStub} for the given host name.
   *
   * <p>Implementations that must resolve host connection metadata asynchronously (such as OSS gRPC
   * lab server locators) override this method to avoid blocking.
   */
  default ListenableFuture<DeviceOpsStub> createStubAsync(String hostName, UniverseScope universe) {
    return immediateFuture(createStub(hostName, universe));
  }
}
