import type { Message, User } from './types';

// Reaction/story viewer lists share one cursor-pagination contract with the
// already-existing seen-by and story-viewers endpoints:
//
//   GET /messages/{id}/reactions?after={user_id}&limit=50
//     -> [{ "user": <public user>, "emoji": "❤", "created_at": "..." }, ...]
//   GET /stories/{id}/viewers?after={user_id}&limit=50
//     -> [<public user>, ...]
//
// Entries are ordered by viewer user id ascending; `after` is the last user
// id of the previous page (omitted/0 for the first page) and a short page
// (< limit) is the last one. The parser below also tolerates a plain user
// array with an `emoji` field and an envelope ({items|users|viewers|
// reactions, next_cursor, has_more}) so a slightly different server shape
// does not break the modal.
export const VIEWER_PAGE_SIZE = 50;

export interface ViewerEntry {
  user: User;
  emoji?: string;
  created_at?: string;
}

export interface ViewerPage {
  entries: ViewerEntry[];
  /** Raw rows the server returned, before de-duplication/normalisation. */
  rawCount: number;
  /** Explicit cursor from an envelope response, when present. */
  nextCursor?: number | null;
  hasMore?: boolean;
}

type RecordLike = Record<string, unknown>;

const asRecord = (value: unknown): RecordLike =>
  value && typeof value === 'object' ? (value as RecordLike) : {};

const asId = (value: unknown): number => {
  const n = typeof value === 'string' ? Number(value) : (value as number);
  return Number.isFinite(n) && n > 0 ? n : 0;
};

function toUser(value: unknown): User | null {
  const r = asRecord(value);
  const id = asId(r.id);
  if (!id) return null;
  return {
    id,
    name: typeof r.name === 'string' && r.name ? r.name : typeof r.username === 'string' ? r.username : '',
    username: typeof r.username === 'string' ? r.username : '',
    avatar_id: asId(r.avatar_id) || undefined,
    badge: typeof r.badge === 'string' && r.badge ? r.badge : undefined,
    bio: typeof r.bio === 'string' && r.bio ? r.bio : undefined,
    online: typeof r.online === 'boolean' ? r.online : undefined,
    allow_invites: typeof r.allow_invites === 'boolean' ? r.allow_invites : undefined,
  };
}

function toEntry(value: unknown): ViewerEntry | null {
  const r = asRecord(value);
  const nested = r.user ?? r.reactor ?? r.actor ?? r.viewer;
  const user = toUser(nested ?? r);
  if (!user) return null;
  // A wrapper row may carry the profile fields flat next to user_id.
  if (!user.username && typeof r.username === 'string') user.username = r.username;
  if (!user.name && typeof r.name === 'string') user.name = r.name;
  return {
    user,
    emoji: typeof r.emoji === 'string' && r.emoji ? r.emoji : undefined,
    created_at: typeof r.created_at === 'string' ? r.created_at : undefined,
  };
}

export function normalizeViewerPage(payload: unknown): ViewerPage {
  const envelope = asRecord(payload);
  const rows = Array.isArray(payload)
    ? payload
    : [envelope.items, envelope.users, envelope.viewers, envelope.reactions, envelope.data].find(Array.isArray) ?? [];
  const entries: ViewerEntry[] = [];
  for (const row of rows as unknown[]) {
    const entry = toEntry(row);
    if (entry) entries.push(entry);
  }
  // `in`, not `??`: an explicit next_cursor:null means "no more pages".
  const cursorRaw = 'next_cursor' in envelope ? envelope.next_cursor
    : 'nextCursor' in envelope ? envelope.nextCursor
    : 'cursor' in envelope ? envelope.cursor : undefined;
  return {
    entries,
    rawCount: (rows as unknown[]).length,
    nextCursor: cursorRaw === undefined ? undefined : asId(cursorRaw) || null,
    hasMore: typeof envelope.has_more === 'boolean' ? envelope.has_more
      : typeof envelope.hasMore === 'boolean' ? envelope.hasMore : undefined,
  };
}

/** Append a page, de-duplicated by user id; fresher fields win in place. */
export function mergeViewerEntries(existing: ViewerEntry[], incoming: ViewerEntry[]): ViewerEntry[] {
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
 * envelope cursor wins, otherwise the last user id (the assumed contract);
 * a short page, has_more=false, or a cursor that fails to advance ends it.
 */
export function nextViewerCursor(page: ViewerPage, after: number, limit = VIEWER_PAGE_SIZE): number | null {
  if (page.hasMore === false || page.nextCursor === null) return null;
  if (page.rawCount < limit && page.nextCursor === undefined) return null;
  const cursor = page.nextCursor ?? page.entries.at(-1)?.user.id ?? 0;
  return cursor > after ? cursor : null;
}

export function viewerPagePath(base: string, after: number, limit = VIEWER_PAGE_SIZE): string {
  return after > 0 ? `${base}?after=${after}&limit=${limit}` : `${base}?limit=${limit}`;
}

/**
 * What the client already knows about who reacted, from the aggregated
 * reaction chips (embedded users, plus my own chip). Used as a placeholder
 * while the first page loads, as the whole list in demo mode, and as a
 * fallback if the endpoint is unavailable.
 */
export function seedReactionEntries(message: Pick<Message, 'reactions'>, me?: User): ViewerEntry[] {
  const out: ViewerEntry[] = [];
  for (const reaction of message.reactions ?? []) {
    for (const user of [...(reaction.users ?? []), ...(reaction.user ? [reaction.user] : [])])
      out.push({ user, emoji: reaction.emoji });
    if (reaction.mine && me) out.push({ user: me, emoji: reaction.emoji });
  }
  return mergeViewerEntries([], out);
}
