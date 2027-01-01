import type { Media, Session } from './types';
export class ApiError extends Error {constructor(public status:number,message:string){super(message);}}
export function normalizeServer(input:string) {
  const u=new URL(input.trim() || location.origin);
  if(u.username||u.password||u.search||u.hash)throw new Error('آدرس سرور معتبر نیست / Invalid server URL');
  if(u.protocol!=='https:' && !(u.protocol==='http:' && ['localhost','127.0.0.1','[::1]'].includes(u.hostname)))throw new Error('سرور باید HTTPS داشته باشد / HTTPS is required');
  return u.origin+u.pathname.replace(/\/+$/,'').replace(/\/v1$/,'');
}
export async function request<T>(session:Pick<Session,'server'|'token'>,path:string,method='GET',body?:unknown,signal?:AbortSignal):Promise<T> {
  const response=await fetch(`${session.server}/v1${path}`,{
    method,headers:{...(session.token?{Authorization:`Bearer ${session.token}`}:{ }),...(body!==undefined?{'Content-Type':'application/json'}:{})},
    ...(body!==undefined?{body:JSON.stringify(body)}:{}),signal,cache:'no-store',credentials:'omit',referrerPolicy:'no-referrer',
  });
  const data=await response.json().catch(()=>({}));
  if(!response.ok)throw new ApiError(response.status,data.error || `Request failed (${response.status})`);
  return data as T;
}
export function upload(session:Session,file:File,kind:string,purpose:string,onProgress:(value:number)=>void,signal:AbortSignal):Promise<Media> {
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
export async function mediaBlob(session:Session,id:number,signal?:AbortSignal) {
  const response=await fetch(`${session.server}/v1/media/${id}?inline=1`,{headers:{Authorization:`Bearer ${session.token}`},signal,cache:'no-store',credentials:'omit'});
  if(!response.ok)throw new ApiError(response.status,'Media unavailable');
  return response.blob();
}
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
