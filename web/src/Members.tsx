import { useContext, useEffect, useRef, useState } from 'react';
import { LoaderCircle, UserX, Users } from 'lucide-react';
import { Avatar, Badge, Connection, Empty, IconButton, Modal, useText } from './ui';
import { isForced } from './chatLogic';
import type { Chat, User } from './types';
import type { Messenger } from './Composer';

export type MemberEntry = { user: User; member: { permissions: string; muted?: boolean } };

const PAGE = 30;

/**
 * Group/channel members on their own page (a modal opened from a button
 * in the info panel, so the info actions stay reachable instead of
 * sitting under a long inline list). Cursor pagination with infinite
 * scroll: GET /conversations/{id}/members?limit=30&after={lastUserId}.
 */
export function MembersModal({ chat, m, canRemove, onRemove, removing, onClose }: {
  chat: Chat;
  m: Messenger;
  canRemove: boolean;
  onRemove: (user: User) => Promise<boolean>;
  removing: number[];
  onClose: () => void;
}) {
  const t = useText(), session = useContext(Connection);
  const [entries, setEntries] = useState<MemberEntry[]>([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState('');
  const [ended, setEnded] = useState(false);
  const cursor = useRef(0);
  const busy = useRef(false);
  const done = useRef(false);
  const mounted = useRef(true);
  const scroller = useRef<HTMLDivElement>(null);
  const sentinel = useRef<HTMLDivElement>(null);
  const loadRef = useRef<() => void>(() => {});

  async function load() {
    if (!session || busy.current || done.current) return;
    busy.current = true;
    setLoading(true);
    setError('');
    try {
      const page = await m.call<MemberEntry[]>(
        `/conversations/${chat.id}/members?limit=${PAGE}${cursor.current > 0 ? `&after=${cursor.current}` : ''}`,
      );
      if (!mounted.current) return;
      const rows = Array.isArray(page) ? page : [];
      setEntries(xs => {
        const seen = new Set(xs.map(x => x.user.id));
        return [...xs, ...rows.filter(x => x?.user && !seen.has(x.user.id))];
      });
      const last = rows[rows.length - 1]?.user?.id ?? 0;
      if (rows.length < PAGE || last <= cursor.current) { done.current = true; setEnded(true); }
      else cursor.current = last;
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
    if (el && el.scrollHeight - el.scrollTop - el.clientHeight < 160) loadRef.current();
  }

  const total = chat.member_count;
  return (
    <Modal title={`${t('اعضا و مدیران', 'Members & admins')}${total ? ` · ${total}` : ''}`} onClose={onClose}>
      <div className="viewer-list" ref={scroller} onScroll={onScroll}>
        {entries.map(({ user }) => (
          <div className="contact-row" key={user.id}>
            <Avatar name={user.name} id={user.id} avatar={user.avatar_id} size={37} />
            <span>{user.name}<small>{chat.owner_id === user.id ? t('سازنده', 'Owner') : '@' + user.username}</small></span>
            {user.badge && <Badge color={user.badge} />}
            {canRemove && session && !chat.local_only && !isForced(chat) && user.id !== m.data.user.id && user.id !== chat.owner_id && (
              <IconButton
                label={t(`حذف و مسدودکردن ${user.name}`, `Remove and ban ${user.name}`)}
                className="member-remove"
                disabled={removing.includes(user.id)}
                onClick={async () => { if (await onRemove(user)) setEntries(xs => xs.filter(x => x.user.id !== user.id)); }}
              >
                <UserX size={17} />
              </IconButton>
            )}
          </div>
        ))}
        {!loading && !entries.length && !error && (
          <Empty icon={<Users size={30}/>} heading={t('عضوی پیدا نشد', 'No members found')} />
        )}
        {error && (
          <div className="viewer-error">
            <p role="alert" className="form-error">{error}</p>
            <button type="button" className="secondary-button" onClick={() => loadRef.current()}>
              {t('تلاش دوباره', 'Try again')}
            </button>
          </div>
        )}
        {loading && <div className="viewer-loading"><LoaderCircle size={22} className="spin" /></div>}
        <div ref={sentinel} aria-hidden="true" />
      </div>
    </Modal>
  );
}
