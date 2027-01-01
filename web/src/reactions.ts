/**
 * Reaction palette, identical to Android (Components.kt ReactionPalette).
 * Admins may restrict a group/channel to a subset (allowed_reactions,
 * a JSON array string on the conversation), including the rude ones at
 * the end; empty/unparseable means the full palette.
 */
export const REACTION_PALETTE = [
  '❤', '👍', '👎', '😂', '😮', '😢', '😡', '🔥', '🎉', '👏', '🙏', '😍',
  '🤔', '👀', '💯', '🫡', '😴', '🤯', '🥳', '😎', '🤝', '✌️', '🫶', '💔',
  '🖕', '🤬', '💩', '🤡', '🐷', '🍆', '🖕🏻', '👊',
];

export function allowedReactions(raw: string | string[] | undefined | null): string[] {
  if (Array.isArray(raw)) {
    const list = raw.filter(e => typeof e === 'string' && e.trim());
    return list.length ? list : REACTION_PALETTE;
  }
  if (!raw?.trim()) return REACTION_PALETTE;
  try {
    const parsed = JSON.parse(raw) as unknown;
    if (Array.isArray(parsed)) {
      const list = parsed.filter((e): e is string => typeof e === 'string' && !!e.trim());
      if (list.length) return list;
    }
  } catch { /* fall through to the full palette */ }
  return REACTION_PALETTE;
}
