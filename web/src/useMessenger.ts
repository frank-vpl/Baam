import { useCallback, useEffect, useRef, useState } from 'react';
import { ApiError, defaultServer, request } from './api';
import { clearAccount, read, write } from './db';
import { initialDemo } from './demo';
import type { Chat, Limits, Message, Pending, Session, Snapshot, Story, User } from './types';

export const accountKey=(s:Session|null)=>s?`${s.server}|${s.user.id}|`:'demo|';
export function useMessenger(session:Session|null,notice:(message:string)=>void) {
  const key=accountKey(session), live=!!session;
  const [data,setData]=useState<Snapshot>(()=>session?{chats:[],messages:{},contacts:[],stories:[],user:session.user,drafts:{}}:defaultServer?{chats:[],messages:{},contacts:[],stories:[],user:{id:0,name:'بام',username:'baam'},drafts:{}}:initialDemo());
  const [selected,setSelected]=useState<number|null>(session||defaultServer?null:11);
  const [outbox,setOutbox]=useState<Pending[]>([]);
  const [status,setStatus]=useState<'demo'|'syncing'|'online'|'offline'>(live?'syncing':'demo');
  const [loading,setLoading]=useState(false),[hydrated,setHydrated]=useState(false);
  const [limits,setLimits]=useState<Limits>({text:4096,caption:1024,upload:{image:10*1024**2,video:100*1024**2,voice:20*1024**2,music:40*1024**2,document:100*1024**2,avatar:8*1024**2}});
  const [typing,setTyping]=useState<number|null>(null);
  const [more,setMore]=useState<Record<number,boolean>>({});
  const ref=useRef(data), active=useRef(true),current=useRef(selected),box=useRef(outbox),socket=useRef<WebSocket|null>(null),processing=useRef(false),timer=useRef<ReturnType<typeof setTimeout>|undefined>(undefined);
  const controller=useRef(new AbortController());
  const readCursors=useRef<Record<number,number>>({});
  const queueWrites=useRef<Promise<void>>(Promise.resolve());
  function updateQueue(change:(items:Pending[])=>Pending[]){
    const operation=queueWrites.current.then(async()=>{
      if(!active.current)return;
      const next=change(box.current);
      await write(key+'outbox',next);
      if(active.current){box.current=next;setOutbox(next);}
    });
    queueWrites.current=operation.catch(()=>{});
    return operation;
  }
  ref.current=data; current.current=selected;box.current=outbox;
  const call=useCallback(<T,>(path:string,method='GET',body?:unknown)=>{
    if(!session)throw new Error('Demo mode');
    return request<T>(session,path,method,body,controller.current.signal);
  },[session]);
  function error(e:unknown) {
    if(!active.current || (e instanceof DOMException && e.name==='AbortError'))return;
    if(e instanceof ApiError && e.status===401){window.dispatchEvent(new Event('baam-session-expired'));return;}
    if(e instanceof TypeError){setStatus('offline');return;}
    notice(e instanceof Error?e.message:'درخواست انجام نشد / Request failed');
  }
  useEffect(()=>{
    let cancelled=false;
    Promise.all([read<Snapshot>(key+'snapshot'),read<Pending[]>(key+'outbox')]).then(([cached,pending])=>{
      if(cancelled)return;
      if(cached)setData({...cached,user:session?.user??cached.user});
      if(pending)setOutbox(pending.map(p=>({...p,optimistic:{...p.optimistic,status:p.failed?'failed':'queued'}})));
    }).catch(()=>notice('ذخیره‌سازی محلی در این مرورگر در دسترس نیست / Local storage unavailable')).finally(()=>{if(!cancelled)setHydrated(true);});
    return ()=>{cancelled=true;active.current=false;controller.current.abort();socket.current?.close();clearTimeout(timer.current);};
  },[key]);
  useEffect(()=>{
    if(!hydrated)return;
    const handle=setTimeout(()=>{if(active.current)void write(key+'snapshot',data).catch(()=>notice('فضای ذخیره‌سازی پر است / Storage is full'));},350);
    return ()=>clearTimeout(handle);
  },[data,hydrated,key]);
  const fetchMessages=useCallback(async(cid:number,older=false)=>{
    if(!session)return;
    const prev=ref.current.messages[cid]??[],first=prev.filter(m=>m.id>0)[0];
    const [xs,pins]=await Promise.all([call<Message[]>(`/conversations/${cid}/messages?limit=100${older&&first?`&before=${first.id}`:''}`),call<Message[]>(`/conversations/${cid}/pins?limit=100`)]);
    if(!active.current)return;
    const pinIds=new Set((pins??[]).map(p=>p.id));
    const fresh=(xs??[]).map(message=>({...message,pinned:pinIds.has(message.id)})).sort((a,b)=>a.id-b.id);
    setMore(x=>({...x,[cid]:older?fresh.length===100:x[cid]??fresh.length===100}));
    setData(d=>{
      const old=d.messages[cid]??[];
      // The newest authoritative page also removes deleted/hidden messages in its range.
      const keep=older?old:old.filter(m=>fresh.length===100 && m.id<fresh[0].id);
      const map=new Map([...keep,...fresh].map(m=>[m.id,m]));
      return {...d,messages:{...d.messages,[cid]:[...map.values()].sort((a,b)=>a.id-b.id)}};
    });
    if(!older && fresh.length && document.visibilityState==='visible' && current.current===cid){
      const last=fresh.at(-1)!.id,previous=readCursors.current[cid]??0;
      // The server emits message.read even for an unchanged cursor. Advancing
      // locally before the request prevents a realtime read/resync feedback loop.
      if(last>previous){
        readCursors.current[cid]=last;
        try{await call(`/conversations/${cid}/read`,'POST',{message_id:last});}
        catch(e){readCursors.current[cid]=previous;throw e;}
      }
      if(active.current)setData(d=>({...d,chats:d.chats.map(c=>c.id===cid?{...c,unread_count:0}:c)}));
    }
  },[call,session]);
  const sync=useCallback(async(full=false)=>{
    if(!session || !navigator.onLine || document.visibilityState==='hidden')return;
    try{
      const chats=await call<Chat[]>('/conversations?limit=100');
      if(!active.current)return;
      setData(d=>({...d,chats:chats??[]}));setStatus('online');
      if(current.current)await fetchMessages(current.current);
      if(full){
        const [contacts,stories,me]=await Promise.all([call<User[]>('/contacts?limit=100'),call<Story[]>('/stories?limit=100'),call<{user:User;limits:Limits}>('/me')]);
        if(active.current){setData(d=>({...d,contacts:contacts??[],stories:stories??[],user:me.user}));setLimits(me.limits);}
      }
    }catch(e){error(e);}
  },[call,session,fetchMessages]);
  const process=useCallback(async()=>{
    if(!session||!navigator.onLine||processing.current||!active.current)return;
    processing.current=true;
    try{
      for(const pending of [...box.current]){
        if(!active.current)break;
        if(pending.failed)continue;
        setOutbox(xs=>xs.map(p=>p.client_id===pending.client_id?{...p,optimistic:{...p.optimistic,status:'sending'}}:p));
        try{
          const message=await call<Message>(`/conversations/${pending.chat_id}/messages`,'POST',pending.payload);
          if(!active.current)break;
          setData(d=>({...d,messages:{...d.messages,[pending.chat_id]:[...(d.messages[pending.chat_id]??[]).filter(m=>m.id!==message.id),message].sort((a,b)=>a.id-b.id)},chats:d.chats.map(c=>c.id===pending.chat_id?{...c,last_message:message}:c)}));
          await updateQueue(xs=>xs.filter(p=>p.client_id!==pending.client_id));
        }catch(e){
          if(!active.current)break;
          const failed=e instanceof ApiError && e.status>=400 && e.status<500 && e.status!==429;
          const message=e instanceof Error?e.message:'Request failed';
          await updateQueue(xs=>xs.map(p=>p.client_id===pending.client_id?{...p,failed,error:message,optimistic:{...p.optimistic,status:failed?'failed':'queued'}}:p));
          error(e);break;
        }
      }
    }finally{processing.current=false;}
  },[session,key,call]);
  useEffect(()=>{
    if(!hydrated || !session)return;
    void sync(true);void process();
    let ticks=0;
    const interval=setInterval(()=>{if(document.visibilityState==='visible'){void sync(++ticks%5===0);void process();}},8000);
    const resume=()=>{if(navigator.onLine){void sync(true);void process();}else setStatus('offline');};
    window.addEventListener('online',resume);window.addEventListener('offline',resume);document.addEventListener('visibilitychange',resume);
    // Browser sockets authenticate via a subprotocol; older servers use REST resync.
    let cancelled=false,retries=0,reconnect:ReturnType<typeof setTimeout>|undefined;
    const connect=()=>{
      if(cancelled||!navigator.onLine)return;
      try{
        const url=new URL(`${session.server}/v1/socket`);url.protocol=url.protocol==='https:'?'wss:':'ws:';
        const ws=new WebSocket(url,['baam','baam-auth.'+session.token]);socket.current=ws;
        ws.onmessage=e=>{
          try{const event=JSON.parse(e.data);
            if(event.type==='ready'){retries=0;void sync(true);}
            else if(event.type==='typing'&&event.user_id!==session.user.id&&event.conversation_id===current.current){setTyping(event.conversation_id);clearTimeout(timer.current);timer.current=setTimeout(()=>setTyping(null),3500);}
            else if(event.type!=='typing')void sync(event.type==='invitation.created');
          }catch{/* Ignore unknown future event shapes. */}
        };
        ws.onclose=()=>{if(!cancelled)reconnect=setTimeout(connect,Math.min(60000,3000*2**retries++));};
        ws.onerror=()=>ws.close();
      }catch{reconnect=setTimeout(connect,60000);}
    };
    connect();
    return ()=>{cancelled=true;clearTimeout(reconnect);clearInterval(interval);socket.current?.close();window.removeEventListener('online',resume);window.removeEventListener('offline',resume);document.removeEventListener('visibilitychange',resume);};
  },[hydrated,session,sync,process]);
  useEffect(()=>{if(session&&selected&&hydrated){setLoading(true);void fetchMessages(selected).catch(error).finally(()=>{if(active.current)setLoading(false);});}},[selected,hydrated,session,fetchMessages]);
  async function send(cid:number,payload:Record<string,unknown>) {
    const client_id=crypto.randomUUID();
    const optimistic:Message={id:-Date.now(),conversation_id:cid,sender_id:data.user.id,sender:data.user,client_id,kind:String(payload.kind??'text'),body:String(payload.body??''),caption:String(payload.caption??''),created_at:new Date().toISOString(),reply_id:payload.reply_id as number|undefined,status:'queued',media:payload.demo_media as Message['media']};
    if(!live){
      const message={...optimistic,id:Date.now(),status:undefined,seen_count:0};
      if(payload.kind==='poll')message.poll={question:String(payload.body),options:payload.options as string[],counts:(payload.options as string[]).map(()=>0),choice:-1,closed:false};
      if(payload.forward_id){const original=Object.values(data.messages).flat().find(m=>m.id===payload.forward_id);if(original)Object.assign(message,original,{id:Date.now(),conversation_id:cid,sender_id:data.user.id,sender:data.user,client_id,forward_id:original.id});}
      setData(d=>({...d,messages:{...d.messages,[cid]:[...(d.messages[cid]??[]),message]},chats:d.chats.map(c=>c.id===cid?{...c,last_message:message}:c)}));return;
    }
    const {demo_media:_,...clean}=payload;
    const pending:Pending={client_id,chat_id:cid,payload:{...clean,client_id},optimistic};
    await updateQueue(xs=>[...xs,pending]); // Durable UUID and payload before the first network attempt.
    if(!active.current)return;
    void process();
  }
  async function mutateMessage(message:Message,action:string,value?:unknown) {
    if(live){
      if(action==='edit')await call(`/messages/${message.id}`,'PATCH',value);
      if(action==='delete')await call(`/messages/${message.id}?scope=${value??'self'}`,'DELETE');
      if(action==='react')await call(`/messages/${message.id}/reaction`,'PUT',{emoji:value});
      if(action==='pin')await call(`/messages/${message.id}/pin`,'PUT',{pinned:value});
      if(action==='vote')await call(`/messages/${message.id}/vote`,'POST',{choice:value});
      await fetchMessages(message.conversation_id);return;
    }
    setData(d=>({...d,messages:{...d.messages,[message.conversation_id]:(d.messages[message.conversation_id]??[]).filter(m=>!(m.id===message.id&&action==='delete')).map(m=>{
      if(m.id!==message.id)return m;
      if(action==='edit')return {...m,...value as object,edited:true};
      if(action==='pin')return {...m,pinned:!!value};
      if(action==='react'){const others=(m.reactions??[]).filter(r=>!r.mine),match=others.find(r=>r.emoji===value);return {...m,reactions:value?[...others.filter(r=>r.emoji!==value),{emoji:String(value),mine:true,count:(match?.count??0)+1}]:others};}
      if(action==='vote'&&m.poll){const counts=[...m.poll.counts];if(m.poll.choice>=0)counts[m.poll.choice]--;counts[Number(value)]++;return {...m,poll:{...m.poll,choice:Number(value),counts}};}
      return m;
    })}}));
  }
  async function pinChat(chat:Chat) {
    if(!chat.pinned&&data.chats.filter(c=>c.pinned).length>=5)throw new Error('حداکثر ۵ گفتگوی سنجاق‌شده / You can pin up to 5 chats');
    if(live)await call(`/conversations/${chat.id}/pin`,'PUT',{pinned:!chat.pinned});
    setData(d=>({...d,chats:d.chats.map(c=>c.id===chat.id?{...c,pinned:!c.pinned}:c)}));
  }
  async function newChat(values:Record<string,unknown>):Promise<Chat> {
    const chat=live?await call<Chat>('/conversations','POST',values):{...values,id:Date.now(),owner_id:data.user.id,can_post:true,title:values.kind==='direct'?(data.contacts.find(u=>u.username===String(values.identity).replace('@',''))?.name??String(values.identity)):String(values.title)} as Chat;
    setData(d=>({...d,chats:[chat,...d.chats.filter(c=>c.id!==chat.id)]}));setSelected(chat.id);return chat;
  }
  function draft(cid:number,text:string){setData(d=>({...d,drafts:{...d.drafts,[cid]:text}}));}
  async function retry(id:string){await updateQueue(xs=>xs.map(p=>p.client_id===id?{...p,failed:false,optimistic:{...p.optimistic,status:'queued'}}:p));void process();}
  async function discard(id:string){await updateQueue(xs=>xs.filter(p=>p.client_id!==id));}
  async function flush(){await write(key+'snapshot',ref.current);await queueWrites.current;}
  async function erase(){controller.current.abort();active.current=false;socket.current?.close();await queueWrites.current;await clearAccount(key);}
  function type(cid:number){if(socket.current?.readyState===WebSocket.OPEN)socket.current.send(JSON.stringify({type:'typing',conversation_id:cid}));}
  return {data,setData,selected,setSelected,status,loading,hydrated,limits,outbox,typing,more,send,mutateMessage,pinChat,newChat,draft,retry,discard,call,sync,fetchMessages,erase,flush,type,error};
}
