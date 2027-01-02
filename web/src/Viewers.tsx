import { useContext, useEffect, useRef, useState } from 'react';
import { Eye, LoaderCircle, MessageCircle } from 'lucide-react';
import { Avatar, Badge, Connection, Empty, Modal, useText } from './ui';
import {
  mergeViewerEntries,
  nextViewerCursor,
  normalizeViewerPage,
  seedReactionEntries,
  viewerPagePath,
  type ViewerEntry,
} from './viewers';
import type { Message, Story, User } from './types';
import type { Messenger } from './Composer';

/**
 * A user's public profile, opened by tapping a reaction/story viewer row.
 * The row already carries the public user; when connected we refresh it via
 * the existing lookup endpoint so bio/avatar/presence are current.
 */
export function UserProfileModal({ user, m, onClose, onMessage }: {
  user: User;
  m: Messenger;
  onClose: () => void;
  onMessage?: (user: User) => void;
}) {
  const t = useText(), session = useContext(Connection);
  const [profile, setProfile] = useState(user);
  const mine = profile.id === m.data.user.id;
  useEffect(() => { setProfile(user); }, [user]);
  useEffect(() => {
    if (!session || !user.username) return;
    let live = true;
    m.call<User>(`/users/lookup?identity=${encodeURIComponent(user.username)}`)
      .then(fresh => { if (live && fresh?.id === user.id) setProfile(p => ({ ...p, ...fresh })); })
      .catch(() => { /* The row's copy of the profile is enough. */ });
    return () => { live = false; };
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [session, user.id, user.username]);
  return (
    <Modal title={t('پروفایل', 'Profile')} onClose={onClose}>
      <div className="user-profile">
        <Avatar name={profile.name || profile.username} id={profile.id} avatar={profile.avatar_id} online={profile.online} size={92} />
        <h3>{profile.name || profile.username}{profile.badge && <Badge color={profile.badge} />}</h3>
        {profile.username && <span className="user-profile-username" dir="ltr">@{profile.username}</span>}
        <span className={profile.online ? 'online-label' : 'user-profile-presence'}>
          {mine ? t('این تویی', 'This is you') : profile.online ? t('همین حالا آنلاین', 'Online now') : t('کاربر بام', 'Baam user')}
        </span>
        {profile.bio && <p dir="auto">{profile.bio}</p>}
        {!mine && onMessage && (
          <button type="button" className="primary-button" onClick={() => onMessage(profile)}>
            <MessageCircle size={18} />{t('پیام دادن', 'Send message')}
          </button>
        )}
        {!mine && session && (
          <div style={{ display: 'flex', gap: 14, flexWrap: 'wrap', justifyContent: 'center' }}>
            {profile.username && <button type="button" className="text-button" onClick={() => { void navigator.clipboard?.writeText('@' + profile.username); m.error(new Error(t('آیدی کپی شد ✓', 'ID copied ✓'))); }}>{t('کپی آیدی', 'Copy ID')}</button>}
            <button type="button" className="text-button" onClick={async () => { try { const added = await m.call<User>('/contacts', 'POST', { identity: profile.username }); m.setData(d => ({ ...d, contacts: [...d.contacts.filter(u => u.id !== added.id), added] })); m.error(new Error(t('به مخاطبان اضافه شد ✓', 'Added to contacts ✓'))); } catch (e) { m.error(e); } }}>{t('افزودن به مخاطبان', 'Add to contacts')}</button>
            <button type="button" className="text-button danger" onClick={async () => { if (!confirm(t('این کاربر مسدود شود؟', 'Block this user?'))) return; try { await m.call(`/blocks/${profile.id}`, 'PUT'); onClose(); } catch (e) { m.error(e); } }}>{t('مسدود کردن', 'Block')}</button>
          </div>
        )}
      </div>
    </Modal>
  );
}

/**
 * Cursor-paginated viewer list with infinite scroll: the next page loads
 * when the sentinel at the bottom of the scrollable list comes into view
 * (IntersectionObserver, with a scroll-position fallback). `fetchPage` is
 * null in demo mode, where `seed` is the whole list; with a server, `seed`
 * is only a placeholder/fallback and the first fetched page replaces it.
 */
function PaginatedViewers({ title, total, seed, fetchPage, emptyHeading, emptyText, onClose, onOpenProfile }: {
  title: string;
  total?: number;
  seed: ViewerEntry[];
  fetchPage: ((after: number) => Promise<unknown>) | null;
  emptyHeading: string;
  emptyText: string;
  onClose: () => void;
  onOpenProfile: (user: User) => void;
}) {
  const t = useText();
  const [entries, setEntries] = useState<ViewerEntry[]>(seed);
  const [loading, setLoading] = useState(!!fetchPage);
  const [error, setError] = useState('');
  const [ended, setEnded] = useState(!fetchPage);
  const cursor = useRef(0);
  const busy = useRef(false);
  const done = useRef(!fetchPage);
  const fetched = useRef(false);
  const mounted = useRef(true);
  const scroller = useRef<HTMLDivElement>(null);
  const sentinel = useRef<HTMLDivElement>(null);
  const loadRef = useRef<() => void>(() => {});

  async function load() {
    if (!fetchPage || busy.current || done.current) return;
    busy.current = true;
    setLoading(true);
    setError('');
    try {
      const page = normalizeViewerPage(await fetchPage(cursor.current));
      if (!mounted.current) return;
      const next = nextViewerCursor(page, cursor.current);
      // The first server page replaces the placeholder seed; later pages
      // append de-duplicated, so overlapping pages never repeat a person.
      setEntries(xs => fetched.current ? mergeViewerEntries(xs, page.entries) : mergeViewerEntries([], page.entries));
      fetched.current = true;
      if (next === null) { done.current = true; setEnded(true); }
      else cursor.current = next;
    } catch (e) {
      if (mounted.current) setError(e instanceof Error ? e.message : t('بارگذاری انجام نشد', 'Could not load'));
    } finally {
      busy.current = false;
      if (mounted.current) setLoading(false);
    }
  }
  loadRef.current = () => { void load(); };

  useEffect(() => {
    mounted.current = true;
    loadRef.current();
    return () => { mounted.current = false; };
    // First page only; later pages come from the sentinel/scroll handlers.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, []);

  useEffect(() => {
    const root = scroller.current, target = sentinel.current;
    if (!root || !target || typeof IntersectionObserver === 'undefined') return;
    const observer = new IntersectionObserver(
      hits => { if (hits.some(hit => hit.isIntersecting)) loadRef.current(); },
      { root, rootMargin: '160px' },
    );
    observer.observe(target);
    return () => observer.disconnect();
  }, [ended]);

  function onScroll() {
    const el = scroller.current;
    if (!error && el && el.scrollHeight - el.scrollTop - el.clientHeight < 160) loadRef.current();
  }

  // A page that still leaves the bottom in reach (short list, tall modal)
  // pulls the next one immediately instead of waiting for a scroll that
  // may never come; the IntersectionObserver alone would not re-fire.
  useEffect(() => {
    if (!loading && !ended && !error) onScroll();
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [entries, loading, ended, error]);

  return (
    <Modal title={total ? `${title} · ${total}` : title} onClose={onClose}>
      <div className="viewer-list" ref={scroller} onScroll={onScroll} aria-busy={loading}>
        {entries.map(entry => (
          <button
            type="button"
            className="contact-row viewer-row"
            key={entry.user.id}
            onClick={() => onOpenProfile(entry.user)}
            aria-label={t(`پروفایل ${entry.user.name || entry.user.username}`, `${entry.user.name || entry.user.username}'s profile`)}
          >
            <Avatar name={entry.user.name || entry.user.username} id={entry.user.id} avatar={entry.user.avatar_id} online={entry.user.online} size={43} />
            <span>
              {entry.user.name || entry.user.username}
              {entry.user.badge && <Badge color={entry.user.badge} />}
              {entry.user.username && <small dir="ltr">@{entry.user.username}</small>}
            </span>
            {entry.emoji && <span className="viewer-emoji" aria-hidden="true">{entry.emoji}</span>}
          </button>
        ))}
        {!entries.length && !loading && !error && (
          <Empty icon={<Eye size={28} />} heading={emptyHeading}>{emptyText}</Empty>
        )}
        {error && (
          <div className="viewer-error" role="alert">
            <span dir="auto">{error}</span>
            <button type="button" className="text-button" onClick={() => loadRef.current()}>{t('تلاش دوباره', 'Retry')}</button>
          </div>
        )}
        {loading && (
          <div className="viewer-loading" role="status">
            <LoaderCircle size={19} className="spin" />{t('در حال بارگذاری…', 'Loading…')}
          </div>
        )}
        <div ref={sentinel} className="viewer-sentinel" aria-hidden="true" />
      </div>
    </Modal>
  );
}

/** Who reacted to a group message, each row showing their emoji. */
export function ReactionViewersModal({ message, m, onClose, onOpenProfile }: {
  message: Message;
  m: Messenger;
  onClose: () => void;
  onOpenProfile: (user: User) => void;
}) {
  const t = useText(), session = useContext(Connection);
  const total = (message.reactions ?? []).reduce((sum, r) => sum + r.count, 0);
  return (
    <PaginatedViewers
      title={t('واکنش‌ها', 'Reactions')}
      total={total || undefined}
      seed={seedReactionEntries(message, m.data.user)}
      fetchPage={session && message.id > 0
        ? after => m.call(viewerPagePath(`/messages/${message.id}/reactions`, after))
        : null}
      emptyHeading={t('هنوز واکنشی نیست', 'No reactions yet')}
      emptyText={t('واکنش‌های این پیام اینجا نمایش داده می‌شود.', 'Reactions to this message will appear here.')}
      onClose={onClose}
      onOpenProfile={onOpenProfile}
    />
  );
}

/** Who viewed my story (owner-only on the server). */
export function StoryViewersModal({ story, m, onClose, onOpenProfile }: {
  story: Story;
  m: Messenger;
  onClose: () => void;
  onOpenProfile: (user: User) => void;
}) {
  const t = useText(), session = useContext(Connection);
  return (
    <PaginatedViewers
      title={t('بینندگان استوری', 'Story viewers')}
      total={story.view_count || undefined}
      seed={[]}
      fetchPage={session && story.id > 0
        ? after => m.call(viewerPagePath(`/stories/${story.id}/viewers`, after))
        : null}
      emptyHeading={t('هنوز کسی ندیده است', 'No viewers yet')}
      emptyText={t('بعد از دیدن استوری، بینندگان اینجا نمایش داده می‌شوند.', 'Viewers will appear here once they watch your story.')}
      onClose={onClose}
      onOpenProfile={onOpenProfile}
    />
  );
}


/** Who has seen a message (group/channel), paginated like the viewers. */
export function SeenByModal({ message, m, onClose, onOpenProfile }: {
  message: Message;
  m: Messenger;
  onClose: () => void;
  onOpenProfile: (user: User) => void;
}) {
  const t = useText(), session = useContext(Connection);
  return (
    <PaginatedViewers
      title={t('دیده‌شده توسط', 'Seen by')}
      total={message.seen_count || undefined}
      seed={(message.seen_by ?? []).map(user => ({ user }))}
      fetchPage={session && message.id > 0
        ? after => m.call(viewerPagePath(`/messages/${message.id}/seen`, after))
        : null}
      emptyHeading={t('هنوز دیده نشده', 'Not seen yet')}
      emptyText={t('بعد از خواندن پیام، اینجا به‌روز می‌شود.', 'This updates when your message is read.')}
      onClose={onClose}
      onOpenProfile={onOpenProfile}
    />
  );
}
