import type { Media, Session } from './types';
export class ApiError extends Error {constructor(public status:number,message:string,public code?:string,public banned?:boolean){super(message);}}
export function normalizeServer(input:string) {
  const u=new URL(input.trim() || location.origin);
  if(u.username||u.password||u.search||u.hash)throw new Error('آدرس سرور معتبر نیست / Invalid server URL');
  if(u.protocol!=='https:' && !(u.protocol==='http:' && ['localhost','127.0.0.1','[::1]'].includes(u.hostname)))throw new Error('سرور باید HTTPS داشته باشد / HTTPS is required');
  return u.origin+u.pathname.replace(/\/+$/,'').replace(/\/v1$/,'');
}
export async function request<T>(session:Pick<Session,'server'|'token'>,path:string,method='GET',body?:unknown,signal?:AbortSignal):Promise<T> {
  const response=await fetch(`${session.server}/v1${path}`,{
    method,headers:{...(session.token?{Authorization:`Bearer ${session.token}`}:{ }),...(body!==undefined?{'Content-Type':'application/json'}:{})},
    ...(body!==undefined?{body:JSON.stringify(body)}:{}),signal,cache:'force-cache',credentials:'omit',referrerPolicy:'no-referrer',
  });
  const data=await response.json().catch(()=>({}));
  if(!response.ok)throw new ApiError(response.status,data.error || `Request failed (${response.status})`,typeof data.code==='string'?data.code:typeof data.error_code==='string'?data.error_code:undefined,data.banned===true||undefined);
  return data as T;
}

// Compress images before upload: cap the long edge and re-encode at high
// quality so photos/stories shrink a lot with no visible quality loss.
// GIF (animation) and SVG are sent untouched; the original is kept whenever
// re-encoding would not make the file smaller.
export async function compressImage(file:File,purpose:string):Promise<File> {
  if(!file.type.startsWith('image/')||file.type==='image/gif'||file.type==='image/svg+xml')return file;
  try{
    const bitmap=await createImageBitmap(file);
    const maxDim=purpose==='avatar'?1024:purpose==='story'?1920:2560;
    const scale=Math.min(1,maxDim/Math.max(bitmap.width,bitmap.height));
    const width=Math.max(1,Math.round(bitmap.width*scale)),height=Math.max(1,Math.round(bitmap.height*scale));
    const canvas=document.createElement('canvas');canvas.width=width;canvas.height=height;
    const ctx=canvas.getContext('2d');if(!ctx)return file;
    ctx.drawImage(bitmap,0,0,width,height);bitmap.close();
    const blob=await new Promise<Blob|null>(resolve=>canvas.toBlob(resolve,'image/webp',0.88))
      ??await new Promise<Blob|null>(resolve=>canvas.toBlob(resolve,'image/jpeg',0.88));
    if(!blob||blob.size>=file.size)return file;
    const ext=blob.type==='image/webp'?'webp':'jpg';
    return new File([blob],file.name.replace(/\.[^.]+$/,'')+'.'+ext,{type:blob.type});
  }catch{return file;}
}
export async function upload(session:Session,original:File,kind:string,purpose:string,onProgress:(value:number)=>void,signal:AbortSignal):Promise<Media> {
  const file=kind==='image'||purpose==='avatar'?await compressImage(original,purpose):original;
  return new Promise((resolve,reject)=>{
    const xhr=new XMLHttpRequest(), uploadId=crypto.randomUUID();
    xhr.open('POST',`${session.server}/v1/media?kind=${encodeURIComponent(kind)}&purpose=${purpose}&upload_id=${uploadId}`);
    xhr.setRequestHeader('Authorization',`Bearer ${session.token}`);
    xhr.upload.onprogress=e=>{if(e.lengthComputable)onProgress(Math.round(e.loaded/e.total*100));};
    xhr.onload=()=>{try{const data=JSON.parse(xhr.responseText);if(xhr.status>=200 && xhr.status<300)resolve(data);else reject(new ApiError(xhr.status,data.error || 'Upload failed'));}catch{reject(new Error('Upload failed'));}};
    xhr.onerror=()=>reject(new TypeError('Network unavailable'));
    xhr.onabort=()=>reject(new DOMException('Upload cancelled','AbortError'));
    const cancel=()=>{xhr.abort();reject(new DOMException('Upload cancelled','AbortError'));void request(session,`/media/by-upload/${uploadId}`,'DELETE').catch(()=>{});};
    if(signal.aborted){reject(new DOMException('Upload cancelled','AbortError'));return;}
    signal.addEventListener('abort',cancel,{once:true});
    xhr.onloadend=()=>signal.removeEventListener('abort',cancel);
    const data=new FormData();data.append('file',file);xhr.send(data);
  });
}
export function mediaKind(file:File) {return file.type.startsWith('image/')?'image':file.type.startsWith('video/')?'video':file.type.startsWith('audio/')?'music':'document';}
const mediaCache=new Map<string,Promise<Blob>>();
export function mediaBlob(session:Session,id:number,signal?:AbortSignal) {
  const key=`${session.server}:${id}`;
  let cached=mediaCache.get(key);
  if(!cached){
    cached=(async()=>{const response=await fetch(`${session.server}/v1/media/${id}?inline=1`,{headers:{Authorization:`Bearer ${session.token}`},cache:'force-cache',credentials:'omit'});
      if(!response.ok)throw new ApiError(response.status,'Media unavailable');
      return response.blob();})();
    mediaCache.set(key,cached);
    if(mediaCache.size>24){const first=mediaCache.keys().next().value;if(first&&first!==key)mediaCache.delete(first);}
    cached.catch(()=>mediaCache.delete(key));
  }
  if(!signal)return cached;
  return Promise.race([cached,new Promise<Blob>((_,reject)=>{if(signal.aborted)reject(new DOMException('Aborted','AbortError'));else signal.addEventListener('abort',()=>reject(new DOMException('Aborted','AbortError')),{once:true});})]);
}
export function preloadMedia(session:Session,id?:number){if(id)void mediaBlob(session,id).catch(()=>{});}
export const defaultServer=(import.meta.env?.VITE_API_URL??'').replace(/\/+$/,'');
export function loadSession():Session|null {
  try {const s=JSON.parse(sessionStorage.getItem('baam-session')||localStorage.getItem('baam-session')||'null') as Session|null;
    if(s&&defaultServer&&s.server!==defaultServer&&(s.server.includes('ccloudtvapp.com')||s.server.includes('example.com')))s.server=defaultServer;
    return s;}catch{return null;}
}
export function saveSession(session:Session|null) {
  localStorage.removeItem('baam-session');sessionStorage.removeItem('baam-session');
  if(session)(session.remember?localStorage:sessionStorage).setItem('baam-session',JSON.stringify(session));
}

export async function clearMediaCache(){mediaCache.clear();try{const keys=await caches.keys();await Promise.all(keys.filter(k=>k.includes('media')||k.includes('baam')).map(k=>caches.delete(k)));}catch{/* Cache Storage unavailable */}}
