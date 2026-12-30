// Package mesh implements the xDS control plane for DualConduit.
// It manages Envoy configurations and snapshots to route traffic to dynamic conduits.
package mesh

import (
	"context"
	"fmt"
	"log/slog"
	"net"
	"strconv"
	"sync"
	"time"

	// Google3 packages
	clusterservicepb "github.com/envoyproxy/go-control-plane/envoy/service/cluster/v3"
	discoverygrpcpb "github.com/envoyproxy/go-control-plane/envoy/service/discovery/v3"
	endpointservicepb "github.com/envoyproxy/go-control-plane/envoy/service/endpoint/v3"
	listenerservicepb "github.com/envoyproxy/go-control-plane/envoy/service/listener/v3"
	routeservicepb "github.com/envoyproxy/go-control-plane/envoy/service/route/v3"
	runtimeservicepb "github.com/envoyproxy/go-control-plane/envoy/service/runtime/v3"
	secretservicepb "github.com/envoyproxy/go-control-plane/envoy/service/secret/v3"
	"google.golang.org/grpc"

	"github.com/envoyproxy/go-control-plane/pkg/cache/types"
	"github.com/envoyproxy/go-control-plane/pkg/cache/v3"
	"github.com/envoyproxy/go-control-plane/pkg/resource/v3"
	"github.com/envoyproxy/go-control-plane/pkg/server/v3"

	// Protocol Buffer imports
	anypb "google.golang.org/protobuf/types/known/anypb"
	durationpb "google.golang.org/protobuf/types/known/durationpb"
	wrapperspb "google.golang.org/protobuf/types/known/wrapperspb"
	clusterpb "github.com/envoyproxy/go-control-plane/envoy/config/cluster/v3"
	corepb "github.com/envoyproxy/go-control-plane/envoy/config/core/v3"
	endpointpb "github.com/envoyproxy/go-control-plane/envoy/config/endpoint/v3"
	listenerpb "github.com/envoyproxy/go-control-plane/envoy/config/listener/v3"
	routepb "github.com/envoyproxy/go-control-plane/envoy/config/route/v3"
	routerpb "github.com/envoyproxy/go-control-plane/envoy/extensions/filters/http/router/v3"
	tlsinspectorpb "github.com/envoyproxy/go-control-plane/envoy/extensions/filters/listener/tls_inspector/v3"
	hcmpb "github.com/envoyproxy/go-control-plane/envoy/extensions/filters/network/http_connection_manager/v3"
	tcppb "github.com/envoyproxy/go-control-plane/envoy/extensions/filters/network/tcp_proxy/v3"
	httppb "github.com/envoyproxy/go-control-plane/envoy/extensions/upstreams/http/v3"
)

// ServiceInfo holds information about a registered service.
type ServiceInfo struct {
	ServiceName       string
	Hostname          string
	PhysicalAddresses map[string]bool // key: physicalAddress
	Protocol          string          // "tcp" or "grpc"
}

// Server wraps the go-control-plane server and manages snapshots.
type Server struct {
	cache                cache.SnapshotCache
	server               server.Server
	mu                   sync.Mutex
	services             map[string]*ServiceInfo // key: logicalName
	version              int
	tcpPort              int
	httpPort             int
	clusterDiscoveryType clusterpb.Cluster_DiscoveryType

	// httpMaxRequestsPerConnection is set by WithHTTPMaxRequestsPerConnection.
	httpMaxRequestsPerConnection uint32
}

// Option configures a Server created by New.
type Option func(*Server)

// WithHTTPMaxRequestsPerConnection limits how many requests Envoy sends on one
// upstream connection of an HTTP conduit before it closes the connection.
//
// 0, the default, sets no limit: Envoy keeps idle upstream connections and
// reuses them. A backend that closes an idle connection just as Envoy sends
// the next request on it makes that request fail with a 503.
//
// 1 makes Envoy open a connection for each request, so it never holds an idle
// connection that the backend could close. The cost is a new stream in the
// conduit for each request.
//
// gRPC and TCP conduits are not affected.
func WithHTTPMaxRequestsPerConnection(n uint32) Option {
	return func(s *Server) {
		s.httpMaxRequestsPerConnection = n
	}
}

var discoveryTypes = map[string]clusterpb.Cluster_DiscoveryType{
	"static":      clusterpb.Cluster_STATIC,
	"strict_dns":  clusterpb.Cluster_STRICT_DNS,
	"logical_dns": clusterpb.Cluster_LOGICAL_DNS,
	"eds":         clusterpb.Cluster_EDS,
}

// New creates a new Server.
func New(ctx context.Context, httpPort, tcpPort int, discoveryTypeStr string, opts ...Option) *Server {
	// Create a cache
	cache := cache.NewSnapshotCache(false, cache.IDHash{}, nil)

	// Create a server
	srv := server.NewServer(ctx, cache, nil)

	discType, ok := discoveryTypes[discoveryTypeStr]
	if !ok {
		slog.WarnContext(ctx, "Unknown discovery type, defaulting to STRICT_DNS", "type", discoveryTypeStr)
		discType = clusterpb.Cluster_STRICT_DNS
	}

	s := &Server{
		cache:                cache,
		server:               srv,
		services:             make(map[string]*ServiceInfo),
		httpPort:             httpPort,
		tcpPort:              tcpPort,
		clusterDiscoveryType: discType,
	}
	for _, opt := range opts {
		opt(s)
	}
	return s
}

// RegisterEndpoint adds or updates an endpoint and pushes a new snapshot.
func (s *Server) RegisterEndpoint(ctx context.Context, serviceName, hostname, physicalAddress, protocol string) (string, error) {
	s.mu.Lock()
	defer s.mu.Unlock()

	logicalName := fmt.Sprintf("%s.%s.dcon", serviceName, hostname)
	info, ok := s.services[logicalName]
	if !ok {
		info = &ServiceInfo{
			ServiceName:       serviceName,
			Hostname:          hostname,
			PhysicalAddresses: make(map[string]bool),
			Protocol:          protocol,
		}
		s.services[logicalName] = info
	}

	if _, exists := info.PhysicalAddresses[physicalAddress]; exists {
		// Endpoint is already registered, no need to update the snapshot.
		return logicalName, nil
	}

	info.PhysicalAddresses[physicalAddress] = true

	s.version++
	err := s.updateSnapshot(ctx)
	if err != nil {
		return "", err
	}
	return logicalName, nil
}

// Endpoints returns the physical addresses that are registered for a service
// of a host.
func (s *Server) Endpoints(serviceName, hostname string) []string {
	s.mu.Lock()
	defer s.mu.Unlock()
	info, ok := s.services[fmt.Sprintf("%s.%s.dcon", serviceName, hostname)]
	if !ok {
		return nil
	}
	addresses := make([]string, 0, len(info.PhysicalAddresses))
	for address := range info.PhysicalAddresses {
		addresses = append(addresses, address)
	}
	return addresses
}

// DeregisterEndpoint removes an endpoint and pushes a new snapshot.
func (s *Server) DeregisterEndpoint(ctx context.Context, serviceName, hostname, physicalAddress string) error {
	s.mu.Lock()
	defer s.mu.Unlock()

	logicalName := fmt.Sprintf("%s.%s.dcon", serviceName, hostname)
	info, ok := s.services[logicalName]
	if !ok {
		return nil
	}

	if _, exists := info.PhysicalAddresses[physicalAddress]; exists {
		delete(info.PhysicalAddresses, physicalAddress)
		// For gRPC services, keep the service entry with an empty PhysicalAddresses map so
		// that the LDS ApiListener and CDS Cluster remain present with an empty EDS
		// ClusterLoadAssignment during transient conduit disconnects/reboots. Deleting the
		// LDS Listener causes proxyless gRPC xDS clients without ignore_resource_deletion to
		// fail with "LDS resource does not exist" and can permanently wedge cached channels
		// when they enter gRPC idle mode.
		if len(info.PhysicalAddresses) == 0 && info.Protocol != "grpc" {
			delete(s.services, logicalName)
		}

		s.version++
		return s.updateSnapshot(ctx)
	}
	return nil
}

func (s *Server) updateSnapshot(ctx context.Context) error {
	version := fmt.Sprintf("v%d", s.version)
	snap, err := s.generateSnapshot(version)
	if err != nil {
		slog.ErrorContext(ctx, "Failed to generate snapshot", "error", err)
		return err
	}

	// We assume node ID is "node" for simplicity. In real case it should match Envoy node ID.
	err = s.cache.SetSnapshot(ctx, "node", snap)
	if err != nil {
		slog.ErrorContext(ctx, "Failed to set snapshot", "error", err)
		return err
	}
	return nil
}

// generateSnapshot creates a snapshot from active services.
// Caller must hold s.mu.
func (s *Server) generateSnapshot(version string) (*cache.Snapshot, error) {
	var clusters []types.Resource
	var listeners []types.Resource
	var endpoints []types.Resource

	// Base listener for port 443 (TCP SNI matching)
	// This listener will be updated with new FilterChains as services are added.
	var filterChains []*listenerpb.FilterChain

	for logicalName, info := range s.services {
		clusterName := fmt.Sprintf("cluster.%s.%s", info.ServiceName, info.Hostname)

		var addrs []string
		for addr := range info.PhysicalAddresses {
			addrs = append(addrs, addr)
		}

		// Determine cluster discovery type. gRPC requires EDS.
		discoveryType := s.clusterDiscoveryType
		if info.Protocol == "grpc" {
			discoveryType = clusterpb.Cluster_EDS
		}

		// Create Cluster
		c := &clusterpb.Cluster{
			Name:                 clusterName,
			ConnectTimeout:       durationpb.New(5 * time.Second),
			ClusterDiscoveryType: &clusterpb.Cluster_Type{Type: discoveryType},
			LbPolicy:             clusterpb.Cluster_ROUND_ROBIN,
			DnsLookupFamily:      clusterpb.Cluster_V4_ONLY,
		}

		if discoveryType == clusterpb.Cluster_EDS {
			c.EdsClusterConfig = &clusterpb.Cluster_EdsClusterConfig{
				EdsConfig: &corepb.ConfigSource{
					ConfigSourceSpecifier: &corepb.ConfigSource_Ads{
						Ads: &corepb.AggregatedConfigSource{},
					},
				},
			}
			endpoints = append(endpoints, makeEndpoints(clusterName, addrs))
		} else {
			c.LoadAssignment = makeEndpoints(clusterName, addrs)
		}

		if info.Protocol == "grpc" {
			options := &httppb.HttpProtocolOptions{
				UpstreamProtocolOptions: &httppb.HttpProtocolOptions_ExplicitHttpConfig_{
					ExplicitHttpConfig: &httppb.HttpProtocolOptions_ExplicitHttpConfig{
						ProtocolConfig: &httppb.HttpProtocolOptions_ExplicitHttpConfig_Http2ProtocolOptions{
							Http2ProtocolOptions: &corepb.Http2ProtocolOptions{},
						},
					},
				},
			}
			anyOptions, err := anypb.New(options)
			if err != nil {
				return nil, fmt.Errorf("failed to marshal gRPC HttpProtocolOptions: %w", err)
			}
			c.TypedExtensionProtocolOptions = map[string]*anypb.Any{
				"envoy.extensions.upstreams.http.v3.HttpProtocolOptions": anyOptions,
			}
		} else if info.Protocol == "http" {
			options := &httppb.HttpProtocolOptions{
				UpstreamProtocolOptions: &httppb.HttpProtocolOptions_ExplicitHttpConfig_{
					ExplicitHttpConfig: &httppb.HttpProtocolOptions_ExplicitHttpConfig{
						ProtocolConfig: &httppb.HttpProtocolOptions_ExplicitHttpConfig_HttpProtocolOptions{
							HttpProtocolOptions: &corepb.Http1ProtocolOptions{},
						},
					},
				},
			}
			if s.httpMaxRequestsPerConnection > 0 {
				options.CommonHttpProtocolOptions = &corepb.HttpProtocolOptions{
					MaxRequestsPerConnection: &wrapperspb.UInt32Value{Value: s.httpMaxRequestsPerConnection},
				}
			}
			anyOptions, err := anypb.New(options)
			if err != nil {
				return nil, fmt.Errorf("failed to marshal HTTP HttpProtocolOptions: %w", err)
			}
			c.TypedExtensionProtocolOptions = map[string]*anypb.Any{
				"envoy.extensions.upstreams.http.v3.HttpProtocolOptions": anyOptions,
			}
		}

		clusters = append(clusters, c)

		// Endpoints are inlined in Cluster in this case because of LOGICAL_DNS
		// But we can also provide them separately if we use EDS.
		// Let's stick to LOGICAL_DNS for now as in experimental code.

		if info.Protocol == "tcp" {
			tcpConfig, err := makeTCPProxyConfig(clusterName)
			if err != nil {
				return nil, err
			}
			// For TCP, add a FilterChain to the base listener.
			// The use of FilterChainMatch with ServerNames means that these TCP services
			// are expected to be fronted by TLS, with the client providing the logicalName
			// as the Server Name Indication (SNI). Raw TCP traffic without TLS will not
			// be matched by these filter chains.
			filterChains = append(filterChains, &listenerpb.FilterChain{
				FilterChainMatch: &listenerpb.FilterChainMatch{ServerNames: []string{logicalName}},
				Filters: []*listenerpb.Filter{{
					Name: "envoy.filters.network.tcp_proxy",
					ConfigType: &listenerpb.Filter_TypedConfig{
						TypedConfig: tcpConfig,
					},
				}},
			})
		} else if info.Protocol == "grpc" {
			// For gRPC, we use an ApiListener
			apiConfig, err := makeAPIListenerConfig(clusterName, []string{"*"})
			if err != nil {
				return nil, err
			}
			listeners = append(listeners, &listenerpb.Listener{
				Name:        logicalName,
				ApiListener: &listenerpb.ApiListener{ApiListener: apiConfig},
			})

		}
	}

	// Build RouteConfiguration for HTTP services
	var virtualHosts []*routepb.VirtualHost
	for logicalName, info := range s.services {
		if info.Protocol == "http" {
			clusterName := fmt.Sprintf("cluster.%s.%s", info.ServiceName, info.Hostname)
			virtualHosts = append(virtualHosts, &routepb.VirtualHost{
				Name:    logicalName,
				Domains: []string{logicalName},
				Routes: []*routepb.Route{{
					Match: &routepb.RouteMatch{
						PathSpecifier: &routepb.RouteMatch_Prefix{
							Prefix: "/",
						},
					},
					Action: &routepb.Route_Route{
						Route: &routepb.RouteAction{
							ClusterSpecifier: &routepb.RouteAction_Cluster{
								Cluster: clusterName,
							},
						},
					},
				}},
			})
		}
	}

	var routes []types.Resource
	if len(virtualHosts) > 0 {
		// Create a RouteConfiguration inline
		routeConfig := &routepb.RouteConfiguration{
			Name:         "local_route",
			VirtualHosts: virtualHosts,
		}

		anyRouter, err := anypb.New(&routerpb.Router{})
		if err != nil {
			return nil, fmt.Errorf("failed to marshal Router config: %w", err)
		}

		// Create HttpConnectionManager config
		hcm := &hcmpb.HttpConnectionManager{
			StatPrefix: "ingress_http",
			RouteSpecifier: &hcmpb.HttpConnectionManager_RouteConfig{
				RouteConfig: routeConfig,
			},
			HttpFilters: []*hcmpb.HttpFilter{{
				Name: "envoy.filters.http.router",
				ConfigType: &hcmpb.HttpFilter_TypedConfig{
					TypedConfig: anyRouter,
				},
			}},
		}

		anyHcm, err := anypb.New(hcm)
		if err != nil {
			return nil, fmt.Errorf("failed to marshal HttpConnectionManager: %w", err)
		}

		listeners = append(listeners, &listenerpb.Listener{
			Name: fmt.Sprintf("http_listener_%d", s.httpPort),
			Address: &corepb.Address{
				Address: &corepb.Address_SocketAddress{
					SocketAddress: &corepb.SocketAddress{
						Protocol: corepb.SocketAddress_TCP,
						Address:  "0.0.0.0",
						PortSpecifier: &corepb.SocketAddress_PortValue{
							PortValue: uint32(s.httpPort),
						},
					},
				},
			},
			FilterChains: []*listenerpb.FilterChain{{
				Filters: []*listenerpb.Filter{{
					Name: "envoy.filters.network.http_connection_manager",
					ConfigType: &listenerpb.Filter_TypedConfig{
						TypedConfig: anyHcm,
					},
				}},
			}},
		})
	}

	// Add the base listener if we have TCP services
	if len(filterChains) > 0 {
		tlsInspectorConfig, err := anypb.New(&tlsinspectorpb.TlsInspector{})
		if err != nil {
			return nil, fmt.Errorf("failed to marshal TlsInspector config: %w", err)
		}
		listeners = append(listeners, &listenerpb.Listener{
			Name: fmt.Sprintf("base_listener_%d", s.tcpPort),
			Address: &corepb.Address{
				Address: &corepb.Address_SocketAddress{
					SocketAddress: &corepb.SocketAddress{
						Protocol: corepb.SocketAddress_TCP,
						Address:  "0.0.0.0",
						PortSpecifier: &corepb.SocketAddress_PortValue{
							PortValue: uint32(s.tcpPort),
						},
					},
				},
			},
			ListenerFilters: []*listenerpb.ListenerFilter{{
				Name: "envoy.filters.listener.tls_inspector",
				ConfigType: &listenerpb.ListenerFilter_TypedConfig{
					TypedConfig: tlsInspectorConfig,
				},
			}},
			FilterChains: filterChains,
		})
	}

	snap, err := cache.NewSnapshot(version, map[resource.Type][]types.Resource{
		resource.ClusterType:  clusters,
		resource.ListenerType: listeners,
		resource.RouteType:    routes,
		resource.EndpointType: endpoints,
	})
	if err != nil {
		return nil, fmt.Errorf("failed to create snapshot: %w", err)
	}
	return snap, nil
}

func makeEndpoints(clusterName string, addresses []string) *endpointpb.ClusterLoadAssignment {
	var lbEndpoints []*endpointpb.LbEndpoint
	for _, address := range addresses {
		host, portStr, err := net.SplitHostPort(address)
		if err != nil {
			slog.WarnContext(context.Background(), "Failed to split host port", "address", address, "error", err)
			host = address // Fallback to address as host if split fails
		}
		var port uint32
		if p, err := strconv.Atoi(portStr); err == nil {
			port = uint32(p)
		}
		lbEndpoints = append(lbEndpoints, &endpointpb.LbEndpoint{
			HostIdentifier: &endpointpb.LbEndpoint_Endpoint{
				Endpoint: &endpointpb.Endpoint{
					Address: &corepb.Address{
						Address: &corepb.Address_SocketAddress{
							SocketAddress: &corepb.SocketAddress{
								Protocol: corepb.SocketAddress_TCP,
								Address:  host,
								PortSpecifier: &corepb.SocketAddress_PortValue{
									PortValue: port,
								},
							},
						},
					},
				},
			},
		})
	}

	return &endpointpb.ClusterLoadAssignment{
		ClusterName: clusterName,
		Endpoints: []*endpointpb.LocalityLbEndpoints{{
			Locality: &corepb.Locality{
				Region: "dcon-region",
				Zone:   "dcon-zone",
			},
			LbEndpoints:         lbEndpoints,
			LoadBalancingWeight: &wrapperspb.UInt32Value{Value: 1},
		}},
	}
}

func makeTCPProxyConfig(clusterName string) (*anypb.Any, error) {
	config := &tcppb.TcpProxy{
		StatPrefix: "tcp",
		ClusterSpecifier: &tcppb.TcpProxy_Cluster{
			Cluster: clusterName,
		},
	}
	pbst, err := anypb.New(config)
	if err != nil {
		return nil, fmt.Errorf("failed to marshal TcpProxy config: %w", err)
	}
	return pbst, nil
}

func makeAPIListenerConfig(clusterName string, domains []string) (*anypb.Any, error) {
	routerConfig, err := anypb.New(&routerpb.Router{})
	if err != nil {
		return nil, fmt.Errorf("failed to marshal Router config: %w", err)
	}

	manager := &hcmpb.HttpConnectionManager{
		CodecType:  hcmpb.HttpConnectionManager_AUTO,
		StatPrefix: "ingress_http",
		RouteSpecifier: &hcmpb.HttpConnectionManager_RouteConfig{
			RouteConfig: &routepb.RouteConfiguration{
				Name: "local_route",
				VirtualHosts: []*routepb.VirtualHost{{
					Name:    "local_service",
					Domains: domains,
					Routes: []*routepb.Route{{
						Match: &routepb.RouteMatch{
							PathSpecifier: &routepb.RouteMatch_Prefix{
								Prefix: "/",
							},
						},
						Action: &routepb.Route_Route{
							Route: &routepb.RouteAction{
								ClusterSpecifier: &routepb.RouteAction_Cluster{
									Cluster: clusterName,
								},
							},
						},
					}},
				}},
			},
		},
		HttpFilters: []*hcmpb.HttpFilter{
			{
				Name: "envoy.filters.http.router",
				ConfigType: &hcmpb.HttpFilter_TypedConfig{
					TypedConfig: routerConfig,
				},
			},
		},
	}
	pbst, err := anypb.New(manager)
	if err != nil {
		return nil, fmt.Errorf("failed to marshal HttpConnectionManager config: %w", err)
	}
	return pbst, nil
}

// GetServer returns the underlying xDS server.
func (s *Server) GetServer() server.Server {
	return s.server
}

// RegisterGRPC registers the xDS server with the given gRPC server.
func (s *Server) RegisterGRPC(grpcServer *grpc.Server) {
	discoverygrpcpb.RegisterAggregatedDiscoveryServiceServer(grpcServer, s.server)
	endpointservicepb.RegisterEndpointDiscoveryServiceServer(grpcServer, s.server)
	clusterservicepb.RegisterClusterDiscoveryServiceServer(grpcServer, s.server)
	routeservicepb.RegisterRouteDiscoveryServiceServer(grpcServer, s.server)
	listenerservicepb.RegisterListenerDiscoveryServiceServer(grpcServer, s.server)
	secretservicepb.RegisterSecretDiscoveryServiceServer(grpcServer, s.server)
	runtimeservicepb.RegisterRuntimeDiscoveryServiceServer(grpcServer, s.server)
}
