//go:build linux

package storage

import "syscall"

// xfsSuperMagic is Linux's XFS_SUPER_MAGIC (include/uapi/linux/magic.h).
const xfsSuperMagic = 0x58465342

// IsXFS reports whether path resides on an XFS filesystem.
// Returns false if path cannot be queried or is on another filesystem.
func IsXFS(path string) bool {
	var stat syscall.Statfs_t
	if err := syscall.Statfs(path, &stat); err != nil {
		return false
	}
	return stat.Type == xfsSuperMagic
}
