// Username / public-slug uniqueness, shared by registration, group/channel
// creation and profile/conversation editing. The server enforces uniqueness
// per kind (users vs conversation slugs) via GET /v1/availability; this
// module holds the pure logic so it can be unit-tested without React.
export type AvailabilityKind = 'user' | 'conversation';
export const USERNAME_PATTERN = '\\s*@?[A-Za-z][A-Za-z0-9_]{2,31}\\s*';
const USERNAME_RE = /^[a-z][a-z0-9_]{2,31}$/;
// Same wording as the Android client.
export const TAKEN_FA = 'این آیدی قبلاً گرفته شده است';
export const TAKEN_EN = 'This username is already taken';
export const USERNAME_HINT_FA = '۳ تا ۳۲ کاراکتر انگلیسی؛ با حرف شروع شود و فقط حرف، عدد یا _ داشته باشد. حروف بزرگ خودکار کوچک می‌شوند.';
export const USERNAME_HINT_EN = '3–32 English characters, starting with a letter; letters, digits or _ only. Uppercase is stored lowercase.';
export const USERNAME_INVALID_FA = 'آیدی معتبر نیست: ۳ تا ۳۲ کاراکتر انگلیسی، شروع با حرف و فقط حرف، عدد یا _';
export const USERNAME_INVALID_EN = 'Invalid username: 3–32 English characters, starting with a letter, using letters, digits or _';

// Mirrors the server's normalizeIdentity.
export function normalizeUsername(value: string): string {
  return value.trim().replace(/^@/, '').toLowerCase();
}
export function isValidUsername(value: string): boolean {
  return USERNAME_RE.test(normalizeUsername(value));
}
// Only ask the server about a well-formed value that actually changed;
// empty/invalid input is left to the form's own pattern validation, and
// keeping your current username/slug is never "taken".
export function shouldCheckAvailability(value: string, current = ''): boolean {
  const v = normalizeUsername(value);
  return v !== '' && v !== normalizeUsername(current) && USERNAME_RE.test(v);
}
export function availabilityPath(kind: AvailabilityKind, value: string): string {
  return `/availability?kind=${kind}&value=${encodeURIComponent(normalizeUsername(value))}`;
}
// The server answers {available, valid}; an invalid value is not "taken".
export function isTakenResponse(data: { available?: unknown; valid?: unknown } | null | undefined): boolean {
  return !!data && data.valid === true && data.available === false;
}
// Submit-time conflicts (the name was grabbed after the inline check, or
// the check could not run) map to the same Persian message.
export function isTakenError(error: unknown): boolean {
  const message = error instanceof Error ? error.message : String(error ?? '');
  return /already in use|username unavailable|email or username unavailable/i.test(message);
}

export function isInvalidUsernameError(error: unknown): boolean {
  const message = error instanceof Error ? error.message : String(error ?? '');
  return /invalid (username|slug)/i.test(message);
}
