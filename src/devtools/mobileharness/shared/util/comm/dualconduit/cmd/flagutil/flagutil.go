// Package flagutil provides utilities for parsing flags for DualConduit commands.
package flagutil

import (
	"flag"
	"fmt"
	"math"
	"os"
	"strconv"
	"strings"

	dconpb "github.com/google/device-infra/src/devtools/mobileharness/shared/util/comm/dualconduit/proto/dconpb"
	"github.com/google/device-infra/src/devtools/mobileharness/shared/util/comm/dualconduit/rxconn"
)

const (
	// DefaultStreamWindowMiB is the default of the flag stream_window_mib.
	DefaultStreamWindowMiB = rxconn.DefaultWindow >> 20
	// StreamWindowFlagName is the name of the CLI flag for the stream window.
	StreamWindowFlagName = "stream_window_mib"
	// StreamWindowEnvVar is the environment variable fallback for
	// stream_window_mib when the flag is not explicitly set on the command line.
	StreamWindowEnvVar = "DCON_STREAM_WINDOW_MIB"
	// StreamWindowUsage is the usage text of the flag stream_window_mib.
	StreamWindowUsage = "Flow control: how many MiB this process is ready to hold for one direction of one stream when the local side of the stream does not read. A whole number from 1 to 65536 (falls back to DCON_STREAM_WINDOW_MIB if not set on the command line). The other side of a conduit may have another value"
	// maxStreamWindowMiB keeps a typing mistake from asking for a window
	// that no machine has the memory for (and keeps mib<<20 within int on 32-bit).
	maxStreamWindowMiB = min(1<<16, math.MaxInt>>20)

	// HTTPMaxRequestsPerConnectionFlagName is the name of the acceptor flag
	// that limits the requests on one upstream connection of an HTTP conduit.
	HTTPMaxRequestsPerConnectionFlagName = "http_max_requests_per_connection"
	// HTTPMaxRequestsPerConnectionEnvVar is the environment variable fallback
	// for http_max_requests_per_connection when the flag is not explicitly set
	// on the command line.
	HTTPMaxRequestsPerConnectionEnvVar = "DCON_HTTP_MAX_REQUESTS_PER_CONNECTION"
	// HTTPMaxRequestsPerConnectionUsage is the usage text of the flag
	// http_max_requests_per_connection.
	HTTPMaxRequestsPerConnectionUsage = "HTTP conduits: how many requests Envoy sends on one upstream connection before it closes the connection. 0 sets no limit, so Envoy reuses idle connections. 1 opens a connection for each request, which avoids a 503 when the backend closes an idle connection as the next request arrives (falls back to DCON_HTTP_MAX_REQUESTS_PER_CONNECTION if not set on the command line). gRPC and TCP conduits are not affected"
)

// isSet reports whether the flag name was set on the command line parsed by
// fs.
func isSet(fs *flag.FlagSet, name string) bool {
	set := false
	fs.Visit(func(f *flag.Flag) {
		if f.Name == name {
			set = true
		}
	})
	return set
}

// RegisterHTTPMaxRequestsPerConnection registers the flag
// http_max_requests_per_connection on fs. The returned func, called after
// fs.Parse, returns the limit using the precedence: explicit
// --http_max_requests_per_connection CLI flag > non-empty
// DCON_HTTP_MAX_REQUESTS_PER_CONNECTION env var > 0 (no limit).
func RegisterHTTPMaxRequestsPerConnection(fs *flag.FlagSet) func() (uint32, error) {
	limit := fs.Uint64(HTTPMaxRequestsPerConnectionFlagName, 0, HTTPMaxRequestsPerConnectionUsage)
	return func() (uint32, error) {
		if isSet(fs, HTTPMaxRequestsPerConnectionFlagName) {
			if *limit > math.MaxUint32 {
				return 0, fmt.Errorf("%s is %d, want a whole number from 0 to %d", HTTPMaxRequestsPerConnectionFlagName, *limit, uint32(math.MaxUint32))
			}
			return uint32(*limit), nil
		}
		if raw := strings.TrimSpace(os.Getenv(HTTPMaxRequestsPerConnectionEnvVar)); raw != "" {
			n, err := strconv.ParseUint(raw, 10, 32)
			if err != nil {
				return 0, fmt.Errorf("%s=%q is not a whole number from 0 to %d: %w", HTTPMaxRequestsPerConnectionEnvVar, raw, uint32(math.MaxUint32), err)
			}
			return uint32(n), nil
		}
		return 0, nil
	}
}

// RegisterStreamWindow registers the flag stream_window_mib on fs. The
// returned func, called after fs.Parse, returns the window in bytes,
// resolved as resolveStreamWindowBytes does.
func RegisterStreamWindow(fs *flag.FlagSet) func() (int, error) {
	mib := fs.Int(StreamWindowFlagName, DefaultStreamWindowMiB, StreamWindowUsage)
	return func() (int, error) {
		return resolveStreamWindowBytes(fs, *mib)
	}
}

// streamWindowBytes returns the window of a stream, in bytes, for the value
// mib of the flag stream_window_mib. It returns an error for a value below 1
// or above maxStreamWindowMiB.
func streamWindowBytes(mib int) (int, error) {
	if mib < 1 || mib > maxStreamWindowMiB {
		return 0, fmt.Errorf("stream_window_mib is %d, want a whole number of MiB from 1 to %d", mib, maxStreamWindowMiB)
	}
	return mib << 20, nil
}

// resolveStreamWindowBytes returns the stream window in bytes using the
// precedence: explicit --stream_window_mib CLI flag > non-empty
// DCON_STREAM_WINDOW_MIB env var > default flagMiB. fs is the FlagSet the
// flag was registered on.
func resolveStreamWindowBytes(fs *flag.FlagSet, flagMiB int) (int, error) {
	if isSet(fs, StreamWindowFlagName) {
		return streamWindowBytes(flagMiB)
	}
	if raw := strings.TrimSpace(os.Getenv(StreamWindowEnvVar)); raw != "" {
		mib, err := strconv.Atoi(raw)
		if err != nil {
			return 0, fmt.Errorf("%s=%q is not a whole number of MiB: %w", StreamWindowEnvVar, raw, err)
		}
		bytes, err := streamWindowBytes(mib)
		if err != nil {
			return 0, fmt.Errorf("%s: %w", StreamWindowEnvVar, err)
		}
		return bytes, nil
	}
	return streamWindowBytes(flagMiB)
}

// MultiString is a custom flag type that collects multiple string values.
type MultiString []string

// String returns the string representation of the flag.
func (s *MultiString) String() string {
	return fmt.Sprint(*s)
}

// Set appends the value to the list.
func (s *MultiString) Set(value string) error {
	*s = append(*s, value)
	return nil
}

// ParseForwardConduitFlags parses the values of the -L flag, each as
// ParseForwardConduitFlag does. Two values with the same entry port are an
// error: an entry port leads to one destination.
func ParseForwardConduitFlags(flagValues []string) ([]*dconpb.EstablishConduitRequest, error) {
	reqs := make([]*dconpb.EstablishConduitRequest, 0, len(flagValues))
	seen := make(map[int32]string)
	for _, v := range flagValues {
		req, err := ParseForwardConduitFlag(v)
		if err != nil {
			return nil, fmt.Errorf("-L %s: %w", v, err)
		}
		if first, ok := seen[req.EntryPort]; ok {
			return nil, fmt.Errorf("entry port %d is in two -L flags: %s and %s", req.EntryPort, first, v)
		}
		seen[req.EntryPort] = v
		reqs = append(reqs, req)
	}
	return reqs, nil
}

// ParseForwardConduitFlag parses a forward conduit flag value in the format "port:endpoint".
func ParseForwardConduitFlag(flagValue string) (*dconpb.EstablishConduitRequest, error) {
	parts := strings.SplitN(flagValue, ":", 2)
	if len(parts) != 2 {
		return nil, fmt.Errorf("invalid -L flag format, expected entry_port:destination_endpoint")
	}
	entryPortStr := parts[0]
	destinationEndpoint := parts[1]

	entryPort, err := strconv.Atoi(entryPortStr)
	if err != nil {
		return nil, fmt.Errorf("invalid entry port in -L flag: %v", err)
	}

	return &dconpb.EstablishConduitRequest{
		Type:                dconpb.EstablishConduitRequest_CONDUIT_TYPE_FORWARD,
		AutoReconnect:       true,
		EntryPort:           int32(entryPort),
		DestinationEndpoint: destinationEndpoint,
	}, nil
}
