import { useCallback, useEffect, useRef, useState } from 'react';
import { ApiError, defaultServer, request } from './api';
import { clearAccount, read, write } from './db';
import { initialDemo } from './demo';
import type { Chat, LastReaction, Limits, Message, Pending, Session, Snapshot, Story, User } from './types';
import { applyStoryViewEvent, applyViewSeenEvent, clearServerReactions, isViewSeenEvent, latestReaction, isDeletedChat, isEmptyPendingChat, makePendingChat, mergeServerChats, normalizeIdentity, reactionSignature, serverReactionCount, serverReactionSignature, sortChats, toggleReaction, unseenReactions, type CountEvent } from './chatLogic';
import { bannedNoticeBilingual, clearChatBanned, isBanEvent, isBannedChat, isBannedError, markChatBanned } from './bans';

export const accountKey=(s:Session|null)=>s?`${s.server}|${s.user.id}|`:'demo|';
export function useMessenger(session:Session|null,notice:(message:string)=>void) {
  const key=accountKey(session), live=!!session;
  const [data,setData]=useState<Snapshot>(()=>session?{chats:[],messages:{},contacts:[],stories:[],user:session.user,drafts:{}}:defaultServer?{chats:[],messages:{},contacts:[],stories:[],user:{id:0,name:'بام',username:'baam'},drafts:{}}:initialDemo());
  const [selected,setSelectedState]=useState<number|null>(session||defaultServer?null:11);
  const [outbox,setOutbox]=useState<Pending[]>([]);
  const [status,setStatus]=useState<'demo'|'syncing'|'online'|'offline'>(live?'syncing':'demo');
  const [hydrated,setHydrated]=useState(false);
  // Silent bookkeeping only (never a spinner): `synced` suppresses the empty
  // list until the first server answer, `loadedChats` does the same for the
  // empty-conversation placeholder while messages load in the background.
  const [synced,setSynced]=useState(!live),[loadedChats,setLoadedChats]=useState<Record<number,boolean>>({});
  const [limits,setLimits]=useState<Limits>({text:4096,caption:1024,upload:{image:10*1024**2,video:100*1024**2,voice:20*1024**2,music:40*1024**2,document:100*1024**2,avatar:8*1024**2}});
  const [typing,setTyping]=useState<number|null>(null);
  const [more,setMore]=useState<Record<number,boolean>>({});
  const ref=useRef(data), active=useRef(true),current=useRef(selected),box=useRef(outbox),socket=useRef<WebSocket|null>(null),processing=useRef(false),timer=useRef<ReturnType<typeof setTimeout>|undefined>(undefined);
  const controller=useRef(new AbortController());
  const readCursors=useRef<Record<number,number>>({});
  // Bare "viewed" notices already counted this session (messageId:userId),
  // so a repeated socket notice cannot inflate a view count twice.
  const countedViews=useRef<Set<string>>(new Set());
  const queueWrites=useRef<Promise<void>>(Promise.resolve());
  const reactChains=useRef(new Map<number,Promise<void>>());
  const syncState=useRef({running:false,pending:false,pendingFull:false});
  const socketOpen=useRef(false);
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
  function setSelected(id:number|null){
    const previous=current.current;
    if(previous!==null&&previous!==id){
      const chat=ref.current.chats.find(c=>c.id===previous);
      if(chat&&isEmptyPendingChat(chat,ref.current.drafts,ref.current.messages,new Set(box.current.map(p=>p.chat_id))))
        setData(d=>({...d,chats:d.chats.filter(c=>c.id!==previous)}));
    }
    setSelectedState(id);
  }
  const call=useCallback(<T,>(path:string,method='GET',body?:unknown)=>{
    if(!session)throw new Error('Demo mode');
    return request<T>(session,path,method,body,controller.current.signal);
  },[session]);
  function error(e:unknown) {
    if(!active.current || (e instanceof DOMException && e.name==='AbortError'))return;
    if(e instanceof ApiError && e.status===401){window.dispatchEvent(new Event('baam-session-expired'));return;}
    if(e instanceof TypeError){setStatus('offline');return;}
    if(isBannedError(e)){notice(bannedNoticeBilingual());return;}
    notice(e instanceof Error?e.message:'درخواست انجام نشد / Request failed');
  }
  useEffect(()=>{
    let cancelled=false;
    Promise.all([read<Snapshot>(key+'snapshot'),read<Pending[]>(key+'outbox')]).then(([cached,pending])=>{
      if(cancelled)return;
      if(cached){
        // Baseline reactions already in the cache (unless the server flagged
        // them unseen): only reactions that arrive after this notify.
        const reactionSeen={...cached.reactionSeen};
        for(const chat of cached.chats){
          const flagged=new Set([...(chat.unseen_reactions??[]),...(cached.reactionNotices??[]).filter(n=>n.conversation_id===chat.id)].map(r=>r.message_id));
          for(const msg of cached.messages[chat.id]??[]){
            if(msg.sender_id===(session?.user.id??cached.user.id)&&msg.id>0&&reactionSeen[msg.id]===undefined
              &&!msg.has_unseen_reactions&&!msg.reactions_unseen&&!(msg.unseen_reaction_count??0)&&!flagged.has(msg.id)
              &&!(latestReaction(chat)?.message_id===msg.id&&(serverReactionCount(chat)??0)>0))
              reactionSeen[msg.id]=reactionSignature(msg);
          }
        }
        setData({...cached,reactionSeen,chats:cached.chats.filter(c=>!isDeletedChat(c,cached.deleted)),user:session?.user??cached.user});
      }
      if(pending)setOutbox(pending.map(p=>({...p,optimistic:{...p.optimistic,status:p.failed?'failed':'queued'}})));
    }).catch(()=>notice('ذخیره‌سازی محلی در این مرورگر در دسترس نیست / Local storage unavailable')).finally(()=>{if(!cancelled)setHydrated(true);});
    return ()=>{cancelled=true;active.current=false;controller.current.abort();socket.current?.close();clearTimeout(timer.current);};
  },[key]);
  useEffect(()=>{
    if(!hydrated)return;
    const handle=setTimeout(()=>{if(active.current)void write(key+'snapshot',data).catch(()=>notice('فضای ذخیره‌سازی پر است / Storage is full'));},350);
    return ()=>clearTimeout(handle);
  },[data,hydrated,key]);
  // Remove a conversation from this device after delete/clear (or when the
  // server says it is gone). The tombstone stops sync/cache resurrecting it.
  const removeChatLocally=useCallback((chatId:number,hard=false)=>{
    const chat=ref.current.chats.find(c=>c.id===chatId);
    setData(d=>{
      const messages={...d.messages};delete messages[chatId];
      const drafts={...d.drafts};delete drafts[chatId];
      const deleted=chatId>0?{...d.deleted,[chatId]:{last:chat?.last_message?.id??d.deleted?.[chatId]?.last??0,hard:hard||d.deleted?.[chatId]?.hard}}:d.deleted;
      return {...d,chats:d.chats.filter(c=>c.id!==chatId),messages,drafts,deleted};
    });
    setSelectedState(currentSelected=>currentSelected===chatId?null:currentSelected);
    void updateQueue(xs=>xs.filter(p=>p.chat_id!==chatId));
  },[key]);
  const fetchMessages=useCallback(async(cid:number,older=false)=>{
    if(!session||cid<=0)return; // local-only pending chats have no server history yet
    const prev=ref.current.messages[cid]??[],first=prev.filter(m=>m.id>0)[0];
    let xs:Message[],pins:Message[];
    try{[xs,pins]=await Promise.all([call<Message[]>(`/conversations/${cid}/messages?limit=100${older&&first?`&before=${first.id}`:''}`),call<Message[]>(`/conversations/${cid}/pins?limit=100`)]);}
    catch(e){
      const known=ref.current.chats.find(c=>c.id===cid);
      if(isBannedError(e)||(e instanceof ApiError&&e.status===404&&known&&isBannedChat(known))){
        setLoadedChats(x=>x[cid]?x:{...x,[cid]:true});
        setData(d=>({...d,chats:d.chats.map(c=>c.id===cid?markChatBanned(c):c)}));
        return;
      }
      if(e instanceof ApiError&&e.status===404){removeChatLocally(cid,true);return;}throw e;
    }
    if(!active.current)return;
    const pinIds=new Set((pins??[]).map(p=>p.id));
    // A realtime view/seen patch may be newer than this page: counts only
    // grow, so a fetch must never move them backwards on screen.
    const known=new Map(prev.map(m=>[m.id,m]));
    const fresh=(xs??[]).map(message=>{const old=known.get(message.id);const next={...message,pinned:pinIds.has(message.id),
      views:Math.max(message.views??0,old?.views??0),seen_count:Math.max(message.seen_count??0,old?.seen_count??0)};
      // Preserve identity for unchanged messages so memoized bubbles skip.
      return old&&JSON.stringify(old)===JSON.stringify(next)?old:next;}).sort((a,b)=>a.id-b.id);
    setMore(x=>({...x,[cid]:older?fresh.length===100:x[cid]??fresh.length===100}));
    setLoadedChats(x=>x[cid]?x:{...x,[cid]:true});
    setData(d=>{
      const old=d.messages[cid]??[];
      // Seed a baseline for my messages seen for the first time (their
      // existing reactions do not notify); a message already in the cache
      // keeps the cached signature as baseline, so a reaction that arrived
      // since then shows up as unseen. Server-flagged messages stay unseeded.
      const reactionSeen={...d.reactionSeen};
      const chat=d.chats.find(c=>c.id===cid);
      const flagged=new Set([...(chat?.unseen_reactions??[]),...(d.reactionNotices??[]).filter(n=>n.conversation_id===cid)].map(r=>r.message_id));
      for(const msg of fresh){
        if(msg.sender_id!==d.user.id||msg.id<=0||reactionSeen[msg.id]!==undefined)continue;
        if(msg.has_unseen_reactions||msg.reactions_unseen||(msg.unseen_reaction_count??0)>0||flagged.has(msg.id)
          ||(latestReaction(chat)?.message_id===msg.id&&(serverReactionCount(chat)??0)>0))continue;
        const cached=old.find(m=>m.id===msg.id);
        reactionSeen[msg.id]=reactionSignature(cached??msg);
      }
      // The newest authoritative page also removes deleted/hidden messages in its range.
      const keep=older?old:old.filter(m=>fresh.length===100 && m.id<fresh[0].id);
      const map=new Map([...keep,...fresh].map(m=>[m.id,m]));
      // A newer message arriving in any chat moves it up the list at once,
      // without waiting for the next conversation-list sync.
      const newest=fresh.at(-1);
      const chats=newest?sortChats(d.chats.map(c=>c.id===cid&&newest.id>(c.last_message?.id??0)?{...c,last_message:newest}:c)):d.chats;
      return {...d,chats,reactionSeen,messages:{...d.messages,[cid]:[...map.values()].sort((a,b)=>a.id-b.id)}};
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
  },[call,session,removeChatLocally]);
  const syncOnce=useCallback(async(full=false)=>{
    if(!session)return;
    if(!navigator.onLine){setSynced(true);return;}
    if(document.visibilityState==='hidden')return;
    try{
      const chats=await call<Chat[]>('/conversations?limit=100');
      if(!active.current)return;
      setData(d=>{const merged=mergeServerChats(d.chats,chats??[],d.deleted,d.reactionAck);const present=new Set(merged.map(c=>c.id));const deleted=Object.fromEntries(Object.entries(d.deleted??{}).filter(([id])=>!present.has(Number(id))));return {...d,chats:merged,deleted};});setStatus('online');setSynced(true);
      // Unseen reaction notifications (jump targets for the @ button).
      // Only fetched while the server reports some; older servers 404 and
      // the local signature tracking above carries on alone.
      if((chats??[]).some(c=>(serverReactionCount(c)??0)>0)){
        try{const notices=await call<LastReaction[]>('/reaction-notifications?unseen=true&limit=100');
          if(active.current)setData(d=>{const acked=new Set((chats??[]).filter(c=>d.reactionAck?.[c.id]===serverReactionSignature(c)).map(c=>c.id));
            return {...d,reactionNotices:(notices??[]).filter(n=>!acked.has(n.conversation_id??-1))};});}catch{/* local fallback */}
      }else if(ref.current.reactionNotices?.length)setData(d=>({...d,reactionNotices:[]}));
      if(current.current)await fetchMessages(current.current);
      if(full){
        const [contacts,stories,me]=await Promise.all([call<User[]>('/contacts?limit=100'),call<Story[]>('/stories?limit=100'),call<{user:User;limits:Limits}>('/me')]);
        if(active.current){setData(d=>({...d,contacts:contacts??[],stories:stories??[],user:me.user}));setLimits(me.limits);}
      }
    }catch(e){setSynced(true);error(e);}
  },[call,session,fetchMessages]);
  // Coalesce sync bursts (busy group socket events + polling): one sync in
  // flight, at most one trailing sync, full flag preserved.
  const sync=useCallback(async(full=false)=>{
    const state=syncState.current;
    if(state.running){state.pending=true;state.pendingFull=state.pendingFull||full;return;}
    state.running=true;
    try{
      let nextFull=full;
      do{state.pending=false;state.pendingFull=false;await syncOnce(nextFull);nextFull=state.pendingFull;}while(state.pending);
    }finally{state.running=false;}
  },[syncOnce]);
  // Swap a local-only pending chat for its real server conversation once the
  // first message creates it: messages, draft, selection and pin carry over.
  function remapChat(tempId:number,real:Chat){
    const local=ref.current.chats.find(c=>c.id===tempId);
    setData(d=>{
      const merged:Chat={...real,pinned:local?.pinned??real.pinned,last_message:local?.last_message&&local.last_message.id<0?local.last_message:real.last_message};
      const messages={...d.messages},localMessages=messages[tempId]??[],existing=messages[real.id]??[];
      messages[real.id]=[...existing,...localMessages.filter(m=>!existing.some(x=>x.id===m.id))].sort((a,b)=>a.id-b.id);
      delete messages[tempId];
      const drafts={...d.drafts};
      if(drafts[tempId]!==undefined&&drafts[real.id]===undefined)drafts[real.id]=drafts[tempId];
      delete drafts[tempId];
      return {...d,chats:sortChats([merged,...d.chats.filter(c=>c.id!==tempId&&c.id!==real.id)]),messages,drafts};
    });
    if(current.current===tempId)setSelected(real.id);
    if(live&&local?.pinned&&!real.pinned)void call(`/conversations/${real.id}/pin`,'PUT',{pinned:true}).catch(()=>{});
  }
  const process=useCallback(async()=>{
    if(!session||!navigator.onLine||processing.current||!active.current)return;
    processing.current=true;
    const resolved=new Map<number,number>(); // pending temp id -> created server id, this run
    try{
      for(const pending of [...box.current]){
        if(!active.current)break;
        if(pending.failed)continue;
        setOutbox(xs=>xs.map(p=>p.client_id===pending.client_id?{...p,optimistic:{...p.optimistic,status:'sending'}}:p));
        let chatId=resolved.get(pending.chat_id)??pending.chat_id,creating=false;
        try{
          if(pending.create&&chatId===pending.chat_id){
            // First message to a pending direct chat: only now does the
            // conversation get created on the server (or the existing direct
            // conversation with this person is returned and merged in).
            creating=true;const created=await call<Chat>('/conversations','POST',pending.create);creating=false;
            if(!active.current)break;
            chatId=created.id;resolved.set(pending.chat_id,chatId);
            remapChat(pending.chat_id,created);
            await updateQueue(xs=>xs.map(p=>p.chat_id===pending.chat_id?{...p,chat_id:chatId,create:undefined,optimistic:{...p.optimistic,conversation_id:chatId}}:p));
            void fetchMessages(chatId).catch(()=>{}); // history, if it already existed
          }
          const message=await call<Message>(`/conversations/${chatId}/messages`,'POST',pending.payload);
          if(!active.current)break;
          setData(d=>({...d,messages:{...d.messages,[chatId]:[...(d.messages[chatId]??[]).filter(m=>m.id!==message.id),message].sort((a,b)=>a.id-b.id)},chats:sortChats(d.chats.map(c=>c.id===chatId?{...c,last_message:message}:c))}));
          await updateQueue(xs=>xs.filter(p=>p.client_id!==pending.client_id));
        }catch(e){
          if(!active.current)break;
          if(!creating&&isBannedError(e)){
            await updateQueue(xs=>xs.filter(p=>p.chat_id!==chatId&&p.chat_id!==pending.chat_id));
            setData(d=>({...d,chats:d.chats.map(c=>c.id===chatId?markChatBanned(c):c)}));
            notice(bannedNoticeBilingual(ref.current.chats.find(c=>c.id===chatId)?.kind));
            continue;
          }
          if(!creating&&e instanceof ApiError&&e.status===404){
            // Conversation was deleted (e.g. both sides cleared it): drop its
            // queued messages and remove it locally instead of erroring.
            await updateQueue(xs=>xs.filter(p=>p.chat_id!==chatId&&p.chat_id!==pending.chat_id));
            removeChatLocally(chatId,true);continue;
          }
          const failed=e instanceof ApiError && e.status>=400 && e.status<500 && e.status!==429;
          const message=e instanceof Error?e.message:'Request failed';
          await updateQueue(xs=>xs.map(p=>p.client_id===pending.client_id?{...p,failed,error:message,optimistic:{...p.optimistic,status:failed?'failed':'queued'}}:p));
          error(e);break;
        }
      }
    }finally{processing.current=false;}
  },[session,key,call,fetchMessages,removeChatLocally]);
  useEffect(()=>{
    if(!hydrated || !session)return;
    void sync(true);void process();
    let ticks=0;
    const interval=setInterval(()=>{if(document.visibilityState==='visible'){ticks++;void process();
      // Socket is the live path; polling is only a safety net. With the
      // socket open, sync every ~32s instead of refetching chats+100
      // messages every 8s.
      if(!socketOpen.current||ticks%4===0)void sync(ticks%20===0);}},8000);
    const resume=()=>{if(navigator.onLine){void sync(true);void process();}else setStatus('offline');};
    window.addEventListener('online',resume);window.addEventListener('offline',resume);document.addEventListener('visibilitychange',resume);
    // View/seen socket events patch counts into the messages already on
    // screen: no refetch, no reload, no spinner. Only a shape we cannot
    // recognise at all falls back to the silent resync below.
    const applyCountEvent=(event:CountEvent):boolean=>{
      let cid=Number(event.conversation_id)||0;
      // A read cursor is only meaningful inside its own conversation; if the
      // event omitted it, find the loaded conversation holding that message.
      if(!cid&&event.type?.endsWith('.read')&&Number(event.message_id)){
        const found=Object.entries(ref.current.messages).find(([,list])=>list.some(m=>m.id===Number(event.message_id)));
        if(found)cid=Number(found[0]);
        else return false; // cursor without its conversation: resync instead
      }
      const countedSnapshot=new Set(countedViews.current);
      // Decide handled/newly-counted from the current snapshot first; the
      // state updater then re-applies the same pure patch to the latest
      // state with the same counted snapshot, so it stays idempotent.
      const probe=event.type?.startsWith('story.')
        ? applyStoryViewEvent(ref.current.stories,event,session.user.id,countedSnapshot)
        : applyViewSeenEvent(cid?ref.current.messages[cid]??[]:Object.values(ref.current.messages).flat(),event,session.user.id,countedSnapshot);
      if(!probe.handled)return false;
      for(const key of probe.counted)countedViews.current.add(key);
      // Reading on another device: my unread badge for that chat drops now,
      // and the local read cursor advances so we do not re-post it.
      const actorId=Number(event.user_id)||Number(event.reader_id)||0;
      const cursor=Number(event.up_to_message_id)||Number(event.read_id)||(event.type?.endsWith('.read')?Number(event.message_id)||0:0);
      const ownRead=actorId===session.user.id&&!!cid&&!!cursor;
      if(ownRead)readCursors.current[cid]=Math.max(readCursors.current[cid]??0,cursor);
      setData(d=>{
        if(event.type?.startsWith('story.')){
          const r=applyStoryViewEvent(d.stories,event,session.user.id,countedSnapshot);
          return r.stories===d.stories?d:{...d,stories:r.stories};
        }
        let messages=d.messages;
        for(const [key,list] of Object.entries(d.messages)){
          if(cid&&Number(key)!==cid)continue;
          const r=applyViewSeenEvent(list,event,session.user.id,countedSnapshot);
          if(r.messages!==list){if(messages===d.messages)messages={...d.messages};messages[Number(key)]=r.messages;}
        }
        let chats=d.chats;
        const nextChats=d.chats.map(c=>{
          let next=c;
          if(c.last_message&&(!cid||c.id===cid)){
            const r=applyViewSeenEvent([c.last_message],event,session.user.id,countedSnapshot);
            if(r.messages[0]!==c.last_message)next={...next,last_message:r.messages[0]};
          }
          if(ownRead&&c.id===cid&&c.unread_count)next={...next,unread_count:0};
          return next;
        });
        if(nextChats.some((c,i)=>c!==d.chats[i]))chats=nextChats;
        return messages===d.messages&&chats===d.chats?d:{...d,messages,chats};
      });
      return true;
    };
    // Browser sockets authenticate via a subprotocol; older servers use REST resync.
    let cancelled=false,retries=0,reconnect:ReturnType<typeof setTimeout>|undefined,syncTimer:ReturnType<typeof setTimeout>|undefined,syncFull=false;
    const scheduleSync=(full=false)=>{syncFull=syncFull||full;clearTimeout(syncTimer);syncTimer=setTimeout(()=>{const f=syncFull;syncFull=false;void sync(f);},350);};
    const connect=()=>{
      if(cancelled||!navigator.onLine)return;
      try{
        const url=new URL(`${session.server}/v1/socket`);url.protocol=url.protocol==='https:'?'wss:':'ws:';
        const ws=new WebSocket(url,['baam','baam-auth.'+session.token]);socket.current=ws;
        ws.onopen=()=>{socketOpen.current=true;};
        ws.onmessage=e=>{
          try{const event=JSON.parse(e.data);
            if(event.type==='ready'){retries=0;void sync(true);}
            else if(isBanEvent(event,session.user.id)){
              const cid=Number(event.conversation_id)||0;
              if(cid)setData(d=>({...d,chats:d.chats.map(c=>c.id===cid?markChatBanned(c):c)}));
              if(cid===current.current)notice(bannedNoticeBilingual(ref.current.chats.find(c=>c.id===cid)?.kind));
              scheduleSync(false);
            }
            else if(typeof event.type==='string'&&/unban/i.test(event.type)){
              const cid=Number(event.conversation_id)||0;
              if(cid)setData(d=>({...d,chats:d.chats.map(c=>c.id===cid?clearChatBanned(c):c)}));
              scheduleSync(false);
            }
            else if(event.type==='typing'&&event.user_id!==session.user.id&&event.conversation_id===current.current){setTyping(event.conversation_id);clearTimeout(timer.current);timer.current=setTimeout(()=>setTyping(null),3500);}
            else if(isViewSeenEvent(event)){if(!applyCountEvent(event))scheduleSync(false);}
            else if(event.type!=='typing')scheduleSync(event.type==='invitation.created');
          }catch{/* Ignore unknown future event shapes. */}
        };
        ws.onclose=()=>{socketOpen.current=false;if(!cancelled)reconnect=setTimeout(connect,Math.min(60000,3000*2**retries++));};
        ws.onerror=()=>ws.close();
      }catch{reconnect=setTimeout(connect,60000);}
    };
    connect();
    return ()=>{cancelled=true;socketOpen.current=false;clearTimeout(reconnect);clearTimeout(syncTimer);clearInterval(interval);socket.current?.close();window.removeEventListener('online',resume);window.removeEventListener('offline',resume);document.removeEventListener('visibilitychange',resume);};
  },[hydrated,session,sync,process]);
  useEffect(()=>{if(session&&selected&&selected>0&&hydrated)void fetchMessages(selected).catch(error);},[selected,hydrated,session,fetchMessages]);
  async function send(cid:number,payload:Record<string,unknown>) {
    const chat=data.chats.find(c=>c.id===cid);
    if(chat&&isBannedChat(chat))throw new Error(bannedNoticeBilingual(chat.kind));
    const client_id=crypto.randomUUID();
    const optimistic:Message={id:-Date.now(),conversation_id:cid,sender_id:data.user.id,sender:data.user,client_id,kind:String(payload.kind??'text'),body:String(payload.body??''),caption:String(payload.caption??''),created_at:new Date().toISOString(),reply_id:payload.reply_id as number|undefined,status:'queued',media:payload.demo_media as Message['media']};
    if(!live){
      let target=cid;
      if(chat?.local_only){target=Date.now();remapChat(cid,{...chat,id:target,local_only:false,pending_identity:undefined,pending_user:undefined,owner_id:data.user.id});}
      const message={...optimistic,id:Date.now(),conversation_id:target,status:undefined,seen_count:0};
      if(payload.kind==='poll')message.poll={question:String(payload.body),options:payload.options as string[],counts:(payload.options as string[]).map(()=>0),choice:-1,closed:false};
      if(payload.forward_id){const original=Object.values(data.messages).flat().find(m=>m.id===payload.forward_id);if(original)Object.assign(message,original,{id:Date.now(),conversation_id:target,sender_id:data.user.id,sender:data.user,client_id,forward_id:original.id});}
      setData(d=>({...d,messages:{...d.messages,[target]:[...(d.messages[target]??[]),message]},chats:sortChats(d.chats.map(c=>c.id===target?{...c,last_message:message}:c))}));return;
    }
    const {demo_media:_,...clean}=payload;
    const pending:Pending={client_id,chat_id:cid,payload:{...clean,client_id},optimistic,...(chat?.local_only&&chat.pending_identity?{create:{kind:'direct',identity:chat.pending_identity}}:{})};
    // Show the message in the list and move the chat to the top right away,
    // before any network round-trip.
    setData(d=>({...d,chats:sortChats(d.chats.map(c=>c.id===cid?{...c,last_message:optimistic}:c))}));
    await updateQueue(xs=>[...xs,pending]); // Durable UUID and payload before the first network attempt.
    if(!active.current)return;
    void process();
  }
  async function mutateMessage(message:Message,action:string,value?:unknown) {
    if(action==='react'&&live){
      const run=async()=>{
        setData(d=>({...d,messages:{...d.messages,[message.conversation_id]:(d.messages[message.conversation_id]??[]).map(m=>m.id===message.id?{...m,reactions:toggleReaction(m.reactions,String(value??''))}:m)}}));
        try{await call(`/messages/${message.id}/reaction`,'PUT',{emoji:value});}
        catch(e){await fetchMessages(message.conversation_id).catch(()=>{});if(!(e instanceof ApiError&&e.status===404))throw e;return;}
        // Optimistic toggle is authoritative enough; the coalesced socket
        // sync reconciles counts without refetching 100 messages per tap.
      };
      const chained=(reactChains.current.get(message.id)??Promise.resolve()).then(run,run);
      reactChains.current.set(message.id,chained.catch(()=>{}));
      return chained;
    }
    // Reactions toggle optimistically: tapping my own chip again removes it
    // on screen immediately; the API call below persists the same toggle
    // (PUT with emoji:'' removes my reaction) and the refetch reconciles.
    if(action==='react')setData(d=>({...d,messages:{...d.messages,[message.conversation_id]:(d.messages[message.conversation_id]??[]).map(m=>m.id===message.id?{...m,reactions:toggleReaction(m.reactions,String(value??''))}:m)}}));
    if(live){
      try{
        if(action==='edit')await call(`/messages/${message.id}`,'PATCH',value);
        if(action==='delete')await call(`/messages/${message.id}?scope=${value??'self'}`,'DELETE');
        if(action==='react')await call(`/messages/${message.id}/reaction`,'PUT',{emoji:value});
        if(action==='pin')await call(`/messages/${message.id}/pin`,'PUT',{pinned:value});
        if(action==='vote')await call(`/messages/${message.id}/vote`,'POST',{choice:value});
      }catch(e){
        // Already gone on the server: refresh silently (fetchMessages removes
        // the chat locally if the whole conversation is gone) instead of erroring.
        if(e instanceof ApiError&&e.status===404){await fetchMessages(message.conversation_id).catch(()=>{});return;}
        if(action==='react')await fetchMessages(message.conversation_id).catch(()=>{}); // roll back optimistic toggle
        throw e;
      }
      await fetchMessages(message.conversation_id);return;
    }
    setData(d=>({...d,messages:{...d.messages,[message.conversation_id]:(d.messages[message.conversation_id]??[]).filter(m=>!(m.id===message.id&&action==='delete')).map(m=>{
      if(m.id!==message.id)return m;
      if(action==='edit')return {...m,...value as object,edited:true};
      if(action==='pin')return {...m,pinned:!!value};
      if(action==='react')return m; // already applied optimistically above
      if(action==='vote'&&m.poll){const counts=[...m.poll.counts];if(m.poll.choice>=0)counts[m.poll.choice]--;counts[Number(value)]++;return {...m,poll:{...m.poll,choice:Number(value),counts}};}
      return m;
    })}}));
  }
  // Acknowledge unseen reactions on one of my messages (the @ button jump):
  // re-baseline locally at once, tell the server if it supports it, and
  // remember the acknowledged server state so a stale sync cannot revive it.
  async function markReactionSeen(chatId:number,message:Message,count=1) {
    setData(d=>{
      const reactionSeen={...d.reactionSeen,[message.id]:reactionSignature(message)};
      let reactionAck=d.reactionAck;
      const chats=d.chats.map(c=>{
        if(c.id!==chatId)return c;
        const remaining=unseenReactions(d.messages[chatId]??[],d.user.id,reactionSeen,c)
          .filter(u=>u.message.id!==message.id);
        const serverLeft=Math.max(0,(serverReactionCount(c)??0)-count);
        if(!remaining.length&&serverLeft===0&&(serverReactionCount(c)??0)>0)
          reactionAck={...reactionAck,[chatId]:serverReactionSignature(c)};
        return {...c,
          ...(c.unread_reaction_count!==undefined?{unread_reaction_count:Math.max(0,c.unread_reaction_count-count)}:{}),
          ...(c.unseen_reaction_count!==undefined?{unseen_reaction_count:Math.max(0,c.unseen_reaction_count-count)}:{}),
          ...(c.reaction_unread_count!==undefined?{reaction_unread_count:Math.max(0,c.reaction_unread_count-count)}:{}),
          ...(c.unseen_reactions?{unseen_reactions:c.unseen_reactions.filter(r=>r.message_id!==message.id)}:{}),
          ...(latestReaction(c)?.message_id===message.id&&serverLeft===0?{last_reaction:undefined,latest_reaction:undefined}:{})};
      });
      return {...d,chats,reactionSeen,reactionAck,reactionNotices:(d.reactionNotices??[]).filter(n=>n.message_id!==message.id)};
    });
    if(live&&chatId>0&&message.id>0){
      // Endpoint is server-dependent; local acknowledgement above already
      // applied, so any failure here is silent.
      try{await call('/reaction-notifications/seen','POST',{message_id:message.id});}
      catch(e){
        if(e instanceof ApiError&&e.status===404)
          await call(`/conversations/${chatId}/reactions/seen`,'POST',{message_id:message.id}).catch(()=>{});
      }
    }
  }
  // Acknowledge a server-reported unseen state whose message is not loaded
  // (nothing left to jump to): clears the indicator instead of sticking.
  function ackServerReactions(chatId:number){
    setData(d=>({...d,
      reactionAck:{...d.reactionAck,...Object.fromEntries(d.chats.filter(c=>c.id===chatId).map(c=>[chatId,serverReactionSignature(c)]))},
      reactionNotices:(d.reactionNotices??[]).filter(n=>n.conversation_id!==chatId),chats:d.chats.map(c=>c.id===chatId?clearServerReactions(c):c)}));
  }
  async function pinChat(chat:Chat) {
    if(!chat.pinned&&data.chats.filter(c=>c.pinned).length>=5)throw new Error('حداکثر ۵ گفتگوی سنجاق‌شده / You can pin up to 5 chats');
    if(live&&!chat.local_only){try{await call(`/conversations/${chat.id}/pin`,'PUT',{pinned:!chat.pinned});}catch(e){if(e instanceof ApiError&&e.status===404){removeChatLocally(chat.id,true);return;}throw e;}}
    setData(d=>({...d,chats:sortChats(d.chats.map(c=>c.id===chat.id?{...c,pinned:!c.pinned}:c))}));
  }
  async function newChat(values:Record<string,unknown>):Promise<Chat> {
    if(values.kind==='direct'){
      // Opening a private conversation creates nothing on the server. It is a
      // local pending chat until the first message is sent (see process()).
      const identity=String(values.identity??'').trim();
      if(!identity)throw new Error('نام کاربری یا ایمیل را وارد کن / Enter a username or email');
      const contact=data.contacts.find(u=>normalizeIdentity(u.username)===normalizeIdentity(identity)||(!!u.email&&normalizeIdentity(u.email)===normalizeIdentity(identity)));
      const existing=data.chats.find(c=>c.kind==='direct'&&!c.local_only&&((!!contact&&c.peer_id===contact.id)||(!!c.peer_username&&normalizeIdentity(c.peer_username)===normalizeIdentity(identity))));
      if(existing){setSelected(existing.id);return existing;}
      const already=data.chats.find(c=>c.local_only&&!!c.pending_identity&&normalizeIdentity(c.pending_identity)===normalizeIdentity(identity));
      if(already){setSelected(already.id);return already;}
      const chat=makePendingChat(identity,contact);chat.owner_id=data.user.id;
      setData(d=>({...d,chats:sortChats([chat,...d.chats])}));setSelected(chat.id);return chat;
    }
    const chat=live?await call<Chat>('/conversations','POST',values):{...values,id:Date.now(),owner_id:data.user.id,can_post:true,title:String(values.title)} as Chat;
    setData(d=>({...d,chats:sortChats([chat,...d.chats.filter(c=>c.id!==chat.id)])}));setSelected(chat.id);return chat;
  }
  function draft(cid:number,text:string){setData(d=>({...d,drafts:{...d.drafts,[cid]:text}}));}
  async function retry(id:string){await updateQueue(xs=>xs.map(p=>p.client_id===id?{...p,failed:false,optimistic:{...p.optimistic,status:'queued'}}:p));void process();}
  async function discard(id:string){await updateQueue(xs=>xs.filter(p=>p.client_id!==id));}
  async function flush(){await write(key+'snapshot',ref.current);await queueWrites.current;}
  async function erase(){controller.current.abort();active.current=false;socket.current?.close();await queueWrites.current;await clearAccount(key);}
  function type(cid:number){if(cid>0&&socket.current?.readyState===WebSocket.OPEN)socket.current.send(JSON.stringify({type:'typing',conversation_id:cid}));}
  return {data,setData,selected,setSelected,status,synced,loadedChats,hydrated,limits,outbox,typing,more,send,mutateMessage,markReactionSeen,ackServerReactions,pinChat,newChat,removeChatLocally,draft,retry,discard,call,sync,fetchMessages,erase,flush,type,error};
}
