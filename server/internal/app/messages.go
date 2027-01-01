package app

import (
	"encoding/json"
	"errors"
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
	return a.messageViews([]Message{m}, u)[0]
}

type reactionCount struct {
	MessageID uint64 `json:"-"`
	Emoji     string `json:"emoji"`
	Count     int64  `json:"count"`
	Mine      bool   `json:"mine"`
}

// messageViews renders message views with batched queries (senders,
// readers, view counts, media, reactions, polls) instead of several
// queries per message. Output shape matches the old per-message view.
func (a *App) messageViews(ms []Message, u User) []map[string]any {
	views := make([]map[string]any, len(ms))
	if len(ms) == 0 {
		return views
	}
	ids := make([]uint64, 0, len(ms))
	senderIDs := []uint64{}
	seenSender := map[uint64]bool{}
	for _, m := range ms {
		ids = append(ids, m.ID)
		if !seenSender[m.SenderID] {
			seenSender[m.SenderID] = true
			senderIDs = append(senderIDs, m.SenderID)
		}
	}
	senders := map[uint64]User{}
	var senderRows []User
	check(a.DB.Where("id IN ?", senderIDs).Find(&senderRows).Error)
	for _, s := range senderRows {
		senders[s.ID] = s
	}
	// Seen receipts: members (other than the sender) whose read cursor
	// has reached each message, in one query for the whole page.
	readersOf := map[uint64][]uint64{} // message id -> reader user ids
	{
		parts := make([]string, 0, len(ms))
		args := make([]any, 0, len(ms)*3)
		for _, m := range ms {
			parts = append(parts, "(conversation_id = ? AND read_id >= ? AND user_id <> ?)")
			args = append(args, m.ConversationID, m.ID, m.SenderID)
		}
		var rows []struct {
			ConversationID uint64
			UserID         uint64
			ReadID         uint64
		}
		check(a.DB.Model(&Member{}).Select("conversation_id, user_id, read_id").
			Where(strings.Join(parts, " OR "), args...).
			Order("user_id ASC").Scan(&rows).Error)
		for _, m := range ms {
			for _, r := range rows {
				if r.ConversationID == m.ConversationID && r.ReadID >= m.ID && r.UserID != m.SenderID {
					readersOf[m.ID] = append(readersOf[m.ID], r.UserID)
				}
			}
		}
	}
	readerUsers := map[uint64]User{}
	{
		var rids []uint64
		seen := map[uint64]bool{}
		for _, list := range readersOf {
			for _, rid := range list {
				if !seen[rid] {
					seen[rid] = true
					rids = append(rids, rid)
				}
			}
		}
		if len(rids) > 0 {
			var rows []User
			check(a.DB.Where("id IN ?", rids).Find(&rows).Error)
			for _, r := range rows {
				readerUsers[r.ID] = r
			}
		}
	}
	viewCounts := map[uint64]int64{}
	{
		var rows []struct {
			MessageID uint64
			Count     int64
		}
		check(a.DB.Model(&MessageView{}).Select("message_id, count(*) as count").
			Where("message_id IN ?", ids).Group("message_id").Scan(&rows).Error)
		for _, r := range rows {
			viewCounts[r.MessageID] = r.Count
		}
	}
	mediaOf := map[uint64][]Media{}
	reactionsOf := map[uint64][]reactionCount{}
	pollsOf := map[uint64]map[string]any{}
	{
		var ats []Attachment
		check(a.DB.Where("message_id IN ?", ids).Find(&ats).Error)
		if len(ats) > 0 {
			mediaIDs := make([]uint64, 0, len(ats))
			for _, at := range ats {
				mediaIDs = append(mediaIDs, at.MediaID)
			}
			var mediaRows []Media
			check(a.DB.Where("id IN ?", mediaIDs).Order("id ASC").Find(&mediaRows).Error)
			byID := map[uint64]Media{}
			for _, f := range mediaRows {
				byID[f.ID] = f
			}
			// Keep the old media order (media id ascending) per message.
			for _, f := range mediaRows {
				for _, at := range ats {
					if at.MediaID == f.ID {
						mediaOf[at.MessageID] = append(mediaOf[at.MessageID], byID[at.MediaID])
					}
				}
			}
		}
		var rrows []reactionCount
		check(a.DB.Model(&Reaction{}).
			Select("message_id, emoji, count(*) as count, max(case when user_id = ? then 1 else 0 end) = 1 as mine", u.ID).
			Where("message_id IN ?", ids).Group("message_id, emoji").Scan(&rrows).Error)
		for _, r := range rrows {
			reactionsOf[r.MessageID] = append(reactionsOf[r.MessageID], r)
		}
		var pollIDs []uint64
		for _, m := range ms {
			if m.Kind == "poll" && !m.Deleted {
				pollIDs = append(pollIDs, m.ID)
			}
		}
		if len(pollIDs) > 0 {
			var polls []Poll
			check(a.DB.Where("message_id IN ?", pollIDs).Find(&polls).Error)
			voteCounts := map[uint64]map[int]int64{}
			var vrows []struct {
				MessageID uint64
				Choice    int
				Total     int64
			}
			check(a.DB.Model(&Vote{}).Select("message_id, choice, count(*) as total").
				Where("message_id IN ?", pollIDs).Group("message_id, choice").Scan(&vrows).Error)
			for _, v := range vrows {
				if voteCounts[v.MessageID] == nil {
					voteCounts[v.MessageID] = map[int]int64{}
				}
				voteCounts[v.MessageID][v.Choice] = v.Total
			}
			myChoice := map[uint64]int{}
			var myVotes []Vote
			check(a.DB.Where("message_id IN ? AND user_id = ?", pollIDs, u.ID).Find(&myVotes).Error)
			for _, v := range myVotes {
				myChoice[v.MessageID] = v.Choice
			}
			for _, p := range polls {
				var options []string
				check(json.Unmarshal([]byte(a.unseal(p.Options)), &options))
				counts := make([]int64, len(options))
				for choice, total := range voteCounts[p.MessageID] {
					if choice >= 0 && choice < len(counts) {
						counts[choice] = total
					}
				}
				choice, ok := myChoice[p.MessageID]
				if !ok {
					choice = -1
				}
				pollsOf[p.MessageID] = map[string]any{"question": a.unseal(p.Question), "options": options, "counts": counts, "choice": choice, "closed": p.Closed}
			}
		}
	}
	for i, m := range ms {
		view := map[string]any{"id": m.ID, "conversation_id": m.ConversationID, "sender_id": m.SenderID, "client_id": m.ClientID, "kind": m.Kind, "reply_id": m.ReplyID, "forward_id": m.ForwardID, "deleted": m.Deleted, "edited": m.Edited, "created_at": m.CreatedAt, "body": "", "caption": "", "media": []Media{}}
		if sender, ok := senders[m.SenderID]; ok {
			view["sender"] = publicUser(sender)
		}
		seenBy := []any{}
		for _, rid := range readersOf[m.ID] {
			if reader, ok := readerUsers[rid]; ok {
				seenBy = append(seenBy, publicUser(reader))
			}
		}
		view["views"] = viewCounts[m.ID]
		view["seen_count"] = len(seenBy)
		if len(seenBy) > 50 {
			seenBy = seenBy[:50]
		}
		view["seen_by"] = seenBy
		if !m.Deleted {
			view["body"] = a.unseal(m.Body)
			view["caption"] = a.unseal(m.Caption)
			if media, ok := mediaOf[m.ID]; ok {
				view["media"] = media
			}
			if rs, ok := reactionsOf[m.ID]; ok {
				view["reactions"] = rs
			} else {
				view["reactions"] = []reactionCount{}
			}
			if poll, ok := pollsOf[m.ID]; ok {
				view["poll"] = poll
			}
		}
		views[i] = view
	}
	return views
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
	if c.Kind == "channel" && len(ms) > 0 {
		// Channel post views: one per viewer, sender excluded. New
		// views are broadcast to all members in one batched event so
		// view counters update in realtime.
		pageIDs := make([]uint64, 0, len(ms))
		for _, m := range ms {
			pageIDs = append(pageIDs, m.ID)
		}
		var already []uint64
		check(a.DB.Model(&MessageView{}).Where("user_id = ? AND message_id IN ?", u.ID, pageIDs).
			Pluck("message_id", &already).Error)
		seen := map[uint64]bool{}
		for _, mid := range already {
			seen[mid] = true
		}
		var fresh []MessageView
		var freshIDs []uint64
		for _, m := range ms {
			if m.SenderID != u.ID && !seen[m.ID] {
				fresh = append(fresh, MessageView{MessageID: m.ID, UserID: u.ID})
				freshIDs = append(freshIDs, m.ID)
			}
		}
		if len(fresh) > 0 {
			check(a.DB.Clauses(clause.OnConflict{DoNothing: true}).CreateInBatches(fresh, 200).Error)
			var rows []struct {
				MessageID uint64
				Count     int64
			}
			check(a.DB.Model(&MessageView{}).Select("message_id, count(*) as count").
				Where("message_id IN ?", freshIDs).Group("message_id").Scan(&rows).Error)
			items := make([]map[string]any, 0, len(rows))
			for _, row := range rows {
				items = append(items, map[string]any{"message_id": row.MessageID, "views": row.Count})
			}
			a.broadcast(c.ID, "message.views.updated", map[string]any{"conversation_id": c.ID, "items": items})
		}
	}
	views := a.messageViews(ms, u)
	out := make([]any, len(views))
	for i, v := range views {
		out[i] = v
	}
	respond(w, 200, out)
}
func (a *App) sendRate(u User) {
	if !a.rate("send:"+strconv.FormatUint(u.ID, 10), 120, time.Minute) {
		fail(429, "message rate exceeded")
	}
}
func (a *App) sendMessage(w http.ResponseWriter, r *http.Request, u User) {
	a.sendRate(u)
	c, mem := a.member(u, id(r))
	var b sendBody
	decode(r, &b)
	a.deliverMessage(w, u, c, mem, b, 0, false)
}

// sendDirectMessage sends the first (or any) message to a peer by
// identity, creating the direct conversation in the same transaction
// as the message when it does not exist yet. This is what makes
// opening a private chat free: nothing is persisted until this call
// succeeds, and a failed validation leaves no empty chat behind. The
// response is the usual message view; its conversation_id is the real
// conversation id the client should adopt. Retrying with the same
// client_id returns the original message (200) without duplicating
// the conversation or the message.
func (a *App) sendDirectMessage(w http.ResponseWriter, r *http.Request, u User) {
	a.sendRate(u)
	var b struct {
		sendBody
		Identity string `json:"identity"`
	}
	decode(r, &b)
	v := a.directPeer(u, b.Identity)
	key := directKey(u.ID, v.ID)
	var existing Conversation
	if a.DB.Where("direct_key = ?", key).First(&existing).Error == nil {
		c, mem := a.member(u, existing.ID)
		a.deliverMessage(w, u, c, mem, b.sendBody, v.ID, false)
		return
	}
	c := Conversation{Kind: "direct", Visibility: "private", OwnerID: u.ID, DirectKey: &key}
	mem := Member{UserID: u.ID, Permissions: "{}"}
	a.deliverMessage(w, u, c, mem, b.sendBody, v.ID, true)
}

// deliverMessage validates and stores one message. With
// createDirect=true, c is an unpersisted direct conversation that is
// created (with both members) inside the message transaction, so any
// validation failure leaves no conversation behind.
func (a *App) deliverMessage(w http.ResponseWriter, u User, c Conversation, mem Member, b sendBody, peerID uint64, createDirect bool) {
	a.require(u, "chat.send")
	if c.Kind == "channel" {
		a.chatPermission(u, c, mem, "post")
	}
	if c.Kind == "direct" {
		if peerID == 0 {
			var peer Member
			check(a.DB.Where("conversation_id = ? AND user_id <> ?", c.ID, u.ID).First(&peer).Error)
			peerID = peer.UserID
		}
		if a.blocked(u.ID, peerID) {
			fail(403, "direct messaging unavailable")
		}
	}
	if len(b.ClientID) < 8 || len(b.ClientID) > 64 {
		fail(400, "client_id must be a stable random identifier (8..64 chars)")
	}
	var duplicate Message
	if a.DB.Where("sender_id = ? AND client_id = ?", u.ID, b.ClientID).First(&duplicate).Error == nil {
		if a.duplicateBelongs(duplicate, c, createDirect) {
			respond(w, 200, a.messageView(duplicate, u))
			return
		}
		fail(409, "client_id reused in another conversation")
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
		if createDirect {
			if e := tx.Create(&c).Error; e != nil {
				return e
			}
			for _, uid := range []uint64{u.ID, peerID} {
				if e := tx.Create(&Member{ConversationID: c.ID, UserID: uid, Permissions: "{}"}).Error; e != nil {
					return e
				}
			}
			m.ConversationID = c.ID
		} else {
			// Lock the conversation row so a concurrent dead-direct
			// cleanup cannot purge it under this send.
			var locked Conversation
			if e := tx.Clauses(clause.Locking{Strength: "UPDATE"}).First(&locked, c.ID).Error; e != nil {
				return e
			}
			var current Member
			if e := tx.Where("conversation_id = ? AND user_id = ? AND NOT EXISTS (?)", c.ID, u.ID,
				tx.Model(&ConversationBan{}).Select("1").Where("conversation_bans.conversation_id = ? AND conversation_bans.user_id = ?", c.ID, u.ID)).First(&current).Error; e != nil {
				// Removed/banned between the member check and this
				// transaction: the message must not land.
				return APIError{404, "conversation not found"}
			}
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
		return tx.Model(&Conversation{}).Where("id = ?", c.ID).
			Updates(map[string]any{"last_message_id": m.ID, "updated_at": time.Now()}).Error
	})
	if err != nil {
		if e, ok := err.(APIError); ok {
			panic(e)
		}
		var retry Message
		if a.DB.Where("sender_id = ? AND client_id = ?", u.ID, b.ClientID).First(&retry).Error == nil &&
			a.duplicateBelongs(retry, c, createDirect) {
			respond(w, 200, a.messageView(retry, u))
			return
		}
		// Lost a race creating the direct chat (the peer, or another
		// device, sent first): deliver into the winner instead.
		if createDirect && errors.Is(err, gorm.ErrDuplicatedKey) {
			var existing Conversation
			if a.DB.Where("direct_key = ?", *c.DirectKey).First(&existing).Error == nil {
				c2, mem2 := a.member(u, existing.ID)
				a.deliverMessage(w, u, c2, mem2, b, peerID, false)
				return
			}
		}
		check(err)
	}
	_ = a.DB.Model(&Member{}).Where("conversation_id = ?", c.ID).Update("hidden_chat", false).Error
	a.broadcast(c.ID, "message.created", map[string]any{"conversation_id": c.ID, "message_id": m.ID, "sender_id": m.SenderID})
	respond(w, 201, a.messageView(m, u))
}

// duplicateBelongs reports whether an existing message with the same
// client_id is the idempotent original of this send: same conversation,
// or (for a deferred direct send) the direct chat with this peer that
// a concurrent first message just created.
func (a *App) duplicateBelongs(duplicate Message, c Conversation, createDirect bool) bool {
	if c.ID != 0 {
		return duplicate.ConversationID == c.ID
	}
	if !createDirect || c.DirectKey == nil {
		return false
	}
	var conv Conversation
	return a.DB.First(&conv, duplicate.ConversationID).Error == nil &&
		conv.DirectKey != nil && *conv.DirectKey == *c.DirectKey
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
	views := a.messageViews(ms, u)
	out := make([]any, len(views))
	for i, v := range views {
		out[i] = v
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
	// Toggle: sending the emoji I already reacted with removes my
	// reaction (tapping my own chip again); a different emoji replaces
	// it, and "" always removes. Removal is allowed even if the emoji
	// is no longer in the conversation's allowed list.
	var mine Reaction
	hasMine := a.DB.Where("message_id = ? AND user_id = ?", m.ID, u.ID).First(&mine).Error == nil
	removed := false
	if b.Emoji != "" && !(hasMine && mine.Emoji == b.Emoji) {
		var conv Conversation
		if a.DB.First(&conv, m.ConversationID).Error == nil && conv.AllowedReactions != "" {
			var allowed []string
			_ = json.Unmarshal([]byte(conv.AllowedReactions), &allowed)
			if len(allowed) > 0 && !contains(allowed, b.Emoji) {
				fail(403, "reaction not allowed in this conversation")
			}
		}
	}
	noticeID := uint64(0)
	noticeRemoved := false
	check(a.DB.Transaction(func(tx *gorm.DB) error {
		if b.Emoji == "" || (hasMine && mine.Emoji == b.Emoji) {
			if e := tx.Delete(&Reaction{}, "message_id = ? AND user_id = ?", m.ID, u.ID).Error; e != nil {
				return e
			}
			removed = hasMine
			b.Emoji = ""
			if m.SenderID != u.ID {
				res := tx.Delete(&ReactionNotification{}, "message_id = ? AND reactor_id = ?", m.ID, u.ID)
				if res.Error != nil {
					return res.Error
				}
				noticeRemoved = res.RowsAffected > 0
			}
			return nil
		}
		if e := tx.Clauses(clause.OnConflict{Columns: []clause.Column{{Name: "message_id"}, {Name: "user_id"}}, DoUpdates: clause.AssignmentColumns([]string{"emoji"})}).Create(&Reaction{MessageID: m.ID, UserID: u.ID, Emoji: b.Emoji}).Error; e != nil {
			return e
		}
		if m.SenderID != u.ID {
			// A muted conversation produces no reaction notification.
			var author Member
			if e := tx.Where("conversation_id = ? AND user_id = ?", m.ConversationID, m.SenderID).First(&author).Error; e == nil && author.Muted {
				return nil
			}
			// Telegram-style reaction notification for the message
			// author: one unseen row per (message, reactor); changing
			// the emoji refreshes it back to unseen.
			notice := ReactionNotification{
				UserID: m.SenderID, ConversationID: m.ConversationID,
				MessageID: m.ID, ReactorID: u.ID, Emoji: b.Emoji, Seen: false,
			}
			if e := tx.Clauses(clause.OnConflict{
				Columns:   []clause.Column{{Name: "message_id"}, {Name: "reactor_id"}, {Name: "user_id"}},
				DoUpdates: clause.AssignmentColumns([]string{"emoji", "seen", "conversation_id", "updated_at"}),
			}).Create(&notice).Error; e != nil {
				return e
			}
			var stored ReactionNotification
			if e := tx.Where("message_id = ? AND reactor_id = ?", m.ID, u.ID).First(&stored).Error; e != nil {
				return e
			}
			noticeID = stored.ID
		}
		return nil
	}))
	a.broadcast(m.ConversationID, "message.updated", map[string]any{"conversation_id": m.ConversationID, "message_id": m.ID})
	if noticeID > 0 {
		a.Hub.Emit(m.SenderID, map[string]any{
			"type": "reaction.notification", "reaction_notification_id": noticeID,
			"conversation_id": m.ConversationID, "message_id": m.ID,
			"reactor_id": u.ID, "emoji": b.Emoji,
		})
	}
	if noticeRemoved {
		a.Hub.Emit(m.SenderID, map[string]any{
			"type":            "reaction.notification.removed",
			"conversation_id": m.ConversationID, "message_id": m.ID, "reactor_id": u.ID,
		})
	}
	respond(w, 200, map[string]any{"ok": true, "emoji": b.Emoji, "removed": removed})
}

// reactionNotificationView adds the reactor's public profile and a
// ready-to-show Persian line; conversation_id + message_id are the
// jump target.
func reactionNotificationView(n ReactionNotification, reactor *User) map[string]any {
	view := map[string]any{
		"id": n.ID, "user_id": n.UserID, "conversation_id": n.ConversationID,
		"message_id": n.MessageID, "reactor_id": n.ReactorID, "emoji": n.Emoji,
		"seen": n.Seen, "created_at": n.CreatedAt, "updated_at": n.UpdatedAt,
	}
	if reactor != nil {
		view["reactor"] = publicUser(*reactor)
		view["text"] = reactor.Name + " با " + n.Emoji + " به پیام شما واکنش نشان داد"
	}
	return view
}

func (a *App) reactionNotifications(w http.ResponseWriter, r *http.Request, u User) {
	ns := []ReactionNotification{}
	q := a.DB.Where("user_id = ? AND conversation_id NOT IN (?)", u.ID, bannedConversationIDs(a.DB, u.ID)).Order("id DESC").Limit(limit(r))
	if r.URL.Query().Get("unseen") == "true" {
		q = q.Where("seen = ?", false)
	}
	if v := cursor(r, "before"); v > 0 {
		q = q.Where("id < ?", v)
	}
	check(q.Find(&ns).Error)
	reactors := map[uint64]User{}
	if len(ns) > 0 {
		ids := []uint64{}
		seen := map[uint64]bool{}
		for _, n := range ns {
			if !seen[n.ReactorID] {
				seen[n.ReactorID] = true
				ids = append(ids, n.ReactorID)
			}
		}
		var users []User
		check(a.DB.Where("id IN ?", ids).Find(&users).Error)
		for _, p := range users {
			reactors[p.ID] = p
		}
	}
	out := make([]any, 0, len(ns))
	for _, n := range ns {
		var reactor *User
		if p, ok := reactors[n.ReactorID]; ok {
			reactor = &p
		}
		out = append(out, reactionNotificationView(n, reactor))
	}
	respond(w, 200, out)
}

// markReactionNotificationsSeen marks my reaction notifications seen
// by id list, conversation, message, or all at once. The single-item
// route PUT /reaction-notifications/{id}/seen needs no body.
func (a *App) markReactionNotificationsSeen(w http.ResponseWriter, r *http.Request, u User) {
	q := a.DB.Model(&ReactionNotification{}).Where("user_id = ? AND seen = ?", u.ID, false)
	if r.PathValue("id") != "" {
		q = q.Where("id = ?", id(r))
	} else {
		var b struct {
			IDs            []uint64 `json:"ids"`
			ConversationID uint64   `json:"conversation_id"`
			MessageID      uint64   `json:"message_id"`
			All            bool     `json:"all"`
		}
		decode(r, &b)
		switch {
		case len(b.IDs) > 0:
			if len(b.IDs) > 500 {
				fail(400, "too many ids")
			}
			q = q.Where("id IN ?", b.IDs)
		case b.ConversationID > 0:
			q = q.Where("conversation_id = ?", b.ConversationID)
		case b.MessageID > 0:
			q = q.Where("message_id = ?", b.MessageID)
		case b.All:
		default:
			fail(400, "ids, conversation_id, message_id or all is required")
		}
	}
	res := q.Update("seen", true)
	check(res.Error)
	if res.RowsAffected > 0 {
		a.Hub.Emit(u.ID, map[string]any{"type": "reaction.notifications.seen", "count": res.RowsAffected})
	}
	respond(w, 200, map[string]any{"ok": true, "seen": res.RowsAffected})
}

// reactionViewers lists who reacted to a message with which emoji,
// for the reaction-viewers modal. Cursor pagination by reactor user
// id: after=<last user_id of the previous page>&limit=, optionally
// filtered with emoji=<emoji>. Members only.
func (a *App) reactionViewers(w http.ResponseWriter, r *http.Request, u User) {
	m := a.messageFor(u, id(r))
	q := a.DB.Where("message_id = ?", m.ID).Order("user_id ASC").Limit(limit(r))
	if emoji := r.URL.Query().Get("emoji"); emoji != "" {
		if utf8.RuneCountInString(emoji) > 8 {
			fail(400, "reaction too long")
		}
		q = q.Where("emoji = ?", emoji)
	}
	if v := cursor(r, "after"); v > 0 {
		q = q.Where("user_id > ?", v)
	}
	var reactions []Reaction
	check(q.Find(&reactions).Error)
	users := map[uint64]User{}
	if len(reactions) > 0 {
		ids := make([]uint64, 0, len(reactions))
		for _, reaction := range reactions {
			ids = append(ids, reaction.UserID)
		}
		var rows []User
		check(a.DB.Where("id IN ?", ids).Find(&rows).Error)
		for _, p := range rows {
			users[p.ID] = p
		}
	}
	out := make([]any, 0, len(reactions))
	for _, reaction := range reactions {
		entry := map[string]any{
			"message_id": m.ID, "conversation_id": m.ConversationID,
			"user_id": reaction.UserID, "emoji": reaction.Emoji,
		}
		if p, ok := users[reaction.UserID]; ok {
			entry["user"] = publicUser(p)
		}
		out = append(out, entry)
	}
	respond(w, 200, out)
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
	res := a.DB.Model(&Member{}).Where("conversation_id = ? AND user_id = ? AND read_id < ?", c.ID, u.ID, m.ID).Update("read_id", m.ID)
	check(res.Error)
	if res.RowsAffected > 0 {
		// Seen count for the read-up-to message, so clients can update
		// seen counters in realtime without refetching.
		var seenCount int64
		check(a.DB.Model(&Member{}).
			Where("conversation_id = ? AND user_id <> ? AND read_id >= ?", c.ID, m.SenderID, m.ID).
			Count(&seenCount).Error)
		a.broadcast(c.ID, "message.read", map[string]any{"conversation_id": c.ID, "user_id": u.ID, "message_id": m.ID, "reader": publicUser(u), "seen_count": seenCount})
	}
	respond(w, 200, map[string]bool{"ok": true})
}
func purgeMessage(tx *gorm.DB, mid uint64) error {
	for _, m := range []any{&Attachment{}, &Hidden{}, &Pin{}, &Reaction{}, &ReactionNotification{}, &Poll{}, &Vote{}, &Notification{}, &MessageView{}} {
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
