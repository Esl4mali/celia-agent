package memory

import (
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"log"
	"os"
	"os/exec"
	"path/filepath"
	"sort"
	"strings"
	"sync"
	"time"
)

// SkillRecommendation is a personalized skill suggestion matched to the user's real behavior and projects.
type SkillRecommendation struct {
	ID          string `json:"id"`
	Name        string `json:"name"`
	Category    string `json:"category"`
	Description string `json:"description"`
	Reason      string `json:"reason"`
	Installed   bool   `json:"installed"`
	Dismissed   bool   `json:"dismissed"`
}

// UserProfile stores the evolving behavioral profile, coaching preferences, and personalized skill suggestions.
type UserProfile struct {
	Enabled         bool                  `json:"enabled"`
	BgModelEnabled  bool                  `json:"bg_model_enabled"`
	SkillLevel      string                `json:"skill_level"`       // beginner | intermediate | advanced
	SkillLevelAuto  bool                  `json:"skill_level_auto"`  // false once user picks manually
	CoachingMode    string                `json:"coaching_mode"`     // auto | guided | concise
	Domains         map[string]int        `json:"domains"`           // domain -> observed interaction weight
	Preferences     []string              `json:"preferences"`       // learned durable habits
	Summary         string                `json:"summary"`           // latest distilled profile summary
	Recommendations []SkillRecommendation `json:"recommendations"`   // ranked skill suggestions
	ChatsAnalyzed   int                   `json:"chats_analyzed"`
	LastOrganizedAt int64                 `json:"last_organized_at"` // unix ms
	AnalyzedChats   map[string]int64      `json:"analyzed_chats,omitempty"`
}

type ProfileSettingsRequest struct {
	Enabled        *bool     `json:"enabled,omitempty"`
	BgModelEnabled *bool     `json:"bg_model_enabled,omitempty"`
	SkillLevel     *string   `json:"skill_level,omitempty"`
	CoachingMode   *string   `json:"coaching_mode,omitempty"`
	Preferences    *[]string `json:"preferences,omitempty"`
}

type catalogSkill struct {
	ID          string
	Name        string
	Category    string
	Description string
	Domains     []string
	ForBeginner bool
	Reason      string
	SkillBody   string
}

var curatedSkills = []catalogSkill{
	{
		ID:          "ponytail",
		Name:        "Ponytail (Minimal Code)",
		Category:    "Coding",
		Description: "Smallest complete change with zero bloat and concise human-readable replies.",
		Domains:     []string{"backend", "android", "web", "automation", "python"},
		Reason:      "Keeps edits minimal, clean, and easy to review across every coding task.",
		SkillBody:   "---\nname: ponytail\ndescription: Smallest complete change that solves the task with zero bloat.\n---\n# Ponytail\n\nSolve the whole problem with the least new code. End with skipped checks and key risks.\n",
	},
	{
		ID:          "ui-ux-pro-max",
		Name:        "UI/UX Pro Max",
		Category:    "Design",
		Description: "Searchable visual design systems: palettes, font pairings, UX rules, and stacks.",
		Domains:     []string{"web", "ui-design", "android"},
		Reason:      "You frequently build and refine web and mobile interfaces.",
		SkillBody:   "---\nname: ui-ux-pro-max\ndescription: Plan visual systems, palettes, typography, and UX patterns.\n---\n# UI/UX Pro Max\n\nUse structured visual hierarchy, palettes, font pairings, and stack guidelines.\n",
	},
	{
		ID:          "impeccable",
		Name:        "Impeccable UI Craft",
		Category:    "Design",
		Description: "Craft floor, audit, critique, and polish before shipping interfaces.",
		Domains:     []string{"web", "ui-design"},
		Reason:      "Catches spacing, contrast, hierarchy, and polish issues before shipping UI.",
		SkillBody:   "---\nname: impeccable\ndescription: Audit, critique, and polish frontend interfaces before shipping.\n---\n# Impeccable\n\nReview hierarchy, contrast, spacing, edge states, and mobile/desktop fit before shipping.\n",
	},
	{
		ID:          "systematic-debugging",
		Name:        "Systematic Debugging",
		Category:    "Quality",
		Description: "Finds root causes methodically before applying minimal, verified fixes.",
		Domains:     []string{"debugging", "backend", "android", "web"},
		Reason:      "Speeds up diagnosing build errors, crashes, and unexpected behavior.",
		SkillBody:   "---\nname: systematic-debugging\ndescription: Identify root causes with evidence before making fixes.\n---\n# Systematic Debugging\n\n- Inspect exact error logs before changing code.\n- Fix the root cause instead of patching symptoms.\n",
	},
	{
		ID:          "test-driven-development",
		Name:        "Test-Driven Development",
		Category:    "Quality",
		Description: "Writes focused tests first so features and bug fixes stay reliable.",
		Domains:     []string{"debugging", "backend", "android"},
		Reason:      "Prevents regressions when modifying core logic or fixing bugs.",
		SkillBody:   "---\nname: test-driven-development\ndescription: Write focused failing tests before implementing features or bugfixes.\n---\n# Test-Driven Development\n\nWrite a minimal failing test first, make it pass, then refactor cleanly.\n",
	},
	{
		ID:          "verification-before-completion",
		Name:        "Verification Before Completion",
		Category:    "Quality",
		Description: "Requires fresh test/build output before claiming work is done or fixed.",
		Domains:     []string{"git", "devops", "debugging"},
		Reason:      "Ensures releases and fixes are backed by fresh verification output.",
		SkillBody:   "---\nname: verification-before-completion\ndescription: Run fresh verification commands before claiming success or pushing.\n---\n# Verification Before Completion\n\nAlways verify with fresh command output before stating something is fixed or complete.\n",
	},
	{
		ID:          "brainstorming",
		Name:        "Brainstorming",
		Category:    "Workflow",
		Description: "Clarifies goals, constraints, and options before building new features.",
		Domains:     []string{"planning", "product"},
		ForBeginner: true,
		Reason:      "Turns ideas into clear decisions before writing code.",
		SkillBody:   "---\nname: brainstorming\ndescription: Clarify intent, trade-offs, and design options before creative or feature work.\n---\n# Brainstorming\n\nClarify goals, constraints, and concrete options before writing code.\n",
	},
	{
		ID:          "writing-plans",
		Name:        "Writing Plans",
		Category:    "Workflow",
		Description: "Breaks multi-step ideas into clear, verifiable implementation steps.",
		Domains:     []string{"planning", "product", "architecture"},
		ForBeginner: true,
		Reason:      "Turns big product ideas into clear, manageable steps before writing code.",
		SkillBody:   "---\nname: writing-plans\ndescription: Break multi-step features into small, clear milestones before implementation.\n---\n# Writing Plans\n\nPresent small, independently verifiable milestones before editing code.\n",
	},
	{
		ID:          "archify",
		Name:        "Archify Diagrams",
		Category:    "Architecture",
		Description: "Visualizes architecture, workflows, sequences, and repo maps as interactive HTML.",
		Domains:     []string{"planning", "architecture", "research"},
		Reason:      "Makes complex repos, flows, and designs easy to inspect visually.",
		SkillBody:   "---\nname: archify\ndescription: Visualize requirements, workflows, and repositories as interactive HTML diagrams.\n---\n# Archify\n\nCreate standalone interactive HTML diagrams backed by repository evidence.\n",
	},
	{
		ID:          "codebase-design",
		Name:        "Codebase Design",
		Category:    "Architecture",
		Description: "Shared vocabulary for deep modules, clean seams, and testable interfaces.",
		Domains:     []string{"architecture", "backend"},
		Reason:      "Guides cleaner refactoring and maintainable module boundaries.",
		SkillBody:   "---\nname: codebase-design\ndescription: Design deep modules with small, testable interfaces and clean seams.\n---\n# Codebase Design\n\nPrefer deep modules that hide complexity behind small, clear interfaces.\n",
	},
	{
		ID:          "find-skills",
		Name:        "Find Skills",
		Category:    "Discovery",
		Description: "Discovers and evaluates new agent skills when you need a new capability.",
		Domains:     []string{"research", "automation"},
		ForBeginner: true,
		Reason:      "Helps expand your agent toolkit without duplicating existing skills.",
		SkillBody:   "---\nname: find-skills\ndescription: Discover and evaluate agent skills for new capabilities.\n---\n# Find Skills\n\nSearch for high-trust, non-overlapping skills before installing anything new.\n",
	},
}

var domainKeywords = map[string][]string{
	"android":    {"android", "apk", "gradle", "kotlin", "compose", "موبايل", "اندرويد", "تطبيق"},
	"web":        {"html", "css", "react", "vite", "browser", "website", "موقع", "متصفح", "صفحة", "ويب"},
	"ui-design":  {"ui", "ux", "design", "icon", "logo", "theme", "color", "تصميم", "واجهة", "ايقون", "لوجو", "الوان"},
	"git":        {"git", "github", "release", "commit", "branch", "actions", "جيت", "ريبو"},
	"debugging":  {"bug", "error", "fix", "crash", "fail", "خطأ", "مشكلة", "تصليح"},
	"automation": {"script", "terminal", "cli", "cron", "sync", "تيرمنال", "مزامنة", "تلقائي"},
	"python":     {"python", "pip", "pytest", "بايثون"},
	"planning":   {"plan", "idea", "feature", "خطة", "فكرة", "خاصية", "ميزة"},
	"research":   {"research", "compare", "docs", "بحث", "مقارنة"},
}

var beginnerHints = []string{
	"ازاي", "اشغله ازاي", "مبتدئ", "ببساطة", "اشرحلي", "مش فاهم", "how do i", "beginner", "explain simply", "step by step",
}

var advancedHints = []string{
	"rebase", "mutex", "protobuf", "grpc", "dockerfile", "ci/cd", "ast", "kubernetes", "profiler", "syscall",
}

const (
	bgOrganizeCooldown = 10 * time.Minute
	bgModelTimeout     = 35 * time.Second
)

var (
	profileMu        sync.Mutex
	bgOrganizeActive sync.Mutex
)

func (m *Manager) profilePath() string {
	return filepath.Join(filepath.Dir(m.statePath), "profile.json")
}

func (m *Manager) homeDir() string {
	// root is <home>/.celia/memory
	return filepath.Dir(filepath.Dir(m.root))
}

func defaultProfile() *UserProfile {
	return &UserProfile{
		Enabled:        true,
		BgModelEnabled: true,
		SkillLevel:     "intermediate",
		SkillLevelAuto: true,
		CoachingMode:   "auto",
		Domains:        map[string]int{},
		Preferences:    []string{},
		AnalyzedChats:  map[string]int64{},
	}
}

func (m *Manager) loadProfileLocked() *UserProfile {
	p := defaultProfile()
	if b, err := os.ReadFile(m.profilePath()); err == nil {
		_ = json.Unmarshal(b, p)
	}
	if p.Domains == nil {
		p.Domains = map[string]int{}
	}
	if p.Preferences == nil {
		p.Preferences = []string{}
	}
	if p.AnalyzedChats == nil {
		p.AnalyzedChats = map[string]int64{}
	}
	if p.SkillLevel == "" {
		p.SkillLevel = "intermediate"
	}
	if p.CoachingMode == "" {
		p.CoachingMode = "auto"
	}
	m.refreshRecommendationsLocked(p)
	return p
}

func (m *Manager) saveProfileLocked(p *UserProfile) error {
	b, err := json.MarshalIndent(p, "", "  ")
	if err != nil {
		return err
	}
	return writeFileAtomic(m.profilePath(), b)
}

// GetProfile returns the current adaptive user profile and personalized skill recommendations.
func (m *Manager) GetProfile() UserProfile {
	profileMu.Lock()
	defer profileMu.Unlock()
	p := m.loadProfileLocked()
	cp := *p
	cp.AnalyzedChats = nil // internal tracking map
	return cp
}

// UpdateProfileSettings updates user-controlled personalization settings.
func (m *Manager) UpdateProfileSettings(req ProfileSettingsRequest) (UserProfile, error) {
	profileMu.Lock()
	defer profileMu.Unlock()
	p := m.loadProfileLocked()
	if req.Enabled != nil {
		p.Enabled = *req.Enabled
	}
	if req.BgModelEnabled != nil {
		p.BgModelEnabled = *req.BgModelEnabled
	}
	if req.SkillLevel != nil {
		lvl := strings.ToLower(strings.TrimSpace(*req.SkillLevel))
		if lvl == "beginner" || lvl == "intermediate" || lvl == "advanced" {
			p.SkillLevel = lvl
			p.SkillLevelAuto = false
		}
	}
	if req.CoachingMode != nil {
		mode := strings.ToLower(strings.TrimSpace(*req.CoachingMode))
		if mode == "auto" || mode == "guided" || mode == "concise" {
			p.CoachingMode = mode
		}
	}
	if req.Preferences != nil {
		cleaned := make([]string, 0, len(*req.Preferences))
		for _, item := range *req.Preferences {
			if t := strings.TrimSpace(item); t != "" {
				cleaned = append(cleaned, t)
			}
		}
		p.Preferences = cleaned
	}
	m.refreshRecommendationsLocked(p)
	if err := m.saveProfileLocked(p); err != nil {
		return UserProfile{}, err
	}
	cp := *p
	cp.AnalyzedChats = nil
	return cp, nil
}

// ActOnRecommendation installs or dismisses a suggested skill.
func (m *Manager) ActOnRecommendation(id, action string) (UserProfile, error) {
	id = strings.TrimSpace(id)
	action = strings.ToLower(strings.TrimSpace(action))
	if id == "" {
		return UserProfile{}, errors.New("missing recommendation id")
	}

	profileMu.Lock()
	defer profileMu.Unlock()
	p := m.loadProfileLocked()

	var skill *catalogSkill
	for i := range curatedSkills {
		if curatedSkills[i].ID == id {
			skill = &curatedSkills[i]
			break
		}
	}
	if skill == nil {
		return UserProfile{}, fmt.Errorf("unknown skill: %s", id)
	}

	switch action {
	case "install":
		if err := m.installSkillFiles(skill); err != nil {
			return UserProfile{}, err
		}
		for i := range p.Recommendations {
			if p.Recommendations[i].ID == id {
				p.Recommendations[i].Installed = true
				p.Recommendations[i].Dismissed = false
			}
		}
	case "dismiss":
		for i := range p.Recommendations {
			if p.Recommendations[i].ID == id {
				p.Recommendations[i].Dismissed = true
			}
		}
	default:
		return UserProfile{}, fmt.Errorf("unknown action: %s", action)
	}

	if err := m.saveProfileLocked(p); err != nil {
		return UserProfile{}, err
	}
	cp := *p
	cp.AnalyzedChats = nil
	return cp, nil
}

func (m *Manager) installSkillFiles(s *catalogSkill) error {
	home := m.homeDir()
	targets := []string{
		filepath.Join(home, ".celia", "skills", s.ID, "SKILL.md"),
		filepath.Join(home, ".agents", "skills", s.ID, "SKILL.md"),
	}
	var lastErr error
	installedAny := false
	for _, dst := range targets {
		if err := writeFileAtomic(dst, []byte(s.SkillBody)); err != nil {
			lastErr = err
		} else {
			installedAny = true
		}
	}
	if !installedAny && lastErr != nil {
		return lastErr
	}
	return nil
}

func (m *Manager) isSkillInstalled(id string) bool {
	home := m.homeDir()
	for _, p := range []string{
		filepath.Join(home, ".celia", "skills", id, "SKILL.md"),
		filepath.Join(home, ".agents", "skills", id, "SKILL.md"),
		filepath.Join(home, ".claude", "skills", id, "SKILL.md"),
		filepath.Join(home, ".gemini", "config", "skills", id, "SKILL.md"),
	} {
		if _, err := os.Stat(p); err == nil {
			return true
		}
	}
	return false
}

func (m *Manager) refreshRecommendationsLocked(p *UserProfile) {
	prevDismissed := map[string]bool{}
	for _, r := range p.Recommendations {
		if r.Dismissed {
			prevDismissed[r.ID] = true
		}
	}
	type scored struct {
		rec   SkillRecommendation
		score int
	}
	var list []scored
	for _, s := range curatedSkills {
		score := 0
		for _, d := range s.Domains {
			score += p.Domains[d] * 3
		}
		if s.ForBeginner && (p.SkillLevel == "beginner" || p.CoachingMode == "guided") {
			score += 8
		}
		if score == 0 {
			score = 1
		}
		list = append(list, scored{
			rec: SkillRecommendation{
				ID:          s.ID,
				Name:        s.Name,
				Category:    s.Category,
				Description: s.Description,
				Reason:      s.Reason,
				Installed:   m.isSkillInstalled(s.ID),
				Dismissed:   prevDismissed[s.ID],
			},
			score: score,
		})
	}
	sort.SliceStable(list, func(i, j int) bool {
		if list[i].rec.Installed != list[j].rec.Installed {
			return !list[i].rec.Installed
		}
		if list[i].rec.Dismissed != list[j].rec.Dismissed {
			return !list[i].rec.Dismissed
		}
		return list[i].score > list[j].score
	})
	p.Recommendations = make([]SkillRecommendation, 0, len(list))
	for _, item := range list {
		p.Recommendations = append(p.Recommendations, item.rec)
	}
}

// ObserveChat updates the user profile incrementally after a chat syncs and optionally runs the lightweight
// background organizer (with cooldown) to keep memory clean and personalized.
func (m *Manager) ObserveChat(project, agent, chatID, title string, userMessages []string) {
	if len(userMessages) == 0 {
		return
	}
	profileMu.Lock()
	p := m.loadProfileLocked()
	if !p.Enabled {
		profileMu.Unlock()
		return
	}

	now := time.Now().UnixMilli()
	lastChatAt := p.AnalyzedChats[chatID]
	combined := strings.ToLower(title + " " + project + " " + strings.Join(userMessages, "\n"))

	for dom, kws := range domainKeywords {
		for _, kw := range kws {
			if strings.Contains(combined, kw) {
				p.Domains[dom]++
				break
			}
		}
	}

	if p.SkillLevelAuto {
		bHits, aHits := 0, 0
		for _, h := range beginnerHints {
			if strings.Contains(combined, h) {
				bHits++
			}
		}
		for _, h := range advancedHints {
			if strings.Contains(combined, h) {
				aHits++
			}
		}
		switch {
		case bHits >= 2 && aHits == 0:
			p.SkillLevel = "beginner"
		case aHits >= 2 && bHits == 0:
			p.SkillLevel = "advanced"
		}
	}

	if lastChatAt == 0 {
		p.ChatsAnalyzed++
	}
	shouldBgOrganize := p.BgModelEnabled && (now-lastChatAt > bgOrganizeCooldown.Milliseconds())
	if shouldBgOrganize {
		p.AnalyzedChats[chatID] = now
	}
	m.refreshRecommendationsLocked(p)
	_ = m.saveProfileLocked(p)
	profileMu.Unlock()

	if shouldBgOrganize {
		go m.OrganizeNow(false)
	}
}

// OrganizeNow runs a background memory organization pass (using a lightweight CLI model when available,
// falling back gracefully to local structured synthesis) and writes global/user-profile.md.
func (m *Manager) OrganizeNow(force bool) UserProfile {
	if !bgOrganizeActive.TryLock() {
		return m.GetProfile()
	}
	defer bgOrganizeActive.Unlock()

	profileMu.Lock()
	p := m.loadProfileLocked()
	if !force && !p.Enabled {
		profileMu.Unlock()
		return m.GetProfile()
	}
	useLightModel := p.BgModelEnabled
	topDomains := topDomainNames(p.Domains, 5)
	level := p.SkillLevel
	coaching := p.CoachingMode
	prefs := append([]string(nil), p.Preferences...)
	profileMu.Unlock()

	mems := m.List()
	var memLines []string
	for _, mem := range mems {
		if mem.ID == "global/user-profile.md" {
			continue
		}
		memLines = append(memLines, fmt.Sprintf("- %s: %s", mem.ID, oneLine(mem.Description)))
		if len(memLines) >= 20 {
			break
		}
	}

	summary := ""
	if useLightModel {
		summary = runLightModelOrganizer(level, coaching, topDomains, prefs, memLines)
	}
	if summary == "" {
		summary = buildLocalProfileSummary(level, coaching, topDomains, prefs)
	}

	// Persist as a global passive/always memory so every agent shares the organized profile.
	if summary != "" {
		_, _ = m.Save(SaveRequest{
			File:        "user-profile.md",
			Scope:       ScopeGlobal,
			Mode:        ModePassive,
			Description: "Adaptive user profile organized in the background (interests, experience level, coaching style)",
			Text:        summary,
		})
	}

	profileMu.Lock()
	p = m.loadProfileLocked()
	p.Summary = summary
	p.LastOrganizedAt = time.Now().UnixMilli()
	m.refreshRecommendationsLocked(p)
	_ = m.saveProfileLocked(p)
	cp := *p
	cp.AnalyzedChats = nil
	profileMu.Unlock()
	return cp
}

func runLightModelOrganizer(level, coaching string, domains, prefs, memLines []string) string {
	claudeBin, err := exec.LookPath("claude")
	if err != nil || claudeBin == "" {
		return ""
	}
	ctx, cancel := context.WithTimeout(context.Background(), bgModelTimeout)
	defer cancel()

	prompt := fmt.Sprintf(
		"You are Celia's background memory organizer. Synthesize a very concise (3-5 bullet lines, under 450 chars) user profile in plain text based on:\n"+
			"- Experience level: %s\n- Coaching style: %s\n- Frequent domains: %s\n- Saved preferences: %s\n- Existing memories:\n%s\n"+
			"Return ONLY the concise bullet summary (no code fences, no preamble).",
		level,
		coaching,
		strings.Join(domains, ", "),
		strings.Join(prefs, "; "),
		strings.Join(memLines, "\n"),
	)
	cmd := exec.CommandContext(ctx, claudeBin, "-p", "--model", "haiku", prompt)
	out, err := cmd.Output()
	if err != nil {
		log.Printf("[memory-organizer] lightweight model skipped: %v", err)
		return ""
	}
	text := strings.TrimSpace(string(out))
	if len(text) > 800 {
		text = strings.TrimSpace(text[:800])
	}
	return text
}

func buildLocalProfileSummary(level, coaching string, domains, prefs []string) string {
	var parts []string
	parts = append(parts, fmt.Sprintf("- Experience level: %s (coaching: %s)", level, coaching))
	if len(domains) > 0 {
		parts = append(parts, "- Frequent work areas: "+strings.Join(domains, ", "))
	}
	if len(prefs) > 0 {
		parts = append(parts, "- User preferences: "+strings.Join(prefs, "; "))
	}
	return strings.Join(parts, "\n")
}

func topDomainNames(domains map[string]int, limit int) []string {
	type kv struct {
		k string
		v int
	}
	var all []kv
	for k, v := range domains {
		if v > 0 {
			all = append(all, kv{k, v})
		}
	}
	sort.Slice(all, func(i, j int) bool { return all[i].v > all[j].v })
	if len(all) > limit {
		all = all[:limit]
	}
	out := make([]string, 0, len(all))
	for _, item := range all {
		out = append(out, item.k)
	}
	return out
}

// ProfileContextSection builds the compact adaptive personalization block injected into /api/memory/context.
func (m *Manager) ProfileContextSection() string {
	return m.ProfileContextSectionCompact(false)
}

// ProfileContextSectionCompact trims coaching prose & skill recommendations for quick tasks to save tokens.
func (m *Manager) ProfileContextSectionCompact(compact bool) string {
	profileMu.Lock()
	p := m.loadProfileLocked()
	profileMu.Unlock()
	if !p.Enabled {
		return ""
	}
	var b strings.Builder
	b.WriteString("\n### User Profile\n")
	fmt.Fprintf(&b, "- Level: %s | Style: %s\n", p.SkillLevel, p.CoachingMode)
	if len(p.Preferences) > 0 {
		fmt.Fprintf(&b, "- Preferences: %s\n", strings.Join(p.Preferences, "; "))
	}
	if compact {
		return b.String()
	}
	domains := topDomainNames(p.Domains, 4)
	if len(domains) > 0 {
		fmt.Fprintf(&b, "- Domains: %s\n", strings.Join(domains, ", "))
	}
	if p.SkillLevel == "beginner" || p.CoachingMode == "guided" {
		b.WriteString("- Guidance: Explain simply, suggest a recommended default, and offer 1–2 practical next improvements.\n")
	}
	var topRecs []string
	for _, r := range p.Recommendations {
		if !r.Installed && !r.Dismissed {
			topRecs = append(topRecs, fmt.Sprintf("%s (%s)", r.Name, r.Reason))
			if len(topRecs) == 2 {
				break
			}
		}
	}
	if len(topRecs) > 0 {
		fmt.Fprintf(&b, "- Relevant skills (Settings → Agent Memory): %s\n", strings.Join(topRecs, "; "))
	}
	return b.String()
}

type autoSkillRoute struct {
	label  string
	skills []string
}

var autoSkillRoutes = []autoSkillRoute{
	{label: "Coding/refactor/deps", skills: []string{"ponytail"}},
	{label: "New feature/planning", skills: []string{"brainstorming", "grilling", "writing-plans"}},
	{label: "Bugs/TDD/verification", skills: []string{"systematic-debugging", "test-driven-development", "verification-before-completion"}},
	{label: "Review/architecture", skills: []string{"requesting-code-review", "improve-codebase-architecture", "codebase-design"}},
	{label: "UI/UX", skills: []string{"ui-ux-pro-max", "impeccable"}},
	{label: "Diagrams/repo maps", skills: []string{"archify"}},
	{label: "Discovery/handoff/research/team", skills: []string{"find-skills", "handoff", "research", "agent-team"}},
}

// AutoSkillsContextSection builds a compact routing block listing only installed curated skills so every agent
// automatically reads and applies matching SKILL.md files without waiting for the user to ask.
func (m *Manager) AutoSkillsContextSection(quick bool) string {
	if quick {
		return ""
	}
	var lines []string
	for _, route := range autoSkillRoutes {
		var present []string
		for _, id := range route.skills {
			if m.isSkillInstalled(id) {
				present = append(present, "`"+id+"`")
			}
		}
		if len(present) > 0 {
			lines = append(lines, fmt.Sprintf("- **%s:** %s", route.label, strings.Join(present, ", ")))
		}
	}
	if len(lines) == 0 {
		return ""
	}
	var b strings.Builder
	b.WriteString("\n### Auto-invoke skills\n")
	fmt.Fprintf(&b, "Read and apply matching `%s/.agents/skills/<name>/SKILL.md` automatically before acting (without waiting to be asked):\n", m.homeDir())
	for _, line := range lines {
		b.WriteString(line)
		b.WriteByte('\n')
	}
	return b.String()
}
