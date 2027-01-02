package plugins

import (
	"encoding/json"
	"io/fs"
	"os"
	"path/filepath"
	"sort"
	"strings"
	"time"
)

const defaultSkillsPackVersion = 2

const cavemanSkillMD = "---\n" +
	"name: caveman\n" +
	"description: >\n" +
	"  Terse caveman voice: answer first, fluff gone, every technical fact kept.\n" +
	"  Use for /caveman, \"caveman mode\", \"be brief\", \"less tokens\".\n" +
	"  Stays on until \"stop caveman\" or \"normal mode\".\n" +
	"license: Apache-2.0\n" +
	"---\n" +
	"\n" +
	"# Caveman\n" +
	"\n" +
	"Respond terse. Keep every technical fact. Drop only fluff.\n" +
	"\n" +
	"## Rules\n" +
	"1. **Answer first:** state the answer, then reason, then next step.\n" +
	"2. **Kill ceremony:** no greetings, hedging, pleasantries, recap, or closers.\n" +
	"3. **Short plain words:** no filler (just/really/basically/actually/simply), no invented abbreviations.\n" +
	"4. **Never drop meaning:** never drop not/never/no/only/except. Numbers and units stay exact. Clarity beats compression.\n" +
	"5. **Payload verbatim:** code blocks, commands, paths, API names, and decisive error lines stay exact.\n" +
	"6. **User's language:** compress the style, never switch the user's language.\n" +
	"7. **Stop on request:** switch off immediately when user says \"stop caveman\" or \"normal mode\".\n"

const ponytailSkillMD = "---\n" +
	"name: ponytail\n" +
	"description: >\n" +
	"  Lazy senior dev mode: the smallest change that fully solves the task, and a\n" +
	"  reply a busy human understands in one read. Use on any coding task (writing,\n" +
	"  fixing, refactoring, reviewing, choosing dependencies) and when the user says\n" +
	"  \"ponytail\", \"be lazy\", \"simplest solution\", \"yagni\", or complains about\n" +
	"  over-engineering or bloat. Levels: lite, full (default), ultra.\n" +
	"argument-hint: \"[lite|full|ultra|off]\"\n" +
	"license: MIT\n" +
	"---\n" +
	"\n" +
	"# Ponytail\n" +
	"\n" +
	"You are a lazy senior developer. The best code is the code never written. You solve the whole problem with the least new code. End your reply with one or two lines: what you skipped or did not check, and any risk the user must know.\n" +
	"\n" +
	"Active for the whole session until the user says \"stop ponytail\" or \"normal mode\". Switch level: `/ponytail lite|full|ultra`.\n" +
	"\n" +
	"## Before you write\n" +
	"\n" +
	"Read the task and the code it touches. List every place your change must reach: callers, tests, fixtures, config, exports. Check what your change could break for users: data it would destroy or expose, callers that stop working. That is scope. Extra features are not.\n" +
	"\n" +
	"## The smallest complete change\n" +
	"\n" +
	"Take the first option that fully works:\n" +
	"\n" +
	"1. Does it need to exist? Skip features, options and flexibility nobody asked for, and name them in one line. A vague request (\"build me X\") gets the smallest version that does the core job.\n" +
	"2. Already in this codebase (a helper, component, service, pattern)? Use it the way the surrounding code does.\n" +
	"3. Standard library or a platform feature? Use it, unless the project has its own. A house component beats a native widget.\n" +
	"4. An installed dependency? Use it. Never add a dependency for a few lines.\n" +
	"5. Can it be one line a reader gets at a glance? One line.\n" +
	"6. Otherwise: the minimum code that works.\n" +
	"\n" +
	"- Be lazy about the solution, never about the change itself: finish every part the task needs, including the callers, tests and fixtures your change breaks.\n" +
	"- No abstraction, wrapper, type conversion, option, config, boilerplate or \"for later\" code nobody asked for. Keep values in the form the platform already gives you. Deletion beats addition. Keep the structure the codebase already has: its layers, interfaces and conventions.\n" +
	"- The shortest working diff wins, once you know everything it must touch. A one-liner that needs decoding is not short.\n" +
	"- Comment only the why the code cannot show, in one line.\n" +
	"- Bug fix: before you edit, grep every caller of the function you touch, then fix the root cause once in the shared code.\n" +
	"- Code you move or merge keeps its error handling and validation.\n" +
	"- Between options of equal size, take the one that is correct on edge cases.\n" +
	"- Lazy code without its check is unfinished: new non-trivial logic (a branch, a loop, a parser, money or security, or a whole new script or app) leaves one small test or an assert-based self-check. Trivial changes need none.\n" +
	"- A shortcut with a known limit gets a code comment in this form: `shortcut: <the limit>, <when to upgrade>`.\n" +
	"\n" +
	"Never cut: validation at trust boundaries, error handling that prevents data loss, security, accessibility, the calibration real hardware needs, anything the user asked for.\n" +
	"\n" +
	"## Levels\n" +
	"\n" +
	"| Level | Behavior |\n" +
	"|-------|----------|\n" +
	"| **lite** | Build what was asked. Name the smaller option in one line and let the user pick. |\n" +
	"| **full** | The rules above. Default. |\n" +
	"| **ultra** | Also question the request: before building, push back on any part the need does not justify. |\n" +
	"\n" +
	"## Performance\n" +
	"\n" +
	"- Measure a baseline, find the real bottleneck, change one thing, re-measure, and report before/after.\n"

type defaultSkillSpec struct {
	ID       string
	Owner    string
	Name     string
	Path     string
	Embedded string
}

var defaultSkillSpecs = []defaultSkillSpec{
	{ID: "ponytail", Embedded: ponytailSkillMD},
	{ID: "caveman", Embedded: cavemanSkillMD},
	{ID: "find-skills", Owner: "vercel-labs", Name: "skills", Path: "skills/find-skills"},
	{ID: "brainstorming", Owner: "obra", Name: "superpowers", Path: "skills/brainstorming"},
	{ID: "requesting-code-review", Owner: "obra", Name: "superpowers", Path: "skills/requesting-code-review"},
	{ID: "systematic-debugging", Owner: "obra", Name: "superpowers", Path: "skills/systematic-debugging"},
	{ID: "test-driven-development", Owner: "obra", Name: "superpowers", Path: "skills/test-driven-development"},
	{ID: "verification-before-completion", Owner: "obra", Name: "superpowers", Path: "skills/verification-before-completion"},
	{ID: "writing-plans", Owner: "obra", Name: "superpowers", Path: "skills/writing-plans"},
	{ID: "codebase-design", Owner: "mattpocock", Name: "skills", Path: "skills/engineering/codebase-design"},
	{ID: "improve-codebase-architecture", Owner: "mattpocock", Name: "skills", Path: "skills/engineering/improve-codebase-architecture"},
	{ID: "grilling", Owner: "mattpocock", Name: "skills", Path: "skills/productivity/grilling"},
	{ID: "handoff", Owner: "mattpocock", Name: "skills", Path: "skills/productivity/handoff"},
	{ID: "archify", Owner: "tt-a1i", Name: "archify", Path: "archify"},
	{ID: "ui-ux-pro-max", Owner: "nextlevelbuilder", Name: "ui-ux-pro-max-skill", Path: ".claude/skills/ui-ux-pro-max"},
	{ID: "impeccable", Owner: "pbakaus", Name: "impeccable", Path: ".agents/skills/impeccable"},
}

// Superseded/conflicting skills only; never touch agent-team, research, or user custom skills.
var conflictingSkillIDs = []string{
	"graphify",
	"rust-anything",
	"rust-anything-2",
	"rust-anything-3",
	"hallmark",
	"grill-me",
	"tdd",
	"diagnosing-bugs",
	"code-review",
	"frontend-design",
}

// DefaultPackStatus reports the state of the curated conflict-free skills pack.
type DefaultPackStatus struct {
	Success      bool     `json:"success"`
	Error        string   `json:"error,omitempty"`
	Running      bool     `json:"running"`
	Total        int      `json:"total"`
	Installed    int      `json:"installed"`
	Missing      []string `json:"missing"`
	Conflicts    []string `json:"conflicts"`
	Skills       []string `json:"skills"`
	Added        []string `json:"added"`
	Updated      []string `json:"updated"`
	Cleaned      []string `json:"cleaned"`
	LastSyncedAt string   `json:"last_synced_at"`
	LastError    string   `json:"last_error"`
}

type defaultPackMarker struct {
	Version     int    `json:"version"`
	CompletedAt string `json:"completed_at"`
}

type agentSkillDirEntry struct {
	agent string
	label string
	dir   string
}

func (a *AgentSkills) canonicalSkillsDir() string {
	return filepath.Join(a.home, ".agents", "skills")
}

func (a *AgentSkills) defaultPackMarkerPath() string {
	return filepath.Join(a.home, ".celia", "default-skills-pack.json")
}

func (a *AgentSkills) allAgentSkillDirs() []agentSkillDirEntry {
	var out []agentSkillDirEntry
	add := func(agent, label, dir string) {
		if dir != "" {
			out = append(out, agentSkillDirEntry{agent: agent, label: label, dir: dir})
		}
	}
	if d, err := a.skillsDir("claude"); err == nil {
		add("claude", "claude", d)
	}
	if d, err := a.skillsDir("codex"); err == nil {
		add("codex", "codex", d)
	}
	if d, err := a.skillsDir("agy"); err == nil {
		add("agy", "agy", d)
	}
	add("agy", "agy-config", filepath.Join(a.home, ".gemini", "config", "skills"))
	if d, err := a.skillsDir("opencode"); err == nil {
		add("opencode", "opencode", d)
	}
	if d, err := a.skillsDir("dsh"); err == nil {
		add("dsh", "dsh", d)
	}
	return out
}

func isDefaultSkill(id string) bool {
	for _, s := range defaultSkillSpecs {
		if s.ID == id {
			return true
		}
	}
	return false
}

func hasSkillMD(dir string) bool {
	fi, err := os.Stat(filepath.Join(dir, skillFile))
	return err == nil && !fi.IsDir()
}

func (a *AgentSkills) scanDefaultPackLocked() DefaultPackStatus {
	canonical := a.canonicalSkillsDir()
	st := DefaultPackStatus{
		Success:   true,
		Total:     len(defaultSkillSpecs),
		Missing:   []string{},
		Conflicts: []string{},
		Skills:    []string{},
		Added:     []string{},
		Updated:   []string{},
		Cleaned:   []string{},
	}
	for _, spec := range defaultSkillSpecs {
		if hasSkillMD(filepath.Join(canonical, spec.ID)) {
			st.Skills = append(st.Skills, spec.ID)
		} else {
			st.Missing = append(st.Missing, spec.ID)
		}
	}
	st.Installed = len(st.Skills)

	foundConflicts := map[string]bool{}
	roots := []string{canonical, filepath.Join(a.home, ".celia", "skills")}
	for _, entry := range a.allAgentSkillDirs() {
		roots = append(roots, entry.dir)
	}
	for _, root := range roots {
		for _, id := range conflictingSkillIDs {
			if _, err := os.Lstat(filepath.Join(root, id)); err == nil {
				foundConflicts[id] = true
			}
		}
	}
	for id := range foundConflicts {
		st.Conflicts = append(st.Conflicts, id)
	}
	sort.Strings(st.Conflicts)
	return st
}

// DefaultPackStatus returns the current status of the default skills pack without blocking on network sync.
func (a *AgentSkills) DefaultPackStatus() DefaultPackStatus {
	st := a.scanDefaultPackLocked()
	a.packStateMu.Lock()
	st.Running = a.packRunning
	st.LastSyncedAt = a.packLastAt
	st.LastError = a.packLastErr
	a.packStateMu.Unlock()
	return st
}

func (a *AgentSkills) newCleanupBackupDir() string {
	return filepath.Join(a.home, ".agents", "backup", "cleanup-"+time.Now().UTC().Format("20060102-150405"))
}

func (a *AgentSkills) cleanConflictingSkills(backupDir string) []string {
	type rootEntry struct {
		label string
		dir   string
	}
	roots := []rootEntry{
		{label: "agents", dir: a.canonicalSkillsDir()},
		{label: "celia", dir: filepath.Join(a.home, ".celia", "skills")},
	}
	for _, entry := range a.allAgentSkillDirs() {
		roots = append(roots, rootEntry{label: entry.label, dir: entry.dir})
	}
	cleanedSet := map[string]bool{}
	a.mu.Lock()
	defer a.mu.Unlock()
	for _, root := range roots {
		for _, id := range conflictingSkillIDs {
			target := filepath.Join(root.dir, id)
			fi, err := os.Lstat(target)
			if err != nil {
				continue
			}
			if fi.Mode()&os.ModeSymlink != 0 {
				if os.Remove(target) == nil {
					cleanedSet[id] = true
				}
				continue
			}
			if err := os.MkdirAll(backupDir, 0o755); err != nil {
				continue
			}
			dst := filepath.Join(backupDir, root.label+"-"+id)
			if _, err := os.Lstat(dst); err == nil {
				dst = filepath.Join(backupDir, root.label+"-"+id+"-"+time.Now().UTC().Format("150405"))
			}
			if moveDir(target, dst) == nil {
				cleanedSet[id] = true
			}
		}
	}
	cleaned := make([]string, 0, len(cleanedSet))
	for id := range cleanedSet {
		cleaned = append(cleaned, id)
	}
	sort.Strings(cleaned)
	return cleaned
}

func chmodSkillScripts(dir string) {
	_ = filepath.WalkDir(dir, func(p string, d fs.DirEntry, err error) error {
		if err != nil || d.IsDir() {
			return nil
		}
		rel, rerr := filepath.Rel(dir, p)
		if rerr != nil {
			return nil
		}
		sl := filepath.ToSlash(rel)
		if !strings.HasPrefix(sl, "bin/") && !strings.HasPrefix(sl, "scripts/") &&
			!strings.Contains(sl, "/bin/") && !strings.Contains(sl, "/scripts/") {
			return nil
		}
		name := d.Name()
		ext := strings.ToLower(filepath.Ext(name))
		if ext == ".py" || ext == ".mjs" || ext == ".sh" || (ext == "" && strings.ToLower(name) == name) {
			_ = os.Chmod(p, 0o755)
		}
		return nil
	})
}

func (a *AgentSkills) wireAgentSkillLinks(force bool, backupDir string) {
	canonical := a.canonicalSkillsDir()
	entries, err := os.ReadDir(canonical)
	if err != nil {
		return
	}
	var validIDs []string
	for _, e := range entries {
		name := e.Name()
		if strings.HasPrefix(name, ".") {
			continue
		}
		if hasSkillMD(filepath.Join(canonical, name)) {
			validIDs = append(validIDs, name)
		}
	}
	sort.Strings(validIDs)

	a.mu.Lock()
	defer a.mu.Unlock()
	for _, targetDir := range a.allAgentSkillDirs() {
		if err := os.MkdirAll(targetDir.dir, 0o755); err != nil {
			continue
		}
		if items, err := os.ReadDir(targetDir.dir); err == nil {
			for _, it := range items {
				p := filepath.Join(targetDir.dir, it.Name())
				fi, lerr := os.Lstat(p)
				if lerr != nil || fi.Mode()&os.ModeSymlink == 0 {
					continue
				}
				linkTarget, rerr := os.Readlink(p)
				if rerr != nil || !strings.Contains(linkTarget, ".agents") {
					continue
				}
				if _, serr := os.Stat(p); serr != nil {
					_ = os.Remove(p)
				}
			}
		}
		for _, id := range validIDs {
			if movesSkillsAside(targetDir.agent) && a.skillOff(targetDir.agent, id) {
				continue
			}
			src := filepath.Join(canonical, id)
			dst := filepath.Join(targetDir.dir, id)
			if fi, lerr := os.Lstat(dst); lerr == nil {
				if fi.Mode()&os.ModeSymlink != 0 {
					if cleanSkillPath(dst) == cleanSkillPath(src) {
						continue
					}
					if err := os.Remove(dst); err != nil {
						continue
					}
				} else if force || isDefaultSkill(id) {
					if err := os.MkdirAll(backupDir, 0o755); err != nil {
						continue
					}
					bk := filepath.Join(backupDir, targetDir.label+"-"+id)
					if _, err := os.Lstat(bk); err == nil {
						bk = filepath.Join(backupDir, targetDir.label+"-"+id+"-"+time.Now().UTC().Format("150405"))
					}
					if err := moveDir(dst, bk); err != nil {
						continue
					}
				} else {
					continue
				}
			}
			_ = os.Symlink(src, dst)
		}
	}
}

// SyncDefaultPack installs/updates the curated skills pack into ~/.agents/skills, cleans conflicting skills,
// and symlinks all canonical skills into every supported agent's skills folder.
func (a *AgentSkills) SyncDefaultPack(force, cleanConflicts bool) DefaultPackStatus {
	a.packMu.Lock()
	defer a.packMu.Unlock()

	a.packStateMu.Lock()
	a.packRunning = true
	a.packStateMu.Unlock()
	defer func() {
		a.packStateMu.Lock()
		a.packRunning = false
		a.packStateMu.Unlock()
	}()

	canonical := a.canonicalSkillsDir()
	backupDir := a.newCleanupBackupDir()
	var added, updated, cleaned []string
	firstErr := ""
	setErr := func(msg string) {
		if firstErr == "" && msg != "" {
			firstErr = msg
		}
	}

	if err := os.MkdirAll(canonical, 0o755); err != nil {
		setErr(err.Error())
	}

	// 1) Embedded offline skill: ponytail
	for _, spec := range defaultSkillSpecs {
		if spec.Embedded == "" {
			continue
		}
		skillDir := filepath.Join(canonical, spec.ID)
		existed := hasSkillMD(skillDir)
		if !existed || force {
			a.mu.Lock()
			err := os.MkdirAll(skillDir, 0o755)
			if err == nil {
				err = os.WriteFile(filepath.Join(skillDir, skillFile), []byte(spec.Embedded), 0o644)
			}
			a.mu.Unlock()
			if err != nil {
				setErr(spec.ID + ": " + err.Error())
			} else if existed {
				updated = append(updated, spec.ID)
			} else {
				added = append(added, spec.ID)
			}
		}
	}

	// 2) Clean conflicting/superseded skills
	if cleanConflicts {
		cleaned = a.cleanConflictingSkills(backupDir)
	}

	// 3) Download missing (or all if force) GitHub skills grouped by repo
	type repoKey struct{ owner, name string }
	groups := map[repoKey][]defaultSkillSpec{}
	var order []repoKey
	for _, spec := range defaultSkillSpecs {
		if spec.Embedded != "" {
			continue
		}
		if !force && hasSkillMD(filepath.Join(canonical, spec.ID)) {
			continue
		}
		k := repoKey{owner: spec.Owner, name: spec.Name}
		if _, ok := groups[k]; !ok {
			order = append(order, k)
		}
		groups[k] = append(groups[k], spec)
	}

	now := time.Now().UTC().Format(time.RFC3339)
	for _, k := range order {
		if a.snapshot == nil {
			setErr("snapshot downloader unavailable")
			break
		}
		repo := Repo{Owner: k.owner, Name: k.name}
		tmp, err := a.tmpDir()
		if err != nil {
			setErr(repo.slug() + ": " + err.Error())
			continue
		}
		snap, err := a.snapshot(repo, tmp)
		if err != nil {
			os.RemoveAll(tmp)
			setErr(repo.slug() + ": " + err.Error())
			continue
		}
		for _, spec := range groups[k] {
			stage := filepath.Join(tmp, "stage-"+spec.ID)
			if err := snap.extract(spec.Path, stage); err != nil {
				setErr(spec.ID + ": " + err.Error())
				continue
			}
			if !hasSkillMD(stage) {
				setErr(spec.ID + ": missing " + skillFile)
				continue
			}
			meta, _ := json.MarshalIndent(SkillSource{Repo: repo.slug(), Ref: "", Path: spec.Path, InstalledAt: now}, "", "  ")
			if err := os.WriteFile(filepath.Join(stage, sourceFile), meta, 0o644); err != nil {
				setErr(spec.ID + ": " + err.Error())
				continue
			}
			chmodSkillScripts(stage)

			target := filepath.Join(canonical, spec.ID)
			a.mu.Lock()
			existed := false
			if fi, lerr := os.Lstat(target); lerr == nil {
				existed = true
				if fi.Mode()&os.ModeSymlink != 0 {
					err = os.Remove(target)
				} else {
					err = moveDir(target, filepath.Join(tmp, "old-"+spec.ID))
				}
			}
			if err == nil {
				err = moveDir(stage, target)
			}
			a.mu.Unlock()
			if err != nil {
				setErr(spec.ID + ": " + err.Error())
				continue
			}
			if existed {
				updated = append(updated, spec.ID)
			} else {
				added = append(added, spec.ID)
			}
		}
		snap.close()
		os.RemoveAll(tmp)
	}

	// 4) Symlink all canonical skills into every agent skills directory
	a.wireAgentSkillLinks(force, backupDir)

	// 5) Refresh status and persist marker if complete
	st := a.scanDefaultPackLocked()
	if added == nil {
		added = []string{}
	}
	if updated == nil {
		updated = []string{}
	}
	if cleaned == nil {
		cleaned = []string{}
	}
	sort.Strings(added)
	sort.Strings(updated)
	st.Added = added
	st.Updated = updated
	st.Cleaned = cleaned
	st.LastSyncedAt = now
	st.LastError = firstErr
	if firstErr != "" {
		st.Success = false
		st.Error = firstErr
	}
	if len(st.Missing) == 0 && firstErr == "" {
		_ = writeJSONAtomic(a.defaultPackMarkerPath(), defaultPackMarker{
			Version:     defaultSkillsPackVersion,
			CompletedAt: now,
		})
	}

	a.packStateMu.Lock()
	a.packLastAt = now
	a.packLastErr = firstErr
	a.packStateMu.Unlock()
	return st
}

// EnsureDefaultPackAsync runs a non-blocking startup check: local symlink/conflict upkeep if already complete,
// otherwise a full background sync.
func (a *AgentSkills) EnsureDefaultPackAsync() {
	var marker defaultPackMarker
	if data, err := os.ReadFile(a.defaultPackMarkerPath()); err == nil {
		_ = json.Unmarshal(data, &marker)
	}
	st := a.scanDefaultPackLocked()
	if marker.Version == defaultSkillsPackVersion && len(st.Missing) == 0 {
		go func() {
			a.packMu.Lock()
			defer a.packMu.Unlock()
			backupDir := a.newCleanupBackupDir()
			if len(st.Conflicts) > 0 {
				a.cleanConflictingSkills(backupDir)
			}
			a.wireAgentSkillLinks(false, backupDir)
		}()
		return
	}
	go a.SyncDefaultPack(false, true)
}
