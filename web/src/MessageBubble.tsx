import { useState } from 'react';
import { AlertCircle, BarChart3, CheckCheck, Clock3, Copy, Ellipsis, Eye, Forward, MapPin, Pencil, Pin, Reply, Trash2 } from 'lucide-react';
import type { Message } from './types';
import { Avatar, Badge, IconButton, Landscape, MediaView, Spinner, time, useText } from './ui';
export function MessageBubble({message:msg,mine,group,onAction,onReaction,onVote,onExpand,onRetry,onDiscard}:{message:Message;mine:boolean;group:boolean;onAction:(action:string,m:Message)=>void;onReaction:(m:Message,emoji:string)=>void;onVote:(m:Message,choice:number)=>void;onExpand:(url:string)=>void;onRetry:()=>void;onDiscard:()=>void}) {
  const t=useText(),[menu,setMenu]=useState(false);
  const pending=!!msg.status;
  const reactions=msg.reactions??[];
  const emoji=(value:string)=>{onReaction(msg,reactions.some(r=>r.emoji===value&&r.mine)?'':value);setMenu(false);};
  const location=()=>{try{const p=JSON.parse(msg.body);if(Number.isFinite(p.latitude)&&Number.isFinite(p.longitude)&&Math.abs(p.latitude)<=90&&Math.abs(p.longitude)<=180)return `https://www.openstreetmap.org/?mlat=${p.latitude}&mlon=${p.longitude}#map=16/${p.latitude}/${p.longitude}`;}catch{/* Invalid location is displayed as text. */}return null;};
  const locationUrl=msg.kind==='location'?location():null;
  function links(text:string){return text.split(/(https?:\/\/[^\s]+)/g).map((part,i)=>/^https?:\/\//.test(part)?<a key={i} href={part} target="_blank" rel="noopener noreferrer" dir="ltr">{part}</a>:part);}
  return <div className={`message-row ${mine?'mine':'other'} ${group?'group-message':''} ${pending?'pending':''}`} id={`message-${msg.id}`}>
    {group&&!mine&&<Avatar name={msg.sender?.name??'B'} id={msg.sender_id} size={29} avatar={msg.sender?.avatar_id}/>}
    <div className={`message-bubble ${msg.kind==='landscape'?'photo-bubble':''}`} onDoubleClick={()=>{if(!pending)emoji('❤');}}>
      {group&&!mine&&<div className="sender-name">{msg.sender?.name??t('کاربر بام','Baam user')}{msg.sender?.badge&&<Badge color={msg.sender.badge}/>}</div>}
      {msg.forward_id&&<div className="message-context"><Forward size={14}/>{t('پیام هدایت‌شده','Forwarded message')}</div>}
      {msg.reply_id&&<div className="message-reply" onClick={()=>document.getElementById(`message-${msg.reply_id}`)?.scrollIntoView({behavior:matchMedia('(prefers-reduced-motion: reduce)').matches?'instant':'smooth',block:'center'})}><Reply size={14}/>{t('در پاسخ به یک پیام','Replying to a message')}</div>}
      {msg.deleted?<p className="deleted-message">{t('این پیام حذف شده است','This message was deleted')}</p>:<>
        {msg.kind==='landscape'&&<Landscape/>}
        {msg.kind==='poll'&&msg.poll?<div className="poll-card"><div className="poll-title"><BarChart3 size={21}/><strong dir="auto">{msg.poll.question}</strong></div><small>{msg.poll.closed?t('نظرسنجی بسته شده','Poll closed'):t('یک گزینه را انتخاب کن','Choose one option')}</small>{msg.poll.options.map((option,i)=>{const total=msg.poll!.counts.reduce((a,b)=>a+b,0),percentage=total?Math.round(msg.poll!.counts[i]/total*100):0;return <button key={i} type="button" className={`poll-option ${msg.poll!.choice===i?'chosen':''}`} disabled={msg.poll!.closed||pending} aria-pressed={msg.poll!.choice===i} onClick={()=>onVote(msg,i)}><span className="poll-fill" style={{width:`${percentage}%`}}/><span>{option}</span><b>{percentage}%</b></button>})}<span className="poll-total">{msg.poll.counts.reduce((a,b)=>a+b,0)} {t('رأی','votes')}</span></div>:
        locationUrl?<a className="location-card" href={locationUrl} target="_blank" rel="noopener noreferrer"><div className="map-pattern"><MapPin size={35} fill="var(--accent-soft)"/></div><span>{t('موقعیت مکانی','Shared location')}<small>{t('مشاهده روی نقشه','Open in maps')}</small></span></a>:
        msg.body&&<p className="message-text" dir="auto">{links(msg.body)}</p>}
        {msg.media?.map(media=><MediaView key={media.id} media={media} onExpand={onExpand}/>)}
        {msg.caption&&<p className="message-text" dir="auto">{links(msg.caption)}</p>}
      </>}
      <div className="message-footer">{msg.edited&&<span>{t('ویرایش‌شده','edited')}</span>}<time dateTime={msg.created_at}>{time(msg.created_at,document.documentElement.lang)}</time>{mine&&(pending?<span className="delivery-status">{msg.status==='sending'?<Spinner/>:msg.status==='failed'?<AlertCircle size={14}/>:<Clock3 size={14}/>}</span>:<button className={`read-receipt ${msg.seen_count?'seen':''}`} aria-label={msg.seen_count?t('دیده‌شده؛ نمایش جزئیات','Seen; show details'):t('ارسال‌شده','Sent')} onClick={()=>onAction('seen',msg)}><CheckCheck size={17}/></button>)}{!!msg.views&&<span className="view-count"><Eye size={12}/>{msg.views}</span>}</div>
      {!!reactions.length&&<div className="reactions">{reactions.map(r=><button type="button" key={r.emoji} className={r.mine?'reacted':''} aria-pressed={r.mine} onClick={()=>emoji(r.emoji)}>{r.emoji}<span>{r.count}</span></button>)}</div>}
    </div>
    {!pending&&!msg.deleted&&<div className="message-tools"><IconButton label={t('گزینه‌های پیام','Message options')} onClick={()=>setMenu(!menu)} aria-expanded={menu}><Ellipsis size={18}/></IconButton></div>}
    {pending&&<div className="pending-actions"><span>{msg.status==='failed'?t('ارسال نشد','Not sent'):t('در صف ارسال','Queued')}</span><button onClick={onRetry}>{t('تلاش مجدد','Retry')}</button><button onClick={onDiscard}>{t('حذف','Discard')}</button></div>}
    {menu&&<><button className="menu-dismiss" aria-label="Close message menu" onClick={()=>setMenu(false)}/><div className="message-menu glass"><div className="quick-reactions">{['❤','👍','😂','🔥','👏'].map(e=><button key={e} onClick={()=>emoji(e)}>{e}</button>)}</div>{[
      ['reply',<Reply size={17}/>,t('پاسخ','Reply')],['copy',<Copy size={17}/>,t('کپی متن','Copy text')],...(msg.kind==='poll'?[]:[['forward',<Forward size={17}/>,t('هدایت پیام','Forward')]]),['pin',<Pin size={17}/>,msg.pinned?t('برداشتن سنجاق','Unpin'):t('سنجاق پیام','Pin message')],...(mine&&['text','image','video','voice','music','document'].includes(msg.kind)?[['edit',<Pencil size={17}/>,t('ویرایش','Edit')]]:[]),['delete',<Trash2 size={17}/>,t('حذف پیام','Delete message')],
    ].map(([action,icon,label])=><button key={String(action)} className={action==='delete'?'danger':''} onClick={()=>{setMenu(false);onAction(String(action),msg);}}>{icon}{label}</button>)}</div></>}
  </div>;
}
