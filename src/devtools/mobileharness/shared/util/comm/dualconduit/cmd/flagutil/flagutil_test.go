package flagutil

import (
	"flag"
	"slices"
	"testing"

	dconpb "github.com/google/device-infra/src/devtools/mobileharness/shared/util/comm/dualconduit/proto/dconpb"
)

func TestParseForwardConduitFlag(t *testing.T) {
	tests := []struct {
		name      string
		flagValue string
		wantReq   *dconpb.EstablishConduitRequest
		wantErr   bool
	}{
		{
			name:      "valid flag",
			flagValue: "1234:localhost:5678",
			wantReq: &dconpb.EstablishConduitRequest{
				Type:                dconpb.EstablishConduitRequest_CONDUIT_TYPE_FORWARD,
				EntryPort:           1234,
				DestinationEndpoint: "localhost:5678",
			},
			wantErr: false,
		},
		{
			name:      "valid flag with colon in destination",
			flagValue: "1234:192.168.1.1:8080",
			wantReq: &dconpb.EstablishConduitRequest{
				Type:                dconpb.EstablishConduitRequest_CONDUIT_TYPE_FORWARD,
				EntryPort:           1234,
				DestinationEndpoint: "192.168.1.1:8080",
			},
			wantErr: false,
		},
		{
			name:      "invalid format - missing colon",
			flagValue: "1234",
			wantReq:   nil,
			wantErr:   true,
		},
		{
			name:      "invalid format - too many parts (handled by SplitN(..., 2))",
			flagValue: "1234:host:port:extra",
			wantReq: &dconpb.EstablishConduitRequest{
				Type:                dconpb.EstablishConduitRequest_CONDUIT_TYPE_FORWARD,
				EntryPort:           1234,
				DestinationEndpoint: "host:port:extra",
			},
			wantErr: false,
		},
		{
			name:      "invalid port",
			flagValue: "abc:localhost:5678",
			wantReq:   nil,
			wantErr:   true,
		},
	}

	for _, tt := range tests {
		t.Run(tt.name, func(t *testing.T) {
			gotReq, err := ParseForwardConduitFlag(tt.flagValue)
			if (err != nil) != tt.wantErr {
				t.Errorf("ParseForwardConduitFlag() error = %v, wantErr %v", err, tt.wantErr)
				return
			}
			if tt.wantErr {
				return
			}
			if gotReq.Type != tt.wantReq.Type ||
				gotReq.EntryPort != tt.wantReq.EntryPort ||
				gotReq.DestinationEndpoint != tt.wantReq.DestinationEndpoint {
				t.Errorf("ParseForwardConduitFlag() = %+v, want %+v", gotReq, tt.wantReq)
			}
		})
	}
}

// TestParseForwardConduitFlags covers the -L flags of one dialer. Two flags
// with the same entry port are refused, whatever their destinations: the
// dialer keeps one session for an entry port, so the second flag would
// otherwise replace the first, or be dropped, without an error.
func TestParseForwardConduitFlags(t *testing.T) {
	for _, tc := range []struct {
		name      string
		values    []string
		wantPorts []int32
		wantErr   bool
	}{
		{name: "no_flag"},
		{name: "different_ports", values: []string{"8000:mtt:8000", "8006:mtt:8006"}, wantPorts: []int32{8000, 8006}},
		{name: "same_port_same_destination", values: []string{"8000:mtt:8000", "8006:mtt:8006", "8000:mtt:8000"}, wantErr: true},
		{name: "same_port_other_destination", values: []string{"8000:mtt:8000", "8000:mtt:8006"}, wantErr: true},
		{name: "invalid_value", values: []string{"8000:mtt:8000", "8006"}, wantErr: true},
	} {
		t.Run(tc.name, func(t *testing.T) {
			reqs, err := ParseForwardConduitFlags(tc.values)
			if (err != nil) != tc.wantErr {
				t.Fatalf("ParseForwardConduitFlags(%q) error = %v, want an error: %t", tc.values, err, tc.wantErr)
			}
			var gotPorts []int32
			for _, req := range reqs {
				gotPorts = append(gotPorts, req.EntryPort)
			}
			if !slices.Equal(gotPorts, tc.wantPorts) {
				t.Errorf("ParseForwardConduitFlags(%q) returned the entry ports %v, want %v", tc.values, gotPorts, tc.wantPorts)
			}
		})
	}
}

func TestMultiStringFlag(t *testing.T) {
	var l MultiString
	fs := flag.NewFlagSet("test", flag.ContinueOnError)
	fs.Var(&l, "L", "usage")

	err := fs.Parse([]string{"-L", "1234:localhost:5678", "-L", "4321:localhost:8765"})
	if err != nil {
		t.Fatal(err)
	}

	if len(l) != 2 {
		t.Errorf("expected 2 values, got %d", len(l))
	}
	if l[0] != "1234:localhost:5678" {
		t.Errorf("expected l[0] = %q, got %q", "1234:localhost:5678", l[0])
	}
	if l[1] != "4321:localhost:8765" {
		t.Errorf("expected l[1] = %q, got %q", "4321:localhost:8765", l[1])
	}
}

func TestStreamWindowBytes(t *testing.T) {
	tests := []struct {
		mib     int
		want    int
		wantErr bool
	}{
		{mib: DefaultStreamWindowMiB, want: 32 << 20},
		{mib: 1, want: 1 << 20},
		{mib: 4, want: 4 << 20},
		{mib: maxStreamWindowMiB, want: maxStreamWindowMiB << 20},
		{mib: 0, wantErr: true},
		{mib: -1, wantErr: true},
		{mib: maxStreamWindowMiB + 1, wantErr: true},
	}
	for _, tc := range tests {
		got, err := streamWindowBytes(tc.mib)
		if (err != nil) != tc.wantErr {
			t.Errorf("streamWindowBytes(%d) error = %v, want an error: %t", tc.mib, err, tc.wantErr)
		}
		if got != tc.want {
			t.Errorf("streamWindowBytes(%d) = %d, want %d", tc.mib, got, tc.want)
		}
	}
}

func TestRegisterStreamWindow(t *testing.T) {
	tests := []struct {
		name string
		args []string
		env  string
		want int
	}{
		{
			name: "flag set",
			args: []string{"--stream_window_mib=24"},
			env:  "16",
			want: 24 << 20,
		},
		{
			name: "env var set",
			env:  "16",
			want: 16 << 20,
		},
		{
			name: "neither set",
			want: DefaultStreamWindowMiB << 20,
		},
	}
	for _, tc := range tests {
		t.Run(tc.name, func(t *testing.T) {
			t.Setenv(StreamWindowEnvVar, tc.env)
			fs := flag.NewFlagSet("test", flag.ContinueOnError)
			resolve := RegisterStreamWindow(fs)
			if err := fs.Parse(tc.args); err != nil {
				t.Fatalf("fs.Parse(%v) unexpected error: %v", tc.args, err)
			}
			got, err := resolve()
			if err != nil {
				t.Fatalf("resolve() unexpected error: %v", err)
			}
			if got != tc.want {
				t.Errorf("resolve() = %d, want %d", got, tc.want)
			}
		})
	}
}

func TestResolveStreamWindowBytes(t *testing.T) {
	tests := []struct {
		name    string
		args    []string
		env     string
		want    int
		wantErr bool
	}{
		{
			name: "default when neither flag nor env set",
			want: DefaultStreamWindowMiB << 20,
		},
		{
			name: "whitespace env falls back to default",
			env:  "   ",
			want: DefaultStreamWindowMiB << 20,
		},
		{
			name: "valid env var used when flag unset",
			env:  "16",
			want: 16 << 20,
		},
		{
			name: "valid env var with surrounding spaces",
			env:  " 48 ",
			want: 48 << 20,
		},
		{
			name: "explicit flag overrides env var",
			args: []string{"--stream_window_mib=24"},
			env:  "16",
			want: 24 << 20,
		},
		{
			name: "explicit flag equal to default still overrides env var",
			args: []string{"--stream_window_mib=32"},
			env:  "16",
			want: 32 << 20,
		},
		{
			name: "explicit flag overrides invalid env var",
			args: []string{"--stream_window_mib=24"},
			env:  "not-a-number",
			want: 24 << 20,
		},
		{
			name:    "invalid explicit flag fails even with valid env var",
			args:    []string{"--stream_window_mib=0"},
			env:     "16",
			wantErr: true,
		},
		{
			name:    "non-integer env var fails",
			env:     "32M",
			wantErr: true,
		},
		{
			name:    "env var below range fails",
			env:     "0",
			wantErr: true,
		},
		{
			name:    "negative env var fails",
			env:     "-8",
			wantErr: true,
		},
		{
			name:    "env var above range fails",
			env:     "65537",
			wantErr: true,
		},
	}

	for _, tc := range tests {
		t.Run(tc.name, func(t *testing.T) {
			t.Setenv(StreamWindowEnvVar, tc.env)
			fs := flag.NewFlagSet("test", flag.ContinueOnError)
			mib := fs.Int(StreamWindowFlagName, DefaultStreamWindowMiB, StreamWindowUsage)
			if err := fs.Parse(tc.args); err != nil {
				t.Fatalf("fs.Parse(%v) unexpected error: %v", tc.args, err)
			}
			got, err := resolveStreamWindowBytes(fs, *mib)
			if (err != nil) != tc.wantErr {
				t.Errorf("resolveStreamWindowBytes() error = %v, wantErr %t", err, tc.wantErr)
			}
			if got != tc.want {
				t.Errorf("resolveStreamWindowBytes() = %d, want %d", got, tc.want)
			}
		})
	}
}

func TestRegisterHTTPMaxRequestsPerConnection(t *testing.T) {
	tests := []struct {
		name    string
		args    []string
		env     string
		want    uint32
		wantErr bool
	}{
		{
			name: "flag set",
			args: []string{"--http_max_requests_per_connection=1"},
			env:  "5",
			want: 1,
		},
		{
			name: "flag set to zero wins over env var",
			args: []string{"--http_max_requests_per_connection=0"},
			env:  "1",
			want: 0,
		},
		{
			name: "env var set",
			env:  "1",
			want: 1,
		},
		{
			name: "neither set",
			want: 0,
		},
		{
			name:    "flag too large",
			args:    []string{"--http_max_requests_per_connection=4294967296"},
			wantErr: true,
		},
		{
			name:    "env var not a number",
			env:     "one",
			wantErr: true,
		},
		{
			name:    "env var negative",
			env:     "-1",
			wantErr: true,
		},
		{
			name: "flag at the upper bound",
			args: []string{"--http_max_requests_per_connection=4294967295"},
			want: 4294967295,
		},
		{
			name: "env var at the upper bound",
			env:  "4294967295",
			want: 4294967295,
		},
		{
			name:    "env var too large",
			env:     "4294967296",
			wantErr: true,
		},
		{
			name: "whitespace env var counts as not set",
			env:  "   ",
			want: 0,
		},
		{
			name: "env var with surrounding spaces",
			env:  " 7 ",
			want: 7,
		},
		{
			name: "flag wins over invalid env var",
			args: []string{"--http_max_requests_per_connection=3"},
			env:  "one",
			want: 3,
		},
		{
			name:    "flag too large fails even with valid env var",
			args:    []string{"--http_max_requests_per_connection=4294967296"},
			env:     "1",
			wantErr: true,
		},
	}
	for _, tc := range tests {
		t.Run(tc.name, func(t *testing.T) {
			t.Setenv(HTTPMaxRequestsPerConnectionEnvVar, tc.env)
			fs := flag.NewFlagSet("test", flag.ContinueOnError)
			resolve := RegisterHTTPMaxRequestsPerConnection(fs)
			if err := fs.Parse(tc.args); err != nil {
				t.Fatalf("fs.Parse(%v) unexpected error: %v", tc.args, err)
			}
			got, err := resolve()
			if (err != nil) != tc.wantErr {
				t.Fatalf("resolve() error = %v, want an error: %t", err, tc.wantErr)
			}
			if got != tc.want {
				t.Errorf("resolve() = %d, want %d", got, tc.want)
			}
		})
	}
}
