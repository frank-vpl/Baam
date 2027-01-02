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
		for _, model := range []any{&User{}, &Role{}, &Session{}, &Conversation{}, &Member{}, &Invitation{}, &Message{}, &Attachment{}, &Hidden{}, &Pin{}, &Reaction{}, &Media{}, &Poll{}, &Vote{}, &Contact{}, &Block{}, &Story{}, &Report{}, &Setting{}, &Notification{}, &Device{}, &Audit{}, &ForcedMembership{}, &ReactionNotification{}, &StoryView{}, &MessageView{}, &IdentityName{}, &ConversationBan{}} {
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
	// Clients need sender_id on the event itself (chat sound must not
	// beep for my own messages without refetching the conversation).
	if !bytes.Contains(data, []byte(fmt.Sprintf(`"sender_id":%d`, h.users[1].ID))) {
		t.Fatal("message.created must carry sender_id", string(data))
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
	h.call(h.three, "POST", "/conversations/join", map[string]string{"slug": "views_test"}, 200)
	h.call(h.three, "POST", fmt.Sprintf("/conversations/%d/read", ch), map[string]any{"message_id": post}, 200)
	seen := h.call(h.one, "GET", fmt.Sprintf("/messages/%d/seen?limit=1", post), nil, 200)
	if !bytes.Contains(seen, []byte("bob")) {
		t.Fatalf("seen page must list reader: %s", seen)
	}
	var seenPage []map[string]any
	_ = json.Unmarshal(seen, &seenPage)
	if len(seenPage) != 1 {
		t.Fatalf("seen first page wrong: %v", seenPage)
	}
	seenAfter := uint64(seenPage[0]["id"].(float64))
	var seenPage2 []map[string]any
	_ = json.Unmarshal(h.call(h.one, "GET",
		fmt.Sprintf("/messages/%d/seen?limit=1&after=%d", post, seenAfter), nil, 200), &seenPage2)
	if len(seenPage2) != 1 || uint64(seenPage2[0]["id"].(float64)) <= seenAfter {
		t.Fatalf("seen pagination wrong: %v", seenPage2)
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
			n := uint32(x*2654435761 + y*40503)
			n ^= n >> 13
			im.Set(x, y, color.RGBA{uint8(n), uint8(n >> 8), uint8(n >> 16), 255})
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

func (h *harness) listChats(token string) []map[string]any {
	h.t.Helper()
	var cs []map[string]any
	if e := json.Unmarshal(h.call(token, "GET", "/conversations?limit=100", nil, 200), &cs); e != nil {
		h.t.Fatal(e)
	}
	return cs
}
func chatIDs(cs []map[string]any) []uint64 {
	ids := make([]uint64, 0, len(cs))
	for _, c := range cs {
		ids = append(ids, uint64(c["id"].(float64)))
	}
	return ids
}
func containsID(ids []uint64, want uint64) bool {
	for _, id := range ids {
		if id == want {
			return true
		}
	}
	return false
}
func (h *harness) count(model any, where string, args ...any) int64 {
	h.t.Helper()
	var n int64
	q := h.a.DB.Model(model)
	if where != "" {
		q = q.Where(where, args...)
	}
	if e := q.Count(&n).Error; e != nil {
		h.t.Fatal(e)
	}
	return n
}
func (h *harness) sendAs(token string, cid uint64, client, body string) uint64 {
	h.t.Helper()
	return mid(h.call(token, "POST", fmt.Sprintf("/conversations/%d/messages", cid),
		map[string]any{"kind": "text", "body": body, "client_id": client}, 201))
}

func TestDeferredDirectChatCreation(t *testing.T) {
	h := setup(t)
	// Opening a private chat with deferred=true persists nothing.
	opened := object(h.call(h.one, "POST", "/conversations",
		map[string]any{"kind": "direct", "identity": "bob", "deferred": true}, 200))
	if opened["id"].(float64) != 0 || opened["deferred"] != true ||
		opened["peer_username"] != "bob" || opened["title"] != "bob" ||
		uint64(opened["peer_id"].(float64)) != h.users[2].ID {
		t.Fatalf("deferred view wrong: %v", opened)
	}
	if n := h.count(&Conversation{}, ""); n != 0 {
		t.Fatalf("deferred open persisted %d conversations", n)
	}
	if got := h.call(h.two, "GET", "/conversations", nil, 200); string(got) != "[]\n" {
		t.Fatalf("peer list must be empty array, got %s", got)
	}
	if len(h.listChats(h.one)) != 0 {
		t.Fatal("opener list must not contain the deferred chat")
	}
	// A failed first message must not create the chat either.
	h.call(h.one, "POST", "/conversations/direct/messages",
		map[string]any{"identity": "bob", "kind": "text", "body": "  ", "client_id": "deferred-empty"}, 400)
	h.call(h.one, "POST", "/conversations/direct/messages",
		map[string]any{"identity": "bob", "kind": "poll", "body": "؟", "options": []string{"a", "b"}, "client_id": "deferred-poll"}, 400)
	h.call(h.one, "POST", "/conversations/direct/messages",
		map[string]any{"identity": "alice", "kind": "text", "body": "self", "client_id": "deferred-self"}, 403)
	h.call(h.one, "POST", "/conversations/direct/messages",
		map[string]any{"identity": "nobody_here", "kind": "text", "body": "hi", "client_id": "deferred-none"}, 404)
	if n := h.count(&Conversation{}, ""); n != 0 {
		t.Fatalf("failed first messages persisted %d conversations", n)
	}
	// First successful message creates conversation + message together.
	sent := object(h.call(h.one, "POST", "/conversations/direct/messages",
		map[string]any{"identity": "bob", "kind": "text", "body": "سلام باب", "client_id": "deferred-1"}, 201))
	cid := uint64(sent["conversation_id"].(float64))
	if cid == 0 || sent["body"] != "سلام باب" {
		t.Fatalf("first direct message wrong: %v", sent)
	}
	if n := h.count(&Conversation{}, ""); n != 1 {
		t.Fatalf("want 1 conversation, got %d", n)
	}
	if n := h.count(&Member{}, "conversation_id = ?", cid); n != 2 {
		t.Fatalf("want 2 members, got %d", n)
	}
	if !containsID(chatIDs(h.listChats(h.one)), cid) || !containsID(chatIDs(h.listChats(h.two)), cid) {
		t.Fatal("created direct chat must appear in both lists")
	}
	// Idempotent retry: same client_id, no duplicate chat or message.
	retry := object(h.call(h.one, "POST", "/conversations/direct/messages",
		map[string]any{"identity": "@bob", "kind": "text", "body": "سلام باب", "client_id": "deferred-1"}, 200))
	if uint64(retry["id"].(float64)) != uint64(sent["id"].(float64)) ||
		uint64(retry["conversation_id"].(float64)) != cid {
		t.Fatalf("retry must return the original message: %v", retry)
	}
	if h.count(&Conversation{}, "") != 1 || h.count(&Message{}, "") != 1 {
		t.Fatal("retry duplicated the conversation or message")
	}
	// Deferred open now returns the real conversation.
	again := object(h.call(h.one, "POST", "/conversations",
		map[string]any{"kind": "direct", "identity": "bob", "deferred": true}, 200))
	if uint64(again["id"].(float64)) != cid || again["deferred"] == true {
		t.Fatalf("deferred open of existing chat wrong: %v", again)
	}
	// Blocked peer: neither deferred open nor first message creates.
	h.call(h.one, "PUT", fmt.Sprintf("/blocks/%d", h.users[3].ID), nil, 200)
	h.call(h.one, "POST", "/conversations",
		map[string]any{"kind": "direct", "identity": "carol", "deferred": true}, 403)
	h.call(h.one, "POST", "/conversations/direct/messages",
		map[string]any{"identity": "carol", "kind": "text", "body": "hi", "client_id": "deferred-blocked"}, 403)
	h.call(h.one, "DELETE", fmt.Sprintf("/blocks/%d", h.users[3].ID), nil, 200)
	if n := h.count(&Conversation{}, ""); n != 1 {
		t.Fatalf("blocked direct created a conversation: %d", n)
	}
	// Legacy clients (no deferred flag) still create immediately, but
	// the empty direct chat stays out of both lists until a message.
	legacy := mid(h.call(h.one, "POST", "/conversations",
		map[string]any{"kind": "direct", "identity": "carol"}, 201))
	if containsID(chatIDs(h.listChats(h.one)), legacy) || containsID(chatIDs(h.listChats(h.three)), legacy) {
		t.Fatal("empty legacy direct chat must not pollute lists")
	}
	h.sendAs(h.one, legacy, "legacy-first", "hi carol")
	if !containsID(chatIDs(h.listChats(h.three)), legacy) {
		t.Fatal("direct chat must appear after first message")
	}
	// Deferred is direct-only.
	h.call(h.one, "POST", "/conversations",
		map[string]any{"kind": "group", "title": "g", "visibility": "private", "deferred": true}, 400)
}

func TestConversationListSortingPinnedAndPagination(t *testing.T) {
	h := setup(t)
	direct := uint64(object(h.call(h.one, "POST", "/conversations/direct/messages",
		map[string]any{"identity": "bob", "kind": "text", "body": "d1", "client_id": "sort-direct-1"}, 201))["conversation_id"].(float64))
	group := mid(h.call(h.one, "POST", "/conversations",
		map[string]any{"kind": "group", "title": "گروه", "visibility": "private", "slug": "sort_group"}, 201))
	channel := mid(h.call(h.one, "POST", "/conversations",
		map[string]any{"kind": "channel", "title": "کانال", "visibility": "public", "slug": "sort_channel"}, 201))
	emptyGroup := mid(h.call(h.one, "POST", "/conversations",
		map[string]any{"kind": "group", "title": "خالی", "visibility": "private", "slug": "sort_empty"}, 201))
	emptyDirect := mid(h.call(h.one, "POST", "/conversations",
		map[string]any{"kind": "direct", "identity": "carol"}, 201))

	h.sendAs(h.one, group, "sort-group-1", "g1")
	h.sendAs(h.one, channel, "sort-channel-1", "c1")
	// Latest activity first; empty group last; empty direct excluded.
	want := []uint64{channel, group, direct, emptyGroup}
	if got := chatIDs(h.listChats(h.one)); fmt.Sprint(got) != fmt.Sprint(want) {
		t.Fatalf("activity order: got %v want %v", got, want)
	}
	// New message bumps its chat to the top.
	h.sendAs(h.two, direct, "sort-direct-2", "d2")
	if got := chatIDs(h.listChats(h.one)); got[0] != direct {
		t.Fatalf("new message must bump chat to top: %v", got)
	}
	// Pinned first even when another chat is more recent.
	h.call(h.one, "PUT", fmt.Sprintf("/conversations/%d/pin", channel), map[string]bool{"pinned": true}, 200)
	h.sendAs(h.one, group, "sort-group-2", "g2")
	got := chatIDs(h.listChats(h.one))
	if got[0] != channel || got[1] != group || got[2] != direct || got[3] != emptyGroup {
		t.Fatalf("pinned-first order wrong: %v", got)
	}
	// Pinning the empty direct chat makes it appear (pinned section);
	// unpinning hides it again.
	h.call(h.one, "PUT", fmt.Sprintf("/conversations/%d/pin", emptyDirect), map[string]bool{"pinned": true}, 200)
	if !containsID(chatIDs(h.listChats(h.one)), emptyDirect) {
		t.Fatal("pinned empty direct chat must be listed")
	}
	h.call(h.one, "PUT", fmt.Sprintf("/conversations/%d/pin", emptyDirect), map[string]bool{"pinned": false}, 200)
	if containsID(chatIDs(h.listChats(h.one)), emptyDirect) {
		t.Fatal("unpinned empty direct chat must leave the list")
	}
	// Pagination with before=<last id of previous page> walks the
	// activity order without repeats; pinned only on the first page.
	var page1 []map[string]any
	_ = json.Unmarshal(h.call(h.one, "GET", "/conversations?limit=2", nil, 200), &page1)
	ids1 := chatIDs(page1)
	var page2 []map[string]any
	_ = json.Unmarshal(h.call(h.one, "GET", fmt.Sprintf("/conversations?limit=2&before=%d", ids1[len(ids1)-1]), nil, 200), &page2)
	ids2 := chatIDs(page2)
	all := append(ids1, ids2...)
	if fmt.Sprint(all) != fmt.Sprint([]uint64{channel, group, direct, emptyGroup}) {
		t.Fatalf("pagination order wrong: %v + %v", ids1, ids2)
	}
	// Clearing my history keeps the chat listed (activity remains)
	// but drops my preview; the peer keeps theirs.
	h.call(h.one, "POST", fmt.Sprintf("/conversations/%d/clear", direct), nil, 200)
	for _, c := range h.listChats(h.one) {
		if uint64(c["id"].(float64)) == direct && c["last_message"] != nil {
			t.Fatalf("cleared chat must have no preview for me: %v", c)
		}
	}
	found := false
	for _, c := range h.listChats(h.two) {
		if uint64(c["id"].(float64)) == direct && c["last_message"] != nil {
			found = true
		}
	}
	if !found {
		t.Fatal("peer must keep the preview after my clear")
	}
}

func TestForcedMembershipGroupsAndChannels(t *testing.T) {
	h := setup(t)
	channel := mid(h.call(h.owner, "POST", "/conversations",
		map[string]any{"kind": "channel", "title": "اجباری", "visibility": "public", "slug": "forced_ch"}, 201))
	group := mid(h.call(h.owner, "POST", "/conversations",
		map[string]any{"kind": "group", "title": "گروه اجباری", "visibility": "private", "slug": "forced_gr"}, 201))
	// Only admins apply forced membership.
	h.call(h.one, "POST", "/admin/forced-memberships", map[string]any{"conversation_id": channel}, 403)
	// Applying joins every existing user.
	applied := object(h.call(h.owner, "POST", "/admin/forced-memberships",
		map[string]any{"conversation_id": channel}, 200))
	if applied["forced"] != true || int64(applied["joined"].(float64)) != 3 {
		t.Fatalf("apply must join the 3 non-member users: %v", applied)
	}
	for _, token := range []string{h.one, h.two, h.three} {
		if !containsID(chatIDs(h.listChats(token)), channel) {
			t.Fatal("forced channel must be in every existing user's list")
		}
	}
	for _, c := range h.listChats(h.one) {
		if uint64(c["id"].(float64)) == channel && c["forced"] != true {
			t.Fatalf("list must flag forced=true: %v", c)
		}
	}
	// Nobody can leave, and members cannot be removed.
	body := h.call(h.one, "DELETE", fmt.Sprintf("/conversations/%d/members/%d", channel, h.users[1].ID), nil, 403)
	if !bytes.Contains(body, []byte("اجباری")) {
		t.Fatalf("leave error must be Persian: %s", body)
	}
	h.call(h.owner, "DELETE", fmt.Sprintf("/conversations/%d/members/%d", channel, h.users[2].ID), nil, 403)
	if n := h.count(&Member{}, "conversation_id = ?", channel); n != 4 {
		t.Fatalf("forced channel must keep all members, got %d", n)
	}
	// Bulk replace: force the group too.
	replaced := object(h.call(h.owner, "PUT", "/admin/forced-memberships",
		map[string]any{"conversation_ids": []uint64{channel, group}}, 200))
	if int64(replaced["joined"].(float64)) != 3 {
		t.Fatalf("group apply must join 3 users: %v", replaced)
	}
	h.call(h.two, "DELETE", fmt.Sprintf("/conversations/%d/members/%d", group, h.users[2].ID), nil, 403)
	// New registrations auto-join all forced groups/channels.
	reg := h.call("", "POST", "/auth/register",
		map[string]string{"email": "new2@example.org", "username": "newuser2", "name": "New", "password": "long-password-123"}, 200)
	newToken := stringField(reg, "token")
	ids := chatIDs(h.listChats(newToken))
	if !containsID(ids, channel) || !containsID(ids, group) {
		t.Fatalf("new user must auto-join forced group+channel: %v", ids)
	}
	// Admin listing: forced list + candidate search with pagination.
	var forcedList []map[string]any
	_ = json.Unmarshal(h.call(h.owner, "GET", "/admin/forced-memberships?limit=1", nil, 200), &forcedList)
	if len(forcedList) != 1 || forcedList[0]["forced"] != true {
		t.Fatalf("forced list page wrong: %v", forcedList)
	}
	var forcedPage2 []map[string]any
	_ = json.Unmarshal(h.call(h.owner, "GET",
		fmt.Sprintf("/admin/forced-memberships?limit=1&before=%d", uint64(forcedList[0]["id"].(float64))), nil, 200), &forcedPage2)
	if len(forcedPage2) != 1 || forcedPage2[0]["id"] == forcedList[0]["id"] {
		t.Fatalf("forced list pagination wrong: %v", forcedPage2)
	}
	var candidates []map[string]any
	_ = json.Unmarshal(h.call(h.owner, "GET", "/admin/conversations?kind=group&limit=100", nil, 200), &candidates)
	foundForcedGroup := false
	for _, c := range candidates {
		if uint64(c["id"].(float64)) == group && c["forced"] == true && c["kind"] == "group" {
			foundForcedGroup = true
		}
		if c["kind"] != "group" {
			t.Fatalf("kind filter leaked %v", c)
		}
	}
	if !foundForcedGroup {
		t.Fatal("admin group search must flag the forced group")
	}
	h.call(h.owner, "GET", "/admin/conversations?kind=direct", nil, 400)
	// Cancelling lifts the restriction without kicking anyone.
	h.call(h.owner, "DELETE", fmt.Sprintf("/admin/forced-memberships/%d", group), nil, 200)
	if !containsID(chatIDs(h.listChats(h.one)), group) {
		t.Fatal("cancel must not kick members")
	}
	h.call(h.one, "DELETE", fmt.Sprintf("/conversations/%d/members/%d", group, h.users[1].ID), nil, 200)
	// Legacy single-channel endpoints still work and re-join leavers.
	legacy := object(h.call(h.owner, "GET", "/admin/forced-channel", nil, 200))
	if uint64(legacy["conversation_id"].(float64)) != channel {
		t.Fatalf("legacy forced-channel must report the channel: %v", legacy)
	}
	h.call(h.owner, "PUT", "/admin/forced-channel", map[string]any{"conversation_id": 0}, 200)
	h.call(h.one, "DELETE", fmt.Sprintf("/conversations/%d/members/%d", channel, h.users[1].ID), nil, 200)
	h.call(h.owner, "PUT", "/admin/forced-channel", map[string]any{"conversation_id": channel}, 200)
	if !containsID(chatIDs(h.listChats(h.one)), channel) {
		t.Fatal("re-applying forced channel must re-join the leaver")
	}
	// Direct chats and missing conversations cannot be forced.
	direct := h.direct()
	h.call(h.owner, "POST", "/admin/forced-memberships", map[string]any{"conversation_id": direct}, 400)
	h.call(h.owner, "POST", "/admin/forced-memberships", map[string]any{"conversation_id": 99999}, 404)
	// A non-admin owner cannot delete a forced conversation.
	mine := mid(h.call(h.one, "POST", "/conversations",
		map[string]any{"kind": "channel", "title": "مال من", "visibility": "public", "slug": "forced_mine"}, 201))
	h.call(h.owner, "POST", "/admin/forced-memberships", map[string]any{"conversation_id": mine}, 200)
	h.call(h.one, "DELETE", fmt.Sprintf("/conversations/%d", mine), nil, 403)
	h.call(h.owner, "DELETE", fmt.Sprintf("/admin/forced-memberships/%d", mine), nil, 200)
	h.call(h.one, "DELETE", fmt.Sprintf("/conversations/%d", mine), nil, 200)
	// Replace with empty set clears everything.
	h.call(h.owner, "PUT", "/admin/forced-memberships", map[string]any{"conversation_ids": []uint64{}}, 200)
	if n := h.count(&ForcedMembership{}, ""); n != 0 {
		t.Fatalf("replace with [] must clear forced set, %d left", n)
	}
}

func TestDeadDirectChatCleanup(t *testing.T) {
	h := setup(t)
	cid := h.direct()
	h.send(cid, "dead-msg-1", "hello")
	// One side deletes: chat and history survive for the peer.
	h.call(h.one, "DELETE", fmt.Sprintf("/conversations/%d?scope=self", cid), nil, 200)
	if h.count(&Conversation{}, "id = ?", cid) != 1 ||
		!containsID(chatIDs(h.listChats(h.two)), cid) {
		t.Fatal("one-sided delete must keep the chat for the peer")
	}
	// Both sides delete: hard-deleted with messages and members.
	h.call(h.two, "DELETE", fmt.Sprintf("/conversations/%d?scope=self", cid), nil, 200)
	if h.count(&Conversation{}, "id = ?", cid) != 0 ||
		h.count(&Message{}, "conversation_id = ?", cid) != 0 ||
		h.count(&Member{}, "conversation_id = ?", cid) != 0 {
		t.Fatal("both-deleted direct chat must be hard-deleted")
	}
	// Reopening starts fresh: deferred again, then a new conversation.
	opened := object(h.call(h.one, "POST", "/conversations",
		map[string]any{"kind": "direct", "identity": "bob", "deferred": true}, 200))
	if opened["id"].(float64) != 0 {
		t.Fatalf("purged chat must reopen as deferred: %v", opened)
	}
	sent := object(h.call(h.one, "POST", "/conversations/direct/messages",
		map[string]any{"identity": "bob", "kind": "text", "body": "again", "client_id": "dead-msg-2"}, 201))
	if uint64(sent["conversation_id"].(float64)) == cid {
		t.Fatal("recreated direct chat must be a new conversation")
	}
	// Both sides clear: also hard-deleted.
	carol := uint64(object(h.call(h.one, "POST", "/conversations/direct/messages",
		map[string]any{"identity": "carol", "kind": "text", "body": "hi", "client_id": "dead-msg-3"}, 201))["conversation_id"].(float64))
	h.call(h.one, "POST", fmt.Sprintf("/conversations/%d/clear", carol), nil, 200)
	if h.count(&Conversation{}, "id = ?", carol) != 1 {
		t.Fatal("one-sided clear must keep the chat")
	}
	h.call(h.three, "POST", fmt.Sprintf("/conversations/%d/clear", carol), nil, 200)
	if h.count(&Conversation{}, "id = ?", carol) != 0 {
		t.Fatal("both-cleared direct chat must be hard-deleted")
	}
	// A group both sides clear is never purged.
	group := mid(h.call(h.one, "POST", "/conversations",
		map[string]any{"kind": "group", "title": "g", "visibility": "private", "slug": "dead_group"}, 201))
	h.call(h.two, "POST", "/conversations/join", map[string]string{"slug": "dead_group"}, 404) // private
	h.sendAs(h.one, group, "dead-group-1", "g1")
	h.call(h.one, "POST", fmt.Sprintf("/conversations/%d/clear", group), nil, 200)
	if h.count(&Conversation{}, "id = ?", group) != 1 {
		t.Fatal("group must survive clearing")
	}
	// Periodic/startup cleanup: both-deleted empty and orphaned empty
	// direct chats go; untouched empty and still-visible ones stay.
	empty := mid(h.call(h.one, "POST", "/conversations",
		map[string]any{"kind": "direct", "identity": "carol"}, 201))
	if _, e := h.a.cleanupDeadDirectChats(); e != nil {
		t.Fatal(e)
	}
	if h.count(&Conversation{}, "id = ?", empty) != 1 {
		t.Fatal("untouched empty direct chat must survive periodic cleanup")
	}
	h.a.DB.Model(&Member{}).Where("conversation_id = ?", empty).Update("hidden_chat", true)
	if _, e := h.a.cleanupDeadDirectChats(); e != nil {
		t.Fatal(e)
	}
	if h.count(&Conversation{}, "id = ?", empty) != 0 {
		t.Fatal("both-deleted empty direct chat must be cleaned up")
	}
	orphan := mid(h.call(h.one, "POST", "/conversations",
		map[string]any{"kind": "direct", "identity": "carol"}, 201))
	h.a.DB.Delete(&Member{}, "conversation_id = ? AND user_id = ?", orphan, h.users[3].ID)
	if _, e := h.a.cleanupDeadDirectChats(); e != nil {
		t.Fatal(e)
	}
	if h.count(&Conversation{}, "id = ?", orphan) != 0 {
		t.Fatal("orphaned empty direct chat must be cleaned up")
	}
	// Both hidden but history still visible to a side: keep.
	live := uint64(sent["conversation_id"].(float64))
	h.a.DB.Model(&Member{}).Where("conversation_id = ?", live).Update("hidden_chat", true)
	if _, e := h.a.cleanupDeadDirectChats(); e != nil {
		t.Fatal(e)
	}
	if h.count(&Conversation{}, "id = ?", live) != 1 {
		t.Fatal("direct chat with visible history must survive cleanup")
	}
}

func TestReactionToggleAndNotifications(t *testing.T) {
	h := setup(t)
	cid := h.direct()
	msg := h.send(cid, "react-notice-1", "سلام")
	react := func(token string, mid uint64, emoji string, status int) map[string]any {
		return object(h.call(token, "PUT", fmt.Sprintf("/messages/%d/reaction", mid),
			map[string]string{"emoji": emoji}, status))
	}
	unseen := func(token string) []map[string]any {
		var ns []map[string]any
		_ = json.Unmarshal(h.call(token, "GET", "/reaction-notifications?unseen=true", nil, 200), &ns)
		return ns
	}
	// Bob reacts to Alice's message: Alice gets an unseen notification.
	if r := react(h.two, msg, "❤️", 200); r["emoji"] != "❤️" || r["removed"] != false {
		t.Fatalf("react response wrong: %v", r)
	}
	ns := unseen(h.one)
	if len(ns) != 1 || ns[0]["emoji"] != "❤️" ||
		uint64(ns[0]["message_id"].(float64)) != msg ||
		uint64(ns[0]["conversation_id"].(float64)) != cid ||
		uint64(ns[0]["reactor_id"].(float64)) != h.users[2].ID ||
		!strings.Contains(ns[0]["text"].(string), "واکنش") {
		t.Fatalf("reaction notification wrong: %v", ns)
	}
	noticeID := uint64(ns[0]["id"].(float64))
	for _, c := range h.listChats(h.one) {
		if uint64(c["id"].(float64)) == cid {
			latest, _ := c["latest_reaction"].(map[string]any)
			if int64(c["reaction_unread_count"].(float64)) != 1 || latest == nil ||
				latest["emoji"] != "❤️" || uint64(latest["message_id"].(float64)) != msg {
				t.Fatalf("chat list reaction fields wrong: %v", c)
			}
		}
	}
	if len(unseen(h.two)) != 0 {
		t.Fatal("reactor must not be notified about their own reaction")
	}
	// Own reaction never notifies me.
	react(h.one, msg, "🔥", 200)
	if len(unseen(h.one)) != 1 || len(unseen(h.two)) != 0 {
		t.Fatal("own reaction must not create a notification")
	}
	// Tapping the same chip again toggles off and clears the unseen.
	if r := react(h.two, msg, "❤️", 200); r["removed"] != true || r["emoji"] != "" {
		t.Fatalf("toggle-off response wrong: %v", r)
	}
	if len(unseen(h.one)) != 0 || h.count(&ReactionNotification{}, "") != 0 {
		t.Fatal("removing the reaction must clear its notification")
	}
	// Re-react, mark seen by conversation, then change emoji: the same
	// row becomes unseen again.
	react(h.two, msg, "👍", 200)
	noticeID = uint64(unseen(h.one)[0]["id"].(float64))
	seen := object(h.call(h.one, "POST", "/reaction-notifications/seen",
		map[string]any{"conversation_id": cid}, 200))
	if int64(seen["seen"].(float64)) != 1 || len(unseen(h.one)) != 0 {
		t.Fatalf("mark seen by conversation failed: %v", seen)
	}
	react(h.two, msg, "🔥", 200)
	ns = unseen(h.one)
	if len(ns) != 1 || ns[0]["emoji"] != "🔥" || uint64(ns[0]["id"].(float64)) != noticeID {
		t.Fatalf("changed emoji must refresh the notification unseen: %v", ns)
	}
	if n := h.count(&ReactionNotification{}, ""); n != 1 {
		t.Fatalf("one row per (message, reactor), got %d", n)
	}
	// Someone else cannot mark my notifications seen.
	other := object(h.call(h.three, "POST", "/reaction-notifications/seen",
		map[string]any{"all": true}, 200))
	if int64(other["seen"].(float64)) != 0 || len(unseen(h.one)) != 1 {
		t.Fatal("mark-seen must only affect my own notifications")
	}
	// Single-item seen route, then toggle off deletes the row.
	h.call(h.one, "PUT", fmt.Sprintf("/reaction-notifications/%d/seen", uint64(ns[0]["id"].(float64))), nil, 200)
	if len(unseen(h.one)) != 0 {
		t.Fatal("single mark-seen failed")
	}
	react(h.two, msg, "🔥", 200)
	var all []map[string]any
	_ = json.Unmarshal(h.call(h.one, "GET", "/reaction-notifications", nil, 200), &all)
	if len(all) != 0 {
		t.Fatalf("toggle-off must delete the notification row: %v", all)
	}
	// Removing a reaction that is no longer allowed still works.
	ch := mid(h.call(h.one, "POST", "/conversations",
		map[string]any{"kind": "channel", "title": "ری‌اکشن", "visibility": "public", "slug": "react_toggle"}, 201))
	h.call(h.two, "POST", "/conversations/join", map[string]string{"slug": "react_toggle"}, 200)
	post := h.sendAs(h.one, ch, "react-toggle-post", "x")
	h.call(h.one, "PATCH", fmt.Sprintf("/conversations/%d", ch),
		map[string]any{"allowed_reactions": []string{"🔥"}}, 200)
	react(h.two, post, "🔥", 200)
	h.call(h.one, "PATCH", fmt.Sprintf("/conversations/%d", ch),
		map[string]any{"allowed_reactions": []string{"👍"}}, 200)
	if r := react(h.two, post, "🔥", 200); r["removed"] != true {
		t.Fatalf("toggle-off of disallowed emoji must succeed: %v", r)
	}
	react(h.two, post, "🔥", 403)
}

func (h *harness) watch(uid uint64) chan []byte {
	h.t.Helper()
	ch := make(chan []byte, 32)
	h.a.Hub.mu.Lock()
	if h.a.Hub.users[uid] == nil {
		h.a.Hub.users[uid] = map[*socketClient]bool{}
	}
	h.a.Hub.users[uid][&socketClient{send: ch, ctx: context.Background(), cancel: func() {}}] = true
	h.a.Hub.mu.Unlock()
	return ch
}
func drainEvents(ch chan []byte) []map[string]any {
	var out []map[string]any
	for {
		select {
		case b := <-ch:
			out = append(out, object(b))
		default:
			return out
		}
	}
}

func TestViewsAndSeenRealtimeBroadcast(t *testing.T) {
	h := setup(t)
	ch := mid(h.call(h.one, "POST", "/conversations",
		map[string]any{"kind": "channel", "title": "کانال", "visibility": "public", "slug": "views_rt"}, 201))
	h.call(h.two, "POST", "/conversations/join", map[string]string{"slug": "views_rt"}, 200)
	p1 := h.sendAs(h.one, ch, "views-rt-1", "one")
	p2 := h.sendAs(h.one, ch, "views-rt-2", "two")
	events := h.watch(h.users[1].ID)
	// Bob's first read creates views and broadcasts one batched event.
	h.call(h.two, "GET", fmt.Sprintf("/conversations/%d/messages", ch), nil, 200)
	got := drainEvents(events)
	if len(got) != 1 || got[0]["type"] != "message.views.updated" ||
		uint64(got[0]["conversation_id"].(float64)) != ch {
		t.Fatalf("views broadcast wrong: %v", got)
	}
	items, _ := got[0]["items"].([]any)
	if len(items) != 2 {
		t.Fatalf("views event must batch both posts: %v", got[0])
	}
	seenIDs := map[uint64]bool{}
	for _, item := range items {
		m := item.(map[string]any)
		seenIDs[uint64(m["message_id"].(float64))] = true
		if int64(m["views"].(float64)) != 1 {
			t.Fatalf("view count must be 1: %v", m)
		}
	}
	if !seenIDs[p1] || !seenIDs[p2] {
		t.Fatalf("views event missing posts: %v", items)
	}
	// Re-reading creates no new views and no event; the sender's own
	// read never counts either.
	h.call(h.two, "GET", fmt.Sprintf("/conversations/%d/messages", ch), nil, 200)
	h.call(h.one, "GET", fmt.Sprintf("/conversations/%d/messages", ch), nil, 200)
	if got := drainEvents(events); len(got) != 0 {
		t.Fatalf("no new views must mean no event: %v", got)
	}
	// Seen counts broadcast on mark-read, only when the cursor moves.
	cid := h.direct()
	msg := h.send(cid, "seen-rt-1", "hi")
	drainEvents(events)
	h.call(h.two, "POST", fmt.Sprintf("/conversations/%d/read", cid), map[string]any{"message_id": msg}, 200)
	got = drainEvents(events)
	if len(got) != 1 || got[0]["type"] != "message.read" ||
		int64(got[0]["seen_count"].(float64)) != 1 ||
		uint64(got[0]["message_id"].(float64)) != msg {
		t.Fatalf("seen broadcast wrong: %v", got)
	}
	h.call(h.two, "POST", fmt.Sprintf("/conversations/%d/read", cid), map[string]any{"message_id": msg}, 200)
	if got := drainEvents(events); len(got) != 0 {
		t.Fatalf("unchanged read cursor must not rebroadcast: %v", got)
	}
	// Group seen count grows per reader.
	group := mid(h.call(h.one, "POST", "/conversations",
		map[string]any{"kind": "group", "title": "g", "visibility": "public", "slug": "seen_rt"}, 201))
	h.call(h.two, "POST", "/conversations/join", map[string]string{"slug": "seen_rt"}, 200)
	h.call(h.three, "POST", "/conversations/join", map[string]string{"slug": "seen_rt"}, 200)
	gmsg := h.sendAs(h.one, group, "seen-rt-group", "hello group")
	drainEvents(events)
	h.call(h.two, "POST", fmt.Sprintf("/conversations/%d/read", group), map[string]any{"message_id": gmsg}, 200)
	h.call(h.three, "POST", fmt.Sprintf("/conversations/%d/read", group), map[string]any{"message_id": gmsg}, 200)
	got = drainEvents(events)
	if len(got) != 2 || int64(got[0]["seen_count"].(float64)) != 1 ||
		int64(got[1]["seen_count"].(float64)) != 2 {
		t.Fatalf("group seen counts must grow 1 then 2: %v", got)
	}
}

func TestCleanupExemptConversation(t *testing.T) {
	h := setup(t)
	exempt := mid(h.call(h.owner, "POST", "/conversations",
		map[string]any{"kind": "channel", "title": "اطلاعیه", "visibility": "public", "slug": "announce_ch"}, 201))
	normal := mid(h.call(h.owner, "POST", "/conversations",
		map[string]any{"kind": "channel", "title": "عادی", "visibility": "public", "slug": "normal_ch"}, 201))
	// Only retention/settings admins can exempt; listing is admin-only.
	h.call(h.one, "PATCH", fmt.Sprintf("/admin/conversations/%d", exempt),
		map[string]any{"cleanup_exempt": true}, 403)
	updated := object(h.call(h.owner, "PATCH", fmt.Sprintf("/admin/conversations/%d", exempt),
		map[string]any{"cleanup_exempt": true}, 200))
	if updated["cleanup_exempt"] != true {
		t.Fatalf("cleanup_exempt must be set: %v", updated)
	}
	h.call(h.one, "GET", "/admin/cleanup-exempt", nil, 403)
	var listed []map[string]any
	_ = json.Unmarshal(h.call(h.owner, "GET", "/admin/cleanup-exempt", nil, 200), &listed)
	if len(listed) != 1 || uint64(listed[0]["id"].(float64)) != exempt {
		t.Fatalf("cleanup-exempt list wrong: %v", listed)
	}
	var filtered []map[string]any
	_ = json.Unmarshal(h.call(h.owner, "GET", "/admin/conversations?cleanup_exempt=true", nil, 200), &filtered)
	if len(filtered) != 1 || uint64(filtered[0]["id"].(float64)) != exempt {
		t.Fatalf("admin search cleanup_exempt filter wrong: %v", filtered)
	}
	// Old message + file in each channel.
	old := time.Now().Add(-10 * 24 * time.Hour)
	mediaIDs := map[uint64]uint64{}
	for _, cid := range []uint64{exempt, normal} {
		msg := h.sendAs(h.owner, cid, fmt.Sprintf("exempt-msg-%d", cid), "old post")
		f := Media{OwnerID: h.users[0].ID, Kind: "image", Purpose: "attachment",
			Name: "old.png", MIME: "image/png", Path: "old.png", Size: 3, CreatedAt: old}
		if e := h.a.DB.Create(&f).Error; e != nil {
			t.Fatal(e)
		}
		if e := h.a.DB.Create(&Attachment{MessageID: msg, MediaID: f.ID}).Error; e != nil {
			t.Fatal(e)
		}
		h.a.DB.Model(&Message{}).Where("id = ?", msg).Update("created_at", old)
		mediaIDs[cid] = f.ID
	}
	// Dry run counts only the non-exempt message/file.
	dry, e := h.a.Prune(1, "both", true)
	if e != nil {
		t.Fatal(e)
	}
	if dry.Messages != 1 || dry.Files != 1 {
		t.Fatalf("dry prune must skip exempt conversation: %+v", dry)
	}
	if _, e := h.a.Prune(1, "both", false); e != nil {
		t.Fatal(e)
	}
	if n := h.count(&Message{}, "conversation_id = ?", exempt); n != 1 {
		t.Fatal("exempt channel message must survive cleanup")
	}
	if n := h.count(&Message{}, "conversation_id = ?", normal); n != 0 {
		t.Fatal("normal channel old message must be cleaned")
	}
	var f Media
	if e := h.a.DB.First(&f, mediaIDs[exempt]).Error; e != nil || f.Removed {
		t.Fatalf("exempt channel file must survive cleanup: %+v %v", f, e)
	}
	if n := h.count(&Media{}, "id = ? AND removed = ?", mediaIDs[normal], false); n != 0 {
		t.Fatal("normal channel old file must be cleaned")
	}
	// Un-exempting makes the next cleanup take it.
	h.call(h.owner, "PATCH", fmt.Sprintf("/admin/conversations/%d", exempt),
		map[string]any{"cleanup_exempt": false}, 200)
	if _, e := h.a.Prune(1, "both", false); e != nil {
		t.Fatal(e)
	}
	if n := h.count(&Message{}, "conversation_id = ?", exempt); n != 0 {
		t.Fatal("un-exempted channel message must be cleaned")
	}
}

func TestSharedIdentityNamespace(t *testing.T) {
	h := setup(t)
	// A group/channel slug cannot reuse an account username
	// (case-insensitive), including my own.
	h.call(h.one, "POST", "/conversations", map[string]any{
		"kind": "channel", "title": "x", "visibility": "public", "slug": "ALICE"}, 409)
	h.call(h.one, "POST", "/conversations", map[string]any{
		"kind": "group", "title": "x", "visibility": "private", "slug": "bob"}, 409)
	channel := mid(h.call(h.one, "POST", "/conversations", map[string]any{
		"kind": "channel", "title": "اخبار", "visibility": "public", "slug": "news_ch"}, 201))
	// Registration cannot reuse a group/channel slug or a username.
	h.call("", "POST", "/auth/register", map[string]string{
		"email": "n1@example.org", "username": "News_Ch", "name": "N", "password": "long-password-123"}, 409)
	h.call("", "POST", "/auth/register", map[string]string{
		"email": "n2@example.org", "username": "alice", "name": "N", "password": "long-password-123"}, 409)
	// Availability is consistent across namespaces.
	for _, path := range []string{
		"/availability?kind=user&value=news_ch",
		"/availability?kind=conversation&value=alice",
		"/availability?kind=user&value=ALICE",
	} {
		got := object(h.call("", "GET", path, nil, 200))
		if got["available"] != false {
			t.Fatalf("%s must be unavailable: %v", path, got)
		}
	}
	if got := object(h.call("", "GET", "/availability?kind=user&value=free_name", nil, 200)); got["available"] != true {
		t.Fatalf("free name must be available: %v", got)
	}
	// Uppercase is accepted and canonicalized: Sami registers as sami,
	// then every casing is the same taken identity.
	sami := object(h.call("", "POST", "/auth/register", map[string]string{
		"email": "sami@example.org", "username": "Sami", "name": "Sami",
		"password": "long-password-123"}, 200))
	if user, _ := sami["user"].(map[string]any); user == nil || user["username"] != "sami" {
		t.Fatalf("Sami must register as sami: %v", sami)
	}
	if got := object(h.call("", "GET", "/availability?kind=user&value=SAMI", nil, 200)); got["available"] != false {
		t.Fatalf("SAMI must be taken after Sami registered: %v", got)
	}
	h.call("", "POST", "/auth/register", map[string]string{
		"email": "bad@example.org", "username": "ab", "name": "Bad",
		"password": "long-password-123"}, 400)
	if got := object(h.call("", "GET", "/availability?kind=user&value=news_ch", nil, 200)); got["taken_by"] != "conversation" {
		t.Fatalf("taken_by must name the namespace: %v", got)
	}
	// Username change cannot take a slug; slug change cannot take a
	// username. Keeping my own name (any case) is fine.
	h.call(h.one, "PATCH", "/me", map[string]any{"username": "news_ch"}, 409)
	h.call(h.one, "PATCH", "/me", map[string]any{"username": "ALICE"}, 200)
	h.call(h.one, "PATCH", fmt.Sprintf("/conversations/%d", channel),
		map[string]any{"slug": "bob"}, 409)
	h.call(h.one, "PATCH", fmt.Sprintf("/conversations/%d", channel),
		map[string]any{"slug": "NEWS_CH"}, 200)
	// Admin username change is bound by the same namespace.
	h.call(h.owner, "PATCH", fmt.Sprintf("/admin/users/%d", h.users[2].ID),
		map[string]any{"username": "news_ch"}, 409)
	// Renaming frees the old name for the other namespace.
	h.call(h.one, "PATCH", fmt.Sprintf("/conversations/%d", channel),
		map[string]any{"slug": "daily_news"}, 200)
	h.call("", "POST", "/auth/register", map[string]string{
		"email": "n3@example.org", "username": "news_ch", "name": "N", "password": "long-password-123"}, 200)
	// Deleting the channel frees its slug.
	h.call(h.one, "DELETE", fmt.Sprintf("/conversations/%d", channel), nil, 200)
	h.call(h.two, "POST", "/conversations", map[string]any{
		"kind": "group", "title": "g", "visibility": "private", "slug": "daily_news"}, 201)
	// Legacy duplicate (user + slug created before reservations):
	// migration keeps both, blocks new uses, reports availability off.
	legacyUser := User{Email: "legacy@example.org", Username: "legacy_name", Name: "L",
		RoleID: 2, Password: hashPassword("long-password-123"), AllowInvites: true}
	if e := h.a.DB.Create(&legacyUser).Error; e != nil {
		t.Fatal(e)
	}
	slug := "legacy_name"
	legacyConv := Conversation{Kind: "channel", Visibility: "public", Title: "legacy",
		Slug: &slug, OwnerID: legacyUser.ID}
	if e := h.a.DB.Create(&legacyConv).Error; e != nil {
		t.Fatal(e)
	}
	h.a.DB.Exec("DELETE FROM identity_names")
	if e := h.a.Migrate(); e != nil {
		t.Fatal(e)
	}
	if h.count(&User{}, "id = ?", legacyUser.ID) != 1 ||
		h.count(&Conversation{}, "id = ?", legacyConv.ID) != 1 {
		t.Fatal("legacy duplicates must be kept, not deleted")
	}
	if n := h.count(&IdentityName{}, "name = ?", "legacy_name"); n != 1 {
		t.Fatalf("exactly one reservation must win, got %d", n)
	}
	if got := object(h.call("", "GET", "/availability?kind=user&value=legacy_name", nil, 200)); got["available"] != false {
		t.Fatalf("legacy duplicate name must be unavailable: %v", got)
	}
	h.call("", "POST", "/auth/register", map[string]string{
		"email": "n4@example.org", "username": "legacy_name", "name": "N", "password": "long-password-123"}, 409)
	h.call(h.one, "POST", "/conversations", map[string]any{
		"kind": "group", "title": "g", "visibility": "private", "slug": "legacy_name"}, 409)
}

func TestDeleteGroupChannelByManagerPurgesEverything(t *testing.T) {
	h := setup(t)
	channel := mid(h.call(h.one, "POST", "/conversations", map[string]any{
		"kind": "channel", "title": "حذف‌شدنی", "visibility": "public", "slug": "delete_me_ch"}, 201))
	h.call(h.two, "POST", "/conversations/join", map[string]string{"slug": "delete_me_ch"}, 200)
	h.call(h.three, "POST", "/conversations/join", map[string]string{"slug": "delete_me_ch"}, 200)
	msg := h.sendAs(h.one, channel, "delete-me-msg", "post")
	// Local stored file attached to the post, plus a second file that
	// is also forwarded into a direct chat (must survive).
	mkMedia := func(name string) Media {
		f := Media{OwnerID: h.users[1].ID, Kind: "image", Purpose: "attachment",
			Name: name, MIME: "image/png", Path: name, Size: 3}
		if e := h.a.DB.Create(&f).Error; e != nil {
			t.Fatal(e)
		}
		if e := os.WriteFile(filepath.Join(h.a.Config.Storage, name), []byte("png"), 0600); e != nil {
			t.Fatal(e)
		}
		return f
	}
	own := mkMedia("delete-me-own.png")
	shared := mkMedia("delete-me-shared.png")
	for _, f := range []Media{own, shared} {
		if e := h.a.DB.Create(&Attachment{MessageID: msg, MediaID: f.ID}).Error; e != nil {
			t.Fatal(e)
		}
	}
	direct := h.direct()
	dmsg := h.send(direct, "delete-me-direct", "keep me")
	if e := h.a.DB.Create(&Attachment{MessageID: dmsg, MediaID: shared.ID}).Error; e != nil {
		t.Fatal(e)
	}
	h.call(h.two, "PUT", fmt.Sprintf("/messages/%d/reaction", msg), map[string]string{"emoji": "❤️"}, 200)
	h.call(h.one, "PUT", fmt.Sprintf("/messages/%d/pin", msg), map[string]bool{"pinned": true}, 200)
	if n := h.count(&Notification{}, "conversation_id = ?", channel); n == 0 {
		t.Fatal("expected notifications before delete")
	}
	// Cleanup-exempt does not protect against explicit delete.
	h.call(h.owner, "PATCH", fmt.Sprintf("/admin/conversations/%d", channel),
		map[string]any{"cleanup_exempt": true}, 200)
	// Plain member cannot delete; a manager (manage_admins) can.
	h.call(h.two, "DELETE", fmt.Sprintf("/conversations/%d", channel), nil, 403)
	h.call(h.one, "PATCH", fmt.Sprintf("/conversations/%d/members/%d", channel, h.users[2].ID),
		map[string]any{"permissions": map[string]bool{"manage_admins": true}}, 200)
	events := h.watch(h.users[3].ID)
	deleted := object(h.call(h.two, "DELETE", fmt.Sprintf("/conversations/%d", channel), nil, 200))
	if deleted["deleted"] != true {
		t.Fatalf("delete response wrong: %v", deleted)
	}
	// Everything is gone from the DB.
	for model, where := range map[any]string{
		&Conversation{}: "id = ?", &Message{}: "conversation_id = ?",
		&Member{}: "conversation_id = ?", &Pin{}: "conversation_id = ?",
		&Notification{}: "conversation_id = ?", &Reaction{}: "message_id = ?",
		&ReactionNotification{}: "conversation_id = ?",
	} {
		arg := channel
		if where == "message_id = ?" {
			arg = msg
		}
		if n := h.count(model, where, arg); n != 0 {
			t.Fatalf("%T rows remain after delete: %d", model, n)
		}
	}
	if n := h.count(&IdentityName{}, "name = ?", "delete_me_ch"); n != 0 {
		t.Fatal("slug reservation must be released")
	}
	// Own file deleted from storage + DB; shared file kept.
	if _, e := os.Stat(filepath.Join(h.a.Config.Storage, own.Path)); !os.IsNotExist(e) {
		t.Fatalf("channel file must be deleted from storage: %v", e)
	}
	if n := h.count(&Media{}, "id = ?", own.ID); n != 0 {
		t.Fatal("channel media row must be deleted")
	}
	if _, e := os.Stat(filepath.Join(h.a.Config.Storage, shared.Path)); e != nil {
		t.Fatalf("forward-shared file must survive: %v", e)
	}
	if n := h.count(&Media{}, "id = ?", shared.ID); n != 1 {
		t.Fatal("forward-shared media row must survive")
	}
	// Members are notified in realtime.
	got := drainEvents(events)
	found := false
	for _, ev := range got {
		if ev["type"] == "conversation.deleted" &&
			uint64(ev["conversation_id"].(float64)) == channel &&
			uint64(ev["deleted_by"].(float64)) == h.users[2].ID {
			found = true
		}
	}
	if !found {
		t.Fatalf("members must get conversation.deleted: %v", got)
	}
	// The freed slug can be reused; direct chats cannot be deleted
	// this way.
	h.call(h.one, "POST", "/conversations", map[string]any{
		"kind": "group", "title": "g", "visibility": "private", "slug": "delete_me_ch"}, 201)
	h.call(h.one, "DELETE", fmt.Sprintf("/conversations/%d", direct), nil, 403)
}

func TestReactionAndStoryViewersPagination(t *testing.T) {
	h := setup(t)
	group := mid(h.call(h.one, "POST", "/conversations", map[string]any{
		"kind": "group", "title": "g", "visibility": "public", "slug": "react_viewers"}, 201))
	h.call(h.two, "POST", "/conversations/join", map[string]string{"slug": "react_viewers"}, 200)
	h.call(h.three, "POST", "/conversations/join", map[string]string{"slug": "react_viewers"}, 200)
	h.call(h.owner, "POST", "/conversations/join", map[string]string{"slug": "react_viewers"}, 200)
	msg := h.sendAs(h.one, group, "react-viewers-msg", "hello")
	for token, emoji := range map[string]string{h.two: "❤️", h.three: "👍", h.owner: "❤️"} {
		h.call(token, "PUT", fmt.Sprintf("/messages/%d/reaction", msg),
			map[string]string{"emoji": emoji}, 200)
	}
	page := func(path string) []map[string]any {
		var out []map[string]any
		_ = json.Unmarshal(h.call(h.one, "GET", path, nil, 200), &out)
		return out
	}
	first := page(fmt.Sprintf("/messages/%d/reactions?limit=2", msg))
	if len(first) != 2 {
		t.Fatalf("first reaction page wrong: %v", first)
	}
	// Profile fields ride along.
	user, _ := first[0]["user"].(map[string]any)
	if user == nil || user["username"] == nil || user["name"] == nil ||
		first[0]["emoji"] == nil || uint64(first[0]["message_id"].(float64)) != msg {
		t.Fatalf("reaction viewer entry wrong: %v", first[0])
	}
	after := uint64(first[1]["user_id"].(float64))
	second := page(fmt.Sprintf("/messages/%d/reactions?limit=2&after=%d", msg, after))
	if len(second) != 1 || uint64(second[0]["user_id"].(float64)) <= after {
		t.Fatalf("second reaction page wrong: %v", second)
	}
	hearts := page(fmt.Sprintf("/messages/%d/reactions?emoji=%s", msg, "❤️"))
	if len(hearts) != 2 {
		t.Fatalf("emoji filter wrong: %v", hearts)
	}
	for _, entry := range hearts {
		if entry["emoji"] != "❤️" {
			t.Fatalf("emoji filter leaked: %v", entry)
		}
	}
	// Non-members cannot list reaction viewers.
	reg := h.call("", "POST", "/auth/register", map[string]string{
		"email": "outsider@example.org", "username": "outsider", "name": "O",
		"password": "long-password-123"}, 200)
	h.call(stringField(reg, "token"), "GET", fmt.Sprintf("/messages/%d/reactions", msg), nil, 404)
	// Story viewers: paginated with profile fields + viewed_at.
	story := mid(h.call(h.one, "POST", "/stories",
		map[string]any{"media_id": 0, "caption": "hi", "audience": "public"}, 201))
	h.call(h.two, "POST", fmt.Sprintf("/stories/%d/view", story), nil, 200)
	h.call(h.three, "POST", fmt.Sprintf("/stories/%d/view", story), nil, 200)
	var viewers []map[string]any
	_ = json.Unmarshal(h.call(h.one, "GET",
		fmt.Sprintf("/stories/%d/viewers?limit=1", story), nil, 200), &viewers)
	if len(viewers) != 1 || viewers[0]["username"] == nil ||
		viewers[0]["viewed_at"] == nil ||
		uint64(viewers[0]["story_id"].(float64)) != story {
		t.Fatalf("story viewers page wrong: %v", viewers)
	}
	var viewers2 []map[string]any
	_ = json.Unmarshal(h.call(h.one, "GET", fmt.Sprintf(
		"/stories/%d/viewers?limit=1&after=%d", story, uint64(viewers[0]["id"].(float64))), nil, 200), &viewers2)
	if len(viewers2) != 1 || viewers2[0]["id"] == viewers[0]["id"] {
		t.Fatalf("story viewers pagination wrong: %v", viewers2)
	}
	h.call(h.two, "GET", fmt.Sprintf("/stories/%d/viewers", story), nil, 403)
}

func TestRemovedMemberIsBannedUntilUnbanned(t *testing.T) {
	h := setup(t)
	alice, bob, carol := h.users[1], h.users[2], h.users[3]
	searchIDs := func(token, q string) []uint64 {
		var cs []map[string]any
		_ = json.Unmarshal(h.call(token, "GET", "/search?q="+q+"&limit=100", nil, 200), &cs)
		return chatIDs(cs)
	}
	exploreIDs := func(token string) []uint64 {
		var cs []map[string]any
		_ = json.Unmarshal(h.call(token, "GET", "/explore?limit=100", nil, 200), &cs)
		return chatIDs(cs)
	}
	banUserIDs := func(token, path string) []uint64 {
		var entries []map[string]any
		_ = json.Unmarshal(h.call(token, "GET", path, nil, 200), &entries)
		ids := make([]uint64, 0, len(entries))
		for _, e := range entries {
			ids = append(ids, uint64(e["user"].(map[string]any)["id"].(float64)))
		}
		return ids
	}

	group := mid(h.call(h.one, "POST", "/conversations",
		map[string]any{"kind": "group", "title": "BanGroupXYZ", "visibility": "public", "slug": "ban_group"}, 201))
	path := fmt.Sprintf("/conversations/%d", group)
	h.call(h.owner, "PATCH", fmt.Sprintf("/admin/conversations/%d", group), map[string]any{"explore": true}, 200)
	h.call(h.two, "POST", "/conversations/join", map[string]string{"slug": "ban_group"}, 200)
	h.call(h.three, "POST", "/conversations/join", map[string]string{"slug": "ban_group"}, 200)
	h.sendAs(h.two, group, "ban-msg-1", "before ban")
	if !containsID(searchIDs(h.two, "bangroupxyz"), group) || !containsID(exploreIDs(h.two), group) {
		t.Fatal("member must find the public group in search and explore before removal")
	}
	// A plain member cannot remove (or ban) anyone.
	h.call(h.three, "DELETE", fmt.Sprintf("%s/members/%d", path, bob.ID), nil, 403)
	if n := h.count(&ConversationBan{}, "conversation_id = ?", group); n != 0 {
		t.Fatalf("failed removal must not ban, got %d bans", n)
	}
	// A manager with remove_members removes bob onto the ban list.
	h.call(h.one, "PATCH", fmt.Sprintf("%s/members/%d", path, carol.ID),
		map[string]any{"permissions": map[string]bool{"remove_members": true}}, 200)
	removed := object(h.call(h.three, "DELETE", fmt.Sprintf("%s/members/%d", path, bob.ID), nil, 200))
	if removed["banned"] != true {
		t.Fatalf("manager removal must report banned=true: %v", removed)
	}
	var ban ConversationBan
	if e := h.a.DB.Where("conversation_id = ? AND user_id = ?", group, bob.ID).First(&ban).Error; e != nil || ban.BannedBy != carol.ID {
		t.Fatalf("ban row wrong: %+v err=%v", ban, e)
	}
	// Banned: details, history, sending, chat list, search, explore,
	// join and invite are all closed/hidden; others still find it.
	h.call(h.two, "GET", path, nil, 404)
	h.call(h.two, "GET", path+"/messages", nil, 404)
	h.call(h.two, "POST", path+"/messages",
		map[string]any{"kind": "text", "body": "still here?", "client_id": "ban-msg-2"}, 404)
	if containsID(chatIDs(h.listChats(h.two)), group) ||
		containsID(searchIDs(h.two, "bangroupxyz"), group) ||
		containsID(exploreIDs(h.two), group) {
		t.Fatal("banned user must not find the group in list, search or explore")
	}
	if !containsID(searchIDs(h.one, "bangroupxyz"), group) || !containsID(exploreIDs(h.one), group) {
		t.Fatal("non-banned users must still find the group")
	}
	h.call(h.two, "POST", "/conversations/join", map[string]string{"slug": "ban_group"}, 404)
	h.call(h.one, "POST", path+"/invite", map[string]string{"identity": "bob"}, 403)
	// Even a stray member row must not reopen it for the banned user,
	// nor list them as a member.
	if e := h.a.DB.Create(&Member{ConversationID: group, UserID: bob.ID, Permissions: "{}"}).Error; e != nil {
		t.Fatal(e)
	}
	h.call(h.two, "GET", path, nil, 404)
	h.call(h.two, "POST", path+"/messages",
		map[string]any{"kind": "text", "body": "sneak", "client_id": "ban-msg-3"}, 404)
	if containsID(chatIDs(h.listChats(h.two)), group) {
		t.Fatal("banned user with a stray member row must not list the group")
	}
	var memberEntries []map[string]any
	_ = json.Unmarshal(h.call(h.one, "GET", path+"/members?limit=100", nil, 200), &memberEntries)
	for _, e := range memberEntries {
		if uint64(e["member"].(map[string]any)["user_id"].(float64)) == bob.ID {
			t.Fatal("banned user must not appear in the member list")
		}
	}
	h.a.DB.Delete(&Member{}, "conversation_id = ? AND user_id = ?", group, bob.ID)
	// Ban list: manager and global admin (non-member) can read it,
	// the banned outsider cannot.
	h.call(h.two, "GET", path+"/bans", nil, 404)
	if ids := banUserIDs(h.three, path+"/bans"); fmt.Sprint(ids) != fmt.Sprint([]uint64{bob.ID}) {
		t.Fatalf("manager ban list wrong: %v", ids)
	}
	if ids := banUserIDs(h.owner, path+"/bans"); fmt.Sprint(ids) != fmt.Sprint([]uint64{bob.ID}) {
		t.Fatalf("global admin ban list wrong: %v", ids)
	}
	// Removing the manager too gives a second ban for pagination.
	removed = object(h.call(h.one, "DELETE", fmt.Sprintf("%s/members/%d", path, carol.ID), nil, 200))
	if removed["banned"] != true {
		t.Fatalf("owner removal must ban: %v", removed)
	}
	if ids := banUserIDs(h.one, path+"/bans?limit=1"); fmt.Sprint(ids) != fmt.Sprint([]uint64{bob.ID}) {
		t.Fatalf("ban list first page wrong: %v", ids)
	}
	if ids := banUserIDs(h.one, fmt.Sprintf("%s/bans?limit=1&after=%d", path, bob.ID)); fmt.Sprint(ids) != fmt.Sprint([]uint64{carol.ID}) {
		t.Fatalf("ban list second page wrong: %v", ids)
	}
	if ids := banUserIDs(h.one, fmt.Sprintf("%s/bans?limit=1&after=%d", path, carol.ID)); len(ids) != 0 {
		t.Fatalf("ban list past the end must be empty: %v", ids)
	}
	// Unban bob: he can find, join and message again; carol stays banned.
	unbanned := object(h.call(h.one, "DELETE", fmt.Sprintf("%s/bans/%d", path, bob.ID), nil, 200))
	if unbanned["unbanned"] != true || unbanned["joined"] != false {
		t.Fatalf("unban response wrong: %v", unbanned)
	}
	h.call(h.two, "POST", "/conversations/join", map[string]string{"slug": "ban_group"}, 200)
	h.sendAs(h.two, group, "ban-msg-4", "back again")
	h.call(h.three, "POST", "/conversations/join", map[string]string{"slug": "ban_group"}, 404)
	// Plain members cannot read or change the ban list.
	h.call(h.two, "GET", path+"/bans", nil, 403)
	h.call(h.two, "DELETE", fmt.Sprintf("%s/bans/%d", path, carol.ID), nil, 403)
	// Unbanning someone not banned is an idempotent no-op.
	unbanned = object(h.call(h.one, "DELETE", fmt.Sprintf("%s/bans/%d", path, bob.ID), nil, 200))
	if unbanned["unbanned"] != false {
		t.Fatalf("repeat unban must report unbanned=false: %v", unbanned)
	}
	h.call(h.two, "GET", path, nil, 200)
	h.call(h.one, "DELETE", fmt.Sprintf("%s/bans/%d", path, carol.ID), nil, 200)
	h.call(h.three, "POST", "/conversations/join", map[string]string{"slug": "ban_group"}, 200)
	// Leaving voluntarily is not a ban: bob may rejoin at once.
	left := object(h.call(h.two, "DELETE", fmt.Sprintf("%s/members/%d", path, bob.ID), nil, 200))
	if left["banned"] != false || h.count(&ConversationBan{}, "conversation_id = ? AND user_id = ?", group, bob.ID) != 0 {
		t.Fatalf("self-leave must not ban: %v", left)
	}
	h.call(h.two, "POST", "/conversations/join", map[string]string{"slug": "ban_group"}, 200)
	// Removing a non-member does not pre-ban them.
	removed = object(h.call(h.one, "DELETE", fmt.Sprintf("%s/members/%d", path, h.users[0].ID), nil, 200))
	if removed["banned"] != false || h.count(&ConversationBan{}, "conversation_id = ?", group) != 0 {
		t.Fatalf("removing a non-member must not ban: %v", removed)
	}
	h.call(h.owner, "POST", "/conversations/join", map[string]string{"slug": "ban_group"}, 200)
	h.call(h.owner, "DELETE", fmt.Sprintf("%s/members/%d", path, h.users[0].ID), nil, 200)
	// A complete outsider gets the hidden 404 for list and unban.
	reg := h.call("", "POST", "/auth/register", map[string]string{
		"email": "dave@example.org", "username": "dave", "name": "Dave",
		"password": "long-password-123"}, 200)
	daveToken := stringField(reg, "token")
	daveID := uint64(object(reg)["user"].(map[string]any)["id"].(float64))
	h.call(daveToken, "GET", path+"/bans", nil, 404)
	h.call(daveToken, "DELETE", fmt.Sprintf("%s/bans/%d", path, bob.ID), nil, 404)
	// Deleting a banned user cleans their ban rows up.
	h.call(daveToken, "POST", "/conversations/join", map[string]string{"slug": "ban_group"}, 200)
	h.call(h.one, "DELETE", fmt.Sprintf("%s/members/%d", path, daveID), nil, 200)
	if n := h.count(&ConversationBan{}, "user_id = ?", daveID); n != 1 {
		t.Fatalf("dave must be banned before account deletion, got %d", n)
	}
	h.call(h.owner, "DELETE", fmt.Sprintf("/admin/users/%d", daveID), nil, 200)
	if n := h.count(&ConversationBan{}, "user_id = ?", daveID); n != 0 {
		t.Fatalf("deleted user's bans must be cleaned, %d left", n)
	}
	// Channels behave the same; after unban+join the normal channel
	// post permission (not the ban) is what blocks a plain member.
	channel := mid(h.call(h.one, "POST", "/conversations",
		map[string]any{"kind": "channel", "title": "BanChannelXYZ", "visibility": "public", "slug": "ban_channel"}, 201))
	cpath := fmt.Sprintf("/conversations/%d", channel)
	h.call(h.owner, "PATCH", fmt.Sprintf("/admin/conversations/%d", channel), map[string]any{"explore": true}, 200)
	h.call(h.two, "POST", "/conversations/join", map[string]string{"slug": "ban_channel"}, 200)
	h.call(h.one, "DELETE", fmt.Sprintf("%s/members/%d", cpath, bob.ID), nil, 200)
	if containsID(searchIDs(h.two, "banchannelxyz"), channel) || containsID(exploreIDs(h.two), channel) {
		t.Fatal("banned user must not find the channel")
	}
	h.call(h.two, "GET", cpath, nil, 404)
	h.call(h.two, "POST", "/conversations/join", map[string]string{"slug": "ban_channel"}, 404)
	h.call(h.two, "POST", cpath+"/messages",
		map[string]any{"kind": "text", "body": "hi", "client_id": "ban-chan-1"}, 404)
	h.call(h.one, "DELETE", fmt.Sprintf("%s/bans/%d", cpath, bob.ID), nil, 200)
	h.call(h.two, "POST", "/conversations/join", map[string]string{"slug": "ban_channel"}, 200)
	h.call(h.two, "POST", cpath+"/messages",
		map[string]any{"kind": "text", "body": "hi", "client_id": "ban-chan-2"}, 403)
	h.call(h.two, "DELETE", fmt.Sprintf("%s/members/%d", cpath, bob.ID), nil, 200)

	// A pre-existing invitation cannot be used while banned, stays
	// hidden in the invitation list, and works again after unban.
	priv := mid(h.call(h.one, "POST", "/conversations",
		map[string]any{"kind": "group", "title": "BanInvite", "visibility": "private", "slug": "ban_invite"}, 201))
	ppath := fmt.Sprintf("/conversations/%d", priv)
	inv := mid(h.call(h.one, "POST", ppath+"/invite", map[string]string{"identity": "carol"}, 201))
	h.call(h.three, "POST", fmt.Sprintf("/invitations/%d", inv), map[string]bool{"accept": true}, 200)
	h.call(h.one, "DELETE", fmt.Sprintf("%s/members/%d", ppath, carol.ID), nil, 200)
	stale := Invitation{ConversationID: priv, UserID: carol.ID, InviterID: alice.ID}
	if e := h.a.DB.Create(&stale).Error; e != nil {
		t.Fatal(e)
	}
	var invites []map[string]any
	_ = json.Unmarshal(h.call(h.three, "GET", "/invitations?limit=100", nil, 200), &invites)
	for _, e := range invites {
		if uint64(e["conversation_id"].(float64)) == priv {
			t.Fatal("invitation to a banned conversation must be hidden")
		}
	}
	h.call(h.three, "POST", fmt.Sprintf("/invitations/%d", stale.ID), map[string]bool{"accept": true}, 404)
	h.call(h.three, "GET", ppath, nil, 404)
	h.call(h.one, "DELETE", fmt.Sprintf("%s/bans/%d", ppath, carol.ID), nil, 200)
	h.call(h.three, "POST", fmt.Sprintf("/invitations/%d", stale.ID), map[string]bool{"accept": true}, 200)
	h.call(h.three, "GET", ppath, nil, 200)
	// Deleting the conversation cleans its ban list up.
	h.call(h.one, "DELETE", fmt.Sprintf("%s/members/%d", ppath, carol.ID), nil, 200)
	h.call(h.one, "DELETE", ppath, nil, 200)
	if n := h.count(&ConversationBan{}, "conversation_id = ?", priv); n != 0 {
		t.Fatalf("deleted conversation must drop its bans, %d left", n)
	}
}

func TestBannedMemberExcludedFromForcedMembership(t *testing.T) {
	h := setup(t)
	bob := h.users[2]
	group := mid(h.call(h.one, "POST", "/conversations",
		map[string]any{"kind": "group", "title": "BanForced", "visibility": "public", "slug": "ban_forced"}, 201))
	path := fmt.Sprintf("/conversations/%d", group)
	h.call(h.two, "POST", "/conversations/join", map[string]string{"slug": "ban_forced"}, 200)
	h.call(h.one, "DELETE", fmt.Sprintf("%s/members/%d", path, bob.ID), nil, 200)
	// Forcing joins everyone except the banned user (owner + carol).
	applied := object(h.call(h.owner, "POST", "/admin/forced-memberships",
		map[string]any{"conversation_id": group}, 200))
	if int64(applied["joined"].(float64)) != 2 {
		t.Fatalf("forced apply must join owner+carol only: %v", applied)
	}
	if containsID(chatIDs(h.listChats(h.two)), group) {
		t.Fatal("forced membership must not resurrect a banned user")
	}
	h.call(h.two, "GET", path, nil, 404)
	h.call(h.two, "POST", "/conversations/join", map[string]string{"slug": "ban_forced"}, 404)
	h.call(h.two, "POST", path+"/messages",
		map[string]any{"kind": "text", "body": "hi", "client_id": "ban-forced-1"}, 404)
	// While forced, nobody can be removed (so nobody new gets banned).
	h.call(h.one, "DELETE", fmt.Sprintf("%s/members/%d", path, h.users[3].ID), nil, 403)
	if n := h.count(&ConversationBan{}, "conversation_id = ?", group); n != 1 {
		t.Fatalf("forced removal attempt must not add bans, got %d", n)
	}
	// Unbanning under forced membership rejoins the user at once.
	unbanned := object(h.call(h.owner, "DELETE", fmt.Sprintf("%s/bans/%d", path, bob.ID), nil, 200))
	if unbanned["unbanned"] != true || unbanned["joined"] != true {
		t.Fatalf("forced unban must rejoin: %v", unbanned)
	}
	if !containsID(chatIDs(h.listChats(h.two)), group) {
		t.Fatal("unbanned forced member must list the group")
	}
	h.sendAs(h.two, group, "ban-forced-2", "back")
}

func TestRegisterNameNeverPasswordAndUsernameLogin(t *testing.T) {
	h := setup(t)
	reg := h.call("", "POST", "/auth/register", map[string]string{"email": "guard@example.org", "username": "guarduser", "name": "long-password-123", "password": "long-password-123"}, 200)
	if bytes.Contains(reg, []byte(`"name":"long-password-123"`)) || !bytes.Contains(reg, []byte(`"name":"guarduser"`)) {
		t.Fatalf("display name must fall back to username, got %s", reg)
	}
	h.call("", "POST", "/auth/login", map[string]string{"identifier": "guarduser", "password": "long-password-123"}, 200)
	h.call("", "POST", "/auth/login", map[string]string{"identifier": "@GuardUser", "password": "long-password-123"}, 200)
	h.call("", "POST", "/auth/login", map[string]string{"email": "guard@example.org", "password": "long-password-123"}, 200)
	h.call("", "POST", "/auth/login", map[string]string{"identifier": "guarduser", "password": "wrong-password-123"}, 401)
}

func TestAdminUserSearchByNameUsernameEmail(t *testing.T) {
	h := setup(t)
	h.call("", "POST", "/auth/register", map[string]string{"email": "findme@example.org", "username": "findme_user", "name": "Find Me Name", "password": "long-password-123"}, 200)
	for _, q := range []string{"Find%20Me", "findme_user", "@findme", "findme@example"} {
		body := h.call(h.owner, "GET", "/admin/users?q="+q, nil, 200)
		if !bytes.Contains(body, []byte("findme_user")) {
			t.Fatalf("admin search %q must find user: %s", q, body)
		}
	}
}

func TestConversationFiltersServerSide(t *testing.T) {
	h := setup(t)
	group := mid(h.call(h.one, "POST", "/conversations", map[string]any{"kind": "group", "title": "FilterGroup", "visibility": "private", "slug": "filter_group"}, 201))
	channel := mid(h.call(h.one, "POST", "/conversations", map[string]any{"kind": "channel", "title": "FilterChannel", "visibility": "private", "slug": "filter_channel"}, 201))
	groups := h.call(h.one, "GET", "/conversations?filter=groups", nil, 200)
	if !bytes.Contains(groups, []byte("filter_group")) || bytes.Contains(groups, []byte("filter_channel")) {
		t.Fatalf("groups filter wrong: %s", groups)
	}
	channels := h.call(h.one, "GET", "/conversations?filter=channels&q=filterchan", nil, 200)
	if !bytes.Contains(channels, []byte("filter_channel")) || bytes.Contains(channels, []byte("filter_group")) {
		t.Fatalf("channels filter wrong: %s", channels)
	}
	_ = group
	_ = channel
	h.call(h.one, "GET", "/conversations?filter=bogus", nil, 400)
}

func TestPerChatMuteAndSoundMute(t *testing.T) {
	h := setup(t)
	cid := h.direct()
	// Bob mutes notifications and chat sound for this conversation only.
	h.call(h.two, "PATCH", fmt.Sprintf("/conversations/%d/members/%d", cid, h.users[2].ID),
		map[string]any{"muted": true, "sound_muted": true}, 200)
	// Someone else cannot change Bob's settings.
	h.call(h.one, "PATCH", fmt.Sprintf("/conversations/%d/members/%d", cid, h.users[2].ID),
		map[string]any{"muted": false}, 403)
	// A new message creates no notification for the muted member.
	h.send(cid, "muted-msg-01", "hello")
	// The chat list carries both flags so clients can silence sound.
	var chats []map[string]any
	_ = json.Unmarshal(h.call(h.two, "GET", "/conversations", nil, 200), &chats)
	found := false
	for _, c := range chats {
		if uint64(c["id"].(float64)) == cid {
			found = c["muted"] == true && c["sound_muted"] == true
		}
	}
	if !found {
		t.Fatal("chat list must carry muted and sound_muted", chats)
	}
	var ns []Notification
	_ = json.Unmarshal(h.call(h.two, "GET", "/notifications", nil, 200), &ns)
	if len(ns) != 0 {
		t.Fatal("muted member must not be notified", ns)
	}
	// Unmuting restores notifications; sound stays muted independently.
	h.call(h.two, "PATCH", fmt.Sprintf("/conversations/%d/members/%d", cid, h.users[2].ID),
		map[string]any{"muted": false}, 200)
	h.send(cid, "muted-msg-02", "again")
	_ = json.Unmarshal(h.call(h.two, "GET", "/notifications", nil, 200), &ns)
	if len(ns) != 1 {
		t.Fatal("unmuted member must be notified again", ns)
	}
	var member Member
	if e := h.a.DB.Where("conversation_id = ? AND user_id = ?", cid, h.users[2].ID).First(&member).Error; e != nil || !member.SoundMuted || member.Muted {
		t.Fatal("sound_muted must persist independently of muted", member, e)
	}
}

func TestUserSearchPartialCaseAndAt(t *testing.T) {
	h := setup(t)
	// Partial, upper-case and @-prefixed queries all find bob.
	for _, q := range []string{"bo", "BO", "@bob", "%20@BoB%20", "bob"} {
		var users []map[string]any
		_ = json.Unmarshal(h.call(h.one, "GET", "/users/search?q="+q, nil, 200), &users)
		found := false
		for _, u := range users {
			if u["username"] == "bob" {
				found = true
			}
		}
		if !found {
			t.Fatal("user search must find bob for", q, users)
		}
	}
	// Lookup tolerates spaces/@/case too.
	one := object(h.call(h.one, "GET", "/users/lookup?identity=%20@BOB", nil, 200))
	if one["username"] != "bob" {
		t.Fatal("lookup must resolve @BOB", one)
	}
}
