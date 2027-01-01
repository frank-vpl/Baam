// Swipe-to-reply gesture maths, kept pure so it can be unit tested
// directly (tests/swipeReply.test.mjs). The component (MessageBubble)
// feeds it pointer deltas; this decides direction, visual offset and
// whether releasing now replies.
//
// Direction follows the bubble's side: my own messages sit on the right
// and swipe LEFT to reply; everyone else's sit on the left and swipe
// RIGHT. Dragging the other way never moves the bubble.

/** Drag distance (px, in the reply direction) that arms the reply. */
export const SWIPE_REPLY_THRESHOLD = 56;
/** Furthest the bubble travels visually, however far the drag goes. */
export const SWIPE_REPLY_MAX_OFFSET = 84;
/** Movement (px) before the gesture locks to horizontal or vertical. */
export const SWIPE_AXIS_LOCK = 10;

/** -1 = swipe left (my right-side messages), +1 = swipe right (others). */
export const swipeReplyDirection = (mine: boolean): -1 | 1 => (mine ? -1 : 1);

/** How far the drag has travelled in the reply direction (<= 0: wrong way). */
export const swipeReplyTravel = (mine: boolean, dx: number): number =>
  dx * swipeReplyDirection(mine);

/**
 * Visual bubble offset for a drag of dx: 0 in the wrong direction, 1:1 up
 * to the threshold, then rubber-banded so it eases towards the max
 * instead of following the finger off-screen.
 */
export function swipeReplyOffset(mine: boolean, dx: number): number {
  const travel = swipeReplyTravel(mine, dx);
  if (travel <= 0) return 0;
  const magnitude = travel <= SWIPE_REPLY_THRESHOLD
    ? travel
    : Math.min(
        SWIPE_REPLY_MAX_OFFSET,
        SWIPE_REPLY_THRESHOLD + (travel - SWIPE_REPLY_THRESHOLD) * 0.35,
      );
  return swipeReplyDirection(mine) * magnitude;
}

/** 0..1 progress towards arming, for the reply icon's opacity/scale. */
export const swipeReplyProgress = (mine: boolean, dx: number): number =>
  Math.min(1, Math.max(0, swipeReplyTravel(mine, dx) / SWIPE_REPLY_THRESHOLD));

/** Releasing at this drag replies: past the threshold, mostly horizontal. */
export function shouldSwipeReply(mine: boolean, dx: number, dy: number): boolean {
  return swipeReplyTravel(mine, dx) >= SWIPE_REPLY_THRESHOLD
    && Math.abs(dx) > Math.abs(dy);
}

/**
 * Axis lock once the pointer has moved a little: 'horizontal' takes the
 * gesture over as a swipe, 'vertical' hands it back to scrolling (the
 * bubble never moves and the click/scroll proceeds untouched), null is
 * still undecided — a tap/click, which must stay a tap/click.
 */
export function swipeAxis(dx: number, dy: number): 'horizontal' | 'vertical' | null {
  if (Math.max(Math.abs(dx), Math.abs(dy)) < SWIPE_AXIS_LOCK) return null;
  return Math.abs(dx) > Math.abs(dy) * 1.2 ? 'horizontal' : 'vertical';
}
