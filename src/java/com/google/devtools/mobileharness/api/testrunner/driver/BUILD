# Copyright 2022 Google LLC
#
# Licensed under the Apache License, Version 2.0 (the "License");
# you may not use this file except in compliance with the License.
# You may obtain a copy of the License at
#
#    https://www.apache.org/licenses/LICENSE-2.0
#
# Unless required by applicable law or agreed to in writing, software
# distributed under the License is distributed on an "AS IS" BASIS,
# WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
# See the License for the specific language governing permissions and
# limitations under the License.
#

load("@rules_java//java:java_library.bzl", "java_library")

package(
    default_applicable_licenses = ["//:license"],
)

java_library(
    name = "customer_asset_invalid_exception",
    srcs = ["CustomerAssetInvalidException.java"],
    visibility = [
        "//java/com/google/devtools/mobileharness/infra/controller/test/local/utp/common:__pkg__",
        "//java/com/google/devtools/mobileharness/infra/controller/test/local/utp/converter/driver/android/instrumentation:__pkg__",
        "//java/com/google/devtools/mobileharness/infra/controller/test/local/utp/driver:__pkg__",
        "//javatests/com/google/devtools/mobileharness/infra/controller/test/local/utp/common:__pkg__",
        "//javatests/com/google/devtools/mobileharness/infra/controller/test/local/utp/driver:__pkg__",
    ],
    deps = [
        "//src/java/com/google/devtools/mobileharness/api/model/error",
        "@maven//:com_google_code_findbugs_jsr305",
    ],
)

java_library(
    name = "customer_test_execution_timeout_exception",
    srcs = ["CustomerTestExecutionTimeoutException.java"],
    visibility = [
        "//java/com/google/devtools/mobileharness/api/testrunner/driver:__pkg__",
        "//java/com/google/devtools/mobileharness/infra/controller/test/local/utp/common:__pkg__",
        "//java/com/google/devtools/mobileharness/infra/controller/test/local/utp/driver:__pkg__",
        "//java/com/google/wireless/qa/mobileharness/shared/api:__pkg__",
        "//javatests/com/google/devtools/mobileharness/api/testrunner/driver:__pkg__",
        "//javatests/com/google/devtools/mobileharness/infra/controller/test/local/utp/common:__pkg__",
        "//javatests/com/google/devtools/mobileharness/infra/controller/test/local/utp/driver:__pkg__",
        "//javatests/com/google/wireless/qa/mobileharness/shared/api/driver:__pkg__",
    ],
    deps = [
        "//src/java/com/google/devtools/mobileharness/api/model/error",
        "@maven//:com_google_code_findbugs_jsr305",
    ],
)
