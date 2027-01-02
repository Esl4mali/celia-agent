package skillengine

import (
	"context"
	"encoding/json"
	"errors"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"strings"
	"testing"
)

func seedSkills(t *testing.T, home string, ids ...string) {
	t.Helper()
	for _, id := range ids {
		p := filepath.Join(home, ".agents", "skills", id, "SKILL.md")
		if err := os.MkdirAll(filepath.Dir(p), 0o755); err != nil {
			t.Fatal(err)
		}
		if err := os.WriteFile(p, []byte("---\nname: "+id+"\n---\n"), 0o644); err != nil {
			t.Fatal(err)
		}
	}
}

func TestClassifyAndTokenSavings(t *testing.T) {
	home := t.TempDir()
	seedSkills(t, home,
		"ponytail", "systematic-debugging", "ui-ux-pro-max", "impeccable",
		"codebase-design", "archify", "brainstorming", "writing-plans",
	)
	e := New(home)
	e.runner = func(ctx context.Context, name string, args ...string) ([]byte, error) {
		return nil, errors.New("unused")
	}

	// Quick greeting -> 0 skills, 0 injected tokens.
	quick := e.Route(RouteInput{Message: "مرحبا"})
	if quick.Intent != "quick" || len(quick.Skills) != 0 || quick.Block != "" {
		t.Fatalf("expected quick empty route, got %+v", quick)
	}

	// Arabic UI redesign -> ui-ux-pro-max + impeccable (<=2 in auto), large savings.
	uiRes := e.Route(RouteInput{Message: "اعملي إعادة تصميم واجهة الشاشة الرئيسية والالوان بشكل احترافي"})
	if len(uiRes.Skills) == 0 || len(uiRes.Skills) > 2 {
		t.Fatalf("expected 1..2 skills in auto mode, got %+v", uiRes)
	}
	if !strings.Contains(uiRes.Block, "ui-ux-pro-max") {
		t.Fatalf("expected ui-ux-pro-max in block:\n%s", uiRes.Block)
	}
	if uiRes.RawTokensAvoided <= 2000 || uiRes.InjectedTokens >= 450 {
		t.Fatalf("unexpected token math: avoided=%d injected=%d", uiRes.RawTokensAvoided, uiRes.InjectedTokens)
	}

	// Bug prompt pairs systematic-debugging + ponytail.
	bugRes := e.Route(RouteInput{Message: "there is a crash bug in login"})
	if len(bugRes.Skills) != 2 || bugRes.Skills[0] != "systematic-debugging" || bugRes.Skills[1] != "ponytail" {
		t.Fatalf("expected debugging+ponytail, got %+v", bugRes.Skills)
	}

	// Saver mode suppresses skills entirely even on complex prompts.
	saver := e.Route(RouteInput{Message: "redesign dashboard ui and fix crash", ModeOverride: ModeSaver})
	if saver.Mode != ModeSaver || len(saver.Skills) != 0 || saver.Block != "" {
		t.Fatalf("expected empty saver route, got %+v", saver)
	}
}

func TestLocalScriptRunnerCachingAndTimeoutFallback(t *testing.T) {
	home := t.TempDir()
	seedSkills(t, home, "ui-ux-pro-max", "impeccable", "ponytail")
	script := filepath.Join(home, ".agents", "skills", "ui-ux-pro-max", "scripts", "search.py")
	if err := os.MkdirAll(filepath.Dir(script), 0o755); err != nil {
		t.Fatal(err)
	}
	if err := os.WriteFile(script, []byte("# stub\n"), 0o644); err != nil {
		t.Fatal(err)
	}

	calls := 0
	e := New(home)
	e.pythonBin = "python3"
	e.runner = func(ctx context.Context, name string, args ...string) ([]byte, error) {
		calls++
		big := strings.Repeat("keep text ", 80)
		return []byte("### Result 1\n- **Issue:** Compact Label\n- **Do:** " + big + "\n"), nil
	}

	r1 := e.Route(RouteInput{Message: "polish arabic mobile toolbar ui", ModeOverride: ModePro})
	if !r1.UsedLocalScript || !strings.Contains(r1.Block, "Local UX ref:") || calls != 1 {
		t.Fatalf("expected local UX script on first call: used=%v calls=%d block=%s", r1.UsedLocalScript, calls, r1.Block)
	}
	if len([]rune(extractConciseUXGuidance("### Result 1\n- **Issue:** X\n- **Do:** "+strings.Repeat("a", 800)))) > maxLocalUXChars+1 {
		t.Fatal("expected UX guidance truncation cap")
	}

	// Second call hits cache.
	r2 := e.Route(RouteInput{Message: "polish arabic mobile toolbar ui", ModeOverride: ModePro})
	if !r2.UsedLocalScript || calls != 1 {
		t.Fatalf("expected cached UX ref on second call: used=%v calls=%d", r2.UsedLocalScript, calls)
	}

	// Failing runner falls back silently without blocking routing.
	e.uiCache = map[string]string{}
	e.runner = func(ctx context.Context, name string, args ...string) ([]byte, error) {
		return nil, context.DeadlineExceeded
	}
	r3 := e.Route(RouteInput{Message: "polish arabic mobile toolbar ui", ModeOverride: ModePro})
	if r3.UsedLocalScript || len(r3.Skills) == 0 {
		t.Fatalf("expected silent fallback on script timeout, got %+v", r3)
	}
}

func TestHTTPEndpointsAndPersistence(t *testing.T) {
	home := t.TempDir()
	seedSkills(t, home, "ponytail", "ui-ux-pro-max")
	e := New(home)
	e.runner = func(ctx context.Context, name string, args ...string) ([]byte, error) {
		return nil, errors.New("skip")
	}

	rec := httptest.NewRecorder()
	e.ServeHTTP(rec, httptest.NewRequest(http.MethodPost, "/api/skill-engine/config", strings.NewReader(`{"mode":"pro","local_scripts":false,"disabled_skills":["ui-ux-pro-max"]}`)))
	var st StatusResponse
	if err := json.Unmarshal(rec.Body.Bytes(), &st); err != nil || !st.Success {
		t.Fatalf("config decode failed: %v (%s)", err, rec.Body.String())
	}
	if st.Config.Mode != ModePro || st.Config.LocalScripts || len(st.Config.DisabledSkills) != 1 {
		t.Fatalf("unexpected config: %+v", st.Config)
	}

	// Reload from disk confirms persistence.
	e2 := New(home)
	st2 := e2.Status()
	if st2.Config.Mode != ModePro || st2.Config.LocalScripts || st2.Config.DisabledSkills[0] != "ui-ux-pro-max" {
		t.Fatalf("persistence mismatch: %+v", st2.Config)
	}

	// Preview does not increment stats.
	rec = httptest.NewRecorder()
	e2.ServeHTTP(rec, httptest.NewRequest(http.MethodPost, "/api/skill-engine/preview", strings.NewReader(`{"message":"refactor code api"}`)))
	if !strings.Contains(rec.Body.String(), `"ponytail"`) {
		t.Fatalf("expected ponytail in preview: %s", rec.Body.String())
	}
	if e2.Status().Stats.TurnsRouted != 0 {
		t.Fatal("preview must not mutate stats")
	}

	// Real route increments stats; reset-stats clears them.
	_ = e2.Route(RouteInput{Message: "refactor code api"})
	if e2.Status().Stats.TurnsRouted != 1 {
		t.Fatal("expected turns_routed=1")
	}
	rec = httptest.NewRecorder()
	e2.ServeHTTP(rec, httptest.NewRequest(http.MethodPost, "/api/skill-engine/reset-stats", nil))
	if e2.Status().Stats.TurnsRouted != 0 {
		t.Fatal("expected turns_routed=0 after reset")
	}
}

func TestTieredProgressiveExpansion(t *testing.T) {
	home := t.TempDir()
	seedSkills(t, home,
		"ponytail", "verification-before-completion",
		"systematic-debugging", "ui-ux-pro-max", "impeccable",
		"codebase-design", "archify",
	)
	script := filepath.Join(home, ".agents", "skills", "ui-ux-pro-max", "scripts", "search.py")
	if err := os.MkdirAll(filepath.Dir(script), 0o755); err != nil {
		t.Fatal(err)
	}
	if err := os.WriteFile(script, []byte("# stub\n"), 0o644); err != nil {
		t.Fatal(err)
	}

	e := New(home)
	e.pythonBin = "python3"
	e.runner = func(ctx context.Context, name string, args ...string) ([]byte, error) {
		return []byte("### Result 1\n- **Issue:** Spacing\n- **Do:** Keep generous vertical rhythm.\n"), nil
	}

	st := e.Status()
	if len(st.Tiers) != 3 {
		t.Fatalf("expected 3 tiers, got %d: %+v", len(st.Tiers), st.Tiers)
	}
	totalSkills := 0
	for _, tier := range st.Tiers {
		totalSkills += tier.Total
	}
	if totalSkills != CatalogSize() {
		t.Fatalf("expected tier totals %d to match catalog %d", totalSkills, CatalogSize())
	}

	// Turn 1 Auto: at most 1 skill, minimal ShortRule, no SKILL.md path boilerplate, no local script dump.
	t1 := e.Route(RouteInput{Message: "polish arabic dashboard ui layout", Turn: 1})
	if len(t1.Skills) != 1 || t1.UsedLocalScript {
		t.Fatalf("expected 1 skill without local script on Turn 1 auto, got %+v", t1)
	}
	if strings.Contains(t1.Block, "SKILL.md") || strings.Contains(t1.Block, "Local UX ref:") {
		t.Fatalf("Turn 1 auto block should stay minimal:\n%s", t1.Block)
	}

	// Turn 2 Auto excludes Turn 1 skill, expands to remaining skill, and runs local UX helper when applicable.
	t2 := e.Route(RouteInput{
		Message:    "polish arabic dashboard ui layout",
		Turn:       2,
		SentSkills: t1.Skills,
	})
	if len(t2.Skills) == 0 {
		t.Fatalf("expected expanded skill on Turn 2, got %+v", t2)
	}
	for _, id := range t2.Skills {
		if id == t1.Skills[0] {
			t.Fatalf("Turn 2 must exclude already-sent skill %s: %+v", id, t2.Skills)
		}
	}
	if t2.InjectedTokens <= t1.InjectedTokens {
		t.Fatalf("expected Turn 1 (%d tok) to be smaller than Turn 2 (%d tok)", t1.InjectedTokens, t2.InjectedTokens)
	}
	// Triggering ui-ux-pro-max directly on Turn 2 runs local UX guidance.
	t2ui := e.Route(RouteInput{
		Message:    "arabic dashboard ui design",
		Turn:       2,
		SentSkills: []string{"impeccable"},
	})
	if !t2ui.UsedLocalScript || !strings.Contains(t2ui.Block, "Local UX ref:") {
		t.Fatalf("expected local UX ref on Turn 2 ui-ux-pro-max expansion, got %+v", t2ui)
	}

	// Follow-up quick reply emits nothing.
	q2 := e.Route(RouteInput{Message: "تمام", Turn: 2, SentSkills: t1.Skills})
	if len(q2.Skills) != 0 || q2.Block != "" {
		t.Fatalf("expected empty follow-up quick route, got %+v", q2)
	}

	// Turn 1 Auto allows L2 when it is a strong direct match (score >= 3).
	l2 := e.Route(RouteInput{Message: "create an architecture diagram", Turn: 1})
	if len(l2.Skills) != 1 || l2.Skills[0] != "archify" || l2.MaxTier != TierDeep {
		t.Fatalf("expected strong L2 direct match archify on Turn 1, got %+v", l2)
	}
}
