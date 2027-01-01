package app

import (
	"context"
	"encoding/json"
	"errors"
	"io"
	"net/http"
	"os"
	"strconv"
	"strings"
	"sync"
	"time"

	"github.com/coder/websocket"
	"golang.org/x/oauth2/google"
	"gorm.io/gorm"
	"gorm.io/gorm/clause"
)

type socketClient struct {
	conn   *websocket.Conn
	send   chan []byte
	ctx    context.Context
	cancel context.CancelFunc
}
type Hub struct {
	mu    sync.RWMutex
	users map[uint64]map[*socketClient]bool
}

func NewHub() *Hub { return &Hub{users: map[uint64]map[*socketClient]bool{}} }
func (h *Hub) Emit(uid uint64, v any) {
	b := []byte(jsonString(v))
	h.mu.RLock()
	defer h.mu.RUnlock()
	for c := range h.users[uid] {
		select {
		case c.send <- b:
		default:
			// Queue full: drop this event instead of killing the socket.
			// The client resyncs lists on the next event/ready, while a
			// cancelled connection made the app flap to "connecting"
			// during ordinary operations and uploads.
		}
	}
}
func (h *Hub) Disconnect(uid uint64) {
	h.mu.RLock()
	defer h.mu.RUnlock()
	for c := range h.users[uid] {
		c.cancel()
	}
}
func (h *Hub) Close() {
	h.mu.RLock()
	defer h.mu.RUnlock()
	for _, cs := range h.users {
		for c := range cs {
			c.cancel()
		}
	}
}
func (a *App) broadcast(cid uint64, kind string, data map[string]any) {
	var ids []uint64
	check(a.DB.Model(&Member{}).Where("conversation_id = ? AND NOT EXISTS (?)", cid,
		a.DB.Model(&ConversationBan{}).Select("1").Where("conversation_bans.conversation_id = members.conversation_id AND conversation_bans.user_id = members.user_id")).Pluck("user_id", &ids).Error)
	data["type"] = kind
	for _, uid := range ids {
		a.Hub.Emit(uid, data)
	}
}
func (a *App) socket(w http.ResponseWriter, r *http.Request, u User) {
	a.Hub.mu.RLock()
	n := len(a.Hub.users[u.ID])
	a.Hub.mu.RUnlock()
	if n >= 8 {
		fail(429, "too many connections for this user")
	}
	conn, err := websocket.Accept(w, r, &websocket.AcceptOptions{CompressionMode: websocket.CompressionDisabled, Subprotocols: []string{"baam"}, OriginPatterns: a.webSocketOriginPatterns()})
	if err != nil {
		return
	}
	conn.SetReadLimit(4096)
	ctx, cancel := context.WithCancel(r.Context())
	c := &socketClient{conn: conn, send: make(chan []byte, 256), ctx: ctx, cancel: cancel}
	a.Hub.mu.Lock()
	if a.Hub.users[u.ID] == nil {
		a.Hub.users[u.ID] = map[*socketClient]bool{}
	}
	a.Hub.users[u.ID][c] = true
	a.Hub.mu.Unlock()
	a.touchPresence(u.ID)
	defer func() {
		cancel()
		_ = conn.CloseNow()
		a.Hub.mu.Lock()
		delete(a.Hub.users[u.ID], c)
		if len(a.Hub.users[u.ID]) == 0 {
			delete(a.Hub.users, u.ID)
		}
		a.Hub.mu.Unlock()
	}()
	go func() {
		ticker := time.NewTicker(30 * time.Second)
		defer ticker.Stop()
		defer cancel()
		for {
			select {
			case <-ctx.Done():
				return
			case data := <-c.send:
				writeCtx, stop := context.WithTimeout(ctx, 10*time.Second)
				err := conn.Write(writeCtx, websocket.MessageText, data)
				stop()
				if err != nil {
					return
				}
			case <-ticker.C:
				a.touchPresence(u.ID)
				var count int64
				err := a.DB.Model(&Session{}).Where("id = ? AND expires_at > ?", tokenHash(strings.TrimPrefix(r.Header.Get("Authorization"), "Bearer ")), time.Now()).Count(&count).Error
				if err != nil || count == 0 {
					return
				}
				pingCtx, stop := context.WithTimeout(ctx, 10*time.Second)
				err = conn.Ping(pingCtx)
				stop()
				if err != nil {
					return
				}
			}
		}
	}()
	_ = conn.Write(ctx, websocket.MessageText, []byte(`{"type":"ready","resync":true}`))
	for {
		_, b, err := conn.Read(ctx)
		if err != nil {
			return
		}
		if !a.rate("socket:"+strconv.FormatUint(u.ID, 10), 60, time.Minute) {
			continue
		}
		var event struct {
			Type           string `json:"type"`
			ConversationID uint64 `json:"conversation_id"`
		}
		if json.Unmarshal(b, &event) != nil || event.Type != "typing" {
			continue
		}
		var member Member
		if a.DB.Where("conversation_id = ? AND user_id = ? AND NOT EXISTS (?)", event.ConversationID, u.ID,
			a.DB.Model(&ConversationBan{}).Select("1").Where("conversation_bans.conversation_id = ? AND conversation_bans.user_id = ?", event.ConversationID, u.ID)).First(&member).Error == nil {
			a.broadcast(event.ConversationID, "typing", map[string]any{"conversation_id": event.ConversationID, "user_id": u.ID})
		}
	}
}
func (a *App) notifications(w http.ResponseWriter, r *http.Request, u User) {
	var ns []Notification
	q := a.DB.Where("user_id = ? AND conversation_id NOT IN (?)", u.ID, bannedConversationIDs(a.DB, u.ID)).Order("id ASC").Limit(limit(r))
	if v := cursor(r, "after"); v > 0 {
		q = q.Where("id > ?", v)
	}
	check(q.Find(&ns).Error)
	out := ns[:0]
	for _, n := range ns {
		var msg Message
		if a.DB.Select("sender_id").First(&msg, n.MessageID).Error == nil {
			n.SenderID = msg.SenderID
			if msg.SenderID == u.ID {
				continue // never notify a user about their own message
			}
		}
		out = append(out, n)
	}
	respond(w, 200, out)
}
func (a *App) registerDevice(w http.ResponseWriter, r *http.Request, u User) {
	did := r.PathValue("device")
	if len(did) < 8 || len(did) > 64 {
		fail(400, "invalid device id")
	}
	var b struct{ Token string }
	decode(r, &b)
	if len(b.Token) < 20 || len(b.Token) > 4096 {
		fail(400, "invalid FCM token")
	}
	// A physical device can switch accounts: the token follows the account
	// currently signed in on it, otherwise the previous account's pushes
	// (including messages the new account just sent) land on this phone.
	check(a.DB.Clauses(clause.OnConflict{Columns: []clause.Column{{Name: "id"}}, DoUpdates: clause.AssignmentColumns([]string{"token", "user_id"})}).Create(&Device{ID: did, UserID: u.ID, Token: a.seal(b.Token)}).Error)
	respond(w, 200, map[string]bool{"ok": true})
}

type PruneResult struct {
	Messages int64 `json:"messages"`
	Files    int64 `json:"files"`
	DryRun   bool  `json:"dry_run"`
}

func (a *App) Prune(days int, mode string, dry bool) (PruneResult, error) {
	result := PruneResult{DryRun: dry}
	if days < 1 || days > 36500 || !contains([]string{"messages", "files", "both"}, mode) {
		return result, APIError{400, "invalid retention policy"}
	}
	a.retentionMu.Lock()
	defer a.retentionMu.Unlock()
	cutoff := time.Now().Add(-time.Duration(days) * 24 * time.Hour)
	// Cleanup-exempt conversations (e.g. the announcement channel)
	// keep their messages and files through every retention run.
	exemptConversations := func(db *gorm.DB) *gorm.DB {
		return db.Model(&Conversation{}).Select("id").Where("cleanup_exempt = ?", true)
	}
	// Profile images and group/channel avatars are never bulk-deleted.
	userAvatars := func(db *gorm.DB) *gorm.DB {
		return db.Table("users").Select("avatar_id").Where("avatar_id IS NOT NULL")
	}
	conversationAvatars := func(db *gorm.DB) *gorm.DB {
		return db.Table("conversations").Select("avatar_id").Where("avatar_id IS NOT NULL")
	}
	exemptMedia := func(db *gorm.DB) *gorm.DB {
		return db.Table("attachments").Select("attachments.media_id").
			Joins("JOIN messages ON messages.id = attachments.message_id").
			Joins("JOIN conversations ON conversations.id = messages.conversation_id AND conversations.cleanup_exempt = ?", true)
	}
	if mode == "messages" || mode == "both" {
		if e := a.DB.Model(&Message{}).Where("created_at < ? AND conversation_id NOT IN (?)", cutoff, exemptConversations(a.DB)).Count(&result.Messages).Error; e != nil {
			return result, e
		}
	}
	if mode == "files" || mode == "both" {
		q := a.DB.Model(&Media{}).Where("purpose = ? AND created_at < ? AND removed = ? AND id NOT IN (?) AND id NOT IN (?) AND id NOT IN (?) AND id NOT IN (?)", "attachment", cutoff, false, userAvatars(a.DB), conversationAvatars(a.DB), a.DB.Model(&Attachment{}).Select("media_id").Where("message_id IN (?)", a.DB.Model(&Message{}).Select("id").Where("created_at >= ?", cutoff)), exemptMedia(a.DB))
		if e := q.Count(&result.Files).Error; e != nil {
			return result, e
		}
	}
	if dry {
		return result, nil
	}
	if mode == "messages" || mode == "both" {
		for {
			var xs []Message
			if e := a.DB.Where("created_at < ? AND conversation_id NOT IN (?)", cutoff, exemptConversations(a.DB)).Order("id ASC").Limit(100).Find(&xs).Error; e != nil {
				return result, e
			}
			if len(xs) == 0 {
				break
			}
			if e := a.DB.Transaction(func(tx *gorm.DB) error {
				for _, m := range xs {
					if mode == "messages" {
						if e := tx.Model(&Media{}).Where("id IN (?)", tx.Model(&Attachment{}).Select("media_id").Where("message_id = ?", m.ID)).Update("retained", true).Error; e != nil {
							return e
						}
					}
					if e := purgeMessage(tx, m.ID); e != nil {
						return e
					}
				}
				return nil
			}); e != nil {
				return result, e
			}
		}
	}
	if mode == "files" || mode == "both" {
		var last uint64
		for {
			var xs []Media
			if e := a.DB.Where("purpose = ? AND created_at < ? AND removed = ? AND id > ?", "attachment", cutoff, false, last).Order("id ASC").Limit(100).Find(&xs).Error; e != nil {
				return result, e
			}
			if len(xs) == 0 {
				break
			}
			for _, m := range xs {
				last = m.ID
				if e := a.DB.Transaction(func(tx *gorm.DB) error {
					var current Media
					if e := tx.Clauses(clause.Locking{Strength: "UPDATE"}).First(&current, m.ID).Error; e != nil {
						return e
					}
					var recent int64
					if e := tx.Model(&Attachment{}).Where("media_id = ? AND message_id IN (?)", m.ID, tx.Model(&Message{}).Select("id").Where("created_at >= ?", cutoff)).Count(&recent).Error; e != nil {
						return e
					}
					if recent > 0 {
						return nil
					}
					var exempt int64
					if e := tx.Table("attachments").
						Joins("JOIN messages ON messages.id = attachments.message_id").
						Joins("JOIN conversations ON conversations.id = messages.conversation_id AND conversations.cleanup_exempt = ?", true).
						Where("attachments.media_id = ?", m.ID).Count(&exempt).Error; e != nil {
						return e
					}
					if exempt > 0 {
						return nil
					}
					var avatar int64
					if e := tx.Table("users").Where("avatar_id = ?", m.ID).Count(&avatar).Error; e != nil {
						return e
					}
					if avatar == 0 {
						if e := tx.Table("conversations").Where("avatar_id = ?", m.ID).Count(&avatar).Error; e != nil {
							return e
						}
					}
					if avatar > 0 {
						return nil
					}
					return tx.Model(&current).Updates(map[string]any{"removed": true, "retained": false}).Error
				}); e != nil {
					return result, e
				}
			}
		}
	}
	return result, a.sweep()
}
func (a *App) retention(w http.ResponseWriter, r *http.Request, u User) {
	a.require(u, "admin.retention")
	var b struct {
		Days   int
		Mode   string
		DryRun bool `json:"dry_run"`
	}
	decode(r, &b)
	result, e := a.Prune(b.Days, b.Mode, b.DryRun)
	check(e)
	if !b.DryRun {
		a.audit(u, "retention."+b.Mode, 0)
	}
	respond(w, 200, result)
}
func (a *App) sweep() error {
	// Dead direct chats: both sides deleted with nothing visible
	// remaining, or orphaned and empty.
	if _, e := a.cleanupDeadDirectChats(); e != nil {
		return e
	}
	now := time.Now()
	if e := a.DB.Delete(&Session{}, "expires_at < ?", now).Error; e != nil {
		return e
	}
	if e := a.DB.Delete(&Story{}, "expires_at < ?", now).Error; e != nil {
		return e
	}
	if e := a.DB.Delete(&Invitation{}, "created_at < ?", now.Add(-30*24*time.Hour)).Error; e != nil {
		return e
	}
	if e := a.DB.Delete(&Notification{}, "created_at < ?", now.Add(-7*24*time.Hour)).Error; e != nil {
		return e
	}
	if e := a.DB.Delete(&ReactionNotification{}, "seen = ? AND updated_at < ?", true, now.Add(-30*24*time.Hour)).Error; e != nil {
		return e
	}
	if e := a.DB.Delete(&Audit{}, "created_at < ?", now.Add(-90*24*time.Hour)).Error; e != nil {
		return e
	}
	var last uint64
	for {
		var files []Media
		if e := a.DB.Where("id > ?", last).Order("id ASC").Limit(200).Find(&files).Error; e != nil {
			return e
		}
		if len(files) == 0 {
			break
		}
		for _, m := range files {
			last = m.ID
			var garbage bool
			if e := a.DB.Transaction(func(tx *gorm.DB) error {
				var current Media
				if e := tx.Clauses(clause.Locking{Strength: "UPDATE"}).First(&current, m.ID).Error; e != nil {
					return e
				}
				referenced := mediaReferenced(tx, m.ID)
				garbage = !referenced && !current.Retained && current.CreatedAt.Before(now.Add(-24*time.Hour))
				if garbage && !current.Removed {
					current.Removed = true
					return tx.Model(&current).Update("removed", true).Error
				}
				return nil
			}); e != nil {
				return e
			}
			if m.Removed || garbage {
				a.deleteStored(m)
				var e error
				if e != nil && !errors.Is(e, os.ErrNotExist) {
					continue
				}
				if garbage {
					if e = a.DB.Delete(&Media{}, m.ID).Error; e != nil {
						return e
					}
				}
			}
		}
	}
	return nil
}
func (a *App) Background(ctx context.Context) {
	var pushClient *http.Client
	if a.Config.FirebaseFile != "" && a.Config.FirebaseProject != "" {
		b, e := os.ReadFile(a.Config.FirebaseFile)
		if e == nil {
			jwt, e := google.JWTConfigFromJSON(b, "https://www.googleapis.com/auth/firebase.messaging")
			if e == nil {
				pushClient = jwt.Client(ctx)
				pushClient.Timeout = 10 * time.Second
			}
		}
	}
	fast := time.NewTicker(3 * time.Second)
	defer fast.Stop()
	slow := time.NewTicker(time.Hour)
	defer slow.Stop()
	for {
		select {
		case <-ctx.Done():
			return
		case <-fast.C:
			if pushClient != nil {
				a.pushBatch(ctx, pushClient)
			}
		case <-slow.C:
			func() {
				defer func() { _ = recover() }()
				l := a.limit()
				if l.RetentionDays > 0 {
					_, _ = a.Prune(l.RetentionDays, l.RetentionMode, false)
				} else {
					_ = a.sweep()
				}
			}()
		}
	}
}
func (a *App) pushBatch(ctx context.Context, client *http.Client) {
	var ns []Notification
	if a.DB.Where("pushed = ? AND attempts < ? AND retry_at < ?", false, 6, time.Now()).Order("id ASC").Limit(50).Find(&ns).Error != nil {
		return
	}
	for _, n := range ns {
		if ctx.Err() != nil {
			return
		}
		var msg Message
		senderID := uint64(0)
		if a.DB.Select("sender_id").First(&msg, n.MessageID).Error == nil {
			senderID = msg.SenderID
			if senderID == n.UserID {
				_ = a.DB.Model(&n).Update("pushed", true).Error
				continue // never push a user about their own message
			}
		}
		var ds []Device
		if a.DB.Where("user_id = ?", n.UserID).Find(&ds).Error != nil {
			continue
		}
		sent := len(ds) > 0
		for _, d := range ds {
			payload := map[string]any{"message": map[string]any{"token": a.unseal(d.Token), "data": map[string]string{"notification_id": strconv.FormatUint(n.ID, 10), "conversation_id": strconv.FormatUint(n.ConversationID, 10), "message_id": strconv.FormatUint(n.MessageID, 10), "sender_id": strconv.FormatUint(senderID, 10)}, "notification": map[string]string{"title": "بام", "body": "پیام جدید دارید"}, "android": map[string]any{"priority": "high", "notification": map[string]string{"channel_id": "messages", "tag": "baam-" + strconv.FormatUint(n.ID, 10)}}}}
			req, e := http.NewRequestWithContext(ctx, "POST", "https://fcm.googleapis.com/v1/projects/"+a.Config.FirebaseProject+"/messages:send", strings.NewReader(jsonString(payload)))
			if e != nil {
				sent = false
				continue
			}
			req.Header.Set("Content-Type", "application/json")
			res, e := client.Do(req)
			if e != nil {
				sent = false
				continue
			}
			_, _ = io.Copy(io.Discard, io.LimitReader(res.Body, 64<<10))
			_ = res.Body.Close()
			if res.StatusCode >= 300 {
				sent = false
			}
		}
		_ = a.DB.Model(&n).Updates(map[string]any{"pushed": sent, "attempts": n.Attempts + 1, "retry_at": time.Now().Add(time.Duration(1<<n.Attempts) * time.Minute)}).Error
	}
}
