// The acceptor server is a command line tool to start a dual conduit acceptor.
package main

import (
	"context"
	"flag"
	"fmt"
	"log/slog"
	"net"
	"os"
	"os/signal"
	"syscall"

	"github.com/google/device-infra/src/devtools/mobileharness/shared/util/comm/dualconduit/acceptor"
	"github.com/google/device-infra/src/devtools/mobileharness/shared/util/comm/dualconduit/cmd/flagutil"
	"github.com/google/device-infra/src/devtools/mobileharness/shared/util/comm/dualconduit/cmd/logutil"
	"github.com/google/device-infra/src/devtools/mobileharness/shared/util/comm/dualconduit/cmd/otelutil"
	"github.com/google/device-infra/src/devtools/mobileharness/shared/util/comm/dualconduit/mesh"
	dcontransport "github.com/google/device-infra/src/devtools/mobileharness/shared/util/comm/dualconduit/transport"
	"github.com/google/device-infra/src/devtools/mobileharness/shared/util/comm/dualconduit/version"
	rsockettransport "github.com/rsocket/rsocket-go/core/transport"
	"google.golang.org/grpc"
)

const serviceName = "dualconduit-acceptor"

func main() {
	logutil.Setup("/logs/acceptor.log", serviceName)
	printVersion := flag.Bool("version", false, "Print version information and exit")
	port := flag.Int("port", 7878, "The RSocket server port")
	transportType := flag.String("transport", "tcp", "The transport protocol to use (tcp, websocket)")
	xdsPort := flag.Int("xds_port", 18000, "The xDS gRPC server port")
	reverseForwardAddress := flag.String("reverse_forward_address", "127.0.0.1", "The address to register in xDS for reverse conduits")
	httpPort := flag.Int("http_port", 80, "The port for HTTP data plane in Envoy")
	tcpPort := flag.Int("tcp_port", 443, "The port for TCP data plane in Envoy")
	clusterDiscoveryType := flag.String("cluster_discovery_type", "strict_dns", "The cluster discovery type for registered services in xDS (static, strict_dns, logical_dns)")
	resolveStreamWindow := flagutil.RegisterStreamWindow(flag.CommandLine)
	resolveHTTPMaxRequestsPerConnection := flagutil.RegisterHTTPMaxRequestsPerConnection(flag.CommandLine)
	flag.Parse()

	version.PrintBanner()
	if *printVersion {
		os.Exit(0)
	}

	ctx, cancel := context.WithCancel(context.Background())
	defer cancel()

	streamWindow, err := resolveStreamWindow()
	if err != nil {
		slog.ErrorContext(ctx, "Invalid stream window", "error", err)
		os.Exit(1)
	}

	httpMaxRequestsPerConnection, err := resolveHTTPMaxRequestsPerConnection()
	if err != nil {
		slog.ErrorContext(ctx, "Invalid HTTP max requests per connection", "error", err)
		os.Exit(1)
	}

	slog.InfoContext(ctx, "Starting dualconduit-acceptor", "version", version.Version, "stream_window_mib", streamWindow>>20, "http_max_requests_per_connection", httpMaxRequestsPerConnection)

	// Initialize OpenTelemetry telemetry (traces and metrics)
	shutdownTelemetry, err := otelutil.InitTelemetry(ctx, serviceName)
	if err != nil {
		slog.ErrorContext(ctx, "Failed to initialize OpenTelemetry", "error", err)
	} else {
		defer shutdownTelemetry(ctx)
	}

	// Initialize mesh server (xDS server)
	meshServer := mesh.New(ctx, *httpPort, *tcpPort, *clusterDiscoveryType, mesh.WithHTTPMaxRequestsPerConnection(httpMaxRequestsPerConnection))

	newTransporter := func() (rsockettransport.ServerTransporter, error) {
		serverCfg := dcontransport.ServerConfig{
			Port:          *port,
			TransportType: dcontransport.Transport(*transportType),
		}
		return dcontransport.CreateServerTransport(serverCfg)
	}

	// Start xDS gRPC server
	go func() {
		grpcServer := grpc.NewServer()
		meshServer.RegisterGRPC(grpcServer)

		lis, err := net.Listen("tcp", fmt.Sprintf(":%d", *xdsPort))
		if err != nil {
			slog.ErrorContext(ctx, "Failed to listen on xDS port", "port", *xdsPort, "error", err)
			os.Exit(1)
		}
		slog.InfoContext(ctx, "xDS server listening", "port", *xdsPort)
		if err := grpcServer.Serve(lis); err != nil {
			slog.ErrorContext(ctx, "xDS server error", "error", err)
			os.Exit(1)
		}
	}()

	// Start Acceptor service
	go func() {
		srv, err := acceptor.New(newTransporter, meshServer, *reverseForwardAddress)
		if err != nil {
			slog.ErrorContext(ctx, "Failed to create acceptor", "error", err)
			os.Exit(1)
		}
		srv.Manager.SetStreamWindow(streamWindow)
		if err := srv.Run(ctx); err != nil {
			slog.ErrorContext(ctx, "Acceptor error", "error", err)
			os.Exit(1)
		}
	}()

	// Wait for termination signal
	sigs := make(chan os.Signal, 1)
	signal.Notify(sigs, syscall.SIGINT, syscall.SIGTERM)
	<-sigs

	cancel()
	slog.InfoContext(ctx, "Acceptor shutting down")
}
