package skillengine

import (
	"sort"
	"strings"
	"unicode"
)

const (
	ModeAuto  = "auto"
	ModeSaver = "saver"
	ModePro   = "pro"

	TierCore = 0
	TierTask = 1
	TierDeep = 2
)

// TierSummary reports built-in skill counts for one progressive tier.
type TierSummary struct {
	Tier      int      `json:"tier"`
	Label     string   `json:"label"`
	Installed int      `json:"installed"`
	Total     int      `json:"total"`
	Skills    []string `json:"skills"`
}

func tierLabel(tier int) string {
	switch tier {
	case TierCore:
		return "L0 · Core"
	case TierTask:
		return "L1 · Task"
	default:
		return "L2 · Deep"
	}
}

// NormalizeMode validates a mode string and falls back to auto when empty or unrecognized.
func NormalizeMode(m string) string {
	switch strings.ToLower(strings.TrimSpace(m)) {
	case ModeSaver:
		return ModeSaver
	case ModePro:
		return ModePro
	case ModeAuto:
		return ModeAuto
	default:
		return ""
	}
}

// Playbook is a compact, model-agnostic operational card distilled from a full SKILL.md.
type Playbook struct {
	ID          string
	Category    string
	Tier        int
	RawTokens   int // measured SKILL.md token estimate (~bytes/4)
	MicroTokens int // approximate distilled summary tokens
	ShortRule   string
	Summary     string
	Keywords    []string
	UseLocalUI  bool
}

var catalog = []Playbook{
	{
		ID:          "ponytail",
		Category:    "coding",
		Tier:        TierCore,
		RawTokens:   904,
		MicroTokens: 72,
		ShortRule:   "Smallest complete change using existing code/stdlib; skip bloat; check callers & note risks.",
		Summary:     "Make the smallest complete change using existing helpers/stdlib first; skip unrequested abstractions/features; check callers & edge cases; leave one focused test for non-trivial logic; note skipped checks/risks.",
		Keywords:    []string{"code", "fix", "edit", "implement", "refactor", "clean", "simple", "minimal", "function", "class", "api", "endpoint", "dependency", "كود", "تعديل", "ميزة", "دالة", "تنظيف", "تبسيط", "اضافة", "إضافة"},
	},
	{
		ID:          "caveman",
		Category:    "communication",
		Tier:        TierCore,
		RawTokens:   1120,
		MicroTokens: 48,
		ShortRule:   "Answer first; drop filler/ceremony; keep user's language and code/paths/errors verbatim.",
		Summary:     "Terse caveman style: answer first, zero greetings/hedging/fluff; keep user's language; keep code, commands, paths, numbers, and error lines verbatim; clarity beats compression.",
		Keywords:    []string{"caveman", "ultracave", "terse", "brief", "concise", "less tokens", "save tokens", "مختصر", "باختصار", "بدون حشو", "توفير التوكنات", "وفر توكنات"},
	},
	{
		ID:          "systematic-debugging",
		Category:    "debugging",
		Tier:        TierTask,
		RawTokens:   2384,
		MicroTokens: 82,
		ShortRule:   "Check exact logs first; find root cause across callers; apply one minimal fix & verify.",
		Summary:     "Reproduce and inspect exact logs/errors first; trace root cause across callers before editing; apply one minimal fix at the shared source; verify with fresh test/build output.",
		Keywords:    []string{"bug", "error", "crash", "fail", "broken", "exception", "stacktrace", "debug", "slow", "freeze", "hang", "issue", "not working", "خطأ", "مشكلة", "عطل", "انهيار", "فشل", "لا يعمل", "تصليح", "بطيء", "معلق"},
	},
	{
		ID:          "test-driven-development",
		Category:    "testing",
		Tier:        TierTask,
		RawTokens:   2394,
		MicroTokens: 70,
		ShortRule:   "Write a failing test first, implement minimum code to pass, then tidy cleanly.",
		Summary:     "Write the smallest failing test for the requested behavior/bug first, confirm it fails for the right reason, implement the minimum fix to pass, then tidy without changing behavior.",
		Keywords:    []string{"test", "unit test", "tdd", "regression", "assert", "spec", "junit", "vitest", "pytest", "go test", "اختبار", "تست", "فحص"},
	},
	{
		ID:          "verification-before-completion",
		Category:    "release",
		Tier:        TierCore,
		RawTokens:   911,
		MicroTokens: 66,
		ShortRule:   "Verify with fresh command/CI output before claiming done; report untested gaps honestly.",
		Summary:     "Never claim fixed, passing, or released without fresh command/CI output confirming the result; report exact failures or untested surfaces honestly.",
		Keywords:    []string{"deploy", "release", "publish", "ship", "push", "ci", "apk", "build", "merge", "verify", "done", "رفع", "ارفع", "نشر", "اصدار", "إصدار", "بناء", "تحقق", "جاهز"},
	},
	{
		ID:          "ui-ux-pro-max",
		Category:    "ui-ux",
		Tier:        TierTask,
		RawTokens:   4682,
		MicroTokens: 96,
		UseLocalUI:  true,
		ShortRule:   "Use semantic tokens, 4.5:1 contrast, 44-48px/dp targets, focus rings & RTL-safe layout.",
		Summary:     "Start from product mode & task density; enforce 4.5:1 contrast, 44-48px/dp touch targets, semantic tokens, keyboard focus rings, RTL-safe logical spacing, and responsive/mobile-first breakpoints.",
		Keywords:    []string{"ui", "ux", "design", "layout", "theme", "color", "palette", "font", "typography", "screen", "page", "component", "dashboard", "mobile", "desktop", "rtl", "arabic", "dark mode", "light mode", "واجهة", "تصميم", "الوان", "ألوان", "خط", "شاشة", "صفحة", "ثيم", "داكن", "فاتح", "موبايل", "ديسكتوب", "تجربة المستخدم", "تنسيق"},
	},
	{
		ID:          "impeccable",
		Category:    "ui-ux",
		Tier:        TierTask,
		RawTokens:   2088,
		MicroTokens: 92,
		ShortRule:   "Clear hierarchy, border OR shadow (no nested cards), tabular numbers & crisp UI states.",
		Summary:     "Operate-mode craft floor: tight groups, clear hierarchy (more space above headings), single elevation (border OR shadow), no nested cards, tabular numerals on stats, crisp hover/focus/loading/empty/error states, reduced-motion respected.",
		Keywords:    []string{"polish", "redesign", "critique", "audit", "spacing", "hierarchy", "contrast", "clutter", "simplify", "card", "drawer", "toolbar", "button", "sheet", "modal", "css", "compose", "راحة", "احترافي", "تحسين", "تلميع", "زحمة", "بسيط", "هيكلة الواجهة", "إعادة تصميم", "اعادة تصميم", "بطاقة", "زر", "شريط"},
	},
	{
		ID:          "brainstorming",
		Category:    "planning",
		Tier:        TierTask,
		RawTokens:   4426,
		MicroTokens: 82,
		ShortRule:   "Check existing code; clarify key unknowns; offer 2-3 options with one recommendation.",
		Summary:     "Inspect existing code first; clarify only unknowns that change the build; present 2-3 concrete options with trade-offs and one clear recommendation before implementing large changes.",
		Keywords:    []string{"idea", "brainstorm", "proposal", "feature", "new app", "should we", "options", "approach", "فكرة", "اقتراح", "خيارات", "كيف نعمل", "ازاي", "مشروع جديد", "ابدأ", "ابدء"},
	},
	{
		ID:          "writing-plans",
		Category:    "planning",
		Tier:        TierTask,
		RawTokens:   2576,
		MicroTokens: 76,
		ShortRule:   "Break work into small verifiable phases with exact files, checks & rollback notes.",
		Summary:     "Split multi-step work into independently verifiable phases with exact files, minimal diffs, verification checks, token/time estimate, and explicit rollback or re-plan triggers.",
		Keywords:    []string{"plan", "roadmap", "steps", "milestone", "phase", "migration", "خطة", "مراحل", "خطوات", "تنظيم", "جدول"},
	},
	{
		ID:          "grilling",
		Category:    "planning",
		Tier:        TierDeep,
		RawTokens:   480,
		MicroTokens: 64,
		ShortRule:   "Check repo facts first; ask only unresolved design choices with a recommended default.",
		Summary:     "Look up facts in the repo yourself; ask only unresolved design decisions in concise numbered rounds with a recommended default for each.",
		Keywords:    []string{"grill", "stress test", "challenge", "interview", "edge case", "استجوب", "اختبر الفكرة", "اسألني", "ناقشني"},
	},
	{
		ID:          "codebase-design",
		Category:    "architecture",
		Tier:        TierDeep,
		RawTokens:   1611,
		MicroTokens: 82,
		ShortRule:   "Favor deep modules with small testable seams; delete shallow pass-through wrappers.",
		Summary:     "Prefer deep modules: small testable interface hiding substantial logic behind one clean seam; inject dependencies for testability; apply the deletion test to eliminate shallow pass-through wrappers.",
		Keywords:    []string{"architect", "architecture", "module", "interface", "seam", "refactor", "restructure", "decouple", "clean up", "هيكلة", "هيكل", "معمارية", "اعادة هيكلة", "إعادة هيكلة", "تنظيم الكود", "تقسيم", "فصل"},
	},
	{
		ID:          "improve-codebase-architecture",
		Category:    "architecture",
		Tier:        TierDeep,
		RawTokens:   1493,
		MicroTokens: 76,
		ShortRule:   "Target recent hotspots; merge shallow or duplicate logic behind one cleaner seam.",
		Summary:     "Focus on recently changed hotspots first; identify shallow modules, duplicate logic, or leaking seams; propose consolidating changes that maximize locality and leverage.",
		Keywords:    []string{"hotspot", "tech debt", "cleanup", "simplify codebase", "deepen", "bloat", "تضخم", "ديون تقنية", "تطوير البنية", "شامل", "مشروع كامل"},
	},
	{
		ID:          "requesting-code-review",
		Category:    "review",
		Tier:        TierTask,
		RawTokens:   630,
		MicroTokens: 68,
		ShortRule:   "Review diffs for bugs, security, edge cases & regressions with exact file/line cites.",
		Summary:     "Review diffs for correctness, security, edge cases, unused code, broken callers, and regressions; cite exact file paths/lines and distinguish blockers from nits.",
		Keywords:    []string{"review", "pr", "pull request", "diff", "audit code", "check code", "مراجعة", "راجع", "فحص الكود", "تقييم"},
	},
	{
		ID:          "archify",
		Category:    "diagrams",
		Tier:        TierDeep,
		RawTokens:   5086,
		MicroTokens: 78,
		ShortRule:   "Turn repo-verified roles, guards & flows into crisp diagrams with clean labels.",
		Summary:     "Map real repo evidence (files, roles, key guards/failure paths, outcomes) into clean architecture/workflow/sequence diagrams or standalone interactive HTML; keep labels crisp and uncluttered.",
		Keywords:    []string{"diagram", "flowchart", "sequence", "erd", "visualize", "map repo", "architecture diagram", "mermaid", "archify", "مخطط", "رسم", "خريطة", "توضيح بصري", "تدفق"},
	},
	{
		ID:          "find-skills",
		Category:    "discovery",
		Tier:        TierTask,
		RawTokens:   1641,
		MicroTokens: 62,
		ShortRule:   "Prefer reputable, non-overlapping skills; keep one canonical skill per job.",
		Summary:     "Search reputable, non-overlapping skills before adding anything new; reject duplicates or heavy bloat and keep one canonical skill per job.",
		Keywords:    []string{"skill", "plugin", "extension", "capability", "install skill", "find skill", "مهارة", "مهارات", "اضافة مهارة", "إضافة مهارة", "بلاجن"},
	},
	{
		ID:          "handoff",
		Category:    "workflow",
		Tier:        TierTask,
		RawTokens:   284,
		MicroTokens: 58,
		ShortRule:   "Summarize goal, commits/files, checks, risks & exact next step for a fresh chat.",
		Summary:     "Summarize goal, completed commits/files, verified checks, open risks, and the exact next command/step so a fresh chat can resume without re-reading history.",
		Keywords:    []string{"handoff", "hand off", "new chat", "summary", "context full", "تسليم", "ملخص", "شات جديد", "استكمال"},
	},
	{
		ID:          "research",
		Category:    "research",
		Tier:        TierTask,
		RawTokens:   208,
		MicroTokens: 58,
		ShortRule:   "Check primary docs/source first; compare trade-offs briefly & recommend one option.",
		Summary:     "Verify claims against primary docs or source code first; compare trade-offs concisely and give one concrete recommendation.",
		Keywords:    []string{"research", "compare", "benchmark", "docs", "primary source", "best practice", "بحث", "مقارنة", "توثيق", "أفضل طريقة"},
	},
	{
		ID:          "agent-team",
		Category:    "workflow",
		Tier:        TierDeep,
		RawTokens:   647,
		MicroTokens: 62,
		ShortRule:   "Skip needless parallel agents; delegate only for large, independent, or risky work.",
		Summary:     "Avoid needless parallel agents to save quota; split work across specialist roles only when tasks are genuinely large, independent, or high-risk.",
		Keywords:    []string{"team", "agents", "parallel", "delegate", "orchestrate", "فريق", "وكلاء", "توزيع مهام"},
	},
}

func CatalogSize() int { return len(catalog) }

// TierSummaries groups catalog playbooks into progressive tiers (L0 Core, L1 Task, L2 Deep).
func TierSummaries(installed map[string]bool) []TierSummary {
	out := make([]TierSummary, 3)
	for t := TierCore; t <= TierDeep; t++ {
		out[t] = TierSummary{Tier: t, Label: tierLabel(t), Skills: []string{}}
	}
	for _, pb := range catalog {
		if pb.Tier < TierCore || pb.Tier > TierDeep {
			continue
		}
		out[pb.Tier].Total++
		out[pb.Tier].Skills = append(out[pb.Tier].Skills, pb.ID)
		if installed[pb.ID] {
			out[pb.Tier].Installed++
		}
	}
	return out
}

var nonQuickKeywords = []string{
	"fix", "bug", "error", "crash", "ui", "ux", "design", "refactor", "architect", "plan", "build",
	"release", "deploy", "review", "test", "diagram", "skill", "code", "screen", "layout", "theme",
	"تصميم", "واجهة", "خطأ", "مشكلة", "تصليح", "خطة", "هيكلة", "هيكل", "بناء", "رفع", "ارفع",
	"نشر", "مراجعة", "اختبار", "مخطط", "مهارة", "تعديل", "تطوير", "تحسين", "إعادة", "اعادة", "كود",
}

func isQuickPrompt(msg string) bool {
	trimmed := strings.TrimSpace(msg)
	if trimmed == "" {
		return true
	}
	if len([]rune(trimmed)) > 80 {
		return false
	}
	lower := strings.ToLower(trimmed)
	for _, kw := range nonQuickKeywords {
		if strings.Contains(lower, kw) {
			return false
		}
	}
	words := strings.FieldsFunc(lower, func(r rune) bool {
		return !unicode.IsLetter(r) && !unicode.IsDigit(r)
	})
	return len(words) <= 6
}

func classifyIntent(message, mode string, turn int, installed, disabled, exclude map[string]bool) (string, []Playbook) {
	if mode == ModeSaver {
		return "saver", nil
	}
	if mode == ModeAuto && isQuickPrompt(message) {
		return "quick", nil
	}
	lower := strings.ToLower(strings.TrimSpace(message))
	type scored struct {
		pb    Playbook
		score int
	}
	var hits []scored
	for _, pb := range catalog {
		if !installed[pb.ID] || disabled[pb.ID] || exclude[pb.ID] {
			continue
		}
		score := 0
		for _, kw := range pb.Keywords {
			if strings.Contains(lower, kw) {
				if strings.Contains(kw, " ") {
					score += 4
				} else if len([]rune(kw)) >= 5 {
					score += 3
				} else {
					score += 2
				}
			}
		}
		if score > 0 {
			hits = append(hits, scored{pb: pb, score: score})
		}
	}
	sort.SliceStable(hits, func(i, j int) bool {
		if hits[i].score != hits[j].score {
			return hits[i].score > hits[j].score
		}
		if hits[i].pb.Tier != hits[j].pb.Tier {
			return hits[i].pb.Tier < hits[j].pb.Tier
		}
		return hits[i].pb.MicroTokens < hits[j].pb.MicroTokens
	})

	maxSkills := 2
	if mode == ModePro {
		maxSkills = 3
	}
	if turn == 1 {
		if mode == ModeAuto {
			maxSkills = 1
		} else if mode == ModePro {
			maxSkills = 2
		}
	}

	var chosen []Playbook
	seen := map[string]bool{}
	if turn == 1 && mode == ModeAuto && len(hits) > 0 {
		// Prefer L0/L1 on Turn 1; allow L2 only when it is the top direct match (score >= 3).
		pick := hits[0]
		if pick.pb.Tier == TierDeep && pick.score < 3 {
			found := false
			for _, h := range hits[1:] {
				if h.pb.Tier <= TierTask {
					pick = h
					found = true
					break
				}
			}
			if !found {
				return "general", nil
			}
		}
		chosen = append(chosen, pick.pb)
		seen[pick.pb.ID] = true
	} else {
		for _, h := range hits {
			if len(chosen) >= maxSkills {
				break
			}
			chosen = append(chosen, h.pb)
			seen[h.pb.ID] = true
		}
	}

	// Pair ponytail with coding/debugging/architecture tasks when available and room permits (skip on Turn 1 Auto).
	if !(turn == 1 && mode == ModeAuto) && len(chosen) > 0 && len(chosen) < maxSkills && installed["ponytail"] && !disabled["ponytail"] && !exclude["ponytail"] && !seen["ponytail"] {
		cat := chosen[0].Category
		if cat == "debugging" || cat == "architecture" || cat == "testing" || cat == "review" {
			chosen = append(chosen, playbookByID("ponytail"))
		}
	}
	// Pro fallback keeps ponytail active on general non-quick prompts (legacy turn == 0 or Turn 1).
	if len(chosen) == 0 && mode == ModePro && turn <= 1 && !isQuickPrompt(message) && installed["ponytail"] && !disabled["ponytail"] && !exclude["ponytail"] {
		chosen = append(chosen, playbookByID("ponytail"))
	}

	intent := "general"
	if len(chosen) > 0 {
		intent = chosen[0].Category
	}
	return intent, chosen
}

func playbookByID(id string) Playbook {
	for _, pb := range catalog {
		if pb.ID == id {
			return pb
		}
	}
	return Playbook{}
}
