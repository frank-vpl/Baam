package app

import "time"

type User struct {
	ID           uint64     `json:"id"`
	Email        string     `gorm:"size:190;uniqueIndex" json:"email,omitempty"`
	Username     string     `gorm:"size:32;uniqueIndex" json:"username"`
	Name         string     `gorm:"size:100" json:"name"`
	Password     string     `gorm:"type:text" json:"-"`
	RoleID       uint64     `json:"role_id"`
	AvatarID     *uint64    `json:"avatar_id"`
	Badge        string     `gorm:"size:12" json:"badge"`
	Bio          string     `gorm:"size:200" json:"bio"`
	Banned       bool       `json:"banned"`
	AllowInvites bool       `json:"allow_invites"`
	CreatedAt    time.Time  `json:"created_at"`
	LastSeenAt   *time.Time `json:"last_seen_at,omitempty"`
	Online       bool       `gorm:"-" json:"online"`
}

// IdentityName reserves one public name across ALL namespaces: user
// usernames and group/channel slugs share it, so the same @name can
// never be both an account and a group/channel. Name is stored
// lower-cased; the primary key makes claims race-safe.
type IdentityName struct {
	Name      string    `gorm:"size:32;primaryKey" json:"name"`
	Kind      string    `gorm:"size:12" json:"kind"` // user | conversation
	RefID     uint64    `json:"ref_id"`
	CreatedAt time.Time `json:"created_at"`
}
type Role struct {
	ID          uint64 `json:"id"`
	Name        string `gorm:"size:80;uniqueIndex" json:"name"`
	Permissions string `gorm:"type:text" json:"permissions"`
	Limits      string `gorm:"type:text" json:"limits"`
}
type Session struct {
	ID        string    `gorm:"size:64;primaryKey"`
	UserID    uint64    `gorm:"index"`
	ExpiresAt time.Time `gorm:"index"`
	CreatedAt time.Time
}
type Conversation struct {
	ID         uint64  `json:"id"`
	Kind       string  `gorm:"size:12;index" json:"kind"`
	Visibility string  `gorm:"size:12;index" json:"visibility"`
	Title      string  `gorm:"size:100" json:"title"`
	Slug       *string `gorm:"size:32;uniqueIndex" json:"slug"`
	DirectKey  *string `gorm:"size:64;uniqueIndex" json:"-"`
	OwnerID    uint64  `json:"owner_id"`
	AvatarID   *uint64 `json:"avatar_id"`
	Badge      string  `gorm:"size:12" json:"badge"`
	Bio        string  `gorm:"size:500" json:"bio"`
	Explore    bool    `gorm:"index" json:"explore"`
	// CleanupExempt protects this group/channel's messages and files
	// from the admin retention cleanup (e.g. announcement channel).
	CleanupExempt    bool   `gorm:"index" json:"cleanup_exempt"`
	AllowedReactions string `gorm:"type:text" json:"allowed_reactions"`
	// LastMessageID is the id of the newest message ever sent here
	// (0 = no message yet). It is maintained by sendMessage and never
	// decreases, so the chat list can sort by latest activity and hide
	// never-used direct chats without aggregating the messages table.
	LastMessageID uint64    `gorm:"index" json:"last_message_id"`
	CreatedAt     time.Time `json:"created_at"`
	UpdatedAt     time.Time `json:"updated_at"`
	// CanPost is transient: whether the requesting user may post here
	// (channels are broadcast-only for plain members).
	CanPost bool `gorm:"-" json:"can_post"`
	// Transient per-requester fields for the chat list / access UI.
	MyPermissions string     `gorm:"-" json:"my_permissions"`
	UnreadCount   int64      `gorm:"-" json:"unread_count"`
	MemberCount   int64      `gorm:"-" json:"member_count"`
	LastMessage   any        `gorm:"-" json:"last_message,omitempty"`
	PeerOnline    bool       `gorm:"-" json:"peer_online"`
	PeerLastSeen  *time.Time `gorm:"-" json:"peer_last_seen_at,omitempty"`
	Pinned        bool       `gorm:"-" json:"pinned"`
	PinnedAt      *time.Time `gorm:"-" json:"pinned_at,omitempty"`
	Muted         bool       `gorm:"-" json:"muted"`
	ReadID        uint64     `gorm:"-" json:"read_id"`
	SoundMuted    bool       `gorm:"-" json:"sound_muted"`
	// Deferred marks an ephemeral direct-chat view (id 0) that is not
	// persisted yet; it becomes real on the first message sent through
	// POST /conversations/direct/messages.
	Deferred bool `gorm:"-" json:"deferred,omitempty"`
	// PeerID/PeerUsername identify the other side of a direct chat,
	// including a deferred one that has no conversation row yet.
	PeerID       uint64 `gorm:"-" json:"peer_id,omitempty"`
	PeerUsername string `gorm:"-" json:"peer_username,omitempty"`
	// Forced marks a group/channel with admin forced membership:
	// every user is a member and members cannot leave.
	Forced bool `gorm:"-" json:"forced"`
	// ReactionUnreadCount/LatestReaction summarize unseen reactions
	// to my messages in this chat (Telegram-style reaction badge).
	ReactionUnreadCount int64 `gorm:"-" json:"reaction_unread_count"`
	LatestReaction      any   `gorm:"-" json:"latest_reaction,omitempty"`
}

// ForcedMembership is one group/channel the admin marked as forced
// membership. Applying it joins every existing user; registration
// auto-joins new users; members cannot leave while the row exists.
type ForcedMembership struct {
	ConversationID uint64    `gorm:"primaryKey" json:"conversation_id"`
	CreatedBy      uint64    `json:"created_by"`
	CreatedAt      time.Time `json:"created_at"`
}
type Member struct {
	ConversationID uint64     `gorm:"primaryKey" json:"conversation_id"`
	UserID         uint64     `gorm:"primaryKey;index" json:"user_id"`
	Permissions    string     `gorm:"type:text" json:"permissions"`
	ReadID         uint64     `json:"read_id"`
	Muted          bool       `json:"muted"`
	// SoundMuted silences only the in-app chat sound for this
	// conversation (notifications still arrive); Muted silences both.
	SoundMuted     bool       `json:"sound_muted"`
	PinnedAt       *time.Time `json:"pinned_at,omitempty"`
	ClearedUpTo    uint64     `json:"cleared_up_to"`
	HiddenChat     bool       `json:"hidden_chat"`
	CreatedAt      time.Time  `json:"created_at"`
}
// ConversationBan is one user a group/channel manager removed. While
// the row exists the user cannot find the conversation (explore,
// search, details and the chat list hide it), join it (public join,
// invitation or forced membership), or message in it. Unbanning
// deletes the row; the user may then join again like anyone else.
type ConversationBan struct {
	ConversationID uint64    `gorm:"primaryKey" json:"conversation_id"`
	UserID         uint64    `gorm:"primaryKey;index" json:"user_id"`
	BannedBy       uint64    `json:"banned_by"`
	CreatedAt      time.Time `json:"created_at"`
}
type MessageView struct {
	MessageID uint64    `gorm:"primaryKey;index" json:"message_id"`
	UserID    uint64    `gorm:"primaryKey" json:"user_id"`
	CreatedAt time.Time `json:"created_at"`
}
type Invitation struct {
	ID             uint64    `json:"id"`
	ConversationID uint64    `gorm:"uniqueIndex:invite" json:"conversation_id"`
	UserID         uint64    `gorm:"uniqueIndex:invite;index" json:"user_id"`
	InviterID      uint64    `json:"inviter_id"`
	CreatedAt      time.Time `json:"created_at"`
}
type Message struct {
	ID             uint64    `gorm:"index:history,priority:2" json:"id"`
	ConversationID uint64    `gorm:"index:history,priority:1" json:"conversation_id"`
	SenderID       uint64    `gorm:"uniqueIndex:client,priority:1" json:"sender_id"`
	ClientID       string    `gorm:"size:64;uniqueIndex:client,priority:2" json:"client_id"`
	Kind           string    `gorm:"size:12" json:"kind"`
	Body           string    `gorm:"type:text" json:"-"`
	Caption        string    `gorm:"type:text" json:"-"`
	ReplyID        *uint64   `json:"reply_id"`
	ForwardID      *uint64   `json:"forward_id"`
	Deleted        bool      `json:"deleted"`
	Edited         bool      `json:"edited"`
	CreatedAt      time.Time `gorm:"index" json:"created_at"`
}
type Attachment struct {
	MessageID uint64 `gorm:"primaryKey;index"`
	MediaID   uint64 `gorm:"primaryKey;index"`
}
type Hidden struct {
	UserID    uint64 `gorm:"primaryKey"`
	MessageID uint64 `gorm:"primaryKey;index"`
}
type Pin struct {
	ConversationID uint64 `gorm:"primaryKey" json:"conversation_id"`
	MessageID      uint64 `gorm:"primaryKey" json:"message_id"`
}
type Reaction struct {
	MessageID uint64 `gorm:"primaryKey" json:"message_id"`
	UserID    uint64 `gorm:"primaryKey" json:"user_id"`
	Emoji     string `gorm:"size:32" json:"emoji"`
}

// ReactionNotification is one unseen/seen reaction to my message, one
// row per (message, reactor): changing the emoji updates the row and
// marks it unseen again, removing the reaction deletes it. Own
// reactions never create a row.
type ReactionNotification struct {
	ID             uint64    `json:"id"`
	UserID         uint64    `gorm:"uniqueIndex:reaction_notice,priority:3;index:reaction_inbox,priority:1" json:"user_id"`
	ConversationID uint64    `gorm:"index" json:"conversation_id"`
	MessageID      uint64    `gorm:"uniqueIndex:reaction_notice,priority:1;index" json:"message_id"`
	ReactorID      uint64    `gorm:"uniqueIndex:reaction_notice,priority:2" json:"reactor_id"`
	Emoji          string    `gorm:"size:32" json:"emoji"`
	Seen           bool      `gorm:"index:reaction_inbox,priority:2" json:"seen"`
	CreatedAt      time.Time `json:"created_at"`
	UpdatedAt      time.Time `json:"updated_at"`
}
type Media struct {
	ID        uint64    `json:"id"`
	OwnerID   uint64    `gorm:"index" json:"owner_id"`
	Kind      string    `gorm:"size:12" json:"kind"`
	Purpose   string    `gorm:"size:12;index" json:"purpose"`
	Name      string    `gorm:"size:190" json:"name"`
	MIME      string    `gorm:"size:100" json:"mime"`
	Path      string    `gorm:"size:190" json:"-"`
	StorageID string    `gorm:"size:40;index" json:"-"`
	Size      int64     `json:"size"`
	Removed   bool      `gorm:"index" json:"removed"`
	Retained  bool      `json:"-"`
	UploadID  string    `gorm:"size:64;index" json:"-"`
	CreatedAt time.Time `gorm:"index" json:"created_at"`
}
type Poll struct {
	MessageID uint64 `gorm:"primaryKey" json:"message_id"`
	Question  string `gorm:"type:text" json:"-"`
	Options   string `gorm:"type:text" json:"-"`
	Closed    bool   `json:"closed"`
}
type Vote struct {
	MessageID uint64 `gorm:"primaryKey"`
	UserID    uint64 `gorm:"primaryKey"`
	Choice    int
}
type Contact struct {
	OwnerID uint64 `gorm:"primaryKey"`
	UserID  uint64 `gorm:"primaryKey;index"`
}
type Block struct {
	OwnerID uint64 `gorm:"primaryKey"`
	UserID  uint64 `gorm:"primaryKey"`
}
type Story struct {
	ID        uint64    `json:"id"`
	UserID    uint64    `gorm:"index" json:"user_id"`
	MediaID   uint64    `json:"media_id"`
	Caption   string    `gorm:"type:text" json:"-"`
	Audience  string    `gorm:"size:12" json:"audience"`
	ExpiresAt time.Time `gorm:"index" json:"expires_at"`
	CreatedAt time.Time `json:"created_at"`
}
type StoryView struct {
	StoryID   uint64    `gorm:"primaryKey;index" json:"story_id"`
	UserID    uint64    `gorm:"primaryKey" json:"user_id"`
	CreatedAt time.Time `json:"created_at"`
}
type Report struct {
	ID         uint64    `json:"id"`
	UserID     uint64    `json:"user_id"`
	TargetType string    `gorm:"size:20" json:"target_type"`
	TargetID   uint64    `json:"target_id"`
	Category   string    `gorm:"size:40;default:other" json:"category"`
	Reason     string    `gorm:"type:text" json:"reason"`
	Snapshot   string    `gorm:"type:text" json:"-"`
	Closed     bool      `json:"closed"`
	Status     string    `gorm:"size:20;default:pending" json:"status"`
	CreatedAt  time.Time `json:"created_at"`
}
type Setting struct {
	ID    uint64 `gorm:"primaryKey"`
	Value string `gorm:"type:text"`
}
type Notification struct {
	ID             uint64    `json:"id"`
	UserID         uint64    `gorm:"index:inbox,priority:1" json:"-"`
	ConversationID uint64    `json:"conversation_id"`
	MessageID      uint64    `json:"message_id"`
	Kind           string    `gorm:"size:20" json:"kind"`
	SenderID       uint64    `gorm:"-" json:"sender_id,omitempty"`
	Pushed         bool      `gorm:"index" json:"-"`
	Attempts       int       `json:"-"`
	RetryAt        time.Time `gorm:"index;autoCreateTime" json:"-"`
	CreatedAt      time.Time `gorm:"index:inbox,priority:2;index" json:"created_at"`
}
type Device struct {
	ID        string `gorm:"size:64;primaryKey" json:"id"`
	UserID    uint64 `gorm:"index" json:"-"`
	Token     string `gorm:"type:text" json:"-"`
	CreatedAt time.Time
}
type Audit struct {
	ID        uint64
	ActorID   uint64
	Action    string `gorm:"size:80"`
	TargetID  uint64
	CreatedAt time.Time `gorm:"index"`
}
