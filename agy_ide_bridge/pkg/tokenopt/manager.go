package tokenopt

import (
	"encoding/json"
	"io"
	"net/http"
	"os"
	"path/filepath"
	"strings"
	"sync"
	"time"
)

const cavemanContextLine = "Output style (Caveman): answer first, drop filler/ceremony, keep user's language, code/paths/errors verbatim."

type persistedState struct {
	Config Config `json:"config"`
	Stats  Stats  `json:"stats"`
}

// Manager coordinates Caveman guidance, Headroom-style CCR compression/proxy, and TokenEconomizer experience guards.
type Manager struct {
	home           string
	statePath      string
	mu             sync.Mutex
	cfg            Config
	stats          Stats
	lastStatsSave  time.Time
	ccr            *CCRStore
	exp            *Experience
	proxy          *Proxy
	ConfiguredMCPs func() []string
}

// New creates a token optimizer backed by <home>/.celia/token-opt.json.
func New(home string) *Manager {
	m := &Manager{
		home:      home,
		statePath: filepath.Join(home, ".celia", "token-opt.json"),
		cfg:       defaultConfig(),
		ccr:       NewCCRStore(home),
		exp:       NewExperience(home),
	}
	m.loadLocked()
	return m
}

// StartProxy starts the loopback-only compression proxy on an ephemeral localhost port.
func (m *Manager) StartProxy() error {
	m.mu.Lock()
	if m.proxy != nil {
		m.mu.Unlock()
		return nil
	}
	p := newProxy(m)
	m.proxy = p
	m.mu.Unlock()
	if err := p.start(); err != nil {
		m.mu.Lock()
		m.proxy = nil
		m.mu.Unlock()
		return err
	}
	return nil
}

// Close shuts down the loopback compression proxy and flushes stats.
func (m *Manager) Close() {
	m.mu.Lock()
	p := m.proxy
	m.proxy = nil
	m.saveLocked()
	m.mu.Unlock()
	if p != nil {
		p.close()
	}
}

// AnthropicURL returns the proxy URL for Anthropic /v1/messages when enabled and listening.
func (m *Manager) AnthropicURL() string {
	m.mu.Lock()
	p := m.proxy
	m.mu.Unlock()
	return p.anthropicURL()
}

// OpenAIURL returns the proxy URL for OpenAI /v1/responses and /chat/completions when enabled and listening.
func (m *Manager) OpenAIURL() string {
	m.mu.Lock()
	p := m.proxy
	m.mu.Unlock()
	return p.openAIURL()
}

// WrapCustomURL returns a proxy URL targeting an allowlisted non-loopback provider base URL.
func (m *Manager) WrapCustomURL(baseURL string) string {
	m.mu.Lock()
	p := m.proxy
	m.mu.Unlock()
	return p.wrapCustomURL(baseURL)
}

func (m *Manager) recordProxyStats(requests, compressed, savedTokens int) {
	m.mu.Lock()
	m.stats.ProxyRequests += requests
	m.stats.ToolOutputsCompressed += compressed
	m.stats.TokensSavedProxy += savedTokens
	m.stats.UpdatedAt = time.Now().UTC().Format(time.RFC3339)
	if time.Since(m.lastStatsSave) >= statsFlushInterval {
		m.lastStatsSave = time.Now()
		m.saveLocked()
	}
	m.mu.Unlock()
}

func (m *Manager) loadLocked() {
	data, err := os.ReadFile(m.statePath)
	if err != nil {
		return
	}
	var st persistedState
	st.Config = defaultConfig()
	if json.Unmarshal(data, &st) != nil {
		return
	}
	m.cfg = st.Config
	m.stats = st.Stats
}

func (m *Manager) saveLocked() {
	data, err := json.MarshalIndent(persistedState{Config: m.cfg, Stats: m.stats}, "", "  ")
	if err != nil {
		return
	}
	_ = writeFileAtomic(m.statePath, append(data, '\n'))
}

func writeFileAtomic(p string, data []byte) error {
	if err := os.MkdirAll(filepath.Dir(p), 0o755); err != nil {
		return err
	}
	tmp := p + ".tmp"
	if err := os.WriteFile(tmp, data, 0o600); err != nil {
		return err
	}
	return os.Rename(tmp, p)
}

// CCRDir returns the directory containing saved full originals for compressed tool outputs.
func (m *Manager) CCRDir() string { return m.ccr.Dir() }

// Config returns the current optimizer configuration snapshot.
func (m *Manager) Config() Config {
	m.mu.Lock()
	defer m.mu.Unlock()
	return m.cfg
}

// ContextGuidance produces compact Caveman, learned project tips, and one-shot loop-guard warnings.
func (m *Manager) ContextGuidance(in ContextInput) ContextOutput {
	m.mu.Lock()
	cfg := m.cfg
	m.mu.Unlock()

	var out ContextOutput
	if in.Turn == 1 && cfg.CavemanOutput {
		out.CavemanLine = cavemanContextLine
	}
	if cfg.LearnErrors && in.Mode != "saver" {
		out.ProjectHints = m.exp.ProjectHints(in.Project, in.Message, in.Quick)
	}
	if in.Turn >= 2 && cfg.LoopGuard && in.ChatID != "" {
		if warn, ok := m.exp.ConsumeLoopWarning(in.ChatID); ok {
			out.LoopWarning = warn
			m.mu.Lock()
			m.stats.LoopsRedirected++
			m.stats.UpdatedAt = time.Now().UTC().Format(time.RFC3339)
			m.saveLocked()
			m.mu.Unlock()
		}
	}
	return out
}

// ObserveSession feeds synced session text into project error learning without calling any LLM.
func (m *Manager) ObserveSession(project, chatID string, texts []string) {
	if !m.Config().LearnErrors {
		return
	}
	promoted := m.exp.ObserveSession(project, chatID, texts)
	if promoted > 0 {
		m.mu.Lock()
		m.stats.ProjectTipsLearned += promoted
		m.stats.UpdatedAt = time.Now().UTC().Format(time.RFC3339)
		m.saveLocked()
		m.mu.Unlock()
	}
}

// Status returns config, cumulative stats, proxy state, tip counts, and unused MCP servers.
func (m *Manager) Status() StatusResponse {
	var configured []string
	if m.ConfiguredMCPs != nil {
		configured = m.ConfiguredMCPs()
	}
	unused := m.exp.UnusedTools(configured)
	if unused == nil {
		unused = []string{}
	}
	ccrCount := m.ccr.Count()
	tipsCount := m.exp.TotalProjectTips()

	m.mu.Lock()
	cfg := m.cfg
	st := m.stats
	st.CCRStored = ccrCount
	proxyListening := m.proxy != nil && m.proxy.addr != ""
	proxyAddr := ""
	if proxyListening {
		proxyAddr = m.proxy.addr
	}
	m.mu.Unlock()

	return StatusResponse{
		Success:          true,
		Config:           cfg,
		Stats:            st,
		ProxyListening:   proxyListening,
		ProxyAddr:        proxyAddr,
		ProjectTipsCount: tipsCount,
		UnusedTools:      unused,
	}
}

// ServeHTTP serves /api/token-opt/{status,config,reset-stats,ccr/<id>,compress}.
func (m *Manager) ServeHTTP(w http.ResponseWriter, r *http.Request) {
	route := strings.Trim(strings.TrimPrefix(r.URL.Path, "/api/token-opt"), "/")
	switch {
	case (route == "" || route == "status") && r.Method == http.MethodGet:
		writeJSON(w, http.StatusOK, m.Status())
	case route == "config" && r.Method == http.MethodPost:
		var req struct {
			CavemanOutput       *bool `json:"caveman_output"`
			ProxyEnabled        *bool `json:"proxy_enabled"`
			CompressToolOutputs *bool `json:"compress_tool_outputs"`
			LoopGuard           *bool `json:"loop_guard"`
			LearnErrors         *bool `json:"learn_errors"`
		}
		if err := json.NewDecoder(io.LimitReader(r.Body, 1<<16)).Decode(&req); err != nil {
			writeJSON(w, http.StatusBadRequest, map[string]interface{}{"success": false, "error": "invalid JSON body"})
			return
		}
		m.mu.Lock()
		if req.CavemanOutput != nil {
			m.cfg.CavemanOutput = *req.CavemanOutput
		}
		if req.ProxyEnabled != nil {
			m.cfg.ProxyEnabled = *req.ProxyEnabled
		}
		if req.CompressToolOutputs != nil {
			m.cfg.CompressToolOutputs = *req.CompressToolOutputs
		}
		if req.LoopGuard != nil {
			m.cfg.LoopGuard = *req.LoopGuard
		}
		if req.LearnErrors != nil {
			m.cfg.LearnErrors = *req.LearnErrors
		}
		m.saveLocked()
		m.mu.Unlock()
		writeJSON(w, http.StatusOK, m.Status())
	case route == "reset-stats" && r.Method == http.MethodPost:
		m.mu.Lock()
		m.stats = Stats{}
		m.saveLocked()
		m.mu.Unlock()
		writeJSON(w, http.StatusOK, m.Status())
	case strings.HasPrefix(route, "ccr/") && r.Method == http.MethodGet:
		id := strings.TrimPrefix(route, "ccr/")
		if !isValidCCRID(id) {
			writeJSON(w, http.StatusBadRequest, map[string]interface{}{"success": false, "error": "invalid CCR id"})
			return
		}
		raw, ok := m.ccr.Get(id)
		if !ok {
			writeJSON(w, http.StatusNotFound, map[string]interface{}{"success": false, "error": "CCR entry not found"})
			return
		}
		w.Header().Set("Content-Type", "text/plain; charset=utf-8")
		w.WriteHeader(http.StatusOK)
		_, _ = io.WriteString(w, raw)
	case route == "compress" && r.Method == http.MethodPost:
		var req struct {
			Text string `json:"text"`
		}
		if err := json.NewDecoder(io.LimitReader(r.Body, 4<<20)).Decode(&req); err != nil {
			writeJSON(w, http.StatusBadRequest, map[string]interface{}{"success": false, "error": "invalid JSON body"})
			return
		}
		res := CompressToolOutput(req.Text, m.ccr)
		writeJSON(w, http.StatusOK, map[string]interface{}{
			"success":      true,
			"compressed":   res.Compressed,
			"text":         res.Text,
			"ccr_id":       res.CCRID,
			"ccr_path":     res.CCRPath,
			"saved_tokens": res.SavedTokens,
		})
	default:
		writeJSON(w, http.StatusNotFound, map[string]interface{}{"success": false, "error": "unknown token-opt endpoint"})
	}
}

func writeJSON(w http.ResponseWriter, code int, v interface{}) {
	w.Header().Set("Content-Type", "application/json")
	w.WriteHeader(code)
	_ = json.NewEncoder(w).Encode(v)
}
