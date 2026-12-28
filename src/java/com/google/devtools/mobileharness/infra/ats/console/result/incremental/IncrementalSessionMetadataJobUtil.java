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

package com.google.devtools.mobileharness.infra.ats.console.result.incremental;

import static com.google.common.base.Preconditions.checkArgument;

import com.google.common.base.Strings;
import com.google.common.collect.ImmutableList;
import com.google.devtools.mobileharness.infra.ats.common.SessionHandlerHelper;
import com.google.devtools.mobileharness.infra.ats.console.result.proto.IncrementalSessionMetadata.PlannedModule;
import com.google.devtools.mobileharness.platform.android.xts.constant.XtsConstants;
import com.google.wireless.qa.mobileharness.shared.model.job.JobInfo;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * {@link JobInfo}-based utilities for constructing and matching {@link IncrementalSessionMetadata}.
 */
public final class IncrementalSessionMetadataJobUtil {

  private IncrementalSessionMetadataJobUtil() {}

  /**
   * Returns the incremental store subdirectory name for {@code tradefedJob}, falling back to {@link
   * XtsConstants#STATIC_XTS_JOB_NAME} when {@link XtsConstants#XTS_JOB_NAME} is unset or empty.
   */
  public static String tfJobStoreName(JobInfo tradefedJob) {
    return tradefedJob
        .properties()
        .getOptional(XtsConstants.XTS_JOB_NAME)
        .filter(name -> !name.isEmpty())
        .orElse(XtsConstants.STATIC_XTS_JOB_NAME);
  }

  /**
   * Builds the {@link PlannedModule} for {@code nonTradefedJob}, including {@code [parameter]} in
   * {@code name} and omitting empty {@code abi}.
   */
  public static PlannedModule plannedModule(JobInfo nonTradefedJob) {
    String moduleName = nonTradefedJob.properties().get(SessionHandlerHelper.XTS_MODULE_NAME_PROP);
    checkArgument(
        !Strings.isNullOrEmpty(moduleName),
        "Missing %s property on non-Tradefed job",
        SessionHandlerHelper.XTS_MODULE_NAME_PROP);
    String parameter =
        nonTradefedJob.properties().get(SessionHandlerHelper.XTS_MODULE_PARAMETER_PROP);
    if (!Strings.isNullOrEmpty(parameter)) {
      moduleName = String.format("%s[%s]", moduleName, parameter);
    }
    PlannedModule.Builder moduleBuilder = PlannedModule.newBuilder().setName(moduleName);
    String abi = nonTradefedJob.properties().get(SessionHandlerHelper.XTS_MODULE_ABI_PROP);
    if (!Strings.isNullOrEmpty(abi)) {
      moduleBuilder.setAbi(abi);
    }
    return moduleBuilder.build();
  }

  /**
   * Resolves scheduled Tradefed job store names from {@code tradefedJobs}, recording an unnamed job
   * as {@link XtsConstants#STATIC_XTS_JOB_NAME} and deduplicating while preserving order.
   */
  public static ImmutableList<String> resolveExpectedTfJobNames(List<JobInfo> tradefedJobs) {
    Set<String> jobNames = new LinkedHashSet<>();
    for (JobInfo jobInfo : tradefedJobs) {
      jobNames.add(tfJobStoreName(jobInfo));
    }
    return ImmutableList.copyOf(jobNames);
  }

  /**
   * Resolves expected non-Tradefed {@link PlannedModule} entries from {@code nonTradefedJobs},
   * including {@code [parameter]} in {@code name}, omitting empty {@code abi}, and deduplicating
   * while preserving order.
   */
  public static ImmutableList<PlannedModule> resolveExpectedNonTfModules(
      List<JobInfo> nonTradefedJobs) {
    Set<PlannedModule> modules = new LinkedHashSet<>();
    for (JobInfo jobInfo : nonTradefedJobs) {
      modules.add(plannedModule(jobInfo));
    }
    return ImmutableList.copyOf(modules);
  }
}
