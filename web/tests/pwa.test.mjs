import test from 'node:test';
import assert from 'node:assert/strict';
import { readFile, readdir } from 'node:fs/promises';
import vm from 'node:vm';

const manifest=JSON.parse(await readFile('public/manifest.webmanifest','utf8'));
test('English installation identity and real regular/maskable icons',async()=>{
  assert.equal(manifest.name,'Baam Messenger');
  assert.equal(manifest.lang,'en');
  assert.equal(manifest.display,'standalone');
  assert.equal(manifest.scope,'/');
  assert.ok(manifest.icons.some(i=>i.purpose==='maskable'&&i.sizes==='512x512'));
  for(const icon of manifest.icons){
    const data=await readFile('public'+icon.src),size=Number(icon.sizes.split('x')[0]);
    assert.equal(data.readUInt32BE(16),size);
    assert.equal(data.readUInt32BE(20),size);
  }
  const html=await readFile('dist/index.html','utf8');
  assert.match(html,/viewport-fit=cover/);
  assert.match(html,/apple-mobile-web-app-title" content="Baam Messenger/);
});

function worker(){
  const listeners={},deleted=[],cached=new Map([['/index.html',new Response('<html>offline shell</html>')]]);
  let skipped=false,claimed=false;
  const self={location:{origin:'https://baam.example.org'},addEventListener:(name,fn)=>listeners[name]=fn,skipWaiting:()=>{skipped=true;},clients:{claim:()=>{claimed=true;}}};
  const caches={open:async()=>({addAll:async urls=>{for(const url of urls)assert.ok(!url.startsWith('/v1/'));}}),keys:async()=>['baam-shell-old','another-app-data'],delete:async key=>deleted.push(key),match:async url=>cached.get(url)};
  return readFile('dist/sw.js','utf8').then(source=>{vm.runInNewContext(source,{self,caches,URL,Response,fetch:async()=>{throw new TypeError('offline');}});return{listeners,deleted,get skipped(){return skipped;},get claimed(){return claimed;}};});
}
test('production worker precaches only the app shell and activates updates immediately',async()=>{
  const w=await worker();let promise;
  w.listeners.install({waitUntil:p=>promise=p});await promise;assert.equal(w.skipped,true);
  w.listeners.activate({waitUntil:p=>promise=p});await promise;
  assert.deepEqual(w.deleted,['baam-shell-old']);assert.equal(w.claimed,true);
  w.listeners.message({data:{type:'SKIP_WAITING'}});assert.equal(w.skipped,true);
});
test('authenticated, API, non-GET and external requests bypass the service worker',async()=>{
  const w=await worker();
  for(const request of [
    new Request('https://baam.example.org/v1/conversations'),
    new Request('https://baam.example.org/brand/icon-192.png',{headers:{Authorization:'Bearer example'}}),
    new Request('https://baam.example.org/v1/auth/login',{method:'POST'}),
    new Request('https://other.example.org/image.png'),
  ]){
    let intercepted=false;w.listeners.fetch({request,respondWith:()=>{intercepted=true;}});assert.equal(intercepted,false,request.url);
  }
});
test('offline navigation returns the cached app for query strings and deep links',async()=>{
  const w=await worker();
  for(const url of ['https://baam.example.org/?source=pwa','https://baam.example.org/?chat=123']){
    let response;w.listeners.fetch({request:{url,method:'GET',mode:'navigate',headers:new Headers()},respondWith:p=>response=p});
    assert.match(await (await response).clone().text(),/offline shell/);
  }
});
test('every URL in the generated precache points at a real built file',async()=>{
  const source=await readFile('dist/sw.js','utf8');
  const urls=JSON.parse(source.match(/const SHELL=(\[[^\n]+\]);/)[1]);
  assert.ok(urls.some(url=>/\/assets\/.*\.js$/.test(url)));
  assert.ok(urls.includes('/fonts/Vazirmatn-Regular.ttf'));
  for(const url of urls)assert.ok((await readFile('dist'+url)).length>0,url);
});
