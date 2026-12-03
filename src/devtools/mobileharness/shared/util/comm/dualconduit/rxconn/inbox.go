package rxconn

import (
	"net"
	"sync"
)

// chunkPool reuses the buffers of readBufferSize into which inbound payloads
// are copied out of rsocket-go. That saves an allocation of 32 KiB, and
// setting it to zero, for each buffer.
var chunkPool = sync.Pool{
	New: func() any { return new([readBufferSize]byte) },
}

type inboxChunk struct {
	buf *[readBufferSize]byte
	n   int
}

// inboxBatch holds the chunks taken by one call to inbox.Take. The consumer
// reuses one batch across writes and calls Release after each write.
type inboxBatch struct {
	bufs  net.Buffers
	pools []*[readBufferSize]byte
	n     int
}

// Buffers returns the data slices of the batch.
func (b *inboxBatch) Buffers() net.Buffers { return b.bufs }

// Len returns the number of bytes in the batch.
func (b *inboxBatch) Len() int { return b.n }

// Release returns the batch's buffers to chunkPool and resets the batch for
// reuse.
func (b *inboxBatch) Release() {
	for _, p := range b.pools {
		chunkPool.Put(p)
	}
	clear(b.bufs)
	clear(b.pools)
	b.bufs = b.bufs[:0]
	b.pools = b.pools[:0]
	b.n = 0
}

// inbox is a byte queue that holds inbound data in order. Its producer puts
// data in and never waits. Its consumer takes batches out.
//
// The inbox has no limit of its own. On protocol 2 the receive window keeps
// it within one window: the remote side sends no more than that.
//
// The memory of the inbox follows the bytes that it holds, and not the number
// of payloads: Put fills each buffer before it takes the next one, so at most
// one buffer is not full.
type inbox struct {
	// wake gets a token on Put, End and Close. Only the consumer waits on it.
	wake chan struct{}

	mu     sync.Mutex
	chunks []inboxChunk
	state  queueState
}

func newInbox() *inbox { return &inbox{wake: make(chan struct{}, 1)} }

// Put copies data into the inbox and returns the state of the inbox.
//
// The copy first goes into the room that is left in the newest buffer, and
// the rest into new buffers from chunkPool. A remote side that sends many
// small payloads would otherwise make the inbox hold a buffer of 32 KiB for
// each of them: a window counts bytes, so it would not limit that.
func (i *inbox) Put(data []byte) queueState {
	i.mu.Lock()
	if i.state != queueOpen {
		state := i.state
		i.mu.Unlock()
		return state
	}
	if n := len(i.chunks); n > 0 {
		last := &i.chunks[n-1]
		k := copy(last.buf[last.n:], data)
		last.n += k
		data = data[k:]
	}
	for len(data) > 0 {
		p := chunkPool.Get().(*[readBufferSize]byte)
		k := copy(p[:], data)
		i.chunks = append(i.chunks, inboxChunk{buf: p, n: k})
		data = data[k:]
	}
	i.mu.Unlock()
	signal(i.wake)
	return queueOpen
}

// End sets the end mark behind the data that the inbox holds. It does nothing
// if the mark is already set or the inbox is closed.
func (i *inbox) End() {
	i.mu.Lock()
	if i.state == queueOpen {
		i.state = queueEnded
	}
	i.mu.Unlock()
	signal(i.wake)
}

// Close drops what the inbox holds and makes it accept nothing more.
func (i *inbox) Close() {
	i.mu.Lock()
	dropped := i.chunks
	i.chunks = nil
	i.state = queueClosed
	i.mu.Unlock()
	for _, c := range dropped {
		chunkPool.Put(c.buf)
	}
	signal(i.wake)
}

// Take moves whole chunks out of the inbox into b, up to max bytes in total,
// and returns the state of the inbox. max must be at least readBufferSize.
// When b.Len() is 0, the returned state says why: queueOpen means nothing has
// arrived yet, queueEnded that the end mark is reached, queueClosed that the
// inbox is closed. The consumer must call b.Release() once it is done with b.
func (i *inbox) Take(b *inboxBatch, max int) queueState {
	i.mu.Lock()
	defer i.mu.Unlock()
	if len(i.chunks) == 0 {
		return i.state
	}
	k := 0
	for k < len(i.chunks) && b.n+i.chunks[k].n <= max {
		c := i.chunks[k]
		b.bufs = append(b.bufs, c.buf[:c.n])
		b.pools = append(b.pools, c.buf)
		b.n += c.n
		i.chunks[k] = inboxChunk{}
		k++
	}
	i.chunks = i.chunks[k:]
	if len(i.chunks) == 0 {
		// An idle stream keeps no buffer.
		i.chunks = nil
	}
	return i.state
}

// Wake returns a channel that gets a token on Put, End and Close.
func (i *inbox) Wake() <-chan struct{} { return i.wake }
