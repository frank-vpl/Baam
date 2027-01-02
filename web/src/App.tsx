import { useCallback, useContext, useEffect, useMemo, useRef, useState } from 'react';
import { AtSign, Bell, Bookmark, Check, ChevronDown, ChevronLeft, ChevronRight, CircleHelp, Cloud, Compass, Download, Ellipsis, Heart, Info, LogOut, MessageCircle, MonitorDown, Moon, Pencil, Pin, Plus, Search, Server, Settings, ShieldCheck, Sparkles, Sun, Users, WifiOff, X } from 'lucide-react';
import type { Chat, Message, Session, User } from './types';
import { Language, Connection, Avatar, Badge, Empty, IconButton, Landscape, Modal, time, useText } from './ui';
import { latestReaction, serverReactionCount, serverReactionSignature, sortChats, unseenReactions } from './chatLogic';
import { playChatSound, unlockChatSound } from './sound';
import { defaultServer, loadSession, saveSession } from './api';
import { useMessenger, accountKey } from './useMessenger';
import { Composer } from './Composer';
import { MessageBubble } from './MessageBubble';
import { Auth } from './Auth';
import { Contacts, Explore, NewChat, NewStory, Settings as SettingsPanel, StoryViewer } from './Panels';
import { Details } from './Details';
import { ReactionViewersModal, SeenByModal, UserProfileModal } from './Viewers';
import { isBannedChat } from './bans';

type InstallEvent=Event&{prompt:()=>Promise<void>;userChoice:Promise<{outcome:string}>};
function preference(key:string,fallback:string){try{return localStorage.getItem('baam-'+key)??fallback;}catch{return fallback;}}
export default function App(){
  const [session,setSession]=useState<Session|null>(loadSession),[lang,setLangState]=useState<'fa'|'en'>(()=>preference('lang','fa')==='en'?'en':'fa'),[theme,setThemeState]=useState(()=>preference('theme','light'));
  const [toast,setToast]=useState(''),toastTimeout=useRef<ReturnType<typeof setTimeout>|undefined>(undefined);
  function notice(message:string){setToast(message);clearTimeout(toastTimeout.current);toastTimeout.current=setTimeout(()=>setToast(''),6500);}
  function setLang(value:'fa'|'en'){setLangState(value);try{localStorage.setItem('baam-lang',value);}catch{}}
  function setTheme(value:string){setThemeState(value);try{localStorage.setItem('baam-theme',value);}catch{}}
  useEffect(()=>{document.documentElement.dir=lang==='fa'?'rtl':'ltr';document.documentElement.lang=lang;},[lang]);
  useEffect(()=>{const media=matchMedia('(prefers-color-scheme: dark)');const apply=()=>{const dark=theme==='dark'||theme==='system'&&media.matches;document.documentElement.dataset.theme=dark?'dark':'light';document.querySelector('meta[name="theme-color"]')?.setAttribute('content',dark?'#101a16':'#eef5ef');};apply();media.addEventListener('change',apply);return ()=>media.removeEventListener('change',apply);},[theme]);
  useEffect(()=>{const expire=()=>{saveSession(null);setSession(null);notice(lang==='fa'?'نشست شما منقضی شده. دوباره وارد شوید.':'Your session expired. Please sign in again.');};window.addEventListener('baam-session-expired',expire);return ()=>window.removeEventListener('baam-session-expired',expire);},[lang]);
  function connect(s:Session){saveSession(s);setSession(s);notice(lang==='fa'?'به بام خودت خوش اومدی 🌿':'Welcome to your Baam 🌿');}
  return <Language value={lang}><Connection value={session}><Shell key={accountKey(session)} session={session} connect={connect} onSignedOut={()=>{saveSession(null);setSession(null);}} notice={notice} lang={lang} setLang={setLang} theme={theme} setTheme={setTheme}/>{toast&&<div className="toast glass" role="status" dir="auto"><Info size={19}/><span>{toast}</span><IconButton label="Dismiss" onClick={()=>setToast('')}><X size={17}/></IconButton></div>}</Connection></Language>;
}
function Shell({session,connect,onSignedOut,notice,lang,setLang,theme,setTheme}:{session:Session|null;connect:(s:Session)=>void;onSignedOut:()=>void;notice:(s:string)=>void;lang:'fa'|'en';setLang:(s:'fa'|'en')=>void;theme:string;setTheme:(s:string)=>void}){
  const t=useText(),m=useMessenger(session,notice),[view,setView]=useState('chats'),[mobileChat,setMobileChat]=useState(false),[search,setSearch]=useState(''),[filter,setFilter]=useState('all'),[info,setInfo]=useState(()=>innerWidth>1370),[chatSearch,setChatSearch]=useState(false),[messageQuery,setMessageQuery]=useState(''),[modal,setModal]=useState(()=>!session&&defaultServer?'auth':''),[reply,setReply]=useState<Message|null>(null),[edit,setEdit]=useState<Message|null>(null),[target,setTarget]=useState<Message|null>(null),[expanded,setExpanded]=useState(''),[storyIndex,setStoryIndex]=useState(-1),[menu,setMenu]=useState(false),[olderBusy,setOlderBusy]=useState(false),[showScrollDown,setShowScrollDown]=useState(false),[awayCount,setAwayCount]=useState(0),[openingUnread,setOpeningUnread]=useState(0),[update,setUpdate]=useState<ServiceWorker|null>(null),[installEvent,setInstallEvent]=useState<InstallEvent|null>(null),[installed,setInstalled]=useState(()=>matchMedia('(display-mode: standalone)').matches),[invitations,setInvitations]=useState<{id:number;conversation_id:number;inviter_id:number}[]>([]),[deleteScope,setDeleteScope]=useState('self'),[reactionTarget,setReactionTarget]=useState<Message|null>(null),[profileUser,setProfileUser]=useState<User|null>(null),[serverChats,setServerChats]=useState<Chat[]|null>(null),[chatsEnd,setChatsEnd]=useState(false),[userResults,setUserResults]=useState<User[]>([]),[publicResults,setPublicResults]=useState<Chat[]>([]),[searchEnd,setSearchEnd]=useState(false);
  const dataRef=useRef(m.data);dataRef.current=m.data;
  const scroller=useRef<HTMLDivElement>(null),nearBottom=useRef(true),bottom=useRef<HTMLDivElement>(null),previousChat=useRef<number|null>(null),openingUntil=useRef(0),userAway=useRef(false),openingRead=useRef(0),positioned=useRef(true),previousMessages=useRef<Record<number,number>>({}),newestSeen=useRef<string>(''),dismissedThrough=useRef(0);
  const chat=m.data.chats.find(c=>c.id===m.selected)??null;
  const storedMessages=chat?(m.data.messages[chat.id]??[]):[];
  const messagesById=useMemo(()=>new Map(storedMessages.map(msg=>[msg.id,msg])),[storedMessages]);
  const messages=useMemo(()=>chat?[...storedMessages,...m.outbox.filter(p=>p.chat_id===chat.id).map(p=>p.optimistic)].filter(msg=>!messageQuery||(msg.body+' '+(msg.caption??'')).toLowerCase().includes(messageQuery.toLowerCase())):[],[chat?.id,storedMessages,m.outbox,messageQuery]);
  const storyList=m.data.stories.filter(s=>new Date(s.expires_at).getTime()>Date.now());
  const unread=m.data.chats.reduce((a,c)=>a+(c.unread_count??0),0);
  function chatReactionCount(c:Chat){
    const local=unseenReactions(m.data.messages[c.id]??[],m.data.user.id,m.data.reactionSeen,{...c,unseen_reactions:(m.data.reactionNotices??[]).filter(n=>n.conversation_id===c.id)}).reduce((a,u)=>a+u.count,0);
    if(local>0)return local;
    return m.data.reactionAck?.[c.id]===serverReactionSignature(c)?0:(serverReactionCount(c)??0);
  }
  const localList=sortChats(m.data.chats.filter(c=>!c.local_only&&(c.title+' '+c.slug+' '+(c.last_message?.body??'')).toLowerCase().includes(search.toLowerCase())).filter(c=>filter==='all'||filter==='unread'&&((c.unread_count??0)>0||chatReactionCount(c)>0)||filter==='groups'&&c.kind==='group'||filter==='channels'&&c.kind==='channel'));
  const list=session&&(filter!=='all'||search.trim())&&serverChats?sortChats(serverChats.map(sc=>m.data.chats.find(c=>c.id===sc.id)??sc)):localList;
  // Server-side conversation filter/search with cursor pagination.
  useEffect(()=>{
    if(!session||(filter==='all'&&!search.trim())){setServerChats(null);return;}
    const timeout=setTimeout(()=>{
      void m.call<Chat[]>(`/conversations?filter=${filter}&q=${encodeURIComponent(search.trim())}&limit=100`).then(xs=>{setServerChats(xs??[]);setChatsEnd((xs??[]).length<100);}).catch(m.error);
    },250);
    return ()=>clearTimeout(timeout);
  },[session,filter,search]);
  // Home search also finds people and public groups/channels on the
  // server (partial, @-optional, case-insensitive), scroll-paginated.
  useEffect(()=>{
    if(!session||!search.trim()){setUserResults([]);setPublicResults([]);return;}
    const timeout=setTimeout(()=>{
      const q=encodeURIComponent(search.trim());
      void Promise.all([m.call<User[]>(`/users/search?q=${q}&limit=30`),m.call<Chat[]>(`/search?q=${q}&limit=30`)]).then(([users,publics])=>{setUserResults(users??[]);setPublicResults(publics??[]);setSearchEnd((users??[]).length<30&&(publics??[]).length<30);}).catch(()=>{});
    },250);
    return ()=>clearTimeout(timeout);
  },[session,search]);
  async function loadMoreSearch(){
    if(!session||searchEnd||!search.trim())return;
    const q=encodeURIComponent(search.trim());
    try{
      const [users,publics]=await Promise.all([
        userResults.length?m.call<User[]>(`/users/search?q=${q}&limit=30&after=${userResults[userResults.length-1].id}`):Promise.resolve([] as User[]),
        publicResults.length?m.call<Chat[]>(`/search?q=${q}&limit=30&before=${publicResults[publicResults.length-1].id}`):Promise.resolve([] as Chat[]),
      ]);
      setUserResults(prev=>[...prev,...(users??[]).filter(u=>!prev.some(x=>x.id===u.id))]);
      setPublicResults(prev=>[...prev,...(publics??[]).filter(c=>!prev.some(x=>x.id===c.id))]);
      if((users??[]).length<30&&(publics??[]).length<30)setSearchEnd(true);
    }catch{/* keep current results */}
  }
  async function loadMoreChats(){
    if(!session||chatsEnd||!serverChats?.length)return;
    const before=serverChats[serverChats.length-1].id;
    try{const xs=await m.call<Chat[]>(`/conversations?filter=${filter}&q=${encodeURIComponent(search.trim())}&limit=100&before=${before}`);setServerChats(prev=>[...(prev??[]),...(xs??[]).filter(x=>!(prev??[]).some(y=>y.id===x.id))]);if((xs??[]).length<100)setChatsEnd(true);}catch(e){m.error(e);}
  }
  useEffect(()=>{
    setReply(null);setEdit(null);setMessageQuery('');setChatSearch(false);setMenu(false);userAway.current=false;openingUntil.current=Date.now()+2500;setAwayCount(0);newestSeen.current='';dismissedThrough.current=0;
    // Telegram-style opening: land on the first unread message (just
    // after the last read one), not the newest. The floating button
    // with the unread count is available from the start, even while
    // messages are still arriving.
    const unreadCount=chat?.unread_count??0,readId=chat?.read_id??0;
    openingRead.current=readId;positioned.current=!(unreadCount>0&&readId>0);
    setOpeningUnread(positioned.current?0:unreadCount);
    nearBottom.current=positioned.current;
    setShowScrollDown(!positioned.current);
  },[chat?.id]);
  // Leaving a conversation (switching chat, going back on mobile, or opening
  // another tab) must stop any playing video/voice/music: on mobile the panel
  // is only hidden with CSS, so media would otherwise keep playing.
  useEffect(()=>()=>{document.querySelectorAll('audio,video').forEach(el=>{const media=el as HTMLMediaElement;if(!media.paused)media.pause();});},[chat?.id,view,mobileChat]);
  useEffect(()=>{
    if(!positioned.current&&chat){
      const firstUnread=messages.find(msg=>msg.id>openingRead.current);
      const el=firstUnread?document.getElementById(`message-${firstUnread.id}`):null;
      if(el){el.scrollIntoView({behavior:'instant',block:'start'});positioned.current=true;nearBottom.current=false;setShowScrollDown(true);previousChat.current=chat.id;return;}
      if(messages.length&&messages[0].id>openingRead.current&&m.more[chat.id]){void m.fetchMessages(chat.id,true).catch(()=>{});return;}
      if(messages.length){positioned.current=true;}
      else return;
    }
    const opening=previousChat.current!==chat?.id||Date.now()<openingUntil.current;
    if(((opening&&!userAway.current) || nearBottom.current)&&openingUnread===0){
      const el=scroller.current;if(el)el.scrollTop=el.scrollHeight;
      bottom.current?.scrollIntoView({behavior:opening||matchMedia('(prefers-reduced-motion: reduce)').matches?'instant':'smooth',block:'end'});
    }
    previousChat.current=chat?.id??null;
  },[chat?.id,messages.length]);
  // Media arriving grows the list after the first scroll;
  // keep pinning to the newest message while the chat is opening.
  useEffect(()=>{
    const el=scroller.current;if(!el||typeof ResizeObserver==='undefined')return;
    const observer=new ResizeObserver(()=>{if(Date.now()<openingUntil.current&&!userAway.current&&positioned.current&&nearBottom.current)el.scrollTop=el.scrollHeight;});
    const list=el.querySelector('.message-list');if(list)observer.observe(list);
    return ()=>observer.disconnect();
  },[chat?.id]);
  // Count messages that arrive while the user is scrolled up, for the
  // floating scroll-to-bottom button badge.
  useEffect(()=>{
    const newest=messages.at(-1),key=newest?String(newest.client_id||newest.id):'';
    if(key&&newestSeen.current&&key!==newestSeen.current&&!nearBottom.current&&newest!.sender_id!==m.data.user.id&&newest!.id>dismissedThrough.current)setAwayCount(c=>c+1);
    if(key)newestSeen.current=key;
  },[messages]);
  // Browsers require a user gesture before audio can play.
  useEffect(()=>{
    const unlock=()=>unlockChatSound();
    window.addEventListener('pointerdown',unlock);window.addEventListener('keydown',unlock);
    return ()=>{window.removeEventListener('pointerdown',unlock);window.removeEventListener('keydown',unlock);};
  },[]);
  useEffect(()=>{
    document.title=unread?`(${unread}) Baam Messenger`:'Baam Messenger';
    if(!session)return;
    for(const c of m.data.chats){const id=c.last_message?.id;if(!id||id<0)continue;const previous=previousMessages.current[c.id];
      if(previous&&id>previous&&c.last_message?.sender_id!==m.data.user.id){
        if(!c.muted&&!c.sound_muted)playChatSound(); // subtle tone for incoming, never for own messages
        if(!c.muted&&!(c.id===m.selected&&document.visibilityState==='visible')&&'Notification' in window&&Notification.permission==='granted'){
          void navigator.serviceWorker?.ready.then(reg=>reg.showNotification('Baam Messenger',{body:t('یک پیام جدید داری','You have a new message'),icon:'/brand/icon-192.png',badge:'/brand/favicon-64.png',tag:`chat-${c.id}`,data:{chatId:c.id}})).catch(()=>{});
        }
      }previousMessages.current[c.id]=id;}
  },[unread,m.data.chats,session]);
  useEffect(()=>{
    const install=(e:Event)=>{e.preventDefault();setInstallEvent(e as InstallEvent);};
    const done=()=>{setInstalled(true);setInstallEvent(null);};
    const updateReady=(e:Event)=>setUpdate((e as CustomEvent<ServiceWorker>).detail);
    const message=(e:MessageEvent)=>{if(e.data?.type==='OPEN_CHAT'&&typeof e.data.chatId==='number'){m.setSelected(e.data.chatId);setView('chats');setMobileChat(true);}};
    window.addEventListener('beforeinstallprompt',install);window.addEventListener('appinstalled',done);window.addEventListener('baam-update-ready',updateReady);navigator.serviceWorker?.addEventListener('message',message);
    navigator.serviceWorker?.getRegistration().then(r=>{if(r?.waiting)setUpdate(r.waiting);});
    const params=new URLSearchParams(location.search);if(params.has('compose'))setModal('new');if(params.has('chat')){const id=Number(params.get('chat'));if(Number.isFinite(id)){m.setSelected(id);setMobileChat(true);}}
    return ()=>{window.removeEventListener('beforeinstallprompt',install);window.removeEventListener('appinstalled',done);window.removeEventListener('baam-update-ready',updateReady);navigator.serviceWorker?.removeEventListener('message',message);};
  },[]);
  async function install(){if(installed){notice(t('بام روی دستگاه شما نصب شده است','Baam is already installed on this device'));return;}if(installEvent){await installEvent.prompt();const choice=await installEvent.userChoice;if(choice.outcome==='accepted')setInstallEvent(null);}else setModal('install');}
  async function logout(){if(!confirm(t('از حساب خارج می‌شوی؟ پیش‌نویس‌ها و پیام‌های در صف این دستگاه پاک می‌شوند.','Sign out? Drafts and queued messages on this device will be cleared.')))return;try{if(session)await m.call('/auth/logout','POST',{});}catch{/* Local sign-out remains possible offline. */}await m.erase();onSignedOut();}
  function select(chatId:number){m.setSelected(chatId);setView('chats');setMobileChat(true);}
  // Browser/phone back: one in-app step back (modal -> chat -> list ->
  // previous tab) instead of leaving the site.
  const navRef=useRef({view,mobileChat,modal,storyIndex,profile:!!profileUser,selected:m.selected,pending:!!chat?.local_only});
  navRef.current={view,mobileChat,modal,storyIndex,profile:!!profileUser,selected:m.selected,pending:!!chat?.local_only};
  const navDepth=useRef(0);
  useEffect(()=>{
    const onPop=()=>{
      const n=navRef.current;
      if(n.profile){setProfileUser(null);return;}
      if(n.storyIndex>=0){setStoryIndex(-1);return;}
      if(n.modal){setModal('');return;}
      if(n.mobileChat){setMobileChat(false);if(n.pending)m.setSelected(null);return;}
      if(n.view!=='chats'){setView('chats');return;}
    };
    window.addEventListener('popstate',onPop);
    return ()=>window.removeEventListener('popstate',onPop);
  },[]);
  const firstNav=useRef(true);
  useEffect(()=>{
    if(firstNav.current){firstNav.current=false;history.replaceState({baam:0},'',location.href);return;}
    navDepth.current++;
    history.pushState({baam:navDepth.current},'',location.href);
  },[view,mobileChat,modal,storyIndex,profileUser]);
  // Deep links: https://web.baamapp.org/@username opens that profile;
  // a group/channel slug opens the conversation (joining public ones).
  const deepLinkDone=useRef('');
  useEffect(()=>{
    if(!session||!m.synced)return;
    const match=location.pathname.match(/^\/@([a-z][a-z0-9_]{2,31})\/?$/i);
    if(!match||deepLinkDone.current===match[1])return;
    deepLinkDone.current=match[1];
    // Clean the address bar right away: reloading must return to the
    // normal app, not reopen this profile/conversation.
    history.replaceState(history.state,'','/'+location.search+location.hash);
    const slug=match[1].toLowerCase();
    void (async()=>{
      try{const user=await m.call<User>(`/users/lookup?identity=${encodeURIComponent(slug)}`);if(user?.id){setProfileUser(user);return;}}catch{/* not a user */}
      const existing=dataRef.current.chats.find(c=>c.slug===slug);
      if(existing){select(existing.id);return;}
      try{
        const found=await m.call<Chat[]>(`/search?q=${encodeURIComponent(slug)}&limit=100`);
        const target=(found??[]).find(c=>c.slug===slug);
        if(target){
          if(confirm(t(`به «${target.title}» بپیوندی؟`,`Join “${target.title}”?`))){
            await m.call('/conversations/join','POST',{slug});await m.sync(true);select(target.id);
          }else setView('explore');
          return;
        }
      }catch(e){m.error(e);return;}
      notice(t('این آیدی پیدا نشد','That username was not found'));
    })();
  },[session,m.synced]);
  // From a viewer's profile: close the overlays and open (or create) the
  // direct chat with that person.
  function openDirect(user:User){setProfileUser(null);setReactionTarget(null);setStoryIndex(-1);setModal('');setTarget(null);if(!user.username)return;void m.newChat({kind:'direct',identity:user.username}).then(chat=>select(chat.id)).catch(m.error);}
  async function action(action:string,msg:Message){
    if(action==='reply'){if(chat&&(isBannedChat(chat)||(chat.kind==='channel'&&chat.can_post===false)))return;setReply(msg);setEdit(null);return;}
    if(action==='edit'){setEdit(msg);setReply(null);return;}
    if(action==='copy'){try{await navigator.clipboard.writeText(msg.body||msg.caption||'');notice(t('متن کپی شد','Text copied'));}catch{notice(t('اجازهٔ دسترسی به کلیپ‌بورد داده نشد','Clipboard permission was denied'));}return;}
    if(action==='pin'){try{await m.mutateMessage(msg,'pin',!msg.pinned);notice(t('وضعیت سنجاق به‌روز شد','Pin updated'));}catch(e){m.error(e);}return;}
    if(action==='seen'){setTarget(msg);setModal('seen');return;}
    setTarget(msg);setDeleteScope('self');setModal(action);
  }
  function preview(c:Chat){if(m.data.drafts[c.id])return t('پیش‌نویس: ','Draft: ')+m.data.drafts[c.id];const last=c.last_message;if(!last)return t('یک سلام، شروع خوبی است.','Say hello.');if(last.kind==='poll')return '📊 '+last.body;if(last.kind==='landscape'||last.kind==='image')return '📷 '+(last.caption||t('تصویر','Photo'));if(['video','document','voice','music','location'].includes(last.kind))return ({video:'🎬 ',document:'📎 ',voice:'🎙 ',music:'🎵 ',location:'📍 '}[last.kind]??'')+(last.caption||last.media?.[0]?.name||last.kind);return last.body;}
  // Unseen reactions to my messages: local queue for the open chat, plus
  // whatever the server reports for chats whose messages are not loaded.
  function withNotices(c:Chat):Chat{
    const notices=(m.data.reactionNotices??[]).filter(n=>n.conversation_id===c.id);
    return notices.length?{...c,unseen_reactions:notices}:c;
  }
  function chatReaction(c:Chat){
    const queue=unseenReactions(m.data.messages[c.id]??[],m.data.user.id,m.data.reactionSeen,withNotices(c));
    const local=queue.reduce((a,u)=>a+u.count,0);
    const acked=m.data.reactionAck?.[c.id]===serverReactionSignature(c);
    const total=local>0?local:acked?0:(serverReactionCount(c)??0);
    const name=queue.find(u=>u.name)?.name??latestReaction(c)?.reactor?.name??latestReaction(c)?.user?.name??latestReaction(c)?.actor?.name??latestReaction(c)?.name??(c.kind==='direct'?c.title:undefined);
    const emoji=queue[0]?.emojis[0]??latestReaction(c)?.emoji??'';
    return {queue,total,name,emoji};
  }
  async function jumpToMessage(id:number){
    if(!chat)return false;
    if(messageQuery){setMessageQuery('');setChatSearch(false);await new Promise(r=>requestAnimationFrame(r));}
    nearBottom.current=false;
    let el=document.getElementById(`message-${id}`);
    // The target may sit in an older page: page backwards until it loads.
    for(let attempt=0;!el&&m.more[chat.id]&&attempt<20;attempt++){
      try{await m.fetchMessages(chat.id,true);}catch(e){m.error(e);break;}
      await new Promise(r=>requestAnimationFrame(r));
      el=document.getElementById(`message-${id}`);
    }
    if(!el)return false;
    el.scrollIntoView({behavior:matchMedia('(prefers-reduced-motion: reduce)').matches?'instant':'smooth',block:'center'});
    el.classList.remove('jump-highlight');void el.offsetWidth;el.classList.add('jump-highlight');
    setTimeout(()=>el?.classList.remove('jump-highlight'),1900);
    return true;
  }
  async function tapReactionButton(){
    if(!chat)return;
    const noticesChat={...chat,unseen_reactions:(dataRef.current.reactionNotices??[]).filter(n=>n.conversation_id===chat.id)};
    let queue=unseenReactions(dataRef.current.messages[chat.id]??[],dataRef.current.user.id,dataRef.current.reactionSeen,noticesChat);
    if(!queue.length&&m.more[chat.id]){
      // Server reported unseen reactions but the message is in an older page.
      try{await m.fetchMessages(chat.id,true);}catch(e){m.error(e);}
      queue=unseenReactions(dataRef.current.messages[chat.id]??[],dataRef.current.user.id,dataRef.current.reactionSeen,{...chat,unseen_reactions:(dataRef.current.reactionNotices??[]).filter(n=>n.conversation_id===chat.id)});
    }
    const next=queue[0];
    if(next){await jumpToMessage(next.message.id);await m.markReactionSeen(chat.id,next.message,next.count);return;}
    const targetId=latestReaction(chat)?.message_id;
    if(targetId&&await jumpToMessage(targetId)){
      const loaded=(dataRef.current.messages[chat.id]??[]).find(msg=>msg.id===targetId);
      if(loaded){await m.markReactionSeen(chat.id,loaded,serverReactionCount(chat)??1);return;}
    }
    m.ackServerReactions(chat.id); // nothing reachable left: clear, don't stick
  }
  const currentReaction=chat?chatReaction(chat):{queue:[],total:0,name:undefined,emoji:''};
  const actionRef=useRef(action);actionRef.current=action;
  const jumpRef=useRef(jumpToMessage);jumpRef.current=jumpToMessage;
  const messengerRef=useRef(m);messengerRef.current=m;
  const bubbleAction=useCallback((a:string,msg:Message)=>{void actionRef.current(a,msg);},[]);
  const bubbleJump=useCallback((id:number)=>{void jumpRef.current(id);},[]);
  const bubbleReaction=useCallback((msg:Message,e:string)=>{void messengerRef.current.mutateMessage(msg,'react',e).catch(messengerRef.current.error);},[]);
  const bubbleVote=useCallback((msg:Message,choice:number)=>{void messengerRef.current.mutateMessage(msg,'vote',choice).catch(messengerRef.current.error);},[]);
  const bubbleRetry=useCallback((msg:Message)=>{void messengerRef.current.retry(msg.client_id).catch(messengerRef.current.error);},[]);
  const bubbleDiscard=useCallback((msg:Message)=>{void messengerRef.current.discard(msg.client_id).catch(messengerRef.current.error);},[]);
  const pinned=storedMessages.find(msg=>msg.pinned);
  return <div className={`app-page ${view!=='chats'?'full-page-view':''}`}>
    <div className="ambient ambient-one"/><div className="ambient ambient-two"/><div className="ambient ambient-three"/>
    <header className="site-header"><a className="site-brand" href="/" aria-label="Baam Messenger"><img src="/brand/baam-mark-primary.svg" alt="Baam"/><div><strong>Baam<span>Messenger</span></strong><small>{t('یک بام نزدیک‌تر.','A little closer.')}</small></div></a><div className="site-header-actions"><button className={`connection-pill ${m.status==='offline'?'is-offline':''}`} onClick={()=>setModal('auth')}>{m.status==='offline'?<WifiOff size={16}/>:session?<Server size={16}/>:<Sparkles size={16}/>}<span>{session?m.status==='offline'?t('آفلاین؛ پیام‌ها در صف می‌مانند','Offline · messages will queue'):'':defaultServer?t('وارد شوید','Sign in'):t('نسخهٔ نمایشی','Interactive demo')}</span>{!session&&<b>{defaultServer?t('ورود','Sign in'):t('اتصال به سرور','Connect server')}</b>}</button><button className="install-button glass" onClick={()=>void install()}><Download size={17}/><span>{installed?t('بام نصب شده','Baam installed'):t('نصب بام','Install Baam')}</span></button></div></header>
    {update&&<div className="update-banner"><Sparkles size={17}/><span>{t('یک نسخهٔ تازه از بام آماده است.','A fresh version of Baam is ready.')}</span><button onClick={()=>{void m.flush().then(()=>{update.postMessage({type:'SKIP_WAITING'});setUpdate(null);}).catch(m.error);}}>{t('به‌روزرسانی','Update now')}</button><IconButton label="Dismiss update" onClick={()=>setUpdate(null)}><X size={16}/></IconButton></div>}
    <div className={`app-window glass ${mobileChat?'mobile-chat-open':''} ${info&&chat&&view==='chats'?'has-details':''}`}>
      <nav className="nav-rail" aria-label={t('منوی اصلی','Main navigation')}><button className="rail-logo" aria-label="Baam" onClick={()=>{setView('chats');setMobileChat(false);}}><img src="/brand/baam-mark-primary.svg" alt=""/></button><div className="rail-links">{[['chats',MessageCircle,t('گفتگوها','Chats')],['contacts',Users,t('مخاطبان','Contacts')],['explore',Compass,t('کشف','Explore')]].map(([key,Icon,label])=>{const I=Icon as typeof MessageCircle;return <button key={String(key)} className={`nav-item ${view===key?'active':''}`} aria-label={String(label)} aria-current={view===key?'page':undefined} title={String(label)} onClick={()=>{setView(String(key));setMobileChat(false);}}><span className="nav-icon"><I size={23}/>{key==='chats'&&unread>0&&<b className="nav-count">{unread>99?'99+':unread}</b>}</span><span>{String(label)}</span></button>})}</div><div className="rail-bottom"><IconButton label={t('دعوت‌ها','Invitations')} onClick={()=>{setModal('invitations');if(session)void m.call<typeof invitations>('/invitations?limit=100').then(xs=>setInvitations(xs??[])).catch(m.error);}}><Bell size={22}/></IconButton><IconButton label={theme==='dark'?t('تم روشن','Light appearance'):t('تم تیره','Dark appearance')} onClick={()=>setTheme(theme==='dark'?'light':'dark')}>{theme==='dark'?<Sun size={21}/>:<Moon size={21}/>}</IconButton><button className={`nav-item ${view==='settings'?'active':''}`} aria-label={t('تنظیمات','Settings')} onClick={()=>{setView('settings');setMobileChat(false);}}><Settings size={23}/><span>{t('تنظیمات','Settings')}</span></button><button className="my-avatar" aria-label={t('پروفایل من','My profile')} onClick={()=>{setView('settings');setMobileChat(false);}}><Avatar name={m.data.user.name} id={1} avatar={m.data.user.avatar_id} size={39}/></button></div></nav>
      {view==='chats'?<><aside className="chat-list-panel"><div className="chat-list-heading"><div><h1>{t('گفتگوها','Messages')}<span>{m.data.chats.filter(c=>!c.local_only).length}</span></h1></div><IconButton label={t('گفتگوی جدید','New conversation')} className="new-chat-button" onClick={()=>setModal('new')}><Pencil size={20}/></IconButton></div><div className="list-search search-box"><Search size={19}/><input aria-label={t('جستجوی گفتگوها','Search conversations')} placeholder={t('جستجو در بام…','Search Baam…')} value={search} onChange={e=>setSearch(e.target.value)}/>{search&&<IconButton label="Clear search" onClick={()=>setSearch('')}><X size={16}/></IconButton>}</div>
        <div className="stories-strip"><button className="story-item add-story" onClick={()=>setModal('story')}><span className="story-ring"><Avatar name={m.data.user.name} id={1} avatar={m.data.user.avatar_id} size={47}/><b><Plus size={14}/></b></span><span>{t('لحظهٔ تو','Your story')}</span></button>{storyList.filter((s,i,xs)=>xs.findIndex(x=>x.user_id===s.user_id)===i).map(story=><button className="story-item" key={story.id} onClick={()=>setStoryIndex(storyList.findIndex(s=>s.id===story.id))}><span className="story-ring"><Avatar name={story.author.name} id={story.user_id} avatar={story.author.avatar_id} size={47}/></span><span>{story.author.name.split(' ')[0]}</span></button>)}</div>
        <div className="chat-filters" role="group" aria-label={t('فیلتر گفتگوها','Filter conversations')}>{[['all',t('همه','All')],['unread',t('خوانده‌نشده','Unread')],['groups',t('گروه‌ها','Groups')],['channels',t('کانال‌ها','Channels')]].map(([key,label])=><button key={key} className={filter===key?'active':''} aria-pressed={filter===key} onClick={()=>setFilter(key)}>{label}</button>)}</div>
        <div className="conversation-list" onScroll={e=>{const el=e.currentTarget;if(el.scrollHeight-el.scrollTop-el.clientHeight<240){void loadMoreChats();void loadMoreSearch();}}}>{search.trim()&&userResults.length>0&&<><div className="list-section-label">{t('کاربران','PEOPLE')}</div>{userResults.map(u=><button key={`user-${u.id}`} className="chat-row" onClick={async()=>{try{await m.newChat({kind:'direct',identity:u.username});setMobileChat(true);}catch(e){m.error(e);}}}><Avatar name={u.name} id={u.id} avatar={u.avatar_id} size={50}/><div className="chat-row-content"><div className="chat-row-title"><strong>{u.name}</strong>{u.badge&&<Badge color={u.badge}/>}</div><div className="chat-row-preview"><p dir="ltr">@{u.username}</p></div></div></button>)}</>}
        {search.trim()&&publicResults.length>0&&<><div className="list-section-label">{t('گروه و کانال عمومی','PUBLIC GROUPS & CHANNELS')}</div>{publicResults.filter(c=>!list.some(x=>x.id===c.id)).map(c=><button key={`public-${c.id}`} className="chat-row" onClick={async()=>{try{if(c.slug)await m.call('/conversations/join','POST',{slug:c.slug});await m.sync(true);select(c.id);}catch(e){m.error(e);}}}><Avatar name={c.title} id={c.id} avatar={c.avatar_id} size={50}/><div className="chat-row-content"><div className="chat-row-title"><strong>{c.title}</strong>{c.badge&&<Badge color={c.badge}/>}</div><div className="chat-row-preview"><p dir="ltr">@{c.slug}</p></div></div></button>)}</>}
        {list.map((c,index)=><div key={c.id}>{(index===0||!!list[index-1].pinned!==!!c.pinned)&&<div className="list-section-label">{c.pinned?<><Pin size={12}/>{t('سنجاق‌شده‌ها','PINNED')}</>:t('همهٔ گفتگوها','ALL CONVERSATIONS')}</div>}<button className={`chat-row ${m.selected===c.id?'selected':''}`} onClick={()=>select(c.id)} aria-current={m.selected===c.id?'true':undefined}><Avatar name={c.title} id={c.tone??c.id} avatar={c.avatar_id} online={c.peer_online} size={50}/><div className="chat-row-content"><div className="chat-row-title"><strong>{c.title}</strong>{c.kind==='group'&&<Users size={14}/>} {c.kind==='channel'&&<Compass size={14}/>} {c.badge&&<Badge color={c.badge}/>}<time>{c.last_message?time(c.last_message.created_at,lang):''}</time></div>{(()=>{const reaction=chatReaction(c);const reactionText=reaction.total>0&&!m.data.drafts[c.id]?(reaction.name?t(`${reaction.emoji?reaction.emoji+' ':''}${reaction.name} به پیامت واکنش نشان داد`,`${reaction.emoji?reaction.emoji+' ':''}${reaction.name} reacted to your message`):reaction.total>1?t(`${reaction.emoji?reaction.emoji+' ':''}${reaction.total} واکنش جدید به پیام‌هایت`,`${reaction.emoji?reaction.emoji+' ':''}${reaction.total} new reactions to your messages`):t(`${reaction.emoji?reaction.emoji+' ':''}به پیامت واکنش نشان داده شد`,`${reaction.emoji?reaction.emoji+' ':''}Someone reacted to your message`)):null;
          return <div className={`chat-row-preview ${m.data.drafts[c.id]?'has-draft':''} ${reactionText?'has-reaction':''}`}><p dir="auto">{reactionText??preview(c)}</p>{reaction.total>0&&<b className="reaction-badge" aria-label={t(`${reaction.total} واکنش خوانده‌نشده`,`${reaction.total} unread reactions`)}><AtSign size={11}/>{reaction.total>99?'99+':reaction.total}</b>}{(c.unread_count??0)>0?<b className="unread-badge">{c.unread_count}</b>:c.pinned?<Pin size={13} className="pin-indicator"/>:c.last_message?.sender_id===m.data.user.id?<Check size={15}/>:null}</div>;})()}</div></button></div>)}{!list.length&&m.synced&&<Empty icon={<Search size={26}/>} heading={t('گفتگویی پیدا نشد','No conversations found')}>{t('با یک سلام شروع کن.','Start with hello.')}</Empty>}</div>
        <div className="list-footer"><img src="/brand/baam-mark-primary.svg" alt=""/><span>{t('اینجا، فاصله‌ها کمترند.','Good conversations live here.')}</span><Heart size={13}/></div>
      </aside>
      <main className="conversation-panel">{chat?<><header className="conversation-header"><IconButton className="mobile-back" label={t('بازگشت به گفتگوها','Back to conversations')} onClick={()=>{setMobileChat(false);if(chat.local_only)m.setSelected(null);}}>{lang==='fa'?<ChevronRight size={24}/>:<ChevronLeft size={24}/>}</IconButton><button className="conversation-person" onClick={()=>setInfo(!info)}><Avatar name={chat.title} id={chat.tone??chat.id} avatar={chat.avatar_id} online={chat.peer_online} size={44}/><div><h2>{chat.title}{chat.badge&&<Badge color={chat.badge}/>}</h2><span className={chat.peer_online?'online-label':''}>{m.typing===chat.id?t('در حال نوشتن…','typing…'):chat.kind==='direct'?(chat.peer_online?t('آنلاین','Online now'):t('گفتگوی خصوصی','Private conversation')):`${chat.member_count??0} ${t('عضو','members')}`}</span></div></button><div className="conversation-actions"><IconButton label={t('جستجو در گفتگو','Search in conversation')} onClick={()=>setChatSearch(!chatSearch)} aria-pressed={chatSearch}><Search size={21}/></IconButton><IconButton label={t('اطلاعات گفتگو','Conversation details')} onClick={()=>setInfo(!info)} aria-pressed={info}><Info size={21}/></IconButton><div className="chat-menu-container"><IconButton label={t('گزینه‌های گفتگو','Conversation options')} onClick={()=>setMenu(!menu)} aria-expanded={menu}><Ellipsis size={23}/></IconButton>{menu&&<><button className="menu-dismiss" aria-label="Close menu" onClick={()=>setMenu(false)}/><div className="dropdown-menu glass"><button onClick={()=>{void m.pinChat(chat).catch(m.error);setMenu(false);}}><Pin size={17}/>{chat.pinned?t('برداشتن سنجاق گفتگو','Unpin conversation'):t('سنجاق گفتگو','Pin conversation')}</button><button onClick={()=>{setModal('pins');setMenu(false);}}><Bookmark size={17}/>{t('پیام‌های سنجاق‌شده','Pinned messages')}</button><button onClick={()=>{setModal('clear');setMenu(false);}} className="danger"><LogOut size={17}/>{t('حذف گفتگو برای من','Delete conversation for me')}</button></div></>}</div></div></header>
        {m.status==='offline'&&<div className="offline-banner"><WifiOff size={16}/>{t('آفلاینی. پیام‌های متنی پس از اتصال ارسال می‌شوند.','You’re offline. Text messages will send when you reconnect.')}</div>}
        {chatSearch&&<div className="in-chat-search search-box"><Search size={18}/><input autoFocus aria-label={t('جستجو در پیام‌های بارگذاری‌شده','Search loaded messages')} placeholder={t('جستجو در پیام‌های بارگذاری‌شده…','Search loaded messages…')} value={messageQuery} onChange={e=>setMessageQuery(e.target.value)}/><span>{messages.length}</span><IconButton label="Close search" onClick={()=>{setChatSearch(false);setMessageQuery('');}}><X size={18}/></IconButton></div>}
        {pinned&&!chatSearch&&<button className="pinned-banner" onClick={()=>void jumpToMessage(pinned.id)}><Pin size={19}/><div><strong>{t('پیام سنجاق‌شده','Pinned message')}</strong><span>{pinned.body||pinned.caption}</span></div><ChevronDown size={17}/></button>}
        <div className="chat-scroll-wrap"><div className="chat-canvas" ref={scroller} onScroll={()=>{const e=scroller.current;if(!e)return;const distance=e.scrollHeight-e.scrollTop-e.clientHeight;nearBottom.current=distance<150;if(distance>240)userAway.current=true;if(distance<150){userAway.current=false;setAwayCount(0);setOpeningUnread(0);dismissedThrough.current=Math.max(dismissedThrough.current,messages.at(-1)?.id??0);}setShowScrollDown(distance>240);}}><div className="conversation-start"><img src="/brand/baam-mark-primary.svg" alt=""/><span>{t('اینجا یک گفتگوی خوب شروع می‌شود.','Here’s to a good conversation.')}</span></div>{m.more[chat.id]&&<button className="load-older" disabled={olderBusy} onClick={async()=>{setOlderBusy(true);nearBottom.current=false;const oldHeight=scroller.current?.scrollHeight??0;try{await m.fetchMessages(chat.id,true);requestAnimationFrame(()=>{if(scroller.current)scroller.current.scrollTop=scroller.current.scrollHeight-oldHeight;});}catch(e){m.error(e);}finally{setOlderBusy(false);}}}>{t('پیام‌های قدیمی‌تر','Load earlier messages')}</button>}
        <div className="message-list">{messages.map((message,index)=>{const prev=messages[index-1],newDay=!prev||new Date(prev.created_at).toDateString()!==new Date(message.created_at).toDateString();return <div className="message-fragment" key={message.client_id||message.id}>{newDay&&<div className="date-divider"><span>{new Date(message.created_at).toDateString()===new Date().toDateString()?t('امروز','Today'):new Intl.DateTimeFormat(lang==='fa'?'fa-IR':'en-US',{month:'long',day:'numeric'}).format(new Date(message.created_at))}</span></div>}<MessageBubble message={message} quoted={message.reply_id?messagesById.get(message.reply_id):undefined} onJump={bubbleJump} mine={message.sender_id===m.data.user.id} group={chat.kind==='group'} onAction={bubbleAction} onReaction={bubbleReaction} onReactionViewers={setReactionTarget} allowed={chat.allowed_reactions} onSender={setProfileUser} onVote={bubbleVote} onExpand={setExpanded} onRetry={bubbleRetry} onDiscard={bubbleDiscard}/></div>})}{!messages.length&&(!session||chat.id<0||m.loadedChats[chat.id])&&<Empty icon={<MessageCircle size={31}/>} heading={messageQuery?t('پیامی پیدا نشد','No matching messages'):t('اولین سلام با تو','Say the first hello')}>{messageQuery?t('عبارت دیگری را امتحان کن.','Try another search.'):t('یک پیام کوچک می‌تواند روز کسی را بسازد.','A little message can make someone’s day.')}</Empty>}{m.typing===chat.id&&<div className="typing-indicator"><i/><i/><i/></div>}<div ref={bottom}/></div></div>{(currentReaction.total>0||showScrollDown)&&<div className="chat-fabs">{currentReaction.total>0&&<button type="button" className="reaction-jump-button glass" aria-label={t(`${currentReaction.total} واکنش جدید به پیام‌هایت؛ رفتن به آن‌ها`,`${currentReaction.total} new reactions to your messages; jump to them`)} title={t('واکنش‌های جدید به پیام‌هایت','New reactions to your messages')} onClick={()=>void tapReactionButton()}>{currentReaction.emoji?<span className="reaction-jump-emoji" aria-hidden="true">{currentReaction.emoji}</span>:<AtSign size={21}/>}<b>{currentReaction.total>99?'99+':currentReaction.total}</b></button>}{showScrollDown&&<button type="button" className="scroll-bottom-button glass" aria-label={t('رفتن به آخرین پیام','Scroll to latest message')} title={t('رفتن به آخرین پیام','Scroll to latest message')} onClick={()=>{nearBottom.current=true;positioned.current=true;setShowScrollDown(false);setAwayCount(0);setOpeningUnread(0);dismissedThrough.current=Math.max(dismissedThrough.current,messages.at(-1)?.id??0);scroller.current?.scrollTo({top:scroller.current.scrollHeight,behavior:matchMedia('(prefers-reduced-motion: reduce)').matches?'auto':'smooth'});}}><ChevronDown size={22}/>{(awayCount+openingUnread)>0&&<b>{awayCount+openingUnread>99?'99+':awayCount+openingUnread}</b>}</button>}</div>}</div>
        <Composer key={chat.id} chat={chat} m={m} reply={reply} edit={edit} onClear={()=>{setReply(null);setEdit(null);}}/>
      </>:<div className="welcome-panel"><div className="welcome-logo glass"><img src="/brand/baam-mark-primary.svg" alt="Baam"/></div><h1>{t('سلام، به بام خوش اومدی.','Hello. Welcome to Baam.')}</h1><p>{t('یک گفتگو را باز کن؛ یک حال خوب بساز.','Open a conversation. Make someone’s day.')}</p><button className="primary-button" onClick={()=>setModal(session?'new':'auth')}><MessageCircle size={19}/>{session?t('گفتگوی تازه','New conversation'):defaultServer?t('ورود به بام','Sign in to Baam'):t('اتصال به سرور من','Connect my server')}</button></div>}</main>
      {chat&&info&&<><button className="details-dismiss" aria-label="Close details" onClick={()=>setInfo(false)}/><Details key={chat.id} chat={chat} m={m} onClose={()=>setInfo(false)} onSearch={()=>setChatSearch(true)}/></>}
      </>:<main className="content-panel">{view==='contacts'?<Contacts m={m} onSelect={()=>{setView('chats');setMobileChat(true);}}/>:view==='explore'?<Explore m={m} onSelect={()=>{setView('chats');setMobileChat(true);}}/>:<SettingsPanel m={m} theme={theme} setTheme={setTheme} lang={lang} setLang={setLang} onInstall={()=>void install()} onConnect={()=>setModal('auth')} onLogout={()=>void logout()}/>}</main>}
    </div>
    <footer className="site-footer"><span>Baam Messenger <b>·</b> {t('متن‌باز، برای نزدیک‌تر شدن.','Open source. Made for connection.')}</span><a href="https://github.com/frank-vpl/Baam" target="_blank" rel="noopener noreferrer">{t('ساخته‌شده با حوصله و یک فنجان چای','Made with care and a cup of tea')} <span>↗</span></a></footer>
    {modal==='auth'&&<Auth onClose={()=>setModal('')} onConnect={s=>{void(async()=>{if(session)await m.erase();connect(s);setModal('');})();}}/>}
    {modal==='new'&&<NewChat m={m} onClose={()=>setModal('')} onSelect={()=>setMobileChat(true)}/>}
    {modal==='story'&&<NewStory m={m} onClose={()=>setModal('')}/>}
    {storyIndex>=0&&<StoryViewer stories={storyList} index={storyIndex} m={m} onClose={()=>setStoryIndex(-1)} onMessage={openDirect}/>}
    {expanded&&<Modal title={t('تصویر','Photo')} wide onClose={()=>setExpanded('')}><img className="expanded-image" src={expanded} alt={t('پیوست تصویری','Image attachment')}/></Modal>}
    {modal==='install'&&<Modal title={t('بام، همیشه نزدیک تو','Baam, a tap away')} onClose={()=>setModal('')}><div className="install-hero"><img src="/brand/icon-192.png" alt="Baam Messenger"/><h3>Baam Messenger</h3><span>{t('روی صفحهٔ اصلی دستگاهت','Right on your home screen')}</span></div><div className="install-instructions"><h3>iPhone & iPad</h3><ol><li>{t('بام را در Safari باز کن.','Open Baam in Safari.')}</li><li>{t('دکمهٔ Share (اشتراک‌گذاری) را بزن.','Tap the Share button.')}</li><li>{t('Add to Home Screen و سپس Add را انتخاب کن.','Choose Add to Home Screen, then Add.')}</li></ol><h3>Android · Chrome · Edge</h3><p>{t('از منوی مرورگر، Install app یا Add to Home screen را انتخاب کن.','Choose Install app or Add to Home screen in your browser’s menu.')}</p><div className="fine-print"><Download size={17}/>{t('بعد از اولین بازدید، برنامه بدون اینترنت هم باز می‌شود.','After your first visit, the app opens offline too.')}</div></div></Modal>}
    {modal==='delete'&&target&&<Modal title={t('این پیام حذف شود؟','Delete this message?')} onClose={()=>setModal('')}><p className="modal-description">{t('این کار قابل بازگشت نیست.','This action cannot be undone.')}</p><div className="delete-preview" dir="auto">{target.body||target.caption||t('پیوست','Attachment')}</div><div className="radio-options"><label><input type="radio" name="scope" checked={deleteScope==='self'} onChange={()=>setDeleteScope('self')}/>{t('فقط برای من','Just for me')}</label>{target.sender_id===m.data.user.id&&<label><input type="radio" name="scope" checked={deleteScope==='all'} onChange={()=>setDeleteScope('all')}/>{t('برای همه','For everyone')}</label>}</div><div className="dialog-buttons"><button className="secondary-button" onClick={()=>setModal('')}>{t('انصراف','Cancel')}</button><button className="danger-button" onClick={async()=>{try{await m.mutateMessage(target,'delete',deleteScope);setModal('');}catch(e){m.error(e);}}}>{t('حذف پیام','Delete message')}</button></div></Modal>}
    {modal==='forward'&&target&&<Modal title={t('هدایت پیام به…','Forward to…')} onClose={()=>setModal('')}><div className="forward-list">{m.data.chats.map(c=><button className="contact-row" key={c.id} onClick={async()=>{try{await m.send(c.id,{forward_id:target.id});setModal('');select(c.id);}catch(e){m.error(e);}}}><Avatar name={c.title} id={c.id} avatar={c.avatar_id} size={42}/><span>{c.title}</span><MessageCircle size={18}/></button>)}</div></Modal>}
    {modal==='seen'&&target&&<SeenByModal message={target} m={m} onClose={()=>setModal('')} onOpenProfile={setProfileUser}/>}
    {reactionTarget&&<ReactionViewersModal message={reactionTarget} m={m} onClose={()=>setReactionTarget(null)} onOpenProfile={setProfileUser}/>}
    {profileUser&&<UserProfileModal user={profileUser} m={m} onClose={()=>setProfileUser(null)} onMessage={openDirect}/>}
    {modal==='clear'&&chat&&<Modal title={t('این گفتگو برای شما حذف شود؟','Delete this conversation for you?')} onClose={()=>setModal('')}><p className="modal-description">{t('گفتگو از فهرست شما حذف می‌شود. اگر طرف مقابل هم آن را حذف کرده باشد، گفتگو به‌طور کامل از سرور پاک می‌شود. این کار قابل بازگشت نیست.','The conversation is removed from your list. If the other side has also deleted it, it is removed from the server entirely. This cannot be undone.')}</p><div className="dialog-buttons"><button className="secondary-button" onClick={()=>setModal('')}>{t('انصراف','Cancel')}</button><button className="danger-button" onClick={async()=>{try{const result=session&&chat.id>0?await m.call<{deleted?:boolean}>(`/conversations/${chat.id}/clear`,'POST',{}):null;m.removeChatLocally(chat.id,!!result?.deleted);setModal('');setMobileChat(false);}catch(e){if((e as {status?:number})?.status===404){m.removeChatLocally(chat.id,true);setModal('');setMobileChat(false);}else m.error(e);}}}>{t('حذف برای من','Delete for me')}</button></div></Modal>}
    {modal==='pins'&&chat&&<PinnedMessages m={m} chat={chat} onClose={()=>setModal('')}/>}
    {modal==='invitations'&&<Modal title={t('دعوت‌های تو','Your invitations')} onClose={()=>setModal('')}>{!invitations.length?<Empty icon={<Bell size={29}/>} heading={t('دعوت تازه‌ای نداری','You’re all caught up')}>{t('دعوت به گروه‌ها و کانال‌ها اینجا نمایش داده می‌شود.','Group and channel invitations will appear here.')}</Empty>:invitations.map(invite=><div className="invitation-card glass" key={invite.id}><Users size={24}/><p>{t('دعوت به گفتگو','Conversation invitation')} #{invite.conversation_id}</p><div className="dialog-buttons"><button className="secondary-button" onClick={async()=>{try{await m.call(`/invitations/${invite.id}`,'POST',{accept:false});setInvitations(xs=>xs.filter(x=>x.id!==invite.id));}catch(e){m.error(e);}}}>{t('رد کردن','Decline')}</button><button className="primary-button" onClick={async()=>{try{await m.call(`/invitations/${invite.id}`,'POST',{accept:true});setInvitations(xs=>xs.filter(x=>x.id!==invite.id));await m.sync(true);}catch(e){if((e as {status?:number})?.status===404)notice(t('این دعوت برای شما در دسترس نیست؛ ممکن است از آن گروه یا کانال حذف و مسدود شده باشید.','This invitation is unavailable to you; you may have been removed and banned from that group or channel.'));else m.error(e);}}}>{t('پذیرفتن','Accept')}</button></div></div>)}</Modal>}
  </div>;
}
function PinnedMessages({m,chat,onClose}:{m:ReturnType<typeof useMessenger>;chat:Chat;onClose:()=>void}){
  const t=useText(),session=useContext(Connection),[pins,setPins]=useState<Message[]>((m.data.messages[chat.id]??[]).filter(msg=>msg.pinned)),[fetching,setFetching]=useState(!!session&&chat.id>0);
  useEffect(()=>{let active=true;if(session&&chat.id>0)m.call<Message[]>(`/conversations/${chat.id}/pins?limit=100`).then(xs=>{if(active)setPins(xs??[]);}).catch(m.error).finally(()=>{if(active)setFetching(false);});return ()=>{active=false;};},[chat.id]);
  return <Modal title={t('پیام‌های سنجاق‌شده','Pinned messages')} onClose={onClose}>{pins.length?pins.map(message=><article className="pinned-message-card" key={message.id}><Pin size={18}/><p dir="auto">{message.body||message.caption||t('پیوست','Attachment')}</p><time>{time(message.created_at)}</time></article>):fetching?null:<Empty icon={<Pin size={30}/>} heading={t('هنوز پیامی سنجاق نشده','No pinned messages yet')}/>}</Modal>;
}
