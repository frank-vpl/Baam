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

func (a *App) contacts(w http.ResponseWriter, r *http.Request, u User) {
	var users []User
	q := a.DB.Where("id IN (?)", a.DB.Model(&Contact{}).Select("user_id").Where("owner_id = ?", u.ID)).Order("id ASC").Limit(limit(r))
	if v := cursor(r, "after"); v > 0 {
		q = q.Where("id > ?", v)
	}
	check(q.Find(&users).Error)
	for i := range users {
		users[i] = publicUser(users[i])
	}
	respond(w, 200, users)
}
func (a *App) addContact(w http.ResponseWriter, r *http.Request, u User) {
	var b struct{ Identity string }
	decode(r, &b)
	v := a.lookup(b.Identity)
	if v.ID == u.ID {
		fail(400, "cannot add yourself")
	}
	check(a.DB.Clauses(clause.OnConflict{DoNothing: true}).Create(&Contact{OwnerID: u.ID, UserID: v.ID}).Error)
	respond(w, 201, publicUser(v))
}
func (a *App) blockUser(w http.ResponseWriter, r *http.Request, u User) {
	v := id(r)
	if v == u.ID {
		fail(400, "cannot block yourself")
	}
	var user User
	if a.DB.First(&user, v).Error != nil {
		fail(404, "user not found")
	}
	check(a.DB.Clauses(clause.OnConflict{DoNothing: true}).Create(&Block{OwnerID: u.ID, UserID: v}).Error)
	respond(w, 200, map[string]bool{"ok": true})
}
func (a *App) canSeeStory(u User, s Story) bool {
	if s.UserID == u.ID {
		return true
	}
	if a.blocked(u.ID, s.UserID) {
		return false
	}
	if s.Audience == "public" {
		return true
	}
	var n int64
	check(a.DB.Model(&Contact{}).Where("owner_id = ? AND user_id = ?", s.UserID, u.ID).Count(&n).Error)
	return n > 0
}
func (a *App) stories(w http.ResponseWriter, r *http.Request, u User) {
	var xs []Story
	q := a.DB.Where("expires_at > ? AND (audience = ? OR user_id = ? OR user_id IN (?))", time.Now(), "public", u.ID, a.DB.Model(&Contact{}).Select("owner_id").Where("user_id = ?", u.ID)).Where("user_id NOT IN (?) AND user_id NOT IN (?)", a.DB.Model(&Block{}).Select("user_id").Where("owner_id = ?", u.ID), a.DB.Model(&Block{}).Select("owner_id").Where("user_id = ?", u.ID)).Order("id DESC").Limit(limit(r))
	if v := cursor(r, "before"); v > 0 {
		q = q.Where("id < ?", v)
	}
	check(q.Find(&xs).Error)
	out := []any{}
	for _, s := range xs {
		var m Media
		_ = a.DB.First(&m, s.MediaID).Error
		var author User
		_ = a.DB.First(&author, s.UserID).Error
		kind := m.Kind
		if s.MediaID == 0 {
			kind = "text"
		}
		var views int64
		if s.UserID == u.ID {
			_ = a.DB.Model(&StoryView{}).Where("story_id = ?", s.ID).Count(&views).Error
		}
		out = append(out, map[string]any{"id": s.ID, "user_id": s.UserID, "author": publicUser(author), "media": m, "kind": kind, "caption": a.unseal(s.Caption), "audience": s.Audience, "created_at": s.CreatedAt, "expires_at": s.ExpiresAt, "view_count": views})
	}
	respond(w, 200, out)
}
func (a *App) createStory(w http.ResponseWriter, r *http.Request, u User) {
	a.require(u, "story.create")
	var b struct {
		MediaID           uint64 `json:"media_id"`
		Caption, Audience string
	}
	decode(r, &b)
	lim := a.limitsFor(u)
	if !contains([]string{"public", "contacts"}, b.Audience) || utf8.RuneCountInString(b.Caption) > lim.Caption || (b.MediaID == 0 && !validName(b.Caption, lim.Caption)) {
		fail(400, "invalid story")
	}
	s := Story{UserID: u.ID, MediaID: b.MediaID, Caption: a.seal(b.Caption), Audience: b.Audience, ExpiresAt: time.Now().Add(24 * time.Hour)}
	check(a.DB.Transaction(func(tx *gorm.DB) error {
		var owner User
		if e := tx.Clauses(clause.Locking{Strength: "UPDATE"}).First(&owner, u.ID).Error; e != nil {
			return e
		}
		if owner.RoleID != 1 && lim.StoryDaily > 0 {
			var n int64
			if e := tx.Model(&Story{}).Where("user_id = ? AND created_at >= ?", u.ID, time.Now().Add(-24*time.Hour)).Count(&n).Error; e != nil {
				return e
			}
			if n >= int64(lim.StoryDaily) {
				return APIError{429, "story daily limit reached"}
			}
		}
		if b.MediaID > 0 {
			var m Media
			if e := tx.Clauses(clause.Locking{Strength: "UPDATE"}).Where("id = ? AND owner_id = ? AND purpose = ? AND removed = ? AND kind IN ?", b.MediaID, u.ID, "story", false, []string{"image", "video"}).First(&m).Error; e != nil {
				return APIError{400, "invalid story media"}
			}
		}
		return tx.Create(&s).Error
	}))
	respond(w, 201, map[string]any{"id": s.ID, "expires_at": s.ExpiresAt})
}
func (a *App) deleteStory(w http.ResponseWriter, r *http.Request, u User) {
	check(a.DB.Delete(&StoryView{}, "story_id = ?", id(r)).Error)
	check(a.DB.Delete(&Story{}, "id = ? AND user_id = ?", id(r), u.ID).Error)
	respond(w, 200, map[string]bool{"ok": true})
}
func (a *App) viewStory(w http.ResponseWriter, r *http.Request, u User) {
	var s Story
	if a.DB.First(&s, id(r)).Error != nil || s.ExpiresAt.Before(time.Now()) {
		fail(404, "story not found")
	}
	if !a.canSeeStory(u, s) {
		fail(403, "access denied")
	}
	if s.UserID != u.ID {
		check(a.DB.Clauses(clause.OnConflict{DoNothing: true}).Create(&StoryView{StoryID: s.ID, UserID: u.ID}).Error)
	}
	respond(w, 200, map[string]bool{"ok": true})
}
// storyViewers is owner-only, cursor-paginated by viewer user id.
func (a *App) storyViewers(w http.ResponseWriter, r *http.Request, u User) {
	var s Story
	if a.DB.First(&s, id(r)).Error != nil {
		fail(404, "story not found")
	}
	if s.UserID != u.ID {
		fail(403, "only the story owner can see viewers")
	}
	q := a.DB.Where("id IN (?)", a.DB.Model(&StoryView{}).Select("user_id").Where("story_id = ?", s.ID)).Order("id ASC").Limit(limit(r))
	if v := cursor(r, "after"); v > 0 {
		q = q.Where("id > ?", v)
	}
	var viewers []User
	check(q.Find(&viewers).Error)
	out := []any{}
	for _, v := range viewers {
		out = append(out, publicUser(v))
	}
	respond(w, 200, out)
}
var reportCategories = []string{"spam", "harassment", "sexual", "violence", "scam", "copyright", "other"}

func (a *App) reportSnapshot(u User, targetType string, targetID uint64) map[string]any {
	detail := map[string]any{"target_type": targetType, "target_id": targetID}
	switch targetType {
	case "message":
		m := a.messageFor(u, targetID)
		detail["message"] = a.messageView(m, u)
		var c Conversation
		if a.DB.First(&c, m.ConversationID).Error == nil {
			detail["conversation"] = c
		}
		var sender User
		if a.DB.First(&sender, m.SenderID).Error == nil {
			detail["target_user"] = sender
		}
	case "conversation":
		c, _ := a.member(u, targetID)
		detail["conversation"] = c
		var owner User
		if a.DB.First(&owner, c.OwnerID).Error == nil {
			detail["target_user"] = owner
		}
	case "user":
		var p User
		if a.DB.First(&p, targetID).Error != nil {
			fail(404, "user not found")
		}
		detail["target_user"] = p
	default:
		fail(400, "invalid target type")
	}
	return detail
}

func (a *App) report(w http.ResponseWriter, r *http.Request, u User) {
	if !a.rate("report:"+jsonString(u.ID), 10, time.Hour) {
		fail(429, "report limit exceeded")
	}
	var b struct {
		TargetType string `json:"target_type"`
		TargetID   uint64 `json:"target_id"`
		Category   string
		Reason     string
	}
	decode(r, &b)
	if b.Category == "" {
		b.Category = "other"
	}
	if !contains(reportCategories, b.Category) {
		fail(400, "invalid report category")
	}
	b.Reason = strings.TrimSpace(b.Reason)
	if b.Reason == "" && b.Category == "other" {
		fail(400, "invalid reason")
	}
	if b.Reason != "" && !validName(b.Reason, 2000) {
		fail(400, "invalid reason")
	}
	detail := a.reportSnapshot(u, b.TargetType, b.TargetID)
	raw, _ := json.Marshal(detail)
	v := Report{UserID: u.ID, TargetType: b.TargetType, TargetID: b.TargetID, Category: b.Category, Reason: a.seal(b.Reason), Snapshot: a.seal(string(raw))}
	check(a.DB.Create(&v).Error)
	v.Reason = b.Reason
	respond(w, 201, v)
}
func (a *App) adminUsers(w http.ResponseWriter, r *http.Request, u User) {
	a.require(u, "admin.users")
	q := a.DB.Order("id DESC").Limit(limit(r))
	s := strings.ToLower(strings.TrimSpace(r.URL.Query().Get("q")))
	if s != "" {
		q = q.Where("LOWER(email) LIKE ? OR username LIKE ? OR LOWER(name) LIKE ?", "%"+s+"%", "%"+s+"%", "%"+s+"%")
	}
	if v := cursor(r, "before"); v > 0 {
		q = q.Where("id < ?", v)
	}
	var xs []User
	check(q.Find(&xs).Error)
	respond(w, 200, xs)
}
func (a *App) protectOwner(tx *gorm.DB, actor User, target User, removing bool) error {
	if target.RoleID == 1 {
		if actor.RoleID != 1 {
			return APIError{403, "only an owner may manage another owner"}
		}
		if removing {
			var n int64
			if e := tx.Model(&User{}).Where("role_id = ? AND banned = ?", 1, false).Count(&n).Error; e != nil {
				return e
			}
			if n <= 1 && !target.Banned {
				return APIError{409, "cannot remove the last active owner"}
			}
		}
	}
	return nil
}
func (a *App) adminUser(w http.ResponseWriter, r *http.Request, u User) {
	a.require(u, "admin.users")
	var b struct {
		Name     *string
		Email    *string
		Username *string
		Password string
		RoleID   *uint64 `json:"role_id"`
		Badge    *string
		Banned   *bool
	}
	decode(r, &b)
	target := id(r)
	invalidate := false
	check(a.DB.Transaction(func(tx *gorm.DB) error {
		var guard Setting
		if e := tx.Clauses(clause.Locking{Strength: "UPDATE"}).First(&guard, 1).Error; e != nil {
			return e
		}
		var v User
		if e := tx.First(&v, target).Error; e != nil {
			return APIError{404, "user not found"}
		}
		removing := (b.Banned != nil && *b.Banned) || (b.RoleID != nil && *b.RoleID != 1)
		if e := a.protectOwner(tx, u, v, removing); e != nil {
			return e
		}
		values := map[string]any{}
		if b.Name != nil {
			if !validName(*b.Name, 100) {
				return APIError{400, "invalid name"}
			}
			values["name"] = *b.Name
		}
		if b.Email != nil {
			s := normalizeIdentity(*b.Email)
			if !validEmail(s) {
				return APIError{400, "invalid email"}
			}
			values["email"] = s
		}
		if b.Username != nil {
			s := normalizeIdentity(*b.Username)
			if !usernameRE.MatchString(s) {
				return APIError{400, "invalid username"}
			}
			values["username"] = s
		}
		if b.Badge != nil {
			if !validBadge(*b.Badge) {
				return APIError{400, "invalid badge"}
			}
			values["badge"] = *b.Badge
		}
		if b.Banned != nil {
			values["banned"] = *b.Banned
		}
		if b.Password != "" {
			if !validPassword(b.Password) {
				return APIError{400, "invalid password"}
			}
			values["password"] = hashPassword(b.Password)
		}
		if b.RoleID != nil {
			var role Role
			if e := tx.First(&role, *b.RoleID).Error; e != nil {
				return APIError{400, "role not found"}
			}
			if !a.canGrant(u, role.Permissions) {
				return APIError{403, "cannot grant that role"}
			}
			values["role_id"] = role.ID
		}
		// Only real credential/role/ban changes end sessions. Editing name,
		// username or badge (or re-saving unchanged email/role/ban values,
		// which the admin dialog always sends) must keep the user logged in.
		// Compare before Updates, which mutates v in place.
		invalidate = b.Password != "" ||
			(b.RoleID != nil && *b.RoleID != v.RoleID) ||
			(b.Banned != nil && *b.Banned && !v.Banned) ||
			(b.Email != nil && normalizeIdentity(*b.Email) != v.Email)
		if e := tx.Model(&v).Updates(values).Error; e != nil {
			return e
		}
		if invalidate {
			if e := tx.Delete(&Session{}, "user_id = ?", v.ID).Error; e != nil {
				return e
			}
		}
		return tx.Create(&Audit{ActorID: u.ID, Action: "user.update", TargetID: v.ID}).Error
	}))
	if invalidate {
		a.Hub.Disconnect(target)
	}
	var v User
	check(a.DB.First(&v, target).Error)
	respond(w, 200, v)
}
func (a *App) adminDeleteUser(w http.ResponseWriter, r *http.Request, u User) {
	a.require(u, "admin.users")
	target := id(r)
	check(a.DB.Transaction(func(tx *gorm.DB) error {
		var guard Setting
		if e := tx.Clauses(clause.Locking{Strength: "UPDATE"}).First(&guard, 1).Error; e != nil {
			return e
		}
		var v User
		if e := tx.First(&v, target).Error; e != nil {
			return APIError{404, "user not found"}
		}
		if e := a.protectOwner(tx, u, v, true); e != nil {
			return e
		}
		var n int64
		if e := tx.Model(&Conversation{}).Where("owner_id = ? AND kind <> ?", v.ID, "direct").Count(&n).Error; e != nil {
			return e
		}
		if n > 0 {
			return APIError{409, "transfer ownership of groups/channels before deleting the user"}
		}
		for _, m := range []any{&Session{}, &Member{}, &Invitation{}, &Story{}, &Notification{}, &Device{}} {
			if e := tx.Delete(m, "user_id = ?", v.ID).Error; e != nil {
				return e
			}
		}
		for _, m := range []any{&Contact{}, &Block{}} {
			if e := tx.Delete(m, "owner_id = ? OR user_id = ?", v.ID, v.ID).Error; e != nil {
				return e
			}
		}
		if e := tx.Delete(&v).Error; e != nil {
			return e
		}
		return tx.Create(&Audit{ActorID: u.ID, Action: "user.delete", TargetID: v.ID}).Error
	}))
	a.Hub.Disconnect(target)
	respond(w, 200, map[string]bool{"ok": true})
}
func (a *App) canGrant(u User, s string) bool {
	if u.RoleID == 1 {
		return true
	}
	for k, v := range perms(s) {
		if v && (k == "*" || !a.allowed(u, k)) {
			return false
		}
	}
	return true
}
func (a *App) roles(w http.ResponseWriter, r *http.Request, u User) {
	a.require(u, "admin.roles")
	var xs []Role
	q := a.DB.Order("id ASC").Limit(limit(r))
	if v := cursor(r, "after"); v > 0 {
		q = q.Where("id > ?", v)
	}
	check(q.Find(&xs).Error)
	respond(w, 200, map[string]any{"roles": xs, "permissions": permissions})
}
func (a *App) editRole(w http.ResponseWriter, r *http.Request, u User) {
	a.require(u, "admin.roles")
	var b struct {
		Name        string
		Permissions map[string]bool
		Limits      map[string]int64
	}
	decode(r, &b)
	rid := uint64(0)
	if r.PathValue("id") != "" {
		rid = id(r)
	}
	if rid == 1 {
		fail(403, "owner role is protected")
	}
	if !validName(b.Name, 80) {
		fail(400, "invalid role name")
	}
	for k := range b.Permissions {
		if !contains(permissions, k) {
			fail(400, "unknown permission: "+k)
		}
	}
	encoded := jsonString(b.Permissions)
	if !a.canGrant(u, encoded) {
		fail(403, "cannot grant permissions you do not have")
	}
	for k, v := range b.Limits {
		if v < 0 || !contains([]string{"text", "caption", "image", "video", "voice", "music", "document", "avatar", "story_daily", "edit_group_hours", "edit_private_hours"}, k) {
			fail(400, "invalid role limit")
		}
	}
	role := Role{ID: rid, Name: b.Name, Permissions: encoded, Limits: jsonString(b.Limits)}
	if rid == 0 {
		check(a.DB.Create(&role).Error)
	} else {
		var old Role
		if a.DB.First(&old, rid).Error != nil {
			fail(404, "role not found")
		}
		if !a.canGrant(u, old.Permissions) {
			fail(403, "cannot edit this role")
		}
		check(a.DB.Save(&role).Error)
	}
	a.audit(u, "role.update", role.ID)
	respond(w, 200, role)
}
func (a *App) deleteRole(w http.ResponseWriter, r *http.Request, u User) {
	a.require(u, "admin.roles")
	rid := id(r)
	if rid <= 2 {
		fail(403, "owner and registration roles are protected")
	}
	var role Role
	if a.DB.First(&role, rid).Error != nil {
		fail(404, "role not found")
	}
	if !a.canGrant(u, role.Permissions) {
		fail(403, "cannot delete this role")
	}
	check(a.DB.Transaction(func(tx *gorm.DB) error {
		var guard Setting
		if e := tx.Clauses(clause.Locking{Strength: "UPDATE"}).First(&guard, 1).Error; e != nil {
			return e
		}
		var n int64
		if e := tx.Model(&User{}).Where("role_id = ?", rid).Count(&n).Error; e != nil {
			return e
		}
		if n > 0 {
			return APIError{409, "reassign users before deleting this role"}
		}
		return tx.Delete(&role).Error
	}))
	a.audit(u, "role.delete", rid)
	respond(w, 200, map[string]bool{"ok": true})
}
func (a *App) settings(w http.ResponseWriter, r *http.Request, u User) {
	a.require(u, "admin.settings")
	var l Limits
	decode(r, &l)
	if l.Text < 1 || l.Text > 32000 || l.Caption < 0 || l.Caption > 8000 || l.RetentionDays < 0 || l.RetentionDays > 36500 || !contains([]string{"messages", "files", "both"}, l.RetentionMode) {
		fail(400, "invalid limits or retention policy")
	}
	for _, kind := range []string{"image", "video", "voice", "music", "document", "avatar"} {
		n, ok := l.Upload[kind]
		max := int64(512 << 20)
		if kind == "avatar" || kind == "image" {
			max = 32 << 20
		}
		if !ok || n < 0 || n > max {
			fail(400, "missing or invalid upload limit: "+kind)
		}
	}
	check(a.DB.Model(&Setting{}).Where("id = ?", 1).Update("value", jsonString(l)).Error)
	a.audit(u, "settings.update", 1)
	respond(w, 200, l)
}
func (a *App) reports(w http.ResponseWriter, r *http.Request, u User) {
	a.require(u, "admin.reports")
	var xs []Report
	q := a.DB.Order("id DESC").Limit(limit(r))
	if v := cursor(r, "before"); v > 0 {
		q = q.Where("id < ?", v)
	}
	check(q.Find(&xs).Error)
	out := []any{}
	for i := range xs {
		rep := xs[i]
		rep.Reason = a.unseal(rep.Reason)
		if rep.Category == "" {
			rep.Category = "other"
		}
		item := map[string]any{
			"id": rep.ID, "user_id": rep.UserID, "target_type": rep.TargetType,
			"target_id": rep.TargetID, "category": rep.Category, "reason": rep.Reason,
			"closed": rep.Closed, "status": rep.Status, "created_at": rep.CreatedAt,
		}
		var reporter User
		if a.DB.First(&reporter, rep.UserID).Error == nil {
			item["reporter"] = reporter
		}
		var detail map[string]any
		if rep.Snapshot != "" {
			_ = json.Unmarshal([]byte(a.unseal(rep.Snapshot)), &detail)
		}
		if detail == nil {
			// Legacy reports have no snapshot: build the detail live so the
			// admin still sees the content, media and target user.
			detail = map[string]any{"target_type": rep.TargetType, "target_id": rep.TargetID}
			switch rep.TargetType {
			case "message":
				var m Message
				if a.DB.First(&m, rep.TargetID).Error == nil {
					detail["message"] = a.messageView(m, u)
					var c Conversation
					if a.DB.First(&c, m.ConversationID).Error == nil {
						detail["conversation"] = c
					}
					var sender User
					if a.DB.First(&sender, m.SenderID).Error == nil {
						detail["target_user"] = sender
					}
				}
			case "user":
				var p User
				if a.DB.First(&p, rep.TargetID).Error == nil {
					detail["target_user"] = p
				}
			case "conversation":
				var c Conversation
				if a.DB.First(&c, rep.TargetID).Error == nil {
					detail["conversation"] = c
					var owner User
					if a.DB.First(&owner, c.OwnerID).Error == nil {
						detail["target_user"] = owner
					}
				}
			}
		}
		item["detail"] = detail
		out = append(out, item)
	}
	respond(w, 200, out)
}
func (a *App) applyReport(rep Report, status string) {
	if status == "approved" {
		if rep.TargetType == "message" {
			a.DB.Delete(&Message{}, "id = ?", rep.TargetID)
		} else if rep.TargetType == "user" {
			a.DB.Model(&User{}).Where("id = ?", rep.TargetID).Update("banned", true)
			a.DB.Delete(&Session{}, "user_id = ?", rep.TargetID)
		}
	}
	a.DB.Model(&Report{}).Where("id = ?", rep.ID).Updates(map[string]any{"closed": true, "status": status})
}
func (a *App) closeReport(w http.ResponseWriter, r *http.Request, u User) {
	a.require(u, "admin.reports")
	var b struct {
		Closed bool
		Status string
	}
	decode(r, &b)
	if b.Status == "approved" || b.Status == "rejected" {
		var rep Report
		check(a.DB.First(&rep, id(r)).Error)
		a.applyReport(rep, b.Status)
	} else {
		check(a.DB.Model(&Report{}).Where("id = ?", id(r)).Update("closed", b.Closed).Error)
	}
	a.audit(u, "report.update", id(r))
	respond(w, 200, map[string]bool{"ok": true})
}
func (a *App) bulkReports(w http.ResponseWriter, r *http.Request, u User) {
	a.require(u, "admin.reports")
	var b struct {
		Status string
		All    bool
		IDs    []uint64
	}
	decode(r, &b)
	if b.Status != "approved" && b.Status != "rejected" {
		fail(400, "invalid status")
	}
	var reps []Report
	q := a.DB.Where("closed = ?", false)
	if !b.All {
		q = q.Where("id IN ?", b.IDs)
	}
	check(q.Find(&reps).Error)
	for _, rep := range reps {
		a.applyReport(rep, b.Status)
	}
	a.audit(u, "report.bulk."+b.Status, uint64(len(reps)))
	respond(w, 200, map[string]any{"ok": true, "count": len(reps)})
}
// deleteReport permanently removes one report (no action on its target).
func (a *App) deleteReport(w http.ResponseWriter, r *http.Request, u User) {
	a.require(u, "admin.reports")
	res := a.DB.Delete(&Report{}, "id = ?", id(r))
	check(res.Error)
	if res.RowsAffected == 0 {
		fail(404, "report not found")
	}
	a.audit(u, "report.delete", id(r))
	respond(w, 200, map[string]bool{"ok": true})
}

// clearReports permanently removes every report (cleanup), without acting
// on any reported message or user.
func (a *App) clearReports(w http.ResponseWriter, r *http.Request, u User) {
	a.require(u, "admin.reports")
	var count int64
	check(a.DB.Model(&Report{}).Count(&count).Error)
	check(a.DB.Where("1 = 1").Delete(&Report{}).Error)
	a.audit(u, "report.clear", uint64(count))
	respond(w, 200, map[string]any{"ok": true, "count": count})
}

// adminConversationSearch finds groups/channels by title, slug or id so the
// admin explore tab can search first and then edit badge/explore.
func (a *App) adminConversationSearch(w http.ResponseWriter, r *http.Request, u User) {
	if !a.allowed(u, "admin.explore") && !a.allowed(u, "admin.settings") {
		fail(403, "permission denied: admin.explore")
	}
	q := strings.ToLower(strings.TrimSpace(r.URL.Query().Get("q")))
	query := a.DB.Where("kind <> ?", "direct").Order("id DESC").Limit(limit(r))
	if q != "" {
		like := "%" + q + "%"
		if n, e := strconv.ParseUint(q, 10, 64); e == nil {
			query = query.Where("LOWER(title) LIKE ? OR slug LIKE ? OR id = ?", like, like, n)
		} else {
			query = query.Where("LOWER(title) LIKE ? OR slug LIKE ?", like, like)
		}
	}
	var cs []Conversation
	check(query.Find(&cs).Error)
	respond(w, 200, cs)
}
func (a *App) adminConversation(w http.ResponseWriter, r *http.Request, u User) {
	a.require(u, "admin.explore")
	var c Conversation
	if a.DB.First(&c, id(r)).Error != nil || c.Kind == "direct" {
		fail(404, "group or channel not found")
	}
	var b struct {
		Explore *bool
		Badge   *string
	}
	decode(r, &b)
	if b.Explore != nil {
		if *b.Explore && c.Visibility != "public" {
			fail(400, "private conversations cannot appear in explore")
		}
		c.Explore = *b.Explore
	}
	if b.Badge != nil {
		if !validBadge(*b.Badge) {
			fail(400, "invalid badge")
		}
		c.Badge = *b.Badge
	}
	check(a.DB.Save(&c).Error)
	a.audit(u, "conversation.moderate", c.ID)
	respond(w, 200, c)
}

// Transfer is intentionally owner-only and separate from administrator grants.
func (a *App) transfer(w http.ResponseWriter, r *http.Request, u User) {
	c, _ := a.member(u, id(r))
	if c.Kind == "direct" || c.OwnerID != u.ID {
		fail(403, "owner required")
	}
	var b struct {
		UserID uint64 `json:"user_id"`
	}
	decode(r, &b)
	var member Member
	if a.DB.Where("conversation_id = ? AND user_id = ?", c.ID, b.UserID).First(&member).Error != nil {
		fail(400, "new owner must already be a member")
	}
	check(a.DB.Model(&c).Update("owner_id", b.UserID).Error)
	respond(w, 200, map[string]bool{"ok": true})
}

func (a *App) forcedChannel(w http.ResponseWriter, r *http.Request, u User) {
	a.require(u, "admin.settings")
	cid := forcedChannelID(a.DB)
	var c *Conversation
	if cid > 0 {
		var found Conversation
		if a.DB.Where("id = ? AND kind = ?", cid, "channel").First(&found).Error == nil {
			c = &found
		}
	}
	respond(w, 200, map[string]any{"conversation_id": cid, "conversation": c})
}
func (a *App) setForcedChannel(w http.ResponseWriter, r *http.Request, u User) {
	a.require(u, "admin.settings")
	var b struct {
		ConversationID uint64 `json:"conversation_id"`
	}
	decode(r, &b)
	if b.ConversationID > 0 {
		var c Conversation
		if a.DB.Where("id = ? AND kind = ?", b.ConversationID, "channel").First(&c).Error != nil {
			fail(400, "forced channel must be a channel")
		}
	}
	check(a.DB.Clauses(clause.OnConflict{Columns: []clause.Column{{Name: "id"}}, DoUpdates: clause.AssignmentColumns([]string{"value"})}).Create(&Setting{ID: 2, Value: jsonString(map[string]uint64{"conversation_id": b.ConversationID})}).Error)
	a.audit(u, "forced_channel.update", b.ConversationID)
	a.forcedChannel(w, r, u)
}
