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

package com.google.devtools.mobileharness.infra.client.api.controller.job.retry.strategy;

/** Constants used in flaky test retry. */
public final class FlakyTestRetryConstants {

  public static final String PARAM_FLAKY_TEST_ATTEMPTS = "flaky_test_attempts";

  /**
   * Job parameter setting the max attempts per flaky attempt index for {@code ERROR}, {@code
   * TIMEOUT}, and {@code UNKNOWN} results (regardless of {@code ErrorType}). Applies only when
   * {@link #PARAM_FLAKY_TEST_ATTEMPTS} is positive (ignored by {@code DefaultRetryStrategy});
   * absent, non-positive, or invalid values default to {@link #DEFAULT_INFRA_ERROR_ATTEMPTS}.
   */
  public static final String PARAM_INFRA_ERROR_ATTEMPTS = "infra_error_attempts";

  public static final String PARAM_FLAKY_TEST_PARALLEL_RETRY = "flaky_test_parallel_retry";

  public static final String TEST_PROP_FLAKY_ATTEMPT_INDEX = "flaky_attempt_index";
  public static final String TEST_PROP_ERROR_ATTEMPT_INDEX = "error_attempt_index";
  public static final String TEST_PROP_FLAKY_TEST_PARALLEL_RETRY = "flaky_test_parallel_retry";

  public static final int DEFAULT_INFRA_ERROR_ATTEMPTS = 2;

  private FlakyTestRetryConstants() {}
}
