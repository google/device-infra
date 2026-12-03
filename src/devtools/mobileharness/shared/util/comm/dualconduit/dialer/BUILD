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

load("@rules_go//go:def.bzl", "go_library", "go_test")

package(
    default_applicable_licenses = ["//:license"],
    default_visibility = [
        "//src/devtools/mobileharness/shared/util/comm/dualconduit/cmd/dialer:__pkg__",
        "//src/devtools/mobileharness/shared/util/comm/dualconduit/tests:__pkg__",
    ],
)

go_library(
    name = "dialer",
    srcs = [
        "dialer.go",
        "retry.go",
    ],
    importpath = "github.com/google/device-infra/src/devtools/mobileharness/shared/util/comm/dualconduit/dialer",
    deps = [
        "//src/devtools/mobileharness/shared/util/comm/dualconduit/conduit",
        "//src/devtools/mobileharness/shared/util/comm/dualconduit/proto:dual_conduit_go_proto",
        "//src/devtools/mobileharness/shared/util/comm/dualconduit/proto:dual_conduit_service_go_grpc",
        "//src/devtools/mobileharness/shared/util/comm/dualconduit/rxconn",
        "//src/devtools/mobileharness/shared/util/comm/dualconduit/session",
        "//src/devtools/mobileharness/shared/util/comm/dualconduit/transport",
        "//src/devtools/mobileharness/shared/util/comm/dualconduit/version",
        "@com_github_jjeffcaii_reactor_go//scheduler",
        "@com_github_rsocket_rsocket_go//:rsocket-go",
        "@com_github_rsocket_rsocket_go//core/transport",
        "@com_github_rsocket_rsocket_go//payload",
        "@com_github_rsocket_rsocket_go//rx/flux",
        "@io_opentelemetry_go_otel_metric//:metric",
        "@io_opentelemetry_go_otel_trace//:trace",
        "@io_opentelemetry_go_otel//:otel",
        "@io_opentelemetry_go_otel//attribute",
        "@io_opentelemetry_go_otel//propagation",
        "@com_github_google_uuid//:uuid",
        "@org_golang_google_grpc//codes",
        "@org_golang_google_grpc//status",
        "@org_golang_google_protobuf//proto",
    ],
)

go_test(
    name = "dialer_test",
    srcs = [
        "dialer_test.go",
        "retry_test.go",
    ],
    embed = [":dialer"],
    deps = [
        "//src/devtools/mobileharness/shared/util/comm/dualconduit/nettest",
        "//src/devtools/mobileharness/shared/util/comm/dualconduit/proto:dual_conduit_go_proto",
        "//src/devtools/mobileharness/shared/util/comm/dualconduit/session",
        "//src/devtools/mobileharness/shared/util/comm/dualconduit/transport",
        "@com_github_rsocket_rsocket_go//:rsocket-go",
        "@com_github_rsocket_rsocket_go//core",
        "@com_github_rsocket_rsocket_go//core/transport",
        "@com_github_rsocket_rsocket_go//payload",
        "@com_github_rsocket_rsocket_go//rx",
        "@com_github_rsocket_rsocket_go//rx/flux",
        "@com_github_rsocket_rsocket_go//rx/mono",
        "@io_opentelemetry_go_otel_trace//:trace",
        "@org_golang_google_grpc//codes",
        "@org_golang_google_grpc//status",
        "@org_golang_google_protobuf//proto",
    ],
)
