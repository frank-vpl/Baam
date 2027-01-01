import { createContext, useContext, useEffect, useRef, useState, type ReactNode, type ButtonHTMLAttributes } from 'react';
import { BadgeCheck, Download, FileText, Play, X, LoaderCircle, Mountain } from 'lucide-react';
import { mediaBlob, normalizeServer, request } from './api';
import { availabilityPath, isTakenResponse, normalizeUsername, shouldCheckAvailability, type AvailabilityKind } from './availability';
import type { Media, Session } from './types';
export const Language=createContext<'fa'|'en'>('fa');
export const Connection=createContext<Session|null>(null);
export function useText(){const lang=useContext(Language);return (fa:string,en:string)=>lang==='fa'?fa:en;}
// Debounced username/slug availability check, mirroring the Android client:
// true only when the server says the (changed, well-formed) value is taken.
// Fails open — no session/server, an unparseable server address or a network
// error never blocks the form; the server still enforces uniqueness on submit.
// Pass serverOverride before sign-in (registration), where there is no session.
export function useAvailability(kind:AvailabilityKind,value:string,current='',serverOverride?:string){
  const session=useContext(Connection),[taken,setTaken]=useState(false);
  const v=normalizeUsername(value),server=serverOverride??session?.server??'',token=serverOverride!==undefined?'':session?.token??'';
  useEffect(()=>{
    setTaken(false);
    if(!server||!shouldCheckAvailability(v,current))return;
    let base:string;try{base=normalizeServer(server);}catch{return;}
    const abort=new AbortController();
    const id=setTimeout(()=>{
      request<{available:boolean;valid:boolean}>({server:base,token},availabilityPath(kind,v),'GET',undefined,abort.signal)
        .then(r=>{if(!abort.signal.aborted)setTaken(isTakenResponse(r));})
        .catch(()=>{});
    },500);
    return ()=>{clearTimeout(id);abort.abort();};
  },[kind,v,current,server,token]);
  return taken;
}
export function IconButton({label,children,className='',...rest}:ButtonHTMLAttributes<HTMLButtonElement>&{label:string}) {
  return <button type="button" className={`icon-button ${className}`} title={label} aria-label={label} {...rest}>{children}</button>;
}
export function Badge({color='blue'}:{color?:string}) {return <BadgeCheck className={`badge ${color}`} size={17} fill="currentColor" aria-label="Verified"/>;}
export function time(value:string,lang='fa'){const d=new Date(value);return Number.isNaN(d.getTime())?'':new Intl.DateTimeFormat(lang==='fa'?'fa-IR':'en-US',{hour:'2-digit',minute:'2-digit'}).format(d);}
export function size(value:number){return value>=1024**2?`${(value/1024**2).toFixed(1)} MB`:`${Math.ceil(value/1024)} KB`;}
export function Avatar({name,id=0,size:diameter=46,online=false,brand=false,avatar}:{name:string;id?:number;size?:number;online?:boolean;brand?:boolean;avatar?:number}) {
  const session=useContext(Connection),[src,setSrc]=useState('');
  useEffect(()=>{
    setSrc('');if(!avatar||!session)return;
    const abort=new AbortController();let url='';
    mediaBlob(session,avatar,abort.signal).then(blob=>{if(!abort.signal.aborted){url=URL.createObjectURL(blob);setSrc(url);}}).catch(()=>{});
    return ()=>{abort.abort();if(url)URL.revokeObjectURL(url);};
  },[avatar,session]);
  const words=name.trim().split(/\s+/);const initials=words.slice(0,2).map(w=>w[0]).join('');
  return <span className={`avatar tone-${id%7} ${brand?'brand-avatar':''}`} style={{width:diameter,height:diameter,fontSize:diameter*.33}} aria-hidden="true">{src?<img src={src} alt=""/>:brand?<img src="/brand/baam-mark-white.svg" alt=""/>:<span>{initials||'B'}</span>}{online&&<i className="online-dot"/>}</span>;
}
export function Landscape({small=false}:{small?:boolean}){return <div className={`landscape ${small?'small':''}`} role="img" aria-label="Illustration of quiet green mountains"><div className="sun"/><div className="mountain mountain-far"/><div className="mountain mountain-mid"/><div className="mountain mountain-near"/><div className="landscape-grain"/><span className="landscape-label"><Mountain size={15}/> A little closer to nature.</span></div>;}
// Modals can stack (a profile over a viewer list): only the topmost one
// answers Escape/Tab, and the body scroll lock is released by the last one.
const modalStack:object[]=[];
export function Modal({title,children,onClose,wide=false}:{title:string;children:ReactNode;onClose:()=>void;wide?:boolean}) {
  const ref=useRef<HTMLDivElement>(null),close=useRef(onClose);close.current=onClose;
  useEffect(()=>{
    const token={},previous=document.activeElement as HTMLElement|null;
    const old=document.body.style.overflow;document.body.style.overflow='hidden';
    modalStack.push(token);
    const node=ref.current;
    const focusables=()=>Array.from(node?.querySelectorAll<HTMLElement>('button:not([disabled]), input:not([disabled]), textarea, select, a[href], [tabindex="0"]')??[]).filter(el=>el.offsetParent!==null);
    const timeout=setTimeout(()=>{(node?.querySelector<HTMLElement>('[autofocus]')??focusables()[0]??node)?.focus();},30);
    const handle=(e:KeyboardEvent)=>{if(modalStack.at(-1)!==token)return;if(e.key==='Escape'){e.stopPropagation();close.current();}if(e.key==='Tab'){const xs=focusables(),first=xs[0],last=xs.at(-1);if(!first){e.preventDefault();return;}if(e.shiftKey&&document.activeElement===first){e.preventDefault();last?.focus();}else if(!e.shiftKey&&document.activeElement===last){e.preventDefault();first.focus();}}};
    document.addEventListener('keydown',handle);
    return ()=>{clearTimeout(timeout);const at=modalStack.indexOf(token);if(at>=0)modalStack.splice(at,1);if(!modalStack.length)document.body.style.overflow=old;document.removeEventListener('keydown',handle);previous?.focus();};
  },[]);
  return <div className="modal-backdrop" onClick={e=>{if(e.target===e.currentTarget)onClose();}}><div className={`modal glass ${wide?'modal-wide':''}`} role="dialog" aria-modal="true" aria-label={title} tabIndex={-1} ref={ref}><div className="modal-heading"><h2>{title}</h2><IconButton label="Close" onClick={onClose}><X size={21}/></IconButton></div>{children}</div></div>;
}
export function Empty({icon,heading,children}:{icon:ReactNode;heading:string;children?:ReactNode}){return <div className="empty-state"><span className="empty-icon">{icon}</span><h3>{heading}</h3>{children&&<p>{children}</p>}</div>;}
// Only the initial sign-in action shows a spinner; every in-app event
// (chat open, list refresh, actions, older messages) is silent/background.
export function Spinner(){return <LoaderCircle size={19} className="spin" aria-label="Loading"/>;}
export function MediaView({media,onExpand,onLoaded,onEnded,autoPlay,hideDownload}:{media:Media;onExpand?:(url:string)=>void;onLoaded?:()=>void;onEnded?:()=>void;autoPlay?:boolean;hideDownload?:boolean}) {
  const session=useContext(Connection),t=useText(),[url,setUrl]=useState(media.local??''),[busy,setBusy]=useState(false),[error,setError]=useState('');
  const ref=useRef<HTMLDivElement>(null),abort=useRef(new AbortController()),owned=useRef('');
  async function load(){
    if(url||busy||!session)return;
    setBusy(true);setError('');
    try{const blob=await mediaBlob(session,media.id,abort.current.signal);if(!abort.current.signal.aborted){owned.current=URL.createObjectURL(blob);setUrl(owned.current);}}
    catch(e){if(!abort.current.signal.aborted)setError(t('دریافت فایل انجام نشد','Could not load file'));}finally{setBusy(false);}
  }
  useEffect(()=>{
    if((media.kind!=='image'&&!autoPlay)||url||!session)return;
    const observer=new IntersectionObserver(entries=>{if(entries.some(e=>e.isIntersecting)){void load();observer.disconnect();}},{rootMargin:'100px'});
    if(ref.current)observer.observe(ref.current);return ()=>observer.disconnect();
  },[media.id,session]);
  useEffect(()=>()=>{abort.current.abort();if(owned.current)URL.revokeObjectURL(owned.current);},[]);
  useEffect(()=>{if(url&&media.kind==='document'){const a=document.createElement('a');a.href=url;a.download=media.name;a.click();}},[url]);
  // Download image/video/file/voice/music to the device. Uses the
  // already-loaded blob when present, otherwise fetches it first.
  async function download(){
    try{
      let href=url,revoke='';
      if(!href){if(!session)return;const blob=await mediaBlob(session,media.id,new AbortController().signal);href=URL.createObjectURL(blob);revoke=href;}
      const a=document.createElement('a');a.href=href;a.download=media.name||`baam-${media.id}`;document.body.appendChild(a);a.click();a.remove();
      if(revoke)setTimeout(()=>URL.revokeObjectURL(revoke),4000);
    }catch{setError(t('دانلود انجام نشد','Download failed'));}
  }
  return <div ref={ref} className={`media-item media-${media.kind}`}>
    {media.kind==='image'&&url?<button className="image-button" aria-label={t('نمایش تصویر','View image')} onClick={()=>onExpand?.(url)}><img src={url} alt={media.name} loading="lazy" onLoad={onLoaded} onError={onLoaded}/></button>:
      (media.kind==='voice'||media.kind==='music')&&url?<audio src={url} controls preload="metadata"/>:
      media.kind==='video'&&url?<video controls={!autoPlay} autoPlay={autoPlay} muted={autoPlay} src={url} playsInline preload="metadata" onLoadedData={onLoaded} onCanPlay={onLoaded} onError={onLoaded} onEnded={onEnded}/>:
      <button className="file-card" onClick={()=>void load()} disabled={busy} type="button">{media.kind==='document'?<FileText size={28}/>:<Play size={24}/>}<span><strong dir="auto">{media.name}</strong><small>{error||size(media.size)}</small></span>{media.kind==='document'&&<Download size={18}/>}</button>}
    {media.kind==='image'&&error&&<button className="text-button" onClick={()=>void load()}>{error} · {t('تلاش مجدد','Retry')}</button>}
    {!autoPlay&&!hideDownload&&<button type="button" className="media-download" aria-label={t('دانلود','Download')} title={t('دانلود','Download')} onClick={e=>{e.stopPropagation();void download();}}><Download size={16}/></button>}
  </div>;
}
