package tokenopt

import (
	"bytes"
	"crypto/rand"
	"crypto/sha256"
	"encoding/hex"
	"encoding/json"
	"io"
	"net"
	"net/http"
	"net/http/httputil"
	"net/url"
	"strconv"
	"strings"
	"sync"
	"time"
)

const (
	maxProxyBodyBytes   = 32 << 20
	statsFlushInterval  = 5 * time.Second
	defaultAnthropicURL = "https://api.anthropic.com"
	defaultOpenAIURL    = "https://api.openai.com"
)

// Proxy is a loopback-only, fail-open HTTP reverse proxy that compresses oversized tool outputs deterministically
// and preserves prompt-cache stability across Anthropic and OpenAI-compatible agent requests.
type Proxy struct {
	mgr    *Manager
	secret string
	addr   string
	ln     net.Listener
	srv    *http.Server

	mu            sync.RWMutex
	customTargets map[string]*url.URL
}

func newProxy(mgr *Manager) *Proxy {
	buf := make([]byte, 24)
	_, _ = rand.Read(buf)
	return &Proxy{
		mgr:           mgr,
		secret:        hex.EncodeToString(buf),
		customTargets: map[string]*url.URL{},
	}
}

func (p *Proxy) start() error {
	ln, err := net.Listen("tcp", "127.0.0.1:0")
	if err != nil {
		return err
	}
	p.ln = ln
	p.addr = ln.Addr().String()
	p.srv = &http.Server{
		Handler:           p,
		ReadHeaderTimeout: 15 * time.Second,
	}
	go func() {
		_ = p.srv.Serve(ln)
	}()
	return nil
}

func (p *Proxy) close() {
	if p.srv != nil {
		_ = p.srv.Close()
	}
}

func (p *Proxy) anthropicURL() string {
	if p == nil || p.addr == "" || !p.mgr.Config().ProxyEnabled {
		return ""
	}
	return "http://" + p.addr + "/p/" + p.secret + "/anthropic"
}

func (p *Proxy) openAIURL() string {
	if p == nil || p.addr == "" || !p.mgr.Config().ProxyEnabled {
		return ""
	}
	return "http://" + p.addr + "/p/" + p.secret + "/openai"
}

func (p *Proxy) wrapCustomURL(baseURL string) string {
	if p == nil || p.addr == "" || !p.mgr.Config().ProxyEnabled {
		return baseURL
	}
	trimmed := strings.TrimRight(strings.TrimSpace(baseURL), "/")
	if trimmed == "" {
		return baseURL
	}
	u, err := url.Parse(trimmed)
	if err != nil || (u.Scheme != "http" && u.Scheme != "https") || u.Host == "" {
		return baseURL
	}
	host := strings.ToLower(u.Hostname())
	if host == "127.0.0.1" || host == "localhost" || host == "::1" {
		return baseURL
	}
	if pHost, _, err := net.SplitHostPort(p.addr); err == nil && host == strings.ToLower(pHost) && u.Port() != "" {
		if _, pPort, perr := net.SplitHostPort(p.addr); perr == nil && u.Port() == pPort {
			return baseURL
		}
	}
	sum := sha256.Sum256([]byte(trimmed))
	key := hex.EncodeToString(sum[:])[:12]
	p.mu.Lock()
	p.customTargets[key] = u
	p.mu.Unlock()
	return "http://" + p.addr + "/p/" + p.secret + "/c/" + key
}

// ServeHTTP enforces the random path secret and allowlisted upstream targets before forwarding.
func (p *Proxy) ServeHTTP(w http.ResponseWriter, r *http.Request) {
	prefix := "/p/" + p.secret + "/"
	if !strings.HasPrefix(r.URL.Path, prefix) {
		http.Error(w, "forbidden", http.StatusForbidden)
		return
	}
	rest := strings.TrimPrefix(r.URL.Path, prefix)

	var target *url.URL
	var fwdPath string
	switch {
	case rest == "anthropic" || strings.HasPrefix(rest, "anthropic/"):
		target, _ = url.Parse(defaultAnthropicURL)
		fwdPath = strings.TrimPrefix(rest, "anthropic")
	case rest == "openai" || strings.HasPrefix(rest, "openai/"):
		target, _ = url.Parse(defaultOpenAIURL)
		fwdPath = strings.TrimPrefix(rest, "openai")
	case strings.HasPrefix(rest, "c/"):
		after := strings.TrimPrefix(rest, "c/")
		key, tail, _ := strings.Cut(after, "/")
		p.mu.RLock()
		t, ok := p.customTargets[key]
		p.mu.RUnlock()
		if !ok || t == nil {
			http.Error(w, "unknown target", http.StatusNotFound)
			return
		}
		target = t
		if tail != "" {
			fwdPath = "/" + tail
		}
	default:
		http.Error(w, "unknown route", http.StatusNotFound)
		return
	}
	if fwdPath == "" {
		fwdPath = "/"
	}

	p.forward(w, r, target, fwdPath)
}

func (p *Proxy) forward(w http.ResponseWriter, r *http.Request, target *url.URL, fwdPath string) {
	cfg := p.mgr.Config()
	if r.Method == http.MethodPost && cfg.ProxyEnabled && r.Body != nil {
		isMessages := strings.HasSuffix(fwdPath, "/messages")
		isResponses := strings.HasSuffix(fwdPath, "/responses")
		isCompletions := strings.HasSuffix(fwdPath, "/chat/completions")
		if isMessages || isResponses || isCompletions {
			rawBody, err := io.ReadAll(io.LimitReader(r.Body, maxProxyBodyBytes+1))
			_ = r.Body.Close()
			if err == nil && len(rawBody) <= maxProxyBodyBytes {
				bodyToSend := rawBody
				compressedCount := 0
				savedTokens := 0
				if cfg.CompressToolOutputs {
					sessionKey := proxySessionKey(r)
					var rewritten []byte
					var changed bool
					switch {
					case isMessages:
						rewritten, changed, compressedCount, savedTokens = p.rewriteAnthropicMessages(rawBody, sessionKey)
					case isResponses:
						rewritten, changed, compressedCount, savedTokens = p.rewriteOpenAIResponses(rawBody, sessionKey)
					case isCompletions:
						rewritten, changed, compressedCount, savedTokens = p.rewriteOpenAIChatCompletions(rawBody, sessionKey)
					}
					if changed {
						bodyToSend = rewritten
					}
				}
				p.mgr.recordProxyStats(1, compressedCount, savedTokens)
				r.Body = io.NopCloser(bytes.NewReader(bodyToSend))
				r.ContentLength = int64(len(bodyToSend))
				r.Header.Set("Content-Length", strconv.Itoa(len(bodyToSend)))
			} else if err == nil {
				r.Body = io.NopCloser(bytes.NewReader(rawBody))
				r.ContentLength = int64(len(rawBody))
				r.Header.Set("Content-Length", strconv.Itoa(len(rawBody)))
			}
		}
	}

	joinedPath := joinURLPath(target.Path, fwdPath)
	rawQuery := r.URL.RawQuery
	if target.RawQuery != "" && rawQuery != "" {
		rawQuery = target.RawQuery + "&" + rawQuery
	} else if target.RawQuery != "" {
		rawQuery = target.RawQuery
	}

	rp := &httputil.ReverseProxy{
		FlushInterval: -1,
		Director: func(req *http.Request) {
			req.URL.Scheme = target.Scheme
			req.URL.Host = target.Host
			req.Host = target.Host
			req.URL.Path = joinedPath
			req.URL.RawQuery = rawQuery
		},
	}
	rp.ServeHTTP(w, r)
}

func joinURLPath(base, tail string) string {
	b := strings.TrimRight(base, "/")
	t := strings.TrimLeft(tail, "/")
	if b == "" {
		return "/" + t
	}
	if t == "" {
		return b
	}
	return b + "/" + t
}

func proxySessionKey(r *http.Request) string {
	if s := strings.TrimSpace(r.Header.Get("x-claude-code-session-id")); s != "" {
		return s
	}
	if s := strings.TrimSpace(r.Header.Get("x-session-id")); s != "" {
		return s
	}
	if a := r.Header.Get("Authorization"); a != "" {
		sum := sha256.Sum256([]byte(a))
		return "auth-" + hex.EncodeToString(sum[:])[:8]
	}
	if k := r.Header.Get("x-api-key"); k != "" {
		sum := sha256.Sum256([]byte(k))
		return "key-" + hex.EncodeToString(sum[:])[:8]
	}
	return ""
}

func (p *Proxy) rewriteAnthropicMessages(raw []byte, sessionKey string) ([]byte, bool, int, int) {
	var top map[string]json.RawMessage
	if json.Unmarshal(raw, &top) != nil {
		return nil, false, 0, 0
	}
	msgsRaw, ok := top["messages"]
	if !ok {
		return nil, false, 0, 0
	}
	var msgs []map[string]json.RawMessage
	if json.Unmarshal(msgsRaw, &msgs) != nil {
		return nil, false, 0, 0
	}

	changed := false
	compressedCount := 0
	savedTokens := 0
	var usedTools []string
	cfg := p.mgr.Config()

	for i := range msgs {
		contentRaw, ok := msgs[i]["content"]
		if !ok {
			continue
		}
		var blocks []map[string]json.RawMessage
		if json.Unmarshal(contentRaw, &blocks) != nil {
			continue
		}
		msgChanged := false
		for j := range blocks {
			var bType string
			_ = json.Unmarshal(blocks[j]["type"], &bType)
			switch bType {
			case "tool_use":
				var name string
				if json.Unmarshal(blocks[j]["name"], &name) == nil && name != "" {
					usedTools = append(usedTools, name)
				}
			case "tool_result":
				var s string
				if json.Unmarshal(blocks[j]["content"], &s) == nil {
					if cfg.LoopGuard {
						p.mgr.exp.ObserveError(sessionKey, "", s)
					}
					if len(s) >= minCompressChars {
						res := CompressToolOutput(s, p.mgr.ccr)
						if res.Compressed {
							if enc, err := json.Marshal(res.Text); err == nil {
								blocks[j]["content"] = enc
								msgChanged = true
								compressedCount++
								savedTokens += res.SavedTokens
							}
						}
					}
					continue
				}
				var inner []map[string]json.RawMessage
				if json.Unmarshal(blocks[j]["content"], &inner) == nil {
					innerChanged := false
					for k := range inner {
						var it string
						_ = json.Unmarshal(inner[k]["type"], &it)
						if it != "text" {
							continue
						}
						var txt string
						if json.Unmarshal(inner[k]["text"], &txt) != nil {
							continue
						}
						if cfg.LoopGuard {
							p.mgr.exp.ObserveError(sessionKey, "", txt)
						}
						if len(txt) >= minCompressChars {
							res := CompressToolOutput(txt, p.mgr.ccr)
							if res.Compressed {
								if enc, err := json.Marshal(res.Text); err == nil {
									inner[k]["text"] = enc
									innerChanged = true
									compressedCount++
									savedTokens += res.SavedTokens
								}
							}
						}
					}
					if innerChanged {
						if enc, err := json.Marshal(inner); err == nil {
							blocks[j]["content"] = enc
							msgChanged = true
						}
					}
				}
			}
		}
		if msgChanged {
			if enc, err := json.Marshal(blocks); err == nil {
				msgs[i]["content"] = enc
				changed = true
			}
		}
	}

	if sessionKey != "" || len(usedTools) > 0 {
		p.mgr.exp.RecordTools(sessionKey, usedTools)
	}
	if !changed {
		return nil, false, 0, 0
	}
	encMsgs, err := json.Marshal(msgs)
	if err != nil {
		return nil, false, 0, 0
	}
	top["messages"] = encMsgs
	out, err := json.Marshal(top)
	if err != nil {
		return nil, false, 0, 0
	}
	return out, true, compressedCount, savedTokens
}

func (p *Proxy) rewriteOpenAIResponses(raw []byte, sessionKey string) ([]byte, bool, int, int) {
	var top map[string]json.RawMessage
	if json.Unmarshal(raw, &top) != nil {
		return nil, false, 0, 0
	}
	inputRaw, ok := top["input"]
	if !ok {
		return nil, false, 0, 0
	}
	var items []map[string]json.RawMessage
	if json.Unmarshal(inputRaw, &items) != nil {
		return nil, false, 0, 0
	}

	changed := false
	compressedCount := 0
	savedTokens := 0
	var usedTools []string
	cfg := p.mgr.Config()

	for i := range items {
		var itemType string
		_ = json.Unmarshal(items[i]["type"], &itemType)
		switch itemType {
		case "function_call":
			var name string
			if json.Unmarshal(items[i]["name"], &name) == nil && name != "" {
				usedTools = append(usedTools, name)
			}
		case "function_call_output":
			var outStr string
			if json.Unmarshal(items[i]["output"], &outStr) != nil {
				continue
			}
			if cfg.LoopGuard {
				p.mgr.exp.ObserveError(sessionKey, "", outStr)
			}
			if len(outStr) >= minCompressChars {
				res := CompressToolOutput(outStr, p.mgr.ccr)
				if res.Compressed {
					if enc, err := json.Marshal(res.Text); err == nil {
						items[i]["output"] = enc
						changed = true
						compressedCount++
						savedTokens += res.SavedTokens
					}
				}
			}
		}
	}

	if sessionKey != "" || len(usedTools) > 0 {
		p.mgr.exp.RecordTools(sessionKey, usedTools)
	}
	if !changed {
		return nil, false, 0, 0
	}
	encItems, err := json.Marshal(items)
	if err != nil {
		return nil, false, 0, 0
	}
	top["input"] = encItems
	out, err := json.Marshal(top)
	if err != nil {
		return nil, false, 0, 0
	}
	return out, true, compressedCount, savedTokens
}

func (p *Proxy) rewriteOpenAIChatCompletions(raw []byte, sessionKey string) ([]byte, bool, int, int) {
	var top map[string]json.RawMessage
	if json.Unmarshal(raw, &top) != nil {
		return nil, false, 0, 0
	}
	msgsRaw, ok := top["messages"]
	if !ok {
		return nil, false, 0, 0
	}
	var msgs []map[string]json.RawMessage
	if json.Unmarshal(msgsRaw, &msgs) != nil {
		return nil, false, 0, 0
	}

	changed := false
	compressedCount := 0
	savedTokens := 0
	cfg := p.mgr.Config()

	for i := range msgs {
		var role string
		_ = json.Unmarshal(msgs[i]["role"], &role)
		if role != "tool" {
			continue
		}
		var content string
		if json.Unmarshal(msgs[i]["content"], &content) != nil {
			continue
		}
		if cfg.LoopGuard {
			p.mgr.exp.ObserveError(sessionKey, "", content)
		}
		if len(content) >= minCompressChars {
			res := CompressToolOutput(content, p.mgr.ccr)
			if res.Compressed {
				if enc, err := json.Marshal(res.Text); err == nil {
					msgs[i]["content"] = enc
					changed = true
					compressedCount++
					savedTokens += res.SavedTokens
				}
			}
		}
	}

	if !changed {
		return nil, false, 0, 0
	}
	encMsgs, err := json.Marshal(msgs)
	if err != nil {
		return nil, false, 0, 0
	}
	top["messages"] = encMsgs
	out, err := json.Marshal(top)
	if err != nil {
		return nil, false, 0, 0
	}
	return out, true, compressedCount, savedTokens
}
