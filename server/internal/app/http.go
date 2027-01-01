package app

import (
	"encoding/json"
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
	route("POST", "/conversations/{id}/invite", a.invite)
	route("GET", "/invitations", a.invitations)
	route("POST", "/invitations/{id}", a.answerInvitation)
	route("GET", "/search", a.search)
	route("GET", "/explore", a.explore)
	route("GET", "/conversations/{id}/messages", a.messages)
	route("POST", "/conversations/{id}/messages", a.sendMessage)
	route("PATCH", "/messages/{id}", a.editMessage)
	route("DELETE", "/messages/{id}", a.deleteMessage)
	route("PUT", "/messages/{id}/pin", a.pinMessage)
	route("PUT", "/messages/{id}/reaction", a.react)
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
	route("GET", "/admin/forced-channel", a.forcedChannel)
	route("PUT", "/admin/forced-channel", a.setForcedChannel)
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
	if !validEmail(b.Email) || !usernameRE.MatchString(b.Username) || !validName(b.Name, 100) || !validPassword(b.Password) {
		fail(400, "invalid registration; password requires at least 10 characters")
	}
	u := User{Email: b.Email, Username: b.Username, Name: b.Name, Password: hashPassword(b.Password), RoleID: 2, AllowInvites: true}
	if e := a.DB.Transaction(func(tx *gorm.DB) error {
		if e := tx.Create(&u).Error; e != nil {
			return e
		}
		if cid := forcedChannelID(tx); cid > 0 {
			var c Conversation
			if tx.Where("id = ? AND kind = ?", cid, "channel").First(&c).Error == nil {
				return tx.Clauses(clause.OnConflict{DoNothing: true}).Create(&Member{ConversationID: cid, UserID: u.ID, Permissions: "{}"}).Error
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
	var b struct{ Email, Password string }
	decode(r, &b)
	var u User
	e := a.DB.Where("email = ?", normalizeIdentity(b.Email)).First(&u).Error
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
		AllowInvites *bool  `json:"allow_invites"`
		Bio          *string
		OldPassword  string `json:"old_password"`
		Password     string
	}
	decode(r, &b)
	values := map[string]any{}
	if b.Name != nil {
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
	c.CanPost = c.Kind != "channel" || c.OwnerID == u.ID
	if c.Kind == "group" || c.Kind == "channel" {
		check(a.DB.Model(&Member{}).Where("conversation_id = ?", c.ID).Count(&c.MemberCount).Error)
	}
	var me Member
	if a.DB.Where("conversation_id = ? AND user_id = ?", c.ID, u.ID).First(&me).Error == nil {
		c.MyPermissions = me.Permissions
		c.Pinned = me.PinnedAt != nil
		c.PinnedAt = me.PinnedAt
		if !c.CanPost {
			c.CanPost = perms(me.Permissions)["post"]
		}
		readUpTo := me.ReadID
		if me.ClearedUpTo > readUpTo {
			readUpTo = me.ClearedUpTo
		}
		check(a.DB.Model(&Message{}).
			Where("conversation_id = ? AND id > ? AND sender_id <> ? AND deleted = ? AND id NOT IN (?)",
				c.ID, readUpTo, u.ID, false,
				a.DB.Model(&Hidden{}).Select("message_id").Where("user_id = ?", u.ID)).
			Count(&c.UnreadCount).Error)
		var last Message
		if a.DB.Where("conversation_id = ? AND deleted = ? AND id > ? AND id NOT IN (?)", c.ID, false, me.ClearedUpTo,
			a.DB.Model(&Hidden{}).Select("message_id").Where("user_id = ?", u.ID)).
			Order("id DESC").First(&last).Error == nil {
			c.LastMessage = a.messageView(last, u)
		}
	}
	if c.Kind == "direct" {
		var other Member
		if a.DB.Where("conversation_id = ? AND user_id <> ?", c.ID, u.ID).First(&other).Error == nil {
			var p User
			if a.DB.First(&p, other.UserID).Error == nil {
				c.Title = p.Name
				c.AvatarID = p.AvatarID
				c.Badge = p.Badge
				c.PeerLastSeen = p.LastSeenAt
				c.PeerOnline = p.LastSeenAt != nil && time.Since(*p.LastSeenAt) < 90*time.Second
			}
		}
	}
	return c
}
func (a *App) conversations(w http.ResponseWriter, r *http.Request, u User) {
	var cs []Conversation
	q := a.DB.Joins("JOIN members ON members.conversation_id = conversations.id AND members.user_id = ? AND members.hidden_chat = ?", u.ID, false).
		Order("members.pinned_at IS NULL ASC, members.pinned_at DESC, conversations.id DESC").Limit(limit(r))
	if v := cursor(r, "before"); v > 0 {
		q = q.Where("conversations.id < ? AND members.pinned_at IS NULL", v)
	}
	check(q.Find(&cs).Error)
	for i := range cs {
		cs[i] = a.conversationView(cs[i], u)
	}
	respond(w, 200, cs)
}
func (a *App) createConversation(w http.ResponseWriter, r *http.Request, u User) {
	var b struct{ Kind, Visibility, Title, Slug, Identity, Bio string }
	decode(r, &b)
	if utf8.RuneCountInString(b.Bio) > 500 { fail(400, "bio too long") }
	c := Conversation{Kind: b.Kind, Visibility: b.Visibility, Title: b.Title, Bio: b.Bio, OwnerID: u.ID}
	members := []uint64{u.ID}
	if b.Kind == "direct" {
		v := a.lookup(b.Identity)
		if v.ID == u.ID || a.blocked(u.ID, v.ID) {
			fail(403, "direct chat unavailable")
		}
		members = append(members, v.ID)
		x, y := u.ID, v.ID
		if x > y {
			x, y = y, x
		}
		key := jsonString([]uint64{x, y})
		c.DirectKey = &key
		c.Visibility = "private"
		c.Title = ""
		var existing Conversation
		if a.DB.Where("direct_key = ?", key).First(&existing).Error == nil {
			respond(w, 200, a.conversationView(existing, u))
			return
		}
	} else {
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
	check(a.DB.Transaction(func(tx *gorm.DB) error {
		if e := tx.Create(&c).Error; e != nil {
			return e
		}
		for _, uid := range members {
			if e := tx.Create(&Member{ConversationID: c.ID, UserID: uid, Permissions: "{}"}).Error; e != nil {
				return e
			}
		}
		return nil
	}))
	respond(w, 201, a.conversationView(c, u))
}
func (a *App) editConversation(w http.ResponseWriter, r *http.Request, u User) {
	c, m := a.member(u, id(r))
	if c.Kind == "direct" {
		fail(400, "direct chat metadata follows the user profile")
	}
	a.chatPermission(u, c, m, "edit_info")
	var b struct {
		Title      *string
		Bio        *string
		Visibility *string
		Slug       *string
		AvatarID   *uint64   `json:"avatar_id"`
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
func (a *App) clearHistory(w http.ResponseWriter, r *http.Request, u User) {
	c, _ := a.member(u, id(r))
	var maxID uint64
	_ = a.DB.Model(&Message{}).Where("conversation_id = ?", c.ID).Select("COALESCE(MAX(id),0)").Scan(&maxID).Error
	check(a.DB.Model(&Member{}).Where("conversation_id = ? AND user_id = ?", c.ID, u.ID).
		Updates(map[string]any{"cleared_up_to": maxID, "read_id": maxID}).Error)
	respond(w, 200, map[string]bool{"ok": true})
}
func (a *App) deleteConversation(w http.ResponseWriter, r *http.Request, u User) {
	c, _ := a.member(u, id(r))
	if r.URL.Query().Get("scope") == "self" {
		// One-sided private-chat delete: gone from my list with history
		// cleared for me only; the peer keeps everything. A new message
		// brings the chat back (without the cleared history).
		if c.Kind != "direct" {
			fail(403, "one-sided delete is for private chats; leave the group or channel instead")
		}
		var maxID uint64
		_ = a.DB.Model(&Message{}).Where("conversation_id = ?", c.ID).Select("COALESCE(MAX(id),0)").Scan(&maxID).Error
		check(a.DB.Model(&Member{}).Where("conversation_id = ? AND user_id = ?", c.ID, u.ID).
			Updates(map[string]any{"cleared_up_to": maxID, "read_id": maxID, "hidden_chat": true, "pinned_at": nil}).Error)
		respond(w, 200, map[string]bool{"ok": true})
		return
	}
	if c.OwnerID != u.ID || c.Kind == "direct" {
		fail(403, "only the owner can delete a group or channel")
	}
	check(a.DB.Transaction(func(tx *gorm.DB) error {
		var ms []Message
		if e := tx.Where("conversation_id = ?", c.ID).Find(&ms).Error; e != nil {
			return e
		}
		for _, m := range ms {
			if e := purgeMessage(tx, m.ID); e != nil {
				return e
			}
		}
		for _, model := range []any{&Member{}, &Invitation{}, &Pin{}, &Notification{}} {
			if e := tx.Delete(model, "conversation_id = ?", c.ID).Error; e != nil {
				return e
			}
		}
		if forcedChannelID(tx) == c.ID {
			if e := tx.Model(&Setting{}).Where("id = ?", 2).Update("value", `{"conversation_id":0}`).Error; e != nil {
				return e
			}
		}
		return tx.Delete(&c).Error
	}))
	respond(w, 200, map[string]bool{"ok": true})
}
func (a *App) members(w http.ResponseWriter, r *http.Request, u User) {
	c, _ := a.member(u, id(r))
	var ms []Member
	q := a.DB.Where("conversation_id = ?", c.ID).Order("user_id ASC").Limit(limit(r))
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
	}
	decode(r, &b)
	if b.Muted != nil {
		if target != u.ID {
			fail(403, "only your mute setting can be changed")
		}
		check(a.DB.Model(&Member{}).Where("conversation_id = ? AND user_id = ?", c.ID, u.ID).Update("muted", *b.Muted).Error)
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
func (a *App) removeMember(w http.ResponseWriter, r *http.Request, u User) {
	c, m := a.member(u, id(r))
	target := parseID(r.PathValue("user"))
	if c.Kind == "direct" || target == c.OwnerID {
		fail(403, "owner must transfer ownership before leaving")
	}
	if target != u.ID {
		a.chatPermission(u, c, m, "remove_members")
	}
	check(a.DB.Delete(&Member{}, "conversation_id = ? AND user_id = ?", c.ID, target).Error)
	a.Hub.Disconnect(target)
	respond(w, 200, map[string]bool{"ok": true})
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
	q := a.DB.Where("user_id = ?", u.ID).Order("id DESC").Limit(limit(r))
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
			if e := tx.First(&c, inv.ConversationID).Error; e != nil {
				return e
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
	check(a.DB.Clauses(clause.OnConflict{DoNothing: true}).Create(&Member{ConversationID: c.ID, UserID: u.ID, Permissions: "{}"}).Error)
	respond(w, 200, a.conversationView(c, u))
}
func (a *App) search(w http.ResponseWriter, r *http.Request, u User) {
	q := strings.ToLower(strings.TrimSpace(r.URL.Query().Get("q")))
	if utf8.RuneCountInString(q) < 2 {
		fail(400, "enter at least two characters")
	}
	var cs []Conversation
	query := a.DB.Where("visibility = ? AND (LOWER(title) LIKE ? OR slug LIKE ?)", "public", "%"+q+"%", "%"+q+"%").Order("id DESC").Limit(limit(r))
	if v := cursor(r, "before"); v > 0 {
		query = query.Where("id < ?", v)
	}
	check(query.Find(&cs).Error)
	for i := range cs {
		cs[i] = a.conversationView(cs[i], u)
	}
	respond(w, 200, cs)
}
func (a *App) explore(w http.ResponseWriter, r *http.Request, u User) {
	var cs []Conversation
	q := a.DB.Where("visibility = ? AND explore = ?", "public", true).Order("id DESC").Limit(limit(r))
	if v := cursor(r, "before"); v > 0 {
		q = q.Where("id < ?", v)
	}
	check(q.Find(&cs).Error)
	for i := range cs {
		cs[i] = a.conversationView(cs[i], u)
	}
	respond(w, 200, cs)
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
	var count int64
	switch kind {
	case "user":
		check(a.DB.Model(&User{}).Where("username = ?", value).Count(&count).Error)
	case "conversation":
		check(a.DB.Model(&Conversation{}).Where("slug = ?", value).Count(&count).Error)
	default:
		fail(400, "invalid target type")
	}
	respond(w, 200, map[string]any{"available": count == 0, "valid": true})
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
