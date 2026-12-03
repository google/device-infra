package rxconn

import (
	"bytes"
	"encoding/binary"
	"errors"

	"github.com/rsocket/rsocket-go/payload"
)

// Markers are payloads with no data whose metadata names a DualConduit event.
// They stand in for the RSocket CANCEL and ERROR frames, which rsocket-go does
// not handle safely on a stream that both sides send on.
var (
	// markerFIN: the sender's local peer finished sending (L_FIN).
	markerFIN = []byte("dcon:fin")
	// markerRST: the sender's local connection was reset or failed (L_RST).
	markerRST = []byte("dcon:rst")
	// markerWND starts the metadata of a WND marker, which protocol 2 adds.
	// A limit follows it: see wndMetadata.
	markerWND = []byte("dcon:wnd")
	// markerPrefix starts the metadata of every marker. A receiver ignores a
	// marker it does not know.
	markerPrefix = []byte("dcon:")
)

// wndMetadataLen is the length of the metadata of a WND marker.
const wndMetadataLen = 16

var errBadWNDLimit = errors.New("a WND marker must have a limit of 8 bytes")

// msgKind names what an inbound payload carries.
type msgKind int

const (
	msgIgnored msgKind = iota // unknown "dcon:" marker, non-WND marker with data, or empty payload
	msgOpening                // non-empty data plus a WND limit
	msgData                   // non-empty data with no "dcon:" marker
	msgWND                    // a WND limit with no data
	msgFIN                    // the FIN marker
	msgRST                    // the RST marker
)

func (k msgKind) String() string {
	switch k {
	case msgIgnored:
		return "ignored"
	case msgOpening:
		return "opening"
	case msgData:
		return "data"
	case msgWND:
		return "WND"
	case msgFIN:
		return "FIN"
	case msgRST:
		return "RST"
	default:
		return "unknown"
	}
}

// ignoreReason says why decode classified an inbound payload as msgIgnored.
type ignoreReason int

const (
	ignoreEmpty         ignoreReason = iota // empty payload with no "dcon:" marker
	ignoreMarkerData                        // non-WND "dcon:" marker carrying data
	ignoreUnknownMarker                     // unknown "dcon:" marker with no data
)

func (r ignoreReason) String() string {
	switch r {
	case ignoreEmpty:
		return "empty"
	case ignoreMarkerData:
		return "marker_with_data"
	case ignoreUnknownMarker:
		return "unknown_marker"
	default:
		return "unknown"
	}
}

// inMsg is one decoded inbound payload.
//
// Its data and marker slices alias the underlying payload and are valid only
// during the call to onNext: rsocket-go frees the payload when the next one
// arrives.
type inMsg struct {
	kind   msgKind
	data   []byte
	limit  uint64
	reason ignoreReason
	marker []byte
}

// wndMetadata returns the metadata of a WND marker with limit: the remote
// side may send data up to this byte of the stream, counted from its start.
func wndMetadata(limit uint64) []byte {
	return binary.BigEndian.AppendUint64(append(make([]byte, 0, wndMetadataLen), markerWND...), limit)
}

// parseWND returns the limit of a WND marker with the metadata meta. It
// reports false unless the metadata begins with markerWND and is exactly as
// long as wndMetadata's.
func parseWND(meta []byte) (limit uint64, ok bool) {
	if len(meta) != wndMetadataLen || !bytes.HasPrefix(meta, markerWND) {
		return 0, false
	}
	return binary.BigEndian.Uint64(meta[len(markerWND):]), true
}

// decode parses one inbound payload according to the wire format rules alone.
// It checks no stream state or protocol version: Conn decides whether an
// opening payload is expected now, whether its data size fits the protocol
// limit, whether WND applies on the conduit's protocol, and whether data fits
// within the receive window.
//
// decode returns an error only for errBadWNDLimit: a WND marker whose limit
// is not 8 bytes.
func decode(p payload.Payload) (inMsg, error) {
	meta, hasMeta := p.Metadata()
	data := p.Data()
	if hasMeta && bytes.HasPrefix(meta, markerPrefix) {
		if bytes.HasPrefix(meta, markerWND) {
			limit, ok := parseWND(meta)
			if !ok {
				return inMsg{}, errBadWNDLimit
			}
			if len(data) == 0 {
				return inMsg{kind: msgWND, limit: limit}, nil
			}
			return inMsg{kind: msgOpening, data: data, limit: limit}, nil
		}
		if len(data) != 0 {
			return inMsg{kind: msgIgnored, reason: ignoreMarkerData, marker: meta, data: data}, nil
		}
		switch {
		case bytes.Equal(meta, markerFIN):
			return inMsg{kind: msgFIN}, nil
		case bytes.Equal(meta, markerRST):
			return inMsg{kind: msgRST}, nil
		default:
			return inMsg{kind: msgIgnored, reason: ignoreUnknownMarker, marker: meta}, nil
		}
	}
	if len(data) == 0 {
		return inMsg{kind: msgIgnored, reason: ignoreEmpty}, nil
	}
	return inMsg{kind: msgData, data: data}, nil
}

// encodeOpening builds the payload that opens a stream of protocol 2: data
// plus the sender's initial receive limit.
func encodeOpening(data []byte, limit uint64) payload.Payload {
	return payload.New(data, wndMetadata(limit))
}

// encodeData builds a data payload.
func encodeData(data []byte) payload.Payload {
	return payload.New(data, nil)
}

// encodeWND builds a WND marker carrying limit.
func encodeWND(limit uint64) payload.Payload {
	return payload.New(nil, wndMetadata(limit))
}

// encodeFIN builds a FIN marker.
func encodeFIN() payload.Payload {
	return payload.New(nil, markerFIN)
}

// encodeRST builds an RST marker.
func encodeRST() payload.Payload {
	return payload.New(nil, markerRST)
}
