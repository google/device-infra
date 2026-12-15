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

import com.google.common.collect.ImmutableList;
import com.google.devtools.mobileharness.api.model.error.MobileHarnessException;
import com.google.wireless.qa.mobileharness.shared.model.job.JobInfo;
import com.google.wireless.qa.mobileharness.shared.model.job.in.spec.SpecConfigable;
import com.google.wireless.qa.mobileharness.shared.proto.spec.decorator.AndroidInstallMainlineModulesDecoratorSpec;
import java.util.ArrayList;
import java.util.List;

/** Job validator for {@code AndroidInstallMainlineModulesDecorator}. */
public class AndroidInstallMainlineModulesDecoratorJobValidator
    implements JobValidator, SpecConfigable<AndroidInstallMainlineModulesDecoratorSpec> {

  private static final String DECORATOR_NAME = "AndroidInstallMainlineModulesDecorator";

  @Override
  public List<String> validate(JobInfo job) throws InterruptedException {
    List<String> errors = new ArrayList<>();
    try {
      if (job.inputFiles()
          .isTagNotEmpty(
              com.google.wireless.qa.mobileharness.shared.api.spec
                  .AndroidInstallMainlineModulesDecoratorSpec.TAG_BUNDLETOOL_FILE)) {
        job.inputFiles()
            .checkUnique(
                com.google.wireless.qa.mobileharness.shared.api.spec
                    .AndroidInstallMainlineModulesDecoratorSpec.TAG_BUNDLETOOL_FILE);
      }
    } catch (MobileHarnessException e) {
      errors.add(e.getMessage());
    }

    List<AndroidInstallMainlineModulesDecoratorSpec> specs;
    try {
      specs =
          job.combinedSpecForDevices(
              this, subDeviceSpec -> subDeviceSpec.decorators().getAll().contains(DECORATOR_NAME));
      if (specs.isEmpty()) {
        specs = ImmutableList.of(job.combinedSpec(this));
      }
    } catch (MobileHarnessException e) {
      errors.add(e.getMessage());
      return errors;
    }

    for (AndroidInstallMainlineModulesDecoratorSpec spec : specs) {
      validateModuleFilesForDevice(job, spec, errors);
    }
    return errors;
  }

  private static void validateModuleFilesForDevice(
      JobInfo job, AndroidInstallMainlineModulesDecoratorSpec spec, List<String> errors) {
    String tagModuleFiles =
        com.google.wireless.qa.mobileharness.shared.api.spec
            .AndroidInstallMainlineModulesDecoratorSpec.TAG_MODULE_FILES;
    if (!spec.hasMainlineModuleFileTags()) {
      if (spec.getMainlineModulesList().isEmpty()) {
        checkTagNotEmpty(job, tagModuleFiles, errors);
      }
      return;
    }

    ImmutableList<String> tags =
        com.google.wireless.qa.mobileharness.shared.api.spec
            .AndroidInstallMainlineModulesDecoratorSpec.parseModuleFileTags(
            spec.getMainlineModuleFileTags());
    if (tags.stream().anyMatch(String::isEmpty)) {
      errors.add(
          String.format(
              "Invalid %s parameter '%s': file tags must not be empty.",
              com.google.wireless.qa.mobileharness.shared.api.spec
                  .AndroidInstallMainlineModulesDecoratorSpec.MAINLINE_MODULE_FILE_TAGS,
              spec.getMainlineModuleFileTags()));
      return;
    }
    for (String tag : tags) {
      if (tag.equals(tagModuleFiles) && !spec.getMainlineModulesList().isEmpty()) {
        continue;
      }
      checkTagNotEmpty(job, tag, errors);
    }
  }

  private static void checkTagNotEmpty(JobInfo job, String tag, List<String> errors) {
    try {
      job.inputFiles().checkNotEmpty(tag);
    } catch (MobileHarnessException e) {
      errors.add(e.getMessage());
    }
  }
}
