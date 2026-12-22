//go:build !linux

package storage

// IsXFS reports whether path resides on an XFS filesystem.
// Filesystem type detection is only supported on Linux.
func IsXFS(string) bool { return false }
