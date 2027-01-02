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
)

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
	RawTokens   int // measured SKILL.md token estimate (~bytes/4)
	MicroTokens int // approximate distilled summary tokens
	Summary     string
	Keywords    []string
	UseLocalUI  bool
}

var catalog = []Playbook{
	{
		ID:          "ponytail",
		Category:    "coding",
		RawTokens:   904,
		MicroTokens: 72,
		Summary:     "Make the smallest complete change using existing helpers/stdlib first; skip unrequested abstractions/features; check callers & edge cases; leave one focused test for non-trivial logic; note skipped checks/risks.",
		Keywords:    []string{"code", "fix", "edit", "implement", "refactor", "clean", "simple", "minimal", "function", "class", "api", "endpoint", "dependency", "كود", "تعديل", "ميزة", "دالة", "تنظيف", "تبسيط", "اضافة", "إضافة"},
	},
	{
		ID:          "systematic-debugging",
		Category:    "debugging",
		RawTokens:   2384,
		MicroTokens: 82,
		Summary:     "Reproduce and inspect exact logs/errors first; trace root cause across callers before editing; apply one minimal fix at the shared source; verify with fresh test/build output.",
		Keywords:    []string{"bug", "error", "crash", "fail", "broken", "exception", "stacktrace", "debug", "slow", "freeze", "hang", "issue", "not working", "خطأ", "مشكلة", "عطل", "انهيار", "فشل", "لا يعمل", "تصليح", "بطيء", "معلق"},
	},
	{
		ID:          "test-driven-development",
		Category:    "testing",
		RawTokens:   2394,
		MicroTokens: 70,
		Summary:     "Write the smallest failing test for the requested behavior/bug first, confirm it fails for the right reason, implement the minimum fix to pass, then tidy without changing behavior.",
		Keywords:    []string{"test", "unit test", "tdd", "regression", "assert", "spec", "junit", "vitest", "pytest", "go test", "اختبار", "تست", "فحص"},
	},
	{
		ID:          "verification-before-completion",
		Category:    "release",
		RawTokens:   911,
		MicroTokens: 66,
		Summary:     "Never claim fixed, passing, or released without fresh command/CI output confirming the result; report exact failures or untested surfaces honestly.",
		Keywords:    []string{"deploy", "release", "publish", "ship", "push", "ci", "apk", "build", "merge", "verify", "done", "رفع", "ارفع", "نشر", "اصدار", "إصدار", "بناء", "تحقق", "جاهز"},
	},
	{
		ID:          "ui-ux-pro-max",
		Category:    "ui-ux",
		RawTokens:   4682,
		MicroTokens: 96,
		UseLocalUI:  true,
		Summary:     "Start from product mode & task density; enforce 4.5:1 contrast, 44-48px/dp touch targets, semantic tokens, keyboard focus rings, RTL-safe logical spacing, and responsive/mobile-first breakpoints.",
		Keywords:    []string{"ui", "ux", "design", "layout", "theme", "color", "palette", "font", "typography", "screen", "page", "component", "dashboard", "mobile", "desktop", "rtl", "arabic", "dark mode", "light mode", "واجهة", "تصميم", "الوان", "ألوان", "خط", "شاشة", "صفحة", "ثيم", "داكن", "فاتح", "موبايل", "ديسكتوب", "تجربة المستخدم", "تنسيق"},
	},
	{
		ID:          "impeccable",
		Category:    "ui-ux",
		RawTokens:   2088,
		MicroTokens: 92,
		Summary:     "Operate-mode craft floor: tight groups, clear hierarchy (more space above headings), single elevation (border OR shadow), no nested cards, tabular numerals on stats, crisp hover/focus/loading/empty/error states, reduced-motion respected.",
		Keywords:    []string{"polish", "redesign", "critique", "audit", "spacing", "hierarchy", "contrast", "clutter", "simplify", "card", "drawer", "toolbar", "button", "sheet", "modal", "css", "compose", "راحة", "احترافي", "تحسين", "تلميع", "زحمة", "بسيط", "هيكلة الواجهة", "إعادة تصميم", "اعادة تصميم", "بطاقة", "زر", "شريط"},
	},
	{
		ID:          "brainstorming",
		Category:    "planning",
		RawTokens:   4426,
		MicroTokens: 82,
		Summary:     "Inspect existing code first; clarify only unknowns that change the build; present 2-3 concrete options with trade-offs and one clear recommendation before implementing large changes.",
		Keywords:    []string{"idea", "brainstorm", "proposal", "feature", "new app", "should we", "options", "approach", "فكرة", "اقتراح", "خيارات", "كيف نعمل", "ازاي", "مشروع جديد", "ابدأ", "ابدء"},
	},
	{
		ID:          "writing-plans",
		Category:    "planning",
		RawTokens:   2576,
		MicroTokens: 76,
		Summary:     "Split multi-step work into independently verifiable phases with exact files, minimal diffs, verification checks, token/time estimate, and explicit rollback or re-plan triggers.",
		Keywords:    []string{"plan", "roadmap", "steps", "milestone", "phase", "migration", "خطة", "مراحل", "خطوات", "تنظيم", "جدول"},
	},
	{
		ID:          "grilling",
		Category:    "planning",
		RawTokens:   480,
		MicroTokens: 64,
		Summary:     "Look up facts in the repo yourself; ask only unresolved design decisions in concise numbered rounds with a recommended default for each.",
		Keywords:    []string{"grill", "stress test", "challenge", "interview", "edge case", "استجوب", "اختبر الفكرة", "اسألني", "ناقشني"},
	},
	{
		ID:          "codebase-design",
		Category:    "architecture",
		RawTokens:   1611,
		MicroTokens: 82,
		Summary:     "Prefer deep modules: small testable interface hiding substantial logic behind one clean seam; inject dependencies for testability; apply the deletion test to eliminate shallow pass-through wrappers.",
		Keywords:    []string{"architect", "architecture", "module", "interface", "seam", "refactor", "restructure", "decouple", "clean up", "هيكلة", "هيكل", "معمارية", "اعادة هيكلة", "إعادة هيكلة", "تنظيم الكود", "تقسيم", "فصل"},
	},
	{
		ID:          "improve-codebase-architecture",
		Category:    "architecture",
		RawTokens:   1493,
		MicroTokens: 76,
		Summary:     "Focus on recently changed hotspots first; identify shallow modules, duplicate logic, or leaking seams; propose consolidating changes that maximize locality and leverage.",
		Keywords:    []string{"hotspot", "tech debt", "cleanup", "simplify codebase", "deepen", "bloat", "تضخم", "ديون تقنية", "تطوير البنية", "شامل", "مشروع كامل"},
	},
	{
		ID:          "requesting-code-review",
		Category:    "review",
		RawTokens:   630,
		MicroTokens: 68,
		Summary:     "Review diffs for correctness, security, edge cases, unused code, broken callers, and regressions; cite exact file paths/lines and distinguish blockers from nits.",
		Keywords:    []string{"review", "pr", "pull request", "diff", "audit code", "check code", "مراجعة", "راجع", "فحص الكود", "تقييم"},
	},
	{
		ID:          "archify",
		Category:    "diagrams",
		RawTokens:   5086,
		MicroTokens: 78,
		Summary:     "Map real repo evidence (files, roles, key guards/failure paths, outcomes) into clean architecture/workflow/sequence diagrams or standalone interactive HTML; keep labels crisp and uncluttered.",
		Keywords:    []string{"diagram", "flowchart", "sequence", "erd", "visualize", "map repo", "architecture diagram", "mermaid", "archify", "مخطط", "رسم", "خريطة", "توضيح بصري", "تدفق"},
	},
	{
		ID:          "find-skills",
		Category:    "discovery",
		RawTokens:   1641,
		MicroTokens: 62,
		Summary:     "Search reputable, non-overlapping skills before adding anything new; reject duplicates or heavy bloat and keep one canonical skill per job.",
		Keywords:    []string{"skill", "plugin", "extension", "capability", "install skill", "find skill", "مهارة", "مهارات", "اضافة مهارة", "إضافة مهارة", "بلاجن"},
	},
	{
		ID:          "handoff",
		Category:    "workflow",
		RawTokens:   284,
		MicroTokens: 58,
		Summary:     "Summarize goal, completed commits/files, verified checks, open risks, and the exact next command/step so a fresh chat can resume without re-reading history.",
		Keywords:    []string{"handoff", "hand off", "new chat", "summary", "context full", "تسليم", "ملخص", "شات جديد", "استكمال"},
	},
	{
		ID:          "research",
		Category:    "research",
		RawTokens:   208,
		MicroTokens: 58,
		Summary:     "Verify claims against primary docs or source code first; compare trade-offs concisely and give one concrete recommendation.",
		Keywords:    []string{"research", "compare", "benchmark", "docs", "primary source", "best practice", "بحث", "مقارنة", "توثيق", "أفضل طريقة"},
	},
	{
		ID:          "agent-team",
		Category:    "workflow",
		RawTokens:   647,
		MicroTokens: 62,
		Summary:     "Avoid needless parallel agents to save quota; split work across specialist roles only when tasks are genuinely large, independent, or high-risk.",
		Keywords:    []string{"team", "agents", "parallel", "delegate", "orchestrate", "فريق", "وكلاء", "توزيع مهام"},
	},
}

func CatalogSize() int { return len(catalog) }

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

func classifyIntent(message, mode string, installed, disabled map[string]bool) (string, []Playbook) {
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
		if !installed[pb.ID] || disabled[pb.ID] {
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
		return hits[i].pb.MicroTokens < hits[j].pb.MicroTokens
	})

	maxSkills := 2
	if mode == ModePro {
		maxSkills = 3
	}
	var chosen []Playbook
	seen := map[string]bool{}
	for _, h := range hits {
		if len(chosen) >= maxSkills {
			break
		}
		chosen = append(chosen, h.pb)
		seen[h.pb.ID] = true
	}

	// Pair ponytail with coding/debugging/architecture tasks when available and room permits.
	if len(chosen) > 0 && len(chosen) < maxSkills && installed["ponytail"] && !disabled["ponytail"] && !seen["ponytail"] {
		cat := chosen[0].Category
		if cat == "debugging" || cat == "architecture" || cat == "testing" || cat == "review" {
			chosen = append(chosen, playbookByID("ponytail"))
		}
	}
	// Pro fallback keeps ponytail active on general non-quick prompts.
	if len(chosen) == 0 && mode == ModePro && !isQuickPrompt(message) && installed["ponytail"] && !disabled["ponytail"] {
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
