package rxconn

import (
	"bytes"
	"testing"
)

// The tests in this file check the inbox alone: no Conn, no socket, no
// goroutine.

func takeAll(i *inbox, max int) (string, queueState) {
	var got bytes.Buffer
	var batch inboxBatch
	for {
		state := i.Take(&batch, max)
		if batch.Len() == 0 {
			return got.String(), state
		}
		for _, b := range batch.Buffers() {
			got.Write(b)
		}
		batch.Release()
	}
}

func TestInbox_TakesInOrder(t *testing.T) {
	chunkA := string(bytes.Repeat([]byte("a"), readBufferSize))
	chunkB := string(bytes.Repeat([]byte("b"), readBufferSize))
	chunkC := string(bytes.Repeat([]byte("c"), readBufferSize))
	tests := []struct {
		name string
		puts []string
		max  int
		// want is what each Take returns, in order.
		want []string
	}{
		{name: "one_chunk", puts: []string{"abc"}, max: readBufferSize, want: []string{"abc"}},
		{name: "several_small_puts_in_one_take", puts: []string{"ab", "cd", "ef"}, max: readBufferSize, want: []string{"abcdef"}},
		{name: "only_whole_chunks_that_fit", puts: []string{chunkA, chunkB, chunkC}, max: 2*readBufferSize + 100, want: []string{chunkA + chunkB, chunkC}},
		{name: "exact_fit", puts: []string{chunkA, chunkB}, max: readBufferSize, want: []string{chunkA, chunkB}},
	}
	for _, tc := range tests {
		t.Run(tc.name, func(t *testing.T) {
			i := newInbox()
			for _, p := range tc.puts {
				if got := i.Put([]byte(p)); got != queueOpen {
					t.Fatalf("Put(len=%d) = %v, want %v", len(p), got, queueOpen)
				}
			}
			var batch inboxBatch
			for k, want := range tc.want {
				state := i.Take(&batch, tc.max)
				got := string(bytes.Join(batch.Buffers(), nil))
				n := batch.Len()
				batch.Release()
				if got != want || n != len(want) || state != queueOpen {
					t.Errorf("Take(%d) #%d = (len=%d, %d, %v), want (len=%d, %d, %v)", tc.max, k, len(got), n, state, len(want), len(want), queueOpen)
				}
			}
			if state := i.Take(&batch, tc.max); batch.Len() != 0 || state != queueOpen {
				t.Errorf("Take() on an empty inbox = (len=%d, %v), want (0, %v)", batch.Len(), state, queueOpen)
			}
		})
	}
}

// TestInbox_EndMarkStaysBehindTheData checks that the end of the inbound data
// is reached only when the data in front of it has been taken.
func TestInbox_EndMarkStaysBehindTheData(t *testing.T) {
	i := newInbox()
	i.Put([]byte("data"))
	i.End()
	i.End()

	if got := i.Put([]byte("late")); got != queueEnded {
		t.Errorf("Put() behind the end mark = %v, want %v", got, queueEnded)
	}
	var batch inboxBatch
	i.Take(&batch, readBufferSize)
	got := string(bytes.Join(batch.Buffers(), nil))
	n := batch.Len()
	batch.Release()
	if got != "data" || n != 4 {
		t.Errorf("Take() = (%q, %d), want (\"data\", 4)", got, n)
	}
	if state := i.Take(&batch, readBufferSize); batch.Len() != 0 || state != queueEnded {
		t.Errorf("Take() after the data = (len=%d, %v), want (0, %v)", batch.Len(), state, queueEnded)
	}
}

// TestInbox_CloseDropsTheData checks what a reset does to the inbox.
func TestInbox_CloseDropsTheData(t *testing.T) {
	tests := []struct {
		name string
		prep func(i *inbox)
	}{
		{name: "with_data", prep: func(i *inbox) { i.Put([]byte("data")) }},
		{name: "with_data_and_end_mark", prep: func(i *inbox) { i.Put([]byte("data")); i.End() }},
		{name: "empty", prep: func(i *inbox) {}},
	}
	for _, tc := range tests {
		t.Run(tc.name, func(t *testing.T) {
			i := newInbox()
			tc.prep(i)
			i.Close()

			if got, state := takeAll(i, readBufferSize); got != "" || state != queueClosed {
				t.Errorf("Take() after Close() = (%q, %v), want (\"\", %v)", got, state, queueClosed)
			}
			if got := i.Put([]byte("more")); got != queueClosed {
				t.Errorf("Put() after Close() = %v, want %v", got, queueClosed)
			}
			// The end mark does not bring a closed inbox back.
			i.End()
			var batch inboxBatch
			if state := i.Take(&batch, readBufferSize); state != queueClosed {
				t.Errorf("Take() after Close() and End() state = %v, want %v", state, queueClosed)
			}
		})
	}
}

// TestInbox_Wakes checks that the consumer is woken by data, by the end mark
// and by a close.
func TestInbox_Wakes(t *testing.T) {
	tests := []struct {
		name string
		do   func(i *inbox)
	}{
		{name: "put", do: func(i *inbox) { i.Put([]byte("x")) }},
		{name: "end", do: func(i *inbox) { i.End() }},
		{name: "close", do: func(i *inbox) { i.Close() }},
	}
	for _, tc := range tests {
		t.Run(tc.name, func(t *testing.T) {
			i := newInbox()
			select {
			case <-i.Wake():
				t.Fatalf("Wake() has a token on a new inbox")
			default:
			}
			tc.do(i)
			select {
			case <-i.Wake():
			default:
				t.Errorf("Wake() has no token")
			}
		})
	}
}

// TestInbox_KeepsNoBufferWhenEmpty checks that an idle stream holds no
// memory in its inbox.
func TestInbox_KeepsNoBufferWhenEmpty(t *testing.T) {
	i := newInbox()
	for range 100 {
		i.Put(make([]byte, 1024))
	}
	takeAll(i, 4*readBufferSize)
	i.mu.Lock()
	defer i.mu.Unlock()
	if i.chunks != nil {
		t.Errorf("inbox keeps a slice of capacity %d when empty, want nil", cap(i.chunks))
	}
}

func TestInbox_PutCopiesAndBatches(t *testing.T) {
	i := newInbox()
	src := []byte("hello world")
	if got := i.Put(src); got != queueOpen {
		t.Fatalf("Put() = %v, want %v", got, queueOpen)
	}
	// Mutating src after Put must not affect the queued copy.
	src[0] = 'X'

	var batch inboxBatch
	state := i.Take(&batch, readBufferSize)
	if got := string(bytes.Join(batch.Buffers(), nil)); got != "hello world" || batch.Len() != 11 || state != queueOpen {
		t.Errorf("Take() = (%q, %d, %v), want (\"hello world\", 11, %v)", got, batch.Len(), state, queueOpen)
	}
	if len(batch.pools) != 1 || batch.pools[0] == nil {
		t.Errorf("Take() returned %d pooled buffers, want 1", len(batch.pools))
	}
	batch.Release()
	if batch.Len() != 0 || len(batch.Buffers()) != 0 || len(batch.pools) != 0 {
		t.Errorf("Release() left len=%d bufs=%d pools=%d, want all 0", batch.Len(), len(batch.Buffers()), len(batch.pools))
	}

	// A payload of more than readBufferSize goes into two buffers.
	big := bytes.Repeat([]byte("z"), readBufferSize+10)
	if got := i.Put(big); got != queueOpen {
		t.Fatalf("Put(big) = %v, want %v", got, queueOpen)
	}
	i.Take(&batch, 2*readBufferSize)
	if batch.Len() != len(big) || !bytes.Equal(bytes.Join(batch.Buffers(), nil), big) || len(batch.pools) != 2 {
		t.Errorf("Take(big) = (n=%d, pools=%d), want (%d, 2)", batch.Len(), len(batch.pools), len(big))
	}
	batch.Release()

	// Close drops pooled chunks cleanly.
	i.Put([]byte("drop"))
	i.Close()
	if got := i.Put([]byte("late")); got != queueClosed {
		t.Errorf("Put() after Close() = %v, want %v", got, queueClosed)
	}
}

// chunksOf returns how many chunks the inbox holds.
func chunksOf(i *inbox) int {
	i.mu.Lock()
	defer i.mu.Unlock()
	return len(i.chunks)
}

// TestInbox_SmallPayloadsShareBuffers checks that the memory of the inbox
// follows its bytes and not the number of payloads: many small payloads fill
// one buffer after the other. With a buffer for each payload, a stream whose
// local peer does not read would hold up to 32 KiB for each byte of its
// window.
func TestInbox_SmallPayloadsShareBuffers(t *testing.T) {
	tests := []struct {
		name string
		// size is the size of each payload, and count how many are put.
		size, count int
	}{
		{name: "one_byte", size: 1, count: 100000},
		{name: "a_line_of_text", size: 100, count: 5000},
		{name: "one_tcp_segment", size: 1448, count: 300},
		{name: "more_than_half_a_buffer", size: readBufferSize/2 + 1, count: 20},
		{name: "a_full_buffer", size: readBufferSize, count: 8},
	}
	for _, tc := range tests {
		t.Run(tc.name, func(t *testing.T) {
			i := newInbox()
			var want bytes.Buffer
			for k := range tc.count {
				p := bytes.Repeat([]byte{byte('a' + k%26)}, tc.size)
				want.Write(p)
				if got := i.Put(p); got != queueOpen {
					t.Fatalf("Put() #%d = %v, want %v", k, got, queueOpen)
				}
			}
			total := tc.size * tc.count
			// Every buffer but the last one is full.
			if got, wantChunks := chunksOf(i), (total+readBufferSize-1)/readBufferSize; got != wantChunks {
				t.Errorf("the inbox holds %d bytes in %d buffers, want %d buffers", total, got, wantChunks)
			}
			got, state := takeAll(i, 4*readBufferSize)
			if got != want.String() || state != queueOpen {
				t.Errorf("Take() returned %d bytes (state %v), want the %d bytes that were put, in order", len(got), state, total)
			}
		})
	}
}

// TestInbox_DataThatWasTakenIsNotTouched checks that Put fills only a buffer
// that the inbox still holds: what the consumer has taken, and may be
// writing, does not change.
func TestInbox_DataThatWasTakenIsNotTouched(t *testing.T) {
	i := newInbox()
	i.Put([]byte("abc"))
	var batch inboxBatch
	i.Take(&batch, readBufferSize)
	if batch.Len() != 3 || len(batch.Buffers()) != 1 {
		t.Fatalf("Take() = (%d buffers, %d bytes), want (1, 3)", len(batch.Buffers()), batch.Len())
	}

	i.Put([]byte("def"))

	if got := string(batch.Buffers()[0]); got != "abc" {
		t.Errorf("data that was taken = %q after a later Put(), want \"abc\"", got)
	}
	if got := len(batch.Buffers()[0]); got != 3 {
		t.Errorf("data that was taken has %d bytes after a later Put(), want 3", got)
	}
	batch.Release()
	if got, _ := takeAll(i, readBufferSize); got != "def" {
		t.Errorf("Take() = %q, want \"def\"", got)
	}
}
