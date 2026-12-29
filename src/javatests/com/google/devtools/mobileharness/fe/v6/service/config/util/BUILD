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
load("@rules_java//java:java_test.bzl", "java_test")
load("//src/javatests/com/google/devtools/mobileharness/builddefs:junit_test_suites.bzl", "junit_test_suites")

package(
    default_applicable_licenses = ["//:license"],
)

java_library(
    name = "fake_batch_device_config_policy",
    testonly = 1,
    srcs = ["FakeBatchDeviceConfigPolicy.java"],
    visibility = [
        "//src/javatests/com/google/devtools/mobileharness/fe/v6/service/config:__subpackages__",
    ],
    deps = [
        "//src/devtools/mobileharness/fe/v6/service/proto/config:config_service_java_proto",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/config/util:batch_device_config_policy",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/config/util:batch_device_config_util",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/config/util:oss_batch_device_config_policy",
        "@maven//:com_google_guava_guava",
    ],
)

java_library(
    name = "util_tests",
    testonly = 1,
    srcs = [
        "BatchDeviceConfigUtilTest.java",
        "ConfigBlockedGroupsTest.java",
        "ConfigConverterTest.java",
        "ConfigServiceCapabilityTest.java",
        "ConfigUtilTest.java",
    ],
    deps = [
        ":fake_batch_device_config_policy",
        "//src/devtools/mobileharness/api/deviceconfig/proto:basic_java_proto",
        "//src/devtools/mobileharness/api/deviceconfig/proto:lab_java_proto",
        "//src/devtools/mobileharness/api/model/proto:device_java_proto",
        "//src/devtools/mobileharness/api/model/proto:lab_java_proto",
        "//src/devtools/mobileharness/api/query/proto:lab_query_java_proto",
        "//src/devtools/mobileharness/fe/v6/service/proto/common:common_resources_java_proto",
        "//src/devtools/mobileharness/fe/v6/service/proto/config:config_resources_java_proto",
        "//src/devtools/mobileharness/fe/v6/service/proto/config:config_service_java_proto",
        "//src/devtools/mobileharness/shared/labinfo/proto:lab_info_service_java_proto",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/config/util:batch_device_config_policy",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/config/util:batch_device_config_util",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/config/util:config_blocked_groups",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/config/util:config_converter",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/config/util:config_service_capability",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/config/util:config_util",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/config/util:oss_batch_device_config_policy",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/util",
        "//src/java/com/google/devtools/mobileharness/shared/util/flags/core:testing",
        "//src/javatests/com/google/devtools/mobileharness/builddefs:truth",
        "@maven//:com_google_guava_guava",
        "@maven//:com_google_protobuf_protobuf_java",
        "@maven//:junit_junit",
        "@maven//:org_mockito_mockito_core",
        "@protobuf//:protobuf_java",
    ],
)

junit_test_suites(
    name = "gen_tests",
    sizes = ["small"],
    deps = [":util_tests"],
)

java_test(
    name = "NoOpConfigPusherHelperTest",
    size = "small",
    srcs = ["NoOpConfigPusherHelperTest.java"],
    deps = [
        "//src/devtools/mobileharness/api/deviceconfig/proto:device_java_proto",
        "//src/devtools/mobileharness/api/deviceconfig/proto:lab_java_proto",
        "//src/devtools/mobileharness/fe/v6/service/proto/config:config_resources_java_proto",
        "//src/devtools/mobileharness/fe/v6/service/proto/config:config_service_java_proto",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/config/util:no_op_config_pusher_helper",
        "//src/javatests/com/google/devtools/mobileharness/builddefs:truth",
        "@maven//:junit_junit",
    ],
)
