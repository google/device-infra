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

/**
 * Event that signals the beginning of a job.
 *
 * <p>When running with Gateway, this event runs in its own pre-processing stage on a fresh plugin
 * instance; do not rely on instance fields surviving to test or job-end events. Persist cross-stage
 * data in {@code JobInfo.properties()} and {@code TestInfo.properties()}. To skip a job, throw
 * {@code SkipJobException} here ({@code SkipJobException} is honored in {@code JobStartEvent}
 * only). Handlers may be redelivered (at-least-once) and should stay lightweight and finish well
 * within 10 minutes.
 */
public class JobStartEvent extends JobEvent {
  public JobStartEvent(JobInfo jobInfo) {
    super(jobInfo);
  }
}
