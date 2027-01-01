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
		ID:          "beginner-coach",
		Name:        "Step-by-Step Guide",
		Category:    "Coaching",
		Description: "Explains decisions in plain language, avoids heavy jargon, and suggests clear next steps.",
		ForBeginner: true,
		Reason:      "Helps non-technical or newer users work smoothly with clear guidance and proactive suggestions.",
		SkillBody:   "---\nname: beginner-coach\ndescription: Guide users clearly without unnecessary jargon and always suggest practical next steps.\n---\n# Step-by-Step Guide\n\n- Explain what you are doing in simple, everyday language.\n- Before big changes, present 2–3 clear choices with a recommended default.\n- After finishing a task, suggest 1–2 helpful next improvements the user might want.\n",
	},
	{
		ID:          "frontend-design",
		Name:        "Modern UI & Web Design",
		Category:    "Design",
		Description: "Builds clean, responsive web pages and polished UI layouts with strong visual hierarchy.",
		Domains:     []string{"web", "ui-design"},
		Reason:      "You frequently work on websites and UI improvements.",
		SkillBody:   "---\nname: frontend-design\ndescription: Design clean, responsive, modern interfaces with consistent spacing, typography, and dark/light support.\n---\n# Modern UI & Web Design\n\n- Prioritize visual clarity, clean spacing, responsive breakpoints, and accessible contrast.\n- Keep layouts uncluttered and test both mobile and desktop widths.\n",
	},
	{
		ID:          "android-mobile",
		Name:        "Android & Jetpack Compose",
		Category:    "Mobile",
		Description: "Best practices for Kotlin, Jetpack Compose UI polish, Gradle builds, and Android releases.",
		Domains:     []string{"android", "mobile"},
		Reason:      "You actively build and customize Android apps.",
		SkillBody:   "---\nname: android-mobile\ndescription: Best practices for Android, Kotlin, Jetpack Compose, and clean mobile UX.\n---\n# Android & Jetpack Compose\n\n- Keep Compose recompositions minimal with remember/derivedStateOf.\n- Respect Material 3 theming, RTL/Arabic layouts, and compact mobile screen widths.\n",
	},
	{
		ID:          "systematic-debugging",
		Name:        "Systematic Debugging",
		Category:    "Quality",
		Description: "Finds root causes methodically before applying minimal, verified fixes.",
		Domains:     []string{"debugging", "backend", "android", "web"},
		Reason:      "Speeds up diagnosing build errors, crashes, and unexpected behavior.",
		SkillBody:   "---\nname: systematic-debugging\ndescription: Identify root causes with evidence before making fixes.\n---\n# Systematic Debugging\n\n- Reproduce or inspect exact error logs before changing code.\n- Fix the underlying root cause instead of patching symptoms.\n- Verify the fix with fresh test or build output.\n",
	},
	{
		ID:          "writing-plans",
		Name:        "Project Planner",
		Category:    "Workflow",
		Description: "Breaks multi-step ideas into clear, phased plans with cost and risk estimates.",
		Domains:     []string{"planning", "product", "architecture"},
		ForBeginner: true,
		Reason:      "Turns big product ideas into clear, manageable steps before writing code.",
		SkillBody:   "---\nname: writing-plans\ndescription: Break multi-step features into small, clear milestones before implementation.\n---\n# Project Planner\n\n- Clarify goals and constraints first.\n- Present small, independently verifiable milestones.\n- Highlight trade-offs and the simplest starting path.\n",
	},
	{
		ID:          "git-workflow",
		Name:        "Clean Git & Releases",
		Category:    "DevOps",
		Description: "Keeps commits clean, handles rebases safely, and automates GitHub Actions releases.",
		Domains:     []string{"git", "devops"},
		Reason:      "You regularly push updates, manage forks, and publish releases on GitHub.",
		SkillBody:   "---\nname: git-workflow\ndescription: Safe git rebases, clean commits, and reliable GitHub Actions releases.\n---\n# Clean Git & Releases\n\n- Never commit secrets, tokens, or personal credentials.\n- Check CI status after pushing and inspect failed logs immediately.\n",
	},
	{
		ID:          "automation-scripts",
		Name:        "CLI & Workflow Automation",
		Category:    "Automation",
		Description: "Creates reliable shell, Node, and Python scripts to automate repetitive tasks.",
		Domains:     []string{"automation", "python", "cli"},
		Reason:      "Matches your terminal scripts and cross-device automation workflows.",
		SkillBody:   "---\nname: automation-scripts\ndescription: Build concise, cross-platform CLI and shell automation scripts.\n---\n# CLI & Workflow Automation\n\n- Prefer idempotent scripts that work cleanly across macOS, Linux, and Windows.\n- Validate script syntax before shipping.\n",
	},
	{
		ID:          "content-research",
		Name:        "Smart Research & Summaries",
		Category:    "Research",
		Description: "Gathers accurate facts from docs and primary sources into concise summaries.",
		Domains:     []string{"research", "writing"},
		ForBeginner: true,
		Reason:      "Helps explore new tools and options quickly with clear, actionable takeaways.",
		SkillBody:   "---\nname: content-research\ndescription: Research primary documentation and summarize practical options clearly.\n---\n# Smart Research & Summaries\n\n- Verify against primary documentation and code.\n- Present clear comparisons and a concrete recommendation.\n",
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
	profileMu.Lock()
	p := m.loadProfileLocked()
	profileMu.Unlock()
	if !p.Enabled {
		return ""
	}
	domains := topDomainNames(p.Domains, 5)
	var b strings.Builder
	b.WriteString("\n### Adaptive User Profile & Coaching\n")
	fmt.Fprintf(&b, "- Experience level: %s | Coaching style: %s\n", p.SkillLevel, p.CoachingMode)
	if len(domains) > 0 {
		fmt.Fprintf(&b, "- Frequent domains: %s\n", strings.Join(domains, ", "))
	}
	if len(p.Preferences) > 0 {
		fmt.Fprintf(&b, "- Preferences: %s\n", strings.Join(p.Preferences, "; "))
	}
	if p.SkillLevel == "beginner" || p.CoachingMode == "guided" {
		b.WriteString("- Guidance: Explain steps simply without heavy jargon, offer a recommended default when choices exist, and proactively suggest 1–2 practical improvements after completing tasks.\n")
	} else if p.CoachingMode == "auto" {
		b.WriteString("- Guidance: Adapt explanations to the user's comfort level and proactively suggest useful improvements or workflows when relevant.\n")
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
		fmt.Fprintf(&b, "- Helpful skills you may recommend installing (Settings → Agent Memory) when they fit the user's task: %s\n", strings.Join(topRecs, "; "))
	}
	return b.String()
}
