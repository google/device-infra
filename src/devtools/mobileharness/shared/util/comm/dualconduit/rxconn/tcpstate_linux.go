//go:build linux

package rxconn

import (
	"net"
	"syscall"

	"golang.org/x/sys/unix"
)

// tcpStateClose is Linux's TCP_CLOSE (include/net/tcp_states.h).
const tcpStateClose = 7

// tcpClosed reports whether the kernel TCP state of conn is TCP_CLOSE. It
// returns false for a conn that is not a TCP socket or whose state cannot be
// read.
func tcpClosed(conn net.Conn) bool {
	sc, ok := conn.(syscall.Conn)
	if !ok {
		return false
	}
	raw, err := sc.SyscallConn()
	if err != nil {
		return false
	}
	var closed bool
	if err := raw.Control(func(fd uintptr) {
		info, err := unix.GetsockoptTCPInfo(int(fd), unix.IPPROTO_TCP, unix.TCP_INFO)
		closed = err == nil && info.State == tcpStateClose
	}); err != nil {
		return false
	}
	return closed
}
