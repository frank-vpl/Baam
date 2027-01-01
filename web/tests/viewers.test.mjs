import test from 'node:test';
import assert from 'node:assert/strict';
import ts from 'typescript';
import { readFile } from 'node:fs/promises';

async function load(path) {
  const source = await readFile(path, 'utf8');
  const javascript = ts.transpileModule(source, { compilerOptions: { module: ts.ModuleKind.ESNext, target: ts.ScriptTarget.ES2022 } }).outputText;
  return import('data:text/javascript;base64,' + Buffer.from(javascript).toString('base64'));
}
const { VIEWER_PAGE_SIZE, normalizeViewerPage, mergeViewerEntries, nextViewerCursor, viewerPagePath, seedReactionEntries } = await load('src/viewers.ts');

const user = id => ({ id, name: `user-${id}`, username: `u${id}` });
const pageOf = ids => normalizeViewerPage(ids.map(id => ({ user: user(id), emoji: '❤' })));

test('reaction viewers page: {user, emoji} rows keep emoji and profile', () => {
  const page = normalizeViewerPage([
    { user: { id: 7, name: 'سارا', username: 'sara', avatar_id: 3, badge: 'blue', bio: 'سلام', online: true }, emoji: '🔥', created_at: '2027-01-01T10:00:00Z' },
    { user: user(9), emoji: '👍' },
  ]);
  assert.equal(page.rawCount, 2);
  assert.deepEqual(page.entries.map(e => [e.user.id, e.emoji]), [[7, '🔥'], [9, '👍']]);
  assert.equal(page.entries[0].user.avatar_id, 3);
  assert.equal(page.entries[0].user.online, true);
});

test('story viewers page: plain public-user array', () => {
  const page = normalizeViewerPage([user(2), user(5)]);
  assert.deepEqual(page.entries.map(e => e.user.id), [2, 5]);
  assert.equal(page.entries[0].emoji, undefined);
});

test('tolerated shapes: flat emoji on the user, reactor wrapper, envelope', () => {
  assert.equal(normalizeViewerPage([{ ...user(3), emoji: '😂' }]).entries[0].emoji, '😂');
  assert.equal(normalizeViewerPage([{ reactor: user(4), emoji: '👏' }]).entries[0].user.id, 4);
  const envelope = normalizeViewerPage({ items: [{ user: user(8), emoji: '❤' }], next_cursor: 8, has_more: true });
  assert.equal(envelope.entries[0].user.id, 8);
  assert.equal(envelope.nextCursor, 8);
  assert.equal(envelope.hasMore, true);
  assert.deepEqual(normalizeViewerPage(null).entries, []);
  assert.deepEqual(normalizeViewerPage({ ok: true }).entries, []);
  assert.deepEqual(normalizeViewerPage([{ emoji: '❤' }]).entries, [], 'rows without a user are dropped');
});

test('cursor pagination: after = last user id, short page ends the list', () => {
  const full = pageOf(Array.from({ length: VIEWER_PAGE_SIZE }, (_, i) => i + 1));
  assert.equal(nextViewerCursor(full, 0), VIEWER_PAGE_SIZE);
  const next = pageOf(Array.from({ length: VIEWER_PAGE_SIZE }, (_, i) => VIEWER_PAGE_SIZE + i + 1));
  assert.equal(nextViewerCursor(next, VIEWER_PAGE_SIZE), VIEWER_PAGE_SIZE * 2);
  assert.equal(nextViewerCursor(pageOf([101, 102]), VIEWER_PAGE_SIZE * 2), null, 'short page is last');
  assert.equal(nextViewerCursor(pageOf([]), 0), null);
  assert.equal(viewerPagePath('/stories/4/viewers', 0), '/stories/4/viewers?limit=50');
  assert.equal(viewerPagePath('/messages/9/reactions', 50), '/messages/9/reactions?after=50&limit=50');
});

test('envelope cursor/has_more win, and a stuck cursor ends instead of looping', () => {
  const rows = Array.from({ length: VIEWER_PAGE_SIZE }, (_, i) => ({ user: user(i + 1), emoji: '❤' }));
  assert.equal(nextViewerCursor(normalizeViewerPage({ items: rows, next_cursor: 999 }), 0), 999);
  assert.equal(nextViewerCursor(normalizeViewerPage({ items: rows, next_cursor: null }), 0), null);
  assert.equal(nextViewerCursor(normalizeViewerPage({ items: rows, has_more: false }), 0), null);
  assert.equal(nextViewerCursor(pageOf(Array.from({ length: VIEWER_PAGE_SIZE }, (_, i) => i + 1)), VIEWER_PAGE_SIZE), null);
});

test('merging pages de-duplicates by user and refreshes emoji/profile', () => {
  const first = pageOf([1, 2, 3]).entries;
  const overlap = normalizeViewerPage([
    { user: { ...user(3), name: 'تازه' }, emoji: '🔥' },
    { user: user(4), emoji: '👍' },
  ]).entries;
  const merged = mergeViewerEntries(first, overlap);
  assert.deepEqual(merged.map(e => e.user.id), [1, 2, 3, 4]);
  assert.equal(merged[2].emoji, '🔥');
  assert.equal(merged[2].user.name, 'تازه');
  assert.equal(mergeViewerEntries(first, []), first);
});

test('seed entries come from embedded reaction users plus my own chip', () => {
  const me = user(1);
  const message = { reactions: [
    { emoji: '❤', count: 2, mine: true, users: [user(7)] },
    { emoji: '🔥', count: 1, mine: false, user: user(8) },
    { emoji: '👍', count: 5, mine: false },
  ] };
  assert.deepEqual(seedReactionEntries(message, me).map(e => [e.user.id, e.emoji]), [[7, '❤'], [1, '❤'], [8, '🔥']]);
  assert.deepEqual(seedReactionEntries({}, me), []);
});
