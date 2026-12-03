package rxconn

import (
	"errors"
	"io"
	"net"
	"runtime"
	"strings"
	"sync/atomic"
	"syscall"
	"testing"
	"time"
)

// eofRecordingTCPConn wraps a *net.TCPConn so a test can verify that the
// underlying Read returned io.EOF (rather than ECONNRESET) while still
// exposing syscall.Conn to tcpClosed.
type eofRecordingTCPConn struct {
	*net.TCPConn
	gotEOF atomic.Bool
}

func (c *eofRecordingTCPConn) Read(p []byte) (int, error) {
	n, err := c.TCPConn.Read(p)
	if errors.Is(err, io.EOF) {
		c.gotEOF.Store(true)
	}
	return n, err
}

func (c *eofRecordingTCPConn) SyscallConn() (syscall.RawConn, error) {
	return c.TCPConn.SyscallConn()
}

func TestLocalSocket_ReadCleanFIN(t *testing.T) {
	t.Parallel()
	a, b := tcpPair(t)
	s := newLocalSocket(a)

	if err := b.CloseWrite(); err != nil {
		t.Fatalf("b.CloseWrite() unexpected error: %v", err)
	}
	var buf [64]byte
	n, ev := s.Read(buf[:])
	if n != 0 || ev != evLFin {
		t.Errorf("Read() = (%d, %v), want (0, %v)", n, ev, evLFin)
	}
}

func TestLocalSocket_ReadDataAndErrorTogether(t *testing.T) {
	t.Parallel()
	t.Run("data_and_eof", func(t *testing.T) {
		t.Parallel()
		a, _ := tcpPair(t)
		s := newLocalSocket(&scriptConn{
			Conn:  a,
			reads: []scriptRead{{data: "abc", err: io.EOF}},
		})
		var buf [64]byte
		n, ev := s.Read(buf[:])
		if n != 3 || string(buf[:n]) != "abc" || ev != evLFin {
			t.Errorf("Read() = (%d, %q, %v), want (3, \"abc\", %v)", n, buf[:n], ev, evLFin)
		}
	})

	t.Run("data_and_error", func(t *testing.T) {
		t.Parallel()
		a, _ := tcpPair(t)
		s := newLocalSocket(&scriptConn{
			Conn:  a,
			reads: []scriptRead{{data: "abc", err: errors.New("boom")}},
		})
		var buf [64]byte
		n, ev := s.Read(buf[:])
		if n != 3 || string(buf[:n]) != "abc" || ev != evLRst {
			t.Errorf("Read() = (%d, %q, %v), want (3, \"abc\", %v)", n, buf[:n], ev, evLRst)
		}
	})
}

func TestLocalSocket_PeerResetConsumedByWriteReadsLRst(t *testing.T) {
	if runtime.GOOS != "linux" {
		t.Skip("sk_err consumption leaving TCP_CLOSE + io.EOF is Linux-specific")
	}
	t.Parallel()
	a, b := tcpPair(t)
	wrapped := &eofRecordingTCPConn{TCPConn: a}
	s := newLocalSocket(wrapped)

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
		if writeErr = s.Write(net.Buffers{[]byte("probe")}); writeErr != nil {
			break
		}
		time.Sleep(time.Millisecond)
	}
	if writeErr == nil {
		t.Fatalf("Write() did not fail after peer RST within %v", waitTime)
	}

	var buf [64]byte
	n, ev := s.Read(buf[:])
	if !wrapped.gotEOF.Load() {
		t.Errorf("expected underlying Read to observe io.EOF after Write consumed sk_err")
	}
	if n != 0 || ev != evLRst {
		t.Errorf("Read() = (%d, %v), want (0, %v)", n, ev, evLRst)
	}
}

func TestLocalSocket_ShutWriteEOFLFinEvenWhenTCPClose(t *testing.T) {
	t.Parallel()
	a, b := tcpPair(t)
	s := newLocalSocket(a)

	// Peer FIN puts a in TCP_CLOSE_WAIT; localShutWrite then sends FIN and,
	// once b ACKs it, moves a into TCP_CLOSE with no error.
	if err := b.CloseWrite(); err != nil {
		t.Fatalf("b.CloseWrite() unexpected error: %v", err)
	}
	s.Apply(localShutWrite)
	if runtime.GOOS == "linux" {
		eventually(t, "socket reaches TCP_CLOSE after both FINs", func() bool { return tcpClosed(a) })
	}

	var buf [64]byte
	n, ev := s.Read(buf[:])
	if n != 0 || ev != evLFin {
		t.Errorf("Read() = (%d, %v), want (0, %v)", n, ev, evLFin)
	}
}

func TestLocalSocket_ApplyAndWrite(t *testing.T) {
	t.Parallel()

	t.Run("write_single_and_multiple_buffers", func(t *testing.T) {
		t.Parallel()
		a, b := tcpPair(t)
		s := newLocalSocket(a)

		if err := s.Write(net.Buffers{[]byte("one")}); err != nil {
			t.Fatalf("Write(single) unexpected error: %v", err)
		}
		if err := s.Write(net.Buffers{[]byte("two"), []byte("three")}); err != nil {
			t.Fatalf("Write(multi) unexpected error: %v", err)
		}
		got, _, err := readLocal(b, len("onetwothree"), false)
		if err != nil || got != "onetwothree" {
			t.Errorf("readLocal() = (%q, %v), want (\"onetwothree\", nil)", got, err)
		}
	})

	t.Run("localShutWrite", func(t *testing.T) {
		t.Parallel()
		a, b := tcpPair(t)
		s := newLocalSocket(a)

		s.Apply(localNone)
		s.Apply(localWrite)
		if s.shut.Load() {
			t.Fatalf("shut = true after localNone/localWrite, want false")
		}

		if !s.Apply(localShutWrite) {
			t.Errorf("Apply(localShutWrite) on TCPConn = false, want true")
		}
		if !s.shut.Load() {
			t.Errorf("shut = false after localShutWrite, want true")
		}
		if _, end, err := readLocal(b, 0, true); err != nil || end != "eof" {
			t.Errorf("peer read after localShutWrite = (%q, %v), want (\"eof\", nil)", end, err)
		}
		// Peer can still send data in the open direction.
		if _, err := b.Write([]byte("still open")); err != nil {
			t.Fatalf("b.Write() unexpected error: %v", err)
		}
		var buf [64]byte
		n, ev := s.Read(buf[:])
		if ev != evLData || string(buf[:n]) != "still open" {
			t.Errorf("Read() = (%q, %v), want (\"still open\", %v)", buf[:n], ev, evLData)
		}
	})

	t.Run("localShutWrite_unsupported", func(t *testing.T) {
		t.Parallel()
		a, b := net.Pipe()
		t.Cleanup(func() {
			_ = a.Close()
			_ = b.Close()
		})
		s := newLocalSocket(a)
		if s.Apply(localShutWrite) {
			t.Errorf("Apply(localShutWrite) on net.Pipe = true, want false")
		}
		if !s.shut.Load() {
			t.Errorf("shut = false after localShutWrite, want true")
		}
	})

	t.Run("localClose", func(t *testing.T) {
		t.Parallel()
		a, b := tcpPair(t)
		s := newLocalSocket(a)

		if err := s.Write(net.Buffers{[]byte("bye")}); err != nil {
			t.Fatalf("Write() unexpected error: %v", err)
		}
		s.Apply(localClose)
		if !s.shut.Load() {
			t.Errorf("shut = false after localClose, want true")
		}
		if data, end, err := readLocal(b, 0, true); err != nil || data != "bye" || end != "eof" {
			t.Errorf("peer read after localClose = (%q, %q, %v), want (\"bye\", \"eof\", nil)", data, end, err)
		}
	})

	t.Run("localReset", func(t *testing.T) {
		t.Parallel()
		a, b := tcpPair(t)
		_ = a.SetWriteBuffer(512 << 10)
		_ = b.SetReadBuffer(8 << 10)
		s := newLocalSocket(a)

		body := strings.Repeat("r", 128<<10)
		if err := s.Write(net.Buffers{[]byte(body)}); err != nil {
			t.Fatalf("Write() unexpected error: %v", err)
		}
		s.Apply(localReset)
		if !s.shut.Load() {
			t.Errorf("shut = false after localReset, want true")
		}
		if _, end, err := readLocal(b, 0, true); err != nil || end != "reset" {
			t.Errorf("peer read after localReset = (%q, %v), want (\"reset\", nil)", end, err)
		}
	})
}

func TestLocalSocket_WatchReset(t *testing.T) {
	t.Parallel()

	t.Run("late_reset", func(t *testing.T) {
		t.Parallel()
		a, b := tcpPair(t)
		s := newLocalSocket(a)

		// Peer closes cleanly with nothing unread: sends FIN, then resets on
		// any subsequent data written to it.
		if err := b.Close(); err != nil {
			t.Fatalf("b.Close() unexpected error: %v", err)
		}
		var buf [64]byte
		if _, ev := s.Read(buf[:]); ev != evLFin {
			t.Fatalf("Read() = %v, want %v", ev, evLFin)
		}

		res := make(chan bool, 1)
		go func() { res <- s.WatchReset() }()

		if err := s.Write(net.Buffers{[]byte("trigger")}); err != nil {
			t.Fatalf("Write() unexpected error: %v", err)
		}
		select {
		case got := <-res:
			if !got {
				t.Errorf("WatchReset() = false, want true")
			}
		case <-time.After(waitTime):
			t.Fatalf("WatchReset() did not report late reset within %v", waitTime)
		}
	})

	t.Run("stopped_on_close", func(t *testing.T) {
		t.Parallel()
		a, b := tcpPair(t)
		s := newLocalSocket(a)

		if err := b.CloseWrite(); err != nil {
			t.Fatalf("b.CloseWrite() unexpected error: %v", err)
		}
		var buf [64]byte
		if _, ev := s.Read(buf[:]); ev != evLFin {
			t.Fatalf("Read() = %v, want %v", ev, evLFin)
		}

		res := make(chan bool, 1)
		go func() { res <- s.WatchReset() }()

		s.Apply(localClose)
		select {
		case got := <-res:
			if got {
				t.Errorf("WatchReset() = true after localClose, want false")
			}
		case <-time.After(waitTime):
			t.Fatalf("WatchReset() did not stop after localClose within %v", waitTime)
		}
	})
}
