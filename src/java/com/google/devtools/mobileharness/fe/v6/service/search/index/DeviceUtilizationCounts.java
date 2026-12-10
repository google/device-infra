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

package com.google.devtools.mobileharness.fe.v6.service.search.index;

/**
 * A host's devices by utilization, as the summary page counts them: the busy and idle devices in
 * service, and all others.
 */
public record DeviceUtilizationCounts(int busy, int idle, int others) {

  /** The number of devices. */
  public int total() {
    return busy + idle + others;
  }

  /** The busy share in whole percent, rounded as the summary page rounds it; 0 without devices. */
  public long busyPercent() {
    int total = total();
    return total == 0 ? 0 : Math.round((double) busy / total * 100);
  }
}
