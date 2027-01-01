package app

import (
	"net/http"
	"net/url"
	"strings"
)

// canonicalWebOrigin accepts only exact http(s) origins (no wildcard/path).
func canonicalWebOrigin(raw string) string {
	u, err := url.Parse(strings.TrimSpace(raw))
	if err != nil || u.Host == "" || u.User != nil || (u.Scheme != "https" && u.Scheme != "http") || (u.Path != "" && u.Path != "/") || u.RawQuery != "" || u.Fragment != "" || strings.ContainsAny(u.Host, "*?\\") {
		return ""
	}
	return strings.ToLower(u.Scheme + "://" + u.Host)
}

// webSocketOriginPatterns returns host patterns for coder/websocket from the
// exact WEB_ORIGINS allow-list (e.g. https://web.baamapp.org).
func (a *App) webSocketOriginPatterns() []string {
	var patterns []string
	for _, raw := range strings.Split(a.Config.WebOrigins, ",") {
		if origin := canonicalWebOrigin(raw); origin != "" {
			if u, err := url.Parse(origin); err == nil {
				patterns = append(patterns, u.Host)
			}
		}
	}
	return patterns
}

// The browser WebSocket API cannot set Authorization. Carry the opaque token
// in an offered subprotocol, never in the URL or the negotiated response.
// Only this exact upgrade route accepts it; REST authentication is unchanged
// and the existing CORS "*" policy for REST is preserved.
func (a *App) browserSocket() http.HandlerFunc {
	handler := a.wrap(true, a.socket)
	return func(w http.ResponseWriter, r *http.Request) {
		if r.Header.Get("Authorization") == "" && strings.EqualFold(r.Header.Get("Upgrade"), "websocket") {
			var token string
			var baam bool
			for _, protocol := range strings.Split(r.Header.Get("Sec-WebSocket-Protocol"), ",") {
				protocol = strings.TrimSpace(protocol)
				if protocol == "baam" {
					baam = true
				}
				if strings.HasPrefix(protocol, "baam-auth.") {
					token = strings.TrimPrefix(protocol, "baam-auth.")
				}
			}
			if baam && token != "" && len(token) <= 128 {
				r = r.Clone(r.Context())
				r.Header = r.Header.Clone()
				r.Header.Set("Authorization", "Bearer "+token)
			}
		}
		handler(w, r)
	}
}
