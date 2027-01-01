import type { Chat, Message, Story, User } from './types';

// Pure conversation-list logic, kept separate from React so it can be unit
// tested directly (tests/chatLogic.test.mjs).

export const normalizeIdentity = (value: string) => value.trim().replace(/^@/, '').toLowerCase();

/** Timestamp of the chat's latest activity: last message, else local creation. */
export function chatActivity(chat: Chat): number {
  const message = chat.last_message ? Date.parse(chat.last_message.created_at) : NaN;
  if (!Number.isNaN(message)) return message;
  const local = chat.local_updated_at ? Date.parse(chat.local_updated_at) : NaN;
  return Number.isNaN(local) ? 0 : local;
}

/**
 * Pinned chats first; inside each section the chat with the latest message
 * comes first. Optimistic (unsent) messages count, so sending or receiving
 * reorders the list immediately. Ties keep the incoming (server) order.
 */
export function sortChats(chats: Chat[]): Chat[] {
  return [...chats].sort((a, b) =>
    Number(!!b.pinned) - Number(!!a.pinned) ||
    chatActivity(b) - chatActivity(a) ||
    (b.last_message?.id ?? 0) - (a.last_message?.id ?? 0));
}

/** Forced-membership channel/group: the server forbids leaving it. */
export const isForced = (chat: Pick<Chat, 'forced' | 'forced_membership'>) =>
  !!(chat.forced || chat.forced_membership);

/**
 * A direct chat that exists only on this device. Opening a private
 * conversation must not create anything on the server; the real conversation
 * is created together with the first message (see useMessenger.process).
 * The negative id can never collide with a server id.
 */
export function makePendingChat(identity: string, contact: User | undefined, now = Date.now()): Chat {
  const clean = identity.trim();
  return {
    id: -now,
    title: contact?.name ?? clean.replace(/^@/, ''),
    kind: 'direct',
    visibility: 'private',
    owner_id: 0,
    avatar_id: contact?.avatar_id,
    peer_online: contact?.online,
    peer_id: contact?.id,
    peer_username: contact?.username,
    can_post: true,
    local_only: true,
    pending_identity: clean,
    pending_user: contact,
    local_updated_at: new Date(now).toISOString(),
    tone: contact?.id,
  };
}

/**
 * Chats shown in the conversation list. A pending direct chat (opened via
 * Message / start-conversation but with no message sent yet) is NOT a
 * conversation yet: it must not appear in the list or the count until the
 * first message creates it on the server.
 */
export function visibleChats(chats: Chat[]): Chat[] {
  return chats.filter(c => !c.local_only);
}

/** A pending direct chat with nothing in it can be dropped on leaving. */
export function isEmptyPendingChat(
  chat: Chat,
  drafts: Record<number, string>,
  messages: Record<number, unknown[]>,
  queuedChatIds: ReadonlySet<number>,
): boolean {
  return !!chat.local_only && !drafts[chat.id]?.trim() &&
    !(messages[chat.id]?.length) && !queuedChatIds.has(chat.id);
}

/**
 * Merge a fresh server conversation list into the local one without losing
 * local-only pending chats (not created on the server yet) or an optimistic
 * last message that the server has not acknowledged yet.
 */
export type DeletedChats = Record<number, { last: number; hard?: boolean }>;

/**
 * A conversation the user deleted/cleared must not come back on the next
 * sync. `hard` tombstones (server confirmed the conversation is gone, e.g.
 * both sides deleted it) never resurrect; soft ones only yield to a
 * genuinely newer message than the one present when it was cleared.
 */
export function isDeletedChat(chat: Chat, deleted: DeletedChats = {}): boolean {
  const tombstone = deleted[chat.id];
  if (!tombstone) return false;
  return !!tombstone.hard || (chat.last_message?.id ?? 0) <= tombstone.last;
}

export function mergeServerChats(local: Chat[], server: Chat[], deleted: DeletedChats = {}, reactionAck: Record<number, string> = {}): Chat[] {
  const byId = new Map(local.map(c => [c.id, c]));
  const merged = server.filter(chat => !isDeletedChat(chat, deleted)).map(rawChat => {
    // Reactions already acknowledged on this device must not resurrect on
    // the next sync if the server still reports the same unseen state.
    const chat = reactionAck[rawChat.id] && reactionAck[rawChat.id] === serverReactionSignature(rawChat)
      ? clearServerReactions(rawChat) : rawChat;
    const mine = byId.get(chat.id);
    if (mine?.last_message && mine.last_message.id < 0 && chatActivity(mine) > chatActivity(chat)) {
      return { ...chat, last_message: mine.last_message };
    }
    // A realtime view/seen update may be newer than this list snapshot:
    // counts only grow, so never let a sync move them backwards.
    if (mine?.last_message && chat.last_message && mine.last_message.id === chat.last_message.id) {
      const views = Math.max(mine.last_message.views ?? 0, chat.last_message.views ?? 0);
      const seen = Math.max(mine.last_message.seen_count ?? 0, chat.last_message.seen_count ?? 0);
      if (views !== (chat.last_message.views ?? 0) || seen !== (chat.last_message.seen_count ?? 0))
        return { ...chat, last_message: { ...chat.last_message, views, seen_count: seen } };
    }
    return chat;
  });
  const pending = local.filter(c => c.local_only && !server.some(s => s.id === c.id));
  // A chat I was banned from drops out of the server list (I am no longer a
  // member), but it stays on this device read-only with the banned notice
  // until I delete it or rejoin after an unban — then the server copy wins.
  // (Flag check inlined: this module stays import-free for its unit tests;
  // bans.ts isBannedChat is the canonical predicate for the UI.)
  const banned = local.filter(c => !c.local_only && c.kind !== 'direct'
    && !!(c.banned || c.is_banned || c.am_banned || c.banned_from_conversation || c.my_ban || c.ban
      || ['banned', 'removed', 'kicked'].includes(String(c.membership_status ?? c.member_status ?? c.my_status ?? '').toLowerCase()))
    && !server.some(s => s.id === c.id) && !isDeletedChat(c, deleted));
  return sortChats([...merged, ...pending, ...banned]);
}

/**
 * Direction of a single message line. Leading emoji/symbols are neutral and
 * skipped, so "😊 سلام" is RTL and "😊 Hello" is LTR. A line starting with a
 * number or a link is LTR; Persian/Arabic text is RTL (right-aligned),
 * other letters are LTR (left-aligned). Emoji-only lines return 'auto'.
 */
export function lineDirection(line: string): 'rtl' | 'ltr' | 'auto' {
  const text = line.trimStart();
  if (/^(https?:\/\/|www\.)/i.test(text)) return 'ltr';
  for (const char of text) {
    if (/[\s\p{Extended_Pictographic}\uFE0F\u200D]/u.test(char)) continue;
    if (/[0-9\u06F0-\u06F9\u0660-\u0669]/.test(char)) return 'ltr';
    if (/[\u0590-\u08FF\uFB1D-\uFDFF\uFE70-\uFEFF]/.test(char)) return 'rtl';
    if (/\p{L}/u.test(char)) return 'ltr';
    // Punctuation and other neutrals: keep looking for the first strong char.
  }
  return 'auto';
}

export interface Reaction { emoji: string; count: number; mine: boolean }

/**
 * Toggle/switch my reaction locally (optimistic). Tapping my own chip again
 * (value '' or the same emoji) removes it; tapping another emoji moves mine.
 */
export function toggleReaction(reactions: Reaction[] | null | undefined, value: string): Reaction[] {
  reactions = reactions ?? [];
  const mine = reactions.find(r => r.mine);
  const withoutMine = reactions
    .map(r => r.mine ? { ...r, count: r.count - 1, mine: false } : r)
    .filter(r => r.count > 0);
  if (!value || value === mine?.emoji) return withoutMine;
  const existing = withoutMine.find(r => r.emoji === value);
  return existing
    ? withoutMine.map(r => r.emoji === value ? { ...r, count: r.count + 1, mine: true } : r)
    : [...withoutMine, { emoji: value, count: 1, mine: true }];
}

// --- Unseen reactions to my messages (Telegram-style @ button) ---
//
// The server may report unseen reactions per chat (unread_reaction_count /
// unseen_reactions / last_reaction) and/or flag them per message. Until it
// does, the client derives them locally: `reactionSeen` in the snapshot maps
// a message id to the signature of other people's reactions that have been
// baselined/acknowledged on this device. A later fetch whose signature has
// grown (new emoji or higher count from others) is an unseen reaction;
// tapping the floating @ button jumps to it and re-baselines the signature.

/** Reactions from other people only (my own reaction never notifies me). */
export function otherReactions(message: Pick<Message, 'reactions'>): { emoji: string; count: number }[] {
  return (message.reactions ?? [])
    .map(r => ({ emoji: r.emoji, count: r.count - (r.mine ? 1 : 0) }))
    .filter(r => r.count > 0);
}

export const reactionSignature = (message: Pick<Message, 'reactions'>): string =>
  otherReactions(message).map(r => `${r.emoji}:${r.count}`).sort().join('|');

function parseSignature(signature: string): Map<string, number> {
  const map = new Map<string, number>();
  for (const part of signature.split('|')) {
    const at = part.lastIndexOf(':');
    if (at > 0) map.set(part.slice(0, at), Number(part.slice(at + 1)) || 0);
  }
  return map;
}

/** How many reactions from others are new versus the acknowledged signature. */
export function unseenReactionDelta(message: Pick<Message, 'reactions'>, seenSignature: string | undefined): { count: number; emojis: string[] } {
  if (seenSignature === undefined) return { count: 0, emojis: [] }; // not baselined yet: caller seeds, never floods
  const seen = parseSignature(seenSignature);
  let count = 0; const emojis: string[] = [];
  for (const r of otherReactions(message)) {
    const delta = r.count - (seen.get(r.emoji) ?? 0);
    if (delta > 0) { count += delta; emojis.push(r.emoji); }
  }
  return { count, emojis };
}

export interface UnseenReaction { message: Message; count: number; emojis: string[]; name?: string }

/** My messages in one chat with unseen reactions from others, oldest first. */
export function unseenReactions(messages: Message[], myId: number, seen: Record<number, string> = {}, chat?: Chat): UnseenReaction[] {
  const flagged = new Set((chat?.unseen_reactions ?? []).map(r => r.message_id).filter(Boolean));
  const out: UnseenReaction[] = [];
  for (const message of [...messages].sort((a, b) => a.id - b.id)) {
    if (message.sender_id !== myId || message.deleted || message.id <= 0) continue;
    const serverFlag = message.has_unseen_reactions || message.reactions_unseen || (message.unseen_reaction_count ?? 0) > 0
      || (message.reactions ?? []).some(r => r.unseen) || flagged.has(message.id)
      || (latestReaction(chat)?.message_id === message.id && (serverReactionCount(chat) ?? 0) > 0);
    const delta = unseenReactionDelta(message, seen[message.id]);
    if (!serverFlag && delta.count === 0) continue;
    // A message/latest flag with an already-acknowledged local signature is
    // stale; an explicit unseen notice is not (the @ tap has not happened).
    if (serverFlag && !flagged.has(message.id) && delta.count === 0 && seen[message.id] !== undefined
      && seen[message.id] === reactionSignature(message)) continue;
    const emojis = delta.emojis.length ? delta.emojis
      : otherReactions(message).map(r => r.emoji);
    const notice = (chat?.unseen_reactions ?? []).find(r => r.message_id === message.id);
    const named = notice?.reactor?.name ?? notice?.user?.name ?? notice?.name
      ?? (message.reactions ?? []).flatMap(r => [...(r.users ?? []), ...(r.user ? [r.user] : [])])
      .find(u => u.id !== myId)?.name
      ?? (latestReaction(chat)?.message_id === message.id
        ? latestReaction(chat)!.reactor?.name ?? latestReaction(chat)!.user?.name ?? latestReaction(chat)!.actor?.name ?? latestReaction(chat)!.name : undefined);
    out.push({ message, count: Math.max(delta.count, message.unseen_reaction_count ?? 0, (chat?.unseen_reactions ?? []).filter(r => r.message_id === message.id).length, 1), emojis: emojis.length ? emojis : notice?.emoji ? [notice.emoji] : emojis, name: named });
  }
  return out;
}

/** Latest unseen reaction reported by the server (latest_reaction). */
export const latestReaction = (chat?: Chat) => chat?.latest_reaction ?? chat?.last_reaction;

/** Unseen-reaction count reported by the server for a chat, if it reports one. */
export function serverReactionCount(chat?: Chat): number | undefined {
  if (!chat) return undefined;
  const count = chat.unread_reaction_count ?? chat.unseen_reaction_count ?? chat.reaction_unread_count
    ?? chat.unseen_reactions?.length;
  return count === undefined ? undefined : Math.max(0, count);
}

/** Identity of the server-reported unseen state, for acknowledgement. */
export const serverReactionSignature = (chat: Chat): string =>
  `${serverReactionCount(chat) ?? 0}:${latestReaction(chat)?.message_id ?? ''}:${latestReaction(chat)?.emoji ?? ''}:${(chat.unseen_reactions ?? []).map(r => r.message_id ?? '').join(',')}`;

export function clearServerReactions(chat: Chat): Chat {
  return { ...chat, unread_reaction_count: 0, unseen_reaction_count: 0, reaction_unread_count: 0, unseen_reactions: [], last_reaction: undefined, latest_reaction: undefined };
}

// --- Realtime view / seen counts ---
//
// The socket already carries `message.read` ({conversation_id, user_id,
// message_id: read-up-to cursor, reader}); channel view counts arrive as a
// view event. Either way the counts are patched into the messages already on
// screen — no refetch, no reload, no spinner. Event shapes are read
// defensively (explicit counts, per-message update lists/maps, or a bare
// "X viewed/read Y" notice) so a server that enriches the payload later
// keeps working. Counts only ever grow here; the next authoritative fetch
// reconciles anything this missed.

export type CountEvent = Record<string, unknown> & { type?: string };

const VIEW_SEEN_TYPES = new Set([
  'message.read', 'message.seen', 'message.view', 'message.viewed',
  'message.views', 'message.view_count', 'message.view-count',
  // The server's batched channel-view broadcast:
  // {conversation_id, items: [{message_id, views}, ...]}
  'message.views.updated', 'message.view.updated', 'message.seen.updated',
  'conversation.read', 'conversation.seen', 'conversation.view',
  'conversation.viewed', 'conversation.views',
  'views.updated', 'view.updated', 'seen.updated', 'read.updated',
  'story.view', 'story.viewed', 'story.views', 'story.view_count',
]);

/** True for socket events that only move view/seen counts (never reactions). */
export function isViewSeenEvent(event: CountEvent): boolean {
  return !!event.type && VIEW_SEEN_TYPES.has(event.type);
}

const asRecord = (value: unknown): Record<string, unknown> =>
  value && typeof value === 'object' && !Array.isArray(value) ? value as Record<string, unknown> : {};
const asId = (value: unknown): number => {
  const n = typeof value === 'string' ? Number(value) : value;
  return typeof n === 'number' && Number.isFinite(n) && n > 0 ? Math.trunc(n) : 0;
};
const asCount = (value: unknown): number | undefined => {
  const n = typeof value === 'string' ? Number(value) : value;
  return typeof n === 'number' && Number.isFinite(n) && n >= 0 ? Math.trunc(n) : undefined;
};
const asUser = (value: unknown): User | undefined => {
  const user = asRecord(value);
  return asId(user.id) && typeof user.name === 'string' ? user as unknown as User : undefined;
};

interface CountUpdate { views?: number; seen?: number; seenBy?: User[] }

/** Per-message explicit counts carried by an event, keyed by message id. */
function explicitCounts(event: CountEvent): Map<number, CountUpdate> {
  const out = new Map<number, CountUpdate>();
  const put = (id: number, update: CountUpdate) => {
    if (!id || (update.views === undefined && update.seen === undefined && !update.seenBy)) return;
    const prev = out.get(id) ?? {};
    out.set(id, {
      views: update.views === undefined ? prev.views : Math.max(prev.views ?? 0, update.views),
      seen: update.seen === undefined ? prev.seen : Math.max(prev.seen ?? 0, update.seen),
      seenBy: update.seenBy ?? prev.seenBy,
    });
  };
  const fromRecord = (record: Record<string, unknown>, fallbackId = 0) => put(
    asId(record.message_id) || asId(record.id) || fallbackId,
    {
      views: asCount(record.views) ?? asCount(record.view_count),
      seen: asCount(record.seen_count),
      seenBy: Array.isArray(record.seen_by) ? record.seen_by.map(asUser).filter((u): u is User => !!u) : undefined,
    });
  fromRecord(event);
  fromRecord(asRecord(event.message));
  for (const key of ['messages', 'updates', 'items']) {
    if (Array.isArray(event[key])) for (const item of event[key] as unknown[]) fromRecord(asRecord(item));
  }
  for (const key of ['views_by_message', 'view_counts', 'seen_by_message', 'seen_counts']) {
    for (const [id, value] of Object.entries(asRecord(event[key]))) {
      const record = asRecord(value);
      if (Object.keys(record).length) fromRecord(record, asId(id));
      else put(asId(id), key.startsWith('seen') ? { seen: asCount(value) } : { views: asCount(value) });
    }
  }
  return out;
}

/**
 * Patch view/seen counts from one socket event into a message list.
 * `countedViews` remembers bare "viewed" notices already applied this
 * session (`messageId:userId`) so a repeated notice cannot double-count;
 * newly counted keys are returned for the caller to remember (this stays
 * pure, so a double-invoked state updater cannot lose or double an update).
 * Returns the original array when nothing changed; `handled` is false only
 * when the event carried nothing recognisable (caller may then resync).
 */
export function applyViewSeenEvent(
  messages: Message[], event: CountEvent, myId: number, countedViews: ReadonlySet<string> = new Set(),
): { messages: Message[]; handled: boolean; counted: string[] } {
  if (!isViewSeenEvent(event) || event.type?.startsWith('story.')) return { messages, handled: false, counted: [] };
  const type = event.type!;
  const isRead = type.endsWith('.read') || type === 'read.updated';
  const isView = /view/.test(type);
  const actor = asUser(event.reader) ?? asUser(event.viewer) ?? asUser(event.user);
  const actorId = asId(event.user_id) || asId(event.reader_id) || asId(event.viewer_id) || actor?.id || 0;
  const explicit = explicitCounts(event);
  // A read event's message_id is a cursor (everything up to it was read);
  // a seen/view event names the specific message(s).
  const cursor = asId(event.up_to_message_id) || asId(event.read_id) || asId(event.last_read_id)
    || (isRead ? asId(event.message_id) : 0);
  const targets = new Set<number>(explicit.keys());
  if (!isRead) {
    if (asId(event.message_id)) targets.add(asId(event.message_id));
    if (Array.isArray(event.message_ids)) for (const id of event.message_ids) if (asId(id)) targets.add(asId(id));
  }
  if (!cursor && !targets.size) return { messages, handled: false, counted: [] };

  let changed = false;
  const counted: string[] = [];
  const next = messages.map(message => {
    if (message.id <= 0) return message;
    const inCursor = !!cursor && message.id <= cursor;
    if (!inCursor && !targets.has(message.id)) return message;
    let { views, seen_count: seen } = message;
    let seenBy = message.seen_by;
    const update = explicit.get(message.id);
    if (update?.views !== undefined) views = Math.max(views ?? 0, update.views);
    if (update?.seen !== undefined) seen = Math.max(seen ?? 0, update.seen);
    if (update?.seenBy?.length) {
      const known = new Set((seenBy ?? []).map(u => u.id));
      const fresh = update.seenBy.filter(u => !known.has(u.id));
      if (fresh.length) seenBy = [...(seenBy ?? []), ...fresh];
      seen = Math.max(seen ?? 0, seenBy?.length ?? 0);
    }
    // Bare notice (no explicit count for this message): the actor is one
    // more reader/viewer, unless they sent it. Seen is deduped against the
    // complete seen_by list; when that list is capped we cannot tell, so we
    // leave the count for the next fetch rather than overcount. My own
    // channel view is already in the fetch that recorded it, so a bare
    // self-view notice must not count it again.
    if (actorId && actorId !== message.sender_id) {
      if (!isView && update?.seen === undefined) {
        const list = seenBy ?? [];
        if (!list.some(u => u.id === actorId) && (seen ?? 0) === list.length) {
          seen = (seen ?? 0) + 1;
          if (actor) seenBy = [...list, actor];
        }
      }
      if (isView && update?.views === undefined && actorId !== myId) {
        const key = `${message.id}:${actorId}`;
        if (!countedViews.has(key) && !counted.includes(key)) { counted.push(key); views = (views ?? 0) + 1; }
      }
    }
    if (views === message.views && seen === message.seen_count && seenBy === message.seen_by) return message;
    changed = true;
    return { ...message, views, seen_count: seen, seen_by: seenBy };
  });
  return { messages: changed ? next : messages, handled: true, counted };
}

/** Same in-place patch for story view counts (`story.view*` events). */
export function applyStoryViewEvent(
  stories: Story[], event: CountEvent, myId: number, countedViews: ReadonlySet<string> = new Set(),
): { stories: Story[]; handled: boolean; counted: string[] } {
  if (!event.type?.startsWith('story.') || !isViewSeenEvent(event)) return { stories, handled: false, counted: [] };
  const storyId = asId(event.story_id) || asId(event.id) || asId(asRecord(event.story).id);
  if (!storyId) return { stories, handled: false, counted: [] };
  const explicit = asCount(event.view_count) ?? asCount(event.views) ?? asCount(asRecord(event.story).view_count);
  const actorId = asId(event.user_id) || asId(event.viewer_id) || asUser(event.viewer)?.id || asUser(event.user)?.id || 0;
  let changed = false;
  const counted: string[] = [];
  const next = stories.map(story => {
    if (story.id !== storyId) return story;
    let views = story.view_count ?? 0;
    if (explicit !== undefined) views = Math.max(views, explicit);
    else if (actorId && actorId !== myId && actorId !== story.user_id) {
      const key = `story:${story.id}:${actorId}`;
      if (!countedViews.has(key) && !counted.includes(key)) { counted.push(key); views += 1; }
    }
    if (views === (story.view_count ?? 0)) return story;
    changed = true;
    return { ...story, view_count: views };
  });
  return { stories: changed ? next : stories, handled: true, counted };
}
