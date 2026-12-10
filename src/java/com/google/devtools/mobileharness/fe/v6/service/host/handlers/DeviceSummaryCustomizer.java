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

package com.google.devtools.mobileharness.fe.v6.service.host.handlers;

import com.google.devtools.mobileharness.api.query.proto.LabQueryProto.DeviceInfo;
import com.google.devtools.mobileharness.fe.v6.service.proto.host.DeviceSummary;

/**
 * Adds the fields that only some deployments show to the device summaries of the host page.
 *
 * <p>The OSS build binds {@link AtsDeviceSummaryCustomizer}, which adds the device columns of the
 * standalone ATS legacy host page. The internal build binds {@link NoOpDeviceSummaryCustomizer}, so
 * it neither computes nor returns them.
 */
public interface DeviceSummaryCustomizer {

  /** Adds this deployment's fields, read from {@code deviceInfo}, to {@code deviceSummary}. */
  void customize(DeviceInfo deviceInfo, DeviceSummary.Builder deviceSummary);
}
