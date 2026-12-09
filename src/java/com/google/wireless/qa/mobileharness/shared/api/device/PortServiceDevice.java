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

package com.google.wireless.qa.mobileharness.shared.api.device;

import com.google.common.collect.ImmutableSet;
import com.google.devtools.mobileharness.api.model.error.MobileHarnessException;
import java.util.Set;

/**
 * A {@link Device} that exposes host port services registered in {@code PortRegistry}.
 *
 * <p>The lease hooks {@link #onAllocated} and {@link #onDeallocated} may be called from different
 * threads, for example an allocation RPC and a lease-expiry task, and concurrently with {@link
 * #getRegisteredPortNames()}. Implementations that use them must be thread-safe.
 */
public interface PortServiceDevice extends Device {

  /**
   * Sets the names of local ports registered in {@code PortRegistry} for this device.
   *
   * @throws UnsupportedOperationException if the device manages its port names itself, for example
   *     through {@link #onAllocated} and {@link #onDeallocated}
   */
  void setRegisteredPortNames(Set<String> portNames);

  /** Returns the names of local ports registered in {@code PortRegistry} for this device. */
  ImmutableSet<String> getRegisteredPortNames();

  /**
   * Called when the device is allocated, before allocation reads {@link #getRegisteredPortNames()}.
   * Implementations may register ports that only live for this lease, and should first release any
   * ports left from an earlier lease.
   *
   * <p>If this throws, the allocation fails and {@link #onDeallocated} is not called for {@code
   * allocationId}, so implementations must release anything they set up before throwing.
   *
   * @throws MobileHarnessException if the ports cannot be set up, which fails the allocation
   */
  default void onAllocated(String allocationId) throws MobileHarnessException {}

  /**
   * Called when the allocation ends or its lease expires. Implementations should unregister ports
   * registered by {@link #onAllocated}, and ignore an {@code allocationId} that is not the current
   * one. Must not throw.
   */
  default void onDeallocated(String allocationId) {}
}
