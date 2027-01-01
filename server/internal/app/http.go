package app

import (
	"encoding/json"
	"errors"
	"net/http"
	"strings"
	"time"
	"unicode/utf8"

	"gorm.io/gorm"
	"gorm.io/gorm/clause"
)

func (a *App) Handler() http.Handler {
	m := http.NewServeMux()
	route := func(method, path string, h func(http.ResponseWriter, *http.Request, User)) {
		m.HandleFunc(method+" /v1"+path, a.wrap(true, h))
	}
	m.HandleFunc("GET /healthz", func(w http.ResponseWriter, r *http.Request) {
		db, e := a.DB.DB()
		if e != nil || db.PingContext(r.Context()) != nil {
			respond(w, 503, map[string]bool{"ok": false})
			return
		}
		respond(w, 200, map[string]bool{"ok": true})
	})
	m.HandleFunc("POST /v1/auth/register", a.wrap(false, a.register))
	m.HandleFunc("POST /v1/auth/login", a.wrap(false, a.login))
	m.HandleFunc("GET /v1/availability", a.wrap(false, a.availability))
	route("POST", "/auth/logout", func(w http.ResponseWriter, r *http.Request, u User) {
		check(a.DB.Delete(&Session{}, "id = ?", tokenHash(strings.TrimPrefix(r.Header.Get("Authorization"), "Bearer "))).Error)
		a.Hub.Disconnect(u.ID)
		respond(w, 200, map[string]bool{"ok": true})
	})
	route("GET", "/me", func(w http.ResponseWriter, r *http.Request, u User) {
		respond(w, 200, map[string]any{"user": u, "role": a.userRole(u), "limits": a.limitsFor(u)})
	})
	route("PATCH", "/me", a.editMe)
	route("GET", "/users/lookup", func(w http.ResponseWriter, r *http.Request, u User) {
		v := a.lookup(r.URL.Query().Get("identity"))
		respond(w, 200, publicUser(v))
	})
	route("GET", "/conversations", a.conversations)
	route("POST", "/conversations", a.createConversation)
	route("POST", "/conversations/join", a.join)
	route("GET", "/conversations/{id}", func(w http.ResponseWriter, r *http.Request, u User) {
		c, m := a.member(u, id(r))
		respond(w, 200, map[string]any{"conversation": a.conversationView(c, u), "member": m})
	})
	route("PATCH", "/conversations/{id}", a.editConversation)
	route("DELETE", "/conversations/{id}", a.deleteConversation)
	route("POST", "/conversations/{id}/clear", a.clearHistory)
	route("GET", "/messages/{id}/seen", a.seenBy)
	route("POST", "/conversations/{id}/transfer", a.transfer)
	route("GET", "/conversations/{id}/members", a.members)
	route("PATCH", "/conversations/{id}/members/{user}", a.editMember)
	route("DELETE", "/conversations/{id}/members/{user}", a.removeMember)
	route("GET", "/conversations/{id}/bans", a.conversationBans)
	route("DELETE", "/conversations/{id}/bans/{user}", a.unbanMember)
	route("POST", "/conversations/{id}/invite", a.invite)
	route("GET", "/invitations", a.invitations)
	route("POST", "/invitations/{id}", a.answerInvitation)
	route("GET", "/search", a.search)
	route("GET", "/users/search", a.searchUsers)
	route("GET", "/explore", a.explore)
	route("GET", "/conversations/{id}/messages", a.messages)
	route("POST", "/conversations/{id}/messages", a.sendMessage)
	// First message to a peer whose direct chat may not exist yet:
	// creates the conversation and the message in one transaction.
	route("POST", "/conversations/direct/messages", a.sendDirectMessage)
	route("PATCH", "/messages/{id}", a.editMessage)
	route("DELETE", "/messages/{id}", a.deleteMessage)
	route("PUT", "/messages/{id}/pin", a.pinMessage)
	route("PUT", "/messages/{id}/reaction", a.react)
	route("GET", "/messages/{id}/reactions", a.reactionViewers)
	route("GET", "/reaction-notifications", a.reactionNotifications)
	route("POST", "/reaction-notifications/seen", a.markReactionNotificationsSeen)
	route("PUT", "/reaction-notifications/{id}/seen", a.markReactionNotificationsSeen)
	route("POST", "/messages/{id}/vote", a.vote)
	route("POST", "/messages/{id}/poll/close", a.closePoll)
	route("POST", "/conversations/{id}/read", a.markRead)
	route("GET", "/conversations/{id}/pins", a.pins)
	route("PUT", "/conversations/{id}/pin", a.pinConversation)
	route("POST", "/media", a.upload)
	route("DELETE", "/media/by-upload/{upload}", a.cancelUpload)
	route("DELETE", "/media/{id}", a.deleteMedia)
	route("GET", "/media/{id}", a.download)
	route("PUT", "/me/avatar", a.setAvatar)
	route("DELETE", "/me/avatar", a.setAvatar)
	route("GET", "/contacts", a.contacts)
	route("POST", "/contacts", a.addContact)
	route("DELETE", "/contacts/{id}", func(w http.ResponseWriter, r *http.Request, u User) {
		check(a.DB.Delete(&Contact{}, "owner_id = ? AND user_id = ?", u.ID, id(r)).Error)
		respond(w, 200, map[string]bool{"ok": true})
	})
	route("GET", "/blocks", func(w http.ResponseWriter, r *http.Request, u User) {
		var bs []Block
		check(a.DB.Where("owner_id = ?", u.ID).Limit(100).Find(&bs).Error)
		respond(w, 200, bs)
	})
	route("PUT", "/blocks/{id}", a.blockUser)
	route("DELETE", "/blocks/{id}", func(w http.ResponseWriter, r *http.Request, u User) {
		check(a.DB.Delete(&Block{}, "owner_id = ? AND user_id = ?", u.ID, id(r)).Error)
		respond(w, 200, map[string]bool{"ok": true})
	})
	route("GET", "/stories", a.stories)
	route("POST", "/stories", a.createStory)
	route("DELETE", "/stories/{id}", a.deleteStory)
	route("POST", "/stories/{id}/view", a.viewStory)
	route("GET", "/stories/{id}/viewers", a.storyViewers)
	route("POST", "/reports", a.report)
	route("GET", "/notifications", a.notifications)
	route("PUT", "/devices/{device}", a.registerDevice)
	route("DELETE", "/devices/{device}", func(w http.ResponseWriter, r *http.Request, u User) {
		check(a.DB.Delete(&Device{}, "id = ? AND user_id = ?", r.PathValue("device"), u.ID).Error)
		respond(w, 200, map[string]bool{"ok": true})
	})
	m.HandleFunc("GET /v1/socket", a.browserSocket())
	route("GET", "/admin/users", a.adminUsers)
	route("PATCH", "/admin/users/{id}", a.adminUser)
	route("DELETE", "/admin/users/{id}", a.adminDeleteUser)
	route("GET", "/admin/roles", a.roles)
	route("POST", "/admin/roles", a.editRole)
	route("PUT", "/admin/roles/{id}", a.editRole)
	route("DELETE", "/admin/roles/{id}", a.deleteRole)
	route("GET", "/admin/settings", func(w http.ResponseWriter, r *http.Request, u User) {
		a.require(u, "admin.settings")
		respond(w, 200, a.limit())
	})
	route("PUT", "/admin/settings", a.settings)
	route("POST", "/admin/retention", a.retention)
	route("GET", "/admin/reports", a.reports)
	route("PATCH", "/admin/reports/{id}", a.closeReport)
	route("PATCH", "/admin/reports", a.bulkReports)
	route("DELETE", "/admin/reports/{id}", a.deleteReport)
	route("DELETE", "/admin/reports", a.clearReports)
	route("PATCH", "/admin/conversations/{id}", a.adminConversation)
	route("GET", "/admin/conversations", a.adminConversationSearch)
	route("GET", "/admin/cleanup-exempt", a.cleanupExemptConversations)
	route("GET", "/admin/forced-channel", a.forcedChannel)
	route("PUT", "/admin/forced-channel", a.setForcedChannel)
	route("GET", "/admin/forced-memberships", a.forcedMemberships)
	route("POST", "/admin/forced-memberships", a.applyForcedMembership)
	route("PUT", "/admin/forced-memberships", a.replaceForcedMemberships)
	route("DELETE", "/admin/forced-memberships/{id}", a.cancelForcedMembership)
	route("GET", "/admin/storage", a.getStorageSetting)
	route("PUT", "/admin/storage", a.putStorageSetting)
	route("GET", "/admin/audit", func(w http.ResponseWriter, r *http.Request, u User) {
		a.require(u, "admin.settings")
		var xs []Audit
		q := a.DB.Order("id DESC").Limit(limit(r))
		if v := cursor(r, "before"); v > 0 {
			q = q.Where("id < ?", v)
		}
		check(q.Find(&xs).Error)
		respond(w, 200, xs)
	})
	return cors(m)
}

// cors allows every web origin ("*") so browser clients on any domain can
// call the API with a Bearer token. Preflight requests are answered here.
func cors(next http.Handler) http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		h := w.Header()
		h.Set("Access-Control-Allow-Origin", "*")
		h.Set("Access-Control-Allow-Methods", "GET, POST, PUT, PATCH, DELETE, OPTIONS")
		h.Set("Access-Control-Allow-Headers", "Authorization, Content-Type, Range, X-Requested-With")
		h.Set("Access-Control-Expose-Headers", "Content-Length, Content-Range, Content-Disposition")
		h.Set("Access-Control-Max-Age", "86400")
		if r.Method == http.MethodOptions {
			w.WriteHeader(http.StatusNoContent)
			return
		}
		next.ServeHTTP(w, r)
	})
}
func (a *App) authSlot(r *http.Request) func() {
	if !a.rate("auth:"+a.ip(r), 15, time.Minute) {
		fail(429, "too many login attempts")
	}
	select {
	case a.authSlots <- struct{}{}:
		return func() { <-a.authSlots }
	default:
		fail(429, "server busy, retry shortly")
	}
	return nil
}
func (a *App) register(w http.ResponseWriter, r *http.Request, _ User) {
	done := a.authSlot(r)
	defer done()
	var b struct{ Email, Username, Name, Password string }
	decode(r, &b)
	b.Email = normalizeIdentity(b.Email)
	b.Username = normalizeIdentity(b.Username)
	b.Name = strings.TrimSpace(b.Name)
	// Never let a password (e.g. autofilled into the display-name field)
	// become the public display name; fall back to the username.
	if b.Name == "" || b.Name == b.Password {
		b.Name = b.Username
	}
	if !validEmail(b.Email) || !usernameRE.MatchString(b.Username) || !validName(b.Name, 100) || !validPassword(b.Password) {
		fail(400, "invalid registration; password requires at least 10 characters")
	}
	u := User{Email: b.Email, Username: b.Username, Name: b.Name, Password: hashPassword(b.Password), RoleID: 2, AllowInvites: true}
	if e := a.DB.Transaction(func(tx *gorm.DB) error {
		if identityTaken(tx, b.Username, "user", 0) {
			return APIError{409, "username or slug already in use"}
		}
		if e := tx.Create(&u).Error; e != nil {
			return e
		}
		if e := claimIdentity(tx, b.Username, "user", u.ID); e != nil {
			return e
		}
		// Forced membership: new users auto-join every forced
		// group/channel (and cannot leave while it stays forced).
		var forcedIDs []uint64
		if e := tx.Model(&ForcedMembership{}).
			Joins("JOIN conversations ON conversations.id = forced_memberships.conversation_id AND conversations.kind IN ?", []string{"group", "channel"}).
			Pluck("forced_memberships.conversation_id", &forcedIDs).Error; e != nil {
			return e
		}
		for _, cid := range forcedIDs {
			if e := tx.Clauses(clause.OnConflict{DoNothing: true}).Create(&Member{ConversationID: cid, UserID: u.ID, Permissions: "{}"}).Error; e != nil {
				return e
			}
		}
		return nil
	}); e != nil {
		fail(409, "email or username unavailable")
	}
	a.newSession(w, u)
}
func (a *App) login(w http.ResponseWriter, r *http.Request, _ User) {
	done := a.authSlot(r)
	defer done()
	var b struct {
		Email      string
		Username   string
		Identifier string
		Password   string
	}
	decode(r, &b)
	identifier := normalizeIdentity(b.Identifier)
	if identifier == "" {
		identifier = normalizeIdentity(b.Email)
	}
	if identifier == "" {
		identifier = normalizeIdentity(b.Username)
	}
	identifier = strings.TrimPrefix(identifier, "@")
	var u User
	e := a.DB.Where("email = ? OR username = ?", identifier, identifier).First(&u).Error
	if e != nil || u.Banned || !passwordOK(u.Password, b.Password) {
		fail(401, "invalid credentials")
	}
	a.newSession(w, u)
}
func (a *App) newSession(w http.ResponseWriter, u User) {
	token := randomToken(32)
	check(a.DB.Create(&Session{ID: tokenHash(token), UserID: u.ID, ExpiresAt: time.Now().Add(30 * 24 * time.Hour)}).Error)
	respond(w, 200, map[string]any{"token": token, "user": u, "role": a.userRole(u)})
}
func (a *App) editMe(w http.ResponseWriter, r *http.Request, u User) {
	var b struct {
		Name         *string
		Username     *string
		AllowInvites *bool `json:"allow_invites"`
		Bio          *string
		OldPassword  string `json:"old_password"`
		Password     string
	}
	decode(r, &b)
	values := map[string]any{}
	if b.Name != nil {
		if b.Password != "" && strings.TrimSpace(*b.Name) == b.Password {
			fail(400, "invalid name")
		}
		if !validName(*b.Name, 100) {
			fail(400, "invalid name")
		}
		values["name"] = *b.Name
	}
	if b.Username != nil {
		s := normalizeIdentity(*b.Username)
		if !usernameRE.MatchString(s) {
			fail(400, "invalid username")
		}
		values["username"] = s
	}
	if b.AllowInvites != nil {
		values["allow_invites"] = *b.AllowInvites
	}
	if b.Bio != nil {
		if utf8.RuneCountInString(*b.Bio) > 200 {
			fail(400, "bio too long")
		}
		values["bio"] = *b.Bio
	}
	if b.Password != "" {
		if !passwordOK(u.Password, b.OldPassword) || !validPassword(b.Password) {
			fail(400, "invalid password")
		}
		values["password"] = hashPassword(b.Password)
	}
	check(a.DB.Transaction(func(tx *gorm.DB) error {
		if name, ok := values["username"].(string); ok {
			if e := renameIdentity(tx, u.Username, name, "user", u.ID); e != nil {
				return e
			}
		}
		if e := tx.Model(&u).Updates(values).Error; e != nil {
			return e
		}
		if b.Password != "" {
			return tx.Delete(&Session{}, "user_id = ?", u.ID).Error
		}
		return nil
	}))
	if b.Password != "" {
		a.Hub.Disconnect(u.ID)
	}
	check(a.DB.First(&u, u.ID).Error)
	respond(w, 200, u)
}
func (a *App) conversationView(c Conversation, u User) Conversation {
	return a.conversationViews([]Conversation{c}, u)[0]
}

// conversationViews fills the per-requester fields for a page of chats
// with a constant number of batched queries (my member rows, member
// counts, forced flags, unread counts, last-message previews, direct
// peers) instead of several queries per chat.
func (a *App) conversationViews(cs []Conversation, u User) []Conversation {
	if len(cs) == 0 {
		return cs
	}
	ids := make([]uint64, 0, len(cs))
	var groupIDs, directIDs, lastIDs []uint64
	for _, c := range cs {
		ids = append(ids, c.ID)
		if c.Kind == "direct" {
			directIDs = append(directIDs, c.ID)
		} else {
			groupIDs = append(groupIDs, c.ID)
		}
		if c.LastMessageID > 0 {
			lastIDs = append(lastIDs, c.LastMessageID)
		}
	}
	mine := map[uint64]Member{}
	var myRows []Member
	check(a.DB.Where("conversation_id IN ? AND user_id = ?", ids, u.ID).Find(&myRows).Error)
	for _, m := range myRows {
		mine[m.ConversationID] = m
	}
	counts := map[uint64]int64{}
	forced := map[uint64]bool{}
	if len(groupIDs) > 0 {
		var rows []struct {
			ConversationID uint64
			Count          int64
		}
		check(a.DB.Model(&Member{}).Select("conversation_id, count(*) as count").
			Where("conversation_id IN ? AND NOT EXISTS (?)", groupIDs,
				a.DB.Model(&ConversationBan{}).Select("1").Where("conversation_bans.conversation_id = members.conversation_id AND conversation_bans.user_id = members.user_id")).
			Group("conversation_id").Scan(&rows).Error)
		for _, r := range rows {
			counts[r.ConversationID] = r.Count
		}
		var fids []uint64
		check(a.DB.Model(&ForcedMembership{}).Where("conversation_id IN ?", groupIDs).Pluck("conversation_id", &fids).Error)
		for _, fid := range fids {
			forced[fid] = true
		}
	}
	unread := map[uint64]int64{}
	if len(myRows) > 0 {
		var rows []struct {
			ConversationID uint64
			Count          int64
		}
		check(a.DB.Model(&Message{}).
			Joins("JOIN members ON members.conversation_id = messages.conversation_id AND members.user_id = ?", u.ID).
			Select("messages.conversation_id as conversation_id, count(*) as count").
			Where("messages.conversation_id IN ? AND messages.sender_id <> ? AND messages.deleted = ? AND messages.id > CASE WHEN members.read_id > members.cleared_up_to THEN members.read_id ELSE members.cleared_up_to END AND messages.id NOT IN (?)",
				ids, u.ID, false, a.DB.Model(&Hidden{}).Select("message_id").Where("user_id = ?", u.ID)).
			Group("messages.conversation_id").Scan(&rows).Error)
		for _, r := range rows {
			unread[r.ConversationID] = r.Count
		}
	}
	// Unseen reaction notifications to my messages, per chat, with the
	// newest one as latest_reaction (jump target: its message_id).
	reactionUnread := map[uint64]int64{}
	latestReaction := map[uint64]any{}
	{
		var rows []struct {
			ConversationID uint64
			Count          int64
			LatestID       uint64
		}
		check(a.DB.Model(&ReactionNotification{}).
			Select("conversation_id, count(*) as count, max(id) as latest_id").
			Where("user_id = ? AND seen = ? AND conversation_id IN ?", u.ID, false, ids).
			Group("conversation_id").Scan(&rows).Error)
		latestIDs := []uint64{}
		for _, r := range rows {
			reactionUnread[r.ConversationID] = r.Count
			latestIDs = append(latestIDs, r.LatestID)
		}
		if len(latestIDs) > 0 {
			var notices []ReactionNotification
			check(a.DB.Where("id IN ?", latestIDs).Find(&notices).Error)
			reactorIDs := []uint64{}
			seenReactor := map[uint64]bool{}
			for _, n := range notices {
				if !seenReactor[n.ReactorID] {
					seenReactor[n.ReactorID] = true
					reactorIDs = append(reactorIDs, n.ReactorID)
				}
			}
			reactors := map[uint64]User{}
			var users []User
			check(a.DB.Where("id IN ?", reactorIDs).Find(&users).Error)
			for _, p := range users {
				reactors[p.ID] = p
			}
			for _, n := range notices {
				var reactor *User
				if p, ok := reactors[n.ReactorID]; ok {
					reactor = &p
				}
				latestReaction[n.ConversationID] = reactionNotificationView(n, reactor)
			}
		}
	}
	// Last-message previews. Fast path: the denormalized
	// last_message_id, when it is still visible to me. Only chats whose
	// last message I cleared/hid (or that was deleted) fall back to a
	// per-chat newest-visible query.
	previews := map[uint64]Message{}
	if len(lastIDs) > 0 && len(myRows) > 0 {
		var lastMsgs []Message
		check(a.DB.Where("id IN ?", lastIDs).Find(&lastMsgs).Error)
		byID := map[uint64]Message{}
		for _, m := range lastMsgs {
			byID[m.ID] = m
		}
		var hiddenIDs []uint64
		check(a.DB.Model(&Hidden{}).Where("user_id = ? AND message_id IN ?", u.ID, lastIDs).Pluck("message_id", &hiddenIDs).Error)
		hidden := map[uint64]bool{}
		for _, hid := range hiddenIDs {
			hidden[hid] = true
		}
		for _, c := range cs {
			me, ok := mine[c.ID]
			if !ok || c.LastMessageID == 0 {
				continue
			}
			if m, ok := byID[c.LastMessageID]; ok && m.ConversationID == c.ID && !m.Deleted && m.ID > me.ClearedUpTo && !hidden[m.ID] {
				previews[c.ID] = m
				continue
			}
			var last Message
			if a.DB.Where("conversation_id = ? AND deleted = ? AND id > ? AND id NOT IN (?)", c.ID, false, me.ClearedUpTo,
				a.DB.Model(&Hidden{}).Select("message_id").Where("user_id = ?", u.ID)).
				Order("id DESC").First(&last).Error == nil {
				previews[c.ID] = last
			}
		}
	}
	previewViews := map[uint64]any{}
	if len(previews) > 0 {
		msgs := make([]Message, 0, len(previews))
		order := make([]uint64, 0, len(previews))
		for _, c := range cs {
			if m, ok := previews[c.ID]; ok {
				msgs = append(msgs, m)
				order = append(order, c.ID)
			}
		}
		views := a.messageViews(msgs, u)
		for i, cid := range order {
			previewViews[cid] = views[i]
		}
	}
	peers := map[uint64]User{}
	if len(directIDs) > 0 {
		var others []Member
		check(a.DB.Where("conversation_id IN ? AND user_id <> ?", directIDs, u.ID).Find(&others).Error)
		peerOf := map[uint64]uint64{}
		var peerIDs []uint64
		for _, m := range others {
			if _, dup := peerOf[m.ConversationID]; !dup {
				peerOf[m.ConversationID] = m.UserID
				peerIDs = append(peerIDs, m.UserID)
			}
		}
		if len(peerIDs) > 0 {
			var users []User
			check(a.DB.Where("id IN ?", peerIDs).Find(&users).Error)
			byID := map[uint64]User{}
			for _, p := range users {
				byID[p.ID] = p
			}
			for cid, pid := range peerOf {
				if p, ok := byID[pid]; ok {
					peers[cid] = p
				}
			}
		}
	}
	for i := range cs {
		c := &cs[i]
		c.CanPost = c.Kind != "channel" || c.OwnerID == u.ID
		c.MemberCount = counts[c.ID]
		c.Forced = forced[c.ID]
		c.ReactionUnreadCount = reactionUnread[c.ID]
		if v, ok := latestReaction[c.ID]; ok {
			c.LatestReaction = v
		}
		if me, ok := mine[c.ID]; ok {
			c.MyPermissions = me.Permissions
			c.Muted = me.Muted
			c.ReadID = me.ReadID
			c.SoundMuted = me.SoundMuted
			c.Pinned = me.PinnedAt != nil
			c.PinnedAt = me.PinnedAt
			if !c.CanPost {
				c.CanPost = perms(me.Permissions)["post"]
			}
			c.UnreadCount = unread[c.ID]
			if v, ok := previewViews[c.ID]; ok {
				c.LastMessage = v
			}
		}
		if p, ok := peers[c.ID]; ok {
			c.Title = p.Name
			c.AvatarID = p.AvatarID
			c.Badge = p.Badge
			c.PeerID = p.ID
			c.PeerUsername = p.Username
			c.PeerLastSeen = p.LastSeenAt
			c.PeerOnline = p.LastSeenAt != nil && time.Since(*p.LastSeenAt) < 90*time.Second
		}
	}
	return cs
}

// conversations lists my chats pinned first (most recently pinned
// first), then by latest message activity (last_message_id)
// descending; chats with no message yet sort last, and never-used
// direct chats are excluded entirely unless pinned. Groups/channels
// are always listed, even when empty. Pagination keeps the old
// contract: before=<id of the last chat of the previous page>.
func (a *App) conversations(w http.ResponseWriter, r *http.Request, u User) {
	cs := []Conversation{}
	q := a.DB.Joins("JOIN members ON members.conversation_id = conversations.id AND members.user_id = ? AND members.hidden_chat = ?", u.ID, false).
		Where("conversations.id NOT IN (?)", bannedConversationIDs(a.DB, u.ID)).
		Where("(conversations.kind <> ? OR conversations.last_message_id > 0 OR members.pinned_at IS NOT NULL)", "direct").
		Order("members.pinned_at IS NULL ASC, members.pinned_at DESC, conversations.last_message_id DESC, conversations.id DESC").
		Limit(limit(r))
	switch strings.ToLower(strings.TrimSpace(r.URL.Query().Get("filter"))) {
	case "", "all":
	case "groups", "group":
		q = q.Where("conversations.kind = ?", "group")
	case "channels", "channel":
		q = q.Where("conversations.kind = ?", "channel")
	case "direct", "directs":
		q = q.Where("conversations.kind = ?", "direct")
	case "unread":
		q = q.Where(`EXISTS (SELECT 1 FROM messages WHERE messages.conversation_id = conversations.id AND messages.sender_id <> ? AND messages.deleted = ? AND messages.id > CASE WHEN members.read_id > members.cleared_up_to THEN members.read_id ELSE members.cleared_up_to END AND messages.id NOT IN (SELECT message_id FROM hiddens WHERE user_id = ?))`, u.ID, false, u.ID)
	default:
		fail(400, "invalid filter")
	}
	if search := normalizeIdentity(r.URL.Query().Get("q")); search != "" {
		like := "%" + search + "%"
		q = q.Where("LOWER(conversations.title) LIKE ? OR LOWER(COALESCE(conversations.slug,'')) LIKE ? OR EXISTS (SELECT 1 FROM members pm JOIN users pu ON pu.id = pm.user_id WHERE pm.conversation_id = conversations.id AND pm.user_id <> ? AND (LOWER(pu.username) LIKE ? OR LOWER(pu.name) LIKE ?))", like, like, u.ID, like, like)
	}
	if v := cursor(r, "before"); v > 0 {
		var cur Conversation
		if a.DB.Joins("JOIN members ON members.conversation_id = conversations.id AND members.user_id = ?", u.ID).
			Where("conversations.id = ?", v).First(&cur).Error == nil {
			q = q.Where("members.pinned_at IS NULL AND (conversations.last_message_id < ? OR (conversations.last_message_id = ? AND conversations.id < ?))",
				cur.LastMessageID, cur.LastMessageID, v)
		} else {
			q = q.Where("members.pinned_at IS NULL AND conversations.id < ?", v)
		}
	}
	check(q.Find(&cs).Error)
	respond(w, 200, a.conversationViews(cs, u))
}

func directKey(x, y uint64) string {
	if x > y {
		x, y = y, x
	}
	return jsonString([]uint64{x, y})
}

// directPeer resolves and validates the other side of a direct chat.
func (a *App) directPeer(u User, identity string) User {
	v := a.lookup(identity)
	if v.ID == u.ID || a.blocked(u.ID, v.ID) {
		fail(403, "direct chat unavailable")
	}
	return v
}

// deferredDirectView is the ephemeral, unpersisted direct chat returned
// when a client opens a private conversation that does not exist yet.
// Nothing is written to the database; the real conversation is created
// by the first message (POST /conversations/direct/messages).
func deferredDirectView(u, v User) Conversation {
	return Conversation{
		Kind: "direct", Visibility: "private", Title: v.Name, OwnerID: u.ID,
		AvatarID: v.AvatarID, Badge: v.Badge, CanPost: true, MyPermissions: "{}",
		Deferred: true, PeerID: v.ID, PeerUsername: v.Username,
		PeerLastSeen: v.LastSeenAt,
		PeerOnline:   v.LastSeenAt != nil && time.Since(*v.LastSeenAt) < 90*time.Second,
	}
}

func (a *App) createConversation(w http.ResponseWriter, r *http.Request, u User) {
	var b struct {
		Kind, Visibility, Title, Slug, Identity, Bio string
		// Deferred (direct only): open without persisting; see
		// deferredDirectView. Without it, direct creation keeps the
		// legacy behaviour old clients rely on.
		Deferred bool
	}
	decode(r, &b)
	if utf8.RuneCountInString(b.Bio) > 500 {
		fail(400, "bio too long")
	}
	c := Conversation{Kind: b.Kind, Visibility: b.Visibility, Title: b.Title, Bio: b.Bio, OwnerID: u.ID}
	members := []uint64{u.ID}
	if b.Kind == "direct" {
		v := a.directPeer(u, b.Identity)
		members = append(members, v.ID)
		key := directKey(u.ID, v.ID)
		c.DirectKey = &key
		c.Visibility = "private"
		c.Title = ""
		var existing Conversation
		if a.DB.Where("direct_key = ?", key).First(&existing).Error == nil {
			respond(w, 200, a.conversationView(existing, u))
			return
		}
		if b.Deferred {
			respond(w, 200, deferredDirectView(u, v))
			return
		}
	} else {
		if b.Deferred {
			fail(400, "deferred is only for direct conversations")
		}
		if !contains([]string{"group", "channel"}, b.Kind) || !contains([]string{"public", "private"}, b.Visibility) || !validName(b.Title, 100) {
			fail(400, "invalid conversation")
		}
		a.require(u, "chat.create_"+b.Kind)
		if b.Slug != "" {
			slug := normalizeIdentity(b.Slug)
			if !usernameRE.MatchString(slug) {
				fail(400, "invalid slug")
			}
			c.Slug = &slug
		}
		if c.Visibility == "public" && c.Slug == nil {
			fail(400, "public conversations require a slug")
		}
	}
	err := a.DB.Transaction(func(tx *gorm.DB) error {
		if c.Slug != nil && identityTaken(tx, *c.Slug, "conversation", 0) {
			return APIError{409, "username or slug already in use"}
		}
		if e := tx.Create(&c).Error; e != nil {
			return e
		}
		for _, uid := range members {
			if e := tx.Create(&Member{ConversationID: c.ID, UserID: uid, Permissions: "{}"}).Error; e != nil {
				return e
			}
		}
		if c.Slug != nil {
			return claimIdentity(tx, *c.Slug, "conversation", c.ID)
		}
		return nil
	})
	if err != nil {
		// Lost a race creating the same direct chat: return the winner.
		if b.Kind == "direct" && errors.Is(err, gorm.ErrDuplicatedKey) {
			var existing Conversation
			if a.DB.Where("direct_key = ?", *c.DirectKey).First(&existing).Error == nil {
				respond(w, 200, a.conversationView(existing, u))
				return
			}
		}
		check(err)
	}
	respond(w, 201, a.conversationView(c, u))
}
func (a *App) editConversation(w http.ResponseWriter, r *http.Request, u User) {
	c, m := a.member(u, id(r))
	if c.Kind == "direct" {
		fail(400, "direct chat metadata follows the user profile")
	}
	a.chatPermission(u, c, m, "edit_info")
	var b struct {
		Title            *string
		Bio              *string
		Visibility       *string
		Slug             *string
		AvatarID         *uint64   `json:"avatar_id"`
		AllowedReactions *[]string `json:"allowed_reactions"`
	}
	decode(r, &b)
	if b.Title != nil {
		if !validName(*b.Title, 100) {
			fail(400, "invalid title")
		}
		c.Title = *b.Title
	}
	if b.Bio != nil {
		if utf8.RuneCountInString(*b.Bio) > 500 {
			fail(400, "bio too long")
		}
		c.Bio = *b.Bio
	}
	oldSlug := ""
	if c.Slug != nil {
		oldSlug = *c.Slug
	}
	if b.Slug != nil {
		s := normalizeIdentity(*b.Slug)
		if s != "" && !usernameRE.MatchString(s) {
			fail(400, "invalid slug")
		}
		c.Slug = nil
		if s != "" {
			c.Slug = &s
		}
	}
	if b.Visibility != nil {
		if !contains([]string{"public", "private"}, *b.Visibility) {
			fail(400, "invalid visibility")
		}
		c.Visibility = *b.Visibility
	}
	if c.Visibility == "public" && c.Slug == nil {
		fail(400, "public slug required")
	}
	if c.Visibility == "private" {
		c.Explore = false
	}
	if b.AvatarID != nil {
		c.AvatarID = a.avatarID(u, *b.AvatarID)
	}
	if b.AllowedReactions != nil {
		if len(*b.AllowedReactions) > 32 {
			fail(400, "too many allowed reactions")
		}
		for _, e := range *b.AllowedReactions {
			if e == "" || len([]rune(e)) > 8 {
				fail(400, "invalid reaction")
			}
		}
		c.AllowedReactions = jsonString(*b.AllowedReactions)
	}
	check(a.DB.Transaction(func(tx *gorm.DB) error {
		if b.Slug != nil {
			newSlug := ""
			if c.Slug != nil {
				newSlug = *c.Slug
			}
			if e := renameIdentity(tx, oldSlug, newSlug, "conversation", c.ID); e != nil {
				return e
			}
		}
		if b.AvatarID != nil && *b.AvatarID != 0 {
			var f Media
			if e := tx.Clauses(clause.Locking{Strength: "UPDATE"}).Where("id = ? AND owner_id = ? AND purpose = ? AND removed = ?", *b.AvatarID, u.ID, "avatar", false).First(&f).Error; e != nil {
				return APIError{400, "avatar unavailable"}
			}
		}
		return tx.Save(&c).Error
	}))
	a.broadcast(c.ID, "conversation.updated", map[string]any{"conversation_id": c.ID})
	respond(w, 200, c)
}

// clearHistory is one-sided: history up to now disappears only for me.
// In a direct chat, if the other side has already deleted/cleared too
// and no message remains visible to either side, the conversation is
// hard-deleted instead of lingering as an empty shell.
func (a *App) clearHistory(w http.ResponseWriter, r *http.Request, u User) {
	c, _ := a.member(u, id(r))
	var purged bool
	var media []Media
	var memberIDs []uint64
	check(a.DB.Transaction(func(tx *gorm.DB) error {
		var locked Conversation
		if e := tx.Clauses(clause.Locking{Strength: "UPDATE"}).First(&locked, c.ID).Error; e != nil {
			return e
		}
		var maxID uint64
		_ = tx.Model(&Message{}).Where("conversation_id = ?", c.ID).Select("COALESCE(MAX(id),0)").Scan(&maxID).Error
		if e := tx.Model(&Member{}).Where("conversation_id = ? AND user_id = ?", c.ID, u.ID).
			Updates(map[string]any{"cleared_up_to": maxID, "read_id": maxID}).Error; e != nil {
			return e
		}
		var e error
		purged, media, memberIDs, e = maybePurgeDeadDirect(tx, locked, false)
		return e
	}))
	if purged {
		a.deleteOrphanedMedia(media)
		a.notifyConversationDeleted(c, memberIDs, u.ID)
	}
	respond(w, 200, map[string]any{"ok": true, "deleted": purged})
}
func (a *App) deleteConversation(w http.ResponseWriter, r *http.Request, u User) {
	c, m := a.member(u, id(r))
	if r.URL.Query().Get("scope") == "self" {
		// One-sided private-chat delete: gone from my list with history
		// cleared for me only; the peer keeps everything. A new message
		// brings the chat back (without the cleared history). If the
		// peer already deleted/cleared and nothing remains visible to
		// either side, the conversation is hard-deleted for both.
		if c.Kind != "direct" {
			fail(403, "one-sided delete is for private chats; leave the group or channel instead")
		}
		var purged bool
		var media []Media
		var memberIDs []uint64
		check(a.DB.Transaction(func(tx *gorm.DB) error {
			var locked Conversation
			if e := tx.Clauses(clause.Locking{Strength: "UPDATE"}).First(&locked, c.ID).Error; e != nil {
				return e
			}
			var maxID uint64
			_ = tx.Model(&Message{}).Where("conversation_id = ?", c.ID).Select("COALESCE(MAX(id),0)").Scan(&maxID).Error
			if e := tx.Model(&Member{}).Where("conversation_id = ? AND user_id = ?", c.ID, u.ID).
				Updates(map[string]any{"cleared_up_to": maxID, "read_id": maxID, "hidden_chat": true, "pinned_at": nil}).Error; e != nil {
				return e
			}
			var e error
			purged, media, memberIDs, e = maybePurgeDeadDirect(tx, locked, false)
			return e
		}))
		if purged {
			a.deleteOrphanedMedia(media)
			a.notifyConversationDeleted(c, memberIDs, u.ID)
		}
		respond(w, 200, map[string]any{"ok": true, "deleted": purged})
		return
	}
	// Explicit group/channel delete by the owner, a manager
	// (manage_admins) or a global admin. This overrides
	// cleanup_exempt, which only protects against the admin retention
	// cleanup; a forced conversation still needs a global admin.
	if c.Kind == "direct" ||
		(c.OwnerID != u.ID && !perms(m.Permissions)["manage_admins"] && !a.allowed(u, "admin.settings")) {
		fail(403, "only the owner or a manager can delete a group or channel")
	}
	if a.isForced(c.ID) && !a.allowed(u, "admin.settings") {
		fail(403, "این گفتگو عضویت اجباری دارد و فقط مدیر می‌تواند آن را حذف کند")
	}
	var media []Media
	var memberIDs []uint64
	check(a.DB.Transaction(func(tx *gorm.DB) error {
		var locked Conversation
		if e := tx.Clauses(clause.Locking{Strength: "UPDATE"}).First(&locked, c.ID).Error; e != nil {
			return e
		}
		var e error
		media, memberIDs, e = purgeConversation(tx, locked)
		return e
	}))
	a.deleteOrphanedMedia(media)
	a.audit(u, "conversation.delete", c.ID)
	a.notifyConversationDeleted(c, memberIDs, u.ID)
	respond(w, 200, map[string]any{"ok": true, "deleted": true, "conversation_id": c.ID})
}

// deleteOrphanedMedia removes media rows and their stored files
// (local/FTP/S3, via deleteStored) once nothing references them any
// more. Media still referenced elsewhere (a forward into another
// chat, an avatar, a live story) is kept.
func (a *App) deleteOrphanedMedia(candidates []Media) {
	seen := map[uint64]bool{}
	for _, f := range candidates {
		if seen[f.ID] {
			continue
		}
		seen[f.ID] = true
		if !mediaReferenced(a.DB, f.ID) {
			a.deleteStored(f)
			_ = a.DB.Delete(&Media{}, f.ID).Error
		}
	}
}

func (a *App) notifyConversationDeleted(c Conversation, memberIDs []uint64, by uint64) {
	slug := ""
	if c.Slug != nil {
		slug = *c.Slug
	}
	for _, uid := range memberIDs {
		a.Hub.Emit(uid, map[string]any{
			"type": "conversation.deleted", "conversation_id": c.ID,
			"kind": c.Kind, "title": c.Title, "slug": slug, "deleted_by": by,
		})
	}
}

// purgeConversation hard-deletes a conversation with its messages
// (reactions, pins, notifications, views, polls...), members,
// invitations, forced-membership row and slug reservation. It
// returns the media that may now be orphaned (message attachments and
// the conversation avatar) and the former member ids; the caller
// deletes unreferenced files and notifies members after commit.
func purgeConversation(tx *gorm.DB, c Conversation) ([]Media, []uint64, error) {
	var memberIDs []uint64
	if e := tx.Model(&Member{}).Where("conversation_id = ?", c.ID).Pluck("user_id", &memberIDs).Error; e != nil {
		return nil, nil, e
	}
	var ms []Message
	if e := tx.Where("conversation_id = ?", c.ID).Find(&ms).Error; e != nil {
		return nil, nil, e
	}
	var media []Media
	if len(ms) > 0 {
		msgIDs := make([]uint64, 0, len(ms))
		for _, m := range ms {
			msgIDs = append(msgIDs, m.ID)
		}
		var mediaIDs []uint64
		if e := tx.Model(&Attachment{}).Where("message_id IN ?", msgIDs).Pluck("media_id", &mediaIDs).Error; e != nil {
			return nil, nil, e
		}
		if len(mediaIDs) > 0 {
			if e := tx.Where("id IN ?", mediaIDs).Find(&media).Error; e != nil {
				return nil, nil, e
			}
		}
	}
	if c.AvatarID != nil && *c.AvatarID > 0 {
		var avatar Media
		if tx.First(&avatar, *c.AvatarID).Error == nil {
			media = append(media, avatar)
		}
	}
	for _, m := range ms {
		if e := purgeMessage(tx, m.ID); e != nil {
			return nil, nil, e
		}
	}
	if e := tx.Delete(&IdentityName{}, "kind = ? AND ref_id = ?", "conversation", c.ID).Error; e != nil {
		return nil, nil, e
	}
	for _, model := range []any{&Member{}, &Invitation{}, &Pin{}, &Notification{}, &ForcedMembership{}, &ConversationBan{}} {
		if e := tx.Delete(model, "conversation_id = ?", c.ID).Error; e != nil {
			return nil, nil, e
		}
	}
	if forcedChannelID(tx) == c.ID {
		if e := tx.Model(&Setting{}).Where("id = ?", 2).Update("value", `{"conversation_id":0}`).Error; e != nil {
			return nil, nil, e
		}
	}
	if e := tx.Delete(&Conversation{}, c.ID).Error; e != nil {
		return nil, nil, e
	}
	return media, memberIDs, nil
}

// maybePurgeDeadDirect hard-deletes a direct conversation when no
// message remains visible to any member and every member has deleted
// or cleared it (requireHidden=true, used by periodic cleanup, only
// counts explicit deletes, plus orphaned empty chats). A member who
// pinned the chat and has not deleted it keeps it alive. Groups and
// channels are never touched. The caller must hold the conversation
// row lock inside tx.
func maybePurgeDeadDirect(tx *gorm.DB, c Conversation, requireHidden bool) (bool, []Media, []uint64, error) {
	if c.Kind != "direct" {
		return false, nil, nil, nil
	}
	var members []Member
	if e := tx.Where("conversation_id = ?", c.ID).Find(&members).Error; e != nil {
		return false, nil, nil, e
	}
	purge := func() (bool, []Media, []uint64, error) {
		media, memberIDs, e := purgeConversation(tx, c)
		return e == nil, media, memberIDs, e
	}
	if len(members) == 0 {
		return purge()
	}
	var maxID uint64
	_ = tx.Model(&Message{}).Where("conversation_id = ?", c.ID).Select("COALESCE(MAX(id),0)").Scan(&maxID).Error
	if requireHidden && len(members) < 2 {
		// Orphaned (peer account gone): only empty chats are cleaned
		// up periodically; history the remaining user still holds is
		// never deleted behind their back.
		if maxID > 0 {
			return false, nil, nil, nil
		}
		if members[0].PinnedAt != nil && !members[0].HiddenChat {
			return false, nil, nil, nil
		}
		return purge()
	}
	for _, m := range members {
		if m.PinnedAt != nil && !m.HiddenChat {
			return false, nil, nil, nil
		}
		if requireHidden {
			if !m.HiddenChat {
				return false, nil, nil, nil
			}
		} else if !m.HiddenChat && m.ClearedUpTo < maxID {
			return false, nil, nil, nil
		}
		var visible int64
		if e := tx.Model(&Message{}).
			Where("conversation_id = ? AND deleted = ? AND id > ? AND id NOT IN (?)",
				c.ID, false, m.ClearedUpTo,
				tx.Model(&Hidden{}).Select("message_id").Where("user_id = ?", m.UserID)).
			Count(&visible).Error; e != nil {
			return false, nil, nil, e
		}
		if visible > 0 {
			return false, nil, nil, nil
		}
	}
	return purge()
}

// cleanupDeadDirectChats is the startup/periodic sweep for direct
// chats both sides deleted (with nothing visible remaining) and
// orphaned empty direct chats. It re-checks every candidate under the
// conversation row lock, so a concurrent first message wins.
func (a *App) cleanupDeadDirectChats() (int, error) {
	purged := 0
	for {
		var ids []uint64
		e := a.DB.Raw(`SELECT conversations.id FROM conversations
			WHERE conversations.kind = 'direct' AND (
				(NOT EXISTS (SELECT 1 FROM messages WHERE messages.conversation_id = conversations.id)
					AND ((SELECT COUNT(*) FROM members WHERE members.conversation_id = conversations.id) < 2
						OR NOT EXISTS (SELECT 1 FROM members WHERE members.conversation_id = conversations.id AND members.hidden_chat = false)))
				OR (EXISTS (SELECT 1 FROM members WHERE members.conversation_id = conversations.id)
					AND NOT EXISTS (SELECT 1 FROM members WHERE members.conversation_id = conversations.id AND members.hidden_chat = false)
					AND NOT EXISTS (SELECT 1 FROM messages
						JOIN members ON members.conversation_id = messages.conversation_id
						WHERE messages.conversation_id = conversations.id AND messages.deleted = false
							AND messages.id > members.cleared_up_to
							AND messages.id NOT IN (SELECT message_id FROM hiddens WHERE hiddens.user_id = members.user_id)))
			) ORDER BY conversations.id ASC LIMIT 500`).Scan(&ids).Error
		if e != nil {
			return purged, e
		}
		if len(ids) == 0 {
			return purged, nil
		}
		progress := false
		for _, cid := range ids {
			done := false
			var media []Media
			var memberIDs []uint64
			var conv Conversation
			e := a.DB.Transaction(func(tx *gorm.DB) error {
				if e := tx.Clauses(clause.Locking{Strength: "UPDATE"}).First(&conv, cid).Error; e != nil {
					return nil // already gone
				}
				var e error
				done, media, memberIDs, e = maybePurgeDeadDirect(tx, conv, true)
				return e
			})
			if e != nil {
				return purged, e
			}
			if done {
				purged++
				progress = true
				a.deleteOrphanedMedia(media)
				a.notifyConversationDeleted(conv, memberIDs, 0)
			}
		}
		if !progress {
			// Remaining candidates are kept alive (e.g. pinned);
			// do not spin on them.
			return purged, nil
		}
	}
}

func (a *App) isForced(cid uint64) bool {
	var n int64
	check(a.DB.Model(&ForcedMembership{}).Where("conversation_id = ?", cid).Count(&n).Error)
	return n > 0
}
func (a *App) members(w http.ResponseWriter, r *http.Request, u User) {
	c, _ := a.member(u, id(r))
	var ms []Member
	q := a.DB.Where("conversation_id = ? AND NOT EXISTS (?)", c.ID,
		a.DB.Model(&ConversationBan{}).Select("1").Where("conversation_bans.conversation_id = members.conversation_id AND conversation_bans.user_id = members.user_id")).
		Order("user_id ASC").Limit(limit(r))
	if v := cursor(r, "after"); v > 0 {
		q = q.Where("user_id > ?", v)
	}
	check(q.Find(&ms).Error)
	result := []any{}
	for _, m := range ms {
		var p User
		_ = a.DB.First(&p, m.UserID).Error
		result = append(result, map[string]any{"member": m, "user": publicUser(p)})
	}
	respond(w, 200, result)
}
func (a *App) editMember(w http.ResponseWriter, r *http.Request, u User) {
	c, m := a.member(u, id(r))
	target := parseID(r.PathValue("user"))
	var b struct {
		Permissions map[string]bool
		Muted       *bool
		SoundMuted  *bool `json:"sound_muted"`
	}
	decode(r, &b)
	if b.Muted != nil || b.SoundMuted != nil {
		if target != u.ID {
			fail(403, "only your mute setting can be changed")
		}
		updates := map[string]any{}
		if b.Muted != nil {
			updates["muted"] = *b.Muted
		}
		if b.SoundMuted != nil {
			updates["sound_muted"] = *b.SoundMuted
		}
		check(a.DB.Model(&Member{}).Where("conversation_id = ? AND user_id = ?", c.ID, u.ID).Updates(updates).Error)
		respond(w, 200, map[string]bool{"ok": true})
		return
	}
	if c.Kind == "direct" || target == c.OwnerID {
		fail(403, "owner permissions cannot be edited")
	}
	a.chatPermission(u, c, m, "manage_admins")
	for k, v := range b.Permissions {
		if !contains(chatPermissions, k) || (v && u.ID != c.OwnerID && !perms(m.Permissions)[k]) {
			fail(403, "cannot grant this permission")
		}
	}
	res := a.DB.Model(&Member{}).Where("conversation_id = ? AND user_id = ?", c.ID, target).Update("permissions", jsonString(b.Permissions))
	check(res.Error)
	if res.RowsAffected == 0 {
		fail(404, "member not found")
	}
	respond(w, 200, map[string]bool{"ok": true})
}
// removeMember leaves (target == caller, never banned: they may
// rejoin a public group/channel) or, for a manager with
// remove_members (the owner always qualifies), removes another
// member onto the ban list. A banned user cannot find, join or
// message in the conversation until a manager unbans them.
// Removing someone who is not a member stays an idempotent no-op
// and does not ban them: only an actual removal bans.
func (a *App) removeMember(w http.ResponseWriter, r *http.Request, u User) {
	c, m := a.member(u, id(r))
	target := parseID(r.PathValue("user"))
	if c.Kind == "direct" || target == c.OwnerID {
		fail(403, "owner must transfer ownership before leaving")
	}
	if target != u.ID {
		a.chatPermission(u, c, m, "remove_members")
	}
	banned, removed := false, false
	check(a.DB.Transaction(func(tx *gorm.DB) error {
		// Lock the conversation row so a concurrent join, invite
		// accept, forced apply or send cannot slip the target back
		// in between the member delete and the ban insert.
		var locked Conversation
		if e := tx.Clauses(clause.Locking{Strength: "UPDATE"}).First(&locked, c.ID).Error; e != nil {
			return e
		}
		if locked.Kind == "direct" || target == locked.OwnerID {
			return APIError{403, "owner must transfer ownership before leaving"}
		}
		var forced int64
		if e := tx.Model(&ForcedMembership{}).Where("conversation_id = ?", c.ID).Count(&forced).Error; e != nil {
			return e
		}
		if forced > 0 {
			// Forced membership: nobody can leave, and members cannot
			// be removed, while the admin keeps it forced.
			kind := "گروه"
			if locked.Kind == "channel" {
				kind = "کانال"
			}
			if target == u.ID {
				return APIError{403, "عضویت در این " + kind + " اجباری است و امکان خروج از آن وجود ندارد"}
			}
			return APIError{403, "عضویت در این " + kind + " اجباری است و نمی‌توان عضوی را از آن حذف کرد"}
		}
		res := tx.Delete(&Member{}, "conversation_id = ? AND user_id = ?", c.ID, target)
		if res.Error != nil {
			return res.Error
		}
		if target == u.ID {
			return nil // leaving is not a ban
		}
		if res.RowsAffected > 0 {
			removed = true
			// A pending invitation must not let them straight back in.
			if e := tx.Delete(&Invitation{}, "conversation_id = ? AND user_id = ?", c.ID, target).Error; e != nil {
				return e
			}
			ban := ConversationBan{ConversationID: c.ID, UserID: target, BannedBy: u.ID, CreatedAt: time.Now()}
			if e := tx.Clauses(clause.OnConflict{
				Columns:   []clause.Column{{Name: "conversation_id"}, {Name: "user_id"}},
				DoUpdates: clause.AssignmentColumns([]string{"banned_by", "created_at"}),
			}).Create(&ban).Error; e != nil {
				return e
			}
		}
		var n int64
		if e := tx.Model(&ConversationBan{}).Where("conversation_id = ? AND user_id = ?", c.ID, target).Count(&n).Error; e != nil {
			return e
		}
		banned = n > 0
		return nil
	}))
	if removed && banned {
		// Tell the removed user before cutting their sockets, so
		// clients can drop the chat and explain the ban at once.
		a.Hub.Emit(target, map[string]any{
			"type": "conversation.banned", "conversation_id": c.ID,
			"user_id": target, "banned": true,
		})
		a.broadcast(c.ID, "conversation.updated", map[string]any{"conversation_id": c.ID})
	}
	a.Hub.Disconnect(target)
	respond(w, 200, map[string]any{"ok": true, "banned": banned})
}

// banManager authorizes ban-list access: the conversation owner, a
// member manager (remove_members or manage_admins), or a global
// admin (admin.settings, as for deleting a group/channel). Plain
// members get 403; outsiders get the usual hidden 404.
func (a *App) banManager(u User, cid uint64) Conversation {
	var c Conversation
	if a.DB.First(&c, cid).Error != nil || c.Kind == "direct" {
		fail(404, "conversation not found")
	}
	if c.OwnerID == u.ID {
		return c
	}
	var m Member
	if a.DB.Where("conversation_id = ? AND user_id = ?", cid, u.ID).First(&m).Error == nil {
		p := perms(m.Permissions)
		if (p["remove_members"] || p["manage_admins"]) && !a.conversationBanned(cid, u.ID) {
			return c
		}
		if a.allowed(u, "admin.settings") {
			return c
		}
		fail(403, "chat permission denied: remove_members")
	}
	if a.allowed(u, "admin.settings") {
		return c
	}
	fail(404, "conversation not found")
	return c
}

// conversationBans lists the ban list for a manager/admin, oldest
// user id first like the member list: ?after=<last user_id>&limit=.
// Each entry is {"ban": {...}, "user": public profile}.
func (a *App) conversationBans(w http.ResponseWriter, r *http.Request, u User) {
	c := a.banManager(u, id(r))
	var bans []ConversationBan
	q := a.DB.Where("conversation_id = ?", c.ID).Order("user_id ASC").Limit(limit(r))
	if v := cursor(r, "after"); v > 0 {
		q = q.Where("user_id > ?", v)
	}
	check(q.Find(&bans).Error)
	users := map[uint64]User{}
	if len(bans) > 0 {
		ids := make([]uint64, 0, len(bans))
		for _, b := range bans {
			ids = append(ids, b.UserID)
		}
		var rows []User
		check(a.DB.Where("id IN ?", ids).Find(&rows).Error)
		for _, p := range rows {
			users[p.ID] = p
		}
	}
	result := []any{}
	for _, b := range bans {
		entry := map[string]any{"ban": b}
		if p, ok := users[b.UserID]; ok {
			entry["user"] = publicUser(p)
		}
		result = append(result, entry)
	}
	respond(w, 200, result)
}

// unbanMember lifts a ban (DELETE .../bans/{user}). Idempotent:
// unbanning someone who is not banned still succeeds, with
// unbanned=false. If the conversation is forced-membership, the
// user rejoins at once, since forced means every user is a member
// and the ban was the only exception.
func (a *App) unbanMember(w http.ResponseWriter, r *http.Request, u User) {
	c := a.banManager(u, id(r))
	target := parseID(r.PathValue("user"))
	unbanned, joined := false, false
	check(a.DB.Transaction(func(tx *gorm.DB) error {
		var locked Conversation
		if e := tx.Clauses(clause.Locking{Strength: "UPDATE"}).First(&locked, c.ID).Error; e != nil {
			return e
		}
		res := tx.Delete(&ConversationBan{}, "conversation_id = ? AND user_id = ?", c.ID, target)
		if res.Error != nil {
			return res.Error
		}
		unbanned = res.RowsAffected > 0
		if !unbanned {
			return nil
		}
		var forced int64
		if e := tx.Model(&ForcedMembership{}).Where("conversation_id = ?", c.ID).Count(&forced).Error; e != nil {
			return e
		}
		if forced == 0 {
			return nil
		}
		var user User
		if e := tx.First(&user, target).Error; e != nil {
			return nil // account gone; the ban lift still stands
		}
		member := Member{ConversationID: c.ID, UserID: target, Permissions: "{}"}
		res = tx.Clauses(clause.OnConflict{DoNothing: true}).Create(&member)
		if res.Error != nil {
			return res.Error
		}
		joined = res.RowsAffected > 0
		return nil
	}))
	if unbanned {
		a.audit(u, "conversation.unban", c.ID)
		a.broadcast(c.ID, "conversation.updated", map[string]any{"conversation_id": c.ID})
	}
	respond(w, 200, map[string]any{"ok": true, "unbanned": unbanned, "joined": joined})
}
func (a *App) invite(w http.ResponseWriter, r *http.Request, u User) {
	c, m := a.member(u, id(r))
	if c.Kind == "direct" {
		fail(400, "cannot invite into a direct chat")
	}
	a.chatPermission(u, c, m, "invite")
	var b struct{ Identity string }
	decode(r, &b)
	v := a.lookup(b.Identity)
	if a.conversationBanned(c.ID, v.ID) {
		fail(403, "user is banned from this conversation; unban them first")
	}
	if !v.AllowInvites || a.blocked(u.ID, v.ID) {
		fail(403, "invitations disabled")
	}
	var count int64
	check(a.DB.Model(&Member{}).Where("conversation_id = ? AND user_id = ?", c.ID, v.ID).Count(&count).Error)
	if count > 0 {
		fail(409, "already a member")
	}
	inv := Invitation{ConversationID: c.ID, UserID: v.ID, InviterID: u.ID}
	check(a.DB.Clauses(clause.OnConflict{DoNothing: true}).Create(&inv).Error)
	a.Hub.Emit(v.ID, map[string]any{"type": "invitation.created"})
	respond(w, 201, inv)
}
func (a *App) invitations(w http.ResponseWriter, r *http.Request, u User) {
	var xs []Invitation
	q := a.DB.Where("user_id = ? AND conversation_id NOT IN (?)", u.ID, bannedConversationIDs(a.DB, u.ID)).Order("id DESC").Limit(limit(r))
	if v := cursor(r, "before"); v > 0 {
		q = q.Where("id < ?", v)
	}
	check(q.Find(&xs).Error)
	respond(w, 200, xs)
}
func (a *App) answerInvitation(w http.ResponseWriter, r *http.Request, u User) {
	var inv Invitation
	if a.DB.Where("id = ? AND user_id = ?", id(r), u.ID).First(&inv).Error != nil {
		fail(404, "invitation not found")
	}
	var b struct{ Accept bool }
	decode(r, &b)
	check(a.DB.Transaction(func(tx *gorm.DB) error {
		if b.Accept {
			var c Conversation
			if e := tx.Clauses(clause.Locking{Strength: "UPDATE"}).First(&c, inv.ConversationID).Error; e != nil {
				return e
			}
			var bans int64
			if e := tx.Model(&ConversationBan{}).Where("conversation_id = ? AND user_id = ?", c.ID, u.ID).Count(&bans).Error; e != nil {
				return e
			}
			if bans > 0 {
				// Hidden like a missing invitation; the invitation
				// itself is kept, so it works again after an unban.
				return APIError{404, "invitation not found"}
			}
			if e := tx.Clauses(clause.OnConflict{DoNothing: true}).Create(&Member{ConversationID: inv.ConversationID, UserID: u.ID, Permissions: "{}"}).Error; e != nil {
				return e
			}
		}
		return tx.Delete(&inv).Error
	}))
	respond(w, 200, map[string]bool{"ok": true})
}
func (a *App) join(w http.ResponseWriter, r *http.Request, u User) {
	var b struct{ Slug string }
	decode(r, &b)
	var c Conversation
	if a.DB.Where("slug = ? AND visibility = ?", normalizeIdentity(b.Slug), "public").First(&c).Error != nil {
		fail(404, "public conversation not found")
	}
	if a.blocked(u.ID, c.OwnerID) {
		fail(403, "join unavailable")
	}
	check(a.DB.Transaction(func(tx *gorm.DB) error {
		var locked Conversation
		if e := tx.Clauses(clause.Locking{Strength: "UPDATE"}).First(&locked, c.ID).Error; e != nil {
			return e
		}
		if locked.Visibility != "public" {
			return APIError{404, "public conversation not found"}
		}
		var bans int64
		if e := tx.Model(&ConversationBan{}).Where("conversation_id = ? AND user_id = ?", c.ID, u.ID).Count(&bans).Error; e != nil {
			return e
		}
		if bans > 0 {
			// Banned users cannot find it, so joining answers the
			// same 404 as a slug that does not exist.
			return APIError{404, "public conversation not found"}
		}
		return tx.Clauses(clause.OnConflict{DoNothing: true}).Create(&Member{ConversationID: c.ID, UserID: u.ID, Permissions: "{}"}).Error
	}))
	respond(w, 200, a.conversationView(c, u))
}
// search finds public groups/channels by partial title or @slug,
// case-insensitively, with before=<last id> pagination.
func (a *App) search(w http.ResponseWriter, r *http.Request, u User) {
	q := normalizeIdentity(r.URL.Query().Get("q"))
	if utf8.RuneCountInString(q) < 1 {
		fail(400, "enter at least one character")
	}
	cs := []Conversation{}
	query := a.DB.Where("visibility = ? AND (LOWER(title) LIKE ? OR LOWER(COALESCE(slug,'')) LIKE ?) AND id NOT IN (?)", "public", "%"+q+"%", "%"+q+"%", bannedConversationIDs(a.DB, u.ID)).Order("id DESC").Limit(limit(r))
	if v := cursor(r, "before"); v > 0 {
		query = query.Where("id < ?", v)
	}
	check(query.Find(&cs).Error)
	respond(w, 200, a.conversationViews(cs, u))
}

// searchUsers finds people by partial @username or display name,
// case-insensitively (a leading @ is optional), paginated with
// after=<last user id>. Results can be messaged directly.
func (a *App) searchUsers(w http.ResponseWriter, r *http.Request, u User) {
	q := normalizeIdentity(r.URL.Query().Get("q"))
	if utf8.RuneCountInString(q) < 1 {
		fail(400, "enter at least one character")
	}
	like := "%" + q + "%"
	users := []User{}
	query := a.DB.Where("banned = ? AND id <> ? AND (LOWER(username) LIKE ? OR LOWER(name) LIKE ?)", false, u.ID, like, like).Order("id ASC").Limit(limit(r))
	if v := cursor(r, "after"); v > 0 {
		query = query.Where("id > ?", v)
	}
	check(query.Find(&users).Error)
	for i := range users {
		users[i] = publicUser(users[i])
	}
	respond(w, 200, users)
}
func (a *App) explore(w http.ResponseWriter, r *http.Request, u User) {
	cs := []Conversation{}
	q := a.DB.Where("visibility = ? AND explore = ? AND id NOT IN (?)", "public", true, bannedConversationIDs(a.DB, u.ID)).Order("id DESC").Limit(limit(r))
	if kind := r.URL.Query().Get("kind"); kind == "group" || kind == "channel" {
		q = q.Where("kind = ?", kind)
	}
	if search := normalizeIdentity(r.URL.Query().Get("q")); search != "" {
		like := "%" + search + "%"
		q = q.Where("LOWER(title) LIKE ? OR LOWER(COALESCE(slug,'')) LIKE ? OR LOWER(COALESCE(bio,'')) LIKE ?", like, like, like)
	}
	if v := cursor(r, "before"); v > 0 {
		q = q.Where("id < ?", v)
	}
	check(q.Find(&cs).Error)
	respond(w, 200, a.conversationViews(cs, u))
}

// availability reports whether a username (kind=user) or group/channel slug
// (kind=conversation) is still free, for inline form validation.
func (a *App) availability(w http.ResponseWriter, r *http.Request, _ User) {
	if !a.rate("availability:"+a.ip(r), 60, time.Minute) {
		fail(429, "too many requests")
	}
	kind := r.URL.Query().Get("kind")
	value := normalizeIdentity(r.URL.Query().Get("value"))
	if !usernameRE.MatchString(value) {
		respond(w, 200, map[string]any{"available": false, "valid": false})
		return
	}
	if kind != "user" && kind != "conversation" {
		fail(400, "invalid target type")
	}
	// Usernames and group/channel slugs share one namespace: a name is
	// available only if no account and no group/channel uses it.
	var userCount, convCount int64
	check(a.DB.Model(&User{}).Where("LOWER(username) = ?", value).Count(&userCount).Error)
	check(a.DB.Model(&Conversation{}).Where("slug IS NOT NULL AND LOWER(slug) = ?", value).Count(&convCount).Error)
	takenBy := ""
	if userCount > 0 {
		takenBy = "user"
	} else if convCount > 0 {
		takenBy = "conversation"
	} else if identityTaken(a.DB, value, "", 0) {
		takenBy = "reserved"
	}
	respond(w, 200, map[string]any{"available": takenBy == "", "valid": true, "taken_by": takenBy})
}

func (a *App) pinConversation(w http.ResponseWriter, r *http.Request, u User) {
	c, _ := a.member(u, id(r))
	var b struct{ Pinned bool }
	decode(r, &b)
	check(a.DB.Transaction(func(tx *gorm.DB) error {
		var me Member
		if e := tx.Clauses(clause.Locking{Strength: "UPDATE"}).Where("conversation_id = ? AND user_id = ?", c.ID, u.ID).First(&me).Error; e != nil {
			return e
		}
		if b.Pinned && me.PinnedAt == nil {
			var n int64
			if e := tx.Model(&Member{}).Where("user_id = ? AND pinned_at IS NOT NULL", u.ID).Count(&n).Error; e != nil {
				return e
			}
			if n >= 5 {
				return APIError{409, "pin limit reached"}
			}
			now := time.Now()
			me.PinnedAt = &now
		} else if !b.Pinned {
			me.PinnedAt = nil
		}
		return tx.Model(&Member{}).Where("conversation_id = ? AND user_id = ?", c.ID, u.ID).Update("pinned_at", me.PinnedAt).Error
	}))
	respond(w, 200, a.conversationView(c, u))
}
func forcedChannelID(db *gorm.DB) uint64 {
	var s Setting
	if db.First(&s, 2).Error != nil {
		return 0
	}
	var v struct {
		ConversationID uint64 `json:"conversation_id"`
	}
	_ = json.Unmarshal([]byte(s.Value), &v)
	return v.ConversationID
}
