package tokenopt

import (
	"encoding/json"
	"fmt"
	"os"
	"path/filepath"
	"regexp"
	"sort"
	"strings"
	"sync"
	"time"
)

const (
	maxChatLoops       = 200
	maxTipsPerProject  = 3
	maxSessionsPerSig  = 12
	unusedMinSessions  = 5
)

var (
	errorIndicators = []string{
		"error:", "fatal:", "panic:", "fail", "exception",
		"command not found", "no such file", "permission denied",
		"cannot find", "exit status", "exit code",
		"eaddrinuse", "enoent", "unsafe_call", "syntax error",
	}
	reTimestamp = regexp.MustCompile(`\b\d{4}-\d{2}-\d{2}[T ]\d{2}:\d{2}:\d{2}(?:\.\d+)?Z?\b`)
	reAbsPath   = regexp.MustCompile(`(?:/[A-Za-z0-9._-]+){2,}`)
	reLineCol   = regexp.MustCompile(`:\d+(?::\d+)?\b`)
	reHexHash   = regexp.MustCompile(`\b[0-9a-f]{7,40}\b`)
	reSpaces    = regexp.MustCompile(`\s+`)
)

type loopEntry struct {
	LastSig    string `json:"last_sig"`
	Streak     int    `json:"streak"`
	Redirected bool   `json:"redirected"`
	UpdatedAt  int64  `json:"updated_at"`
}

type expState struct {
	ErrorSessions map[string]map[string][]string `json:"error_sessions"` // project -> sig -> sessionIDs
	ProjectTips   map[string][]ProjectTip        `json:"project_tips"`   // project -> tips
	ToolUses      map[string]int                 `json:"tool_uses"`      // tool/mcp name -> count
	SessionsSeen  map[string]int64               `json:"sessions_seen"`  // sessionKey -> unix ms
}

// Experience tracks recurring project errors, per-chat failure loops, and tool/MCP usage with 0 LLM tokens.
type Experience struct {
	path      string
	mu        sync.Mutex
	st        expState
	chatLoops map[string]*loopEntry
}

// NewExperience loads or initializes <home>/.celia/token-opt-experience.json.
func NewExperience(home string) *Experience {
	e := &Experience{
		path: filepath.Join(home, ".celia", "token-opt-experience.json"),
		st: expState{
			ErrorSessions: map[string]map[string][]string{},
			ProjectTips:   map[string][]ProjectTip{},
			ToolUses:      map[string]int{},
			SessionsSeen:  map[string]int64{},
		},
		chatLoops: map[string]*loopEntry{},
	}
	e.loadLocked()
	return e
}

func (e *Experience) loadLocked() {
	data, err := os.ReadFile(e.path)
	if err != nil {
		return
	}
	var st expState
	if json.Unmarshal(data, &st) != nil {
		return
	}
	if st.ErrorSessions == nil {
		st.ErrorSessions = map[string]map[string][]string{}
	}
	if st.ProjectTips == nil {
		st.ProjectTips = map[string][]ProjectTip{}
	}
	if st.ToolUses == nil {
		st.ToolUses = map[string]int{}
	}
	if st.SessionsSeen == nil {
		st.SessionsSeen = map[string]int64{}
	}
	e.st = st
}

func (e *Experience) saveLocked() {
	data, err := json.MarshalIndent(e.st, "", "  ")
	if err != nil {
		return
	}
	_ = writeFileAtomic(e.path, append(data, '\n'))
}

func extractErrorSignature(text string) string {
	for _, rawLine := range strings.Split(strings.ReplaceAll(text, "\r\n", "\n"), "\n") {
		line := strings.TrimSpace(rawLine)
		if line == "" {
			continue
		}
		lower := strings.ToLower(line)
		matched := false
		for _, ind := range errorIndicators {
			if strings.Contains(lower, ind) {
				matched = true
				break
			}
		}
		if !matched {
			continue
		}
		norm := reTimestamp.ReplaceAllString(line, "<ts>")
		norm = reAbsPath.ReplaceAllString(norm, "<path>")
		norm = reLineCol.ReplaceAllString(norm, "")
		norm = reHexHash.ReplaceAllString(norm, "<hex>")
		norm = reSpaces.ReplaceAllString(strings.TrimSpace(norm), " ")
		runes := []rune(norm)
		if len(runes) > 100 {
			norm = string(runes[:100])
		}
		return norm
	}
	return ""
}

// ObserveError updates failure-loop state for chatID and records the signature for project learning when set.
func (e *Experience) ObserveError(chatID, project, text string) {
	sig := extractErrorSignature(text)
	e.mu.Lock()
	defer e.mu.Unlock()

	if chatID != "" {
		le := e.chatLoops[chatID]
		if le == nil {
			if len(e.chatLoops) >= maxChatLoops {
				e.evictOldestLoopLocked()
			}
			le = &loopEntry{}
			e.chatLoops[chatID] = le
		}
		le.UpdatedAt = time.Now().UnixMilli()
		if sig != "" && sig == le.LastSig {
			le.Streak++
		} else if sig != "" {
			le.LastSig = sig
			le.Streak = 1
			le.Redirected = false
		} else {
			le.LastSig = ""
			le.Streak = 0
			le.Redirected = false
		}
	}

	if project != "" && chatID != "" && sig != "" {
		if e.recordProjectSigLocked(project, chatID, sig) {
			e.saveLocked()
		}
	}
}

func (e *Experience) evictOldestLoopLocked() {
	var oldestKey string
	var oldestAt int64
	first := true
	for k, v := range e.chatLoops {
		if first || v.UpdatedAt < oldestAt {
			oldestKey = k
			oldestAt = v.UpdatedAt
			first = false
		}
	}
	if oldestKey != "" {
		delete(e.chatLoops, oldestKey)
	}
}

// ConsumeLoopWarning returns a one-shot redirect warning when a chat hit the same error 3+ times in a row.
func (e *Experience) ConsumeLoopWarning(chatID string) (string, bool) {
	if chatID == "" {
		return "", false
	}
	e.mu.Lock()
	defer e.mu.Unlock()
	le := e.chatLoops[chatID]
	if le == nil || le.Streak < 3 || le.Redirected || le.LastSig == "" {
		return "", false
	}
	le.Redirected = true
	return fmt.Sprintf("[Loop guard] Same error repeated %dx (%s). Stop retrying the identical step; inspect root cause or try a different approach.", le.Streak, le.LastSig), true
}

// ObserveSession scans session messages for recurring error signatures and promotes tips seen in 2+ distinct sessions.
func (e *Experience) ObserveSession(project, chatID string, texts []string) int {
	project = strings.TrimSpace(project)
	chatID = strings.TrimSpace(chatID)
	if project == "" || chatID == "" || len(texts) == 0 {
		return 0
	}
	seen := map[string]bool{}
	var sigs []string
	for _, t := range texts {
		if sig := extractErrorSignature(t); sig != "" && !seen[sig] {
			seen[sig] = true
			sigs = append(sigs, sig)
		}
	}
	if len(sigs) == 0 {
		return 0
	}

	e.mu.Lock()
	defer e.mu.Unlock()
	promoted := 0
	dirty := false
	for _, sig := range sigs {
		p := e.recordProjectSigLocked(project, chatID, sig)
		if p {
			promoted++
			dirty = true
		} else {
			dirty = true
		}
	}
	if dirty {
		e.saveLocked()
	}
	return promoted
}

func (e *Experience) recordProjectSigLocked(project, chatID, sig string) bool {
	bySig := e.st.ErrorSessions[project]
	if bySig == nil {
		bySig = map[string][]string{}
		e.st.ErrorSessions[project] = bySig
	}
	sessions := bySig[sig]
	hasSession := false
	for _, s := range sessions {
		if s == chatID {
			hasSession = true
			break
		}
	}
	if !hasSession {
		sessions = append(sessions, chatID)
		if len(sessions) > maxSessionsPerSig {
			sessions = sessions[len(sessions)-maxSessionsPerSig:]
		}
		bySig[sig] = sessions
	}

	now := time.Now().UTC().Format(time.RFC3339)
	tips := e.st.ProjectTips[project]
	for i := range tips {
		if tips[i].Signature == sig {
			tips[i].Count = len(sessions)
			tips[i].Sessions = append([]string{}, sessions...)
			tips[i].UpdatedAt = now
			e.st.ProjectTips[project] = tips
			return false
		}
	}
	if len(sessions) < 2 {
		return false
	}
	tip := ProjectTip{
		Signature: sig,
		Hint:      "Recurring issue in this project (" + sig + "): verify env, paths, or config before repeating.",
		Count:     len(sessions),
		Sessions:  append([]string{}, sessions...),
		UpdatedAt: now,
	}
	tips = append(tips, tip)
	if len(tips) > maxTipsPerProject {
		sort.SliceStable(tips, func(i, j int) bool { return tips[i].UpdatedAt > tips[j].UpdatedAt })
		tips = tips[:maxTipsPerProject]
	}
	e.st.ProjectTips[project] = tips
	return true
}

// ProjectHints returns up to 2 concise learned tips for a project on non-quick turns.
func (e *Experience) ProjectHints(project, message string, quick bool) []string {
	_ = message
	project = strings.TrimSpace(project)
	if project == "" || quick {
		return nil
	}
	e.mu.Lock()
	defer e.mu.Unlock()
	tips := e.st.ProjectTips[project]
	if len(tips) == 0 {
		return nil
	}
	sorted := append([]ProjectTip{}, tips...)
	sort.SliceStable(sorted, func(i, j int) bool {
		if sorted[i].Count != sorted[j].Count {
			return sorted[i].Count > sorted[j].Count
		}
		return sorted[i].UpdatedAt > sorted[j].UpdatedAt
	})
	limit := len(sorted)
	if limit > 2 {
		limit = 2
	}
	out := make([]string, 0, limit)
	for i := 0; i < limit; i++ {
		out = append(out, sorted[i].Hint)
	}
	return out
}

// TotalProjectTips counts promoted project tips across all projects.
func (e *Experience) TotalProjectTips() int {
	e.mu.Lock()
	defer e.mu.Unlock()
	n := 0
	for _, tips := range e.st.ProjectTips {
		n += len(tips)
	}
	return n
}

// RecordTools tracks observed tool/MCP server calls per unique session.
func (e *Experience) RecordTools(sessionKey string, names []string) {
	if sessionKey == "" && len(names) == 0 {
		return
	}
	e.mu.Lock()
	defer e.mu.Unlock()
	dirty := false
	if sessionKey != "" {
		if _, ok := e.st.SessionsSeen[sessionKey]; !ok {
			e.st.SessionsSeen[sessionKey] = time.Now().UnixMilli()
			dirty = true
		}
	}
	for _, name := range names {
		t := strings.TrimSpace(name)
		if t == "" {
			continue
		}
		e.st.ToolUses[t]++
		dirty = true
		if strings.HasPrefix(t, "mcp__") {
			rest := strings.TrimPrefix(t, "mcp__")
			if idx := strings.Index(rest, "__"); idx > 0 {
				e.st.ToolUses[rest[:idx]]++
			}
		}
	}
	if dirty {
		e.saveLocked()
	}
}

// UnusedTools lists configured MCP servers/tools never called once unusedMinSessions sessions are observed.
func (e *Experience) UnusedTools(configured []string) []string {
	if len(configured) == 0 {
		return nil
	}
	e.mu.Lock()
	defer e.mu.Unlock()
	if len(e.st.SessionsSeen) < unusedMinSessions {
		return nil
	}
	seen := map[string]bool{}
	var unused []string
	for _, name := range configured {
		t := strings.TrimSpace(name)
		if t == "" || seen[t] {
			continue
		}
		seen[t] = true
		if e.st.ToolUses[t] == 0 {
			unused = append(unused, t)
		}
	}
	sort.Strings(unused)
	return unused
}
