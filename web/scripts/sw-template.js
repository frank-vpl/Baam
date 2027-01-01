/* Built from the exact production assets. Never store authenticated API responses. */
const CACHE='baam-shell-__VERSION__';
const SHELL=__PRECACHE__;
self.addEventListener('install',event=>{
  event.waitUntil(caches.open(CACHE).then(cache=>cache.addAll(SHELL)).then(()=>self.skipWaiting()));
  // Activate immediately so a new shell never serves the old UI.
});
self.addEventListener('activate',event=>event.waitUntil((async()=>{
  for(const name of await caches.keys())if(name.startsWith('baam-shell-')&&name!==CACHE)await caches.delete(name);
  await self.clients.claim();
})()));
self.addEventListener('message',event=>{if(event.data?.type==='SKIP_WAITING')self.skipWaiting();});
self.addEventListener('fetch',event=>{
  const url=new URL(event.request.url);
  if(event.request.method!=='GET'||url.origin!==self.location.origin||url.pathname.startsWith('/v1/')||event.request.headers.has('Authorization'))return;
  if(event.request.mode==='navigate'){
    event.respondWith((async()=>{
      try{return await fetch(event.request);}catch{
        const cached=await caches.match('/index.html',{cacheName:CACHE});
        return cached||new Response('Baam is not yet available offline. Open it once while connected.',{status:503,headers:{'Content-Type':'text/plain; charset=utf-8'}});
      }
    })());return;
  }
  if(SHELL.includes(url.pathname))event.respondWith((async()=>{
    const cached=await caches.match(url.pathname,{cacheName:CACHE});if(cached)return cached;
    return fetch(event.request);
  })());
});
self.addEventListener('notificationclick',event=>{
  event.notification.close();
  const chatId=Number(event.notification.data?.chatId);
  event.waitUntil((async()=>{
    const clients=await self.clients.matchAll({type:'window',includeUncontrolled:true});
    for(const client of clients){if(new URL(client.url).origin===self.location.origin){await client.focus();if(Number.isFinite(chatId))client.postMessage({type:'OPEN_CHAT',chatId});return;}}
    await self.clients.openWindow(Number.isFinite(chatId)?'/?chat='+chatId:'/');
  })());
});
