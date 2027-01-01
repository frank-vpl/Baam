package app

import (
	"context"
	"crypto/aes"
	"crypto/cipher"
	"crypto/rand"
	"crypto/sha256"
	"crypto/subtle"
	"encoding/base64"
	"encoding/hex"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"log/slog"
	"net"
	"net/http"
	"net/mail"
	"os"
	"path/filepath"
	"regexp"
	"strconv"
	"strings"
	"sync"
	"time"
	"unicode/utf8"

	"golang.org/x/crypto/argon2"
	"gorm.io/driver/mysql"
	"gorm.io/driver/postgres"
	"gorm.io/gorm"
	"gorm.io/gorm/clause"
	"gorm.io/gorm/logger"
)

type Config struct {
	Driver, DSN, Address, Storage, Key, FirebaseFile, FirebaseProject string
	TrustedProxy                                                      bool
	WebOrigins                                                        string
}

func Env() Config {
	return Config{Driver: env("DB_DRIVER", "postgres"), DSN: os.Getenv("DB_DSN"), Address: env("LISTEN", "127.0.0.1:8080"), Storage: env("STORAGE_DIR", "./data"), Key: os.Getenv("MASTER_KEY"), FirebaseFile: os.Getenv("FIREBASE_CREDENTIALS"), FirebaseProject: os.Getenv("FIREBASE_PROJECT"), TrustedProxy: os.Getenv("TRUST_PROXY") == "true", WebOrigins: os.Getenv("WEB_ORIGINS")}
}
func env(k, v string) string {
	if x := os.Getenv(k); x != "" {
		return x
	}
	return v
}

type Limits struct {
	Text             int              `json:"text"`
	Caption          int              `json:"caption"`
	Upload           map[string]int64 `json:"upload"`
	RetentionDays    int              `json:"retention_days"`
	RetentionMode    string           `json:"retention_mode"`
	StoryDaily       int              `json:"story_daily"`
	EditGroupHours   int              `json:"edit_group_hours"`
	EditPrivateHours int              `json:"edit_private_hours"`
}

func defaults() Limits {
	return Limits{Text: 4096, Caption: 1024, Upload: map[string]int64{"image": 10 << 20, "video": 100 << 20, "voice": 20 << 20, "music": 40 << 20, "document": 100 << 20, "avatar": 8 << 20}, RetentionMode: "both", StoryDaily: 20, EditGroupHours: 48, EditPrivateHours: 24}
}

var permissions = []string{"chat.send", "chat.image", "chat.video", "chat.voice", "chat.music", "chat.document", "chat.location", "chat.create_group", "chat.create_channel", "story.create", "admin.users", "admin.roles", "admin.settings", "admin.retention", "admin.reports", "admin.explore"}
var chatPermissions = []string{"post", "edit_info", "invite", "manage_admins", "delete_messages", "pin", "poll", "remove_members"}
var usernameRE = regexp.MustCompile(`^[a-z][a-z0-9_]{2,31}$`)
var errForbidden = errors.New("access denied")

type APIError struct {
	Status  int
	Message string
}

func fail(s int, m string) { panic(APIError{s, m}) }
func check(e error) {
	if e != nil {
		panic(e)
	}
}
func must[T any](v T, e error) T { check(e); return v }
func jsonString(v any) string    { return string(must(json.Marshal(v))) }
func perms(s string) map[string]bool {
	v := map[string]bool{}
	_ = json.Unmarshal([]byte(s), &v)
	return v
}
func contains(xs []string, s string) bool {
	for _, v := range xs {
		if v == s {
			return true
		}
	}
	return false
}
func validName(s string, n int) bool {
	return strings.TrimSpace(s) != "" && utf8.RuneCountInString(s) <= n
}
func normalizeIdentity(s string) string {
	return strings.ToLower(strings.TrimSpace(strings.TrimLeft(strings.TrimSpace(s), "@")))
}
func validEmail(s string) bool {
	v, e := mail.ParseAddress(s)
	return e == nil && v.Address == s && len(s) <= 190 && !strings.ContainsAny(s, "\r\n")
}
func validBadge(s string) bool { return contains([]string{"", "blue", "yellow", "pink", "red"}, s) }
func randomToken(n int) string {
	b := make([]byte, n)
	_, e := rand.Read(b)
	check(e)
	return base64.RawURLEncoding.EncodeToString(b)
}
func tokenHash(s string) string { b := sha256.Sum256([]byte(s)); return hex.EncodeToString(b[:]) }
func hashPassword(p string) string {
	salt := make([]byte, 16)
	_, e := rand.Read(salt)
	check(e)
	key := argon2.IDKey([]byte(p), salt, 3, 64*1024, 2, 32)
	return base64.RawStdEncoding.EncodeToString(salt) + "." + base64.RawStdEncoding.EncodeToString(key)
}
func passwordOK(hash, p string) bool {
	parts := strings.Split(hash, ".")
	if len(parts) != 2 {
		return false
	}
	salt, e := base64.RawStdEncoding.DecodeString(parts[0])
	if e != nil || len(salt) != 16 {
		return false
	}
	want, e := base64.RawStdEncoding.DecodeString(parts[1])
	if e != nil || len(want) != 32 {
		return false
	}
	got := argon2.IDKey([]byte(p), salt, 3, 64*1024, 2, 32)
	return subtle.ConstantTimeCompare(want, got) == 1
}
func validPassword(s string) bool { return utf8.RuneCountInString(s) >= 10 && len(s) <= 256 }

type App struct {
	DB          *gorm.DB
	Config      Config
	cipher      cipher.AEAD
	Hub         *Hub
	rateMu      sync.Mutex
	rates       map[string]*rateEntry
	uploads     chan struct{}
	uploadMu    sync.Mutex
	cancelled   map[string]time.Time
	authSlots   chan struct{}
	retentionMu sync.Mutex
}
type rateEntry struct {
	Start time.Time
	Count int
}

func Open(c Config) (*App, error) {
	var d gorm.Dialector
	switch c.Driver {
	case "postgres":
		d = postgres.Open(c.DSN)
	case "mariadb":
		d = mysql.Open(c.DSN)
	default:
		return nil, errors.New("DB_DRIVER must be postgres or mariadb")
	}
	db, e := gorm.Open(d, &gorm.Config{TranslateError: true, Logger: logger.Default.LogMode(logger.Silent), DisableForeignKeyConstraintWhenMigrating: true})
	if e != nil {
		return nil, e
	}
	sql, e := db.DB()
	if e != nil {
		return nil, e
	}
	sql.SetMaxOpenConns(50)
	sql.SetMaxIdleConns(10)
	sql.SetConnMaxLifetime(30 * time.Minute)
	return New(db, c)
}
func New(db *gorm.DB, c Config) (*App, error) {
	key, e := base64.StdEncoding.DecodeString(c.Key)
	if e != nil || len(key) != 32 {
		return nil, errors.New("MASTER_KEY must be 32 random bytes, base64 encoded")
	}
	block, e := aes.NewCipher(key)
	if e != nil {
		return nil, e
	}
	aead, e := cipher.NewGCM(block)
	if e != nil {
		return nil, e
	}
	if e = os.MkdirAll(c.Storage, 0700); e != nil {
		return nil, e
	}
	abs, e := filepath.Abs(c.Storage)
	if e != nil {
		return nil, e
	}
	c.Storage = abs
	a := &App{DB: db, Config: c, cipher: aead, Hub: NewHub(), rates: map[string]*rateEntry{}, uploads: make(chan struct{}, 4), cancelled: map[string]time.Time{}, authSlots: make(chan struct{}, 4)}
	return a, nil
}
func (a *App) Migrate() error {
	migration := a.DB
	if a.DB.Dialector.Name() == "mysql" {
		migration = migration.Set("gorm:table_options", "ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci")
	}
	if e := migration.AutoMigrate(&User{}, &Role{}, &Session{}, &Conversation{}, &Member{}, &Invitation{}, &Message{}, &Attachment{}, &Hidden{}, &Pin{}, &Reaction{}, &Media{}, &Poll{}, &Vote{}, &Contact{}, &Block{}, &Story{}, &StoryView{}, &MessageView{}, &Report{}, &Setting{}, &Notification{}, &Device{}, &Audit{}, &ForcedMembership{}, &ReactionNotification{}, &IdentityName{}, &ConversationBan{}); e != nil {
		return e
	}
	if e := a.DB.Transaction(func(tx *gorm.DB) error {
		if e := tx.Clauses(clause.OnConflict{DoNothing: true}).Create(&Role{ID: 1, Name: "owner", Permissions: `{"*":true}`, Limits: "{}"}).Error; e != nil {
			return e
		}
		p := map[string]bool{}
		for _, s := range permissions {
			if !strings.HasPrefix(s, "admin.") {
				p[s] = true
			}
		}
		if e := tx.Clauses(clause.OnConflict{DoNothing: true}).Create(&Role{ID: 2, Name: "member", Permissions: jsonString(p), Limits: "{}"}).Error; e != nil {
			return e
		}
		if e := tx.Clauses(clause.OnConflict{DoNothing: true}).Create(&Setting{ID: 1, Value: jsonString(defaults())}).Error; e != nil {
			return e
		}
		if e := tx.Clauses(clause.OnConflict{DoNothing: true}).Create(&Setting{ID: 2, Value: `{"conversation_id":0}`}).Error; e != nil {
			return e
		}
		// Backfill the chat-list activity key for conversations that
		// predate the column (new sends maintain it transactionally).
		if e := tx.Exec("UPDATE conversations SET last_message_id = COALESCE((SELECT MAX(messages.id) FROM messages WHERE messages.conversation_id = conversations.id), 0) WHERE last_message_id = 0").Error; e != nil {
			return e
		}
		// Move the legacy single forced channel (setting 2) into the
		// forced_memberships table, then clear the setting so a later
		// cancel is not resurrected on the next startup.
		if cid := forcedChannelID(tx); cid > 0 {
			var c Conversation
			if tx.Where("id = ? AND kind IN ?", cid, []string{"group", "channel"}).First(&c).Error == nil {
				if e := tx.Clauses(clause.OnConflict{DoNothing: true}).Create(&ForcedMembership{ConversationID: cid}).Error; e != nil {
					return e
				}
			}
			if e := tx.Model(&Setting{}).Where("id = ?", 2).Update("value", `{"conversation_id":0}`).Error; e != nil {
				return e
			}
		}
		if e := backfillIdentityNames(tx); e != nil {
			return e
		}
		if tx.Dialector.Name() == "postgres" {
			return tx.Exec("SELECT setval(pg_get_serial_sequence('roles','id'), GREATEST((SELECT COALESCE(MAX(id),2) FROM roles),2), true)").Error
		}
		return nil
	}); e != nil {
		return e
	}
	// Startup cleanup of dead direct chats (both sides deleted, or
	// orphaned with no messages). The hourly sweep repeats it. A
	// cleanup failure must not block startup.
	if _, e := a.cleanupDeadDirectChats(); e != nil {
		slog.Error("dead direct chat cleanup failed", "error", e.Error())
	}
	return nil
}
func (a *App) CreateAdmin(email, username, name, password string) error {
	email = normalizeIdentity(email)
	username = normalizeIdentity(username)
	if !validEmail(email) || !usernameRE.MatchString(username) || !validName(name, 100) || !validPassword(password) {
		return errors.New("invalid email/username/name or password shorter than 10 characters")
	}
	return a.DB.Transaction(func(tx *gorm.DB) error {
		if identityTaken(tx, username, "user", 0) {
			return APIError{409, "username or slug already in use"}
		}
		u := User{Email: email, Username: username, Name: name, Password: hashPassword(password), RoleID: 1, AllowInvites: true}
		if e := tx.Create(&u).Error; e != nil {
			return e
		}
		return claimIdentity(tx, username, "user", u.ID)
	})
}

// identityTaken reports whether a public name is used by any account
// username or group/channel slug (case-insensitive), excluding one
// owner. It also sees legacy duplicates that predate reservations.
func identityTaken(tx *gorm.DB, name, excludeKind string, excludeRef uint64) bool {
	name = normalizeIdentity(name)
	if name == "" {
		return false
	}
	var n int64
	q := tx.Model(&User{}).Where("LOWER(username) = ?", name)
	if excludeKind == "user" && excludeRef > 0 {
		q = q.Where("id <> ?", excludeRef)
	}
	if q.Count(&n).Error == nil && n > 0 {
		return true
	}
	q = tx.Model(&Conversation{}).Where("slug IS NOT NULL AND LOWER(slug) = ?", name)
	if excludeKind == "conversation" && excludeRef > 0 {
		q = q.Where("id <> ?", excludeRef)
	}
	if q.Count(&n).Error == nil && n > 0 {
		return true
	}
	q = tx.Model(&IdentityName{}).Where("name = ?", name)
	if excludeRef > 0 {
		q = q.Where("NOT (kind = ? AND ref_id = ?)", excludeKind, excludeRef)
	}
	return q.Count(&n).Error == nil && n > 0
}

// claimIdentity reserves a name in the shared namespace. Call inside
// the transaction that creates the user/conversation; a duplicate
// claim rolls the whole creation back.
func claimIdentity(tx *gorm.DB, name, kind string, refID uint64) error {
	name = normalizeIdentity(name)
	if name == "" {
		return nil
	}
	if e := tx.Create(&IdentityName{Name: name, Kind: kind, RefID: refID}).Error; e != nil {
		if errors.Is(e, gorm.ErrDuplicatedKey) {
			return APIError{409, "username or slug already in use"}
		}
		return e
	}
	return nil
}

// renameIdentity moves a reservation to a new name (or releases it
// when newName is empty), rejecting names taken in any namespace.
func renameIdentity(tx *gorm.DB, oldName, newName, kind string, refID uint64) error {
	oldName, newName = normalizeIdentity(oldName), normalizeIdentity(newName)
	if oldName == newName {
		return nil
	}
	if newName != "" {
		if identityTaken(tx, newName, kind, refID) {
			return APIError{409, "username or slug already in use"}
		}
		if e := claimIdentity(tx, newName, kind, refID); e != nil {
			return e
		}
	}
	if oldName != "" {
		return tx.Delete(&IdentityName{}, "name = ? AND kind = ? AND ref_id = ?", oldName, kind, refID).Error
	}
	return nil
}

// backfillIdentityNames reserves existing usernames/slugs the first
// time the reservation table is seen empty. Pre-existing duplicates
// across namespaces are left untouched (both entities keep working);
// the first claim wins, the collision is logged, and identityTaken
// blocks any new use of the name.
func backfillIdentityNames(tx *gorm.DB) error {
	var existing int64
	if e := tx.Model(&IdentityName{}).Count(&existing).Error; e != nil {
		return e
	}
	if existing > 0 {
		return nil
	}
	seen := map[string]bool{}
	duplicates := 0
	claim := func(name, kind string, refID uint64) error {
		name = normalizeIdentity(name)
		if name == "" {
			return nil
		}
		if seen[name] {
			duplicates++
			return nil
		}
		seen[name] = true
		return tx.Clauses(clause.OnConflict{DoNothing: true}).
			Create(&IdentityName{Name: name, Kind: kind, RefID: refID}).Error
	}
	var users []struct {
		ID       uint64
		Username string
	}
	if e := tx.Model(&User{}).Select("id, username").Order("id ASC").Scan(&users).Error; e != nil {
		return e
	}
	for _, u := range users {
		if e := claim(u.Username, "user", u.ID); e != nil {
			return e
		}
	}
	var convs []struct {
		ID   uint64
		Slug *string
	}
	if e := tx.Model(&Conversation{}).Select("id, slug").Where("slug IS NOT NULL").Order("id ASC").Scan(&convs).Error; e != nil {
		return e
	}
	for _, c := range convs {
		if c.Slug != nil {
			if e := claim(*c.Slug, "conversation", c.ID); e != nil {
				return e
			}
		}
	}
	if duplicates > 0 {
		slog.Warn("duplicate public names across users/groups/channels kept as-is; new uses are blocked", "duplicates", duplicates)
	}
	return nil
}
func (a *App) seal(s string) string {
	n := make([]byte, a.cipher.NonceSize())
	_, e := rand.Read(n)
	check(e)
	return base64.StdEncoding.EncodeToString(a.cipher.Seal(n, n, []byte(s), []byte("baam:text:v1")))
}
func (a *App) unseal(s string) string {
	if s == "" {
		return ""
	}
	b, e := base64.StdEncoding.DecodeString(s)
	check(e)
	n := a.cipher.NonceSize()
	if len(b) < n {
		panic(errors.New("invalid encrypted data"))
	}
	return string(must(a.cipher.Open(nil, b[:n], b[n:], []byte("baam:text:v1"))))
}
func (a *App) limit() Limits {
	var s Setting
	check(a.DB.First(&s, 1).Error)
	var l Limits
	check(json.Unmarshal([]byte(s.Value), &l))
	return l
}
func (a *App) userRole(u User) Role {
	var role Role
	check(a.DB.First(&role, u.RoleID).Error)
	return role
}
func (a *App) allowed(u User, p string) bool {
	r := a.userRole(u)
	v := perms(r.Permissions)
	return v["*"] || v[p]
}
func (a *App) require(u User, p string) {
	if !a.allowed(u, p) {
		fail(403, "permission denied: "+p)
	}
}
func (a *App) limitsFor(u User) Limits {
	l := a.limit()
	r := a.userRole(u)
	var v map[string]int64
	_ = json.Unmarshal([]byte(r.Limits), &v)
	if n, ok := v["text"]; ok && n < int64(l.Text) {
		l.Text = int(n)
	}
	if n, ok := v["caption"]; ok && n < int64(l.Caption) {
		l.Caption = int(n)
	}
	if n, ok := v["story_daily"]; ok {
		l.StoryDaily = int(n)
	}
	if n, ok := v["edit_group_hours"]; ok {
		l.EditGroupHours = int(n)
	}
	if n, ok := v["edit_private_hours"]; ok {
		l.EditPrivateHours = int(n)
	}
	if l.EditGroupHours == 0 && v["edit_group_hours"] != 0 {
		l.EditGroupHours = 48
	}
	if l.EditPrivateHours == 0 && v["edit_private_hours"] != 0 {
		l.EditPrivateHours = 24
	}
	for k, n := range l.Upload {
		if x, ok := v[k]; ok && x < n {
			l.Upload[k] = x
		}
	}
	return l
}
func (a *App) rate(key string, n int, d time.Duration) bool {
	a.rateMu.Lock()
	defer a.rateMu.Unlock()
	now := time.Now()
	if len(a.rates) > 10000 {
		for k, v := range a.rates {
			if now.Sub(v.Start) > 10*time.Minute {
				delete(a.rates, k)
			}
		}
		if len(a.rates) > 20000 {
			return false
		}
	}
	v := a.rates[key]
	if v == nil || now.Sub(v.Start) > d {
		a.rates[key] = &rateEntry{Start: now, Count: 1}
		return true
	}
	v.Count++
	return v.Count <= n
}
func (a *App) ip(r *http.Request) string {
	host, _, _ := net.SplitHostPort(r.RemoteAddr)
	if a.Config.TrustedProxy && net.ParseIP(host) != nil && net.ParseIP(host).IsLoopback() {
		if ip := net.ParseIP(r.Header.Get("X-Real-IP")); ip != nil {
			return ip.String()
		}
	}
	return host
}
func parseID(s string) uint64 {
	v, e := strconv.ParseUint(s, 10, 64)
	if e != nil || v == 0 {
		fail(400, "invalid id")
	}
	return v
}
func id(r *http.Request) uint64 { return parseID(r.PathValue("id")) }
func limit(r *http.Request) int {
	n, _ := strconv.Atoi(r.URL.Query().Get("limit"))
	if n < 1 {
		n = 30
	}
	if n > 100 {
		n = 100
	}
	return n
}
func cursor(r *http.Request, key string) uint64 {
	s := r.URL.Query().Get(key)
	if s == "" || s == "0" {
		return 0
	}
	return parseID(s)
}
func decode(r *http.Request, v any) {
	d := json.NewDecoder(http.MaxBytesReader(nil, r.Body, 128<<10))
	d.DisallowUnknownFields()
	if e := d.Decode(v); e != nil {
		fail(400, "invalid JSON: "+e.Error())
	}
	if e := d.Decode(new(any)); e != io.EOF {
		fail(400, "one JSON object required")
	}
}
func respond(w http.ResponseWriter, status int, v any) {
	w.Header().Set("Content-Type", "application/json; charset=utf-8")
	w.WriteHeader(status)
	_ = json.NewEncoder(w).Encode(v)
}
func publicUser(u User) User {
	u.Email = ""
	u.Online = u.LastSeenAt != nil && time.Since(*u.LastSeenAt) < 90*time.Second
	return u
}
func (a *App) touchPresence(uid uint64) {
	now := time.Now()
	a.DB.Model(&User{}).Where("id = ? AND (last_seen_at IS NULL OR last_seen_at < ?)", uid, now.Add(-30*time.Second)).
		Update("last_seen_at", now)
}
func (a *App) authenticate(r *http.Request) User {
	token := strings.TrimPrefix(r.Header.Get("Authorization"), "Bearer ")
	if token == "" || token == r.Header.Get("Authorization") {
		fail(401, "authentication required")
	}
	var s Session
	if a.DB.Where("id = ? AND expires_at > ?", tokenHash(token), time.Now()).First(&s).Error != nil {
		fail(401, "session expired")
	}
	var u User
	if a.DB.First(&u, s.UserID).Error != nil || u.Banned {
		fail(401, "account unavailable")
	}
	a.touchPresence(u.ID)
	return u
}
// bannedConversationIDs selects the group/channel ids uid is banned
// from, for NOT IN filters that hide them (explore, search, chat
// list, invitations, notifications).
func bannedConversationIDs(db *gorm.DB, uid uint64) *gorm.DB {
	return db.Model(&ConversationBan{}).Select("conversation_id").Where("user_id = ?", uid)
}

// conversationBanned reports whether uid is on cid's ban list.
func (a *App) conversationBanned(cid, uid uint64) bool {
	var n int64
	check(a.DB.Model(&ConversationBan{}).Where("conversation_id = ? AND user_id = ?", cid, uid).Count(&n).Error)
	return n > 0
}

func (a *App) member(u User, cid uint64) (Conversation, Member) {
	var c Conversation
	var m Member
	// A banned user is treated as a non-member even if a member row
	// somehow survives (race or manual edit): details, history and
	// sending all hide behind the same 404 as a missing conversation.
	if a.DB.First(&c, cid).Error != nil || a.DB.Where("conversation_id = ? AND user_id = ? AND NOT EXISTS (?)", cid, u.ID,
		a.DB.Model(&ConversationBan{}).Select("1").Where("conversation_bans.conversation_id = ? AND conversation_bans.user_id = ?", cid, u.ID)).First(&m).Error != nil {
		fail(404, "conversation not found")
	}
	return c, m
}
func (a *App) chatPermission(u User, c Conversation, m Member, p string) {
	if c.OwnerID != u.ID && !perms(m.Permissions)[p] {
		fail(403, "chat permission denied: "+p)
	}
}
func (a *App) lookup(identity string) User {
	var u User
	s := normalizeIdentity(identity)
	if a.DB.Where("LOWER(username) = ? OR LOWER(email) = ?", s, s).First(&u).Error != nil || u.Banned {
		fail(404, "user not found")
	}
	return u
}
func (a *App) blocked(x, y uint64) bool {
	var n int64
	check(a.DB.Model(&Block{}).Where("(owner_id = ? AND user_id = ?) OR (owner_id = ? AND user_id = ?)", x, y, y, x).Count(&n).Error)
	return n > 0
}
func (a *App) audit(u User, action string, target uint64) {
	check(a.DB.Create(&Audit{ActorID: u.ID, Action: action, TargetID: target}).Error)
}
func (a *App) wrap(auth bool, h func(http.ResponseWriter, *http.Request, User)) http.HandlerFunc {
	return func(w http.ResponseWriter, r *http.Request) {
		defer func() {
			if v := recover(); v != nil {
				switch x := v.(type) {
				case APIError:
					respond(w, x.Status, map[string]any{"error": x.Message})
				case error:
					if errors.Is(x, gorm.ErrDuplicatedKey) {
						respond(w, 409, map[string]string{"error": "value already in use"})
					} else if errors.Is(x, gorm.ErrRecordNotFound) {
						respond(w, 404, map[string]string{"error": "not found"})
					} else {
						slog.Error("request failed", "path", r.URL.Path, "error", x.Error())
						respond(w, 500, map[string]string{"error": "internal server error"})
					}
				default:
					slog.Error("request failed", "path", r.URL.Path, "error", fmt.Sprint(v))
					respond(w, 500, map[string]string{"error": "internal server error"})
				}
			}
		}()
		w.Header().Set("X-Content-Type-Options", "nosniff")
		w.Header().Set("Cache-Control", "no-store")
		if !a.rate("ip:"+a.ip(r), 600, time.Minute) {
			fail(429, "too many requests")
		}
		var u User
		if auth {
			u = a.authenticate(r)
		}
		h(w, r, u)
	}
}
func (a *App) Run(ctx context.Context) error {
	srv := &http.Server{Addr: a.Config.Address, Handler: a.Handler(), ReadHeaderTimeout: 10 * time.Second, IdleTimeout: 90 * time.Second, MaxHeaderBytes: 16 << 10}
	go a.Background(ctx)
	go func() {
		<-ctx.Done()
		stop, cancel := context.WithTimeout(context.Background(), 15*time.Second)
		defer cancel()
		_ = srv.Shutdown(stop)
		a.Hub.Close()
	}()
	slog.Info("listening", "address", a.Config.Address)
	e := srv.ListenAndServe()
	if e == http.ErrServerClosed {
		return nil
	}
	return e
}
