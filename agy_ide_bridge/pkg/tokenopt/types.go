package tokenopt

// Config persists user toggles for Caveman, Headroom-style compression/CCR/proxy, and TokenEconomizer guards.
type Config struct {
	CavemanOutput       bool `json:"caveman_output"`
	ProxyEnabled        bool `json:"proxy_enabled"`
	CompressToolOutputs bool `json:"compress_tool_outputs"`
	LoopGuard           bool `json:"loop_guard"`
	LearnErrors         bool `json:"learn_errors"`
}

func defaultConfig() Config {
	return Config{
		CavemanOutput:       true,
		ProxyEnabled:        true,
		CompressToolOutputs: true,
		LoopGuard:           true,
		LearnErrors:         true,
	}
}

// Stats tracks cumulative observed savings and safety interventions across sessions.
type Stats struct {
	ProxyRequests         int    `json:"proxy_requests"`
	ToolOutputsCompressed int    `json:"tool_outputs_compressed"`
	TokensSavedProxy      int    `json:"tokens_saved_proxy"`
	LoopsRedirected       int    `json:"loops_redirected"`
	ProjectTipsLearned    int    `json:"project_tips_learned"`
	CCRStored             int    `json:"ccr_stored"`
	UpdatedAt             string `json:"updated_at"`
}

// ProjectTip stores a recurring error lesson promoted after appearing across 2+ sessions in one project.
type ProjectTip struct {
	Signature string   `json:"signature"`
	Hint      string   `json:"hint"`
	Count     int      `json:"count"`
	Sessions  []string `json:"sessions"`
	UpdatedAt string   `json:"updated_at"`
}

// StatusResponse is served by GET /api/token-opt/status and POST /config|reset-stats.
type StatusResponse struct {
	Success          bool     `json:"success"`
	Error            string   `json:"error,omitempty"`
	Config           Config   `json:"config"`
	Stats            Stats    `json:"stats"`
	ProxyListening   bool     `json:"proxy_listening"`
	ProxyAddr        string   `json:"proxy_addr,omitempty"`
	ProjectTipsCount int      `json:"project_tips_count"`
	UnusedTools      []string `json:"unused_tools"`
}

// ContextInput carries minimal metadata from /api/memory/context.
type ContextInput struct {
	Project string
	ChatID  string
	Message string
	Turn    int
	Quick   bool
	Mode    string
}

// ContextOutput holds compact guidance blocks injected into memory context.
type ContextOutput struct {
	CavemanLine  string
	ProjectHints []string
	LoopWarning  string
}
