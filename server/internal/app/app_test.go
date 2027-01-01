package app

import (
	"bytes"
	"context"
	"encoding/base64"
	"encoding/json"
	"fmt"
	"image"
	"image/color"
	"image/png"
	"io"
	"mime/multipart"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"strings"
	"testing"
	"time"

	"github.com/coder/websocket"
	"gorm.io/driver/sqlite"
	"gorm.io/gorm"
	"gorm.io/gorm/logger"
)

type harness struct {
	a                      *App
	t                      *testing.T
	owner, one, two, three string
	users                  []User
}

func setup(t *testing.T) *harness {
	t.Helper()
	var db *gorm.DB
	var e error
	c := Config{Driver: "sqlite", Storage: t.TempDir(), Key: base64.StdEncoding.EncodeToString(bytes.Repeat([]byte{7}, 32))}
	if dsn := os.Getenv("TEST_DB_DSN"); dsn != "" {
		c.Driver = os.Getenv("TEST_DB_DRIVER")
		c.DSN = dsn
		a, err := Open(c)
		if err != nil {
			t.Fatal(err)
		}
		db = a.DB
		for _, model := range []any{&User{}, &Role{}, &Session{}, &Conversation{}, &Member{}, &Invitation{}, &Message{}, &Attachment{}, &Hidden{}, &Pin{}, &Reaction{}, &Media{}, &Poll{}, &Vote{}, &Contact{}, &Block{}, &Story{}, &Report{}, &Setting{}, &Notification{}, &Device{}, &Audit{}} {
			_ = db.Migrator().DropTable(model)
		}
	} else {
		db, e = gorm.Open(sqlite.Open(filepath.Join(t.TempDir(), "test.db")), &gorm.Config{TranslateError: true, Logger: logger.Default.LogMode(logger.Silent)})
		if e != nil {
			t.Fatal(e)
		}
	}
	a, e := New(db, c)
	if e != nil {
		t.Fatal(e)
	}
	if e = a.Migrate(); e != nil {
		t.Fatal(e)
	}
	h := &harness{a: a, t: t}
	for i, name := range []string{"owner", "alice", "bob", "carol"} {
		role := uint64(2)
		if i == 0 {
			role = 1
		}
		u := User{Email: name + "@example.org", Username: name, Name: name, RoleID: role, Password: hashPassword("long-password-123"), AllowInvites: true}
		if e = a.DB.Create(&u).Error; e != nil {
			t.Fatal(e)
		}
		token := randomToken(32)
		if e = a.DB.Create(&Session{ID: tokenHash(token), UserID: u.ID, ExpiresAt: time.Now().Add(time.Hour)}).Error; e != nil {
			t.Fatal(e)
		}
		h.users = append(h.users, u)
		switch i {
		case 0:
			h.owner = token
		case 1:
			h.one = token
		case 2:
			h.two = token
		case 3:
			h.three = token
		}
	}
	return h
}
func (h *harness) call(token, method, path string, body any, status int) json.RawMessage {
	h.t.Helper()
	var b io.Reader
	if body != nil {
		data, e := json.Marshal(body)
		if e != nil {
			h.t.Fatal(e)
		}
		b = bytes.NewReader(data)
	}
	r := httptest.NewRequest(method, "/v1"+path, b)
	r.Header.Set("Authorization", "Bearer "+token)
	w := httptest.NewRecorder()
	h.a.Handler().ServeHTTP(w, r)
	if w.Code != status {
		h.t.Fatalf("%s %s: got %d want %d: %s", method, path, w.Code, status, w.Body.String())
	}
	return w.Body.Bytes()
}
func object(b []byte) map[string]any { v := map[string]any{}; _ = json.Unmarshal(b, &v); return v }
func mid(b []byte) uint64            { return uint64(object(b)["id"].(float64)) }
func (h *harness) direct() uint64 {
	return mid(h.call(h.one, "POST", "/conversations", map[string]any{"kind": "direct", "identity": "bob"}, 201))
}
func (h *harness) send(cid uint64, client, body string) uint64 {
	return mid(h.call(h.one, "POST", fmt.Sprintf("/conversations/%d/messages", cid), map[string]any{"kind": "text", "body": body, "client_id": client}, 201))
}
func TestMessagesPaginationAuthorizationAndEncryption(t *testing.T) {
	h := setup(t)
	cid := h.direct()
	ids := []uint64{}
	for i := 0; i < 5; i++ {
		ids = append(ids, h.send(cid, fmt.Sprintf("message-%d", i), fmt.Sprintf("سلام %d", i)))
	}
	path := fmt.Sprintf("/conversations/%d/messages", cid)
	h.call(h.three, "GET", path, nil, 404)
	var first []map[string]any
	_ = json.Unmarshal(h.call(h.two, "GET", path+"?limit=2", nil, 200), &first)
	if len(first) != 2 || uint64(first[0]["id"].(float64)) != ids[4] {
		t.Fatal(first)
	}
	var next []map[string]any
	_ = json.Unmarshal(h.call(h.two, "GET", fmt.Sprintf("%s?limit=2&before=%d", path, ids[3]), nil, 200), &next)
	if len(next) != 2 || uint64(next[0]["id"].(float64)) != ids[2] {
		t.Fatal(next)
	}
	h.call(h.one, "POST", path, map[string]any{"kind": "text", "body": "duplicate", "client_id": "message-0"}, 200)
	var total int64
	h.a.DB.Model(&Message{}).Count(&total)
	if total != 5 {
		t.Fatal("idempotency failed")
	}
	var m Message
	h.a.DB.First(&m, ids[0])
	if strings.Contains(m.Body, "سلام") || h.a.unseal(m.Body) != "سلام 0" {
		t.Fatal("plaintext persisted")
	}
	h.call(h.two, "PATCH", fmt.Sprintf("/messages/%d", ids[0]), map[string]any{"body": "hacked"}, 403)
	h.call(h.one, "PATCH", fmt.Sprintf("/messages/%d", ids[0]), map[string]any{"body": "ویرایش", "caption": ""}, 200)
	h.call(h.two, "DELETE", fmt.Sprintf("/messages/%d?scope=self", ids[0]), nil, 200)
	var all []any
	_ = json.Unmarshal(h.call(h.two, "GET", path, nil, 200), &all)
	if len(all) != 4 {
		t.Fatal("hide failed")
	}
	h.call(h.one, "DELETE", fmt.Sprintf("/messages/%d?scope=all", ids[1]), nil, 200)
	h.call(h.three, "GET", fmt.Sprintf("/media/%d", 1), nil, 404)
}
func TestInvitationsPrivacyAndChannelPermissions(t *testing.T) {
	h := setup(t)
	cid := mid(h.call(h.one, "POST", "/conversations", map[string]any{"kind": "channel", "title": "خصوصی", "visibility": "private", "slug": "private_test"}, 201))
	path := fmt.Sprintf("/conversations/%d", cid)
	h.call(h.two, "POST", "/conversations/join", map[string]string{"slug": "private_test"}, 404)
	h.call(h.three, "POST", path+"/invite", map[string]string{"identity": "bob"}, 404)
	h.call(h.two, "PATCH", "/me", map[string]bool{"allow_invites": false}, 200)
	h.call(h.one, "POST", path+"/invite", map[string]string{"identity": "bob"}, 403)
	h.call(h.two, "PATCH", "/me", map[string]bool{"allow_invites": true}, 200)
	inv := mid(h.call(h.one, "POST", path+"/invite", map[string]string{"identity": "bob@example.org"}, 201))
	h.call(h.two, "GET", path, nil, 404)
	h.call(h.two, "POST", fmt.Sprintf("/invitations/%d", inv), map[string]bool{"accept": true}, 200)
	h.call(h.two, "POST", path+"/messages", map[string]string{"client_id": "channel-01", "kind": "text", "body": "no permission"}, 403)
	if !bytes.Contains(h.call(h.two, "GET", "/conversations", nil, 200), []byte(`"can_post":false`)) {
		t.Fatal("plain channel member must see can_post=false")
	}
	h.call(h.one, "PATCH", fmt.Sprintf("%s/members/%d", path, h.users[2].ID), map[string]any{"permissions": map[string]bool{"post": true}}, 200)
	h.call(h.two, "POST", path+"/messages", map[string]string{"client_id": "channel-02", "kind": "text", "body": "allowed"}, 201)
	if !bytes.Contains(h.call(h.two, "GET", "/conversations", nil, 200), []byte(`"can_post":true`)) {
		t.Fatal("channel admin with post permission must see can_post=true")
	}
	list := h.call(h.one, "GET", "/conversations", nil, 200)
	if !bytes.Contains(list, []byte(`"unread_count":1`)) || !bytes.Contains(list, []byte("allowed")) {
		t.Fatalf("chat list must carry unread_count and last_message preview: %s", list)
	}
	h.call(h.two, "PATCH", "/me", map[string]any{"bio": "سلام بام"}, 200)
	if !bytes.Contains(h.call(h.one, "GET", "/users/lookup?identity=bob", nil, 200), []byte("سلام بام")) {
		t.Fatal("bio must be visible on public user")
	}
	h.call(h.two, "PATCH", fmt.Sprintf("%s/members/%d", path, h.users[1].ID), map[string]any{"permissions": map[string]bool{"manage_admins": true}}, 403)
	h.call(h.one, "PATCH", path, map[string]any{"visibility": "public"}, 200)
	h.call(h.owner, "PATCH", fmt.Sprintf("/admin/conversations/%d", cid), map[string]any{"explore": true, "badge": "pink"}, 200)
	h.call(h.one, "POST", path+"/messages", map[string]any{"client_id": "channel-poll", "kind": "poll", "body": "گزینه؟", "options": []string{"الف", "ب"}}, 201)
	var poll Message
	h.a.DB.Where("kind = ?", "poll").First(&poll)
	h.call(h.two, "POST", fmt.Sprintf("/messages/%d/vote", poll.ID), map[string]int{"choice": 1}, 200)
	h.call(h.two, "POST", fmt.Sprintf("/messages/%d/vote", poll.ID), map[string]int{"choice": 0}, 200)
	var votes int64
	h.a.DB.Model(&Vote{}).Count(&votes)
	if votes != 1 {
		t.Fatal("duplicate vote")
	}
}
func TestRolesOwnerSafetyAndRevocation(t *testing.T) {
	h := setup(t)
	h.call(h.one, "GET", "/admin/users", nil, 403)
	h.call(h.owner, "PATCH", fmt.Sprintf("/admin/users/%d", h.users[0].ID), map[string]bool{"banned": true}, 409)
	role := mid(h.call(h.owner, "POST", "/admin/roles", map[string]any{"name": "restricted", "permissions": map[string]bool{"chat.send": true}, "limits": map[string]int{"text": 4}}, 200))
	h.call(h.owner, "PATCH", fmt.Sprintf("/admin/users/%d", h.users[1].ID), map[string]any{"role_id": role, "badge": "red"}, 200)
	h.call(h.one, "GET", "/me", nil, 401)
	h.one = stringField(h.call("", "POST", "/auth/login", map[string]string{"email": "alice@example.org", "password": "long-password-123"}, 200), "token")
	h.call(h.one, "POST", "/admin/roles", map[string]any{"name": "evil", "permissions": map[string]bool{"admin.users": true}}, 403)
	h.call(h.owner, "DELETE", fmt.Sprintf("/admin/roles/%d", role), nil, 409)
}
func stringField(b []byte, k string) string { return object(b)[k].(string) }
func TestEncryptedMediaRangeAndTamper(t *testing.T) {
	h := setup(t)
	data := bytes.Repeat([]byte("0123456789abcdef"), 10000)
	f, e := os.CreateTemp(h.a.Config.Storage, "encrypted-")
	if e != nil {
		t.Fatal(e)
	}
	size, e := h.a.writeEncrypted(f, bytes.NewReader(data), 77, int64(len(data)))
	if e != nil {
		t.Fatal(e)
	}
	_ = f.Close()
	m := Media{ID: 77, Path: filepath.Base(f.Name()), Size: size}
	reader, e := h.a.openEncrypted(m)
	if e != nil {
		t.Fatal(e)
	}
	if _, e = reader.Seek(chunkSize-10, io.SeekStart); e != nil {
		t.Fatal(e)
	}
	part := make([]byte, 200)
	if _, e = io.ReadFull(reader, part); e != nil || !bytes.Equal(part, data[chunkSize-10:chunkSize+190]) {
		t.Fatal("range failed", e)
	}
	_ = reader.Close()
	raw, _ := os.ReadFile(f.Name())
	if bytes.Contains(raw, data[:100]) {
		t.Fatal("plaintext file")
	}
	raw[headerSize+20] ^= 1
	_ = os.WriteFile(f.Name(), raw, 0600)
	reader, e = h.a.openEncrypted(m)
	if e != nil {
		t.Fatal(e)
	}
	defer reader.Close()
	if _, e = reader.Read(make([]byte, 10)); e == nil {
		t.Fatal("tampering accepted")
	}
}
func TestRetentionProtectsAvatarsAndKeepsRecentReferences(t *testing.T) {
	for _, mode := range []string{"messages", "files", "both"} {
		t.Run(mode, func(t *testing.T) {
			h := setup(t)
			cid := h.direct()
			old := time.Now().Add(-30 * 24 * time.Hour)
			files := []Media{}
			for i, purpose := range []string{"avatar", "attachment", "attachment"} {
				m := Media{OwnerID: h.users[1].ID, Kind: "image", Purpose: purpose, Name: fmt.Sprintf("%d.jpg", i), Path: fmt.Sprintf("%d.bin", i), Size: 1, CreatedAt: old}
				if e := h.a.DB.Create(&m).Error; e != nil {
					t.Fatal(e)
				}
				_ = os.WriteFile(filepath.Join(h.a.Config.Storage, m.Path), []byte{1}, 0600)
				files = append(files, m)
			}
			h.a.DB.Model(&User{}).Where("id = ?", h.users[1].ID).Update("avatar_id", files[0].ID)
			m := Message{ConversationID: cid, SenderID: h.users[1].ID, ClientID: "old-media", Kind: "image", CreatedAt: old}
			h.a.DB.Create(&m)
			h.a.DB.Create(&Attachment{MessageID: m.ID, MediaID: files[1].ID})
			recent := Message{ConversationID: cid, SenderID: h.users[1].ID, ClientID: "new-media", Kind: "image"}
			h.a.DB.Create(&recent)
			h.a.DB.Create(&Attachment{MessageID: recent.ID, MediaID: files[2].ID})
			preview, e := h.a.Prune(7, mode, true)
			if e != nil || !preview.DryRun {
				t.Fatal(e)
			}
			if _, e = h.a.Prune(7, mode, false); e != nil {
				t.Fatal(e)
			}
			if _, e = os.Stat(filepath.Join(h.a.Config.Storage, files[0].Path)); e != nil {
				t.Fatal("avatar removed")
			}
			if _, e = os.Stat(filepath.Join(h.a.Config.Storage, files[2].Path)); e != nil {
				t.Fatal("recent reference removed")
			}
			_, e = os.Stat(filepath.Join(h.a.Config.Storage, files[1].Path))
			if mode == "messages" && e != nil {
				t.Fatal("message-only removed file")
			}
			if mode != "messages" && !os.IsNotExist(e) {
				t.Fatal("retention failed to unlink file")
			}
			var count int64
			h.a.DB.Model(&Message{}).Where("id = ?", m.ID).Count(&count)
			if mode == "files" && count != 1 {
				t.Fatal("files-only removed message")
			}
			if mode != "files" && count != 0 {
				t.Fatal("old message retained")
			}
		})
	}
}
func TestAvatarUploadAndAuthenticatedDownload(t *testing.T) {
	h := setup(t)
	img := image.NewRGBA(image.Rect(0, 0, 20, 20))
	img.Set(1, 1, color.RGBA{R: 100, A: 255})
	var photo bytes.Buffer
	_ = png.Encode(&photo, img)
	var body bytes.Buffer
	mp := multipart.NewWriter(&body)
	part, _ := mp.CreateFormFile("file", "profile.png")
	_, _ = part.Write(photo.Bytes())
	_ = mp.Close()
	r := httptest.NewRequest("POST", "/v1/media?purpose=avatar", &body)
	r.Header.Set("Authorization", "Bearer "+h.one)
	r.Header.Set("Content-Type", mp.FormDataContentType())
	w := httptest.NewRecorder()
	h.a.Handler().ServeHTTP(w, r)
	if w.Code != 201 {
		t.Fatal(w.Code, w.Body.String())
	}
	fid := mid(w.Body.Bytes())
	h.call(h.one, "PUT", "/me/avatar", map[string]uint64{"media_id": fid}, 200)
	h.call(h.two, "GET", fmt.Sprintf("/media/%d", fid), nil, 200)
	h.call("", "GET", fmt.Sprintf("/media/%d", fid), nil, 401)
}
func TestWebSocketFanoutAndNotificationInbox(t *testing.T) {
	h := setup(t)
	cid := h.direct()
	srv := httptest.NewServer(h.a.Handler())
	defer srv.Close()
	ctx, cancel := context.WithTimeout(context.Background(), 8*time.Second)
	defer cancel()
	conn, _, e := websocket.Dial(ctx, "ws"+strings.TrimPrefix(srv.URL, "http")+"/v1/socket", &websocket.DialOptions{HTTPHeader: http.Header{"Authorization": []string{"Bearer " + h.two}}})
	if e != nil {
		t.Fatal(e)
	}
	defer conn.CloseNow()
	_, _, e = conn.Read(ctx)
	if e != nil {
		t.Fatal(e)
	}
	h.send(cid, "socket-msg-01", "notification")
	_, data, e := conn.Read(ctx)
	if e != nil || !bytes.Contains(data, []byte("message.created")) {
		t.Fatal(e, string(data))
	}
	var ns []Notification
	_ = json.Unmarshal(h.call(h.two, "GET", "/notifications", nil, 200), &ns)
	if len(ns) != 1 || ns[0].ConversationID != cid || ns[0].SenderID != h.users[1].ID {
		t.Fatal("missing durable notification")
	}
	var own []Notification
	_ = json.Unmarshal(h.call(h.one, "GET", "/notifications", nil, 200), &own)
	if len(own) != 0 {
		t.Fatal("sender must not be notified about their own message")
	}
	// The same physical device switching accounts takes its token along.
	h.call(h.one, "PUT", "/devices/device-1234", map[string]string{"token": "fcm-token-1234567890"}, 200)
	h.call(h.two, "PUT", "/devices/device-1234", map[string]string{"token": "fcm-token-1234567890"}, 200)
	var dev Device
	if e := h.a.DB.First(&dev, "id = ?", "device-1234").Error; e != nil || dev.UserID != h.users[2].ID {
		t.Fatal("device token did not follow the signed-in account")
	}
}

func TestStoryAudienceAndRoleTextLimit(t *testing.T) {
	h := setup(t)
	media := Media{OwnerID: h.users[1].ID, Purpose: "story", Kind: "image", Path: "story.bin", Size: 1}
	if e := h.a.DB.Create(&media).Error; e != nil {
		t.Fatal(e)
	}
	h.call(h.one, "POST", "/stories", map[string]any{"media_id": media.ID, "caption": "فقط مخاطبان", "audience": "contacts"}, 201)
	var before []any
	_ = json.Unmarshal(h.call(h.two, "GET", "/stories", nil, 200), &before)
	if len(before) != 0 {
		t.Fatal("contacts story visible to stranger")
	}
	h.call(h.one, "POST", "/contacts", map[string]string{"identity": "bob@example.org"}, 201)
	var after []any
	_ = json.Unmarshal(h.call(h.two, "GET", "/stories", nil, 200), &after)
	if len(after) != 1 {
		t.Fatal("contact cannot see story")
	}
	h.call(h.two, "PUT", fmt.Sprintf("/blocks/%d", h.users[1].ID), nil, 200)
	var blocked []any
	_ = json.Unmarshal(h.call(h.two, "GET", "/stories", nil, 200), &blocked)
	if len(blocked) != 0 {
		t.Fatal("blocked author visible")
	}
	role := Role{Name: "short-text", Permissions: `{"chat.send":true}`, Limits: `{"text":4}`}
	if e := h.a.DB.Create(&role).Error; e != nil {
		t.Fatal(e)
	}
	h.a.DB.Model(&User{}).Where("id = ?", h.users[3].ID).Update("role_id", role.ID)
	h.call(h.three, "POST", "/stories", map[string]any{"media_id": media.ID, "audience": "public"}, 403)
	cid := mid(h.call(h.one, "POST", "/conversations", map[string]string{"kind": "direct", "identity": "carol"}, 201))
	h.call(h.three, "POST", fmt.Sprintf("/conversations/%d/messages", cid), map[string]string{"client_id": "too-long-message", "kind": "text", "body": "12345"}, 400)
	h.call(h.three, "POST", fmt.Sprintf("/conversations/%d/messages", cid), map[string]string{"client_id": "fits-length-message", "kind": "text", "body": "۱۲۳۴"}, 201)
}
func TestAttachmentCountForwardAccessAndRange(t *testing.T) {
	h := setup(t)
	cid := h.direct()
	ids := []uint64{}
	for i := 0; i < 5; i++ {
		m := Media{OwnerID: h.users[1].ID, Kind: "image", Purpose: "attachment", Name: "photo.png", MIME: "image/png", Path: fmt.Sprintf("photo-%d.bin", i)}
		if e := h.a.DB.Create(&m).Error; e != nil {
			t.Fatal(e)
		}
		f, e := os.Create(filepath.Join(h.a.Config.Storage, m.Path))
		if e != nil {
			t.Fatal(e)
		}
		data := []byte("example-photo-content")
		m.Size, e = h.a.writeEncrypted(f, bytes.NewReader(data), m.ID, 100)
		f.Close()
		if e != nil {
			t.Fatal(e)
		}
		h.a.DB.Save(&m)
		ids = append(ids, m.ID)
	}
	path := fmt.Sprintf("/conversations/%d/messages", cid)
	h.call(h.one, "POST", path, map[string]any{"client_id": "five-images-rejected", "kind": "image", "media_ids": ids}, 400)
	msg := mid(h.call(h.one, "POST", path, map[string]any{"client_id": "four-images-accepted", "kind": "image", "media_ids": ids[:4]}, 201))
	h.call(h.two, "POST", path, map[string]any{"client_id": "stolen-file-rejected", "kind": "image", "media_ids": ids[:1]}, 403)
	h.call(h.three, "GET", fmt.Sprintf("/media/%d", ids[0]), nil, 404)
	r := httptest.NewRequest("GET", fmt.Sprintf("/v1/media/%d", ids[0]), nil)
	r.Header.Set("Authorization", "Bearer "+h.two)
	r.Header.Set("Range", "bytes=2-6")
	w := httptest.NewRecorder()
	h.a.Handler().ServeHTTP(w, r)
	if w.Code != 206 || w.Body.String() != "ample" {
		t.Fatal(w.Code, w.Body.String())
	}
	other := mid(h.call(h.one, "POST", "/conversations", map[string]string{"kind": "direct", "identity": "carol"}, 201))
	h.call(h.one, "POST", fmt.Sprintf("/conversations/%d/messages", other), map[string]any{"client_id": "forward-four-photos", "forward_id": msg}, 201)
	h.call(h.three, "GET", fmt.Sprintf("/media/%d", ids[0]), nil, 200)
}

func TestCORSAllowAllOrigins(t *testing.T) {
	h := setup(t)
	r := httptest.NewRequest("OPTIONS", "/v1/auth/login", nil)
	r.Header.Set("Origin", "https://example.com")
	r.Header.Set("Access-Control-Request-Method", "POST")
	r.Header.Set("Access-Control-Request-Headers", "authorization, content-type")
	w := httptest.NewRecorder()
	h.a.Handler().ServeHTTP(w, r)
	if w.Code != 204 || w.Header().Get("Access-Control-Allow-Origin") != "*" {
		t.Fatalf("preflight: %d %q", w.Code, w.Header().Get("Access-Control-Allow-Origin"))
	}
	r = httptest.NewRequest("GET", "/healthz", nil)
	r.Header.Set("Origin", "https://another.example")
	w = httptest.NewRecorder()
	h.a.Handler().ServeHTTP(w, r)
	if w.Header().Get("Access-Control-Allow-Origin") != "*" {
		t.Fatal("healthz missing CORS header")
	}
}

func TestReportReasonEncryptionAndAccess(t *testing.T) {
	h := setup(t)
	cid := h.direct()
	message := h.send(cid, "report-message-01", "content")
	h.call(h.two, "POST", "/reports", map[string]any{"target_type": "message", "target_id": message, "category": "spam", "reason": "گزارش خصوصی"}, 201)
	h.call(h.two, "POST", "/reports", map[string]any{"target_type": "message", "target_id": message, "category": "bogus", "reason": "x"}, 400)
	h.call(h.two, "GET", "/admin/reports", nil, 403)
	var stored Report
	if e := h.a.DB.First(&stored).Error; e != nil {
		t.Fatal(e)
	}
	if strings.Contains(stored.Reason, "گزارش") || h.a.unseal(stored.Reason) != "گزارش خصوصی" {
		t.Fatal("report stored as plaintext")
	}
	raw := h.call(h.owner, "GET", "/admin/reports", nil, 200)
	for _, want := range []string{`"category":"spam"`, `"detail"`, `"content"`, `"reporter"`, `"target_user"`, `"conversation"`} {
		if !bytes.Contains(raw, []byte(want)) {
			t.Fatalf("admin report detail missing %s: %s", want, raw)
		}
	}
	var reports []Report
	_ = json.Unmarshal(raw, &reports)
	if len(reports) != 1 || reports[0].Reason != "گزارش خصوصی" || reports[0].Category != "spam" {
		t.Fatal("admin cannot read report")
	}
	// Delete one report: gone for good, target untouched, second delete 404,
	// and a plain user may not delete or clear reports.
	h.call(h.two, "DELETE", fmt.Sprintf("/admin/reports/%d", reports[0].ID), nil, 403)
	h.call(h.owner, "DELETE", fmt.Sprintf("/admin/reports/%d", reports[0].ID), nil, 200)
	h.call(h.owner, "DELETE", fmt.Sprintf("/admin/reports/%d", reports[0].ID), nil, 404)
	reports = nil
	_ = json.Unmarshal(h.call(h.owner, "GET", "/admin/reports", nil, 200), &reports)
	if len(reports) != 0 {
		t.Fatal("deleted report still listed")
	}
	// Clear all reports at once.
	h.call(h.two, "POST", "/reports", map[string]any{"target_type": "message", "target_id": message, "reason": "یک"}, 201)
	h.call(h.two, "POST", "/reports", map[string]any{"target_type": "user", "target_id": h.users[1].ID, "reason": "دو"}, 201)
	h.call(h.two, "DELETE", "/admin/reports", nil, 403)
	cleared := h.call(h.owner, "DELETE", "/admin/reports", nil, 200)
	if !bytes.Contains(cleared, []byte(`"count":2`)) {
		t.Fatalf("clear must report removed count: %s", cleared)
	}
	reports = nil
	_ = json.Unmarshal(h.call(h.owner, "GET", "/admin/reports", nil, 200), &reports)
	if len(reports) != 0 {
		t.Fatal("cleared reports still listed")
	}
}

func TestSeenReceipts(t *testing.T) {
	h := setup(t)
	cid := h.direct()
	mid1 := h.send(cid, "seen-client-1", "hello seen")
	list := h.call(h.one, "GET", fmt.Sprintf("/conversations/%d/messages", cid), nil, 200)
	if !bytes.Contains(list, []byte(`"seen_count":0`)) {
		t.Fatalf("unseen message must report seen_count 0: %s", list)
	}
	h.call(h.two, "POST", fmt.Sprintf("/conversations/%d/read", cid), map[string]any{"message_id": mid1}, 200)
	list = h.call(h.one, "GET", fmt.Sprintf("/conversations/%d/messages", cid), nil, 200)
	if !bytes.Contains(list, []byte(`"seen_count":1`)) || !bytes.Contains(list, []byte(`"username":"bob"`)) {
		t.Fatalf("seen message must report reader: %s", list)
	}
}

func TestUploadCancelPreventsSave(t *testing.T) {
	h := setup(t)
	upload := func(uploadID string, status int) []byte {
		var body bytes.Buffer
		mp := multipart.NewWriter(&body)
		part, _ := mp.CreateFormFile("file", "note.txt")
		_, _ = part.Write([]byte("hello upload"))
		_ = mp.Close()
		r := httptest.NewRequest("POST", "/v1/media?kind=document&upload_id="+uploadID, &body)
		r.Header.Set("Authorization", "Bearer "+h.one)
		r.Header.Set("Content-Type", mp.FormDataContentType())
		w := httptest.NewRecorder()
		h.a.Handler().ServeHTTP(w, r)
		if w.Code != status {
			t.Fatalf("upload %s: got %d want %d: %s", uploadID, w.Code, status, w.Body.String())
		}
		return w.Body.Bytes()
	}
	// Cancel first: the upload must not be saved at all.
	h.call(h.one, "DELETE", "/media/by-upload/cancel-first-1", nil, 200)
	upload("cancel-first-1", 499)
	var n int64
	h.a.DB.Model(&Media{}).Where("upload_id = ?", "cancel-first-1").Count(&n)
	if n != 0 {
		t.Fatalf("cancelled upload left %d media rows", n)
	}
	// Cancel after completion (unreferenced): file and record are deleted.
	created := upload("cancel-after-1", 201)
	fid := mid(created)
	h.call(h.one, "DELETE", "/media/by-upload/cancel-after-1", nil, 200)
	h.call(h.one, "GET", fmt.Sprintf("/media/%d", fid), nil, 404)
}

func TestPinChatsLimitAndForcedChannel(t *testing.T) {
	h := setup(t)
	channel := mid(h.call(h.owner, "POST", "/conversations", map[string]any{"kind": "channel", "title": "اجباری", "visibility": "public", "slug": "forced_test"}, 201))
	h.call(h.one, "PUT", "/admin/forced-channel", map[string]any{"conversation_id": channel}, 403)
	h.call(h.owner, "PUT", "/admin/forced-channel", map[string]any{"conversation_id": channel}, 200)
	reg := h.call("", "POST", "/auth/register", map[string]string{"email": "new@example.org", "username": "newuser", "name": "New", "password": "long-password-123"}, 200)
	token := stringField(reg, "token")
	if !bytes.Contains(h.call(token, "GET", "/conversations", nil, 200), []byte("forced_test")) {
		t.Fatal("new user must auto-join forced channel")
	}
	ids := []uint64{channel}
	for i := 0; i < 5; i++ {
		ids = append(ids, mid(h.call(token, "POST", "/conversations", map[string]any{"kind": "group", "title": fmt.Sprintf("g%d", i), "visibility": "private", "slug": fmt.Sprintf("pin_group_%d", i)}, 201)))
	}
	for _, cid := range ids[:5] {
		h.call(token, "PUT", fmt.Sprintf("/conversations/%d/pin", cid), map[string]bool{"pinned": true}, 200)
	}
	h.call(token, "PUT", fmt.Sprintf("/conversations/%d/pin", ids[5]), map[string]bool{"pinned": true}, 409)
	list := h.call(token, "GET", "/conversations", nil, 200)
	if !bytes.Contains(list, []byte(`"pinned":true`)) {
		t.Fatalf("pinned flag missing: %s", list)
	}
	h.call(token, "PUT", fmt.Sprintf("/conversations/%d/pin", ids[0]), map[string]bool{"pinned": false}, 200)
	h.call(token, "PUT", fmt.Sprintf("/conversations/%d/pin", ids[5]), map[string]bool{"pinned": true}, 200)
}

func TestStorageS3BackendMaskedAndRoundTrip(t *testing.T) {
	h := setup(t)
	objects := map[string][]byte{}
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if !strings.HasPrefix(r.Header.Get("Authorization"), "AWS4-HMAC-SHA256 Credential=ak/") {
			w.WriteHeader(403)
			return
		}
		key := strings.TrimPrefix(r.URL.Path, "/bucket/")
		switch r.Method {
		case http.MethodPut:
			data, _ := io.ReadAll(r.Body)
			objects[key] = data
			w.WriteHeader(200)
		case http.MethodGet:
			data, ok := objects[key]
			if !ok {
				w.WriteHeader(404)
				return
			}
			_, _ = w.Write(data)
		case http.MethodDelete:
			delete(objects, key)
			w.WriteHeader(204)
		}
	}))
	defer srv.Close()
	body := map[string]any{"type": "s3", "endpoint": srv.URL, "region": "us-east-1", "bucket": "bucket", "access_key": "ak", "secret_key": "top-secret-value", "prefix": "baam", "path_style": true}
	out := h.call(h.owner, "PUT", "/admin/storage", body, 200)
	if bytes.Contains(out, []byte("top-secret-value")) || !bytes.Contains(out, []byte(`"secret_key_set":true`)) {
		t.Fatalf("secret must be masked: %s", out)
	}
	var setting Setting
	if e := h.a.DB.First(&setting, 3).Error; e != nil || strings.Contains(setting.Value, "top-secret-value") {
		t.Fatal("storage secret must be sealed at rest")
	}
	// Upload a document; it must land on S3, not local disk, and download back.
	var buf bytes.Buffer
	mp := multipart.NewWriter(&buf)
	part, _ := mp.CreateFormFile("file", "note.txt")
	_, _ = part.Write([]byte("hello storage"))
	_ = mp.Close()
	r := httptest.NewRequest("POST", "/v1/media?kind=document", &buf)
	r.Header.Set("Authorization", "Bearer "+h.one)
	r.Header.Set("Content-Type", mp.FormDataContentType())
	w := httptest.NewRecorder()
	h.a.Handler().ServeHTTP(w, r)
	if w.Code != 201 {
		t.Fatalf("upload: %d %s", w.Code, w.Body.String())
	}
	fid := mid(w.Body.Bytes())
	var m Media
	if e := h.a.DB.First(&m, fid).Error; e != nil || m.StorageID == "" || m.StorageID == "local" {
		t.Fatalf("media must record remote backend: %+v %v", m, e)
	}
	if _, e := os.Stat(filepath.Join(h.a.Config.Storage, m.Path)); !os.IsNotExist(e) {
		t.Fatal("remote file must not stay on local disk")
	}
	got := h.call(h.one, "GET", fmt.Sprintf("/media/%d", fid), nil, 200)
	if string(got) != "hello storage" {
		t.Fatalf("download mismatch: %q", got)
	}
	h.call(h.one, "DELETE", fmt.Sprintf("/media/%d", fid), nil, 200)
	for key := range objects {
		if strings.Contains(key, m.Path) {
			t.Fatal("deleted media must be removed from S3")
		}
	}
	// Switching back to local keeps working for new files.
	h.call(h.owner, "PUT", "/admin/storage", map[string]any{"type": "local"}, 200)
}

func TestTextStoryAndDailyRoleLimit(t *testing.T) {
	h := setup(t)
	// Member role: at most 2 stories per day.
	var role Role
	if e := h.a.DB.First(&role, 2).Error; e != nil {
		t.Fatal(e)
	}
	role.Limits = `{"story_daily":2}`
	if e := h.a.DB.Save(&role).Error; e != nil {
		t.Fatal(e)
	}
	h.call(h.one, "POST", "/stories", map[string]any{"media_id": 0, "caption": "سلام دنیا", "audience": "public"}, 201)
	h.call(h.one, "POST", "/stories", map[string]any{"media_id": 0, "caption": "دومی", "audience": "contacts"}, 201)
	h.call(h.one, "POST", "/stories", map[string]any{"media_id": 0, "caption": "سومی", "audience": "public"}, 429)
	list := h.call(h.two, "GET", "/stories", nil, 200)
	if !bytes.Contains(list, []byte(`"kind":"text"`)) || !bytes.Contains(list, []byte("سلام دنیا")) {
		t.Fatalf("text story must be listed: %s", list)
	}
	// Empty text story is invalid; owner is not capped by the member limit.
	h.call(h.owner, "POST", "/stories", map[string]any{"media_id": 0, "caption": " ", "audience": "public"}, 400)
}

func TestAdminEditBadgeKeepsSession(t *testing.T) {
	h := setup(t)
	alice := h.users[1]
	// Admin dialog re-sends unchanged email/role/banned plus a new badge/name.
	h.call(h.owner, "PATCH", fmt.Sprintf("/admin/users/%d", alice.ID), map[string]any{
		"name": "Alice New", "badge": "blue", "email": alice.Email,
		"username": alice.Username, "role_id": alice.RoleID, "banned": false,
	}, 200)
	h.call(h.one, "GET", "/me", nil, 200)
	// A real role change still ends sessions.
	carol := h.users[3]
	role := mid(h.call(h.owner, "POST", "/admin/roles", map[string]any{"name": "vip", "permissions": map[string]bool{"chat.send": true}, "limits": map[string]int{}}, 200))
	h.call(h.owner, "PATCH", fmt.Sprintf("/admin/users/%d", carol.ID), map[string]any{"role_id": role}, 200)
	h.call(h.three, "GET", "/me", nil, 401)
}

func TestHubEmitFullQueueDropsEventKeepsConnection(t *testing.T) {
	hub := NewHub()
	ctx, cancel := context.WithCancel(context.Background())
	defer cancel()
	c := &socketClient{send: make(chan []byte, 1), ctx: ctx, cancel: cancel}
	hub.users[1] = map[*socketClient]bool{c: true}
	hub.Emit(1, map[string]any{"type": "one"})
	hub.Emit(1, map[string]any{"type": "two"}) // queue full: drop, don't cancel
	select {
	case <-ctx.Done():
		t.Fatal("full send queue must not cancel the socket connection")
	default:
	}
	if len(c.send) != 1 {
		t.Fatalf("expected 1 queued event, got %d", len(c.send))
	}
}

func TestEditWindowDeletePurgeClearDeleteSelfChannelViewsSeenPage(t *testing.T) {
	h := setup(t)
	cid := h.direct()
	old := h.send(cid, "edit-old-1", "old")
	h.a.DB.Model(&Message{}).Where("id = ?", old).Update("created_at", time.Now().Add(-25*time.Hour))
	h.call(h.one, "PATCH", fmt.Sprintf("/messages/%d", old), map[string]any{"body": "late"}, 403)
	// Delete is always allowed and fully removes the row (no tombstone).
	h.call(h.one, "DELETE", fmt.Sprintf("/messages/%d?scope=all", old), nil, 200)
	var n int64
	h.a.DB.Model(&Message{}).Where("id = ?", old).Count(&n)
	if n != 0 {
		t.Fatal("deleted message must be fully removed")
	}
	keep := h.send(cid, "keep-msg-1", "keep")
	// One-sided clear: two loses history, one keeps it.
	h.call(h.two, "POST", fmt.Sprintf("/conversations/%d/clear", cid), nil, 200)
	var mine, theirs []any
	_ = json.Unmarshal(h.call(h.two, "GET", fmt.Sprintf("/conversations/%d/messages", cid), nil, 200), &mine)
	_ = json.Unmarshal(h.call(h.one, "GET", fmt.Sprintf("/conversations/%d/messages", cid), nil, 200), &theirs)
	if len(mine) != 0 || len(theirs) != 1 {
		t.Fatalf("clear must be one-sided: mine=%d theirs=%d", len(mine), len(theirs))
	}
	// One-sided delete: chat leaves two's list only; new message revives it.
	h.call(h.two, "DELETE", fmt.Sprintf("/conversations/%d?scope=self", cid), nil, 200)
	if bytes.Contains(h.call(h.two, "GET", "/conversations", nil, 200), []byte(fmt.Sprintf(`"id":%d`, cid))) {
		t.Fatal("deleted private chat must leave my list")
	}
	if !bytes.Contains(h.call(h.one, "GET", "/conversations", nil, 200), []byte(fmt.Sprintf(`"id":%d`, cid))) {
		t.Fatal("peer must keep the chat")
	}
	h.send(cid, "revive-msg", "back")
	if !bytes.Contains(h.call(h.two, "GET", "/conversations", nil, 200), []byte(fmt.Sprintf(`"id":%d`, cid))) {
		t.Fatal("new message must revive the chat")
	}
	_ = keep
	// Channel views + seen pagination.
	ch := mid(h.call(h.one, "POST", "/conversations", map[string]any{"kind": "channel", "title": "عمومی", "visibility": "public", "slug": "views_test"}, 201))
	h.call(h.two, "POST", "/conversations/join", map[string]string{"slug": "views_test"}, 200)
	post := mid(h.call(h.one, "POST", fmt.Sprintf("/conversations/%d/messages", ch), map[string]any{"kind": "text", "body": "post", "client_id": "views-post"}, 201))
	h.call(h.two, "GET", fmt.Sprintf("/conversations/%d/messages", ch), nil, 200)
	h.call(h.two, "GET", fmt.Sprintf("/conversations/%d/messages", ch), nil, 200)
	body := h.call(h.one, "GET", fmt.Sprintf("/conversations/%d/messages", ch), nil, 200)
	if !bytes.Contains(body, []byte(`"views":1`)) {
		t.Fatalf("channel post must carry views=1: %s", body)
	}
	if !bytes.Contains(h.call(h.one, "GET", "/conversations", nil, 200), []byte(`"member_count":2`)) {
		t.Fatal("conversation list must carry member_count=2")
	}
	h.call(h.two, "POST", fmt.Sprintf("/conversations/%d/read", ch), map[string]any{"message_id": post}, 200)
	seen := h.call(h.one, "GET", fmt.Sprintf("/messages/%d/seen?limit=1", post), nil, 200)
	if !bytes.Contains(seen, []byte("bob")) {
		t.Fatalf("seen page must list reader: %s", seen)
	}
}

func TestAllowedReactionsRestriction(t *testing.T) {
	h := setup(t)
	ch := mid(h.call(h.one, "POST", "/conversations", map[string]any{"kind": "channel", "title": "ری‌اکشن", "visibility": "public", "slug": "react_test"}, 201))
	h.call(h.two, "POST", "/conversations/join", map[string]string{"slug": "react_test"}, 200)
	post := mid(h.call(h.one, "POST", fmt.Sprintf("/conversations/%d/messages", ch), map[string]any{"kind": "text", "body": "x", "client_id": "react-post"}, 201))
	h.call(h.one, "PATCH", fmt.Sprintf("/conversations/%d", ch), map[string]any{"allowed_reactions": []string{"🔥", "🖕"}}, 200)
	h.call(h.two, "PUT", fmt.Sprintf("/messages/%d/reaction", post), map[string]string{"emoji": "😂"}, 403)
	h.call(h.two, "PUT", fmt.Sprintf("/messages/%d/reaction", post), map[string]string{"emoji": "🖕"}, 200)
}

func TestStoryViewersOwnerOnly(t *testing.T) {
	h := setup(t)
	story := mid(h.call(h.one, "POST", "/stories", map[string]any{"media_id": 0, "caption": "hi", "audience": "public"}, 201))
	h.call(h.two, "POST", fmt.Sprintf("/stories/%d/view", story), nil, 200)
	h.call(h.two, "POST", fmt.Sprintf("/stories/%d/view", story), nil, 200)
	h.call(h.two, "GET", fmt.Sprintf("/stories/%d/viewers", story), nil, 403)
	body := h.call(h.one, "GET", fmt.Sprintf("/stories/%d/viewers?after=0&limit=1", story), nil, 200)
	if !bytes.Contains(body, []byte("bob")) {
		t.Fatalf("owner must see viewer once: %s", body)
	}
	if !bytes.Contains(h.call(h.one, "GET", "/stories", nil, 200), []byte(`"view_count":1`)) {
		t.Fatal("owner story list must carry view_count=1")
	}
}

func TestCompressImageDataShrinksLargePhoto(t *testing.T) {
	im := image.NewRGBA(image.Rect(0, 0, 3000, 2000))
	for y := 0; y < 2000; y++ {
		for x := 0; x < 3000; x++ {
			n := uint32(x*2654435761 + y*40503); n ^= n >> 13; im.Set(x, y, color.RGBA{uint8(n), uint8(n >> 8), uint8(n >> 16), 255})
		}
	}
	var buf bytes.Buffer
	if err := png.Encode(&buf, im); err != nil {
		t.Fatal(err)
	}
	out, mimeType := compressImageData(buf.Bytes(), "png", 1920)
	if mimeType != "image/jpeg" || len(out) >= buf.Len() {
		t.Fatalf("expected smaller jpeg, got mime=%q %d vs %d", mimeType, len(out), buf.Len())
	}
	cfg, format, err := image.DecodeConfig(bytes.NewReader(out))
	if err != nil || format != "jpeg" || cfg.Width != 1920 {
		t.Fatalf("unexpected output %v %q %dx%d", err, format, cfg.Width, cfg.Height)
	}
	if _, mimeType := compressImageData(buf.Bytes(), "gif", 1920); mimeType != "" {
		t.Fatal("gif must stay untouched")
	}
}
