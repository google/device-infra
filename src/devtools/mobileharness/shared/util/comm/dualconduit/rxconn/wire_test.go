package rxconn

import (
	"bytes"
	"errors"
	"math"
	"testing"

	"github.com/rsocket/rsocket-go/payload"
)

// TestWNDMetadata covers the format of the WND marker: the 8 bytes
// "dcon:wnd", then the limit as 8 bytes, unsigned and big-endian.
func TestWNDMetadata(t *testing.T) {
	got := wndMetadata(0x0102030405060708)
	want := "dcon:wnd\x01\x02\x03\x04\x05\x06\x07\x08"
	if string(got) != want {
		t.Errorf("wndMetadata() = %q, want %q", got, want)
	}
	if limit, ok := parseWND(got); !ok || limit != 0x0102030405060708 {
		t.Errorf("parseWND() = (%#x, %t), want (0x0102030405060708, true)", limit, ok)
	}
	for _, bad := range []string{"", "dcon:wnd", "dcon:wnd1234567", "dcon:wnd123456789", "dcon:xxx12345678"} {
		if _, ok := parseWND([]byte(bad)); ok {
			t.Errorf("parseWND(%q) ok = true, want false", bad)
		}
	}
}

func TestDecode(t *testing.T) {
	maxData := bytes.Repeat([]byte("a"), readBufferSize)
	oversized := bytes.Repeat([]byte("a"), readBufferSize+1)

	tests := []struct {
		name    string
		payload payload.Payload
		want    inMsg
		wantErr error
	}{
		{
			name:    "opening_one_byte",
			payload: payload.New([]byte("x"), wndMetadata(42)),
			want:    inMsg{kind: msgOpening, data: []byte("x"), limit: 42},
		},
		{
			name:    "opening_max_size",
			payload: payload.New(maxData, wndMetadata(1<<20)),
			want:    inMsg{kind: msgOpening, data: maxData, limit: 1 << 20},
		},
		{
			name:    "opening_over_read_buffer_size",
			payload: payload.New(oversized, wndMetadata(1<<20)),
			want:    inMsg{kind: msgOpening, data: oversized, limit: 1 << 20},
		},
		{
			name:    "data_without_metadata",
			payload: payload.New([]byte("hello"), nil),
			want:    inMsg{kind: msgData, data: []byte("hello")},
		},
		{
			name:    "data_with_non_marker_metadata",
			payload: payload.New([]byte("hello"), []byte("other")),
			want:    inMsg{kind: msgData, data: []byte("hello")},
		},
		{
			name:    "wnd_zero",
			payload: payload.New(nil, wndMetadata(0)),
			want:    inMsg{kind: msgWND, limit: 0},
		},
		{
			name:    "wnd_max",
			payload: payload.New(nil, wndMetadata(math.MaxUint64)),
			want:    inMsg{kind: msgWND, limit: math.MaxUint64},
		},
		{
			name:    "fin",
			payload: payload.New(nil, []byte("dcon:fin")),
			want:    inMsg{kind: msgFIN},
		},
		{
			name:    "fin_empty_slice",
			payload: payload.New([]byte{}, []byte("dcon:fin")),
			want:    inMsg{kind: msgFIN},
		},
		{
			name:    "rst",
			payload: payload.New(nil, []byte("dcon:rst")),
			want:    inMsg{kind: msgRST},
		},
		{
			name:    "ignored_unknown_marker",
			payload: payload.New(nil, []byte("dcon:future")),
			want:    inMsg{kind: msgIgnored, reason: ignoreUnknownMarker, marker: []byte("dcon:future")},
		},
		{
			name:    "ignored_unknown_marker_with_data",
			payload: payload.New([]byte("x"), []byte("dcon:future")),
			want:    inMsg{kind: msgIgnored, reason: ignoreMarkerData, marker: []byte("dcon:future"), data: []byte("x")},
		},
		{
			name:    "ignored_fin_with_data",
			payload: payload.New([]byte("x"), []byte("dcon:fin")),
			want:    inMsg{kind: msgIgnored, reason: ignoreMarkerData, marker: []byte("dcon:fin"), data: []byte("x")},
		},
		{
			name:    "ignored_rst_with_data",
			payload: payload.New([]byte("x"), []byte("dcon:rst")),
			want:    inMsg{kind: msgIgnored, reason: ignoreMarkerData, marker: []byte("dcon:rst"), data: []byte("x")},
		},
		{
			name:    "ignored_empty_no_metadata",
			payload: payload.New(nil, nil),
			want:    inMsg{kind: msgIgnored, reason: ignoreEmpty},
		},
		{
			name:    "ignored_empty_non_marker_metadata",
			payload: payload.New(nil, []byte("other")),
			want:    inMsg{kind: msgIgnored, reason: ignoreEmpty},
		},
		{
			name:    "error_wnd_no_limit",
			payload: payload.New(nil, []byte("dcon:wnd")),
			wantErr: errBadWNDLimit,
		},
		{
			name:    "error_wnd_short_limit",
			payload: payload.New(nil, []byte("dcon:wnd1234567")),
			wantErr: errBadWNDLimit,
		},
		{
			name:    "error_wnd_long_limit",
			payload: payload.New(nil, []byte("dcon:wnd123456789")),
			wantErr: errBadWNDLimit,
		},
		{
			name:    "error_wnd_bad_limit_with_data",
			payload: payload.New([]byte("x"), []byte("dcon:wnd123")),
			wantErr: errBadWNDLimit,
		},
	}

	for _, tc := range tests {
		t.Run(tc.name, func(t *testing.T) {
			got, err := decode(tc.payload)
			if !errors.Is(err, tc.wantErr) {
				t.Fatalf("decode() error = %v, want %v", err, tc.wantErr)
			}
			if err != nil {
				return
			}
			if got.kind != tc.want.kind || got.limit != tc.want.limit || got.reason != tc.want.reason ||
				!bytes.Equal(got.data, tc.want.data) || !bytes.Equal(got.marker, tc.want.marker) {
				t.Errorf("decode() = {kind:%v, data:%q, limit:%d, reason:%v, marker:%q}, want {kind:%v, data:%q, limit:%d, reason:%v, marker:%q}",
					got.kind, got.data, got.limit, got.reason, got.marker,
					tc.want.kind, tc.want.data, tc.want.limit, tc.want.reason, tc.want.marker)
			}
		})
	}
}

func TestEncodeRoundTrip(t *testing.T) {
	tests := []struct {
		name    string
		payload payload.Payload
		want    inMsg
	}{
		{
			name:    "opening",
			payload: encodeOpening([]byte("hello"), 0x0102030405060708),
			want:    inMsg{kind: msgOpening, data: []byte("hello"), limit: 0x0102030405060708},
		},
		{
			name:    "data",
			payload: encodeData([]byte("body")),
			want:    inMsg{kind: msgData, data: []byte("body")},
		},
		{
			name:    "wnd",
			payload: encodeWND(123456),
			want:    inMsg{kind: msgWND, limit: 123456},
		},
		{
			name:    "fin",
			payload: encodeFIN(),
			want:    inMsg{kind: msgFIN},
		},
		{
			name:    "rst",
			payload: encodeRST(),
			want:    inMsg{kind: msgRST},
		},
	}

	for _, tc := range tests {
		t.Run(tc.name, func(t *testing.T) {
			got, err := decode(tc.payload)
			if err != nil {
				t.Fatalf("decode() unexpected error: %v", err)
			}
			if got.kind != tc.want.kind || got.limit != tc.want.limit || !bytes.Equal(got.data, tc.want.data) {
				t.Errorf("decode() = {kind:%v, data:%q, limit:%d}, want {kind:%v, data:%q, limit:%d}",
					got.kind, got.data, got.limit, tc.want.kind, tc.want.data, tc.want.limit)
			}
		})
	}
}
