import { Component, type ReactNode } from 'react';
import { createRoot } from 'react-dom/client';
import App from './App';
import './styles.css';

class ErrorBoundary extends Component<{children:ReactNode},{error:boolean}> {
  state={error:false};
  static getDerivedStateFromError(){return {error:true};}
  render(){
    if(!this.state.error)return this.props.children;
    let fa=true;try{fa=localStorage.getItem('baam-lang')!=='en';}catch{/* default Persian */}
    return <div className="recovery-screen" dir={fa?'rtl':'ltr'} lang={fa?'fa':'en'}><img src="/brand/icon-192.png" alt="Baam"/><h1>{fa?'بیایید دوباره تلاش کنیم.':'Let’s try that again.'}</h1><p>{fa?'مشکلی در نمایش بام پیش آمد. پیش‌نویس‌های ذخیره‌شده با بارگذاری دوباره حفظ می‌شوند.':'Something went wrong displaying Baam. Saved drafts survive a reload.'}</p><button className="primary-button" onClick={()=>location.reload()}>{fa?'بارگذاری دوبارهٔ بام':'Reload Baam'}</button></div>;
  }
}
createRoot(document.getElementById('root')!).render(<ErrorBoundary><App/></ErrorBoundary>);

// Vite development deliberately has no service worker, so stale bundles never mask edits.
if(import.meta.env.PROD&&'serviceWorker' in navigator){
  let reloading=false;
  let hadController=!!navigator.serviceWorker.controller;
  navigator.serviceWorker.addEventListener('controllerchange',()=>{if(!hadController){hadController=true;return;}if(reloading)return;reloading=true;location.reload();});
  window.addEventListener('load',()=>{
    navigator.serviceWorker.register('/sw.js',{updateViaCache:'none'}).then(registration=>{
      if(registration.waiting)window.dispatchEvent(new CustomEvent('baam-update-ready',{detail:registration.waiting}));
      registration.addEventListener('updatefound',()=>{const worker=registration.installing;worker?.addEventListener('statechange',()=>{if(worker.state==='installed'&&navigator.serviceWorker.controller)window.dispatchEvent(new CustomEvent('baam-update-ready',{detail:worker}));});});
      window.addEventListener('online',()=>void registration.update());
    }).catch(()=>{/* The app remains usable when a browser disallows service workers. */});
  });
}
