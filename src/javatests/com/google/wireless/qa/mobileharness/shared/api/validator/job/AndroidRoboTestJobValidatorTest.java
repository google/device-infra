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

import static com.google.common.truth.Truth.assertThat;

import com.google.protobuf.ByteString;
import com.google.wireless.qa.mobileharness.shared.model.job.JobInfo;
import com.google.wireless.qa.mobileharness.shared.model.job.JobLocator;
import com.google.wireless.qa.mobileharness.shared.proto.Job;
import com.google.wireless.qa.mobileharness.shared.proto.spec.driver.AndroidRoboTestSpec;
import com.google.wireless.qa.mobileharness.shared.proto.spec.driver.AndroidRoboTestSpec.ControllerEndpoint;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.JUnit4;

@RunWith(JUnit4.class)
public class AndroidRoboTestJobValidatorTest {

  private AndroidRoboTestJobValidator validator;

  @Before
  public void setUp() throws Exception {
    validator = new AndroidRoboTestJobValidator();
  }

  @Test
  public void validate_hasNoErrorMessages() throws Exception {
    JobInfo jobInfo = setUpJobInfo();
    AndroidRoboTestSpec spec =
        AndroidRoboTestSpec.newBuilder()
            .setCrawlerApk("crawlerPath")
            .setAppPackageId("com.some.app")
            .setCrawlTimeoutSecs(60)
            .setControllerEndpoint(ControllerEndpoint.AUTOPUSH)
            .build();
    jobInfo.scopedSpecs().add("AndroidRoboTestSpec", spec);

    assertThat(validator.validate(jobInfo)).isEmpty();
  }

  @Test
  public void validate_noCrawlerApk_hasNoErrorMessages() throws Exception {
    JobInfo jobInfo = setUpJobInfo();
    AndroidRoboTestSpec spec =
        AndroidRoboTestSpec.newBuilder()
            .setAppPackageId("com.some.app")
            .setCrawlTimeoutSecs(60)
            .setControllerEndpoint(ControllerEndpoint.AUTOPUSH)
            .build();
    jobInfo.scopedSpecs().add("AndroidRoboTestSpec", spec);

    assertThat(validator.validate(jobInfo)).isEmpty();
  }

  @Test
  public void validate_noAppPackageId_hasErrorMessages() throws Exception {
    JobInfo jobInfo = setUpJobInfo();
    AndroidRoboTestSpec spec =
        AndroidRoboTestSpec.newBuilder()
            .setCrawlerApk("crawlerPath")
            .setControllerEndpoint(ControllerEndpoint.AUTOPUSH)
            .setCrawlTimeoutSecs(60)
            .build();
    jobInfo.scopedSpecs().add("AndroidRoboTestSpec", spec);

    assertThat(validator.validate(jobInfo)).isNotEmpty();
  }

  @Test
  public void validate_noAppPackageIdAndIsFromDdp_hasNoErrorMessages() throws Exception {
    JobInfo jobInfo = setUpJobInfo();
    jobInfo.params().add("is_from_ddp", "true");
    AndroidRoboTestSpec spec =
        AndroidRoboTestSpec.newBuilder()
            .setCrawlerApk("crawlerPath")
            .setControllerEndpoint(ControllerEndpoint.AUTOPUSH)
            .setCrawlTimeoutSecs(60)
            .build();
    jobInfo.scopedSpecs().add("AndroidRoboTestSpec", spec);

    assertThat(validator.validate(jobInfo)).isEmpty();
  }

  @Test
  public void validate_noControllerEndpoint_hasErrorMessages() throws Exception {
    JobInfo jobInfo = setUpJobInfo();
    AndroidRoboTestSpec spec =
        AndroidRoboTestSpec.newBuilder()
            .setCrawlerApk("crawlerPath")
            .setAppPackageId("com.some.app")
            .setCrawlTimeoutSecs(60)
            .build();
    jobInfo.scopedSpecs().add("AndroidRoboTestSpec", spec);

    assertThat(validator.validate(jobInfo)).isNotEmpty();
  }

  @Test
  public void validate_invalidTimeoutValue_hasErrorMessages() throws Exception {
    JobInfo jobInfo = setUpJobInfo();
    AndroidRoboTestSpec spec =
        AndroidRoboTestSpec.newBuilder()
            .setCrawlerApk("crawlerPath")
            .setAppPackageId("com.some.app")
            .setControllerEndpoint(ControllerEndpoint.AUTOPUSH)
            .setCrawlTimeoutSecs(0)
            .build();
    jobInfo.scopedSpecs().add("AndroidRoboTestSpec", spec);

    assertThat(validator.validate(jobInfo)).isNotEmpty();
  }

  @Test
  public void validate_invalidCrawlerFlag_hasErrorMessages() throws Exception {
    JobInfo jobInfo = setUpJobInfo();
    AndroidRoboTestSpec spec =
        AndroidRoboTestSpec.newBuilder()
            .setCrawlerApk("crawlerPath")
            .setAppPackageId("com.some.app")
            .setControllerEndpoint(ControllerEndpoint.AUTOPUSH)
            .addCrawlerFlags("flag1=value1")
            .addCrawlerFlags("invalidFlag")
            .setCrawlTimeoutSecs(60)
            .build();
    jobInfo.scopedSpecs().add("AndroidRoboTestSpec", spec);

    assertThat(validator.validate(jobInfo)).isNotEmpty();
  }

  @Test
  public void validate_inlineRoboConfigAndRoboScript_hasNoErrorMessages() throws Exception {
    JobInfo jobInfo = setUpJobInfo();
    AndroidRoboTestSpec spec =
        AndroidRoboTestSpec.newBuilder()
            .setCrawlerApk("crawlerPath")
            .setAppPackageId("com.some.app")
            .setControllerEndpoint(ControllerEndpoint.AUTOPUSH)
            .setCrawlTimeoutSecs(60)
            .setInlineRoboConfig(ByteString.copyFromUtf8("config"))
            .setInlineRoboScript("[]")
            .build();
    jobInfo.scopedSpecs().add("AndroidRoboTestSpec", spec);

    assertThat(validator.validate(jobInfo)).isEmpty();
  }

  @Test
  public void validate_bothFileAndInlineRoboConfig_hasErrorMessages() throws Exception {
    JobInfo jobInfo = setUpJobInfo();
    AndroidRoboTestSpec spec =
        AndroidRoboTestSpec.newBuilder()
            .setCrawlerApk("crawlerPath")
            .setAppPackageId("com.some.app")
            .setControllerEndpoint(ControllerEndpoint.AUTOPUSH)
            .setCrawlTimeoutSecs(60)
            .setRoboConfigProto("/path/to/robo_config.pb")
            .setInlineRoboConfig(ByteString.copyFromUtf8("config"))
            .build();
    jobInfo.scopedSpecs().add("AndroidRoboTestSpec", spec);

    assertThat(validator.validate(jobInfo))
        .containsExactly("Cannot specify both robo_config_proto and inline_robo_config.");
  }

  @Test
  public void validate_roboConfigFileWithEmptyInlineConfig_hasNoErrorMessages() throws Exception {
    JobInfo jobInfo = setUpJobInfo();
    AndroidRoboTestSpec spec =
        AndroidRoboTestSpec.newBuilder()
            .setCrawlerApk("crawlerPath")
            .setAppPackageId("com.some.app")
            .setControllerEndpoint(ControllerEndpoint.AUTOPUSH)
            .setCrawlTimeoutSecs(60)
            .setRoboConfigProto("/path/to/robo_config.pb")
            .setInlineRoboConfig(ByteString.EMPTY)
            .build();
    jobInfo.scopedSpecs().add("AndroidRoboTestSpec", spec);

    assertThat(validator.validate(jobInfo)).isEmpty();
  }

  @Test
  public void validate_bothFileAndInlineRoboScript_hasErrorMessages() throws Exception {
    JobInfo jobInfo = setUpJobInfo();
    AndroidRoboTestSpec spec =
        AndroidRoboTestSpec.newBuilder()
            .setCrawlerApk("crawlerPath")
            .setAppPackageId("com.some.app")
            .setControllerEndpoint(ControllerEndpoint.AUTOPUSH)
            .setCrawlTimeoutSecs(60)
            .setRoboScript("/path/to/robo.script")
            .setInlineRoboScript("[]")
            .build();
    jobInfo.scopedSpecs().add("AndroidRoboTestSpec", spec);

    assertThat(validator.validate(jobInfo))
        .containsExactly("Cannot specify both robo_script and inline_robo_script.");
  }

  @Test
  public void validate_inlineCrawlGuidance_hasNoErrorMessages() throws Exception {
    JobInfo jobInfo = setUpJobInfo();
    AndroidRoboTestSpec spec =
        AndroidRoboTestSpec.newBuilder()
            .setCrawlerApk("crawlerPath")
            .setAppPackageId("com.some.app")
            .setControllerEndpoint(ControllerEndpoint.AUTOPUSH)
            .setCrawlTimeoutSecs(60)
            .setInlineCrawlGuidance(ByteString.copyFromUtf8("guidance"))
            .build();
    jobInfo.scopedSpecs().add("AndroidRoboTestSpec", spec);

    assertThat(validator.validate(jobInfo)).isEmpty();
  }

  @Test
  public void validate_bothFileAndInlineCrawlGuidance_hasErrorMessages() throws Exception {
    JobInfo jobInfo = setUpJobInfo();
    AndroidRoboTestSpec spec =
        AndroidRoboTestSpec.newBuilder()
            .setCrawlerApk("crawlerPath")
            .setAppPackageId("com.some.app")
            .setControllerEndpoint(ControllerEndpoint.AUTOPUSH)
            .setCrawlTimeoutSecs(60)
            .setCrawlGuidanceProto("/path/to/crawl_guidance.pb")
            .setInlineCrawlGuidance(ByteString.copyFromUtf8("guidance"))
            .build();
    jobInfo.scopedSpecs().add("AndroidRoboTestSpec", spec);

    assertThat(validator.validate(jobInfo))
        .containsExactly("Cannot specify both crawl_guidance_proto and inline_crawl_guidance.");
  }

  @Test
  public void validate_crawlGuidanceFileWithEmptyInlineGuidance_hasNoErrorMessages()
      throws Exception {
    JobInfo jobInfo = setUpJobInfo();
    AndroidRoboTestSpec spec =
        AndroidRoboTestSpec.newBuilder()
            .setCrawlerApk("crawlerPath")
            .setAppPackageId("com.some.app")
            .setControllerEndpoint(ControllerEndpoint.AUTOPUSH)
            .setCrawlTimeoutSecs(60)
            .setCrawlGuidanceProto("/path/to/crawl_guidance.pb")
            .setInlineCrawlGuidance(ByteString.EMPTY)
            .build();
    jobInfo.scopedSpecs().add("AndroidRoboTestSpec", spec);

    assertThat(validator.validate(jobInfo)).isEmpty();
  }

  private JobInfo setUpJobInfo() {
    return JobInfo.newBuilder()
        .setLocator(new JobLocator("job_id", "job_name"))
        .setType(
            Job.JobType.newBuilder().setDevice("device_type").setDriver("AndroidRoboTest").build())
        .build();
  }
}
