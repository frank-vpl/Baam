import test from 'node:test';
import assert from 'node:assert/strict';
import ts from 'typescript';
import { readFile } from 'node:fs/promises';

async function load(path) {
  const source = await readFile(path, 'utf8');
  const javascript = ts.transpileModule(source, { compilerOptions: { module: ts.ModuleKind.ESNext, target: ts.ScriptTarget.ES2022 } }).outputText;
  return import('data:text/javascript;base64,' + Buffer.from(javascript).toString('base64'));
}
const {
  BAN_PAGE_SIZE, normalizeBanPage, mergeBanEntries, nextBanCursor, emptyBanCursor,
  banListPath, unbanAttempts, isMissingBanRoute, isBannedChat, markChatBanned,
  clearChatBanned, isBannedError, bannedNotice, canManageBans, canRemoveMembers, isBanEvent,
} = await load('src/bans.ts');
const { mergeServerChats } = await load('src/chatLogic.ts');

const user = id => ({ id, name: `user-${id}`, username: `u${id}` });
const group = extra => ({ id: 5, title: 'g', kind: 'group', visibility: 'public', owner_id: 1, ...extra });

test('ban page: {user, banned_by, created_at} rows keep profile and meta', () => {
  const page = normalizeBanPage([
    { id: 31, user: { ...user(7), avatar_id: 3, badge: 'blue' }, banned_by: user(1), created_at: '2027-01-01T10:00:00Z', reason: 'اسپم' },
    { user: user(9), banned_by: 2, banned_at: '2027-01-02T10:00:00Z' },
  ]);
  assert.equal(page.rawCount, 2);
  assert.deepEqual(page.entries.map(e => e.user.id), [7, 9]);
  assert.equal(page.entries[0].id, 31);
  assert.equal(page.entries[0].bannedBy.name, 'user-1');
  assert.equal(page.entries[0].reason, 'اسپم');
  assert.equal(page.entries[1].bannedById, 2);
  assert.equal(page.entries[1].created_at, '2027-01-02T10:00:00Z');
});

test('ban page: the exact server row {ban:{user_id,banned_by,created_at}, user}', () => {
  const page = normalizeBanPage([
    { ban: { conversation_id: 5, user_id: 7, banned_by: 1, created_at: '2027-01-01T10:00:00Z' }, user: user(7) },
    { ban: { conversation_id: 5, user_id: 9, banned_by: 1, created_at: '2027-01-02T10:00:00Z' } },
  ]);
  assert.deepEqual(page.entries.map(e => e.user.id), [7, 9], 'a row whose account is gone still lists by user_id');
  assert.equal(page.entries[0].bannedById, 1);
  assert.equal(page.entries[0].created_at, '2027-01-01T10:00:00Z');
});

test('ban page tolerated shapes: flat user, user_id wrapper, envelopes', () => {
  assert.deepEqual(normalizeBanPage([user(2), user(5)]).entries.map(e => e.user.id), [2, 5]);
  const flat = normalizeBanPage([{ user_id: 4, name: 'سارا', username: 'sara', removed_by_id: 1 }]);
  assert.equal(flat.entries[0].user.name, 'سارا');
  assert.equal(flat.entries[0].bannedById, 1);
  for (const key of ['bans', 'banned_members', 'removed_members', 'items', 'data']) {
    const page = normalizeBanPage({ [key]: [{ user: user(8) }], next_cursor: 8, has_more: true, total: 40 });
    assert.equal(page.entries[0].user.id, 8, key);
    assert.equal(page.nextCursor, 8, key);
    assert.equal(page.total, 40, key);
  }
  assert.deepEqual(normalizeBanPage(null).entries, []);
  assert.deepEqual(normalizeBanPage({ ok: true }).entries, []);
  assert.deepEqual(normalizeBanPage([{ reason: 'x' }]).entries, [], 'rows without a user are dropped');
});

test('ban pagination: full page advances every cursor dialect, short page ends', () => {
  const rows = Array.from({ length: BAN_PAGE_SIZE }, (_, i) => ({ id: 100 + i, user: user(i + 1) }));
  const next = nextBanCursor(normalizeBanPage(rows), emptyBanCursor());
  assert.deepEqual(next, { after: BAN_PAGE_SIZE, before: 100 + BAN_PAGE_SIZE - 1, offset: BAN_PAGE_SIZE, explicit: undefined });
  const path = banListPath(5, 'bans', next);
  assert.match(path, /^\/conversations\/5\/bans\?/);
  assert.match(path, new RegExp(`after=${BAN_PAGE_SIZE}`));
  assert.match(path, /before=149/);
  assert.match(path, /offset=50/);
  assert.equal(banListPath(5, 'bans', emptyBanCursor()), '/conversations/5/bans?limit=50');
  assert.equal(nextBanCursor(normalizeBanPage([{ user: user(1) }]), emptyBanCursor()), null, 'short page is last');
  assert.equal(nextBanCursor(normalizeBanPage([]), emptyBanCursor()), null);
  assert.equal(nextBanCursor(normalizeBanPage({ items: rows, has_more: false }), emptyBanCursor()), null);
  assert.equal(nextBanCursor(normalizeBanPage({ items: rows, next_cursor: null }), emptyBanCursor()), null);
  const explicit = nextBanCursor(normalizeBanPage({ items: rows, next_cursor: 999 }), emptyBanCursor());
  assert.equal(explicit.explicit, 999);
  assert.match(banListPath(5, 'banned-members', explicit), /cursor=999/);
});

test('merging ban pages de-duplicates by user', () => {
  const first = normalizeBanPage([{ user: user(1) }, { user: user(2) }]).entries;
  const overlap = normalizeBanPage([{ user: { ...user(2), name: 'تازه' } }, { user: user(3) }]).entries;
  const merged = mergeBanEntries(first, overlap);
  assert.deepEqual(merged.map(e => e.user.id), [1, 2, 3]);
  assert.equal(merged[1].user.name, 'تازه');
  assert.equal(mergeBanEntries(first, []), first);
});

test('unban attempts: canonical DELETE first, preferred base wins, fallbacks last', () => {
  const attempts = unbanAttempts(5, 7);
  assert.deepEqual(attempts[0], { path: '/conversations/5/bans/7', method: 'DELETE' });
  assert.ok(attempts.some(a => a.path === '/conversations/5/banned-members/7' && a.method === 'DELETE'));
  assert.ok(attempts.some(a => a.path === '/conversations/5/members/7/unban' && a.method === 'POST'));
  assert.equal(unbanAttempts(5, 7, 'removed-members')[0].path, '/conversations/5/removed-members/7');
  assert.equal(isMissingBanRoute({ status: 404 }), true);
  assert.equal(isMissingBanRoute({ status: 405 }), true);
  assert.equal(isMissingBanRoute({ status: 403 }), false, 'permission answers are never masked');
  assert.equal(isMissingBanRoute(new Error('offline')), false);
});

test('banned state flags: every server spelling, never for direct chats', () => {
  for (const extra of [
    { banned: true }, { is_banned: true }, { am_banned: true },
    { banned_from_conversation: true }, { my_ban: true }, { my_ban: { reason: 'x' } },
    { ban: { created_at: '2027-01-01' } }, { membership_status: 'banned' },
    { member_status: 'removed' }, { my_status: 'kicked' },
  ]) assert.equal(isBannedChat(group(extra)), true, JSON.stringify(extra));
  assert.equal(isBannedChat(group({})), false);
  assert.equal(isBannedChat(group({ banned: false, membership_status: 'member' })), false);
  assert.equal(isBannedChat({ ...group({ banned: true }), kind: 'direct' }), false);
  assert.equal(isBannedChat(null), false);
  const marked = markChatBanned(group({ can_post: true }));
  assert.equal(isBannedChat(marked), true);
  assert.equal(marked.can_post, false);
  assert.equal(isBannedChat(clearChatBanned(marked)), false);
});

test('banned errors: code, flag, Persian and English refusals; not other failures', () => {
  assert.equal(isBannedError({ status: 403, code: 'conversation_banned', message: 'no' }), true);
  assert.equal(isBannedError({ status: 403, banned: true, message: 'no' }), true);
  assert.equal(isBannedError({ status: 403, message: 'شما از این گروه مسدود شده‌اید' }), true);
  assert.equal(isBannedError({ status: 403, message: 'you are banned from this channel' }), true);
  assert.equal(isBannedError({ status: 403, message: 'chat permission denied: post' }), false);
  assert.equal(isBannedError({ status: 404, message: 'banned user not found' }), false);
  assert.equal(isBannedError(new Error('offline')), false);
  assert.match(bannedNotice('group'), /از این گروه حذف و مسدود شده‌اید/);
  assert.match(bannedNotice('channel'), /از این کانال حذف و مسدود شده‌اید/);
  assert.match(bannedNotice('channel', 'en'), /banned from this channel/);
});

test('who manages bans: owner or remove_members/manage_admins admin only', () => {
  assert.equal(canManageBans(group({}), 1), true, 'owner');
  assert.equal(canManageBans(group({ my_permissions: '{"remove_members":true}' }), 9), true);
  assert.equal(canManageBans(group({ my_permissions: '{"manage_admins":true}' }), 9), true);
  assert.equal(canManageBans(group({ my_permissions: '{"post":true}' }), 9), false);
  assert.equal(canManageBans(group({ my_permissions: 'not json' }), 9), false);
  assert.equal(canManageBans({ ...group({}), kind: 'direct' }, 1), false);
  assert.equal(canManageBans({ ...group({}), kind: 'channel' }, 1), true);
  assert.equal(canManageBans(group({}), 9, '{"admin.settings":true}'), true, 'global admin');
  assert.equal(canManageBans(group({}), 9, '{"*":true}'), true, 'global owner role');
  assert.equal(canManageBans(group({}), 9, '{"admin.users":true}'), false);
  // Removing is narrower than viewing/unbanning the list.
  assert.equal(canRemoveMembers(group({}), 1), true, 'owner');
  assert.equal(canRemoveMembers(group({ my_permissions: '{"remove_members":true}' }), 9), true);
  assert.equal(canRemoveMembers(group({ my_permissions: '{"manage_admins":true}' }), 9), false);
});

test('realtime ban events: mine counts, reactions and other people do not', () => {
  assert.equal(isBanEvent({ type: 'conversation.banned', conversation_id: 5, user_id: 9 }, 9), true);
  assert.equal(isBanEvent({ type: 'member.removed', conversation_id: 5 }, 9), true);
  assert.equal(isBanEvent({ type: 'conversation.member_kicked', user_id: 3 }, 9), false);
  assert.equal(isBanEvent({ type: 'reaction.notification.removed', conversation_id: 5 }, 9), false);
  assert.equal(isBanEvent({ type: 'message.deleted', conversation_id: 5 }, 9), false);
  assert.equal(isBanEvent({ type: 'conversation.unbanned', user_id: 9 }, 9), false);
});

test('a banned chat survives sync after the server stops listing it', () => {
  const banned = markChatBanned(group({}));
  const merged = mergeServerChats([banned], [], {});
  assert.deepEqual(merged.map(c => c.id), [5]);
  // Deleting it locally (tombstone) still wins, and a server copy replaces it.
  assert.deepEqual(mergeServerChats([banned], [], { 5: { last: 0, hard: true } }), []);
  const rejoined = mergeServerChats([banned], [group({})], {});
  assert.equal(isBannedChat(rejoined[0]), false);
});
