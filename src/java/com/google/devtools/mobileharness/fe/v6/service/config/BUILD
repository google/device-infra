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
    default_visibility = ["//src/devtools/mobileharness/fe/v6:visibility"],
)

java_library(
    name = "config_service_logic",
    srcs = ["ConfigServiceLogic.java"],
    deps = [
        "//src/devtools/mobileharness/fe/v6/service/proto/config:config_service_java_proto",
        "@maven//:com_google_guava_guava",
    ],
)

java_library(
    name = "config_service_logic_impl",
    srcs = ["ConfigServiceLogicImpl.java"],
    deps = [
        ":config_service_logic",
        "//src/devtools/mobileharness/fe/v6/service/proto/config:config_service_java_proto",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/config/ats:ats_device_config_template_handler",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/config/ats:ats_device_dimension_config_handler",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/config/ats:ats_host_wifi_handler",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/config/handlers:batch_get_device_dimension_configs_handler",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/config/handlers:batch_get_device_wifi_configs_handler",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/config/handlers:batch_update_device_dimension_configs_handler",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/config/handlers:batch_update_device_wifi_configs_handler",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/config/handlers:check_device_config_permission_handler",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/config/handlers:check_host_config_permission_handler",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/config/handlers:get_batch_config_dimension_key_suggestions_handler",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/config/handlers:get_batch_config_dimension_state_handler",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/config/handlers:get_batch_config_options_handler",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/config/handlers:get_device_config_handler",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/config/handlers:get_dimension_value_suggestions_handler",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/config/handlers:get_host_config_handler",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/config/handlers:get_host_default_device_config_handler",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/config/handlers:get_recommended_wifi_handler",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/config/handlers:get_wifi_suggestions_handler",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/config/handlers:preview_batch_device_dimension_config_update_handler",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/config/handlers:unlock_host_properties_handler",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/config/handlers:update_device_config_handler",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/config/handlers:update_host_config_handler",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/errors",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/util",
        "@maven//:com_google_guava_guava",
        "@maven//:javax_inject_jsr330_api",
    ],
)

java_library(
    name = "config_service_module",
    srcs = ["ConfigServiceModule.java"],
    deps = [
        ":config_service_logic",
        ":config_service_logic_impl",
        "@maven//:com_google_inject_guice",
    ],
)

java_library(
    name = "config_service_grpc_impl",
    srcs = ["ConfigServiceGrpcImpl.java"],
    deps = [
        ":config_service_logic",
        "//src/devtools/mobileharness/fe/v6/service/proto/config:config_service_java_grpc",
        "//src/devtools/mobileharness/fe/v6/service/proto/config:config_service_java_proto",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/grpc:fe_grpc_invoker",
        "@grpc-java//stub",
        "@maven//:com_google_guava_guava",
        "@maven//:javax_inject_jsr330_api",
    ],
)
