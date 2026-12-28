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

import static com.google.common.truth.Truth.assertThat;
import static org.junit.Assert.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.google.common.collect.ImmutableList;
import com.google.devtools.mobileharness.infra.ats.common.SessionHandlerHelper;
import com.google.devtools.mobileharness.infra.ats.console.result.proto.IncrementalSessionMetadata.PlannedModule;
import com.google.devtools.mobileharness.platform.android.xts.constant.XtsConstants;
import com.google.wireless.qa.mobileharness.shared.model.job.JobInfo;
import com.google.wireless.qa.mobileharness.shared.model.job.out.Properties;
import com.google.wireless.qa.mobileharness.shared.model.job.out.Timing;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.JUnit4;

@RunWith(JUnit4.class)
public final class IncrementalSessionMetadataJobUtilTest {

  @Test
  public void resolveExpectedTfJobNames_unnamedAndNamedAndDeduplicated() {
    JobInfo unnamedTfJob = mockJobWithProperties();
    JobInfo staticJob =
        mockJobWithProperties(XtsConstants.XTS_JOB_NAME, XtsConstants.STATIC_XTS_JOB_NAME);
    JobInfo mctsJob =
        mockJobWithProperties(XtsConstants.XTS_JOB_NAME, XtsConstants.DYNAMIC_MCTS_JOB_NAME);
    JobInfo secondStaticJob =
        mockJobWithProperties(XtsConstants.XTS_JOB_NAME, XtsConstants.STATIC_XTS_JOB_NAME);

    assertThat(
            IncrementalSessionMetadataJobUtil.resolveExpectedTfJobNames(
                ImmutableList.of(unnamedTfJob)))
        .containsExactly(XtsConstants.STATIC_XTS_JOB_NAME);
    assertThat(
            IncrementalSessionMetadataJobUtil.resolveExpectedTfJobNames(
                ImmutableList.of(staticJob, mctsJob, secondStaticJob)))
        .containsExactly(XtsConstants.STATIC_XTS_JOB_NAME, XtsConstants.DYNAMIC_MCTS_JOB_NAME)
        .inOrder();
    assertThat(IncrementalSessionMetadataJobUtil.resolveExpectedTfJobNames(ImmutableList.of()))
        .isEmpty();
  }

  @Test
  public void resolveExpectedNonTfModules_includesParamsOmitsEmptyAbiAndDeduplicates() {
    JobInfo abiParameterizedMoblyJob =
        mockJobWithProperties(
            SessionHandlerHelper.XTS_MODULE_NAME_PROP,
            "CtsMoblyMod",
            SessionHandlerHelper.XTS_MODULE_ABI_PROP,
            "arm64-v8a",
            SessionHandlerHelper.XTS_MODULE_PARAMETER_PROP,
            "instant");
    JobInfo duplicateAbiParameterizedMoblyJob =
        mockJobWithProperties(
            SessionHandlerHelper.XTS_MODULE_NAME_PROP,
            "CtsMoblyMod",
            SessionHandlerHelper.XTS_MODULE_ABI_PROP,
            "arm64-v8a",
            SessionHandlerHelper.XTS_MODULE_PARAMETER_PROP,
            "instant");
    JobInfo hostMoblyJob =
        mockJobWithProperties(
            SessionHandlerHelper.XTS_MODULE_NAME_PROP,
            "CtsHostMoblyMod",
            SessionHandlerHelper.XTS_MODULE_ABI_PROP,
            "");

    ImmutableList<PlannedModule> resolved =
        IncrementalSessionMetadataJobUtil.resolveExpectedNonTfModules(
            ImmutableList.of(
                abiParameterizedMoblyJob, hostMoblyJob, duplicateAbiParameterizedMoblyJob));

    assertThat(resolved)
        .containsExactly(
            PlannedModule.newBuilder().setAbi("arm64-v8a").setName("CtsMoblyMod[instant]").build(),
            PlannedModule.newBuilder().setName("CtsHostMoblyMod").build())
        .inOrder();
    assertThat(resolved.get(1).hasAbi()).isFalse();
  }

  @Test
  public void plannedModule_missingModuleName_throwsIllegalArgumentException() {
    JobInfo jobWithoutModuleName =
        mockJobWithProperties(SessionHandlerHelper.XTS_MODULE_PARAMETER_PROP, "instant");

    assertThrows(
        IllegalArgumentException.class,
        () -> IncrementalSessionMetadataJobUtil.plannedModule(jobWithoutModuleName));
  }

  private static JobInfo mockJobWithProperties(String... keyValues) {
    JobInfo jobInfo = mock(JobInfo.class);
    Properties properties = new Properties(new Timing());
    for (int i = 0; i < keyValues.length; i += 2) {
      properties.add(keyValues[i], keyValues[i + 1]);
    }
    when(jobInfo.properties()).thenReturn(properties);
    return jobInfo;
  }
}
