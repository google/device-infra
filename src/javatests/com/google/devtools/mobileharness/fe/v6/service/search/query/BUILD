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
load("//src/javatests/com/google/devtools/mobileharness/builddefs:junit_test_suites.bzl", "junit_test_suites")

package(
    default_applicable_licenses = ["//:license"],
)

java_library(
    name = "tests",
    testonly = 1,
    srcs = glob(["*.java"]),
    deps = [
        "//src/devtools/mobileharness/api/model/proto:device_java_proto",
        "//src/devtools/mobileharness/api/model/proto:lab_java_proto",
        "//src/devtools/mobileharness/api/query/proto:lab_query_java_proto",
        "//src/devtools/mobileharness/fe/v6/service/proto/host:host_resources_java_proto",
        "//src/devtools/mobileharness/fe/v6/service/proto/search:search_common_java_proto",
        "//src/devtools/mobileharness/fe/v6/service/proto/search:search_fleet_java_proto",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/errors",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/search/index:core_fleet_raw_data",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/search/index:device_utilization_counts",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/search/index:dimension_overlay",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/search/index:fleet_index",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/search/index:fleet_index_builder",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/search/index:fleet_snapshot",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/search/index:host_enrichment",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/search/index:host_record",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/search/index:lazy_postings",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/search/index:overlay_view",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/search/index:postings",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/search/pull:dimension_overlay_raw",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/search/query:ats_curation",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/search/query:device_corpus",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/search/query:fleet_chip_resolver",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/search/query:fleet_column_cataloger",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/search/query:fleet_filter_engine",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/search/query:fleet_filter_key_cataloger",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/search/query:fleet_flat_searcher",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/search/query:fleet_group_by_key_cataloger",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/search/query:fleet_group_searcher",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/search/query:fleet_key_priority",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/search/query:fleet_promoted_keys_provider",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/search/query:fleet_search_config_provider",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/search/query:fleet_sort_comparator",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/search/query:fleet_value_lister",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/search/query:host_cell_mapper",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/search/query:host_column_cataloger",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/search/query:host_corpus",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/search/query:int_comparison_displays",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/search/query:key_vocabulary",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/search/query:scenario_curation",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/search/query:search_corpus",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/search/query:search_corpus_factory",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/search/refresh:dimension_catalog_store",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/search/refresh:fleet_snapshot_store",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/search/schema:ats_device_keys",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/search/schema:ats_host_keys",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/search/schema:device_keys",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/search/schema:host_keys",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/search/schema:key_descriptor",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/search/schema:key_registry",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/util",
        "//src/javatests/com/google/devtools/mobileharness/builddefs:truth",
        "@grpc-java//core",
        "@maven//:com_google_code_findbugs_jsr305",
        "@maven//:com_google_guava_guava",
        "@maven//:com_google_inject_guice",
        "@maven//:com_google_truth_extensions_truth_proto_extension",
        "@maven//:junit_junit",
    ],
)

junit_test_suites(
    name = "gen_tests",
    sizes = [
        "small",
    ],
    deps = [":tests"],
)
