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

package com.google.wireless.qa.mobileharness.client.api.event;

import com.google.wireless.qa.mobileharness.shared.model.job.JobInfo;
import javax.annotation.Nullable;

/**
 * Event that signals the end of a job.
 *
 * <p>When running with Gateway, this event runs in a separate post-processing stage delivery (fresh
 * plugin instance, class loader, and local directory, often on a different worker task) from test
 * execution. Do not depend on instance fields set in earlier events (read {@code
 * JobInfo.properties()} or {@code TestInfo.properties()} instead), iterate {@code
 * jobInfo.tests().getFinalized()} when aggregating final results or generated files (skipping
 * superseded retry attempts), keep side effects idempotent under redelivery, and finish well within
 * 10 minutes (ideally under 30 seconds). {@code SkipJobException} is ignored here; override job
 * outcome via {@code jobInfo.resultWithCause()} instead.
 *
 * <p>When running with Gateway, test generated files exist only remotely unless brought back
 * locally for this stage; prefer {@code testInfo.remoteGenFiles()} directly when possible.
 */
public class JobEndEvent extends JobEvent {
  @Nullable private final Throwable jobError;

  public JobEndEvent(JobInfo jobInfo, @Nullable Throwable jobError) {
    super(jobInfo);
    this.jobError = jobError;
  }

  public boolean hasJobError() {
    return jobError != null;
  }

  @Nullable
  public Throwable getJobError() {
    return jobError;
  }
}
