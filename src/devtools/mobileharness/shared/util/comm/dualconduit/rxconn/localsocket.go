package rxconn

import (
	"errors"
	"io"
	"net"
	"sync/atomic"
	"syscall"
)

// localSocket adapts one local TCP connection for a Conn: it turns reads into
// L_* events, writes batches, carries out local ops, and watches for a reset
// after L_FIN.
type localSocket struct {
	conn net.Conn
	// shut is set before any CloseWrite, Close, or reset of conn.
	shut atomic.Bool
}

func newLocalSocket(conn net.Conn) *localSocket {
	return &localSocket{conn: conn}
}

func (s *localSocket) LocalAddr() net.Addr  { return s.conn.LocalAddr() }
func (s *localSocket) RemoteAddr() net.Addr { return s.conn.RemoteAddr() }

// Read reads from the local socket into b and returns the bytes read together
// with the event: evLData when more reads may follow, evLFin on a clean peer
// FIN, or evLRst on a read error or peer reset. When the socket returns data
// and an error together, Read returns n > 0 with evLFin or evLRst so the
// caller can apply evLData first and then the end event.
func (s *localSocket) Read(b []byte) (int, event) {
	var n int
	var err error
	for n == 0 && err == nil {
		n, err = s.conn.Read(b)
	}
	if err == nil {
		return n, evLData
	}
	if errors.Is(err, io.EOF) && !s.eofWasReset() {
		return n, evLFin
	}
	return n, evLRst
}

// eofWasReset reports whether an io.EOF from s.conn.Read was caused by a peer
// TCP reset.
//
// On Linux, a concurrent Write on a reset TCP socket consumes sk_err
// (ECONNRESET or EPIPE) and clears it to 0, so Read then returns (0, io.EOF).
// Before this side calls CloseWrite or Close, a clean peer FIN leaves the
// socket in TCP_CLOSE_WAIT and a peer RST puts it in TCP_CLOSE. Once this side
// calls CloseWrite or Close, a clean peer FIN also ends in TCP_CLOSE, which
// makes TCP_CLOSE ambiguous.
//
// Apply sets shut before calling CloseWrite or Close. Checking shut before
// tcpClosed skips the kernel query once this side has started closing.
// Checking shut again after tcpClosed rules out the race where a concurrent
// Apply calls CloseWrite or Close during tcpClosed and turns a clean FIN's
// TCP_CLOSE_WAIT into TCP_CLOSE: shut is stored before the syscall, so the
// second check sees it.
func (s *localSocket) eofWasReset() bool {
	if s.shut.Load() {
		return false
	}
	if !tcpClosed(s.conn) {
		return false
	}
	return !s.shut.Load()
}

// Write writes bufs to the local socket. A single buffer uses conn.Write
// directly so it skips net.Buffers.WriteTo.
func (s *localSocket) Write(bufs net.Buffers) error {
	var err error
	if len(bufs) == 1 {
		_, err = s.conn.Write(bufs[0])
	} else {
		_, err = bufs.WriteTo(s.conn)
	}
	return err
}

// Apply carries out op on the local socket. It does nothing for localNone,
// localWrite, or a nil receiver. It returns false only when op is
// localShutWrite and the connection does not support CloseWrite.
func (s *localSocket) Apply(op localOp) bool {
	if s == nil {
		return true
	}
	switch op {
	case localShutWrite:
		s.shut.Store(true)
		if cw, ok := s.conn.(interface{ CloseWrite() error }); ok {
			_ = cw.CloseWrite()
		} else {
			return false
		}
	case localClose:
		s.shut.Store(true)
		_ = s.conn.Close()
	case localReset:
		s.shut.Store(true)
		// Linger 0 makes Close send a reset, so the local peer can tell a
		// failure from a clean end.
		if lc, ok := s.conn.(interface{ SetLinger(sec int) error }); ok {
			_ = lc.SetLinger(0)
		}
		_ = s.conn.Close()
	}
	return true
}

// WatchReset waits for a reset that arrives after the local peer's FIN. A peer
// that closed its connection with nothing unread sends the same FIN as one
// that only finished sending. The difference shows when data is written to it:
// the write succeeds and a reset comes back later. After a FIN a read keeps
// returning EOF, so the error state of the socket is watched instead.
// WatchReset returns true when it observes a socket error, and false when the
// socket is closed or does not expose a raw syscall handle.
func (s *localSocket) WatchReset() bool {
	if s == nil {
		return false
	}
	sc, ok := s.conn.(syscall.Conn)
	if !ok {
		return false
	}
	raw, err := sc.SyscallConn()
	if err != nil {
		return false
	}
	sockErr := 0
	// The function runs each time the socket reports an event. Returning
	// false waits for the next one.
	err = raw.Read(func(fd uintptr) bool {
		v, err := syscall.GetsockoptInt(int(fd), syscall.SOL_SOCKET, syscall.SO_ERROR)
		if err != nil {
			return true
		}
		sockErr = v
		return v != 0
	})
	return err == nil && sockErr != 0
}
