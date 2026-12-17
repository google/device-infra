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

package com.google.wireless.qa.mobileharness.shared.controller.event;

import static com.google.common.base.Preconditions.checkNotNull;

import com.google.common.annotations.Beta;
import com.google.wireless.qa.mobileharness.shared.model.allocation.Allocation;
import com.google.wireless.qa.mobileharness.shared.model.job.TestInfo;
import com.google.wireless.qa.mobileharness.shared.proto.query.DeviceQuery.DeviceInfo;

/**
 * Event that signals the beginning of a test, even before the device finishes the preparation work
 * for the test.
 *
 * <p>Note unless you are sure you want to do something before the device is well prepared, use
 * {@link LocalTestStartedEvent} instead.
 *
 * <p>When running a client plugin with Gateway, each test execution runs on a fresh plugin
 * instance. Once a test is kicked off on a lab host, handover or takeover to another worker skips
 * start events on the new instance while restoring start-event {@link TestInfo#properties()} and
 * later delivering {@link TestEndingEvent} / {@link TestEndedEvent} (pre-kick-off handovers or
 * redeliveries may replay start events). Persist cross-event state in {@link TestInfo#properties()}
 * rather than instance fields or {@code JobInfo.properties()} (lost before {@code JobEndEvent}),
 * throw {@code SkipTestException} only in start events, keep side effects idempotent, and see
 * {@link TestInfo#properties()} and {@code @Plugin} for full contract and drain details.
 *
 * @since Lab Server 4.2.75, Client 4.2.48
 */
public class TestStartingEvent extends TestEvent implements DeviceCheckedTestEvent {

  /**
   * NOTE: Do NOT instantiate it in tests of your plugin and use mocked object instead.
   *
   * <p>TODO: Uses factory to prevent instantiating out of MH infrastructure.
   */
  @Beta
  public TestStartingEvent(TestInfo testInfo, Allocation allocation, DeviceInfo deviceInfo) {
    super(testInfo, allocation, checkNotNull(deviceInfo));
  }

  @Override
  public DeviceInfo getDeviceInfo() {
    return deviceInfo;
  }
}
