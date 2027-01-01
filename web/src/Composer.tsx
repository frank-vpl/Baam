import { useContext, useEffect, useRef, useState, type FormEvent } from 'react';
import { BarChart3, Check, File as FileIcon, Image, MapPin, Mic, Paperclip, Send, Smile, Square, X, Reply, Pencil, Trash2 } from 'lucide-react';
import { Connection, IconButton, Modal, size, useText } from './ui';
import { mediaKind, request, upload } from './api';
import type { Chat, Media, Message } from './types';
import type { useMessenger } from './useMessenger';
import { isBannedChat } from './bans';
import { BannedNotice } from './Bans';
export type Messenger=ReturnType<typeof useMessenger>;
type Attachment={file:File;kind:string;preview:string};
export function Composer({chat,m,reply,edit,onClear}:{chat:Chat;m:Messenger;reply:Message|null;edit:Message|null;onClear:()=>void}) {
  const t=useText(),session=useContext(Connection),[menu,setMenu]=useState(false),[emoji,setEmoji]=useState(false),[files,setFiles]=useState<Attachment[]>([]),[busy,setBusy]=useState(false),[progress,setProgress]=useState(0),[recording,setRecording]=useState(false),[seconds,setSeconds]=useState(0),[poll,setPoll]=useState(false);
  const input=useRef<HTMLTextAreaElement>(null),fileInput=useRef<HTMLInputElement>(null),recorder=useRef<MediaRecorder|null>(null),stream=useRef<MediaStream|null>(null),abort=useRef<AbortController|null>(null),mounted=useRef(true),attachments=useRef(files),lastTyping=useRef(0);
  const [editText,setEditText]=useState('');attachments.current=files;
  const text=edit?editText:(m.data.drafts[chat.id]??'');
  function setText(value:string){if(edit)setEditText(value);else m.draft(chat.id,value);}
  useEffect(()=>{setEditText(edit?.body||edit?.caption||'');if(edit||reply)input.current?.focus();},[edit?.id,reply?.id]);
  useEffect(()=>{if(input.current){input.current.style.height='auto';input.current.style.height=`${Math.min(input.current.scrollHeight,140)}px`;}},[text]);
  useEffect(()=>()=>{mounted.current=false;abort.current?.abort();if(recorder.current){recorder.current.ondataavailable=null;recorder.current.onstop=null;if(recorder.current.state!=='inactive')recorder.current.stop();}stream.current?.getTracks().forEach(t=>t.stop());attachments.current.forEach(f=>URL.revokeObjectURL(f.preview));},[]);
  useEffect(()=>{if(!recording)return;const id=setInterval(()=>setSeconds(v=>v+1),1000);return ()=>clearInterval(id);},[recording]);
  const banned=isBannedChat(chat);
  const noPost=chat.kind==='channel'&&chat.can_post===false;
  function addFiles(list:FileList|null){
    if(!list?.length)return;
    const selected=[...list],kind=mediaKind(selected[0]);
    if(selected.some(f=>mediaKind(f)!==kind)||(kind!=='image'&&selected.length>1)||selected.length>4){m.error(new Error(t('حداکثر ۴ تصویر یا یک فایل هم‌نوع انتخاب کن','Choose up to 4 images, or one other file')));return;}
    if(selected.some(f=>!f.size||f.size>(m.limits.upload[kind]??100*1024**2))){m.error(new Error(t('حجم فایل از محدودیت سرور بیشتر است','File exceeds the server limit')));return;}
    files.forEach(f=>URL.revokeObjectURL(f.preview));setFiles(selected.map(file=>({file,kind,preview:URL.createObjectURL(file)})));setMenu(false);
  }
  function clearFiles(){files.forEach(f=>URL.revokeObjectURL(f.preview));setFiles([]);}
  async function submit(e?:FormEvent){
    e?.preventDefault();if(banned||busy||recording||(!text.trim()&&!files.length))return;
    setBusy(true);setProgress(0);abort.current=new AbortController();const uploaded:Media[]=[];let queued=false;
    try{
      if(edit){await m.mutateMessage(edit,'edit',edit.kind==='text'?{body:text,caption:edit.caption??''}:{body:edit.body,caption:text});onClear();return;}
      if(files.length&&!navigator.onLine&&session)throw new Error(t('فایل را پس از اتصال به اینترنت ارسال کن؛ متن‌ها آفلاین در صف می‌مانند.','Send attachments when online. Text messages can be queued offline.'));
      const demo:Media[]=[];
      for(let i=0;i<files.length;i++){
        const f=files[i];
        if(session){uploaded.push(await upload(session,f.file,f.kind,'attachment',v=>setProgress(Math.round((i*100+v)/files.length)),abort.current.signal));}
        else{
          if(f.file.size>5*1024**2)throw new Error(t('در حالت نمایشی فایل زیر ۵ مگابایت انتخاب کن','Choose files under 5 MB in demo mode'));
          const local=await new Promise<string>((resolve,reject)=>{const reader=new FileReader();reader.onload=()=>resolve(String(reader.result));reader.onerror=()=>reject(reader.error);reader.readAsDataURL(f.file);});
          demo.push({id:Date.now()+i,name:f.file.name,kind:f.kind,mime:f.file.type,size:f.file.size,local});
        }
      }
      if(abort.current.signal.aborted)return;
      await m.send(chat.id,{kind:files[0]?.kind??'text',body:files.length?'':text,caption:files.length?text:'',...(uploaded.length?{media_ids:uploaded.map(f=>f.id)}:{}),...(demo.length?{demo_media:demo}:{}),...(reply?{reply_id:reply.id}:{})});queued=true;
      if(mounted.current){m.draft(chat.id,'');clearFiles();onClear();input.current?.focus();}
    }catch(e){if(!(e instanceof DOMException&&e.name==='AbortError'))m.error(e);}
    finally{
      if(session&&!queued)await Promise.allSettled(uploaded.map(f=>request(session,`/media/${f.id}`,'DELETE')));
      if(mounted.current){setBusy(false);setProgress(0);}
    }
  }
  async function startRecording(){
    setMenu(false);setEmoji(false);
    if(!navigator.mediaDevices?.getUserMedia||typeof MediaRecorder==='undefined'){m.error(new Error(t('ضبط صدا در این مرورگر در دسترس نیست','Voice recording is unavailable in this browser')));return;}
    try{
      const audio=await navigator.mediaDevices.getUserMedia({audio:true});if(!mounted.current){audio.getTracks().forEach(t=>t.stop());return;}
      stream.current=audio;const mime=['audio/webm;codecs=opus','audio/mp4','audio/ogg;codecs=opus'].find(x=>MediaRecorder.isTypeSupported(x));
      const rec=new MediaRecorder(audio,mime?{mimeType:mime}:undefined),chunks:Blob[]=[];recorder.current=rec;
      rec.ondataavailable=e=>{if(e.data.size)chunks.push(e.data);};
      rec.onstop=()=>{
        audio.getTracks().forEach(t=>t.stop());
        if(mounted.current&&chunks.length){const ext=rec.mimeType.includes('mp4')?'m4a':rec.mimeType.includes('ogg')?'ogg':'webm',file=new File(chunks,`voice-${Date.now()}.${ext}`,{type:rec.mimeType});clearFiles();setFiles([{file,kind:'voice',preview:URL.createObjectURL(file)}]);setRecording(false);}
      };
      rec.onerror=()=>{audio.getTracks().forEach(t=>t.stop());setRecording(false);m.error(new Error(t('ضبط صدا انجام نشد','Recording failed')));};
      rec.start();setSeconds(0);setRecording(true);
    }catch{m.error(new Error(t('برای ضبط صدا، دسترسی میکروفون را فعال کن','Allow microphone access to record a voice message')));}
  }
  function cancelRecording(){if(recorder.current){recorder.current.onstop=()=>stream.current?.getTracks().forEach(t=>t.stop());recorder.current.stop();}stream.current?.getTracks().forEach(t=>t.stop());setRecording(false);}
  function locationMessage(){setMenu(false);if(!navigator.geolocation){m.error(new Error(t('موقعیت‌یابی در دسترس نیست','Location is unavailable')));return;}navigator.geolocation.getCurrentPosition(position=>{void m.send(chat.id,{kind:'location',body:JSON.stringify({latitude:position.coords.latitude,longitude:position.coords.longitude})}).catch(m.error);},()=>m.error(new Error(t('دسترسی موقعیت مکانی داده نشد','Location access was denied'))),{timeout:15000});}
  if(banned)return <BannedNotice kind={chat.kind}/>;
  if(noPost)return <div className="channel-readonly"><img src="/brand/baam-mark-primary.svg" alt=""/>{t('این کانال برای دنبال‌کردن خبرهای خوب است','You are following this channel')}</div>;
  return <div className="composer-area">
    {(reply||edit)&&<div className="reply-preview">{edit?<Pencil size={19}/>:<Reply size={19}/>}<div><strong>{edit?t('ویرایش پیام','Edit message'):reply?.sender?.name?t(`پاسخ به ${reply.sender.name}`,`Reply to ${reply.sender.name}`):t('پاسخ به پیام','Reply to message')}</strong><span dir="auto">{(edit??reply)?.body||(edit??reply)?.caption||t('پیوست','Attachment')}</span></div><IconButton label={t('انصراف','Cancel')} onClick={onClear}><X size={18}/></IconButton></div>}
    {files.length>0&&<div className="attachment-preview">{files.map((f,i)=><div className="attachment-chip" key={f.preview}>{f.kind==='image'?<img src={f.preview} alt={f.file.name}/>:f.kind==='voice'?<audio src={f.preview} controls/>:<FileIcon size={24}/>}<div><strong dir="auto">{f.file.name}</strong><small>{size(f.file.size)}</small></div><IconButton label={t('حذف پیوست','Remove attachment')} disabled={busy} onClick={()=>{URL.revokeObjectURL(f.preview);setFiles(fs=>fs.filter((_,index)=>index!==i));}}><X size={17}/></IconButton></div>)}</div>}
    {busy&&files.length>0&&<div className="upload-progress"><progress value={progress} max={100}/><span>{progress}%</span><button className="text-button" onClick={()=>abort.current?.abort()}>{t('لغو آپلود','Cancel upload')}</button></div>}
    {emoji&&<div className="emoji-picker glass" role="group" aria-label={t('شکلک‌ها','Emoji')}>{['😊','🤍','🌿','✨','😂','🙌','☕','🎉','😍','👍','🌱','🙏','❤️','🔥','👏','😌','🌸','👀'].map(e=><button type="button" key={e} onClick={()=>{setText(text+e);setEmoji(false);input.current?.focus();}}>{e}</button>)}</div>}
    {menu&&<><button className="menu-dismiss" aria-label="Close attachments" onClick={()=>setMenu(false)}/><div className="attachment-menu glass"><button onClick={()=>{if(fileInput.current){fileInput.current.accept='image/*,video/*';fileInput.current.click();}}}><Image size={20}/>{t('عکس یا ویدیو','Photo or video')}</button><button onClick={()=>{if(fileInput.current){fileInput.current.accept='*/*';fileInput.current.click();}}}><FileIcon size={20}/>{t('فایل','Document')}</button><button onClick={locationMessage}><MapPin size={20}/>{t('موقعیت من','My location')}</button>{chat.kind==='channel'&&<button onClick={()=>{setPoll(true);setMenu(false);}}><BarChart3 size={20}/>{t('نظرسنجی','Poll')}</button>}</div></>}
    <form className={`composer glass ${recording?'is-recording':''}`} onSubmit={submit}>
      {recording?<><span className="recording-dot"/><div className="recording-wave" aria-label={t('در حال ضبط','Recording')}>{Array.from({length:26},(_,i)=><i key={i} style={{animationDelay:`${i*.06}s`,height:8+(i*7%25)}}/>)}</div><span className="recording-time">{Math.floor(seconds/60)}:{String(seconds%60).padStart(2,'0')}</span><IconButton label={t('حذف ضبط','Discard recording')} onClick={cancelRecording}><Trash2 size={20}/></IconButton><IconButton label={t('پایان ضبط','Finish recording')} onClick={()=>recorder.current?.stop()} className="record-stop"><Square size={18} fill="currentColor"/></IconButton></>:
        <><IconButton label={t('پیوست فایل','Attach a file')} onClick={()=>{setMenu(!menu);setEmoji(false);}} disabled={busy||!!edit}><Paperclip size={22}/></IconButton><textarea ref={input} rows={1} value={text} dir="auto" placeholder={t('یک پیام بنویس…','Write a message…')} aria-label={t('پیام','Message')} maxLength={files.length?m.limits.caption:m.limits.text} onChange={e=>{setText(e.target.value);if(Date.now()-lastTyping.current>2500){lastTyping.current=Date.now();m.type(chat.id);}}} onKeyDown={e=>{if(e.key==='Enter'&&!e.shiftKey&&!e.nativeEvent.isComposing&&matchMedia('(pointer: fine)').matches){e.preventDefault();void submit();}}} disabled={busy}/><IconButton label={t('شکلک','Emoji')} onClick={()=>{setEmoji(!emoji);setMenu(false);}} disabled={busy}><Smile size={22}/></IconButton>{text.trim()||files.length||edit?<button className="send-button" type="submit" disabled={busy} aria-label={t('ارسال پیام','Send message')}>{edit?<Check size={23}/>:<Send size={21}/>}</button>:<IconButton label={t('ضبط پیام صوتی','Record voice message')} onClick={()=>void startRecording()} className="mic-button"><Mic size={22}/></IconButton>}</>}
    </form>
    <input type="file" ref={fileInput} hidden multiple onChange={e=>{addFiles(e.target.files);e.target.value='';}}/>
    <div className="composer-caption"><span>{t('هر گفتگو، شروع یک اتفاق خوب.','Every conversation is a little beginning.')}</span><kbd>{t('Shift + Enter برای خط جدید','Shift + Enter for a new line')}</kbd></div>
    {poll&&<PollDialog onClose={()=>setPoll(false)} onSubmit={async(body,options)=>{await m.send(chat.id,{kind:'poll',body,options});setPoll(false);}}/>}
  </div>;
}
function PollDialog({onClose,onSubmit}:{onClose:()=>void;onSubmit:(body:string,options:string[])=>Promise<void>}) {
  const t=useText(),[question,setQuestion]=useState(''),[options,setOptions]=useState(['','']),[busy,setBusy]=useState(false),[error,setError]=useState('');
  return <Modal title={t('یک نظرسنجی تازه','Create a poll')} onClose={onClose}><form className="form-stack" onSubmit={async e=>{e.preventDefault();setBusy(true);try{await onSubmit(question,options);}catch(e){setError(e instanceof Error?e.message:'Request failed');}finally{setBusy(false);}}}><label>{t('سؤال تو','Your question')}<input autoFocus value={question} onChange={e=>setQuestion(e.target.value)} required maxLength={1024}/></label>{options.map((option,i)=><label key={i}>{t('گزینه','Option')} {i+1}<input value={option} onChange={e=>setOptions(xs=>xs.map((v,index)=>index===i?e.target.value:v))} required maxLength={100}/></label>)}{options.length<10&&<button type="button" className="secondary-button" onClick={()=>setOptions(xs=>[...xs,''])}>{t('افزودن گزینه','Add option')}</button>}{error&&<p role="alert" className="form-error">{error}</p>}<button type="submit" className="primary-button" disabled={busy}><BarChart3 size={19}/> {t('انتشار نظرسنجی','Publish poll')}</button></form></Modal>;
}
