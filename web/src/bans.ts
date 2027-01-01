import type { Chat, User } from './types';

// Removed-member bans for groups/channels, kept pure so it can be unit
// tested directly (tests/bans.test.mjs).
//
// The server contract this client targets first is the RESTful one that
// matches the rest of the API (members/viewers are cursor-paginated with
// `after` + `limit`, a short page is the last one):
//
//   GET    /conversations/{id}/bans?after={user_id}&limit=50
//          -> [{ "user": <public user>, "banned_by": <public user|id>,
//                "created_at": "...", "reason": "..." }, ...]
//   DELETE /conversations/{id}/bans/{user_id}          (unban)
//
// Removing a member (DELETE /conversations/{id}/members/{user_id}, the
// existing endpoint) is what puts them on this list when a manager does it;
// leaving voluntarily must not. A banned user cannot re-join (public join,
// invitation accept) or post, and the conversation view / explore result
// for them carries a banned flag (`banned: true`).
//
// Everything below also tolerates the nearby shapes a server may choose
// instead — `banned-members` / `removed-members` paths, envelope pages
// ({items|bans|banned_members, next_cursor, has_more}), flat user rows,
// `before`/`offset` pagination, `is_banned` / membership_status flags and
// Persian or coded ban errors — and degrades to a clear Persian notice on
// a server that has no ban support yet (404/405), instead of breaking.
export const BAN_PAGE_SIZE = 50;

export interface BanEntry {
  user: User;
  /** Ban-row id when the server sends one (the `before` cursor). */
  id?: number;
  bannedBy?: User;
  bannedById?: number;
  created_at?: string;
  reason?: string;
}

export interface BanPage {
  entries: BanEntry[];
  /** Raw rows the server returned, before de-duplication/normalisation. */
  rawCount: number;
  nextCursor?: number | null;
  hasMore?: boolean;
  total?: number;
}

/** Where the next page starts, in every pagination dialect at once. */
export interface BanCursor {
  /** Last user id seen (members/viewers-style `after`). */
  after: number;
  /** Last ban-row id seen (`before` on a newest-first list). */
  before: number;
  /** Rows already loaded (`offset` servers). */
  offset: number;
  /** Explicit envelope cursor, when the server sent one. */
  explicit?: number;
}

export const emptyBanCursor = (): BanCursor => ({ after: 0, before: 0, offset: 0 });

type RecordLike = Record<string, unknown>;

const asRecord = (value: unknown): RecordLike =>
  value && typeof value === 'object' && !Array.isArray(value) ? value as RecordLike : {};

const asId = (value: unknown): number => {
  const n = typeof value === 'string' ? Number(value) : value;
  return typeof n === 'number' && Number.isFinite(n) && n > 0 ? Math.trunc(n) : 0;
};

const asText = (value: unknown): string | undefined =>
  typeof value === 'string' && value ? value : undefined;

function toUser(value: unknown): User | null {
  const r = asRecord(value);
  const id = asId(r.id) || asId(r.user_id);
  if (!id) return null;
  return {
    id,
    name: asText(r.name) ?? asText(r.username) ?? '',
    username: asText(r.username) ?? '',
    avatar_id: asId(r.avatar_id) || undefined,
    badge: asText(r.badge),
    bio: asText(r.bio),
    online: typeof r.online === 'boolean' ? r.online : undefined,
  };
}

function toEntry(value: unknown): BanEntry | null {
  const r = asRecord(value);
  const ban = asRecord(r.ban ?? r.banned_member ?? r.removed_member);
  const nested = r.user ?? r.member_user ?? r.banned_user ?? r.removed_user ?? ban.user;
  const user = toUser(nested ?? r) ?? toUser(ban); // account gone: ban.user_id still lists
  if (!user) return null;
  // A wrapper row may carry the profile fields flat next to user_id.
  if (!user.username && asText(r.username)) user.username = asText(r.username)!;
  if (!user.name && asText(r.name)) user.name = asText(r.name)!;
  const byRaw = r.banned_by ?? r.removed_by ?? r.by ?? r.actor ?? ban.banned_by ?? ban.removed_by;
  const bannedBy = toUser(byRaw) ?? undefined;
  return {
    user,
    id: asId(r.id) && nested ? asId(r.id) : asId(ban.id) || undefined,
    bannedBy,
    bannedById: bannedBy?.id ?? (asId(byRaw) || asId(r.banned_by_id) || asId(r.removed_by_id) || undefined),
    created_at: asText(r.created_at) ?? asText(r.banned_at) ?? asText(r.removed_at) ?? asText(ban.created_at) ?? asText(ban.banned_at),
    reason: asText(r.reason) ?? asText(ban.reason),
  };
}

export function normalizeBanPage(payload: unknown): BanPage {
  const envelope = asRecord(payload);
  const rows = Array.isArray(payload)
    ? payload
    : [envelope.bans, envelope.banned, envelope.banned_members, envelope.removed_members,
      envelope.removed, envelope.items, envelope.users, envelope.data].find(Array.isArray) ?? [];
  const entries: BanEntry[] = [];
  for (const row of rows as unknown[]) {
    const entry = toEntry(row);
    if (entry) entries.push(entry);
  }
  // `in`, not `??`: an explicit next_cursor:null means "no more pages".
  const cursorRaw = 'next_cursor' in envelope ? envelope.next_cursor
    : 'nextCursor' in envelope ? envelope.nextCursor
    : 'cursor' in envelope ? envelope.cursor : undefined;
  const total = asId(envelope.total) || asId(envelope.count) || asId(envelope.banned_count);
  return {
    entries,
    rawCount: (rows as unknown[]).length,
    nextCursor: cursorRaw === undefined ? undefined : asId(cursorRaw) || null,
    hasMore: typeof envelope.has_more === 'boolean' ? envelope.has_more
      : typeof envelope.hasMore === 'boolean' ? envelope.hasMore : undefined,
    total: total || undefined,
  };
}

/** Append a page, de-duplicated by user id; fresher fields win in place. */
export function mergeBanEntries(existing: BanEntry[], incoming: BanEntry[]): BanEntry[] {
  if (!incoming.length) return existing;
  const out = [...existing];
  const index = new Map(out.map((entry, i) => [entry.user.id, i]));
  for (const entry of incoming) {
    const at = index.get(entry.user.id);
    if (at === undefined) {
      index.set(entry.user.id, out.length);
      out.push(entry);
    } else {
      out[at] = { ...out[at], ...entry, user: { ...out[at].user, ...entry.user } };
    }
  }
  return out;
}

/**
 * Cursor for the next page, or null when the list is exhausted: an explicit
 * envelope cursor / has_more=false / a short page ends it, and a cursor
 * that fails to move in any dialect ends it instead of looping forever.
 */
export function nextBanCursor(page: BanPage, prev: BanCursor, limit = BAN_PAGE_SIZE): BanCursor | null {
  if (page.hasMore === false || page.nextCursor === null) return null;
  if (!page.rawCount) return null;
  if (page.rawCount < limit && page.nextCursor === undefined && page.hasMore !== true) return null;
  const last = page.entries.at(-1);
  const next: BanCursor = {
    after: last?.user.id ?? prev.after,
    before: last?.id ?? last?.user.id ?? prev.before,
    offset: prev.offset + page.rawCount,
    explicit: page.nextCursor ?? undefined,
  };
  const moved = next.offset > prev.offset
    && (next.after !== prev.after || next.before !== prev.before || next.explicit !== prev.explicit);
  return moved ? next : null;
}

/**
 * Candidate list endpoints, most canonical first. Callers try the next one
 * only on 404/405/501 (an older server without bans), never on 403 — a
 * permission answer from the real endpoint must not be masked.
 */
export const BAN_LIST_BASES = ['bans', 'banned-members', 'removed-members', 'banned', 'ban-list'] as const;

export function banListPath(chatId: number, base: string, cursor: BanCursor, limit = BAN_PAGE_SIZE): string {
  const params = new URLSearchParams({ limit: String(limit) });
  // Every dialect at once: the server reads the one it knows and ignores
  // the rest (the existing Go handlers only look at their own keys).
  if (cursor.after) params.set('after', String(cursor.after));
  if (cursor.before) params.set('before', String(cursor.before));
  if (cursor.offset) params.set('offset', String(cursor.offset));
  if (cursor.explicit) params.set('cursor', String(cursor.explicit));
  return `/conversations/${chatId}/${base}?${params}`;
}

/** Candidate unban calls for one user, most canonical first. */
export function unbanAttempts(chatId: number, userId: number, preferredBase?: string): { path: string; method: string; body?: unknown }[] {
  const bases = [...new Set([preferredBase, ...BAN_LIST_BASES].filter(Boolean) as string[])];
  return [
    ...bases.map(base => ({ path: `/conversations/${chatId}/${base}/${userId}`, method: 'DELETE' })),
    { path: `/conversations/${chatId}/members/${userId}/unban`, method: 'POST', body: {} },
    { path: `/conversations/${chatId}/unban`, method: 'POST', body: { user_id: userId } },
  ];
}

/** True when an error just means "this server/route has no bans (yet)". */
export const isMissingBanRoute = (e: unknown): boolean => {
  const status = (e as { status?: unknown })?.status;
  return status === 404 || status === 405 || status === 501;
};

// --- Banned state of the signed-in user ---

const BANNED_STATUSES = new Set(['banned', 'removed', 'kicked', 'blocked']);

/** Am I banned from this group/channel, per any flag the server may send? */
export function isBannedChat(chat: Partial<Chat> | null | undefined): boolean {
  if (!chat || chat.kind === 'direct') return false;
  if (chat.banned || chat.is_banned || chat.am_banned || chat.banned_from_conversation) return true;
  if (chat.my_ban === true || (chat.my_ban && typeof chat.my_ban === 'object')) return true;
  if (chat.ban === true || (chat.ban && typeof chat.ban === 'object')) return true;
  const status = chat.membership_status ?? chat.member_status ?? chat.my_status;
  return !!status && BANNED_STATUSES.has(String(status).toLowerCase());
}

/** Local copy of a chat after the server told us we are banned from it. */
export const markChatBanned = <T extends Chat>(chat: T): T =>
  ({ ...chat, banned: true, is_banned: true, can_post: false });

/** Local copy after an unban: every banned flag cleared at once. */
export const clearChatBanned = <T extends Chat>(chat: T): T =>
  ({ ...chat, banned: false, is_banned: false, am_banned: false,
     banned_from_conversation: false, my_ban: undefined, ban: undefined,
     membership_status: undefined, member_status: undefined, my_status: undefined });

const BAN_ERROR = /ban|kicked|removed from (the|this)|مسدود|اخراج|از این (گروه|کانال) حذف|حذف و مسدود/iu;

/**
 * A join/post/invite refusal because I am banned — by machine code, by a
 * `banned:true` field, or by the (Persian or English) message. Only 403/409
 * count, so an unrelated failure mentioning bans is never misread.
 */
export function isBannedError(e: unknown): boolean {
  if (!e || typeof e !== 'object') return false;
  const { status, code, banned, message } = e as { status?: unknown; code?: unknown; banned?: unknown; message?: unknown };
  if (banned === true) return true;
  if (typeof code === 'string' && /ban/i.test(code)) return true;
  if (status !== 403 && status !== 409) return false;
  return typeof message === 'string' && BAN_ERROR.test(message);
}

/** Persian-first notice shown instead of the composer / join button. */
export function bannedNotice(kind: string | undefined, lang: 'fa' | 'en' = 'fa'): string {
  const faKind = kind === 'channel' ? 'کانال' : 'گروه';
  const enKind = kind === 'channel' ? 'channel' : 'group';
  return lang === 'fa'
    ? `شما از این ${faKind} حذف و مسدود شده‌اید و نمی‌توانید دوباره عضو شوید یا پیام بفرستید.`
    : `You have been removed and banned from this ${enKind}; you cannot rejoin or send messages.`;
}

/** Bilingual variant for places without a language context (toasts). */
export const bannedNoticeBilingual = (kind?: string): string =>
  `${bannedNotice(kind, 'fa')} / ${bannedNotice(kind, 'en')}`;

function parsePermissions(raw: unknown): Record<string, unknown> {
  if (typeof raw === 'string') {
    try { return asRecord(JSON.parse(raw)); } catch { return {}; }
  }
  return raw && typeof raw === 'object' ? raw as Record<string, unknown> : {};
}

/**
 * Who may see the ban list and unban (the server's banManager): the owner,
 * a member admin holding remove-members or manage-admins, or a global
 * admin (admin.settings). The server re-checks; this only decides whether
 * the entry point is shown at all.
 */
export function canManageBans(
  chat: Partial<Chat> | null | undefined, myId: number, rolePermissions?: unknown,
): boolean {
  if (!chat || (chat.kind !== 'group' && chat.kind !== 'channel')) return false;
  if (chat.owner_id && chat.owner_id === myId) return true;
  const permissions = parsePermissions(chat.my_permissions);
  if (permissions.remove_members || permissions.manage_admins) return true;
  const role = parsePermissions(rolePermissions);
  return !!(role['admin.settings'] || role['*']);
}

/**
 * Who may actually remove (and thereby ban) a member: narrower than the
 * ban list — the owner, or remove-members specifically.
 */
export function canRemoveMembers(chat: Partial<Chat> | null | undefined, myId: number): boolean {
  if (!chat || (chat.kind !== 'group' && chat.kind !== 'channel')) return false;
  if (chat.owner_id && chat.owner_id === myId) return true;
  return !!parsePermissions(chat.my_permissions).remove_members;
}

/**
 * A realtime event saying I was banned/removed from a conversation
 * (conversation.banned, member.removed, …). Reaction/message removals and
 * other people's bans do not count.
 */
export function isBanEvent(event: Record<string, unknown> | null | undefined, myId: number): boolean {
  const type = typeof event?.type === 'string' ? event.type.toLowerCase() : '';
  if (!/^(conversation|member|ban)[.:_-]/.test(type)) return false;
  if (/unban/.test(type) || !/(ban|removed|kicked)/.test(type)) return false;
  const target = asId(event?.user_id) || asId(event?.target_id) || asId(event?.member_id)
    || asId(asRecord(event?.user).id) || asId(asRecord(event?.member).user_id);
  return !target || target === myId;
}
