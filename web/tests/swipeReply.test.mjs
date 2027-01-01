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
  SWIPE_REPLY_THRESHOLD, SWIPE_REPLY_MAX_OFFSET,
  swipeReplyDirection, swipeReplyTravel, swipeReplyOffset,
  swipeReplyProgress, shouldSwipeReply, swipeAxis,
} = await load('src/swipeReply.ts');

test('direction: my right-side messages swipe left, others swipe right', () => {
  assert.equal(swipeReplyDirection(true), -1);
  assert.equal(swipeReplyDirection(false), 1);
  assert.equal(swipeReplyTravel(true, -40), 40, 'leftwards is progress for mine');
  assert.equal(swipeReplyTravel(true, 40), -40, 'rightwards is the wrong way for mine');
  assert.equal(swipeReplyTravel(false, 40), 40);
  assert.equal(swipeReplyTravel(false, -40), -40);
});

test('visual offset follows the drag, only in the reply direction', () => {
  assert.equal(swipeReplyOffset(true, -30), -30, 'mine moves left');
  assert.equal(swipeReplyOffset(false, 30), 30, 'theirs moves right');
  assert.equal(swipeReplyOffset(true, 30), 0, 'mine never moves right');
  assert.equal(swipeReplyOffset(false, -30), 0, 'theirs never moves left');
  assert.equal(swipeReplyOffset(true, 0), 0);
});

test('offset rubber-bands past the threshold and caps at the max', () => {
  assert.equal(swipeReplyOffset(false, SWIPE_REPLY_THRESHOLD), SWIPE_REPLY_THRESHOLD);
  const beyond = swipeReplyOffset(false, SWIPE_REPLY_THRESHOLD + 40);
  assert.ok(beyond > SWIPE_REPLY_THRESHOLD && beyond < SWIPE_REPLY_THRESHOLD + 40);
  assert.equal(swipeReplyOffset(false, 10000), SWIPE_REPLY_MAX_OFFSET);
  assert.equal(swipeReplyOffset(true, -10000), -SWIPE_REPLY_MAX_OFFSET);
});

test('threshold: releasing past it replies, short or wrong-way drags do not', () => {
  assert.equal(shouldSwipeReply(true, -SWIPE_REPLY_THRESHOLD, 0), true);
  assert.equal(shouldSwipeReply(false, SWIPE_REPLY_THRESHOLD, 0), true);
  assert.equal(shouldSwipeReply(true, -(SWIPE_REPLY_THRESHOLD - 1), 0), false);
  assert.equal(shouldSwipeReply(false, SWIPE_REPLY_THRESHOLD - 1, 0), false);
  assert.equal(shouldSwipeReply(true, SWIPE_REPLY_THRESHOLD + 50, 0), false, 'wrong way');
  assert.equal(shouldSwipeReply(false, -(SWIPE_REPLY_THRESHOLD + 50), 0), false, 'wrong way');
  assert.equal(shouldSwipeReply(false, SWIPE_REPLY_THRESHOLD, SWIPE_REPLY_THRESHOLD + 10), false, 'mostly vertical');
  assert.equal(swipeReplyProgress(true, -SWIPE_REPLY_THRESHOLD / 2), 0.5);
  assert.equal(swipeReplyProgress(false, 10000), 1);
  assert.equal(swipeReplyProgress(true, 10000), 0);
});

test('axis lock: taps stay taps, vertical drags scroll, horizontal drags swipe', () => {
  assert.equal(swipeAxis(0, 0), null);
  assert.equal(swipeAxis(4, 3), null, 'a tap/click never locks');
  assert.equal(swipeAxis(-9, 0), null);
  assert.equal(swipeAxis(-30, 5), 'horizontal');
  assert.equal(swipeAxis(30, -5), 'horizontal');
  assert.equal(swipeAxis(5, 40), 'vertical');
  assert.equal(swipeAxis(-12, 30), 'vertical', 'diagonal scroll still scrolls');
  assert.equal(swipeAxis(12, 11), 'vertical', 'near-diagonal is not a swipe');
});
