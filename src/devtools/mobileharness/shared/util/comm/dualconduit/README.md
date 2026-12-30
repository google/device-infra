# DualConduit Project

```
 ____   _   _     _     _         ____   ___   _   _  ____   _   _  ___  _____
|  _ \ | | | |   / \   | |       / ___| / _ \ | \ | ||  _ \ | | | ||_ _||_   _|
| | | || | | |  / _ \  | |      | |    | | | ||  \| || | | || | | | | |   | |
| |_| || |_| | / ___ \ | |___   | |___ | |_| || |\  || |_| || |_| | | |   | |
|____/  \___/ /_/   \_\|_____|   \____| \___/ |_| \_||____/  \___/ |___|  |_|
```

DualConduit is a service that converts restricted unidirectional connections
into full-duplex communication pathways.

## Usage

This guide explains how to use DualConduit to establish communication pathways.

### Prerequisites

-   Docker installed.
-   Bazel installed.

### Starting the Acceptor

The Acceptor listens for incoming connections from the Dialer and manages the
mesh network (xDS server).

1.  Build and load the Acceptor Docker image: `bazel run
    //src/devtools/mobileharness/shared/util/comm/dualconduit/cmd/acceptor:acceptor_load`

2.  Create a Docker network to allow containers to communicate: `docker
    network create dualconduit-net`

3.  Run the Acceptor container: `docker run -d --name acceptor --network
    dualconduit-net -p 7878:7878 -p 18000:18000 dualconduit/acceptor:latest`

    *   Port `7878` is the RSocket server port.
    *   Port `18000` is the xDS gRPC server port.
    *   `--stream_window_mib` (optional, default `32`, range `1` to `65536`;
        falls back to the `DCON_STREAM_WINDOW_MIB` environment variable when
        not set on the command line) sets the per-stream receive window in MiB
        for protocol version 2 conduits.
    *   `--http_max_requests_per_connection` (optional, default `0`; falls back
        to the `DCON_HTTP_MAX_REQUESTS_PER_CONNECTION` environment variable
        when not set on the command line) limits how many requests Envoy sends
        on one upstream connection of an HTTP conduit. See
        [HTTP](#http).
    *   `-p` publishes these ports on all host interfaces. To keep them on the
        local machine, use `-p 127.0.0.1:7878:7878 -p 127.0.0.1:18000:18000`.

    **Warning:** The Acceptor has no built-in authentication. Read
    [Securing the Acceptor](#securing-the-acceptor) before you make these ports
    reachable from outside a trusted network.

### Securing the Acceptor

DualConduit is a connectivity tool. It does not include security hardening on
the Acceptor side: the Acceptor has no built-in authentication or
authorization. Anyone who can reach its ports (`7878` and `18000` by default)
can open conduits through it and read its mesh configuration, so an
unprotected Acceptor carries risks such as:

*   **Server-side request forgery (SSRF)**: An attacker may use the Acceptor to
    reach services on its host or network that they cannot reach directly.
*   **Service impersonation**: An attacker may register a service under a name
    that belongs to someone else and receive some of its traffic.
*   **Information disclosure**: An attacker may read the names and addresses of
    registered services.

Run the Acceptor only where you trust every client that can reach it, such as
inside a private network. If you expose it more widely, such as to the
internet, you are responsible for understanding the risks and hardening the
deployment yourself. For example, put the RSocket port behind an
authenticating reverse proxy so that only trusted Dialers can connect, and
limit the xDS port to trusted clients.

If your proxy authenticates clients with JWTs, the Dialer can send one: run the
Acceptor with `--transport=websocket`, and start the Dialer with
`--use_sa_token --sa_key_file=KEY_FILE` and a `wss://` `--acceptor_target`.
The Dialer then sends a self-signed JWT, minted from the service account key,
in the `Authorization: Bearer` header of the WebSocket handshake. The token's
audience is the host and port of `--acceptor_target`, as written in the URL.
The Acceptor does not verify the token; your proxy must. Use `wss://` outside a
trusted network: with `ws://`, the token and the tunneled traffic are sent
unencrypted. With a TCP `--acceptor_target`, the Dialer does not send the token.

### Starting the Dialer

The Dialer connects to the Acceptor and can establish conduits.

1.  Build and load the Dialer Docker image: `bazel run
    //src/devtools/mobileharness/shared/util/comm/dualconduit/cmd/dialer:dialer_load`

2.  Run the Dialer container on the same network: `docker run -d --name
    dialer --network dualconduit-net -p 50051:50051 dualconduit/dialer:latest
    --acceptor_target=acceptor:7878`

    *   Port `50051` is the port for the Dialer gRPC service.
    *   `--acceptor_target` points to the Acceptor container (`acceptor`) on
        port `7878`.
    *   `--forward_address` (optional) specifies the IP address to listen on for
        forward conduits (e.g., `127.0.0.1` (default) or `0.0.0.0`).
    *   `--stream_window_mib` (optional, default `32`, range `1` to `65536`;
        falls back to the `DCON_STREAM_WINDOW_MIB` environment variable when
        not set on the command line) sets the per-stream receive window in MiB
        for protocol version 2 conduits.

### Establishing a Conduit or a Session

-   **Conduit**: A low-level connection representing an individual transport
    link.
-   **Conduit Session**: A higher-level session that may manage multiple
    conduits simultaneously. It handles automatic reconnection and
    re-establishes conduits if they are closed or experience failures.
    **(Recommended: Conduit sessions are preferred over raw/low-level conduits
    for stability and resilience to network disconnects)**.

Once both Acceptor and Dialer are running, you can establish a conduit or a
session:

#### 1. Via Command Line Flag (`-L`) on Dialer Startup to establish forward conduit sessions

You can specify conduit sessions to be established immediately when starting the
dialer using the `-L` flag.

```bash
docker run -d --name dialer --network dualconduit-net dualconduit/dialer:latest --acceptor_target=acceptor:7878 --forward_address=0.0.0.0 -L entry_port:destination_endpoint
```

*   `entry_port`: The port on the Dialer side to listen for incoming
    connections. Each `-L` flag needs its own `entry_port`: the Dialer does
    not start with two flags for one port.
*   `destination_endpoint`: The target endpoint reachable from the Acceptor side.

> [!TIP] When running in a shared Docker network, specify
> `--forward_address=0.0.0.0` so that other containers in the network can
> communicate with the forwarded `entry_port` on the Dialer.

Example: `-L 8080:localhost:80` This will forward traffic arriving at port
`8080` on the Dialer side to `localhost:80` on the Acceptor side.

> [!NOTE] A connection through a conduit is opened towards the destination only
> when the client sends its first bytes. Protocols in which the client speaks
> first, such as HTTP and gRPC, work as usual. A protocol in which the server
> speaks first (for example one that starts with a server greeting) does not
> work through a conduit: the client waits for data that the destination is
> never asked for.

> [!NOTE] If a client closes its connection while nothing is being sent to it,
> the destination is not told that the client is gone. TCP itself cannot tell
> that case from a client that only finished sending. The destination's
> connection is reset as soon as data for the client arrives and is refused.

> [!NOTE] A connection to the entry port always succeeds, because it is accepted
> before the destination is contacted. If the destination cannot be reached, the
> client's connection is reset after its first bytes. More generally, a client
> or a destination sees a clean end of its connection only when the other one
> finished sending cleanly; every other end, such as a lost tunnel connection,
> shows as a connection reset.

#### 2. Via gRPC

The Dialer exposes a gRPC service (`DualConduitService`) that allows you to
manage conduits and sessions dynamically.

You can use a gRPC client to call `EstablishConduit` or `EstablishSession` on
the Dialer (listening on port `50051` in the example above). We recommend using
`EstablishSession` to set up persistent, auto-reconnecting connections.

Service definition can be found in
`src/devtools/mobileharness/shared/util/comm/dualconduit/proto/dual_conduit_service.proto`.

## Reverse Conduits and Control Plane

Reverse conduits allow the Acceptor side to initiate connections to services
exposed by the Dialer side.

> [!IMPORTANT] Reverse conduits can **only** be established by calling the
> `EstablishConduit` or `EstablishSession` gRPC method on the Dialer. They
> cannot be established via the `-L` command-line flag.

When you successfully establish a reverse conduit via gRPC, the
`EstablishConduitResponse` contains a `ServiceLocator`. This locator provides
the address or routing information needed to connect to the service through the
control plane.

A server has one reverse session, named by the `server_name` and `instance_id`
of its request. A server can ask for its session again each time it starts,
even if an earlier process of it ended without calling `TeardownSession`:

*   With the same request, it gets the session that is there, with the same
    `session_id`. No conduit is touched. The reply lists the conduits that are
    running, without a `ServiceLocator`.
*   With another request, for example another destination, the Dialer tears
    the earlier session down and then establishes the new one. It does the
    same when the earlier session is dead: it has lost a conduit that nothing
    brings back.
*   While another request for the same server is being established, the
    request fails with `ABORTED`.

Servers that must be reached separately need different names or instance IDs.
Forward sessions follow the same rule by their `instance_id` and entry port.

### gRPC

For gRPC servers, the `ServiceLocator` will contain an `xds_address`. You can
use this address with the `xds:///` resolver in your gRPC client.

Example target: `xds:///my-server.dcon` (obtained from `xds_address`)

### HTTP and TCP

For HTTP and TCP traffic, you must start an Envoy proxy that receives routing
configuration from the Acceptor's xDS server.

#### HTTP

For HTTP services, the `ServiceLocator` will contain a `virtual_host`. You must
use this value as the `Host` header when sending requests to the Envoy proxy.

Example:

```bash
# Use the virtual_host value as the Host header
curl -H "Host: VIRTUAL_HOST_VALUE" http://envoy-proxy:port/path
```

By default Envoy keeps idle connections to an HTTP service and reuses them for
later requests. A service that closes an idle connection after a keep-alive
time (for example, 2 seconds for gunicorn's default) can close it just as Envoy
sends the next request on it, and that request fails with a 503. To avoid this,
start the Acceptor with `--http_max_requests_per_connection=1`: Envoy then
opens a connection for each request, at the cost of a new stream in the conduit
for each request. The setting applies to all HTTP conduits of the Acceptor and
does not change gRPC or TCP conduits.

#### TCP

For raw TCP traffic, the `ServiceLocator` will contain an `sni` value. Envoy
routes the traffic based on this SNI. You can use a tool like `socat` to add the
SNI to a TCP connection before sending it to the Envoy proxy.

Example using `socat`:

```bash
socat TCP-LISTEN:local-port,reuseaddr,fork OPENSSL:envoy-proxy:port,verify=0,sni=SNI_VALUE
```

## Compatibility between Dialer and Acceptor

The Dialer and the Acceptor of a conduit should speak the same protocol version
(`ProtocolVersion` in `version/version.go`):

*   Versions `0.1.2` and older speak protocol version `0`.
*   Versions `0.2.0` and `0.2.1` speak protocol version `1`.
*   Versions `0.3.0`, `0.3.1` and `0.3.2` speak protocol version `2`
    (per-stream flow control).

The Dialer sends its protocol version when it sets up a conduit, and the
Acceptor compares it with its own:

*   A Dialer of an older protocol version that the Acceptor still serves
    (versions `0`, `1`, and `2` on a `0.3.0` Acceptor) is served in that
    version, and the Acceptor logs a warning for older versions. Older Dialers
    keep working as they did before the Acceptor was upgraded, and get
    per-stream flow control once upgraded to `0.3.0`.
*   Any other Dialer whose protocol version differs (for example, a `0.3.0`
    Dialer connecting to a `0.2.x` Acceptor) is refused with an error that says
    which side to upgrade. The Dialer logs the error and exits.

When upgrading across a protocol version, always upgrade the Acceptor first and
then its Dialers. An Acceptor of version `0.1.2` or older does not compare
protocol versions and never sends flow-control window updates, so a `0.3.0`
Dialer connected to a `0.1.x` Acceptor stalls every stream after its opening
payload without reporting an error.

## Tearing Down a Conduit or a Session

To tear down an established conduit, you can use the `TeardownConduit` gRPC
method on the Dialer service by providing the `conduit_id` returned in the
`EstablishConduitResponse`.

To tear down a conduit session, you can use the `TeardownSession` gRPC
method on the Dialer service. You need to provide the `session_id` which was
returned in the `EstablishSessionResponse` when the session was created.

Service definition can be found in
`src/devtools/mobileharness/shared/util/comm/dualconduit/proto/dual_conduit_service.proto`.
