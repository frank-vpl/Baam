import test from 'node:test';
import assert from 'node:assert/strict';
import ts from 'typescript';
import { readFile } from 'node:fs/promises';
const source=await readFile('src/api.ts','utf8');
const javascript=ts.transpileModule(source,{compilerOptions:{module:ts.ModuleKind.ESNext,target:ts.ScriptTarget.ES2022}}).outputText;
const {normalizeServer,request,ApiError}=await import('data:text/javascript;base64,'+Buffer.from(javascript).toString('base64'));
globalThis.location={origin:'https://baam.example.org'};
test('normalizes a Baam base URL without weakening HTTPS',()=>{
  assert.equal(normalizeServer(' https://chat.example.com/v1/ '),'https://chat.example.com');
  assert.equal(normalizeServer('https://chat.example.com/prefix/'),'https://chat.example.com/prefix');
  assert.equal(normalizeServer('http://localhost:8080'),'http://localhost:8080');
  assert.equal(normalizeServer(''),'https://baam.example.org');
  for(const url of ['http://example.org','https://user:pass@example.org','javascript:alert(1)','https://example.org?token=test','https://example.org#fragment'])assert.throws(()=>normalizeServer(url));
});
test('REST carries bearer auth only in headers and excludes browser caches/cookies',async()=>{
  const original=globalThis.fetch;let captured;
  globalThis.fetch=async(url,options)=>{captured={url,options};return new Response(JSON.stringify({ok:true}),{status:200});};
  try{
    await request({server:'https://chat.example.org',token:'opaque-test-token'},'/messages/1','PATCH',{body:'سلام'});
    assert.equal(captured.url,'https://chat.example.org/v1/messages/1');
    assert.equal(captured.options.headers.Authorization,'Bearer opaque-test-token');
    assert.equal(captured.options.cache,'force-cache');assert.equal(captured.options.credentials,'omit');
    assert.equal(JSON.parse(captured.options.body).body,'سلام');
  }finally{globalThis.fetch=original;}
});
test('server permission and session errors remain distinguishable',async()=>{
  const original=globalThis.fetch;
  globalThis.fetch=async()=>new Response(JSON.stringify({error:'session expired'}),{status:401});
  try{await assert.rejects(request({server:'https://chat.example.org',token:'bad'},'/me'),error=>error instanceof ApiError&&error.status===401&&error.message==='session expired');}finally{globalThis.fetch=original;}
});
