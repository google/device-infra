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
    name = "search_corpus",
    srcs = ["SearchCorpus.java"],
    deps = [
        ":key_vocabulary",
        ":scenario_curation",
        "//src/devtools/mobileharness/fe/v6/service/proto/search:search_common_java_proto",
        "//src/devtools/mobileharness/fe/v6/service/proto/search:search_fleet_java_proto",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/search/index:fleet_index",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/search/index:postings",
        "@maven//:com_google_code_findbugs_jsr305",
        "@maven//:com_google_guava_guava",
    ],
)

# The entity boundary of the suggester: the vocabulary interface, its two implementations, and the
# alias index they derive from their registries. Kept in one target because both implementations
# share the token and alias helpers and the corpora need both.
java_library(
    name = "key_vocabulary",
    srcs = [
        "DeviceKeyVocabulary.java",
        "HostKeyVocabulary.java",
        "KeyAliasTable.java",
        "KeyTokens.java",
        "KeyVocabulary.java",
    ],
    deps = [
        ":device_key_displays",
        ":host_key_displays",
        ":scenario_curation",
        "//src/devtools/mobileharness/fe/v6/service/proto/search:search_fleet_java_proto",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/search/index:fleet_index",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/search/schema:device_keys",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/search/schema:host_keys",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/search/schema:key_descriptor",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/search/schema:key_registry",
        "@maven//:com_google_code_findbugs_jsr305",
        "@maven//:com_google_guava_guava",
    ],
)

java_library(
    name = "device_key_displays",
    srcs = ["DeviceKeyDisplays.java"],
    deps = ["//src/java/com/google/devtools/mobileharness/fe/v6/service/search/schema:key_descriptor"],
)

java_library(
    name = "host_key_displays",
    srcs = ["HostKeyDisplays.java"],
    deps = ["//src/java/com/google/devtools/mobileharness/fe/v6/service/search/schema:key_descriptor"],
)

java_library(
    name = "int_comparison_displays",
    srcs = ["IntComparisonDisplays.java"],
    deps = ["//src/devtools/mobileharness/fe/v6/service/proto/search:search_fleet_java_proto"],
)

java_library(
    name = "device_corpus",
    srcs = ["DeviceCorpus.java"],
    deps = [
        ":device_key_displays",
        ":fleet_cell_mapper",
        ":key_vocabulary",
        ":scenario_curation",
        ":search_corpus",
        "//src/devtools/mobileharness/fe/v6/service/proto/search:search_common_java_proto",
        "//src/devtools/mobileharness/fe/v6/service/proto/search:search_fleet_java_proto",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/search/index:composite_fleet_index",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/search/index:composite_postings",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/search/index:device_record",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/search/index:fleet_index",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/search/index:fleet_snapshot",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/search/index:overlay_view",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/search/index:postings",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/search/schema:device_keys",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/search/schema:key_descriptor",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/search/schema:key_registry",
        "@maven//:com_google_code_findbugs_jsr305",
        "@maven//:com_google_guava_guava",
    ],
)

java_library(
    name = "host_corpus",
    srcs = ["HostCorpus.java"],
    deps = [
        ":host_cell_mapper",
        ":host_key_displays",
        ":key_vocabulary",
        ":scenario_curation",
        ":search_corpus",
        "//src/devtools/mobileharness/fe/v6/service/proto/search:search_common_java_proto",
        "//src/devtools/mobileharness/fe/v6/service/proto/search:search_fleet_java_proto",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/search/index:fleet_index",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/search/index:fleet_index_builder",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/search/index:fleet_snapshot",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/search/index:host_record",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/search/index:postings",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/search/schema:host_keys",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/search/schema:key_descriptor",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/search/schema:key_registry",
        "@maven//:com_google_code_findbugs_jsr305",
        "@maven//:com_google_guava_guava",
    ],
)

java_library(
    name = "fleet_filter_engine",
    srcs = ["FleetFilterEngine.java"],
    deps = [
        ":search_corpus",
        "//src/devtools/mobileharness/fe/v6/service/proto/search:search_fleet_java_proto",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/search/index:fleet_index",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/search/index:postings",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/search/schema:key_descriptor",
        "@maven//:com_google_guava_guava",
        "@maven//:javax_inject_jsr330_api",
    ],
)

java_library(
    name = "fleet_cell_mapper",
    srcs = ["FleetCellMapper.java"],
    deps = [
        "//src/devtools/mobileharness/fe/v6/service/proto/search:search_common_java_proto",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/device/util:device_health",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/search/index:device_record",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/search/index:fleet_index_builder",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/search/index:fleet_snapshot",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/search/schema:device_keys",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/search/schema:host_keys",
        "@maven//:com_google_guava_guava",
        "@maven//:javax_inject_jsr330_api",
    ],
)

java_library(
    name = "host_cell_mapper",
    srcs = ["HostCellMapper.java"],
    deps = [
        "//src/devtools/mobileharness/fe/v6/service/proto/search:search_common_java_proto",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/host/util:device_health_breakdowns",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/search/index:device_utilization_counts",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/search/index:fleet_index_builder",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/search/index:fleet_snapshot",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/search/index:host_record",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/search/schema:ats_host_keys",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/search/schema:host_keys",
        "@maven//:com_google_guava_guava",
        "@maven//:javax_inject_jsr330_api",
    ],
)

java_library(
    name = "fleet_sort_comparator",
    srcs = ["FleetSortComparator.java"],
    deps = [
        ":search_corpus",
        "@maven//:com_google_guava_guava",
    ],
)

java_library(
    name = "fleet_flat_searcher",
    srcs = ["FleetFlatSearcher.java"],
    deps = [
        ":fleet_filter_engine",
        ":fleet_sort_comparator",
        ":search_corpus",
        "//src/devtools/mobileharness/fe/v6/service/proto/search:search_common_java_proto",
        "//src/devtools/mobileharness/fe/v6/service/proto/search:search_fleet_java_proto",
        "@maven//:javax_inject_jsr330_api",
    ],
)

java_library(
    name = "fleet_value_lister",
    srcs = ["FleetValueLister.java"],
    deps = [
        ":fleet_filter_engine",
        ":fleet_sort_comparator",
        ":search_corpus",
        "//src/devtools/mobileharness/fe/v6/service/proto/search:search_fleet_java_proto",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/search/index:fleet_index",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/search/index:postings",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/search/schema:key_descriptor",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/search/schema:key_registry",
        "@maven//:com_google_code_findbugs_jsr305",
        "@maven//:com_google_guava_guava",
        "@maven//:javax_inject_jsr330_api",
    ],
)

java_library(
    name = "fleet_chip_resolver",
    srcs = ["FleetChipResolver.java"],
    deps = [
        ":ats_curation",
        ":device_key_displays",
        ":host_key_displays",
        ":int_comparison_displays",
        ":scenario_curation",
        "//src/devtools/mobileharness/fe/v6/service/proto/search:search_fleet_java_proto",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/errors",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/search/schema:key_descriptor",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/search/schema:key_registry",
        "//src/java/com/google/devtools/mobileharness/shared/util/logging:google_logger",
        "@maven//:com_google_guava_guava",
        "@maven//:javax_inject_jsr330_api",
    ],
)

java_library(
    name = "scenario_curation",
    srcs = ["ScenarioCuration.java"],
    deps = [
        "//src/devtools/mobileharness/fe/v6/service/proto/search:search_fleet_java_proto",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/search/schema:key_descriptor",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/search/schema:key_registry",
        "@maven//:com_google_guava_guava",
    ],
)

java_library(
    name = "fleet_key_priority",
    srcs = ["FleetKeyPriority.java"],
    deps = [
        ":scenario_curation",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/search/schema:ats_host_keys",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/search/schema:device_keys",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/search/schema:host_keys",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/search/schema:key_descriptor",
        "@maven//:com_google_guava_guava",
    ],
)

java_library(
    name = "ats_curation",
    srcs = ["AtsCuration.java"],
    deps = [
        ":fleet_key_priority",
        ":scenario_curation",
        "//src/devtools/mobileharness/fe/v6/service/proto/search:search_fleet_java_proto",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/search/schema:ats_device_keys",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/search/schema:ats_host_keys",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/search/schema:device_keys",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/search/schema:host_keys",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/search/schema:key_descriptor",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/search/schema:key_registry",
        "@maven//:com_google_guava_guava",
        "@maven//:javax_inject_jsr330_api",
    ],
)

java_library(
    name = "scenario_curation_module",
    srcs = ["ScenarioCurationModule.java"],
    deps = [
        ":ats_curation",
        ":scenario_curation",
        "//src/devtools/mobileharness/fe/v6/service/proto/search:search_fleet_java_proto",
        "@maven//:com_google_inject_guice",
    ],
)

java_library(
    name = "fleet_promoted_keys_provider",
    srcs = ["FleetPromotedKeysProvider.java"],
    deps = [
        ":scenario_curation",
        ":search_corpus",
        "//src/devtools/mobileharness/fe/v6/service/proto/search:search_fleet_java_proto",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/search/index:fleet_index",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/search/schema:key_descriptor",
        "@maven//:com_google_guava_guava",
        "@maven//:javax_inject_jsr330_api",
    ],
)

java_library(
    name = "device_column_cataloger",
    srcs = ["DeviceColumnCataloger.java"],
    deps = [
        ":device_corpus",
        ":device_key_displays",
        ":key_catalogs",
        ":key_counts",
        "//src/devtools/mobileharness/fe/v6/service/proto/search:search_fleet_java_proto",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/search/index:fleet_index",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/search/refresh:dimension_catalog_store",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/search/schema:key_descriptor",
        "@maven//:com_google_guava_guava",
        "@maven//:javax_inject_jsr330_api",
    ],
)

java_library(
    name = "host_column_cataloger",
    srcs = ["HostColumnCataloger.java"],
    deps = [
        ":host_corpus",
        ":host_key_displays",
        ":key_catalogs",
        ":key_counts",
        "//src/devtools/mobileharness/fe/v6/service/proto/search:search_fleet_java_proto",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/search/index:fleet_index",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/search/schema:key_descriptor",
        "@maven//:com_google_guava_guava",
        "@maven//:javax_inject_jsr330_api",
    ],
)

java_library(
    name = "fleet_searcher",
    srcs = ["FleetSearcher.java"],
    deps = [
        ":fleet_flat_searcher",
        ":fleet_group_searcher",
        ":search_corpus",
        "//src/devtools/mobileharness/fe/v6/service/proto/search:search_fleet_java_proto",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/search/schema:key_descriptor",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/search/schema:key_registry",
        "@maven//:com_google_code_findbugs_jsr305",
        "@maven//:com_google_guava_guava",
        "@maven//:javax_inject_jsr330_api",
    ],
)

java_library(
    name = "search_corpus_factory",
    srcs = ["SearchCorpusFactory.java"],
    deps = [
        ":device_corpus",
        ":host_corpus",
        ":key_vocabulary",
        ":scenario_curation",
        ":search_corpus",
        "//src/devtools/mobileharness/fe/v6/service/proto/search:search_fleet_java_proto",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/search/index:dimension_overlay",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/search/index:fleet_snapshot",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/search/index:overlay_view",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/search/refresh:dimension_catalog_store",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/search/refresh:fleet_snapshot_store",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/search/schema:key_registry",
        "@maven//:com_google_code_findbugs_jsr305",
        "@maven//:com_google_guava_guava",
        "@maven//:javax_inject_jsr330_api",
    ],
)

java_library(
    name = "fleet_column_cataloger",
    srcs = ["FleetColumnCataloger.java"],
    deps = [
        ":device_column_cataloger",
        ":device_corpus",
        ":host_column_cataloger",
        ":host_corpus",
        ":search_corpus",
        "//src/devtools/mobileharness/fe/v6/service/proto/search:search_fleet_java_proto",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/search/refresh:dimension_catalog_store",
        "@maven//:javax_inject_jsr330_api",
    ],
)

java_library(
    name = "key_counts",
    srcs = ["KeyCounts.java"],
    deps = [
        ":search_corpus",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/search/index:fleet_index",
        "@maven//:com_google_guava_guava",
    ],
)

java_library(
    name = "key_catalogs",
    srcs = ["KeyCatalogs.java"],
    deps = [
        ":device_corpus",
        ":device_key_displays",
        ":host_corpus",
        ":host_key_displays",
        "//src/devtools/mobileharness/fe/v6/service/proto/search:search_fleet_java_proto",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/search/refresh:dimension_catalog_store",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/search/schema:key_descriptor",
        "@maven//:com_google_guava_guava",
    ],
)

java_library(
    name = "fleet_filter_key_cataloger",
    srcs = ["FleetFilterKeyCataloger.java"],
    deps = [
        ":device_corpus",
        ":device_key_displays",
        ":host_corpus",
        ":host_key_displays",
        ":key_catalogs",
        ":key_counts",
        ":search_corpus",
        "//src/devtools/mobileharness/fe/v6/service/proto/search:search_fleet_java_proto",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/search/refresh:dimension_catalog_store",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/search/schema:key_descriptor",
        "@maven//:com_google_guava_guava",
        "@maven//:javax_inject_jsr330_api",
    ],
)

java_library(
    name = "fleet_group_by_key_cataloger",
    srcs = ["FleetGroupByKeyCataloger.java"],
    deps = [
        ":device_corpus",
        ":device_key_displays",
        ":fleet_filter_engine",
        ":host_corpus",
        ":host_key_displays",
        ":key_catalogs",
        ":key_counts",
        ":scenario_curation",
        ":search_corpus",
        "//src/devtools/mobileharness/fe/v6/service/proto/search:search_fleet_java_proto",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/search/refresh:dimension_catalog_store",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/search/schema:key_descriptor",
        "@maven//:com_google_guava_guava",
        "@maven//:javax_inject_jsr330_api",
    ],
)

java_library(
    name = "fleet_search_config_provider",
    srcs = ["FleetSearchConfigProvider.java"],
    deps = [
        ":scenario_curation",
        "//src/devtools/mobileharness/fe/v6/service/proto/search:search_fleet_java_proto",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/search/index:fleet_snapshot",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/search/schema:device_keys",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/search/schema:host_keys",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/search/schema:key_descriptor",
        "@maven//:javax_inject_jsr330_api",
    ],
)

java_library(
    name = "fleet_group_searcher",
    srcs = ["FleetGroupSearcher.java"],
    deps = [
        ":fleet_cell_mapper",
        ":fleet_filter_engine",
        ":fleet_flat_searcher",
        ":fleet_sort_comparator",
        ":search_corpus",
        "//src/devtools/mobileharness/fe/v6/service/proto/search:search_fleet_java_proto",
        "//src/java/com/google/devtools/mobileharness/fe/v6/service/search/index:fleet_index",
        "@maven//:com_google_guava_guava",
        "@maven//:javax_inject_jsr330_api",
    ],
)
