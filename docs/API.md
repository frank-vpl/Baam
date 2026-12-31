# HTTP and WebSocket API v1

Base: `https://your-host/v1`. Authenticated requests and the native WebSocket upgrade carry `Authorization: Bearer <opaque-token>`. Tokens expire after 30 days. Password, ban, email or role changes revoke the affected user's sessions. No email verification or password-forgotten endpoints are present.

`GET /healthz` is an unauthenticated database readiness check outside `/v1`.

Pagination uses a bounded `limit` (default 30, maximum 100). Histories, chats, invitations, explore, reports and users use `before=<last id>` in descending order. Members/contacts/roles use `after=<last user/role id>` in ascending order. Notifications and message catch-up use `after=<last id>` ascending. Message history forbids combining `before` and `after`.

## Authentication and profile

| Method | Path | JSON / query |
|---|---|---|
| POST | /auth/register | email, password (10+ chars), name, username |
| POST | /auth/login | email, password |
| POST | /auth/logout | {} |
| GET | /me | user, role, effective limits |
| PATCH | /me | name?, username?, allow_invites?, old_password?, password? |
| GET | /users/lookup | `identity=exact-email-or-username` |
| PUT / DELETE | /me/avatar | `{media_id}` / no body |

Public user views omit email. Exact email lookup is intentionally available for contacts/invites; email ownership is not verified. Username/slug syntax is `[a-z][a-z0-9_]{2,31}`. Badges: empty, blue, yellow, pink, red.

## Conversations and invitations

| Method | Path | Body / purpose |
|---|---|---|
| GET / POST | /conversations | list mine / `{kind,visibility,title,slug,identity}` |
| GET / PATCH / DELETE | /conversations/{id} | member metadata / editable fields / owner deletes group or channel |
| POST | /conversations/join | `{slug}`; public only |
| GET | /conversations/{id}/members | paginated user + membership |
| PATCH | /conversations/{id}/members/{user} | `{permissions:{...}}` or own `{muted:true}` |
| DELETE | /conversations/{id}/members/{user} | remove or leave; owner protected |
| POST | /conversations/{id}/transfer | `{user_id}`; owner to existing member |
| POST | /conversations/{id}/invite | `{identity}`; creates pending invitation |
| GET | /invitations | my pending invitations |
| POST | /invitations/{id} | `{accept:true/false}` |
| GET | /search | `q` searches only public groups/channels |
| GET | /explore | public entries approved by system administration |

Kinds: direct, group, channel. Visibility: private/public. Direct conversations use `identity` and are always private. Channel members need `post` to publish. Membership permissions are post, edit_info, invite, manage_admins, delete_messages, pin, poll, remove_members. A delegate cannot grant permissions they lack. The owner is not an ordinary editable administrator.

## Messages

POST `/conversations/{id}/messages`:

```json
{"client_id":"a-persisted-random-uuid","kind":"image","body":"","caption":"example","media_ids":[1,2],"reply_id":123}
```

The same sender/client_id returns the existing message, protecting retries. Supported kinds: text, image, video, voice, music, document, location, poll. Images permit 1..4 files; other media permit one. `location.body` is the string representation of `{latitude,longitude}`. A poll uses `body` as question and `options:["a","b"]`; channel-only. To forward, send `{client_id,forward_id}` to the destination conversation. The sender must belong to both conversations. Media ownership is rechecked, or access is inherited from that authorized forward.

| Method | Path | Purpose |
|---|---|---|
| GET | /conversations/{id}/messages | cursor history / catch-up |
| PATCH | /messages/{id} | own `{body,caption}`; polls/locations immutable |
| DELETE | /messages/{id}?scope=self\|all | hidden for self / content tombstone for all |
| PUT | /messages/{id}/pin | `{pinned:true/false}` |
| GET | /conversations/{id}/pins | paginated pinned messages |
| PUT | /messages/{id}/reaction | `{emoji:"❤"}`; empty removes |
| POST | /messages/{id}/vote | `{choice:0}`; one replaceable vote per member |
| POST | /messages/{id}/poll/close | close poll |
| POST | /conversations/{id}/read | `{message_id}`; monotonic read cursor |

Deleting for everyone removes body, caption, poll, reactions, notifications and file links, keeping a lightweight tombstone until retention. Physical history retention also clears reply/forward references to purged rows. Copying is a local client operation.

## Media, contacts and stories

POST `/media?kind=image&purpose=attachment` is multipart with the first field named `file`. Purpose is attachment/avatar/story. Avatar uploads are decoded, resized to fit 1024×1024, stripped of original metadata and encoded as JPEG quality 84. Image input is capped at 40 megapixels; admins may set image/avatar byte limits up to 32 MiB and other files up to 512 MiB. Documents accept arbitrary bytes and file extensions; they are served as attachments with nosniff. No uploaded document executes on the server. Audio/video must match supported container signatures (JPEG/PNG/GIF/WebP images; usual browser-recognized audio/video plus AAC ADTS).

GET `/media/{id}` requires membership or story/avatar access and streams authenticated decrypted content. `?inline=1` allows image/audio/video previews. HTTP byte ranges are supported without decrypting an entire file into memory. Removed files return 410. New unattached files expire after 24 hours; active avatars are always protected from message retention.

Contacts: GET/POST `/contacts` (`{identity}`), DELETE `/contacts/{id}`. Blocking: PUT/DELETE `/blocks/{id}`, GET `/blocks`. Blocks prevent direct sends/invites and story visibility; they do not erase shared group messages.

Stories: GET/POST `/stories` (`{media_id,caption,audience:"public"|"contacts"}`), DELETE `/stories/{id}`. Stories expire after 24 hours. Contacts audience means users in the author's own contacts list, evaluated on access. `story.create` is required. Public means visible to authenticated users of this server.

## Notifications / realtime

GET `/notifications?after=ID` reads a durable 7-day inbox. PUT `/devices/{device}` registers `{token}`; DELETE unregisters. Push payloads contain IDs and generic notification text, not plaintext message contents. FCM retries are bounded; the inbox remains the fallback if FCM is absent.

GET `/socket` upgrades to WebSocket. Events: ready (resync=true), message.created/updated/deleted/read, typing, pins.updated, invitation.created, conversation.updated. Client frames support `{type:"typing",conversation_id}`; writes use REST. A connection is a live hint channel. On ready/reconnect the client refetches authoritative history and inbox. Each connection has a 64-event buffer and a 30-second heartbeat; slow clients disconnect and resync. Eight live sockets per account are allowed.

## Administration

| Method | Path | Permission |
|---|---|---|
| GET | /admin/users?q=... | admin.users |
| PATCH / DELETE | /admin/users/{id} | admin.users; name/email/username/password/role_id/badge/banned |
| GET / POST | /admin/roles | admin.roles; create `{name,permissions:{...},limits:{...}}` |
| PUT / DELETE | /admin/roles/{id} | admin.roles; reassign users before delete |
| GET / PUT | /admin/settings | admin.settings; full limits document |
| POST | /admin/retention | admin.retention; `{days,mode,dry_run}` |
| GET / PATCH | /admin/reports[/{id}] | admin.reports; `{closed}` |
| PATCH | /admin/conversations/{id} | admin.explore; `{badge,explore}` |
| GET | /admin/audit | admin.settings |

POST `/reports`: `{target_type:"message"|"conversation"|"user",target_id,reason}`. A report does not grant administrators automatic access to all private conversation history.

Role 1 (owner) and role 2 (default registration role) cannot be deleted. Owner role permissions are protected. Other roles are editable/deletable, provided no users still depend on them. The last active owner cannot be banned, demoted or deleted. Group/channel ownership must be transferred before a user can be deleted. Roles contain granular permissions plus optional stricter text/caption/per-media limits. Global limits are always upper bounds. Each user has one primary system role.
