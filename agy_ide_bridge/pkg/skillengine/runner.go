package skillengine

import (
	"context"
	"os"
	"os/exec"
	"path/filepath"
	"strings"
	"time"
)

const (
	localScriptTimeout = 2500 * time.Millisecond
	maxLocalUXChars    = 480
	maxUICacheEntries  = 64
)

// CommandRunner is the seam for executing local helper scripts (replaced in unit tests).
type CommandRunner func(ctx context.Context, name string, args ...string) ([]byte, error)

func defaultCommandRunner(ctx context.Context, name string, args ...string) ([]byte, error) {
	return exec.CommandContext(ctx, name, args...).Output()
}

var uiQueryTerms = []struct {
	needle string
	term   string
}{
	{"arabic", "arabic rtl"},
	{"rtl", "arabic rtl"},
	{"عرب", "arabic rtl"},
	{"dashboard", "dashboard"},
	{"لوحة", "dashboard"},
	{"drawer", "drawer navigation"},
	{"قائمة", "drawer navigation"},
	{"settings", "settings form"},
	{"إعدادات", "settings form"},
	{"اعدادات", "settings form"},
	{"toolbar", "compact toolbar"},
	{"شريط", "compact toolbar"},
	{"chip", "compact chip"},
	{"modal", "dialog modal"},
	{"dark", "dark mode"},
	{"داكن", "dark mode"},
	{"mobile", "mobile touch"},
	{"موبايل", "mobile touch"},
	{"android", "mobile touch"},
	{"اندرويد", "mobile touch"},
	{"layout", "layout spacing"},
	{"تنسيق", "layout spacing"},
	{"card", "card hierarchy"},
	{"بطاقة", "card hierarchy"},
	{"button", "button focus"},
	{"زر", "button focus"},
	{"theme", "color contrast"},
	{"الوان", "color contrast"},
	{"ألوان", "color contrast"},
	{"font", "typography readability"},
	{"خط", "typography readability"},
}

func buildCompactUIQuery(message string) string {
	lower := strings.ToLower(message)
	seen := map[string]bool{}
	var parts []string
	for _, item := range uiQueryTerms {
		if strings.Contains(lower, item.needle) && !seen[item.term] {
			seen[item.term] = true
			parts = append(parts, item.term)
			if len(parts) >= 2 {
				break
			}
		}
	}
	if len(parts) == 0 {
		return "progressive disclosure compact"
	}
	return strings.Join(parts, " ")
}

func extractConciseUXGuidance(raw string) string {
	var items []string
	var curIssue, curDo string
	flush := func() {
		if curIssue != "" && curDo != "" {
			items = append(items, "- "+curIssue+": "+curDo)
		} else if curDo != "" {
			items = append(items, "- "+curDo)
		}
		curIssue, curDo = "", ""
	}
	for _, line := range strings.Split(strings.ReplaceAll(raw, "\r\n", "\n"), "\n") {
		t := strings.TrimSpace(line)
		switch {
		case strings.HasPrefix(t, "### Result"):
			flush()
		case strings.HasPrefix(t, "- **Issue:**"):
			curIssue = strings.TrimSpace(strings.TrimPrefix(t, "- **Issue:**"))
		case strings.HasPrefix(t, "- **Do:**"):
			curDo = strings.TrimSpace(strings.TrimPrefix(t, "- **Do:**"))
		}
		if len(items) >= 3 {
			break
		}
	}
	if len(items) < 3 {
		flush()
	}
	if len(items) == 0 {
		return ""
	}
	out := strings.Join(items, "\n")
	runes := []rune(out)
	if len(runes) > maxLocalUXChars {
		out = strings.TrimSpace(string(runes[:maxLocalUXChars])) + "…"
	}
	return out
}

func findPythonBinary() string {
	for _, cand := range []string{"python3", "python"} {
		if p, err := exec.LookPath(cand); err == nil && p != "" {
			return p
		}
	}
	return ""
}

func (e *Engine) localUIGuidance(message string) string {
	script := filepath.Join(e.home, ".agents", "skills", "ui-ux-pro-max", "scripts", "search.py")
	if fi, err := os.Stat(script); err != nil || fi.IsDir() {
		return ""
	}
	query := buildCompactUIQuery(message)

	e.mu.Lock()
	if cached, ok := e.uiCache[query]; ok {
		e.mu.Unlock()
		return cached
	}
	runner := e.runner
	e.mu.Unlock()

	if runner == nil {
		return ""
	}
	py := e.pythonBin
	if py == "" {
		py = findPythonBinary()
	}
	if py == "" {
		return ""
	}
	ctx, cancel := context.WithTimeout(context.Background(), localScriptTimeout)
	defer cancel()
	out, err := runner(ctx, py, script, query, "--domain", "ux", "-n", "3")
	if err != nil {
		return ""
	}
	concise := extractConciseUXGuidance(string(out))
	if concise == "" {
		return ""
	}
	e.mu.Lock()
	if len(e.uiCache) >= maxUICacheEntries {
		e.uiCache = map[string]string{}
	}
	e.uiCache[query] = concise
	e.mu.Unlock()
	return concise
}
