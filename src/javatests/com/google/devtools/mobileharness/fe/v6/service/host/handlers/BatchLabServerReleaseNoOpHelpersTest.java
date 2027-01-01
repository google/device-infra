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

import static com.google.common.truth.Truth.assertThat;

import com.google.devtools.mobileharness.fe.v6.service.proto.host.BatchPreflightLabServerReleaseRequest;
import com.google.devtools.mobileharness.fe.v6.service.proto.host.BatchPreflightLabServerReleaseResponse;
import com.google.devtools.mobileharness.fe.v6.service.util.UniverseScope;
import java.util.Optional;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.JUnit4;

@RunWith(JUnit4.class)
public final class BatchLabServerReleaseNoOpHelpersTest {

  private static final UniverseScope SELF_UNIVERSE = new UniverseScope.SelfUniverse();

  @Test
  public void noOpBatchPreflight_returnsDisabledResponse() throws Exception {
    NoOpBatchPreflightLabServerReleaseActionHelper helper =
        new NoOpBatchPreflightLabServerReleaseActionHelper();

    BatchPreflightLabServerReleaseResponse response =
        helper
            .batchPreflightLabServerRelease(
                BatchPreflightLabServerReleaseRequest.newBuilder().addHostNames("host-1").build(),
                SELF_UNIVERSE,
                Optional.empty())
            .get();

    assertThat(response.getEnabled()).isFalse();
    assertThat(response.getReleaseConfigsList()).isEmpty();
    assertThat(response.getHostsList()).isEmpty();
  }
}
