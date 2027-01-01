// A single private database, partitioned by exact server origin and account ID.
// Auth tokens and fetched media are deliberately excluded.
let opening:Promise<IDBDatabase>|undefined;
function open() {
  return opening ??= new Promise<IDBDatabase>((resolve,reject)=>{
    const r=indexedDB.open('baam-web',1);
    r.onupgradeneeded=()=>r.result.createObjectStore('state');
    r.onsuccess=()=>resolve(r.result);
    r.onerror=()=>{opening=undefined;reject(r.error);};
  });
}
export async function read<T>(key:string):Promise<T|undefined> {
  const db=await open();
  return new Promise((resolve,reject)=>{const r=db.transaction('state').objectStore('state').get(key);r.onsuccess=()=>resolve(r.result);r.onerror=()=>reject(r.error);});
}
export async function write(key:string,value:unknown) {
  const db=await open();
  return new Promise<void>((resolve,reject)=>{const tx=db.transaction('state','readwrite');tx.objectStore('state').put(value,key);tx.oncomplete=()=>resolve();tx.onerror=()=>reject(tx.error);tx.onabort=()=>reject(tx.error);});
}
export async function clearAccount(prefix:string) {
  const db=await open();
  return new Promise<void>((resolve,reject)=>{
    const tx=db.transaction('state','readwrite'), store=tx.objectStore('state');
    const r=store.openCursor();r.onsuccess=()=>{const c=r.result;if(c){if(String(c.key).startsWith(prefix))c.delete();c.continue();}};
    tx.oncomplete=()=>resolve();tx.onerror=()=>reject(tx.error);
  });
}
