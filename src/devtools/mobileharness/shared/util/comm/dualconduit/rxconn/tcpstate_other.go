//go:build !linux

package rxconn

import "net"

// tcpClosed reports whether the kernel TCP state of conn is TCP_CLOSE.
// The state is read only on Linux.
func tcpClosed(net.Conn) bool { return false }
