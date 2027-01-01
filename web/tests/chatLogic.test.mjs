import test from 'node:test';
import assert from 'node:assert/strict';
import ts from 'typescript';
import { readFile } from 'node:fs/promises';

async function load(path) {
  const source = await readFile(path, 'utf8');
  const javascript = ts.transpileModule(source, { compilerOptions: { module: ts.ModuleKind.ESNext, target: ts.ScriptTarget.ES2022 } }).outputText;
  return import('data:text/javascript;base64,' + Buffer.from(javascript).toString('base64'));
}
const { sortChats, makePendingChat, mergeServerChats, visibleChats, isEmptyPendingChat, isDeletedChat, isForced, normalizeIdentity, lineDirection, toggleReaction, reactionSignature, unseenReactions, serverReactionCount, serverReactionSignature, clearServerReactions, isViewSeenEvent, applyViewSeenEvent, applyStoryViewEvent } = await load('src/chatLogic.ts');
const sound = await load('src/sound.ts');

const msg = (id, at) => ({ id, conversation_id: 0, sender_id: 2, client_id: `c${id}`, kind: 'text', body: 'x', created_at: at });
const chat = (id, extra = {}) => ({ id, title: `chat-${id}`, kind: 'direct', visibility: 'private', owner_id: 1, ...extra });

test('conversation list: pinned first, then latest message first', () => {
  const chats = [
    chat(1, { last_message: msg(10, '2027-01-01T10:00:00Z') }),
    chat(2, { pinned: true, last_message: msg(11, '2027-01-01T09:00:00Z') }),
    chat(3, { last_message: msg(12, '2027-01-01T12:00:00Z') }),
    chat(4, { pinned: true, last_message: msg(13, '2027-01-01T11:00:00Z') }),
    chat(5),
  ];
  assert.deepEqual(sortChats(chats).map(c => c.id), [4, 2, 3, 1, 5]);
  // An optimistic (unsent) message reorders immediately on send.
  const sent = chats.map(c => c.id === 1 ? { ...c, last_message: msg(-1, '2027-01-01T13:00:00Z') } : c);
  assert.deepEqual(sortChats(sent).map(c => c.id), [4, 2, 1, 3, 5]);
});

test('opening a direct chat is local-only until the first message', () => {
  const contact = { id: 7, name: 'نگار', username: 'negar', avatar_id: 3, online: true };
  const pending = makePendingChat('@Negar', contact, 123456);
  assert.ok(pending.id < 0, 'negative id cannot collide with a server id');
  assert.equal(pending.local_only, true);
  assert.equal(pending.pending_identity, '@Negar');
  assert.equal(pending.title, 'نگار');
  assert.equal(normalizeIdentity(' @Negar '), 'negar');
  // A server sync must not wipe the pending chat before its first message.
  const merged = mergeServerChats([pending, chat(1)], [chat(1), chat(2)]);
  assert.deepEqual(merged.map(c => c.id).sort((a, b) => a - b), [pending.id, 1, 2]);
});

test('sync keeps an unacknowledged optimistic last message', () => {
  const local = [chat(1, { last_message: msg(-5, '2027-01-01T12:00:00Z') })];
  const server = [chat(1, { last_message: msg(9, '2027-01-01T10:00:00Z') })];
  assert.equal(mergeServerChats(local, server)[0].last_message.id, -5);
});

test('deleted/cleared chats do not resurrect on sync', () => {
  const server = [chat(1, { last_message: msg(10, '2027-01-01T10:00:00Z') }), chat(2)];
  // Soft tombstone: same state stays deleted, a genuinely newer message returns.
  assert.deepEqual(mergeServerChats([], server, { 1: { last: 10 } }).map(c => c.id), [2]);
  const newer = [chat(1, { last_message: msg(11, '2027-01-01T11:00:00Z') })];
  assert.deepEqual(mergeServerChats([], newer, { 1: { last: 10 } }).map(c => c.id), [1]);
  // Hard tombstone (both sides deleted / server 404): never resurrects.
  assert.equal(isDeletedChat(newer[0], { 1: { last: 10, hard: true } }), true);
  assert.deepEqual(mergeServerChats([], newer, { 1: { last: 10, hard: true } }), []);
});

test('forced membership flag is recognised under either name', () => {
  assert.equal(isForced(chat(1, { forced: true })), true);
  assert.equal(isForced(chat(1, { forced_membership: true })), true);
  assert.equal(isForced(chat(1)), false);
});

test('chat sound defaults on and persists the off switch', () => {
  const store = new Map();
  globalThis.localStorage = {
    getItem: k => store.get(k) ?? null,
    setItem: (k, v) => store.set(k, v),
  };
  try {
    assert.equal(sound.chatSoundEnabled(), true);
    sound.setChatSoundEnabled(false);
    assert.equal(store.get('baam-chat-sound'), 'off');
    assert.equal(sound.chatSoundEnabled(), false);
    sound.setChatSoundEnabled(true);
    assert.equal(sound.chatSoundEnabled(), true);
  } finally { delete globalThis.localStorage; }
});

test('no spinner outside the initial sign-in action', async () => {
  for (const file of ['src/App.tsx', 'src/Panels.tsx', 'src/Composer.tsx', 'src/Details.tsx', 'src/MessageBubble.tsx', 'src/useMessenger.ts']) {
    const source = await readFile(file, 'utf8');
    assert.ok(!source.includes('Spinner'), `${file} must load silently`);
    assert.ok(!/\bloading\b/.test(source.replace(/loading="lazy"/g, '')), `${file} must not gate UI on loading`);
  }
});

test('per-line direction: Persian RTL, English/numbers/links LTR, emoji is neutral', () => {
  assert.equal(lineDirection('سلام دنیا'), 'rtl');
  assert.equal(lineDirection('Hello world'), 'ltr');
  assert.equal(lineDirection('😊 سلام'), 'rtl');
  assert.equal(lineDirection('😊 Hello'), 'ltr');
  assert.equal(lineDirection('12345'), 'ltr');
  assert.equal(lineDirection('۱۲۳۴۵'), 'ltr');
  assert.equal(lineDirection('https://example.com سلام'), 'ltr');
  assert.equal(lineDirection('www.example.com'), 'ltr');
  assert.equal(lineDirection('سلام https://example.com'), 'rtl');
  assert.equal(lineDirection('مرحبا بالعالم'), 'rtl');
  assert.equal(lineDirection('😊😊'), 'auto');
  assert.equal(lineDirection(''), 'auto');
});

test('tapping my own reaction again removes it; another emoji moves it', () => {
  const start = [{ emoji: '❤', count: 2, mine: true }, { emoji: '👍', count: 1, mine: false }];
  assert.deepEqual(toggleReaction(start, ''), [{ emoji: '❤', count: 1, mine: false }, { emoji: '👍', count: 1, mine: false }]);
  assert.deepEqual(toggleReaction(start, '❤'), toggleReaction(start, ''));
  assert.deepEqual(toggleReaction(start, '👍'), [{ emoji: '❤', count: 1, mine: false }, { emoji: '👍', count: 2, mine: true }]);
  assert.deepEqual(toggleReaction([], '🔥'), [{ emoji: '🔥', count: 1, mine: true }]);
  assert.deepEqual(toggleReaction(null, '❤'), [{ emoji: '❤', count: 1, mine: true }]);
  assert.deepEqual(toggleReaction(undefined, '❤'), [{ emoji: '❤', count: 1, mine: true }]);
  assert.deepEqual(toggleReaction([{ emoji: '🔥', count: 1, mine: true }], ''), []);
});

test('unseen reactions: only others, only growth past the acknowledged signature', () => {
  const mine = (id, reactions, extra = {}) => ({ ...msg(id, '2027-01-01T10:00:00Z'), sender_id: 1, reactions, ...extra });
  const before = mine(5, [{ emoji: '❤', count: 1, mine: true }]);
  // My own reaction alone never notifies; unbaselined messages never flood.
  assert.deepEqual(unseenReactions([before], 1, { 5: reactionSignature(before) }), []);
  assert.deepEqual(unseenReactions([mine(6, [{ emoji: '🔥', count: 3, mine: false }])], 1, {}), []);
  // A new reaction from someone else after the baseline is unseen, once.
  const after = mine(5, [{ emoji: '❤', count: 2, mine: true }, { emoji: '👍', count: 1, mine: false }]);
  const queue = unseenReactions([after], 1, { 5: reactionSignature(before) });
  assert.equal(queue.length, 1);
  assert.equal(queue[0].count, 2);
  assert.deepEqual(queue[0].emojis, ['❤', '👍']);
  // Acknowledging (re-baselining) clears it; removal does not re-notify.
  assert.deepEqual(unseenReactions([after], 1, { 5: reactionSignature(after) }), []);
  assert.deepEqual(unseenReactions([before], 1, { 5: reactionSignature(after) }), []);
  // Reactions on other people's messages are not mine to be notified about.
  assert.deepEqual(unseenReactions([{ ...after, sender_id: 2 }], 1, { 5: '' }), []);
});

test('unseen reactions: server flags and chat counts are honoured', () => {
  const flagged = { ...msg(7, '2027-01-01T10:00:00Z'), sender_id: 1, reactions: [{ emoji: '😂', count: 1, mine: false, users: [{ id: 9, name: 'سارا', username: 'sara' }] }], has_unseen_reactions: true };
  const queue = unseenReactions([flagged], 1, {});
  assert.equal(queue.length, 1);
  assert.equal(queue[0].name, 'سارا');
  assert.deepEqual(queue[0].emojis, ['😂']);
  const c = chat(3, { reaction_unread_count: 2, latest_reaction: { id: 4, emoji: '😂', message_id: 7, conversation_id: 3, reactor: { id: 9, name: 'سارا', username: 'sara' }, text: 'سارا با 😂 به پیام شما واکنش نشان داد' } });
  assert.equal(serverReactionCount(c), 2);
  assert.equal(serverReactionCount(chat(4)), undefined);
  // Acknowledged server state does not resurrect on the next sync.
  const merged = mergeServerChats([], [c], {}, { 3: serverReactionSignature(c) });
  assert.equal(serverReactionCount(merged[0]), 0);
  assert.equal(merged[0].latest_reaction, undefined);
  // A genuinely newer server state (different signature) still shows.
  const newer = chat(3, { reaction_unread_count: 3, latest_reaction: { emoji: '🔥', message_id: 8 } });
  assert.equal(serverReactionCount(mergeServerChats([], [newer], {}, { 3: serverReactionSignature(c) })[0]), 3);
  assert.equal(serverReactionCount(clearServerReactions(c)), 0);
});

test('unseen notice list queues each reacted message with reactor name', () => {
  const m1 = { ...msg(11, '2027-01-01T10:00:00Z'), sender_id: 1, reactions: [{ emoji: '❤', count: 1, mine: false }] };
  const m2 = { ...msg(12, '2027-01-01T11:00:00Z'), sender_id: 1, reactions: [{ emoji: '🔥', count: 1, mine: false }] };
  const c = chat(5, { reaction_unread_count: 2, unseen_reactions: [
    { id: 1, message_id: 11, conversation_id: 5, emoji: '❤', reactor: { id: 9, name: 'سارا', username: 'sara' } },
    { id: 2, message_id: 12, conversation_id: 5, emoji: '🔥', reactor: { id: 8, name: 'علی', username: 'ali' } },
  ] });
  // Even with local baselines already at the current signature, explicit
  // unseen notices queue oldest-first for sequential @ taps.
  const queue = unseenReactions([m2, m1], 1, { 11: reactionSignature(m1), 12: reactionSignature(m2) }, c);
  assert.deepEqual(queue.map(u => [u.message.id, u.name, u.emojis[0]]), [[11, 'سارا', '❤'], [12, 'علی', '🔥']]);
});

test('realtime seen: message.read cursor patches counts in place, deduped', () => {
  const reader = { id: 9, name: 'سارا', username: 'sara' };
  const mine = (id, extra = {}) => ({ ...msg(id, '2027-01-01T10:00:00Z'), sender_id: 1, seen_count: 0, seen_by: [], views: 0, ...extra });
  const list = [mine(5), mine(6), mine(7), { ...mine(8), sender_id: 9 }];
  const event = { type: 'message.read', conversation_id: 3, user_id: 9, message_id: 6, reader };
  const first = applyViewSeenEvent(list, event, 1);
  assert.equal(first.handled, true);
  // Up to the cursor only; the reader's own message is never self-seen.
  assert.deepEqual(first.messages.map(m => m.seen_count), [1, 1, 0, 0]);
  assert.deepEqual(first.messages[0].seen_by, [reader]);
  // The server re-emits read even for an unchanged cursor: no double count,
  // and the identical array comes back so nothing re-renders.
  const again = applyViewSeenEvent(first.messages, event, 1);
  assert.equal(again.messages, first.messages);
  // A capped seen_by list cannot prove the reader is new: leave the count
  // for the next authoritative fetch instead of overcounting.
  const capped = [mine(5, { seen_count: 80, seen_by: [reader] })];
  const other = { type: 'message.read', conversation_id: 3, user_id: 8, message_id: 5, reader: { id: 8, name: 'علی', username: 'ali' } };
  assert.equal(applyViewSeenEvent(capped, other, 1).messages, capped);
  // The server's exact mark-read shape: seen_count is for the cursor
  // message; earlier messages still gain the reader in place.
  const serverShape = applyViewSeenEvent(list, { ...event, seen_count: 1 }, 1);
  assert.deepEqual(serverShape.messages.map(m => m.seen_count), [1, 1, 0, 0]);
  // Explicit counts from the server win and never regress.
  const explicit = applyViewSeenEvent(list, { type: 'message.seen', conversation_id: 3, message_id: 7, seen_count: 4 }, 1);
  assert.equal(explicit.messages[2].seen_count, 4);
  assert.equal(applyViewSeenEvent(explicit.messages, { type: 'message.seen', message_id: 7, seen_count: 2 }, 1).messages, explicit.messages);
});

test('realtime views: explicit counts, bare notices, and self-view handling', () => {
  const post = (id, views) => ({ ...msg(id, '2027-01-01T10:00:00Z'), sender_id: 1, views, seen_count: 0, seen_by: [] });
  const list = [post(5, 3), post(6, 0)];
  // The server's exact batched broadcast shape.
  assert.deepEqual(
    applyViewSeenEvent(list, { type: 'message.views.updated', conversation_id: 3, items: [{ message_id: 5, views: 4 }, { message_id: 6, views: 1 }] }, 1).messages.map(m => m.views),
    [4, 1]);
  // Explicit per-message counts (single, list and map shapes).
  assert.equal(applyViewSeenEvent(list, { type: 'message.viewed', conversation_id: 3, message_id: 5, views: 9 }, 1).messages[0].views, 9);
  assert.deepEqual(
    applyViewSeenEvent(list, { type: 'message.views', conversation_id: 3, updates: [{ message_id: 5, view_count: 4 }, { id: 6, views: 2 }] }, 1).messages.map(m => m.views),
    [4, 2]);
  assert.deepEqual(
    applyViewSeenEvent(list, { type: 'conversation.views', conversation_id: 3, views_by_message: { 5: 7, 6: 1 } }, 1).messages.map(m => m.views),
    [7, 1]);
  // Bare "X viewed Y" increments once per viewer; repeats are remembered.
  const bare = { type: 'message.viewed', conversation_id: 3, message_id: 5, user_id: 9 };
  const once = applyViewSeenEvent(list, bare, 1, new Set());
  assert.equal(once.messages[0].views, 4);
  assert.deepEqual(once.counted, ['5:9']);
  assert.equal(applyViewSeenEvent(once.messages, bare, 1, new Set(once.counted)).messages, once.messages);
  // My own view is already in the fetch that recorded it: no double count.
  assert.equal(applyViewSeenEvent(list, { ...bare, user_id: 1 }, 1).messages, list);
  // The sender never counts as a viewer of their own post.
  assert.equal(applyViewSeenEvent([{ ...post(5, 3), sender_id: 9 }], bare, 1).messages[0].views, 3);
  // Reaction-notification seen events are not message counts.
  assert.equal(isViewSeenEvent({ type: 'reaction.notifications.seen', count: 2 }), false);
  assert.equal(applyViewSeenEvent(list, { type: 'reaction.notifications.seen', count: 2 }, 1).handled, false);
  assert.equal(applyViewSeenEvent(list, { type: 'message.viewed', conversation_id: 3 }, 1).handled, false);
});

test('realtime story views patch in place; sync never regresses counts', () => {
  const stories = [{ id: 4, user_id: 1, view_count: 2 }, { id: 5, user_id: 9, view_count: 0 }];
  const bare = { type: 'story.viewed', story_id: 4, user_id: 9 };
  const once = applyStoryViewEvent(stories, bare, 1, new Set());
  assert.equal(once.stories[0].view_count, 3);
  assert.equal(applyStoryViewEvent(once.stories, bare, 1, new Set(once.counted)).stories, once.stories);
  assert.equal(applyStoryViewEvent(stories, { type: 'story.views', story_id: 4, view_count: 11 }, 1).stories[0].view_count, 11);
  // A conversation-list sync older than a realtime patch keeps the counts.
  const local = [chat(3, { last_message: { ...msg(5, '2027-01-01T10:00:00Z'), views: 9, seen_count: 4 } })];
  const server = [chat(3, { last_message: { ...msg(5, '2027-01-01T10:00:00Z'), views: 7, seen_count: 2 } })];
  const merged = mergeServerChats(local, server);
  assert.equal(merged[0].last_message.views, 9);
  assert.equal(merged[0].last_message.seen_count, 4);
});

test('pending direct chat is not a conversation until the first message', () => {
  const pending = makePendingChat('@Negar', undefined, 999);
  // Not in the visible list / count.
  assert.deepEqual(visibleChats([pending, chat(1)]).map(c => c.id), [1]);
  // Leaving it empty drops it; a draft, a message or a queued send keeps it.
  assert.equal(isEmptyPendingChat(pending, {}, {}, new Set()), true);
  assert.equal(isEmptyPendingChat(pending, { [pending.id]: 'سلام' }, {}, new Set()), false);
  assert.equal(isEmptyPendingChat(pending, {}, { [pending.id]: [{}] }, new Set()), false);
  assert.equal(isEmptyPendingChat(pending, {}, {}, new Set([pending.id])), false);
  assert.equal(isEmptyPendingChat(chat(1), {}, {}, new Set()), false);
});
