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

# Mobile Harness shared spec proto files.

load("@protobuf//bazel:cc_proto_library.bzl", "cc_proto_library")
load("@protobuf//bazel:java_lite_proto_library.bzl", "java_lite_proto_library")
load("@protobuf//bazel:java_proto_library.bzl", "java_proto_library")
load("@protobuf//bazel:proto_library.bzl", "proto_library")

package(
    default_applicable_licenses = ["//:license"],
    default_visibility = ["//visibility:public"],
)

# If you are adding a new spec, please add it as a dependency here. If your spec is
# not in the deps list here, it may not be included in the lab server build and will
# fail to be populated.
proto_library(
    name = "spec",
    deps = [
        ":android_adb_shell_decorator_spec_proto",
        ":android_aflags_decorator_spec_proto",
        ":android_business_logic_skip_module_decorator_spec_proto",
        ":android_desktop_ota_update_decorator_spec_proto",
        ":android_device_features_check_decorator_spec_proto",
        ":android_device_setting_decorator_spec_proto",
        ":android_dump_sys_decorator_spec_proto",
        ":android_emulator_video_decorator_spec_proto",
        ":android_file_puller_decorator_spec_proto",
        ":android_flash_gki_decorator_spec_proto",
        ":android_instrumentation_spec_proto",
        ":android_lab_test_support_settings_decorator_spec_proto",
        ":android_logcat_decorator_spec_proto",
        ":android_logcat_monitoring_decorator_spec_proto",
        ":android_mainline_modules_check_decorator_spec_proto",
        ":android_min_sdk_version_check_decorator_spec_proto",
        ":android_network_activity_logging_decorator_spec_proto",
        ":android_reverse_usb_tethering_decorator_spec_proto",
        ":android_robo_test_spec_proto",
        ":android_runtime_stats_decorator_spec_proto",
        ":android_set_wifi_decorator_spec_proto",
        ":android_show_instruction_decorator_spec_proto",
        ":android_switch_language_decorator_spec_proto",
        ":android_switch_user_decorator_spec_proto",
        ":android_test_loop_test_spec_proto",
        ":android_video_decorator_spec_proto",
        ":apk_precondition_check_decorator_spec_proto",
        ":base_spec_proto",
        ":install_apk_step_spec_proto",
        ":job_spec_proto",
        ":mobly_decorator_adapter_spec_proto",
        ":no_op_decorator_spec_proto",
        ":no_op_driver_spec_proto",
        ":python_version_check_decorator_spec_proto",
        ":slate_driver_spec_proto",
    ],
)

cc_proto_library(
    name = "spec_cc_proto",
    deps = [":spec"],
)

java_proto_library(
    name = "spec_java_proto",
    deps = [":spec"],
)

################################################################################
# Common libraries in alphabetical order
################################################################################

proto_library(
    name = "base_spec_proto",
    srcs = ["base_spec.proto"],
    deps = [
        "@protobuf//:descriptor_proto",
    ],
)

cc_proto_library(
    name = "base_spec_cc_proto",
    deps = [":base_spec_proto"],
)

java_proto_library(
    name = "base_spec_java_proto",
    deps = [":base_spec_proto"],
)

proto_library(
    name = "job_spec_proto",
    srcs = ["job_spec.proto"],
    deps = [
        ":base_spec_proto",
    ],
)

cc_proto_library(
    name = "job_spec_cc_proto",
    deps = [":job_spec_proto"],
)

java_proto_library(
    name = "job_spec_java_proto",
    deps = [":job_spec_proto"],
)

################################################################################
# Driver/decorator specs in alphabetical order
################################################################################

proto_library(
    name = "android_account_decorator_spec_proto",
    srcs = ["decorator/android_account_decorator_spec.proto"],
    deps = [
        ":base_spec_proto",
    ],
)

java_proto_library(
    name = "android_account_decorator_spec_java_proto",
    deps = [":android_account_decorator_spec_proto"],
)

proto_library(
    name = "android_adb_shell_decorator_spec_proto",
    srcs = ["decorator/android_adb_shell_decorator_spec.proto"],
    deps = [":base_spec_proto"],
)

cc_proto_library(
    name = "android_adb_shell_decorator_spec_cc_proto",
    deps = [":android_adb_shell_decorator_spec_proto"],
)

java_proto_library(
    name = "android_adb_shell_decorator_spec_java_proto",
    deps = [":android_adb_shell_decorator_spec_proto"],
)

proto_library(
    name = "android_aflags_decorator_spec_proto",
    srcs = ["decorator/android_aflags_decorator_spec.proto"],
    deps = [":base_spec_proto"],
)

java_proto_library(
    name = "android_aflags_decorator_spec_java_proto",
    deps = [":android_aflags_decorator_spec_proto"],
)

proto_library(
    name = "android_ats_dynamic_config_pusher_decorator_spec_proto",
    srcs = ["decorator/android_ats_dynamic_config_pusher_decorator_spec.proto"],
    deps = [":base_spec_proto"],
)

java_proto_library(
    name = "android_ats_dynamic_config_pusher_decorator_spec_java_proto",
    deps = [":android_ats_dynamic_config_pusher_decorator_spec_proto"],
)

proto_library(
    name = "android_business_logic_skip_module_decorator_spec_proto",
    srcs = ["decorator/android_business_logic_skip_module_decorator_spec.proto"],
    deps = [":base_spec_proto"],
)

java_proto_library(
    name = "android_business_logic_skip_module_decorator_spec_java_proto",
    deps = [":android_business_logic_skip_module_decorator_spec_proto"],
)

proto_library(
    name = "android_desktop_ota_update_decorator_spec_proto",
    srcs = ["decorator/android_desktop_ota_update_decorator_spec.proto"],
    deps = [":base_spec_proto"],
)

cc_proto_library(
    name = "android_desktop_ota_update_decorator_spec_cc_proto",
    deps = [":android_desktop_ota_update_decorator_spec_proto"],
)

java_proto_library(
    name = "android_desktop_ota_update_decorator_spec_java_proto",
    deps = [":android_desktop_ota_update_decorator_spec_proto"],
)

proto_library(
    name = "android_device_features_check_decorator_spec_proto",
    srcs = ["decorator/android_device_features_check_decorator_spec.proto"],
    deps = [
        ":base_spec_proto",
    ],
)

java_proto_library(
    name = "android_device_features_check_decorator_spec_java_proto",
    deps = [":android_device_features_check_decorator_spec_proto"],
)

proto_library(
    name = "android_device_setting_decorator_spec_proto",
    srcs = ["decorator/android_device_settings_decorator_spec.proto"],
    deps = [
        ":base_spec_proto",
    ],
)

cc_proto_library(
    name = "android_device_setting_decorator_spec_cc_proto",
    deps = [":android_device_setting_decorator_spec_proto"],
)

java_proto_library(
    name = "android_device_setting_decorator_spec_java_proto",
    deps = [":android_device_setting_decorator_spec_proto"],
)

proto_library(
    name = "android_dump_sys_decorator_spec_proto",
    srcs = ["decorator/android_dump_sys_decorator_spec.proto"],
    deps = [":base_spec_proto"],
)

java_proto_library(
    name = "android_dump_sys_decorator_spec_java_proto",
    deps = [":android_dump_sys_decorator_spec_proto"],
)

proto_library(
    name = "android_emulator_video_decorator_spec_proto",
    srcs = ["decorator/android_emulator_video_decorator_spec.proto"],
    deps = [
        ":base_spec_proto",
    ],
)

java_proto_library(
    name = "android_emulator_video_decorator_spec_java_proto",
    deps = [":android_emulator_video_decorator_spec_proto"],
)

proto_library(
    name = "android_file_puller_decorator_spec_proto",
    srcs = ["decorator/android_file_puller_decorator_spec.proto"],
    deps = [":base_spec_proto"],
)

java_proto_library(
    name = "android_file_puller_decorator_spec_java_proto",
    deps = [":android_file_puller_decorator_spec_proto"],
)

proto_library(
    name = "android_instrumentation_spec_proto",
    srcs = ["driver/android_instrumentation_spec.proto"],
    deps = [
        ":base_spec_proto",
    ],
)

java_proto_library(
    name = "android_instrumentation_spec_java_proto",
    deps = [":android_instrumentation_spec_proto"],
)

proto_library(
    name = "android_lab_test_support_settings_decorator_spec_proto",
    srcs = ["decorator/android_lab_test_support_settings_decorator_spec.proto"],
    deps = [
        ":base_spec_proto",
    ],
)

java_proto_library(
    name = "android_lab_test_support_settings_decorator_spec_java_proto",
    deps = [":android_lab_test_support_settings_decorator_spec_proto"],
)

proto_library(
    name = "android_logcat_decorator_spec_proto",
    srcs = ["decorator/android_logcat_decorator_spec.proto"],
    deps = [":base_spec_proto"],
)

java_proto_library(
    name = "android_logcat_decorator_spec_java_proto",
    deps = [":android_logcat_decorator_spec_proto"],
)

proto_library(
    name = "android_mainline_modules_check_decorator_spec_proto",
    srcs = ["decorator/android_mainline_modules_check_decorator_spec.proto"],
    deps = [
        ":base_spec_proto",
    ],
)

java_proto_library(
    name = "android_mainline_modules_check_decorator_spec_java_proto",
    deps = [":android_mainline_modules_check_decorator_spec_proto"],
)

proto_library(
    name = "android_min_sdk_version_check_decorator_spec_proto",
    srcs = ["decorator/android_min_sdk_version_check_decorator_spec.proto"],
    deps = [
        ":base_spec_proto",
    ],
)

java_proto_library(
    name = "android_min_sdk_version_check_decorator_spec_java_proto",
    deps = [":android_min_sdk_version_check_decorator_spec_proto"],
)

proto_library(
    name = "android_network_activity_logging_decorator_spec_proto",
    srcs = ["decorator/android_network_activity_logging_decorator_spec.proto"],
    deps = [
        ":base_spec_proto",
    ],
)

java_proto_library(
    name = "android_network_activity_logging_decorator_spec_java_proto",
    deps = [":android_network_activity_logging_decorator_spec_proto"],
)

proto_library(
    name = "android_reverse_usb_tethering_decorator_spec_proto",
    srcs = ["decorator/android_reverse_usb_tethering_decorator_spec.proto"],
    deps = [
        ":base_spec_proto",
    ],
)

java_proto_library(
    name = "android_reverse_usb_tethering_decorator_spec_java_proto",
    deps = [":android_reverse_usb_tethering_decorator_spec_proto"],
)

proto_library(
    name = "android_set_wifi_decorator_spec_proto",
    srcs = ["decorator/android_set_wifi_decorator_spec.proto"],
    deps = [
        ":base_spec_proto",
    ],
)

java_proto_library(
    name = "android_set_wifi_decorator_spec_java_proto",
    deps = [":android_set_wifi_decorator_spec_proto"],
)

proto_library(
    name = "android_shipping_api_level_check_decorator_spec_proto",
    srcs = ["decorator/android_shipping_api_level_check_decorator_spec.proto"],
    deps = [
        ":base_spec_proto",
    ],
)

java_proto_library(
    name = "android_shipping_api_level_check_decorator_spec_java_proto",
    deps = [":android_shipping_api_level_check_decorator_spec_proto"],
)

proto_library(
    name = "android_show_instruction_decorator_spec_proto",
    srcs = ["decorator/android_show_instruction_decorator_spec.proto"],
    deps = [
        ":base_spec_proto",
    ],
)

java_proto_library(
    name = "android_show_instruction_decorator_spec_java_proto",
    deps = [":android_show_instruction_decorator_spec_proto"],
)

proto_library(
    name = "android_switch_language_decorator_spec_proto",
    srcs = ["decorator/android_switch_language_decorator_spec.proto"],
    deps = [":base_spec_proto"],
)

java_proto_library(
    name = "android_switch_language_decorator_spec_java_proto",
    deps = [":android_switch_language_decorator_spec_proto"],
)

proto_library(
    name = "android_switch_user_decorator_spec_proto",
    srcs = ["decorator/android_switch_user_decorator_spec.proto"],
    deps = [":base_spec_proto"],
)

java_proto_library(
    name = "android_switch_user_decorator_spec_java_proto",
    deps = [":android_switch_user_decorator_spec_proto"],
)

proto_library(
    name = "android_video_decorator_spec_proto",
    srcs = ["decorator/android_video_decorator_spec.proto"],
    deps = [
        ":base_spec_proto",
    ],
)

java_proto_library(
    name = "android_video_decorator_spec_java_proto",
    deps = [":android_video_decorator_spec_proto"],
)

proto_library(
    name = "apk_precondition_check_decorator_spec_proto",
    srcs = ["decorator/apk_precondition_check_decorator_spec.proto"],
    deps = [":base_spec_proto"],
)

java_proto_library(
    name = "apk_precondition_check_decorator_spec_java_proto",
    deps = [":apk_precondition_check_decorator_spec_proto"],
)

proto_library(
    name = "report_log_collector_decorator_spec_proto",
    srcs = ["decorator/report_log_collector_decorator_spec.proto"],
    deps = [":base_spec_proto"],
)

java_proto_library(
    name = "report_log_collector_decorator_spec_java_proto",
    deps = [":report_log_collector_decorator_spec_proto"],
)

proto_library(
    name = "device_info_collector_decorator_spec_proto",
    srcs = ["decorator/device_info_collector_decorator_spec.proto"],
    deps = [":base_spec_proto"],
)

java_proto_library(
    name = "device_info_collector_decorator_spec_java_proto",
    deps = [":device_info_collector_decorator_spec_proto"],
)

proto_library(
    name = "report_integrity_collector_decorator_spec_proto",
    srcs = ["decorator/report_integrity_collector_decorator_spec.proto"],
    deps = [":base_spec_proto"],
)

java_proto_library(
    name = "report_integrity_collector_decorator_spec_java_proto",
    deps = [":report_integrity_collector_decorator_spec_proto"],
)

proto_library(
    name = "install_apk_step_spec_proto",
    srcs = ["decorator/install_apk_step_spec.proto"],
    deps = [":base_spec_proto"],
)

java_proto_library(
    name = "install_apk_step_spec_java_proto",
    deps = [":install_apk_step_spec_proto"],
)

cc_proto_library(
    name = "install_apk_step_spec_cc_proto",
    deps = [":install_apk_step_spec_proto"],
)

proto_library(
    name = "mobly_decorator_adapter_spec_proto",
    srcs = ["decorator/mobly_decorator_adapter_spec.proto"],
    deps = [
        ":base_spec_proto",
        ":testbed_decorator_adapter_spec_proto",
    ],
)

java_proto_library(
    name = "mobly_decorator_adapter_spec_java_proto",
    deps = [":mobly_decorator_adapter_spec_proto"],
)

proto_library(
    name = "no_op_decorator_spec_proto",
    srcs = ["decorator/no_op_decorator_spec.proto"],
    deps = [
        ":base_spec_proto",
        "//src/devtools/mobileharness/api/model/proto:test_proto",
    ],
)

cc_proto_library(
    name = "no_op_decorator_spec_cc_proto",
    deps = [":no_op_decorator_spec_proto"],
)

java_proto_library(
    name = "no_op_decorator_spec_java_proto",
    deps = [":no_op_decorator_spec_proto"],
)

proto_library(
    name = "no_op_driver_spec_proto",
    srcs = ["driver/no_op_driver_spec.proto"],
    deps = [
        ":base_spec_proto",
        "//src/devtools/mobileharness/api/model/proto:test_proto",
    ],
)

cc_proto_library(
    name = "no_op_driver_spec_cc_proto",
    deps = [":no_op_driver_spec_proto"],
)

java_proto_library(
    name = "no_op_driver_spec_java_proto",
    deps = [":no_op_driver_spec_proto"],
)

proto_library(
    name = "slate_driver_spec_proto",
    srcs = ["driver/slate_driver_spec.proto"],
    deps = [
        ":base_spec_proto",
    ],
)

java_proto_library(
    name = "slate_driver_spec_java_proto",
    deps = [":slate_driver_spec_proto"],
)

proto_library(
    name = "testbed_decorator_adapter_spec_proto",
    srcs = ["decorator/testbed_decorator_adapter_spec.proto"],
    deps = [
        ":base_spec_proto",
        "//src/java/com/google/wireless/qa/mobileharness/shared/proto:common_proto",
    ],
)

java_proto_library(
    name = "testbed_decorator_adapter_spec_java_proto",
    deps = [":testbed_decorator_adapter_spec_proto"],
)

proto_library(
    name = "tradefed_test_spec_proto",
    srcs = ["driver/tradefed_test_spec.proto"],
    deps = [":base_spec_proto"],
)

java_proto_library(
    name = "tradefed_test_spec_java_proto",
    deps = [":tradefed_test_spec_proto"],
)

proto_library(
    name = "android_robo_test_spec_proto",
    srcs = ["driver/android_robo_test_spec.proto"],
    deps = [":base_spec_proto"],
)

cc_proto_library(
    name = "android_robo_test_spec_cc_proto",
    deps = [":android_robo_test_spec_proto"],
)

java_proto_library(
    name = "android_robo_test_spec_java_proto",
    deps = [":android_robo_test_spec_proto"],
)

proto_library(
    name = "android_runtime_stats_decorator_spec_proto",
    srcs = ["decorator/android_runtime_stats_decorator_spec.proto"],
    deps = [
        ":base_spec_proto",
    ],
)

java_proto_library(
    name = "android_runtime_stats_decorator_spec_java_proto",
    deps = [":android_runtime_stats_decorator_spec_proto"],
)

proto_library(
    name = "android_test_loop_test_spec_proto",
    srcs = ["driver/android_test_loop_test_spec.proto"],
    deps = [
        ":base_spec_proto",
        "@protobuf//:duration_proto",
    ],
)

cc_proto_library(
    name = "android_test_loop_test_spec_cc_proto",
    deps = [":android_test_loop_test_spec_proto"],
)

java_proto_library(
    name = "android_test_loop_test_spec_java_proto",
    deps = [":android_test_loop_test_spec_proto"],
)

proto_library(
    name = "android_logcat_monitoring_decorator_spec_proto",
    srcs = ["decorator/android_logcat_monitoring_decorator_spec.proto"],
    deps = [":base_spec_proto"],
)

java_proto_library(
    name = "android_logcat_monitoring_decorator_spec_java_proto",
    deps = [":android_logcat_monitoring_decorator_spec_proto"],
)

java_proto_library(
    name = "android_flash_gki_decorator_spec_java_proto",
    deps = [":android_flash_gki_decorator_spec_proto"],
)

proto_library(
    name = "android_flash_gki_decorator_spec_proto",
    srcs = ["decorator/android_flash_gki_decorator_spec.proto"],
    deps = [":base_spec_proto"],
)

proto_library(
    name = "python_version_check_decorator_spec_proto",
    srcs = ["decorator/python_version_check_decorator_spec.proto"],
    deps = [":base_spec_proto"],
)

java_proto_library(
    name = "python_version_check_decorator_spec_java_proto",
    deps = [":python_version_check_decorator_spec_proto"],
)
