import test from 'node:test';
import assert from 'node:assert/strict';
import ts from 'typescript';
import { readFile } from 'node:fs/promises';
async function load(path) {
  const source = await readFile(path, 'utf8');
  const javascript = ts.transpileModule(source, { compilerOptions: { module: ts.ModuleKind.ESNext, target: ts.ScriptTarget.ES2022 } }).outputText;
  return import('data:text/javascript;base64,' + Buffer.from(javascript).toString('base64'));
}
const { REACTION_PALETTE, allowedReactions } = await load('src/reactions.ts');
test('full palette by default, admin subset respected', () => {
  assert.equal(REACTION_PALETTE.length, 32);
  assert.deepEqual(allowedReactions(undefined), REACTION_PALETTE);
  assert.deepEqual(allowedReactions(''), REACTION_PALETTE);
  assert.deepEqual(allowedReactions('not json'), REACTION_PALETTE);
  assert.deepEqual(allowedReactions('["🔥","🖕"]'), ['🔥', '🖕']);
  assert.deepEqual(allowedReactions([]), REACTION_PALETTE);
});
