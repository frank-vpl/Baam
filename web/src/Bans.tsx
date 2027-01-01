import { useContext, useEffect, useRef, useState } from 'react';
import { Ban, LoaderCircle, Undo2 } from 'lucide-react';
import { Avatar, Badge, Connection, Empty, Language, Modal, useText } from './ui';
import {
  BAN_LIST_BASES, banListPath, bannedNotice, emptyBanCursor, isMissingBanRoute,
  mergeBanEntries, nextBanCursor, normalizeBanPage, unbanAttempts,
  type BanCursor, type BanEntry,
} from './bans';
import type { Chat } from './types';
import type { Messenger } from './Composer';

/** Persian notice that replaces the composer / join affordance when banned. */
export function BannedNotice({ kind }: { kind?: string }) {
  const t = useText();
  return (
    <div className="channel-readonly banned-notice" role="note">
      <Ban size={18} aria-hidden="true" />
      <span>{t(bannedNotice(kind, 'fa'), bannedNotice(kind, 'en'))}</span>
    </div>
  );
}

/**
 * Removed & banned members of a group/channel — manager only (the entry
 * point is hidden for everyone else and the server re-checks). Cursor
 * pagination with infinite scroll, mirroring the viewers list: the next
 * page loads when the sentinel comes into view, with a scroll fallback.
 * On a server without ban support every candidate route 404s and the page
 * degrades to a clear Persian explanation instead of a raw error.
 */
export function BanListModal({ chat, m, onClose }: { chat: Chat; m: Messenger; onClose: () => void }) {
  const t = useText(), lang = useContext(Language), session = useContext(Connection);
  const [entries, setEntries] = useState<BanEntry[]>([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState('');
  const [unsupported, setUnsupported] = useState(false);
  const [ended, setEnded] = useState(false);
  const [total, setTotal] = useState<number | undefined>(chat.banned_count);
  const [unbanning, setUnbanning] = useState<number[]>([]);
  const cursor = useRef<BanCursor>(emptyBanCursor());
  const base = useRef<string | undefined>(undefined);
  const busy = useRef(false);
  const done = useRef(false);
  const mounted = useRef(true);
  const scroller = useRef<HTMLDivElement>(null);
  const sentinel = useRef<HTMLDivElement>(null);
  const loadRef = useRef<() => void>(() => {});
  const kindFa = chat.kind === 'channel' ? 'کانال' : 'گروه';
  const kindEn = chat.kind === 'channel' ? 'channel' : 'group';

  async function load() {
    if (!session || busy.current || done.current) return;
    busy.current = true;
    setLoading(true);
    setError('');
    try {
      const bases = base.current ? [base.current] : [...BAN_LIST_BASES];
      let lastMissing: unknown = null;
      for (const candidate of bases) {
        try {
          const page = normalizeBanPage(await m.call(banListPath(chat.id, candidate, cursor.current)));
          if (!mounted.current) return;
          base.current = candidate;
          setUnsupported(false);
          if (page.total !== undefined) setTotal(page.total);
          setEntries(xs => mergeBanEntries(xs, page.entries));
          const next = nextBanCursor(page, cursor.current);
          if (next === null) { done.current = true; setEnded(true); }
          else cursor.current = next;
          return;
        } catch (e) {
          if (isMissingBanRoute(e)) { lastMissing = e; continue; }
          throw e;
        }
      }
      // Every candidate route is missing: this server has no ban list yet.
      if (lastMissing && mounted.current) {
        setUnsupported(true);
        done.current = true;
        setEnded(true);
      }
    } catch (e) {
      if (!mounted.current) return;
      const status = (e as { status?: number })?.status;
      setError(status === 403
        ? t(`فقط مدیر این ${kindFa} می‌تواند فهرست اعضای مسدود را ببیند.`, `Only a manager of this ${kindEn} can see the banned members list.`)
        : e instanceof Error ? e.message : t('بارگذاری انجام نشد', 'Could not load'));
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

  // A page that still leaves the bottom in reach pulls the next one at once.
  useEffect(() => {
    if (!loading && !ended && !error) onScroll();
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [entries, loading, ended, error]);

  async function unban(entry: BanEntry) {
    const name = entry.user.name || entry.user.username || `#${entry.user.id}`;
    if (!confirm(t(
      `مسدودیت «${name}» برداشته شود؟ بعد از آن می‌تواند دوباره به این ${kindFa} بپیوندد.`,
      `Unban “${name}”? They will be able to join this ${kindEn} again.`,
    ))) return;
    setUnbanning(xs => [...xs, entry.user.id]);
    try {
      let lastMissing: unknown = null;
      for (const attempt of unbanAttempts(chat.id, entry.user.id, base.current)) {
        try {
          const result = await m.call<{ unbanned?: boolean; joined?: boolean }>(attempt.path, attempt.method, attempt.body);
          if (!mounted.current) return;
          setEntries(xs => xs.filter(x => x.user.id !== entry.user.id));
          setTotal(v => (v === undefined ? v : Math.max(0, v - 1)));
          m.error(new Error(result?.joined
            ? t(`مسدودیت «${name}» برداشته شد و دوباره عضو این ${kindFa} شد.`, `“${name}” has been unbanned and rejoined this ${kindEn}.`)
            : t(`مسدودیت «${name}» برداشته شد؛ حالا می‌تواند دوباره بپیوندد.`, `“${name}” has been unbanned and can join again.`)));
          return;
        } catch (e) {
          if (isMissingBanRoute(e)) { lastMissing = e; continue; }
          throw e;
        }
      }
      if (lastMissing) {
        m.error(new Error(t(
          'این سرور هنوز رفع مسدودیت را پشتیبانی نمی‌کند.',
          'This server does not support unbanning yet.',
        )));
      }
    } catch (e) {
      m.error(e);
    } finally {
      if (mounted.current) setUnbanning(xs => xs.filter(id => id !== entry.user.id));
    }
  }

  const when = (value?: string) => {
    if (!value) return '';
    const date = new Date(value);
    return Number.isNaN(date.getTime()) ? ''
      : new Intl.DateTimeFormat(lang === 'fa' ? 'fa-IR' : 'en-US', { dateStyle: 'medium' }).format(date);
  };

  return (
    <Modal
      title={`${t('اعضای حذف‌شده و مسدود', 'Removed & banned members')}${total ? ` · ${total}` : ''}`}
      onClose={onClose}
    >
      <p className="modal-description">
        {t(
          `این اعضا از این ${kindFa} حذف و مسدود شده‌اند؛ تا وقتی مسدودیتشان برداشته نشود، نمی‌توانند دوباره عضو شوند یا پیام بفرستند.`,
          `These members were removed and banned from this ${kindEn}; until they are unbanned they cannot rejoin or send messages.`,
        )}
      </p>
      <div className="viewer-list ban-list" ref={scroller} onScroll={onScroll} aria-busy={loading}>
        {entries.map(entry => {
          const meta = [
            entry.user.username ? `@${entry.user.username}` : '',
            when(entry.created_at),
            entry.bannedBy?.name
              ? t(`توسط ${entry.bannedBy.name}`, `by ${entry.bannedBy.name}`)
              : '',
            entry.reason ?? '',
          ].filter(Boolean).join(' · ');
          return (
            <div className="contact-row ban-row" key={entry.user.id}>
              <Avatar name={entry.user.name || entry.user.username} id={entry.user.id} avatar={entry.user.avatar_id} size={43} />
              <span>
                {entry.user.name || entry.user.username || `#${entry.user.id}`}
                {entry.user.badge && <Badge color={entry.user.badge} />}
                {meta && <small dir="auto">{meta}</small>}
              </span>
              <button
                type="button"
                className="secondary-button unban-button"
                disabled={unbanning.includes(entry.user.id)}
                onClick={() => void unban(entry)}
                aria-label={t(`رفع مسدودیت ${entry.user.name || entry.user.username || entry.user.id}`, `Unban ${entry.user.name || entry.user.username || entry.user.id}`)}
              >
                <Undo2 size={16} />{t('رفع مسدودیت', 'Unban')}
              </button>
            </div>
          );
        })}
        {!entries.length && !loading && !error && !unsupported && (
          <Empty icon={<Ban size={28} />} heading={t('کسی مسدود نیست', 'Nobody is banned')}>
            {t(
              `عضوی که مدیر از این ${kindFa} حذف کند، اینجا نمایش داده می‌شود.`,
              `Members a manager removes from this ${kindEn} will appear here.`,
            )}
          </Empty>
        )}
        {unsupported && (
          <Empty icon={<Ban size={28} />} heading={t('هنوز پشتیبانی نمی‌شود', 'Not supported yet')}>
            {t(
              'این سرور هنوز فهرست اعضای حذف‌شده و مسدود را پشتیبانی نمی‌کند؛ بعد از به‌روزرسانی سرور اینجا نمایش داده می‌شود.',
              'This server does not support the removed & banned members list yet; it will appear here after the server is updated.',
            )}
          </Empty>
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
