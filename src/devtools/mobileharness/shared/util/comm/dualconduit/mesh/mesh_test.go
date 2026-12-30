package mesh

import (
	"testing"

	clusterpb "github.com/envoyproxy/go-control-plane/envoy/config/cluster/v3"
	endpointpb "github.com/envoyproxy/go-control-plane/envoy/config/endpoint/v3"
	httppb "github.com/envoyproxy/go-control-plane/envoy/extensions/upstreams/http/v3"
	"github.com/envoyproxy/go-control-plane/pkg/resource/v3"
)

func TestGenerateSnapshot(t *testing.T) {
	ctx := t.Context()
	srv := New(ctx, 80, 443, "strict_dns")

	// Register a TCP service
	_, err := srv.RegisterEndpoint(ctx, "adb", "host-A", "127.0.0.1:5555", "tcp")
	if err != nil {
		t.Fatalf("Failed to register service: %v", err)
	}

	// Register a gRPC service
	_, err = srv.RegisterEndpoint(ctx, "foo", "host-B", "127.0.0.1:6666", "grpc")
	if err != nil {
		t.Fatalf("Failed to register service: %v", err)
	}

	snap, err := srv.generateSnapshot("v1")
	if err != nil {
		t.Fatalf("GenerateSnapshot failed: %v", err)
	}

	// Verify clusters
	clusters := snap.GetResources(resource.ClusterType)
	if len(clusters) != 2 {
		t.Errorf("generateSnapshot() clusters count = %d, want 2", len(clusters))
	}

	for _, r := range clusters {
		c, ok := r.(*clusterpb.Cluster)
		if !ok {
			t.Errorf("generateSnapshot() resource type = %T, want *clusterpb.Cluster", r)
			continue
		}
		if c.Name == "cluster.foo.host-B" {
			opts := c.TypedExtensionProtocolOptions
			if opts == nil {
				t.Errorf("generateSnapshot() cluster %q TypedExtensionProtocolOptions is nil, want non-nil", c.Name)
				continue
			}
			httpProtoOptsKey := "envoy.extensions.upstreams.http.v3.HttpProtocolOptions"
			rawOpts, ok := opts[httpProtoOptsKey]
			if !ok {
				t.Errorf("generateSnapshot() cluster %q TypedExtensionProtocolOptions missing key %q, want present", c.Name, httpProtoOptsKey)
				continue
			}
			var protoOpts httppb.HttpProtocolOptions
			err := rawOpts.UnmarshalTo(&protoOpts)
			if err != nil {
				t.Errorf("generateSnapshot() failed to unmarshal HttpProtocolOptions for cluster %q: %v", c.Name, err)
				continue
			}
			explicitConfig := protoOpts.GetExplicitHttpConfig()
			if explicitConfig == nil {
				t.Errorf("generateSnapshot() cluster %q ExplicitHttpConfig is nil, want non-nil", c.Name)
				continue
			}
			http2Opts := explicitConfig.GetHttp2ProtocolOptions()
			if http2Opts == nil {
				t.Errorf("generateSnapshot() cluster %q Http2ProtocolOptions is nil, want non-nil", c.Name)
			}
		}
	}

	// Verify listeners
	listeners := snap.GetResources(resource.ListenerType)
	if len(listeners) != 2 {
		t.Errorf("generateSnapshot() listeners count = %d, want 2", len(listeners))
	}
}

func TestDeregisterEndpoint_GRPCKeepsListenerWithEmptyEndpoints(t *testing.T) {
	ctx := t.Context()
	srv := New(ctx, 80, 443, "strict_dns")

	logicalName, err := srv.RegisterEndpoint(ctx, "olc", "satlab-host", "127.0.0.1:39701", "grpc")
	if err != nil {
		t.Fatalf("RegisterEndpoint() failed: %v", err)
	}
	if logicalName != "olc.satlab-host.dcon" {
		t.Fatalf("RegisterEndpoint() logicalName = %q, want %q", logicalName, "olc.satlab-host.dcon")
	}

	if err := srv.DeregisterEndpoint(ctx, "olc", "satlab-host", "127.0.0.1:39701"); err != nil {
		t.Fatalf("DeregisterEndpoint() failed: %v", err)
	}

	snap, err := srv.generateSnapshot("v2")
	if err != nil {
		t.Fatalf("generateSnapshot() after DeregisterEndpoint failed: %v", err)
	}

	listeners := snap.GetResources(resource.ListenerType)
	if _, ok := listeners["olc.satlab-host.dcon"]; !ok {
		t.Errorf("generateSnapshot() missing listener %q after DeregisterEndpoint, got %v", "olc.satlab-host.dcon", listeners)
	}

	clusters := snap.GetResources(resource.ClusterType)
	if _, ok := clusters["cluster.olc.satlab-host"]; !ok {
		t.Errorf("generateSnapshot() missing cluster %q after DeregisterEndpoint, got %v", "cluster.olc.satlab-host", clusters)
	}

	endpoints := snap.GetResources(resource.EndpointType)
	epResource, ok := endpoints["cluster.olc.satlab-host"]
	if !ok {
		t.Fatalf("generateSnapshot() missing endpoint %q after DeregisterEndpoint, got %v", "cluster.olc.satlab-host", endpoints)
	}
	cla, ok := epResource.(*endpointpb.ClusterLoadAssignment)
	if !ok {
		t.Fatalf("generateSnapshot() endpoint resource type = %T, want *endpointpb.ClusterLoadAssignment", epResource)
	}
	if len(cla.GetEndpoints()) != 1 || len(cla.GetEndpoints()[0].GetLbEndpoints()) != 0 {
		t.Errorf("generateSnapshot() LbEndpoints = %v, want 0 endpoints", cla.GetEndpoints())
	}

	// Re-registering the service on a new port should restore the endpoint on the same listener.
	if _, err := srv.RegisterEndpoint(ctx, "olc", "satlab-host", "127.0.0.1:43563", "grpc"); err != nil {
		t.Fatalf("RegisterEndpoint() on reconnect failed: %v", err)
	}
	snap, err = srv.generateSnapshot("v3")
	if err != nil {
		t.Fatalf("generateSnapshot() after reconnect failed: %v", err)
	}
	epResource = snap.GetResources(resource.EndpointType)["cluster.olc.satlab-host"]
	cla, ok = epResource.(*endpointpb.ClusterLoadAssignment)
	if !ok {
		t.Fatalf("generateSnapshot() endpoint resource type = %T, want *endpointpb.ClusterLoadAssignment", epResource)
	}
	if len(cla.GetEndpoints()) != 1 || len(cla.GetEndpoints()[0].GetLbEndpoints()) != 1 {
		t.Errorf("generateSnapshot() LbEndpoints after reconnect = %v, want 1 endpoint", cla.GetEndpoints())
	}
}

// httpProtocolOptions returns the HttpProtocolOptions of cluster c, or nil if
// the cluster has none.
func httpProtocolOptions(t *testing.T, c *clusterpb.Cluster) *httppb.HttpProtocolOptions {
	t.Helper()
	rawOpts, ok := c.GetTypedExtensionProtocolOptions()["envoy.extensions.upstreams.http.v3.HttpProtocolOptions"]
	if !ok {
		return nil
	}
	var opts httppb.HttpProtocolOptions
	if err := rawOpts.UnmarshalTo(&opts); err != nil {
		t.Fatalf("UnmarshalTo() HttpProtocolOptions of cluster %q failed: %v", c.GetName(), err)
	}
	return &opts
}

// TestGenerateSnapshot_HTTPMaxRequestsPerConnection checks that the limit is
// set on the clusters of HTTP conduits only, and only when the option asks for
// it.
func TestGenerateSnapshot_HTTPMaxRequestsPerConnection(t *testing.T) {
	const (
		httpCluster = "cluster.web.host-A"
		grpcCluster = "cluster.foo.host-B"
		tcpCluster  = "cluster.adb.host-C"
	)
	for _, tc := range []struct {
		name string
		opts []Option
		// wantLimit is the limit expected on the HTTP cluster; 0 means that
		// the cluster must not have common HTTP protocol options at all.
		wantLimit uint32
	}{
		{name: "default"},
		{name: "zero", opts: []Option{WithHTTPMaxRequestsPerConnection(0)}},
		{name: "one", opts: []Option{WithHTTPMaxRequestsPerConnection(1)}, wantLimit: 1},
		{name: "many", opts: []Option{WithHTTPMaxRequestsPerConnection(100)}, wantLimit: 100},
	} {
		t.Run(tc.name, func(t *testing.T) {
			ctx := t.Context()
			srv := New(ctx, 80, 443, "strict_dns", tc.opts...)
			for _, e := range []struct{ service, host, addr, protocol string }{
				{"web", "host-A", "127.0.0.1:4444", "http"},
				{"foo", "host-B", "127.0.0.1:6666", "grpc"},
				{"adb", "host-C", "127.0.0.1:5555", "tcp"},
			} {
				if _, err := srv.RegisterEndpoint(ctx, e.service, e.host, e.addr, e.protocol); err != nil {
					t.Fatalf("RegisterEndpoint(%q, %q, %q, %q) failed: %v", e.service, e.host, e.addr, e.protocol, err)
				}
			}
			snap, err := srv.generateSnapshot("v1")
			if err != nil {
				t.Fatalf("generateSnapshot() failed: %v", err)
			}
			clusters := snap.GetResources(resource.ClusterType)
			for _, name := range []string{httpCluster, grpcCluster, tcpCluster} {
				c, ok := clusters[name].(*clusterpb.Cluster)
				if !ok {
					t.Fatalf("generateSnapshot() cluster %q = %T, want *clusterpb.Cluster", name, clusters[name])
				}
				protoOpts := httpProtocolOptions(t, c)
				if name == tcpCluster && protoOpts != nil {
					t.Errorf("generateSnapshot() cluster %q HttpProtocolOptions = %v, want none", name, protoOpts)
				}
				if name == httpCluster && protoOpts.GetExplicitHttpConfig().GetHttpProtocolOptions() == nil {
					t.Errorf("generateSnapshot() cluster %q ExplicitHttpConfig = %v, want HTTP/1.1 protocol options", name, protoOpts.GetExplicitHttpConfig())
				}
				common := protoOpts.GetCommonHttpProtocolOptions()
				if name != httpCluster || tc.wantLimit == 0 {
					if common != nil {
						t.Errorf("generateSnapshot() cluster %q CommonHttpProtocolOptions = %v, want none", name, common)
					}
					continue
				}
				if got := common.GetMaxRequestsPerConnection().GetValue(); got != tc.wantLimit {
					t.Errorf("generateSnapshot() cluster %q MaxRequestsPerConnection = %d, want %d", name, got, tc.wantLimit)
				}
			}
		})
	}
}
