package app

import (
	"encoding/json"
	"net/http"
	"strconv"
	"strings"
	"time"
	"unicode/utf8"

	"gorm.io/gorm"
	"gorm.io/gorm/clause"
)

type sendBody struct {
	ClientID  string   `json:"client_id"`
	Kind      string   `json:"kind"`
	Body      string   `json:"body"`
	Caption   string   `json:"caption"`
	ReplyID   *uint64  `json:"reply_id"`
	ForwardID *uint64  `json:"forward_id"`
	MediaIDs  []uint64 `json:"media_ids"`
	Options   []string `json:"options"`
}

func (a *App) messageFor(u User, mid uint64) Message {
	var m Message
	if a.DB.First(&m, mid).Error != nil {
		fail(404, "message not found")
	}
	a.member(u, m.ConversationID)
	return m
}
func (a *App) messageView(m Message, u User) map[string]any {
	view := map[string]any{"id": m.ID, "conversation_id": m.ConversationID, "sender_id": m.SenderID, "client_id": m.ClientID, "kind": m.Kind, "reply_id": m.ReplyID, "forward_id": m.ForwardID, "deleted": m.Deleted, "edited": m.Edited, "created_at": m.CreatedAt, "body": "", "caption": "", "media": []Media{}}
	var sender User
	if a.DB.First(&sender, m.SenderID).Error == nil {
		view["sender"] = publicUser(sender)
	}
	// Seen receipts: members (other than the sender) whose read cursor
	// has reached this message.
	var readers []User
	check(a.DB.Where("id IN (?)", a.DB.Model(&Member{}).Select("user_id").Where("conversation_id = ? AND user_id <> ? AND read_id >= ?", m.ConversationID, m.SenderID, m.ID)).Order("id ASC").Find(&readers).Error)
	seenBy := []any{}
	for _, reader := range readers {
		seenBy = append(seenBy, publicUser(reader))
	}
	var viewCount int64
	check(a.DB.Model(&MessageView{}).Where("message_id = ?", m.ID).Count(&viewCount).Error)
	view["views"] = viewCount
	view["seen_count"] = len(seenBy)
	if len(seenBy) > 50 {
		seenBy = seenBy[:50]
	}
	view["seen_by"] = seenBy
	if m.Deleted {
		return view
	}
	view["body"] = a.unseal(m.Body)
	view["caption"] = a.unseal(m.Caption)
	var media []Media
	check(a.DB.Where("id IN (?)", a.DB.Model(&Attachment{}).Select("media_id").Where("message_id = ?", m.ID)).Order("id ASC").Find(&media).Error)
	view["media"] = media
	var reactions []struct {
		Emoji string `json:"emoji"`
		Count int64  `json:"count"`
		Mine  bool   `json:"mine"`
	}
	check(a.DB.Model(&Reaction{}).Select("emoji, count(*) as count, max(case when user_id = ? then 1 else 0 end) = 1 as mine", u.ID).Where("message_id = ?", m.ID).Group("emoji").Scan(&reactions).Error)
	view["reactions"] = reactions
	if m.Kind == "poll" {
		var p Poll
		if a.DB.First(&p, "message_id = ?", m.ID).Error == nil {
			var options []string
			check(json.Unmarshal([]byte(a.unseal(p.Options)), &options))
			counts := make([]int64, len(options))
			var vs []struct {
				Choice int
				Total  int64
			}
			check(a.DB.Model(&Vote{}).Select("choice, count(*) as total").Where("message_id = ?", m.ID).Group("choice").Scan(&vs).Error)
			for _, v := range vs {
				if v.Choice >= 0 && v.Choice < len(counts) {
					counts[v.Choice] = v.Total
				}
			}
			var vote Vote
			choice := -1
			if a.DB.Where("message_id = ? AND user_id = ?", m.ID, u.ID).First(&vote).Error == nil {
				choice = vote.Choice
			}
			view["poll"] = map[string]any{"question": a.unseal(p.Question), "options": options, "counts": counts, "choice": choice, "closed": p.Closed}
		}
	}
	return view
}
func (a *App) messages(w http.ResponseWriter, r *http.Request, u User) {
	c, mem := a.member(u, id(r))
	q := a.DB.Where("conversation_id = ? AND deleted = ? AND id > ? AND id NOT IN (?)", c.ID, false, mem.ClearedUpTo, a.DB.Model(&Hidden{}).Select("message_id").Where("user_id = ?", u.ID))
	before, after := cursor(r, "before"), cursor(r, "after")
	if before > 0 && after > 0 {
		fail(400, "use before or after, not both")
	}
	if before > 0 {
		q = q.Where("id < ?", before)
	}
	if after > 0 {
		q = q.Where("id > ?", after).Order("id ASC")
	} else {
		q = q.Order("id DESC")
	}
	var ms []Message
	check(q.Limit(limit(r)).Find(&ms).Error)
	if c.Kind == "channel" {
		// Channel post views: one per viewer, sender excluded.
		for _, m := range ms {
			if m.SenderID != u.ID {
				_ = a.DB.Clauses(clause.OnConflict{DoNothing: true}).Create(&MessageView{MessageID: m.ID, UserID: u.ID}).Error
			}
		}
	}
	out := []any{}
	for _, m := range ms {
		out = append(out, a.messageView(m, u))
	}
	respond(w, 200, out)
}
func (a *App) sendMessage(w http.ResponseWriter, r *http.Request, u User) {
	if !a.rate("send:"+strconv.FormatUint(u.ID, 10), 120, time.Minute) {
		fail(429, "message rate exceeded")
	}
	c, mem := a.member(u, id(r))
	a.require(u, "chat.send")
	if c.Kind == "channel" {
		a.chatPermission(u, c, mem, "post")
	}
	if c.Kind == "direct" {
		var peer Member
		check(a.DB.Where("conversation_id = ? AND user_id <> ?", c.ID, u.ID).First(&peer).Error)
		if a.blocked(u.ID, peer.UserID) {
			fail(403, "direct messaging unavailable")
		}
	}
	var b sendBody
	decode(r, &b)
	if len(b.ClientID) < 8 || len(b.ClientID) > 64 {
		fail(400, "client_id must be a stable random identifier (8..64 chars)")
	}
	var duplicate Message
	if a.DB.Where("sender_id = ? AND client_id = ?", u.ID, b.ClientID).First(&duplicate).Error == nil {
		if duplicate.ConversationID != c.ID {
			fail(409, "client_id reused in another conversation")
		}
		respond(w, 200, a.messageView(duplicate, u))
		return
	}
	l := a.limitsFor(u)
	forward := false
	if b.ForwardID != nil {
		source := a.messageFor(u, *b.ForwardID)
		if source.Deleted || source.Kind == "poll" {
			fail(400, "message cannot be forwarded")
		}
		b.Kind = source.Kind
		b.Body = a.unseal(source.Body)
		b.Caption = a.unseal(source.Caption)
		b.MediaIDs = nil
		var ats []Attachment
		check(a.DB.Where("message_id = ?", source.ID).Find(&ats).Error)
		for _, at := range ats {
			b.MediaIDs = append(b.MediaIDs, at.MediaID)
		}
		forward = true
	}
	if !contains([]string{"text", "image", "video", "voice", "music", "document", "location", "poll"}, b.Kind) {
		fail(400, "invalid message type")
	}
	if b.Kind != "poll" && b.Kind != "text" {
		a.require(u, "chat."+b.Kind)
	}
	if utf8.RuneCountInString(b.Body) > l.Text || utf8.RuneCountInString(b.Caption) > l.Caption {
		fail(400, "text or caption exceeds configured length")
	}
	if b.Kind == "text" && strings.TrimSpace(b.Body) == "" {
		fail(400, "empty message")
	}
	if b.Kind == "location" {
		var loc struct{ Latitude, Longitude float64 }
		if json.Unmarshal([]byte(b.Body), &loc) != nil || loc.Latitude < -90 || loc.Latitude > 90 || loc.Longitude < -180 || loc.Longitude > 180 {
			fail(400, "invalid location")
		}
	}
	isMedia := contains([]string{"image", "video", "voice", "music", "document"}, b.Kind)
	if isMedia {
		max := 1
		if b.Kind == "image" {
			max = 4
		}
		if len(b.MediaIDs) < 1 || len(b.MediaIDs) > max {
			fail(400, "invalid attachment count")
		}
	} else if len(b.MediaIDs) > 0 {
		fail(400, "unexpected attachments")
	}
	if b.ReplyID != nil {
		reply := a.messageFor(u, *b.ReplyID)
		if reply.ConversationID != c.ID || reply.Deleted {
			fail(400, "reply must reference a live message in the same conversation")
		}
	}
	if b.Kind == "poll" {
		if c.Kind != "channel" {
			fail(400, "polls are supported in channels")
		}
		a.chatPermission(u, c, mem, "poll")
		if !validName(b.Body, l.Text) || len(b.Options) < 2 || len(b.Options) > 10 {
			fail(400, "poll needs 2..10 options")
		}
		for _, o := range b.Options {
			if !validName(o, 100) {
				fail(400, "invalid poll option")
			}
		}
	}
	m := Message{ConversationID: c.ID, SenderID: u.ID, ClientID: b.ClientID, Kind: b.Kind, Body: a.seal(b.Body), Caption: a.seal(b.Caption), ReplyID: b.ReplyID, ForwardID: b.ForwardID}
	err := a.DB.Transaction(func(tx *gorm.DB) error {
		var current Member
		if e := tx.Where("conversation_id = ? AND user_id = ?", c.ID, u.ID).First(&current).Error; e != nil {
			return e
		}
		if e := tx.Create(&m).Error; e != nil {
			return e
		}
		seen := map[uint64]bool{}
		for _, fid := range b.MediaIDs {
			if seen[fid] {
				return APIError{400, "duplicate attachment"}
			}
			seen[fid] = true
			var f Media
			if e := tx.Clauses(clause.Locking{Strength: "UPDATE"}).First(&f, fid).Error; e != nil {
				return e
			}
			if f.Removed || f.Kind != b.Kind || f.Purpose != "attachment" || (!forward && f.OwnerID != u.ID) {
				return APIError{403, "attachment unavailable"}
			}
			if e := tx.Create(&Attachment{MessageID: m.ID, MediaID: fid}).Error; e != nil {
				return e
			}
		}
		if m.Kind == "poll" {
			if e := tx.Create(&Poll{MessageID: m.ID, Question: a.seal(b.Body), Options: a.seal(jsonString(b.Options))}).Error; e != nil {
				return e
			}
		}
		var members []Member
		if e := tx.Where("conversation_id = ? AND user_id <> ? AND muted = ?", c.ID, u.ID, false).Find(&members).Error; e != nil {
			return e
		}
		ns := make([]Notification, 0, len(members))
		for _, member := range members {
			ns = append(ns, Notification{UserID: member.UserID, ConversationID: c.ID, MessageID: m.ID, Kind: "message"})
		}
		if len(ns) > 0 {
			if e := tx.CreateInBatches(ns, 200).Error; e != nil {
				return e
			}
		}
		return tx.Model(&Conversation{}).Where("id = ?", c.ID).Update("updated_at", time.Now()).Error
	})
	if err != nil {
		if e, ok := err.(APIError); ok {
			panic(e)
		}
		var retry Message
		if a.DB.Where("sender_id = ? AND client_id = ? AND conversation_id = ?", u.ID, b.ClientID, c.ID).First(&retry).Error == nil {
			respond(w, 200, a.messageView(retry, u))
			return
		}
		check(err)
	}
	_ = a.DB.Model(&Member{}).Where("conversation_id = ?", c.ID).Update("hidden_chat", false).Error
	a.broadcast(c.ID, "message.created", map[string]any{"conversation_id": c.ID, "message_id": m.ID})
	respond(w, 201, a.messageView(m, u))
}
func (e APIError) Error() string { return e.Message }
func (a *App) editMessage(w http.ResponseWriter, r *http.Request, u User) {
	m := a.messageFor(u, id(r))
	if m.SenderID != u.ID || m.Deleted || m.Kind == "poll" {
		fail(403, "message cannot be edited")
	}
	a.require(u, "chat.send")
	c, mem := a.member(u, m.ConversationID)
	l := a.limitsFor(u)
	// Edit window: private 24h, group/channel 48h for normal users
	// (admin-configurable per role; 0 = unlimited). Group/channel
	// owner and admins are not window-limited. Delete is always allowed.
	hours := l.EditPrivateHours
	if c.Kind != "direct" {
		hours = l.EditGroupHours
		p := perms(mem.Permissions)
		if c.OwnerID == u.ID || p["delete_messages"] || p["manage_admins"] || p["edit_info"] {
			hours = 0
		}
	}
	if hours > 0 && time.Since(m.CreatedAt) > time.Duration(hours)*time.Hour {
		fail(403, "edit window expired")
	}
	var b struct{ Body, Caption string }
	decode(r, &b)
	if utf8.RuneCountInString(b.Body) > l.Text || utf8.RuneCountInString(b.Caption) > l.Caption || (m.Kind == "text" && strings.TrimSpace(b.Body) == "") {
		fail(400, "invalid text length")
	}
	if m.Kind == "location" {
		fail(400, "send a new location to change coordinates")
	}
	check(a.DB.Model(&m).Updates(map[string]any{"body": a.seal(b.Body), "caption": a.seal(b.Caption), "edited": true}).Error)
	a.broadcast(m.ConversationID, "message.updated", map[string]any{"conversation_id": m.ConversationID, "message_id": m.ID})
	check(a.DB.First(&m, m.ID).Error)
	respond(w, 200, a.messageView(m, u))
}
func (a *App) deleteMessage(w http.ResponseWriter, r *http.Request, u User) {
	m := a.messageFor(u, id(r))
	scope := r.URL.Query().Get("scope")
	if scope == "self" {
		check(a.DB.Clauses(clause.OnConflict{DoNothing: true}).Create(&Hidden{UserID: u.ID, MessageID: m.ID}).Error)
		respond(w, 200, map[string]bool{"ok": true})
		return
	}
	if scope != "all" {
		fail(400, "scope must be self or all")
	}
	c, member := a.member(u, m.ConversationID)
	if m.SenderID != u.ID {
		if c.Kind == "direct" {
			fail(403, "only the sender may delete this message for everyone")
		}
		a.chatPermission(u, c, member, "delete_messages")
	}
	// Fully removed, no tombstone: row, attachments, reactions, pins,
	// poll/votes, notifications, views and reply references all go.
	var mediaIDs []uint64
	_ = a.DB.Model(&Attachment{}).Where("message_id = ?", m.ID).Pluck("media_id", &mediaIDs).Error
	check(a.DB.Transaction(func(tx *gorm.DB) error {
		if e := purgeMessage(tx, m.ID); e != nil {
			return e
		}
		if len(mediaIDs) > 0 {
			return tx.Model(&Media{}).Where("id IN (?)", mediaIDs).Update("removed", true).Error
		}
		return nil
	}))
	a.broadcast(c.ID, "message.deleted", map[string]any{"conversation_id": c.ID, "message_id": m.ID})
	respond(w, 200, map[string]bool{"ok": true})
}
func (a *App) pinMessage(w http.ResponseWriter, r *http.Request, u User) {
	m := a.messageFor(u, id(r))
	c, member := a.member(u, m.ConversationID)
	if c.Kind != "direct" {
		a.chatPermission(u, c, member, "pin")
	}
	var b struct{ Pinned bool }
	decode(r, &b)
	if b.Pinned {
		if m.Deleted {
			fail(400, "deleted message")
		}
		check(a.DB.Clauses(clause.OnConflict{DoNothing: true}).Create(&Pin{ConversationID: c.ID, MessageID: m.ID}).Error)
	} else {
		check(a.DB.Delete(&Pin{}, "conversation_id = ? AND message_id = ?", c.ID, m.ID).Error)
	}
	a.broadcast(c.ID, "pins.updated", map[string]any{"conversation_id": c.ID})
	respond(w, 200, map[string]bool{"ok": true})
}
func (a *App) pins(w http.ResponseWriter, r *http.Request, u User) {
	c, _ := a.member(u, id(r))
	var ms []Message
	q := a.DB.Where("conversation_id = ? AND id IN (?)", c.ID, a.DB.Model(&Pin{}).Select("message_id").Where("conversation_id = ?", c.ID)).Where("id NOT IN (?)", a.DB.Model(&Hidden{}).Select("message_id").Where("user_id = ?", u.ID)).Order("id DESC").Limit(limit(r))
	if v := cursor(r, "before"); v > 0 {
		q = q.Where("id < ?", v)
	}
	check(q.Find(&ms).Error)
	out := []any{}
	for _, m := range ms {
		out = append(out, a.messageView(m, u))
	}
	respond(w, 200, out)
}
func (a *App) react(w http.ResponseWriter, r *http.Request, u User) {
	m := a.messageFor(u, id(r))
	if m.Deleted {
		fail(400, "deleted message")
	}
	var b struct{ Emoji string }
	decode(r, &b)
	if utf8.RuneCountInString(b.Emoji) > 8 {
		fail(400, "reaction too long")
	}
	if b.Emoji == "" {
		check(a.DB.Delete(&Reaction{}, "message_id = ? AND user_id = ?", m.ID, u.ID).Error)
	} else {
		var conv Conversation
		if a.DB.First(&conv, m.ConversationID).Error == nil && conv.AllowedReactions != "" {
			var allowed []string
			_ = json.Unmarshal([]byte(conv.AllowedReactions), &allowed)
			if len(allowed) > 0 && !contains(allowed, b.Emoji) {
				fail(403, "reaction not allowed in this conversation")
			}
		}
		check(a.DB.Clauses(clause.OnConflict{Columns: []clause.Column{{Name: "message_id"}, {Name: "user_id"}}, DoUpdates: clause.AssignmentColumns([]string{"emoji"})}).Create(&Reaction{MessageID: m.ID, UserID: u.ID, Emoji: b.Emoji}).Error)
	}
	a.broadcast(m.ConversationID, "message.updated", map[string]any{"conversation_id": m.ConversationID, "message_id": m.ID})
	respond(w, 200, map[string]bool{"ok": true})
}
func (a *App) vote(w http.ResponseWriter, r *http.Request, u User) {
	m := a.messageFor(u, id(r))
	if m.Deleted || m.Kind != "poll" {
		fail(400, "not a poll")
	}
	var b struct{ Choice int }
	decode(r, &b)
	check(a.DB.Transaction(func(tx *gorm.DB) error {
		var p Poll
		if e := tx.Clauses(clause.Locking{Strength: "UPDATE"}).First(&p, "message_id = ?", m.ID).Error; e != nil {
			return e
		}
		var options []string
		check(json.Unmarshal([]byte(a.unseal(p.Options)), &options))
		if p.Closed || b.Choice < 0 || b.Choice >= len(options) {
			return APIError{400, "poll closed or invalid option"}
		}
		return tx.Clauses(clause.OnConflict{Columns: []clause.Column{{Name: "message_id"}, {Name: "user_id"}}, DoUpdates: clause.AssignmentColumns([]string{"choice"})}).Create(&Vote{MessageID: m.ID, UserID: u.ID, Choice: b.Choice}).Error
	}))
	a.broadcast(m.ConversationID, "message.updated", map[string]any{"conversation_id": m.ConversationID, "message_id": m.ID})
	respond(w, 200, a.messageView(m, u))
}
func (a *App) closePoll(w http.ResponseWriter, r *http.Request, u User) {
	m := a.messageFor(u, id(r))
	c, member := a.member(u, m.ConversationID)
	a.chatPermission(u, c, member, "poll")
	check(a.DB.Model(&Poll{}).Where("message_id = ?", m.ID).Update("closed", true).Error)
	respond(w, 200, map[string]bool{"ok": true})
}
func (a *App) markRead(w http.ResponseWriter, r *http.Request, u User) {
	c, _ := a.member(u, id(r))
	var b struct {
		MessageID uint64 `json:"message_id"`
	}
	decode(r, &b)
	m := a.messageFor(u, b.MessageID)
	if m.ConversationID != c.ID {
		fail(400, "wrong conversation")
	}
	check(a.DB.Model(&Member{}).Where("conversation_id = ? AND user_id = ? AND read_id < ?", c.ID, u.ID, m.ID).Update("read_id", m.ID).Error)
	a.broadcast(c.ID, "message.read", map[string]any{"conversation_id": c.ID, "user_id": u.ID, "message_id": m.ID, "reader": publicUser(u)})
	respond(w, 200, map[string]bool{"ok": true})
}
func purgeMessage(tx *gorm.DB, mid uint64) error {
	for _, m := range []any{&Attachment{}, &Hidden{}, &Pin{}, &Reaction{}, &Poll{}, &Vote{}, &Notification{}, &MessageView{}} {
		if e := tx.Delete(m, "message_id = ?", mid).Error; e != nil {
			return e
		}
	}
	if e := tx.Model(&Message{}).Where("reply_id = ?", mid).Update("reply_id", nil).Error; e != nil {
		return e
	}
	if e := tx.Model(&Message{}).Where("forward_id = ?", mid).Update("forward_id", nil).Error; e != nil {
		return e
	}
	return tx.Delete(&Message{}, mid).Error
}

// seenBy lists readers of a message with cursor pagination (after=user id).
func (a *App) seenBy(w http.ResponseWriter, r *http.Request, u User) {
	m := a.messageFor(u, id(r))
	q := a.DB.Where("id IN (?) AND id <> ?", a.DB.Model(&Member{}).Select("user_id").Where("conversation_id = ? AND read_id >= ?", m.ConversationID, m.ID), m.SenderID).Order("id ASC").Limit(limit(r))
	if v := cursor(r, "after"); v > 0 {
		q = q.Where("id > ?", v)
	}
	var readers []User
	check(q.Find(&readers).Error)
	out := []any{}
	for _, reader := range readers {
		out = append(out, publicUser(reader))
	}
	respond(w, 200, out)
}
