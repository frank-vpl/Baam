import { memo, useMemo, useRef, useState, type PointerEvent as ReactPointerEvent } from 'react';
import { AlertCircle, BarChart3, CheckCheck, Clock3, Copy, Ellipsis, Eye, Forward, MapPin, Pencil, Pin, Reply, Trash2 } from 'lucide-react';
import type { Message, User } from './types';
import { Avatar, Badge, IconButton, Landscape, MediaView, time, useText } from './ui';
import { lineDirection } from './chatLogic';
import { allowedReactions } from './reactions';
import { SWIPE_REPLY_THRESHOLD, shouldSwipeReply, swipeAxis, swipeReplyOffset } from './swipeReply';
export const MessageBubble=memo(function MessageBubble({message:msg,mine,group,quoted,onJump,onAction,onReaction,onReactionViewers,onSender,allowed,onVote,onExpand,onRetry,onDiscard}:{message:Message;mine:boolean;group:boolean;quoted?:Message;onJump?:(id:number)=>void;onAction:(action:string,m:Message)=>void;onReaction:(m:Message,emoji:string)=>void;onReactionViewers?:(m:Message)=>void;allowed?:string;onSender?:(u:User)=>void;onVote:(m:Message,choice:number)=>void;onExpand:(url:string)=>void;onRetry:(m:Message)=>void;onDiscard:(m:Message)=>void}) {
  const t=useText(),[menu,setMenu]=useState(false);
  const pending=!!msg.status;
  // Swipe-to-reply: my right-side messages swipe LEFT, everyone else's
  // left-side messages swipe RIGHT (see swipeReply.ts). Pointer Events
  // cover touch and mouse with one path; `touch-action: pan-y` (styles)
  // keeps vertical scrolling native, and the axis lock below hands a
  // mostly-vertical drag back to the scroller untouched. A tap/click
  // never locks horizontal, so links, poll votes and chips keep working;
  // a real drag suppresses the click that follows it.
  const canSwipe=!pending&&!msg.deleted&&msg.id>0;
  const [swipeArmed,setSwipeArmed]=useState(false),[swiping,setSwiping]=useState(false),bubbleRef=useRef<HTMLDivElement>(null),swipeIconRef=useRef<HTMLSpanElement>(null);
  const gesture=useRef<{id:number;x:number;y:number;dx:number;dy:number;axis:'horizontal'|'vertical'|null;armed:boolean}|null>(null);
  const suppressClickUntil=useRef(0);
  function swipeDown(e:ReactPointerEvent<HTMLDivElement>){
    if(!canSwipe||!e.isPrimary||(e.pointerType==='mouse'&&e.button!==0))return;
    if((e.target as HTMLElement).closest('audio,video,input,textarea,select,[data-no-swipe]'))return;
    gesture.current={id:e.pointerId,x:e.clientX,y:e.clientY,dx:0,dy:0,axis:null,armed:false};
  }
  function swipeMove(e:ReactPointerEvent<HTMLDivElement>){
    const g=gesture.current;
    if(!g||g.id!==e.pointerId)return;
    g.dx=e.clientX-g.x;g.dy=e.clientY-g.y;
    if(!g.axis){
      g.axis=swipeAxis(g.dx,g.dy);
      if(g.axis==='vertical'){gesture.current=null;return;} // scrolling wins
      if(g.axis==='horizontal'){
        try{e.currentTarget.setPointerCapture(e.pointerId);}catch{/* already released */}
        window.getSelection()?.removeAllRanges();
        setSwiping(true);
      }else return;
    }
    e.preventDefault();
    // Transform/opacity go straight to the DOM: pointermove must not
    // re-render a long, link-heavy bubble on every frame.
    const offset=swipeReplyOffset(mine,g.dx);
    if(bubbleRef.current)bubbleRef.current.style.transform=offset?`translateX(${offset}px)`:'';
    if(swipeIconRef.current){const p=Math.min(1,Math.abs(offset)/SWIPE_REPLY_THRESHOLD);swipeIconRef.current.style.opacity=String(p);swipeIconRef.current.style.transform=`translateY(-50%) scale(${.6+.4*p})`;}
    const armed=shouldSwipeReply(mine,g.dx,g.dy);
    if(armed!==swipeArmed)setSwipeArmed(armed);
    if(armed&&!g.armed)navigator.vibrate?.(10);
    g.armed=armed;
  }
  function swipeEnd(e:ReactPointerEvent<HTMLDivElement>,cancelled=false){
    const g=gesture.current;
    if(!g||g.id!==e.pointerId)return;
    gesture.current=null;
    if(g.axis!=='horizontal')return; // a tap: the click proceeds as usual
    suppressClickUntil.current=Date.now()+350;
    setSwiping(false);setSwipeArmed(false);
    if(bubbleRef.current)bubbleRef.current.style.transform='';
    if(swipeIconRef.current)swipeIconRef.current.style.opacity='0';
    if(!cancelled&&shouldSwipeReply(mine,g.dx,g.dy)){setMenu(false);onAction('reply',msg);}
  }
  const reactions=msg.reactions??[];
  const emoji=(value:string)=>{onReaction(msg,reactions.some(r=>r.emoji===value&&r.mine)?'':value);setMenu(false);};
  const location=()=>{try{const p=JSON.parse(msg.body);if(Number.isFinite(p.latitude)&&Number.isFinite(p.longitude)&&Math.abs(p.latitude)<=90&&Math.abs(p.longitude)<=180)return `https://www.openstreetmap.org/?mlat=${p.latitude}&mlon=${p.longitude}#map=16/${p.latitude}/${p.longitude}`;}catch{/* Invalid location is displayed as text. */}return null;};
  const locationUrl=msg.kind==='location'?location():null;
  function links(text:string){return text.split(/(https?:\/\/[^\s]+)/g).map((part,i)=>/^https?:\/\//.test(part)?<a key={i} href={part} target="_blank" rel="noopener noreferrer" dir="ltr">{part}</a>:part);}
  // Each line gets its own direction/alignment: Persian/Arabic lines are RTL
  // and right-aligned, English/number/link lines LTR and left-aligned,
  // regardless of which side the bubble itself sits on.
  function lines(text:string){return text.split('\n').map((line,i)=><span key={i} className="message-line" dir={lineDirection(line)}>{line?links(line):'\u00a0'}</span>);}
  const [expandedText,setExpandedText]=useState(false);
  const collapsible=(msg.body?.length??0)>1400||(msg.caption?.length??0)>1400;
  const displayText=(text:string)=>{if(!collapsible||expandedText||text.length<=1400)return text;const cut=Math.max(text.lastIndexOf('\n',1200),text.lastIndexOf(' ',1200));return text.slice(0,cut>700?cut:1200).trimEnd()+'…';};
  const bodyNodes=useMemo(()=>msg.body?lines(displayText(msg.body)):null,[msg.body,expandedText]);
  const captionNodes=useMemo(()=>msg.caption?lines(displayText(msg.caption)):null,[msg.caption,expandedText]);
  return <div className={`message-row ${mine?'mine':'other'} ${group?'group-message':''} ${pending?'pending':''}`} id={`message-${msg.id}`}>
    {group&&!mine&&(msg.sender&&onSender?<button type="button" className="sender-avatar-button" aria-label={t(`پروفایل ${msg.sender.name}`,`${msg.sender.name} profile`)} onClick={()=>onSender(msg.sender!)}><Avatar name={msg.sender.name} id={msg.sender_id} size={29} avatar={msg.sender.avatar_id}/></button>:<Avatar name={msg.sender?.name??'B'} id={msg.sender_id} size={29} avatar={msg.sender?.avatar_id}/>)}
    <div ref={bubbleRef} className={`message-bubble ${msg.kind==='landscape'?'photo-bubble':''} ${swiping?'is-swiping':''} ${swipeArmed?'swipe-armed':''}`}
      style={{transition:swiping?'none':'transform .18s ease'}}
      onPointerDown={swipeDown} onPointerMove={swipeMove}
      onPointerUp={e=>swipeEnd(e)} onPointerCancel={e=>swipeEnd(e,true)}
      onClickCapture={e=>{if(Date.now()<suppressClickUntil.current){e.preventDefault();e.stopPropagation();}}}
      onDragStart={e=>{if(canSwipe)e.preventDefault();}}
      onDoubleClick={()=>{if(!pending&&Date.now()>=suppressClickUntil.current)emoji('❤');}}>
      <span ref={swipeIconRef} className={`swipe-reply-icon ${mine?'swipe-icon-mine':'swipe-icon-other'}`} aria-hidden="true" style={{opacity:0}}><Reply size={18}/></span>
      {group&&!mine&&<div className="sender-name">{msg.sender&&onSender?<button type="button" className="sender-name-button" onClick={()=>onSender(msg.sender!)}>{msg.sender.name}</button>:(msg.sender?.name??t('کاربر بام','Baam user'))}{msg.sender?.badge&&<Badge color={msg.sender.badge}/>}</div>}
      {msg.forward_id&&<div className="message-context"><Forward size={14}/>{t('پیام هدایت‌شده','Forwarded message')}</div>}
      {msg.reply_id&&(()=>{const q=quoted??msg.reply;const snippet=q?(q.deleted?t('این پیام حذف شده است','This message was deleted'):q.body||q.caption||q.poll?.question||({image:'📷 '+t('تصویر','Photo'),landscape:'📷 '+t('تصویر','Photo'),video:'🎬 '+t('ویدیو','Video'),voice:'🎙 '+t('پیام صوتی','Voice message'),music:'🎵 '+t('موسیقی','Music'),document:'📎 '+(q.media?.[0]?.name??t('فایل','File')),location:'📍 '+t('موقعیت مکانی','Location'),poll:'📊 '+t('نظرسنجی','Poll')}[q.kind]??t('پیوست','Attachment'))):'…';
        return <button type="button" className="message-reply" aria-label={t('رفتن به پیام پاسخ‌داده‌شده','Jump to the replied-to message')} onClick={()=>onJump?onJump(msg.reply_id!):document.getElementById(`message-${msg.reply_id}`)?.scrollIntoView({behavior:matchMedia('(prefers-reduced-motion: reduce)').matches?'instant':'smooth',block:'center'})}>
          <span className="reply-bar" aria-hidden="true"/>
          <span className="reply-quote"><strong className="reply-author"><Reply size={13}/>{q?.sender?.name??t('پیام پاسخ‌داده‌شده','Replied-to message')}</strong><span className="reply-snippet" dir={lineDirection(snippet)}>{snippet}</span></span>
        </button>;})()}
      {msg.deleted?<p className="deleted-message">{t('این پیام حذف شده است','This message was deleted')}</p>:<>
        {msg.kind==='landscape'&&<Landscape/>}
        {msg.kind==='poll'&&msg.poll?<div className="poll-card"><div className="poll-title"><BarChart3 size={21}/><strong dir={lineDirection(msg.poll.question)}>{msg.poll.question}</strong></div><small>{msg.poll.closed?t('نظرسنجی بسته شده','Poll closed'):t('یک گزینه را انتخاب کن','Choose one option')}</small>{msg.poll.options.map((option,i)=>{const total=msg.poll!.counts.reduce((a,b)=>a+b,0),percentage=total?Math.round(msg.poll!.counts[i]/total*100):0;return <button key={i} type="button" className={`poll-option ${msg.poll!.choice===i?'chosen':''}`} disabled={msg.poll!.closed||pending} aria-pressed={msg.poll!.choice===i} onClick={()=>onVote(msg,i)}><span className="poll-fill" style={{width:`${percentage}%`}}/><span dir={lineDirection(option)}>{option}</span><b>{percentage}%</b></button>})}<span className="poll-total">{msg.poll.counts.reduce((a,b)=>a+b,0)} {t('رأی','votes')}</span></div>:
        locationUrl?<a className="location-card" href={locationUrl} target="_blank" rel="noopener noreferrer"><div className="map-pattern"><MapPin size={35} fill="var(--accent-soft)"/></div><span>{t('موقعیت مکانی','Shared location')}<small>{t('مشاهده روی نقشه','Open in maps')}</small></span></a>:
        msg.body&&<p className="message-text">{bodyNodes}</p>}
        {msg.media?.map(media=><MediaView key={media.id} media={media} onExpand={onExpand}/>)}
        {msg.caption&&<p className="message-text">{captionNodes}</p>}{collapsible&&<button type="button" className="text-button message-expand" onClick={()=>setExpandedText(v=>!v)}>{expandedText?t('نمایش کمتر','Show less'):t('نمایش کامل پیام','Show full message')}</button>}
      </>}
      {/* Chip tap toggles my reaction (tap own chip again removes it);
          in groups, right-click/long-press a chip or use the message menu
          to open the who-reacted list. */}
      {/* Reactions and time/seen share one in-flow meta row (chips on the
          opposite side from the footer, wrapping below it when narrow) so
          chips can never overlay the time or seen ticks. */}
      <div className="message-meta">
        {!!reactions.length&&<div className="reactions">{reactions.map(r=>{const viewers=group&&!!onReactionViewers&&msg.id>0&&!pending;return <button type="button" key={r.emoji} className={r.mine?'reacted':''} aria-pressed={r.mine} aria-label={viewers?t(`${r.emoji} ${r.count} واکنش؛ نمایش واکنش‌دهنده‌ها`,`${r.emoji} ${r.count} reactions; show who reacted`):undefined} title={r.mine?t('برای حذف واکنش دوباره بزن','Tap again to remove your reaction'):viewers?t('برای دیدن واکنش‌دهنده‌ها راست‌کلیک یا نگه دار','Right-click or long-press to see who reacted'):undefined} onClick={()=>emoji(r.emoji)} onContextMenu={viewers?e=>{e.preventDefault();onReactionViewers!(msg);}:undefined}>{r.emoji}<span>{r.count}</span></button>;})}</div>}
        <div className="message-footer">{msg.edited&&<span>{t('ویرایش‌شده','edited')}</span>}<time dateTime={msg.created_at}>{time(msg.created_at,document.documentElement.lang)}</time>{mine&&(pending?<span className="delivery-status">{msg.status==='failed'?<AlertCircle size={14}/>:<Clock3 size={14}/>}</span>:<button className={`read-receipt ${msg.seen_count?'seen':''}`} aria-label={msg.seen_count?t('دیده‌شده؛ نمایش جزئیات','Seen; show details'):t('ارسال‌شده','Sent')} onClick={()=>onAction('seen',msg)}><CheckCheck size={17}/></button>)}{!!msg.views&&<span className="view-count"><Eye size={12}/>{msg.views}</span>}</div>
      </div>
    </div>
    {!pending&&!msg.deleted&&<div className="message-tools"><IconButton label={t('گزینه‌های پیام','Message options')} onClick={()=>setMenu(!menu)} aria-expanded={menu}><Ellipsis size={18}/></IconButton></div>}
    {pending&&<div className="pending-actions"><span>{msg.status==='failed'?t('ارسال نشد','Not sent'):t('در صف ارسال','Queued')}</span><button onClick={()=>onRetry(msg)}>{t('تلاش مجدد','Retry')}</button><button onClick={()=>onDiscard(msg)}>{t('حذف','Discard')}</button></div>}
    {menu&&<><button className="menu-dismiss" aria-label="Close message menu" onClick={()=>setMenu(false)}/><div className="message-menu glass"><div className="quick-reactions">{allowedReactions(allowed).map(e=><button key={e} type="button" className={reactions.some(r=>r.emoji===e&&r.mine)?'selected':''} aria-pressed={reactions.some(r=>r.emoji===e&&r.mine)} onClick={()=>emoji(e)}>{e}</button>)}</div>{[
      ['reply',<Reply size={17}/>,t('پاسخ','Reply')],...(group&&onReactionViewers&&reactions.length?[['reaction-viewers',<Eye size={17}/>,t('چه کسانی واکنش نشان دادند','Who reacted')]]:[]),['copy',<Copy size={17}/>,t('کپی متن','Copy text')],...(msg.kind==='poll'?[]:[['forward',<Forward size={17}/>,t('هدایت پیام','Forward')]]),['pin',<Pin size={17}/>,msg.pinned?t('برداشتن سنجاق','Unpin'):t('سنجاق پیام','Pin message')],...(mine&&['text','image','video','voice','music','document'].includes(msg.kind)?[['edit',<Pencil size={17}/>,t('ویرایش','Edit')]]:[]),['delete',<Trash2 size={17}/>,t('حذف پیام','Delete message')],
    ].map(([action,icon,label])=><button key={String(action)} className={action==='delete'?'danger':''} onClick={()=>{setMenu(false);if(action==='reaction-viewers')onReactionViewers?.(msg);else onAction(String(action),msg);}}>{icon}{label}</button>)}</div></>}
  </div>;
});
