import test from 'node:test';
import assert from 'node:assert/strict';
import ts from 'typescript';
import { readFile } from 'node:fs/promises';
const source = await readFile('src/availability.ts', 'utf8');
const javascript = ts.transpileModule(source, { compilerOptions: { module: ts.ModuleKind.ESNext, target: ts.ScriptTarget.ES2022 } }).outputText;
const { normalizeUsername, isValidUsername, shouldCheckAvailability, availabilityPath, isTakenResponse, isTakenError, TAKEN_FA, USERNAME_PATTERN } =
  await import('data:text/javascript;base64,' + Buffer.from(javascript).toString('base64'));

test('normalizes like the server (trim, strip @, lowercase)', () => {
  assert.equal(normalizeUsername('  @Hossein_P '), 'hossein_p');
  assert.equal(normalizeUsername('baam'), 'baam');
  assert.equal(normalizeUsername('Sami'), 'sami');
});

test('validates the shared username pattern', () => {
  for (const ok of ['abc', 'Sami', '@Sami', 'a1_', 'hossein_pira', 'a'.repeat(32)]) assert.equal(isValidUsername(ok), true, ok);
  assert.match('Sami', new RegExp(`^${USERNAME_PATTERN}$`));
  assert.match(' @Sami ', new RegExp(`^${USERNAME_PATTERN}$`));
  for (const bad of ['', 'ab', '1abc', '_abc', 'a-b', 'a b', 'نام', 'a'.repeat(33)]) assert.equal(isValidUsername(bad), false, bad);
});

test('only checks changed, well-formed values', () => {
  assert.equal(shouldCheckAvailability('new_name'), true);
  assert.equal(shouldCheckAvailability('new_name', 'old_name'), true);
  // Keeping your own username/slug is never taken, in any casing/@ form.
  assert.equal(shouldCheckAvailability('hossein', 'hossein'), false);
  assert.equal(shouldCheckAvailability('@Hossein', 'hossein'), false);
  assert.equal(shouldCheckAvailability(''), false);
  assert.equal(shouldCheckAvailability('ab'), false);
  assert.equal(shouldCheckAvailability('bad-name'), false);
});

test('builds the availability path per kind', () => {
  assert.equal(availabilityPath('user', '@Hossein'), '/availability?kind=user&value=hossein');
  assert.equal(availabilityPath('conversation', 'my_channel'), '/availability?kind=conversation&value=my_channel');
});

test('reads the server response; invalid is not taken', () => {
  assert.equal(isTakenResponse({ available: false, valid: true }), true);
  assert.equal(isTakenResponse({ available: true, valid: true }), false);
  assert.equal(isTakenResponse({ available: false, valid: false }), false);
  assert.equal(isTakenResponse(null), false);
  assert.equal(isTakenResponse(undefined), false);
});

test('maps submit-time conflicts to the Persian taken message', () => {
  assert.equal(TAKEN_FA, 'این آیدی قبلاً گرفته شده است');
  for (const message of ['value already in use', 'email or username unavailable', 'username unavailable'])
    assert.equal(isTakenError(new Error(message)), true, message);
  assert.equal(isTakenError(new Error('invalid slug')), false);
  assert.equal(isTakenError(null), false);
});
