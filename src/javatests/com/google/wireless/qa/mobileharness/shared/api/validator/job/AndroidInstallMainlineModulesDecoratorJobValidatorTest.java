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

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.wireless.qa.mobileharness.shared.api.spec.AndroidInstallMainlineModulesDecoratorSpec;
import com.google.wireless.qa.mobileharness.shared.model.job.JobInfo;
import com.google.wireless.qa.mobileharness.shared.model.job.JobLocator;
import com.google.wireless.qa.mobileharness.shared.proto.Job.JobType;
import java.io.File;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.junit.runners.JUnit4;

/** Tests for {@link AndroidInstallMainlineModulesDecoratorJobValidator}. */
@RunWith(JUnit4.class)
public final class AndroidInstallMainlineModulesDecoratorJobValidatorTest {

  @Rule public final TemporaryFolder tmpFolder = new TemporaryFolder();

  private JobInfo jobInfo;

  private final AndroidInstallMainlineModulesDecoratorJobValidator validator =
      new AndroidInstallMainlineModulesDecoratorJobValidator();

  @Before
  public void setUp() {
    jobInfo =
        JobInfo.newBuilder()
            .setLocator(new JobLocator("job_id", "job_name"))
            .setType(JobType.newBuilder().setDevice("device").setDriver("driver").build())
            .build();
  }

  @Test
  public void validateJob_bundletoolNotUnique() throws Exception {
    File bundletool1 = tmpFolder.newFile("bundletool1");
    File bundletool2 = tmpFolder.newFile("bundletool2");
    File apks1 = tmpFolder.newFile("apks1");

    jobInfo
        .inputFiles()
        .add(
            AndroidInstallMainlineModulesDecoratorSpec.TAG_BUNDLETOOL_FILE,
            bundletool1.getAbsolutePath());
    jobInfo
        .inputFiles()
        .add(
            AndroidInstallMainlineModulesDecoratorSpec.TAG_BUNDLETOOL_FILE,
            bundletool2.getAbsolutePath());
    jobInfo
        .inputFiles()
        .add(AndroidInstallMainlineModulesDecoratorSpec.TAG_MODULE_FILES, apks1.getAbsolutePath());

    assertThat(validator.validate(jobInfo)).hasSize(1);
  }

  @Test
  public void validateJob_hasNoModules() throws Exception {
    File bundletool = tmpFolder.newFile("bundletool");
    jobInfo
        .inputFiles()
        .add(
            AndroidInstallMainlineModulesDecoratorSpec.TAG_BUNDLETOOL_FILE,
            bundletool.getAbsolutePath());

    assertThat(validator.validate(jobInfo)).hasSize(1);
  }

  @Test
  public void validateJob_valid() throws Exception {
    File bundletool = tmpFolder.newFile("bundletool");
    File apks1 = tmpFolder.newFile("apks1");
    File apks2 = tmpFolder.newFile("apks2");

    jobInfo
        .inputFiles()
        .add(
            AndroidInstallMainlineModulesDecoratorSpec.TAG_BUNDLETOOL_FILE,
            bundletool.getAbsolutePath());
    jobInfo
        .inputFiles()
        .add(AndroidInstallMainlineModulesDecoratorSpec.TAG_MODULE_FILES, apks1.getAbsolutePath());
    jobInfo
        .inputFiles()
        .add(AndroidInstallMainlineModulesDecoratorSpec.TAG_MODULE_FILES, apks2.getAbsolutePath());

    assertThat(validator.validate(jobInfo)).isEmpty();
  }

  @Test
  public void validateJob_validIfNoBundletool() throws Exception {
    File apks1 = tmpFolder.newFile("apks1");
    File apks2 = tmpFolder.newFile("apks2");

    jobInfo
        .inputFiles()
        .add(AndroidInstallMainlineModulesDecoratorSpec.TAG_MODULE_FILES, apks1.getAbsolutePath());
    jobInfo
        .inputFiles()
        .add(AndroidInstallMainlineModulesDecoratorSpec.TAG_MODULE_FILES, apks2.getAbsolutePath());

    assertThat(validator.validate(jobInfo)).isEmpty();
  }

  @Test
  public void validateJob_perDeviceModuleFileTags_validWithoutMainlineModulesTag()
      throws Exception {
    File pixelApex = tmpFolder.newFile("pixel.apex");
    File oemApks = tmpFolder.newFile("oem.apks");

    jobInfo.subDeviceSpecs().clearSubDevices();
    var subDevice1 =
        jobInfo
            .subDeviceSpecs()
            .addSubDevice(
                "AndroidDevice",
                ImmutableMap.of(),
                ImmutableList.of("AndroidInstallMainlineModulesDecorator"));
    subDevice1
        .scopedSpecs()
        .add(
            com.google.wireless.qa.mobileharness.shared.proto.spec.decorator
                .AndroidInstallMainlineModulesDecoratorSpec.class
                .getSimpleName(),
            com.google.wireless.qa.mobileharness.shared.proto.spec.decorator
                .AndroidInstallMainlineModulesDecoratorSpec.newBuilder()
                .setMainlineModuleFileTags("pixel_apex")
                .build());
    var subDevice2 =
        jobInfo
            .subDeviceSpecs()
            .addSubDevice(
                "AndroidDevice",
                ImmutableMap.of(),
                ImmutableList.of("AndroidInstallMainlineModulesDecorator"));
    subDevice2
        .scopedSpecs()
        .add(
            com.google.wireless.qa.mobileharness.shared.proto.spec.decorator
                .AndroidInstallMainlineModulesDecoratorSpec.class
                .getSimpleName(),
            com.google.wireless.qa.mobileharness.shared.proto.spec.decorator
                .AndroidInstallMainlineModulesDecoratorSpec.newBuilder()
                .setMainlineModuleFileTags("oem_apks")
                .build());

    jobInfo.inputFiles().add("pixel_apex", pixelApex.getAbsolutePath());
    jobInfo.inputFiles().add("oem_apks", oemApks.getAbsolutePath());

    assertThat(validator.validate(jobInfo)).isEmpty();
  }

  @Test
  public void validateJob_perDeviceMultipleTags_valid() throws Exception {
    File tetheringApex = tmpFolder.newFile("tethering.apex");
    File wifiApks = tmpFolder.newFile("wifi.apks");

    jobInfo.subDeviceSpecs().clearSubDevices();
    var subDevice =
        jobInfo
            .subDeviceSpecs()
            .addSubDevice(
                "AndroidDevice",
                ImmutableMap.of(),
                ImmutableList.of("AndroidInstallMainlineModulesDecorator"));
    subDevice
        .scopedSpecs()
        .add(
            com.google.wireless.qa.mobileharness.shared.proto.spec.decorator
                .AndroidInstallMainlineModulesDecoratorSpec.class
                .getSimpleName(),
            com.google.wireless.qa.mobileharness.shared.proto.spec.decorator
                .AndroidInstallMainlineModulesDecoratorSpec.newBuilder()
                .setMainlineModuleFileTags("tethering_apex, wifi_apks")
                .build());

    jobInfo.inputFiles().add("tethering_apex", tetheringApex.getAbsolutePath());
    jobInfo.inputFiles().add("wifi_apks", wifiApks.getAbsolutePath());

    assertThat(validator.validate(jobInfo)).isEmpty();
  }

  @Test
  public void validateJob_perDeviceMixedWithDefault_requiresMainlineModulesForUnsetDevice()
      throws Exception {
    File oemApks = tmpFolder.newFile("oem.apks");

    jobInfo.subDeviceSpecs().clearSubDevices();
    jobInfo
        .subDeviceSpecs()
        .addSubDevice(
            "AndroidDevice",
            ImmutableMap.of(),
            ImmutableList.of("AndroidInstallMainlineModulesDecorator"));
    var subDevice2 =
        jobInfo
            .subDeviceSpecs()
            .addSubDevice(
                "AndroidDevice",
                ImmutableMap.of(),
                ImmutableList.of("AndroidInstallMainlineModulesDecorator"));
    subDevice2
        .scopedSpecs()
        .add(
            com.google.wireless.qa.mobileharness.shared.proto.spec.decorator
                .AndroidInstallMainlineModulesDecoratorSpec.class
                .getSimpleName(),
            com.google.wireless.qa.mobileharness.shared.proto.spec.decorator
                .AndroidInstallMainlineModulesDecoratorSpec.newBuilder()
                .setMainlineModuleFileTags("oem_apks")
                .build());

    jobInfo.inputFiles().add("oem_apks", oemApks.getAbsolutePath());

    assertThat(validator.validate(jobInfo)).hasSize(1);

    File defaultApex = tmpFolder.newFile("default.apex");
    jobInfo
        .inputFiles()
        .add(
            AndroidInstallMainlineModulesDecoratorSpec.TAG_MODULE_FILES,
            defaultApex.getAbsolutePath());

    assertThat(validator.validate(jobInfo)).isEmpty();
  }

  @Test
  public void validateJob_perDeviceTagMissingFiles_fails() throws Exception {
    File pixelApex = tmpFolder.newFile("pixel.apex");

    jobInfo.subDeviceSpecs().clearSubDevices();
    var subDevice1 =
        jobInfo
            .subDeviceSpecs()
            .addSubDevice(
                "AndroidDevice",
                ImmutableMap.of(),
                ImmutableList.of("AndroidInstallMainlineModulesDecorator"));
    subDevice1
        .scopedSpecs()
        .add(
            com.google.wireless.qa.mobileharness.shared.proto.spec.decorator
                .AndroidInstallMainlineModulesDecoratorSpec.class
                .getSimpleName(),
            com.google.wireless.qa.mobileharness.shared.proto.spec.decorator
                .AndroidInstallMainlineModulesDecoratorSpec.newBuilder()
                .setMainlineModuleFileTags("pixel_apex")
                .build());
    var subDevice2 =
        jobInfo
            .subDeviceSpecs()
            .addSubDevice(
                "AndroidDevice",
                ImmutableMap.of(),
                ImmutableList.of("AndroidInstallMainlineModulesDecorator"));
    subDevice2
        .scopedSpecs()
        .add(
            com.google.wireless.qa.mobileharness.shared.proto.spec.decorator
                .AndroidInstallMainlineModulesDecoratorSpec.class
                .getSimpleName(),
            com.google.wireless.qa.mobileharness.shared.proto.spec.decorator
                .AndroidInstallMainlineModulesDecoratorSpec.newBuilder()
                .setMainlineModuleFileTags("missing_oem_tag")
                .build());

    jobInfo.inputFiles().add("pixel_apex", pixelApex.getAbsolutePath());

    assertThat(validator.validate(jobInfo)).hasSize(1);
  }

  @Test
  public void validateJob_emptyOrMalformedModuleFileTags_fails() throws Exception {
    jobInfo.subDeviceSpecs().clearSubDevices();
    var subDevice =
        jobInfo
            .subDeviceSpecs()
            .addSubDevice(
                "AndroidDevice",
                ImmutableMap.of(),
                ImmutableList.of("AndroidInstallMainlineModulesDecorator"));
    subDevice
        .scopedSpecs()
        .add(
            com.google.wireless.qa.mobileharness.shared.proto.spec.decorator
                .AndroidInstallMainlineModulesDecoratorSpec.class
                .getSimpleName(),
            com.google.wireless.qa.mobileharness.shared.proto.spec.decorator
                .AndroidInstallMainlineModulesDecoratorSpec.newBuilder()
                .setMainlineModuleFileTags("tag1,,tag2")
                .build());

    assertThat(validator.validate(jobInfo)).hasSize(1);
  }

  @Test
  public void validateJob_multiDeviceSecondDeviceWithoutDecorator_valid() throws Exception {
    File pixelApex = tmpFolder.newFile("pixel.apex");

    jobInfo.subDeviceSpecs().clearSubDevices();
    var subDevice1 =
        jobInfo
            .subDeviceSpecs()
            .addSubDevice(
                "AndroidDevice",
                ImmutableMap.of(),
                ImmutableList.of("AndroidInstallMainlineModulesDecorator"));
    subDevice1
        .scopedSpecs()
        .add(
            com.google.wireless.qa.mobileharness.shared.proto.spec.decorator
                .AndroidInstallMainlineModulesDecoratorSpec.class
                .getSimpleName(),
            com.google.wireless.qa.mobileharness.shared.proto.spec.decorator
                .AndroidInstallMainlineModulesDecoratorSpec.newBuilder()
                .setMainlineModuleFileTags("pixel_apex")
                .build());
    // Second device does not use AndroidInstallMainlineModulesDecorator.
    jobInfo.subDeviceSpecs().addSubDevice("AndroidDevice", ImmutableMap.of(), ImmutableList.of());

    jobInfo.inputFiles().add("pixel_apex", pixelApex.getAbsolutePath());

    assertThat(validator.validate(jobInfo)).isEmpty();
  }

  @Test
  public void validateJob_globalParamModuleFileTags_valid() throws Exception {
    File customApex = tmpFolder.newFile("custom.apex");
    jobInfo
        .params()
        .add(
            AndroidInstallMainlineModulesDecoratorSpec.MAINLINE_MODULE_FILE_TAGS, "custom_modules");
    jobInfo.inputFiles().add("custom_modules", customApex.getAbsolutePath());

    assertThat(validator.validate(jobInfo)).isEmpty();
  }
}
