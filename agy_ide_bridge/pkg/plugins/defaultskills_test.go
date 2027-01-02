package plugins

import (
	"encoding/json"
	"fmt"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"strings"
	"testing"
)

func fakeDefaultRepos() map[string]memSnapshot {
	return map[string]memSnapshot{
		"vercel-labs/skills": {
			"skills/find-skills/SKILL.md": skillMD("find-skills", "Find skills"),
		},
		"obra/superpowers": {
			"skills/brainstorming/SKILL.md":                  skillMD("brainstorming", "Brainstorm"),
			"skills/requesting-code-review/SKILL.md":         skillMD("requesting-code-review", "Review"),
			"skills/systematic-debugging/SKILL.md":           skillMD("systematic-debugging", "Debug"),
			"skills/test-driven-development/SKILL.md":        skillMD("test-driven-development", "TDD"),
			"skills/verification-before-completion/SKILL.md": skillMD("verification-before-completion", "Verify"),
			"skills/writing-plans/SKILL.md":                  skillMD("writing-plans", "Plans"),
		},
		"mattpocock/skills": {
			"skills/engineering/codebase-design/SKILL.md":               skillMD("codebase-design", "Design"),
			"skills/engineering/improve-codebase-architecture/SKILL.md": skillMD("improve-codebase-architecture", "Arch"),
			"skills/productivity/grilling/SKILL.md":                     skillMD("grilling", "Grill"),
			"skills/productivity/handoff/SKILL.md":                      skillMD("handoff", "Handoff"),
		},
		"tt-a1i/archify": {
			"archify/SKILL.md": skillMD("archify", "Diagrams"),
		},
		"nextlevelbuilder/ui-ux-pro-max-skill": {
			".claude/skills/ui-ux-pro-max/SKILL.md":          skillMD("ui-ux-pro-max", "UI/UX"),
			".claude/skills/ui-ux-pro-max/scripts/search.py": "#!/usr/bin/env python3\nprint('ok')\n",
		},
		"pbakaus/impeccable": {
			".agents/skills/impeccable/SKILL.md":           skillMD("impeccable", "Craft"),
			".agents/skills/impeccable/scripts/impeccable": "#!/usr/bin/env bash\necho ok\n",
			".agents/skills/impeccable/scripts/VERSION":    "1.0.0\n",
		},
	}
}

func writeFakeSkill(t *testing.T, dir, name string) {
	t.Helper()
	p := filepath.Join(dir, name)
	if err := os.MkdirAll(p, 0o755); err != nil {
		t.Fatal(err)
	}
	if err := os.WriteFile(filepath.Join(p, skillFile), []byte(skillMD(name, name)), 0o644); err != nil {
		t.Fatal(err)
	}
}

func TestDefaultSkillsPackSyncCleanLinkAndIdempotency(t *testing.T) {
	repos := fakeDefaultRepos()
	a, home := newTestSkills(t, repos)
	fetches := 0
	a.snapshot = func(r Repo, tmp string) (repoSnapshot, error) {
		fetches++
		s, ok := repos[r.slug()]
		if !ok {
			return nil, fmt.Errorf("Repository not found: %s", r.slug())
		}
		return s, nil
	}

	// Pre-seed conflicts and preserved custom skills.
	canonical := filepath.Join(home, ".agents", "skills")
	writeFakeSkill(t, canonical, "graphify")
	writeFakeSkill(t, canonical, "rust-anything")
	writeFakeSkill(t, filepath.Join(home, ".celia", "skills"), "frontend-design")
	writeFakeSkill(t, filepath.Join(home, ".claude", "skills"), "hallmark")
	writeFakeSkill(t, canonical, "agent-team")
	writeFakeSkill(t, canonical, "research")

	// Mark ponytail disabled for agy: sync must not re-link it into agy folders.
	writeFakeSkill(t, a.offDir("agy"), "ponytail")

	st := a.SyncDefaultPack(false, true)
	if !st.Success || st.Error != "" {
		t.Fatalf("sync failed: %+v", st)
	}
	if st.Total != len(defaultSkillSpecs) || st.Installed != len(defaultSkillSpecs) || len(st.Missing) != 0 {
		t.Fatalf("unexpected counts: total=%d installed=%d missing=%v", st.Total, st.Installed, st.Missing)
	}
	if fetches != 6 {
		t.Fatalf("expected 6 repo snapshot fetches, got %d", fetches)
	}
	if len(st.Conflicts) != 0 {
		t.Fatalf("expected conflicts cleaned, got %v", st.Conflicts)
	}
	for _, want := range []string{"frontend-design", "graphify", "hallmark", "rust-anything"} {
		found := false
		for _, c := range st.Cleaned {
			if c == want {
				found = true
			}
		}
		if !found {
			t.Fatalf("expected %s in cleaned list %v", want, st.Cleaned)
		}
	}

	// Verify backup directory received conflicting skills.
	backups, err := filepath.Glob(filepath.Join(home, ".agents", "backup", "cleanup-*", "*"))
	if err != nil || len(backups) < 4 {
		t.Fatalf("expected backed up conflicts, got %v err=%v", backups, err)
	}

	// Verify embedded ponytail content & executable bits on scripts.
	pm, err := os.ReadFile(filepath.Join(canonical, "ponytail", skillFile))
	if err != nil || !strings.Contains(string(pm), "name: ponytail") {
		t.Fatalf("ponytail missing or invalid: %v", err)
	}
	for _, script := range []string{
		filepath.Join(canonical, "impeccable", "scripts", "impeccable"),
		filepath.Join(canonical, "ui-ux-pro-max", "scripts", "search.py"),
	} {
		fi, err := os.Stat(script)
		if err != nil {
			t.Fatalf("stat %s: %v", script, err)
		}
		if fi.Mode().Perm()&0o111 == 0 {
			t.Fatalf("expected executable mode on %s, got %o", script, fi.Mode().Perm())
		}
	}
	if fi, err := os.Stat(filepath.Join(canonical, "impeccable", "scripts", "VERSION")); err != nil || fi.Mode().Perm()&0o111 != 0 {
		t.Fatalf("VERSION file should stay non-executable: err=%v mode=%o", err, fi.Mode().Perm())
	}

	// Verify all 6 agent dirs contain symlinks to installed skills and preserved custom skills.
	allDirs := []struct {
		name string
		dir  string
		agy  bool
	}{
		{"claude", filepath.Join(home, ".claude", "skills"), false},
		{"codex", filepath.Join(home, ".codex", "skills"), false},
		{"agy", filepath.Join(home, ".gemini", "antigravity", "skills"), true},
		{"agy-config", filepath.Join(home, ".gemini", "config", "skills"), true},
		{"opencode", filepath.Join(home, ".config", "opencode", "skills"), false},
		{"dsh", filepath.Join(home, ".dsh", "skills"), false},
	}
	for _, d := range allDirs {
		for _, id := range []string{"agent-team", "research", "ui-ux-pro-max", "impeccable", "archify"} {
			dst := filepath.Join(d.dir, id)
			fi, err := os.Lstat(dst)
			if err != nil || fi.Mode()&os.ModeSymlink == 0 {
				t.Fatalf("%s/%s should be symlink, err=%v", d.name, id, err)
			}
		}
		pony := filepath.Join(d.dir, "ponytail")
		_, err := os.Lstat(pony)
		if d.agy && err == nil {
			t.Fatalf("%s/ponytail should stay omitted while disabled", d.name)
		}
		if !d.agy && err != nil {
			t.Fatalf("%s/ponytail should be linked, err=%v", d.name, err)
		}
	}

	// Completion marker written.
	if _, err := os.Stat(a.defaultPackMarkerPath()); err != nil {
		t.Fatalf("expected completion marker: %v", err)
	}

	// Second sync is idempotent with 0 fetches and 0 added.
	st2 := a.SyncDefaultPack(false, true)
	if !st2.Success || fetches != 6 || len(st2.Added) != 0 {
		t.Fatalf("expected idempotent second sync, fetches=%d st2=%+v", fetches, st2)
	}

	// HTTP GET & POST endpoints return valid JSON.
	rec := httptest.NewRecorder()
	a.ServeHTTP(rec, httptest.NewRequest(http.MethodGet, "/api/agent-skills/default-pack", nil))
	var getRes DefaultPackStatus
	if err := json.Unmarshal(rec.Body.Bytes(), &getRes); err != nil {
		t.Fatalf("decode GET response: %v (%s)", err, rec.Body.String())
	}
	if !getRes.Success || getRes.Installed != len(defaultSkillSpecs) || getRes.Total != len(defaultSkillSpecs) {
		t.Fatalf("unexpected GET response: %+v", getRes)
	}

	rec = httptest.NewRecorder()
	a.ServeHTTP(rec, httptest.NewRequest(http.MethodPost, "/api/agent-skills/default-pack", strings.NewReader(`{"force":false,"clean_conflicts":true}`)))
	var postRes DefaultPackStatus
	if err := json.Unmarshal(rec.Body.Bytes(), &postRes); err != nil {
		t.Fatalf("decode POST response: %v (%s)", err, rec.Body.String())
	}
	if !postRes.Success || postRes.Installed != len(defaultSkillSpecs) || postRes.Total != len(defaultSkillSpecs) {
		t.Fatalf("unexpected POST response: %+v", postRes)
	}
}
