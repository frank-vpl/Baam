package app

import (
	"context"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
	"time"

	"github.com/coder/websocket"
)

func TestBrowserSocketAuthentication(t *testing.T) {
	h := setup(t)
	h.a.Config.WebOrigins = "https://web.example.org"
	srv := httptest.NewServer(h.a.Handler())
	defer srv.Close()
	defer h.a.Hub.Close()
	ctx, cancel := context.WithTimeout(context.Background(), 5*time.Second)
	defer cancel()
	conn, _, err := websocket.Dial(ctx, "ws"+strings.TrimPrefix(srv.URL, "http")+"/v1/socket", &websocket.DialOptions{
		HTTPHeader:   http.Header{"Origin": []string{"https://web.example.org"}},
		Subprotocols: []string{"baam", "baam-auth." + h.one},
	})
	if err != nil {
		t.Fatal(err)
	}
	defer conn.CloseNow()
	if conn.Subprotocol() != "baam" {
		t.Fatal("only the public baam subprotocol may be echoed")
	}
	_, data, err := conn.Read(ctx)
	if err != nil || !strings.Contains(string(data), `"type":"ready"`) {
		t.Fatalf("browser socket did not become ready: %s %v", data, err)
	}
	_, response, err := websocket.Dial(ctx, "ws"+strings.TrimPrefix(srv.URL, "http")+"/v1/socket", &websocket.DialOptions{
		HTTPHeader:   http.Header{"Origin": []string{"https://evil.invalid"}},
		Subprotocols: []string{"baam", "baam-auth." + h.one},
	})
	if err == nil || response == nil || response.StatusCode != http.StatusForbidden {
		t.Fatal("an unlisted browser origin must be rejected")
	}
	// REST must not accept WebSocket subprotocol authentication.
	r := httptest.NewRequest("GET", "/v1/me", nil)
	r.Header.Set("Sec-WebSocket-Protocol", "baam, baam-auth."+h.one)
	w := httptest.NewRecorder()
	h.a.Handler().ServeHTTP(w, r)
	if w.Code != http.StatusUnauthorized {
		t.Fatal("REST must not accept WebSocket subprotocol authentication")
	}
}
