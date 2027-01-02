package tokenopt

import (
	"encoding/json"
	"fmt"
	"regexp"
	"sort"
	"strconv"
	"strings"
)

const (
	minCompressChars = 1800
	ccrMarker        = "[Celia CCR:"
)

var (
	ansiCSIRe = regexp.MustCompile(`\x1b\[[0-9;?]*[ -/]*[@-~]`)

	criticalTerms = []string{
		"error", "fatal", "panic", "fail", "exception", "traceback",
		"assertion", "cannot ", "undefined", "unresolved",
		"exit status", "exit code", "status 4", "status 5",
	}

	jsonCriticalTerms = []string{
		"error", "fatal", "fail", "exception", "warn", "panic", "denied", "timeout",
	}
)

// CompressResult describes the output of deterministic tool-output compression.
type CompressResult struct {
	Text            string
	OriginalChars   int
	CompressedChars int
	SavedTokens     int
	CCRID           string
	CCRPath         string
	Compressed      bool
}

// CompressToolOutput deterministically compresses oversized tool outputs while saving the original in CCRStore.
func CompressToolOutput(raw string, store *CCRStore) CompressResult {
	origLen := len(raw)
	if origLen < minCompressChars || strings.Contains(raw, ccrMarker) {
		return CompressResult{Text: raw, OriginalChars: origLen, CompressedChars: origLen}
	}

	cleaned := ansiCSIRe.ReplaceAllString(raw, "")
	trimmed := strings.TrimSpace(cleaned)
	var compressed string

	switch {
	case (strings.HasPrefix(trimmed, "[") || strings.HasPrefix(trimmed, "{")) && isJSONCompressed(trimmed, &compressed):
		// JSON SmartCrusher succeeded.
	case strings.HasPrefix(trimmed, "diff --git ") || strings.Contains(cleaned, "\ndiff --git "):
		compressed = compressDiff(cleaned)
	default:
		compressed = compressLogText(cleaned)
	}

	if compressed == "" || len(compressed)+160 >= origLen || (origLen-len(compressed)) < 400 {
		return CompressResult{Text: raw, OriginalChars: origLen, CompressedChars: origLen}
	}

	var id, path string
	if store != nil {
		id, path = store.Save(raw)
	}
	footer := fmt.Sprintf("\n%s compressed %d→%d chars; full original: %s]", ccrMarker, origLen, len(compressed), path)
	if path == "" {
		footer = fmt.Sprintf("\n%s compressed %d→%d chars]", ccrMarker, origLen, len(compressed))
	}
	finalText := compressed + footer
	saved := (origLen - len(finalText)) / 4
	if saved <= 0 {
		return CompressResult{Text: raw, OriginalChars: origLen, CompressedChars: origLen}
	}
	return CompressResult{
		Text:            finalText,
		OriginalChars:   origLen,
		CompressedChars: len(finalText),
		SavedTokens:     saved,
		CCRID:           id,
		CCRPath:         path,
		Compressed:      true,
	}
}

func isJSONCompressed(trimmed string, out *string) bool {
	var parsed interface{}
	if json.Unmarshal([]byte(trimmed), &parsed) != nil {
		return false
	}
	switch v := parsed.(type) {
	case []interface{}:
		if len(v) < 8 {
			return false
		}
		b, err := json.Marshal(crushJSONSlice(v))
		if err != nil {
			return false
		}
		*out = string(b)
		return true
	case map[string]interface{}:
		changed := false
		// Deterministic key order keeps prompt prefixes byte-identical across retries.
		keys := make([]string, 0, len(v))
		for k := range v {
			keys = append(keys, k)
		}
		sort.Strings(keys)
		for _, k := range keys {
			if sl, ok := v[k].([]interface{}); ok && len(sl) >= 8 {
				v[k] = crushJSONSlice(sl)
				changed = true
			}
		}
		if !changed {
			return false
		}
		b, err := json.Marshal(v)
		if err != nil {
			return false
		}
		*out = string(b)
		return true
	default:
		return false
	}
}

func crushJSONSlice(items []interface{}) []interface{} {
	n := len(items)
	keep := make(map[int]bool, 12)
	addKeep := func(idx int) {
		if idx >= 0 && idx < n && len(keep) < 12 {
			keep[idx] = true
		}
	}
	addKeep(0)
	addKeep(1)
	addKeep(n - 2)
	addKeep(n - 1)
	for i := 2; i < n-2 && len(keep) < 12; i++ {
		b, err := json.Marshal(items[i])
		if err != nil {
			continue
		}
		lower := strings.ToLower(string(b))
		for _, kw := range jsonCriticalTerms {
			if strings.Contains(lower, kw) {
				addKeep(i)
				break
			}
		}
	}

	idxs := make([]int, 0, len(keep))
	for i := range keep {
		idxs = append(idxs, i)
	}
	sort.Ints(idxs)

	out := make([]interface{}, 0, len(idxs)+4)
	prev := -1
	for _, i := range idxs {
		if i-prev > 1 {
			out = append(out, map[string]int{"_omitted": i - prev - 1})
		}
		out = append(out, items[i])
		prev = i
	}
	if n-1-prev > 0 {
		out = append(out, map[string]int{"_omitted": n - 1 - prev})
	}
	return out
}

func compressDiff(text string) string {
	lines := strings.Split(strings.ReplaceAll(text, "\r\n", "\n"), "\n")
	if len(lines) <= 220 {
		return ""
	}
	keep := make([]bool, len(lines))
	for i := 0; i < len(lines); i++ {
		if i < 80 || i >= len(lines)-60 {
			keep[i] = true
			continue
		}
		l := lines[i]
		if strings.HasPrefix(l, "diff --git ") || strings.HasPrefix(l, "--- ") ||
			strings.HasPrefix(l, "+++ ") || strings.HasPrefix(l, "@@ ") ||
			isCriticalLine(l) {
			keep[i] = true
		}
	}
	return renderKeptLines(lines, keep)
}

func compressLogText(text string) string {
	rawLines := strings.Split(strings.ReplaceAll(text, "\r\n", "\n"), "\n")
	lines := collapseDuplicateLines(rawLines)
	if len(lines) <= 45 {
		return strings.Join(lines, "\n")
	}

	keep := make([]bool, len(lines))
	for i := 0; i < len(lines); i++ {
		if i < 12 || i >= len(lines)-18 {
			keep[i] = true
		}
	}
	critCount := 0
	for i := 0; i < len(lines) && critCount < 40; i++ {
		if isCriticalLine(lines[i]) {
			keep[i] = true
			if i > 0 {
				keep[i-1] = true
			}
			if i+1 < len(lines) {
				keep[i+1] = true
			}
			critCount++
		}
	}
	return renderKeptLines(lines, keep)
}

func collapseDuplicateLines(lines []string) []string {
	if len(lines) == 0 {
		return nil
	}
	out := make([]string, 0, len(lines))
	prev := lines[0]
	count := 1
	flush := func() {
		if count > 1 && prev != "" {
			out = append(out, prev+" (×"+strconv.Itoa(count)+")")
		} else {
			for i := 0; i < count; i++ {
				out = append(out, prev)
			}
		}
	}
	for i := 1; i < len(lines); i++ {
		if lines[i] == prev {
			count++
		} else {
			flush()
			prev = lines[i]
			count = 1
		}
	}
	flush()
	return out
}

func isCriticalLine(line string) bool {
	lower := strings.ToLower(line)
	for _, kw := range criticalTerms {
		if strings.Contains(lower, kw) {
			return true
		}
	}
	return false
}

func renderKeptLines(lines []string, keep []bool) string {
	var b strings.Builder
	omitted := 0
	flushOmitted := func() {
		if omitted > 0 {
			if b.Len() > 0 {
				b.WriteByte('\n')
			}
			fmt.Fprintf(&b, "… [omitted %d lines]", omitted)
			omitted = 0
		}
	}
	for i, line := range lines {
		if keep[i] {
			flushOmitted()
			if b.Len() > 0 {
				b.WriteByte('\n')
			}
			b.WriteString(line)
		} else {
			omitted++
		}
	}
	flushOmitted()
	return b.String()
}
