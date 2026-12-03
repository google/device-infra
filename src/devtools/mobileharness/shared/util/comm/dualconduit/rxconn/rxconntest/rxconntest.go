// Package rxconntest provides test helpers for DualConduit's wire format
// outside package rxconn.
//
// It writes the format of a WND marker itself and does not take it from
// package rxconn. A test that plays the remote side then fails when rxconn
// changes the format.
package rxconntest

import (
	"bytes"
	"encoding/binary"

	"github.com/rsocket/rsocket-go/payload"
)

// wndMarker starts the metadata of a WND marker. A limit of 8 bytes,
// big-endian, follows it.
const wndMarker = "dcon:wnd"

// wndMetadataLen is the length of the metadata of a WND marker.
const wndMetadataLen = len(wndMarker) + 8

// WNDMetadata returns the metadata of a WND marker with limit.
func WNDMetadata(limit uint64) []byte {
	return binary.BigEndian.AppendUint64([]byte(wndMarker), limit)
}

// IsWND reports whether p is a WND marker. An opening payload also carries WND
// metadata, so IsWND reports true for it too.
func IsWND(p payload.Payload) bool {
	meta, ok := p.Metadata()
	return ok && len(meta) == wndMetadataLen && bytes.HasPrefix(meta, []byte(wndMarker))
}
