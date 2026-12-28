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

package com.google.wireless.qa.mobileharness.shared.api.validator.job;

import static com.google.wireless.qa.mobileharness.shared.proto.spec.driver.AndroidRoboTestSpec.ControllerEndpoint.CONTROLLER_ENDPOINT_UNSPECIFIED;

import com.google.common.collect.ImmutableList;
import com.google.common.flogger.FluentLogger;
import com.google.devtools.mobileharness.api.model.error.MobileHarnessException;
import com.google.wireless.qa.mobileharness.shared.model.job.JobInfo;
import com.google.wireless.qa.mobileharness.shared.model.job.in.spec.SpecConfigable;
import com.google.wireless.qa.mobileharness.shared.proto.spec.driver.AndroidRoboTestSpec;
import java.util.List;

/** {@link JobValidator} for AndroidRoboTest. */
public class AndroidRoboTestJobValidator
    implements JobValidator, SpecConfigable<AndroidRoboTestSpec> {
  private static final FluentLogger logger = FluentLogger.forEnclosingClass();

  private static final String PARAM_IS_FROM_DDP = "is_from_ddp";

  @Override
  public List<String> validate(JobInfo jobInfo) throws InterruptedException {
    ImmutableList.Builder<String> errorsBuilder = ImmutableList.builder();
    jobInfo.log().atInfo().alsoTo(logger).log("--- Running AndroidRoboTestJobValidator ---");
    boolean isFromDdp = jobInfo.params().getBool(PARAM_IS_FROM_DDP, false);
    AndroidRoboTestSpec spec;
    try {
      spec = jobInfo.combinedSpec(this);
      jobInfo.log().atInfo().alsoTo(logger).log("Android Robo Test Spec: %s", spec);
    } catch (MobileHarnessException ex) {
      if (ex.getMessage() != null) {
        errorsBuilder.add(ex.getMessage());
      } else {
        errorsBuilder.add("Error getting combined spec: " + ex.getErrorId());
      }
      return errorsBuilder.build();
    }
    // If the test is from DDP, don't check for the app package ID. The app package ID is
    // populated in the spec in the DDP plugin after this validator runs.
    if (spec.getAppPackageId().isEmpty() && !isFromDdp) {
      errorsBuilder.add("App package Id cannot be empty.");
    }
    if (spec.getControllerEndpoint().equals(CONTROLLER_ENDPOINT_UNSPECIFIED)) {
      errorsBuilder.add("Controller endpoint has to be prod or autopush.");
    }
    if (!spec.getCrawlerFlagsList().stream().allMatch(flag -> flag.split("=").length == 2)) {
      errorsBuilder.add("Crawler flags should be of the form flag1=value1");
    }
    if (spec.getCrawlTimeoutSecs() <= 0) {
      errorsBuilder.add("Crawl timeout seconds should be greater than zero.");
    }
    if (!spec.getRoboConfigProto().isEmpty() && !spec.getInlineRoboConfig().isEmpty()) {
      errorsBuilder.add("Cannot specify both robo_config_proto and inline_robo_config.");
    }
    if (!spec.getCrawlGuidanceProto().isEmpty() && !spec.getInlineCrawlGuidance().isEmpty()) {
      errorsBuilder.add("Cannot specify both crawl_guidance_proto and inline_crawl_guidance.");
    }
    if (!spec.getRoboScript().isEmpty() && !spec.getInlineRoboScript().isEmpty()) {
      errorsBuilder.add("Cannot specify both robo_script and inline_robo_script.");
    }
    return errorsBuilder.build();
  }
}
