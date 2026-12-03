//go:build linux

package rxconn

import (
	"context"
	"errors"
	"io"
	"net"
	"sync"
	"sync/atomic"
	"syscall"
	"testing"
	"time"

	"github.com/rsocket/rsocket-go/rx"
)

// pauseOnWriteErrConn wraps a *net.TCPConn so that Read waits until Write has
// failed (having consumed the kernel's sk_err), and Write then pauses before
// returning the error to rxconn.Conn.write. This deterministically forces
// rxconn.Conn.readOnce to observe (0, io.EOF) first.
type pauseOnWriteErrConn struct {
	net.Conn
	tcp          *net.TCPConn
	allowRead    chan struct{}
	readGotEOF   atomic.Bool
	writeErrOnce sync.Once
	writeErrSeen chan struct{}
	releaseWrite chan struct{}
}

func (c *pauseOnWriteErrConn) SyscallConn() (syscall.RawConn, error) {
	return c.tcp.SyscallConn()
}

func (c *pauseOnWriteErrConn) CloseWrite() error {
	return c.tcp.CloseWrite()
}

func (c *pauseOnWriteErrConn) SetLinger(sec int) error {
	return c.tcp.SetLinger(sec)
}

func (c *pauseOnWriteErrConn) Read(p []byte) (int, error) {
	<-c.allowRead
	n, err := c.tcp.Read(p)
	if errors.Is(err, io.EOF) {
		c.readGotEOF.Store(true)
	}
	return n, err
}

func (c *pauseOnWriteErrConn) Write(p []byte) (int, error) {
	n, err := c.tcp.Write(p)
	if err != nil {
		c.writeErrOnce.Do(func() { close(c.writeErrSeen) })
		<-c.releaseWrite
	}
	return n, err
}

func TestTCPClosed(t *testing.T) {
	t.Parallel()

	t.Run("clean_fin", func(t *testing.T) {
		t.Parallel()
		a, b := tcpPair(t)
		if err := b.CloseWrite(); err != nil {
			t.Fatalf("b.CloseWrite() unexpected error: %v", err)
		}
		var buf [1]byte
		if _, err := a.Read(buf[:]); !errors.Is(err, io.EOF) {
			t.Fatalf("a.Read() = %v, want io.EOF", err)
		}
		if tcpClosed(a) {
			t.Errorf("tcpClosed(a) = true after clean peer FIN, want false")
		}
	})

	t.Run("peer_reset_after_write_consumes_sk_err", func(t *testing.T) {
		t.Parallel()
		a, b := tcpPair(t)
		if err := b.SetLinger(0); err != nil {
			t.Fatalf("b.SetLinger(0) unexpected error: %v", err)
		}
		if err := b.Close(); err != nil {
			t.Fatalf("b.Close() unexpected error: %v", err)
		}
		// Write until Linux reports the peer reset, consuming sk_err.
		deadline := time.Now().Add(waitTime)
		var writeErr error
		for time.Now().Before(deadline) {
			if _, writeErr = a.Write([]byte("probe")); writeErr != nil {
				break
			}
			time.Sleep(time.Millisecond)
		}
		if writeErr == nil {
			t.Fatalf("a.Write() did not fail after peer RST within %v", waitTime)
		}
		// With sk_err consumed by Write, Read on Linux returns io.EOF.
		var buf [1]byte
		_, _ = a.Read(buf[:])
		if !tcpClosed(a) {
			t.Errorf("tcpClosed(a) = false after peer RST, want true")
		}
	})

	t.Run("non_tcp_pipe", func(t *testing.T) {
		t.Parallel()
		a, b := net.Pipe()
		t.Cleanup(func() {
			_ = a.Close()
			_ = b.Close()
		})
		if tcpClosed(a) {
			t.Errorf("tcpClosed(pipe) = true, want false")
		}
	})
}

// TestFlow_PeerResetAfterWriteConsumesErrorSendsRST verifies that when a local
// peer sends TCP RST and Conn.write consumes sk_err before Conn.readOnce reads
// (0, io.EOF), rxconn still emits RST (never FIN).
func TestFlow_PeerResetAfterWriteConsumesErrorSendsRST(t *testing.T) {
	t.Parallel()
	ctx, cancel := context.WithCancel(t.Context())
	defer cancel()

	localPeer, rxSide := tcpPair(t)
	wrapped := &pauseOnWriteErrConn{
		Conn:         rxSide,
		tcp:          rxSide,
		allowRead:    make(chan struct{}),
		writeErrSeen: make(chan struct{}),
		releaseWrite: make(chan struct{}),
	}
	var allowReadOnce, releaseOnce sync.Once
	allowRead := func() { allowReadOnce.Do(func() { close(wrapped.allowRead) }) }
	releaseWrite := func() { releaseOnce.Do(func() { close(wrapped.releaseWrite) }) }
	defer allowRead()
	defer releaseWrite()

	p := newFakePeer(t)
	conn, out := Accept(ctx, wrapped, p.incoming(), WithProtocol(2), WithWindow(win))
	p.subscribe(out, rx.RequestMax)

	// Establish the stream and confirm data reaches localPeer.
	p.sendOpening("hi", win)
	got := make([]byte, 2)
	if _, err := io.ReadFull(localPeer, got); err != nil {
		t.Fatalf("ReadFull(localPeer) unexpected error: %v", err)
	}
	if string(got) != "hi" {
		t.Fatalf("localPeer read %q, want %q", got, "hi")
	}
	p.mustReceive(wndOf(len("hi") + win))

	// Local peer aborts with TCP RST.
	if err := localPeer.SetLinger(0); err != nil {
		t.Fatalf("localPeer.SetLinger(0) unexpected error: %v", err)
	}
	if err := localPeer.Close(); err != nil {
		t.Fatalf("localPeer.Close() unexpected error: %v", err)
	}

	// Drive writes until Conn.write hits the reset socket and pauses before
	// reporting evLRst, forcing readOnce to observe io.EOF first.
	deadline := time.Now().Add(waitTime)
	for {
		select {
		case <-wrapped.writeErrSeen:
			goto writePaused
		default:
		}
		if time.Now().After(deadline) {
			t.Fatalf("wrapped.Write did not observe peer reset within %v", waitTime)
		}
		p.send("probe")
		time.Sleep(2 * time.Millisecond)
	}

writePaused:
	// Now let readOnce call tcp.Read: with sk_err already consumed by Write,
	// Linux returns (0, io.EOF), and readOnce must detect TCP_CLOSE and emit
	// RST (never FIN) even while Conn.write is still paused inside Write.
	allowRead()
	p.mustReceive("RST", "complete")
	if !wrapped.readGotEOF.Load() {
		t.Errorf("expected tcp.Read to observe io.EOF after Write consumed sk_err")
	}
	p.in.Complete()
	// Let Conn.write return; Wait must finish cleanly.
	releaseWrite()
	if !waitReturns(conn, waitTime) {
		t.Fatalf("Wait() did not return within %v", waitTime)
	}
}
