package skillengine

import (
	"encoding/json"
	"io"
	"net/http"
	"os"
	"path/filepath"
	"sort"
	"strings"
	"sync"
	"time"
)

// Config persists user preferences for the Smart Skill & Token Engine.
type Config struct {
	Mode           string   `json:"mode"`            // auto | saver | pro
	LocalScripts   bool     `json:"local_scripts"`   // run 0-LLM-token local UX helper scripts
	DisabledSkills []string `json:"disabled_skills"` // skill IDs excluded from auto routing
}

// Stats tracks observed token savings from distilled micro-playbooks vs full SKILL.md reads.
type Stats struct {
	TurnsRouted      int      `json:"turns_routed"`
	RawTokensAvoided int      `json:"raw_tokens_avoided"`
	InjectedTokens   int      `json:"injected_tokens"`
	LastMode         string   `json:"last_mode"`
	LastIntent       string   `json:"last_intent"`
	LastSkills       []string `json:"last_skills"`
	LastSavedTokens  int      `json:"last_saved_tokens"`
	UpdatedAt        string   `json:"updated_at"`
}

// RouteInput describes one prompt being prepared for any agent/model.
type RouteInput struct {
	Message      string   `json:"message"`
	Agent        string   `json:"agent"`
	Project      string   `json:"project"`
	ModeOverride string   `json:"mode,omitempty"`
	Turn         int      `json:"turn,omitempty"`
	SentSkills   []string `json:"sent_skills,omitempty"`
	DryRun       bool     `json:"dry_run,omitempty"`
}

// RouteResult is the distilled skill guidance and token-accounting summary for one prompt.
type RouteResult struct {
	Mode             string   `json:"mode"`
	Intent           string   `json:"intent"`
	Skills           []string `json:"skills"`
	MaxTier          int      `json:"max_tier,omitempty"`
	Block            string   `json:"block"`
	InjectedTokens   int      `json:"injected_tokens"`
	RawTokensAvoided int      `json:"raw_tokens_avoided"`
	UsedLocalScript  bool     `json:"used_local_script"`
}

// ModeInfo describes a selectable Smart Mode for UI pickers.
type ModeInfo struct {
	ID     string `json:"id"`
	Label  string `json:"label"`
	Detail string `json:"detail"`
}

// StatusResponse is served by GET /api/skill-engine/status and POST /config|reset-stats.
type StatusResponse struct {
	Success        bool          `json:"success"`
	Error          string        `json:"error,omitempty"`
	Config         Config        `json:"config"`
	Stats          Stats         `json:"stats"`
	InstalledCount int           `json:"installed_count"`
	TotalCatalog   int           `json:"total_catalog"`
	Tiers          []TierSummary `json:"tiers,omitempty"`
	Modes          []ModeInfo    `json:"modes"`
}

type persistedState struct {
	Config Config `json:"config"`
	Stats  Stats  `json:"stats"`
}

// Engine classifies user intent locally (0 LLM tokens), injects compact distilled skill playbooks,
// optionally queries local helper scripts, and records honest token savings across all agents.
type Engine struct {
	home      string
	statePath string
	mu        sync.Mutex
	cfg       Config
	stats     Stats
	uiCache   map[string]string
	runner    CommandRunner
	pythonBin string
}

var availableModes = []ModeInfo{
	{ID: ModeAuto, Label: "Auto", Detail: "Minimal Turn 1 · expands L0→L1→L2 playbooks on demand"},
	{ID: ModeSaver, Label: "Saver", Detail: "Compact memory, zero skill injection for maximum quota savings"},
	{ID: ModePro, Label: "Pro", Detail: "Up to 3 L0–L2 playbooks + local UX script guidance"},
}

// New creates a Smart Skill Engine backed by <home>/.celia/skill-engine.json.
func New(home string) *Engine {
	e := &Engine{
		home:      home,
		statePath: filepath.Join(home, ".celia", "skill-engine.json"),
		cfg: Config{
			Mode:           ModeAuto,
			LocalScripts:   true,
			DisabledSkills: []string{},
		},
		stats:   Stats{LastSkills: []string{}},
		uiCache: map[string]string{},
		runner:  defaultCommandRunner,
	}
	e.loadLocked()
	return e
}

func (e *Engine) loadLocked() {
	data, err := os.ReadFile(e.statePath)
	if err != nil {
		return
	}
	var st persistedState
	if json.Unmarshal(data, &st) != nil {
		return
	}
	if mode := NormalizeMode(st.Config.Mode); mode != "" {
		st.Config.Mode = mode
	} else {
		st.Config.Mode = ModeAuto
	}
	if st.Config.DisabledSkills == nil {
		st.Config.DisabledSkills = []string{}
	}
	if st.Stats.LastSkills == nil {
		st.Stats.LastSkills = []string{}
	}
	e.cfg = st.Config
	e.stats = st.Stats
}

func (e *Engine) saveLocked() {
	st := persistedState{Config: e.cfg, Stats: e.stats}
	if st.Config.DisabledSkills == nil {
		st.Config.DisabledSkills = []string{}
	}
	if st.Stats.LastSkills == nil {
		st.Stats.LastSkills = []string{}
	}
	data, err := json.MarshalIndent(st, "", "  ")
	if err != nil {
		return
	}
	_ = writeFileAtomic(e.statePath, append(data, '\n'))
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

func (e *Engine) installedSkills() map[string]bool {
	roots := []string{
		filepath.Join(e.home, ".agents", "skills"),
		filepath.Join(e.home, ".gemini", "config", "skills"),
		filepath.Join(e.home, ".claude", "skills"),
		filepath.Join(e.home, ".celia", "skills"),
	}
	installed := map[string]bool{}
	for _, pb := range catalog {
		for _, r := range roots {
			if fi, err := os.Stat(filepath.Join(r, pb.ID, "SKILL.md")); err == nil && !fi.IsDir() {
				installed[pb.ID] = true
				break
			}
		}
	}
	return installed
}

// EffectiveMode returns the normalized mode for a request without mutating stats.
func (e *Engine) EffectiveMode(override string) string {
	if m := NormalizeMode(override); m != "" {
		return m
	}
	e.mu.Lock()
	defer e.mu.Unlock()
	if m := NormalizeMode(e.cfg.Mode); m != "" {
		return m
	}
	return ModeAuto
}

// Route selects compact playbooks for one message and records observed token savings unless DryRun is set.
func (e *Engine) Route(in RouteInput) RouteResult {
	e.mu.Lock()
	mode := NormalizeMode(in.ModeOverride)
	if mode == "" {
		mode = NormalizeMode(e.cfg.Mode)
	}
	if mode == "" {
		mode = ModeAuto
	}
	localScripts := e.cfg.LocalScripts
	disabled := make(map[string]bool, len(e.cfg.DisabledSkills))
	for _, id := range e.cfg.DisabledSkills {
		disabled[strings.TrimSpace(id)] = true
	}
	e.mu.Unlock()

	exclude := make(map[string]bool, len(in.SentSkills))
	for _, id := range in.SentSkills {
		if t := strings.TrimSpace(id); t != "" {
			exclude[t] = true
		}
	}

	installed := e.installedSkills()
	intent, matched := classifyIntent(in.Message, mode, in.Turn, installed, disabled, exclude)

	res := RouteResult{
		Mode:   mode,
		Intent: intent,
		Skills: []string{},
	}
	if len(matched) == 0 {
		return res
	}

	rawTotal := 0
	maxTier := 0
	wantLocalUI := false
	for _, pb := range matched {
		res.Skills = append(res.Skills, pb.ID)
		rawTotal += pb.RawTokens
		if pb.Tier > maxTier {
			maxTier = pb.Tier
		}
		if pb.UseLocalUI {
			wantLocalUI = true
		}
	}
	res.MaxTier = maxTier

	var b strings.Builder
	minimalTurn1 := in.Turn == 1 && mode == ModeAuto
	if minimalTurn1 {
		pb := matched[0]
		b.WriteString("### Active Skill (L")
		b.WriteByte('0' + byte(pb.Tier))
		b.WriteString(" · ")
		b.WriteString(intent)
		b.WriteString(")\n- **")
		b.WriteString(pb.ID)
		b.WriteString(":** ")
		b.WriteString(pb.ShortRule)
	} else {
		b.WriteString("### Active Skills (Smart Mode: ")
		b.WriteString(mode)
		b.WriteString(" · L")
		b.WriteByte('0' + byte(maxTier))
		b.WriteString(" · intent: ")
		b.WriteString(intent)
		b.WriteString(")\n")
		b.WriteString("Apply directly (open `")
		b.WriteString(e.home)
		b.WriteString("/.agents/skills/<id>/SKILL.md` only if extra refs needed):\n")
		for _, pb := range matched {
			b.WriteString("- **[L")
			b.WriteByte('0' + byte(pb.Tier))
			b.WriteString("] ")
			b.WriteString(pb.ID)
			b.WriteString(":** ")
			b.WriteString(pb.Summary)
			b.WriteByte('\n')
		}

		if localScripts && wantLocalUI && (mode == ModePro || (mode == ModeAuto && in.Turn != 1)) {
			if ux := e.localUIGuidance(in.Message); ux != "" {
				b.WriteString("Local UX ref:\n")
				b.WriteString(ux)
				b.WriteByte('\n')
				res.UsedLocalScript = true
			}
		}
	}

	res.Block = strings.TrimRight(b.String(), "\n")
	res.InjectedTokens = (len(res.Block) + 3) / 4
	if rawTotal > res.InjectedTokens {
		res.RawTokensAvoided = rawTotal - res.InjectedTokens
	}

	if !in.DryRun {
		e.mu.Lock()
		e.stats.TurnsRouted++
		e.stats.RawTokensAvoided += res.RawTokensAvoided
		e.stats.InjectedTokens += res.InjectedTokens
		e.stats.LastMode = mode
		e.stats.LastIntent = intent
		e.stats.LastSkills = append([]string{}, res.Skills...)
		e.stats.LastSavedTokens = res.RawTokensAvoided
		e.stats.UpdatedAt = time.Now().UTC().Format(time.RFC3339)
		e.saveLocked()
		e.mu.Unlock()
	}
	return res
}

// Status returns current config, cumulative savings stats, and catalog counts.
func (e *Engine) Status() StatusResponse {
	installed := e.installedSkills()
	e.mu.Lock()
	cfg := e.cfg
	cfg.DisabledSkills = append([]string{}, e.cfg.DisabledSkills...)
	st := e.stats
	st.LastSkills = append([]string{}, e.stats.LastSkills...)
	e.mu.Unlock()
	if cfg.DisabledSkills == nil {
		cfg.DisabledSkills = []string{}
	}
	if st.LastSkills == nil {
		st.LastSkills = []string{}
	}
	return StatusResponse{
		Success:        true,
		Config:         cfg,
		Stats:          st,
		InstalledCount: len(installed),
		TotalCatalog:   CatalogSize(),
		Tiers:          TierSummaries(installed),
		Modes:          availableModes,
	}
}

// ServeHTTP serves /api/skill-engine/{status,config,preview,reset-stats}.
func (e *Engine) ServeHTTP(w http.ResponseWriter, r *http.Request) {
	route := strings.Trim(strings.TrimPrefix(r.URL.Path, "/api/skill-engine"), "/")
	switch {
	case (route == "" || route == "status") && r.Method == http.MethodGet:
		writeJSON(w, http.StatusOK, e.Status())
	case route == "config" && r.Method == http.MethodPost:
		var req struct {
			Mode           *string   `json:"mode"`
			LocalScripts   *bool     `json:"local_scripts"`
			DisabledSkills *[]string `json:"disabled_skills"`
		}
		if err := json.NewDecoder(io.LimitReader(r.Body, 1<<16)).Decode(&req); err != nil {
			writeJSON(w, http.StatusBadRequest, map[string]interface{}{"success": false, "error": "invalid JSON body"})
			return
		}
		e.mu.Lock()
		if req.Mode != nil {
			if m := NormalizeMode(*req.Mode); m != "" {
				e.cfg.Mode = m
			}
		}
		if req.LocalScripts != nil {
			e.cfg.LocalScripts = *req.LocalScripts
		}
		if req.DisabledSkills != nil {
			seen := map[string]bool{}
			cleaned := make([]string, 0, len(*req.DisabledSkills))
			for _, id := range *req.DisabledSkills {
				t := strings.TrimSpace(id)
				if t != "" && !seen[t] {
					seen[t] = true
					cleaned = append(cleaned, t)
				}
			}
			sort.Strings(cleaned)
			e.cfg.DisabledSkills = cleaned
		}
		e.saveLocked()
		e.mu.Unlock()
		writeJSON(w, http.StatusOK, e.Status())
	case route == "preview" && r.Method == http.MethodPost:
		var in RouteInput
		if err := json.NewDecoder(io.LimitReader(r.Body, 1<<16)).Decode(&in); err != nil {
			writeJSON(w, http.StatusBadRequest, map[string]interface{}{"success": false, "error": "invalid JSON body"})
			return
		}
		in.DryRun = true
		res := e.Route(in)
		writeJSON(w, http.StatusOK, map[string]interface{}{
			"success":            true,
			"mode":               res.Mode,
			"intent":             res.Intent,
			"skills":             res.Skills,
			"block":              res.Block,
			"injected_tokens":    res.InjectedTokens,
			"raw_tokens_avoided": res.RawTokensAvoided,
			"used_local_script":  res.UsedLocalScript,
		})
	case route == "reset-stats" && r.Method == http.MethodPost:
		e.mu.Lock()
		e.stats = Stats{LastSkills: []string{}}
		e.saveLocked()
		e.mu.Unlock()
		writeJSON(w, http.StatusOK, e.Status())
	default:
		writeJSON(w, http.StatusNotFound, map[string]interface{}{"success": false, "error": "unknown skill-engine endpoint"})
	}
}

func writeJSON(w http.ResponseWriter, code int, v interface{}) {
	w.Header().Set("Content-Type", "application/json")
	w.WriteHeader(code)
	_ = json.NewEncoder(w).Encode(v)
}
