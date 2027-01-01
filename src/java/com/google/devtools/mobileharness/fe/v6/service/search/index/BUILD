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
    name = "fleet_search_index",
    srcs = ["FleetSearchIndex.java"],
    deps = [
        "//src/devtools/mobileharness/fe/v6/service/proto/search:search_fleet_java_proto",
        "@maven//:com_google_guava_guava",
    ],
)

java_library(
    name = "device_record",
    srcs = ["DeviceRecord.java"],
    deps = [
        "//src/java/com/google/devtools/mobileharness/shared/util/auto:auto_value",
        "@maven//:com_google_guava_guava",
    ],
)

java_library(
    name = "host_record",
    srcs = ["HostRecord.java"],
    deps = [
        ":device_utilization_counts",
        "//src/devtools/mobileharness/fe/v6/service/proto/host:host_resources_java_proto",
        "//src/java/com/google/devtools/mobileharness/shared/util/auto:auto_value",
        "@maven//:com_google_guava_guava",
    ],
)

java_library(
    name = "device_utilization_counts",
    srcs = ["DeviceUtilizationCounts.java"],
)

java_library(
    name = "device_enrichment",
    srcs = ["DeviceEnrichment.java"],
    deps = [
        "//src/java/com/google/devtools/mobileharness/shared/util/auto:auto_value",
        "@maven//:com_google_guava_guava",
    ],
)

java_library(
    name = "host_enrichment",
    srcs = ["HostEnrichment.java"],
    deps = [
        ":device_utilization_counts",
        "//src/java/com/google/devtools/mobileharness/shared/util/auto:auto_value",
        "@maven//:com_google_guava_guava",
    ],
)

java_library(
    name = "core_fleet_raw_data",
    srcs = ["CoreFleetRawData.java"],
    deps = [
        ":device_enrichment",
        ":host_enrichment",
        "//src/devtools/mobileharness/api/query/proto:lab_query_java_proto",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/search/schema:key_descriptor",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/util",
        "//src/java/com/google/devtools/mobileharness/shared/util/auto:auto_value",
        "@maven//:com_google_errorprone_error_prone_annotations",
        "@maven//:com_google_guava_guava",
    ],
)

java_library(
    name = "value_key_pair",
    srcs = ["ValueKeyPair.java"],
)

java_library(
    name = "key_count",
    srcs = ["KeyCount.java"],
)

java_library(
    name = "fleet_index",
    srcs = [
        "CoreFleetIndex.java",
        "FleetIndex.java",
    ],
    deps = [
        ":key_count",
        ":key_stats",
        ":value_key_pair",
        "//src/java/com/google/devtools/mobileharness/shared/util/auto:auto_value",
        "@maven//:com_google_guava_guava",
    ],
)

java_library(
    name = "key_stats",
    srcs = ["KeyStats.java"],
)

java_library(
    name = "postings",
    srcs = ["Postings.java"],
    deps = [
        "@maven//:com_google_guava_guava",
    ],
)

java_library(
    name = "lazy_postings",
    srcs = ["LazyPostings.java"],
    deps = [
        ":device_record",
        ":host_record",
        ":postings",
        "@maven//:com_google_guava_guava",
    ],
)

java_library(
    name = "fleet_snapshot",
    srcs = ["FleetSnapshot.java"],
    deps = [
        ":device_record",
        ":fleet_index",
        ":host_record",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/search/pull:dimension_overlay_raw",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/util",
        "//src/java/com/google/devtools/mobileharness/shared/util/auto:auto_value",
        "@maven//:com_google_guava_guava",
    ],
)

java_library(
    name = "fleet_index_builder",
    srcs = ["FleetIndexBuilder.java"],
    deps = [
        ":core_fleet_raw_data",
        ":device_enrichment",
        ":device_record",
        ":fleet_index",
        ":fleet_snapshot",
        ":host_enrichment",
        ":host_record",
        ":key_count",
        ":key_stats",
        ":value_key_pair",
        "//src/devtools/mobileharness/api/model/proto:device_java_proto",
        "//src/devtools/mobileharness/api/model/proto:lab_java_proto",
        "//src/devtools/mobileharness/api/query/proto:lab_query_java_proto",
        "//src/devtools/mobileharness/fe/v6/service/proto/host:host_resources_java_proto",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/host/util:device_health_breakdowns",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/host/util:host_connectivity_statuses",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/search/pull:dimension_overlay_raw",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/search/schema:ats_host_keys",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/search/schema:device_keys",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/search/schema:host_keys",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/search/schema:key_descriptor",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/util",
        "@maven//:com_google_guava_guava",
        "@maven//:javax_inject_jsr330_api",
    ],
)

java_library(
    name = "dimension_overlay",
    srcs = ["DimensionOverlay.java"],
    deps = [
        ":fleet_snapshot",
        ":key_stats",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/search/pull:dimension_overlay_raw",
        "@maven//:com_google_errorprone_error_prone_annotations",
        "@maven//:com_google_guava_guava",
    ],
)

java_library(
    name = "overlay_view",
    srcs = ["OverlayView.java"],
    deps = [
        ":dimension_overlay",
        ":fleet_snapshot",
        ":key_stats",
        "@maven//:com_google_guava_guava",
    ],
)

java_library(
    name = "composite_fleet_index",
    srcs = ["CompositeFleetIndex.java"],
    deps = [
        ":fleet_index",
        ":key_count",
        ":key_stats",
        ":overlay_view",
        ":value_key_pair",
        "@maven//:com_google_guava_guava",
    ],
)

java_library(
    name = "composite_postings",
    srcs = ["CompositePostings.java"],
    deps = [
        ":overlay_view",
        ":postings",
        "@maven//:com_google_guava_guava",
    ],
)
