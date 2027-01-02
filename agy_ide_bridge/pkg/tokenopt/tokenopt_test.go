package tokenopt

import (
	"bytes"
	"encoding/json"
	"fmt"
	"io"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
)

func TestCompressJSONAndLogsAndCCRRecovery(t *testing.T) {
	store := NewCCRStore(t.TempDir())

	// Small payload untouched.
	small := "short output line"
	resSmall := CompressToolOutput(small, store)
	if resSmall.Compressed || resSmall.Text != small {
		t.Fatalf("expected small payload untouched, got %+v", resSmall)
	}

	// Large JSON array with 1 critical error in the middle.
	items := make([]map[string]interface{}, 30)
	for i := range items {
		msg := strings.Repeat("normal payload entry ", 5)
		status := "ok"
		if i == 15 {
			status = "error"
			msg = "FATAL_DISK_ERR_15"
		}
		items[i] = map[string]interface{}{"id": i, "status": status, "msg": msg}
	}
	rawJSONBytes, _ := json.Marshal(items)
	rawJSON := string(rawJSONBytes)
	c1 := CompressToolOutput(rawJSON, store)
	c2 := CompressToolOutput(rawJSON, store)
	if !c1.Compressed || len(c1.Text)*2 >= len(rawJSON) {
		t.Fatalf("expected >50%% JSON compression: orig=%d comp=%d", len(rawJSON), len(c1.Text))
	}
	if !strings.Contains(c1.Text, "FATAL_DISK_ERR_15") {
		t.Fatalf("expected error element preserved:\n%s", c1.Text)
	}
	if c1.Text != c2.Text {
		t.Fatal("compression must be byte-identical across retries to preserve prompt cache")
	}
	orig, ok := store.Get(c1.CCRID)
	if !ok || orig != rawJSON {
		t.Fatalf("CCR recovery failed: ok=%v", ok)
	}
	if _, ok := store.Get("../bad"); ok {
		t.Fatal("invalid CCR id must be rejected")
	}

	// Large log output with repeated info lines + 1 FATAL error.
	var lb strings.Builder
	for i := 0; i < 60; i++ {
		if i == 30 {
			lb.WriteString("FATAL: database connection refused on port 5432\n")
		} else {
			fmt.Fprintf(&lb, "INFO heartbeat tick status healthy %s\n", strings.Repeat("x", 32))
		}
	}
	rawLog := lb.String()
	cl := CompressToolOutput(rawLog, store)
	if !cl.Compressed || len(cl.Text)*2 >= len(rawLog) {
		t.Fatalf("expected >50%% log compression: orig=%d comp=%d", len(rawLog), len(cl.Text))
	}
	if !strings.Contains(cl.Text, "FATAL: database connection refused") {
		t.Fatalf("expected FATAL line preserved:\n%s", cl.Text)
	}
	origLog, ok := store.Get(cl.CCRID)
	if !ok || origLog != rawLog {
		t.Fatalf("CCR log recovery failed: ok=%v", ok)
	}
}

func TestExperienceLoopGuardProjectTipsAndUnusedTools(t *testing.T) {
	exp := NewExperience(t.TempDir())
	errText := "2027-01-02T10:00:00Z error: cannot find /data/user/0/app/foo/bar.kt:42:5"

	// Same error in 2 distinct sessions promotes 1 project tip.
	if p := exp.ObserveSession("/proj/a", "chat1", []string{errText}); p != 0 {
		t.Fatalf("expected 0 tips after 1 session, got %d", p)
	}
	if p := exp.ObserveSession("/proj/a", "chat2", []string{errText}); p != 1 {
		t.Fatalf("expected 1 tip after 2 distinct sessions, got %d", p)
	}
	if hints := exp.ProjectHints("/proj/a", "hi", true); len(hints) != 0 {
		t.Fatalf("expected no hints on quick prompt, got %v", hints)
	}
	if hints := exp.ProjectHints("/proj/a", "fix build issue", false); len(hints) != 1 {
		t.Fatalf("expected 1 hint on non-quick prompt, got %v", hints)
	}

	// 3 consecutive identical errors trigger loop warning once; clean turn resets it.
	exp.ObserveError("loop-chat", "", errText)
	exp.ObserveError("loop-chat", "", errText)
	if _, ok := exp.ConsumeLoopWarning("loop-chat"); ok {
		t.Fatal("must not warn before streak reaches 3")
	}
	exp.ObserveError("loop-chat", "", errText)
	if warn, ok := exp.ConsumeLoopWarning("loop-chat"); !ok || !strings.Contains(warn, "Loop guard") {
		t.Fatalf("expected loop guard warning at streak 3, got ok=%v warn=%q", ok, warn)
	}
	if _, ok := exp.ConsumeLoopWarning("loop-chat"); ok {
		t.Fatal("loop guard warning must be one-shot")
	}
	exp.ObserveError("loop-chat", "", "all good")
	exp.ObserveError("loop-chat", "", errText)
	if _, ok := exp.ConsumeLoopWarning("loop-chat"); ok {
		t.Fatal("streak should reset after clean turn")
	}

	// 5 sessions using mcp__notes__write mark browser as unused.
	for i := 0; i < 5; i++ {
		exp.RecordTools(fmt.Sprintf("s-%d", i), []string{"mcp__notes__write"})
	}
	unused := exp.UnusedTools([]string{"notes", "browser"})
	if len(unused) != 1 || unused[0] != "browser" {
		t.Fatalf("expected [browser] unused, got %v", unused)
	}
}

func TestProxyAnthropicOpenAICacheStabilityAndSecurity(t *testing.T) {
	var lastAuth, lastKey string
	var seenBodies []string
	upstream := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		b, _ := io.ReadAll(r.Body)
		seenBodies = append(seenBodies, string(b))
		lastAuth = r.Header.Get("Authorization")
		lastKey = r.Header.Get("x-api-key")
		w.Header().Set("Content-Type", "text/event-stream")
		w.WriteHeader(http.StatusOK)
		_, _ = io.WriteString(w, "data: {\"ok\":true}\n\n")
		if fl, ok := w.(http.Flusher); ok {
			fl.Flush()
		}
	}))
	defer upstream.Close()

	mgr := New(t.TempDir())
	if err := mgr.StartProxy(); err != nil {
		t.Fatal(err)
	}
	defer mgr.Close()

	// Invalid secret -> 403.
	resp, err := http.Post("http://"+mgr.proxy.addr+"/p/wrongsecret/anthropic/v1/messages", "application/json", strings.NewReader(`{}`))
	if err != nil {
		t.Fatal(err)
	}
	_ = resp.Body.Close()
	if resp.StatusCode != http.StatusForbidden {
		t.Fatalf("expected 403 for wrong secret, got %d", resp.StatusCode)
	}

	// Register non-loopback check: WrapCustomURL must skip loopback.
	if got := mgr.WrapCustomURL("http://127.0.0.1:9999"); got != "http://127.0.0.1:9999" {
		t.Fatalf("expected loopback URL bypassed, got %s", got)
	}

	// Register upstream directly in customTargets for end-to-end proxy test.
	u, _ := http.NewRequest(http.MethodPost, upstream.URL, nil)
	mgr.proxy.mu.Lock()
	mgr.proxy.customTargets["testup"] = u.URL
	mgr.proxy.mu.Unlock()
	base := "http://" + mgr.proxy.addr + "/p/" + mgr.proxy.secret + "/c/testup"

	bigLog := strings.Repeat("INFO repeating healthy status line ok\n", 80) + "FATAL: boom marker\n"
	anthPayload := map[string]interface{}{
		"model":  "claude-sonnet-4",
		"system": []map[string]interface{}{{"type": "text", "text": "SYS", "cache_control": map[string]string{"type": "ephemeral"}}},
		"tools":  []map[string]string{{"name": "bash"}},
		"messages": []map[string]interface{}{
			{
				"role": "user",
				"content": []map[string]interface{}{
					{"type": "tool_result", "tool_use_id": "t1", "content": bigLog},
				},
			},
		},
	}
	anthBytes, _ := json.Marshal(anthPayload)

	for i := 0; i < 2; i++ {
		req, _ := http.NewRequest(http.MethodPost, base+"/v1/messages", bytes.NewReader(anthBytes))
		req.Header.Set("Content-Type", "application/json")
		req.Header.Set("Authorization", "Bearer tok123")
		req.Header.Set("x-api-key", "sk-test")
		res, err := http.DefaultClient.Do(req)
		if err != nil {
			t.Fatal(err)
		}
		body, _ := io.ReadAll(res.Body)
		_ = res.Body.Close()
		if res.StatusCode != http.StatusOK || !strings.Contains(string(body), "data: {\"ok\":true}") {
			t.Fatalf("unexpected SSE response: status=%d body=%q", res.StatusCode, string(body))
		}
	}
	if lastAuth != "Bearer tok123" || lastKey != "sk-test" {
		t.Fatalf("auth headers not preserved: auth=%q key=%q", lastAuth, lastKey)
	}
	if len(seenBodies) != 2 || seenBodies[0] != seenBodies[1] {
		t.Fatalf("expected byte-identical compressed bodies across retries (cache stability)")
	}
	if len(seenBodies[0]) >= len(anthBytes) || !strings.Contains(seenBodies[0], "FATAL: boom marker") || !strings.Contains(seenBodies[0], "cache_control") {
		t.Fatalf("Anthropic compression or cache fields damaged:\n%s", seenBodies[0])
	}

	// OpenAI /responses compresses function_call_output.
	respPayload, _ := json.Marshal(map[string]interface{}{
		"model": "gpt-5",
		"input": []map[string]interface{}{
			{"type": "function_call_output", "call_id": "c1", "output": bigLog},
		},
	})
	if r, err := http.Post(base+"/v1/responses", "application/json", bytes.NewReader(respPayload)); err != nil {
		t.Fatal(err)
	} else {
		_ = r.Body.Close()
	}
	if len(seenBodies[2]) >= len(respPayload) || !strings.Contains(seenBodies[2], "FATAL: boom marker") {
		t.Fatalf("OpenAI /responses not compressed properly:\n%s", seenBodies[2])
	}

	// OpenAI /chat/completions compresses role=tool.
	ccPayload, _ := json.Marshal(map[string]interface{}{
		"model": "gpt-5",
		"messages": []map[string]interface{}{
			{"role": "tool", "tool_call_id": "c1", "content": bigLog},
		},
	})
	if r, err := http.Post(base+"/v1/chat/completions", "application/json", bytes.NewReader(ccPayload)); err != nil {
		t.Fatal(err)
	} else {
		_ = r.Body.Close()
	}
	if len(seenBodies[3]) >= len(ccPayload) || !strings.Contains(seenBodies[3], "FATAL: boom marker") {
		t.Fatalf("OpenAI /chat/completions not compressed properly:\n%s", seenBodies[3])
	}

	// Malformed JSON fails open (forwarded untouched).
	bad := "{not-valid-json"
	if r, err := http.Post(base+"/v1/messages", "application/json", strings.NewReader(bad)); err != nil {
		t.Fatal(err)
	} else {
		_ = r.Body.Close()
	}
	if seenBodies[4] != bad {
		t.Fatalf("expected malformed JSON forwarded untouched, got %q", seenBodies[4])
	}

	st := mgr.Status()
	if !st.ProxyListening || st.Stats.ToolOutputsCompressed < 4 || st.Stats.TokensSavedProxy <= 0 {
		t.Fatalf("unexpected proxy stats: %+v", st)
	}
}
