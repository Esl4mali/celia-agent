package tokenopt

import (
	"crypto/sha256"
	"encoding/hex"
	"os"
	"path/filepath"
	"sort"
	"strings"
	"sync"
)

const maxCCRFiles = 200

// CCRStore keeps full originals of compressed tool outputs on disk so agents can inspect them on demand.
type CCRStore struct {
	dir string
	mu  sync.Mutex
}

// NewCCRStore initializes a store rooted at <home>/.celia/ccr.
func NewCCRStore(home string) *CCRStore {
	return &CCRStore{dir: filepath.Join(home, ".celia", "ccr")}
}

// Dir returns the storage directory path.
func (s *CCRStore) Dir() string { return s.dir }

func isValidCCRID(id string) bool {
	if len(id) != 12 {
		return false
	}
	for i := 0; i < len(id); i++ {
		c := id[i]
		if !((c >= '0' && c <= '9') || (c >= 'a' && c <= 'f')) {
			return false
		}
	}
	return true
}

// Save stores raw text deterministically by sha256[:12] and prunes oldest entries past maxCCRFiles.
func (s *CCRStore) Save(raw string) (string, string) {
	sum := sha256.Sum256([]byte(raw))
	id := hex.EncodeToString(sum[:])[:12]
	p := filepath.Join(s.dir, id+".txt")

	s.mu.Lock()
	defer s.mu.Unlock()
	if _, err := os.Stat(p); err == nil {
		return id, p
	}
	if err := os.MkdirAll(s.dir, 0o700); err != nil {
		return id, p
	}
	tmp := p + ".tmp"
	if err := os.WriteFile(tmp, []byte(raw), 0o600); err != nil {
		return id, p
	}
	if err := os.Rename(tmp, p); err != nil {
		_ = os.Remove(tmp)
		return id, p
	}
	s.pruneLocked()
	return id, p
}

// Get retrieves a stored original by validated 12-char lowercase hex id.
func (s *CCRStore) Get(id string) (string, bool) {
	if !isValidCCRID(id) {
		return "", false
	}
	data, err := os.ReadFile(filepath.Join(s.dir, id+".txt"))
	if err != nil {
		return "", false
	}
	return string(data), true
}

// Count returns the number of stored .txt entries.
func (s *CCRStore) Count() int {
	entries, err := os.ReadDir(s.dir)
	if err != nil {
		return 0
	}
	n := 0
	for _, e := range entries {
		if !e.IsDir() && strings.HasSuffix(e.Name(), ".txt") {
			n++
		}
	}
	return n
}

func (s *CCRStore) pruneLocked() {
	entries, err := os.ReadDir(s.dir)
	if err != nil {
		return
	}
	type item struct {
		path string
		mod  int64
	}
	var items []item
	for _, e := range entries {
		if e.IsDir() || !strings.HasSuffix(e.Name(), ".txt") {
			continue
		}
		fi, err := e.Info()
		if err != nil {
			continue
		}
		items = append(items, item{
			path: filepath.Join(s.dir, e.Name()),
			mod:  fi.ModTime().UnixNano(),
		})
	}
	if len(items) <= maxCCRFiles {
		return
	}
	sort.Slice(items, func(i, j int) bool { return items[i].mod < items[j].mod })
	for i := 0; i < len(items)-maxCCRFiles; i++ {
		_ = os.Remove(items[i].path)
	}
}
