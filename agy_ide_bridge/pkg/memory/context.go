package memory

import (
	"fmt"
	"path/filepath"
	"sort"
	"strings"
	"unicode"
)

const (
	defaultLimit        = 5
	quickTaskLimit      = 3
	maxLimit            = 50
	maxAlwaysText       = 2000 // characters of "always" memories put in full; the rest are listed as files
	quickAlwaysText     = 1200 // tighter cap for short/quick tasks
	maxGlobalAlwaysText = 900  // keep global preferences concise; reserve room for project-scoped context
)

// ContextRequest asks for the memory text of a chat's first message.
type ContextRequest struct {
	Project string `json:"project"` // the chat's project path ("" when it has none)
	Agent   string `json:"agent"`
	Message string `json:"message"` // what the user typed: ranks the memories
	Limit   int    `json:"limit"`   // how many memories to list besides the "always" ones
	History bool   `json:"history"` // chat history is on: tell the agent where past chats are
	Mode    string `json:"mode,omitempty"` // optional override: auto | saver | pro
}

// ContextResult is the text the app puts (hidden) in front of the message.
type ContextResult struct {
	Text           string   `json:"text"`
	Always         int      `json:"always"` // "always" memories included
	Listed         int      `json:"listed"` // memories listed by name
	More           int      `json:"more"`   // memories of this chat (global + project) not listed
	Mode           string   `json:"mode,omitempty"`
	MatchedSkills  []string `json:"matched_skills,omitempty"`
	SavedTokens    int      `json:"saved_tokens,omitempty"`
	InjectedTokens int      `json:"injected_tokens,omitempty"`
}

// Context builds the memory text for a chat's first message.
func (m *Manager) Context(req ContextRequest) ContextResult {
	project := normPath(req.Project)
	dir := projectDir(project)
	quick := isQuickTask(req.Message)

	var routed *SkillRouteResult
	mode := strings.ToLower(strings.TrimSpace(req.Mode))
	if m.SkillRouter != nil {
		r := m.SkillRouter(SkillRouteInput{
			Message:      req.Message,
			Agent:        req.Agent,
			Project:      project,
			ModeOverride: mode,
		})
		routed = &r
		if r.Mode != "" {
			mode = r.Mode
		}
	}
	saver := mode == "saver"

	limit := req.Limit
	if limit <= 0 {
		if quick || saver {
			limit = quickTaskLimit
		} else {
			limit = defaultLimit
		}
	}
	if saver && limit > 2 {
		limit = 2
	}
	if limit > maxLimit {
		limit = maxLimit
	}
	alwaysBudget := maxAlwaysText
	if quick {
		alwaysBudget = quickAlwaysText
	}
	if saver {
		alwaysBudget = 700
	}

	m.mu.Lock()
	all := m.allLocked()
	m.mu.Unlock()

	var always, passive []*Memory
	for _, mem := range all {
		if mem.Scope == ScopeProject && (dir == "" || mem.ProjectDir != dir) {
			continue // another project's
		}
		if mem.Mode == ModeAlways {
			always = append(always, mem)
		} else {
			passive = append(passive, mem)
		}
	}
	// "always": project-specific first (when inside a project), then global preferences, newest first in each
	sort.SliceStable(always, func(i, j int) bool {
		if always[i].Scope != always[j].Scope {
			return always[i].Scope == ScopeProject
		}
		return always[i].Updated > always[j].Updated
	})
	ranked := rankForProject(passive, req.Message, dir != "")
	listed := ranked
	if len(listed) > limit {
		listed = listed[:limit]
	}

	res := ContextResult{Listed: len(listed), More: len(ranked) - len(listed)}
	root := m.root
	var b strings.Builder
	b.WriteString("[Celia agent memory: shared across chats; not written by user.]\n\n")
	b.WriteString("## Agent memory\n")
	if dir != "" {
		fmt.Fprintf(&b, "Markdown files in %s/ (global/ = simple preferences, projects/%s/ = this project's memory). Read only when relevant; never edit directly—use a memory block.\n", root, dir)
	} else {
		fmt.Fprintf(&b, "Markdown files in %s/ (global/ = simple preferences). Read only when relevant; never edit directly—use a memory block.\n", root)
	}

	if len(always) > 0 {
		b.WriteString("\n### Always apply\n")
		used := 0
		globalUsed := 0
		var overflow []*Memory
		for _, mem := range always {
			if mem.Scope == ScopeGlobal && globalUsed+len(mem.Text) > maxGlobalAlwaysText && globalUsed > 0 {
				overflow = append(overflow, mem)
				continue
			}
			if used+len(mem.Text) > alwaysBudget && used > 0 {
				overflow = append(overflow, mem)
				continue
			}
			used += len(mem.Text)
			if mem.Scope == ScopeGlobal {
				globalUsed += len(mem.Text)
			}
			fmt.Fprintf(&b, "**%s**\n%s\n\n", mem.ID, mem.Text)
			res.Always++
		}
		if len(overflow) > 0 {
			b.WriteString("Also always apply (open these files):\n")
			for _, mem := range overflow {
				fmt.Fprintf(&b, "- %s: %s\n", mem.ID, oneLine(mem.Description))
			}
			res.Always += len(overflow)
		}
	}

	if len(listed) > 0 {
		if dir != "" {
			b.WriteString("\n### Project & relevant memory (open a file only if needed)\n")
		} else {
			b.WriteString("\n### Possibly relevant (open a file if it fits the user's request)\n")
		}
		for _, mem := range listed {
			fmt.Fprintf(&b, "- %s: %s (%s)\n", mem.ID, oneLine(mem.Description), day(mem.Updated))
		}
	}
	switch {
	case res.More > 0:
		fmt.Fprintf(&b, "%d more memories are not listed: %s/INDEX.md lists every memory; you can also search the folder.\n", res.More, root)
	case len(always) == 0 && len(listed) == 0:
		b.WriteString("\nNo memories saved yet.\n")
	}

	if req.History {
		hdir := dir
		if hdir == "" {
			hdir = noProjectDir
		}
		b.WriteString("\n### Past chats\n")
		fmt.Fprintf(&b, "In %s/history/ (this project's is %s/, with INDEX.md). Check only when needed; search this project first, or search all of history/ if broader.\n", root, hdir)
	}

	b.WriteString("\n### Saving a memory\n")
	b.WriteString("Keep `scope: global` for short general preferences only; save project facts/decisions with `scope: project`. Add:\n")
	b.WriteString("```" + BlockLang + "\nfile: name.md\nmode: passive\nscope: " + map[bool]string{true: "project", false: "global"}[dir != ""] + "\ndescription: one line\n---\nFact.\n```\n")
	b.WriteString("- `mode`: `always` (every chat) or `passive` (listed when relevant). Delete: `file` + `delete: true`.\n")
	b.WriteString("- Update existing filename instead of duplicating (read first). \"Remember…\"=save, \"Forget…\"=delete; a missing memory was removed on purpose—do not re-save unless asked.")
	if prof := m.ProfileContextSectionCompact(quick || saver); prof != "" {
		b.WriteString("\n")
		b.WriteString(prof)
	}
	if routed != nil {
		res.Mode = routed.Mode
		res.MatchedSkills = routed.Skills
		res.SavedTokens = routed.RawTokensAvoided
		res.InjectedTokens = routed.InjectedTokens
		if !saver && routed.Block != "" {
			b.WriteString("\n")
			b.WriteString(routed.Block)
		}
	} else if !saver {
		if skills := m.AutoSkillsContextSection(quick); skills != "" {
			b.WriteString("\n")
			b.WriteString(skills)
		}
	}
	res.Text = b.String()
	return res
}

// isQuickTask detects short, straightforward prompts so we spend fewer context tokens on them.
func isQuickTask(message string) bool {
	msg := strings.TrimSpace(message)
	if msg == "" {
		return false
	}
	if len([]rune(msg)) > 90 {
		return false
	}
	lower := strings.ToLower(msg)
	for _, kw := range []string{
		"refactor", "architect", "design", "migrate", "debug", "audit", "release", "deploy", "review", "plan", "build",
		"مراجعة", "تحديث", "بناء", "ارفع", "نشر", "إصدار", "خطة", "تصميم", "تحسين", "إعادة",
	} {
		if strings.Contains(lower, kw) {
			return false
		}
	}
	return len(tokens(msg)) <= 6
}

// rankForProject orders memories for a message. Inside a project, unrelated global passive memories
// (zero word match) are skipped so each project stays focused on its own memory and saves tokens.
func rankForProject(list []*Memory, message string, inProject bool) []*Memory {
	words := tokens(message)
	type scored struct {
		mem   *Memory
		score int
	}
	out := make([]scored, 0, len(list))
	for _, mem := range list {
		s := 0
		if len(words) > 0 {
			head := tokens(strings.TrimSuffix(mem.File, ".md") + " " + mem.Description)
			body := tokens(mem.Text)
			for w := range words {
				if head[w] {
					s += 3
				} else if body[w] {
					s++
				}
			}
		}
		if inProject && mem.Scope == ScopeGlobal && s == 0 {
			continue
		}
		out = append(out, scored{mem, s})
	}
	sort.SliceStable(out, func(i, j int) bool {
		a, b := out[i], out[j]
		if a.score != b.score {
			return a.score > b.score
		}
		if a.mem.Scope != b.mem.Scope {
			return a.mem.Scope == ScopeProject
		}
		return a.mem.Updated > b.mem.Updated
	})
	res := make([]*Memory, len(out))
	for i, s := range out {
		res[i] = s.mem
	}
	return res
}

// rank orders memories for a message: word matches first (in the name or description count more than in the text),
// this project's before global ones, then the newest.
func rank(list []*Memory, message string) []*Memory {
	return rankForProject(list, message, false)
}

// tokens: the distinct words of 3+ letters, lower case, without common words, roughly stemmed.
func tokens(s string) map[string]bool {
	out := map[string]bool{}
	for _, w := range strings.FieldsFunc(strings.ToLower(s), func(r rune) bool { return !unicode.IsLetter(r) && !unicode.IsDigit(r) }) {
		if len([]rune(w)) < 3 || stopWords[w] {
			continue
		}
		out[stem(w)] = true
	}
	return out
}

func stem(w string) string {
	if len(w) <= 5 {
		return w
	}
	for _, suf := range []string{"ing", "ies", "es", "ed", "s"} {
		if strings.HasSuffix(w, suf) && len(w)-len(suf) >= 4 {
			return strings.TrimSuffix(w, suf)
		}
	}
	return w
}

var stopWords = func() map[string]bool {
	m := map[string]bool{}
	for _, w := range strings.Fields(`the and for are but not you your yours with this that these those from have has had was were
		will would can could should shall may might must into onto about above below over under again then than them they
		their there here what when where which who whom why how all any both each few more most other some such only own
		same too very just also our ours its it's let lets i'm don't doesn't didn't can't won't please want need make
		made like use used using get got does did doing done been being now new one two out off yes okay thanks hey
		hello hii tell show give take see look way thing things something anything everything want wants`) {
		m[w] = true
	}
	return m
}()

// projectName is a project folder's readable name ("celia-3f9a1c2b" → "celia").
func projectName(dir, path string) string {
	if path != "" {
		return filepath.Base(path)
	}
	if i := strings.LastIndex(dir, "-"); i > 0 {
		return dir[:i]
	}
	return dir
}
