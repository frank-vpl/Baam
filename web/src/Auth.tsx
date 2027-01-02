import { useState, type FormEvent } from 'react';
import { Eye, EyeOff, Globe2, Server, ShieldCheck } from 'lucide-react';
import { normalizeServer, request } from './api';
import { isInvalidUsernameError, isTakenError, normalizeUsername, TAKEN_EN, TAKEN_FA, USERNAME_HINT_EN, USERNAME_HINT_FA, USERNAME_INVALID_EN, USERNAME_INVALID_FA, USERNAME_PATTERN } from './availability';
import { IconButton, Modal, Spinner, useAvailability, useText } from './ui';
import type { Session } from './types';
export function Auth({onClose,onConnect}:{onClose:()=>void;onConnect:(session:Session)=>void}) {
  const t=useText(),[register,setRegister]=useState(false),[show,setShow]=useState(false),[busy,setBusy]=useState(false),[error,setError]=useState('');
  const [server,setServer]=useState(import.meta.env.VITE_API_URL??''),[remember,setRemember]=useState(false),[username,setUsername]=useState('');
  const usernameTaken=useAvailability('user',register?username:'','',server);
  async function submit(e:FormEvent<HTMLFormElement>){
    e.preventDefault();if(register&&usernameTaken)return;setError('');setBusy(true);
    const form=new FormData(e.currentTarget);
    try{
      const base=normalizeServer(server);
      const body:Record<string,string>=register?Object.fromEntries(['email','password','name','username'].map(k=>[k,String(form.get(k)??'').trim()])):{identifier:String(form.get('identifier')??'').trim(),password:''};
      // Password whitespace is significant.
      if(register)body.username=normalizeUsername(body.username);body.password=String(form.get('password')??'');if(register&&(!body.name||body.name===body.password))body.name=body.username;
      const response=await request<Omit<Session,'server'>>({server:base,token:''},register?'/auth/register':'/auth/login','POST',body);
      onConnect({...response,server:base,remember});
    }catch(e){setError(isTakenError(e)?t(TAKEN_FA,TAKEN_EN):isInvalidUsernameError(e)?t(USERNAME_INVALID_FA,USERNAME_INVALID_EN):e instanceof TypeError?t('اتصال به سرور برقرار نشد. آدرس و تنظیمات CORS سرور را بررسی کنید.','Could not connect. Check the server address and CORS configuration.'):e instanceof Error?e.message:'Connection failed');}finally{setBusy(false);}
  }
  return <Modal title={t('به بام خودت وصل شو','Your own little corner of Baam')} onClose={onClose}>
    <div className="auth-brand"><img src="/brand/baam-mark-primary.svg" alt="Baam"/><div><h3>Baam Messenger</h3><p>{t('آدم‌های تو. گفتگوهای تو. سرور تو.','Your people. Your conversations. Your server.')}</p></div></div>
    <div className="segmented"><button onClick={()=>{setRegister(false);setError('');}} className={!register?'active':''}>{t('ورود','Sign in')}</button><button onClick={()=>{setRegister(true);setError('');}} className={register?'active':''}>{t('ساخت حساب','Create account')}</button></div>
    <form onSubmit={submit} className="form-stack">
      <label>{t('آدرس سرور بام','Baam server address')}<div className="input-icon"><Server size={18}/><input autoFocus dir="ltr" type="url" placeholder="https://api.baamapp.org" value={server} onChange={e=>setServer(e.target.value)} required/></div></label>
      {register&&<div className="form-row"><label>{t('نام نمایشی','Display name')}<input name="name" maxLength={100} required autoComplete="off"/></label><label>{t('نام کاربری','Username')}<input name="username" dir="ltr" pattern={USERNAME_PATTERN} title={t(USERNAME_HINT_FA,USERNAME_HINT_EN)} minLength={3} maxLength={40} placeholder="your_name" required autoComplete="username" value={username} onChange={e=>setUsername(e.target.value)} aria-invalid={usernameTaken||undefined}/>{usernameTaken?<span className="field-error" role="alert">{t(TAKEN_FA,TAKEN_EN)}</span>:<small className="field-hint">{t(USERNAME_HINT_FA,USERNAME_HINT_EN)}</small>}</label></div>}
      {register?<label>{t('ایمیل','Email')}<input name="email" dir="ltr" type="email" required autoComplete="email"/></label>:<label>{t('ایمیل یا نام کاربری','Email or username')}<input name="identifier" dir="ltr" type="text" required autoComplete="username" placeholder="you@example.com / your_name"/></label>}
      <label>{t('رمز عبور','Password')}<div className="password-field"><input name="password" type={show?'text':'password'} dir="ltr" required minLength={register?10:1} maxLength={256} autoComplete={register?'new-password':'current-password'}/><IconButton label={t('نمایش رمز عبور','Show password')} onClick={()=>setShow(!show)}>{show?<EyeOff size={19}/>:<Eye size={19}/>}</IconButton></div></label>
      <label className="checkbox-row"><input type="checkbox" checked={remember} onChange={e=>setRemember(e.target.checked)}/><span>{t('در این دستگاه وارد بمان','Keep me signed in on this device')}</span></label>
      {error&&<p className="form-error" role="alert" dir="auto">{error}</p>}
      <button type="submit" className="primary-button" disabled={busy||(register&&usernameTaken)}>{busy?<Spinner/>:<Globe2 size={19}/>} {register?t('ساخت حساب و ورود','Create account'):t('ورود به بام','Connect to Baam')}</button>
    </form>
    <p className="fine-print"><ShieldCheck size={16}/>{t('از حساب و سرور فعلی بام استفاده می‌شود. بازیابی رمز در سرور فعلی پشتیبانی نمی‌شود.','Uses your existing Baam server. Password recovery is not available on the current server.')}</p>
  </Modal>;
}
