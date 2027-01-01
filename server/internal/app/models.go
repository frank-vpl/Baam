package app

import "time"

type User struct {
	ID           uint64    `json:"id"`
	Email        string    `gorm:"size:190;uniqueIndex" json:"email,omitempty"`
	Username     string    `gorm:"size:32;uniqueIndex" json:"username"`
	Name         string    `gorm:"size:100" json:"name"`
	Password     string    `gorm:"type:text" json:"-"`
	RoleID       uint64    `json:"role_id"`
	AvatarID     *uint64   `json:"avatar_id"`
	Badge        string    `gorm:"size:12" json:"badge"`
	Bio          string    `gorm:"size:200" json:"bio"`
	Banned       bool      `json:"banned"`
	AllowInvites bool      `json:"allow_invites"`
	CreatedAt    time.Time  `json:"created_at"`
	LastSeenAt   *time.Time `json:"last_seen_at,omitempty"`
	Online       bool       `gorm:"-" json:"online"`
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
	ID         uint64    `json:"id"`
	Kind       string    `gorm:"size:12;index" json:"kind"`
	Visibility string    `gorm:"size:12;index" json:"visibility"`
	Title      string    `gorm:"size:100" json:"title"`
	Slug       *string   `gorm:"size:32;uniqueIndex" json:"slug"`
	DirectKey  *string   `gorm:"size:64;uniqueIndex" json:"-"`
	OwnerID    uint64    `json:"owner_id"`
	AvatarID   *uint64   `json:"avatar_id"`
	Badge      string    `gorm:"size:12" json:"badge"`
	Bio        string    `gorm:"size:500" json:"bio"`
	Explore    bool      `gorm:"index" json:"explore"`
	AllowedReactions string `gorm:"type:text" json:"allowed_reactions"`
	CreatedAt  time.Time `json:"created_at"`
	UpdatedAt  time.Time `json:"updated_at"`
	// CanPost is transient: whether the requesting user may post here
	// (channels are broadcast-only for plain members).
	CanPost bool `gorm:"-" json:"can_post"`
	// Transient per-requester fields for the chat list / access UI.
	MyPermissions string `gorm:"-" json:"my_permissions"`
	UnreadCount   int64  `gorm:"-" json:"unread_count"`
	MemberCount   int64  `gorm:"-" json:"member_count"`
	LastMessage   any        `gorm:"-" json:"last_message,omitempty"`
	PeerOnline    bool       `gorm:"-" json:"peer_online"`
	PeerLastSeen  *time.Time `gorm:"-" json:"peer_last_seen_at,omitempty"`
	Pinned        bool       `gorm:"-" json:"pinned"`
	PinnedAt      *time.Time `gorm:"-" json:"pinned_at,omitempty"`
}
type Member struct {
	ConversationID uint64    `gorm:"primaryKey" json:"conversation_id"`
	UserID         uint64    `gorm:"primaryKey;index" json:"user_id"`
	Permissions    string    `gorm:"type:text" json:"permissions"`
	ReadID         uint64    `json:"read_id"`
	Muted          bool       `json:"muted"`
	PinnedAt       *time.Time `json:"pinned_at,omitempty"`
	ClearedUpTo    uint64     `json:"cleared_up_to"`
	HiddenChat     bool       `json:"hidden_chat"`
	CreatedAt      time.Time  `json:"created_at"`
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
