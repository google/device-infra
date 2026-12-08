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

package com.google.wireless.qa.mobileharness.shared.api.spec;

import com.google.common.base.Splitter;
import com.google.common.collect.ImmutableList;
import com.google.wireless.qa.mobileharness.shared.api.annotation.FileAnnotation;
import com.google.wireless.qa.mobileharness.shared.api.annotation.ParamAnnotation;
import java.time.Duration;

/** Specs for AndroidInstallMainlineModulesDecorator. */
public interface AndroidInstallMainlineModulesDecoratorSpec {

  /** Delimiter for separating multiple file tags in {@link #MAINLINE_MODULE_FILE_TAGS}. */
  public static final String MODULE_FILE_TAGS_DELIMITER = ",";

  /** Parses comma-separated mainline module file tags from {@link #MAINLINE_MODULE_FILE_TAGS}. */
  static ImmutableList<String> parseModuleFileTags(String rawTags) {
    return ImmutableList.copyOf(
        Splitter.on(MODULE_FILE_TAGS_DELIMITER).trimResults().split(rawTags));
  }

  @FileAnnotation(help = "The bundletool jar.", required = false)
  public static final String TAG_BUNDLETOOL_FILE = "bundletool";

  @FileAnnotation(
      help =
          "The mainline modules, which are .apks or .apex files. Used when"
              + " mainline_module_file_tags is not set.",
      required = false)
  public static final String TAG_MODULE_FILES = "mainline_modules";

  @ParamAnnotation(
      help =
          "Comma-separated input file tags specifying the mainline module files (.apks or .apex)"
              + " to install on this device. When unset, defaults to 'mainline_modules'.",
      required = false)
  public static final String MAINLINE_MODULE_FILE_TAGS = "mainline_module_file_tags";

  @ParamAnnotation(
      help = "Whether to reboot the device after installation. Default to be true",
      required = false)
  public static final String REBOOT_AFTER_INSTALLATION = "reboot_after_installation";

  public static final boolean DEFAULT_REBOOT_AFTER_INSTALLATION = true;

  @ParamAnnotation(
      help = "Whether to verify module version code after installation. Default to be false",
      required = false)
  public static final String VERIFY_INSTALLATION = "verify_installation";

  public static final boolean DEFAULT_VERIFY_INSTALLATION = false;

  @ParamAnnotation(
      help = "The timeout to wait for staged session ready in ms. Default to be 2000",
      required = false)
  public static final String WAIT_FOR_STAGED_SESSION_READY_MS = "wait_for_staged_session_ready_ms";

  public static final Duration DEFAULT_WAIT_FOR_STAGED_SESSION_READY = Duration.ofSeconds(2);

  @ParamAnnotation(
      help = "The timeout to execute 'adb install-multi-package' in minutes. Default to be 6",
      required = false)
  public static final String INSTALL_MULTI_PACKAGE_TIMEOUT_MIN =
      "install_multi_package_timeout_min";

  public static final Duration DEFAULT_INSTALL_MULTI_PACKAGE_TIMEOUT = Duration.ofMinutes(6);
}
