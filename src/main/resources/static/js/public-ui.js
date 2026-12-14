/* Navigation and media enhancements; content/forms remain server rendered. */
(()=>{'use strict';if(!document.body.classList.contains('rh-public'))return;
const drawer=document.getElementById('public-drawer'),open=document.querySelector('[data-drawer-open]'),close=document.querySelector('[data-drawer-close]'),navToggle=document.querySelector('[data-nav-toggle]'),navbar=document.getElementById('public-navbar');
if(drawer&&typeof drawer.showModal==='function'){open.hidden=false;open.addEventListener('click',()=>{drawer.showModal();open.setAttribute('aria-expanded','true');document.documentElement.style.overflow='hidden';});const reset=()=>{open.setAttribute('aria-expanded','false');document.documentElement.style.overflow='';open.focus();};close.addEventListener('click',()=>drawer.close());drawer.addEventListener('close',reset);drawer.addEventListener('click',event=>{if(event.target===drawer){const r=drawer.getBoundingClientRect();if(event.clientX<r.left||event.clientX>r.right)drawer.close();}});}
if(navToggle){navToggle.hidden=false;navToggle.addEventListener('click',()=>{const collapsed=navbar.dataset.collapsed!=='true';navbar.dataset.collapsed=String(collapsed);navToggle.setAttribute('aria-expanded',String(!collapsed));});}
const path=location.pathname;document.querySelectorAll('.p-nav a,.p-dock a,.p-drawer nav a').forEach(link=>{const route=new URL(link.href).pathname;if(path===route||(route!=='/'&&path.startsWith(route+'/')))link.setAttribute('aria-current','page');});
const header=document.querySelector('.p-header');addEventListener('scroll',()=>{header.dataset.scrolled=String(scrollY>20);},{passive:true});
const reduced=matchMedia('(prefers-reduced-motion: reduce)');if('IntersectionObserver'in window){const observer=new IntersectionObserver(entries=>entries.forEach(entry=>{if(entry.isIntersecting){if(!reduced.matches)entry.target.classList.add('p-in-view');observer.unobserve(entry.target);}}),{threshold:.08});document.querySelectorAll('.p-section,.p-card-lift').forEach(el=>observer.observe(el));}
const filters=document.querySelector('.p-filters');if(filters){const mq=matchMedia('(max-width:767px)');const adapt=()=>{filters.open=!mq.matches;};adapt();mq.addEventListener('change',adapt);}
document.querySelectorAll('[data-slide]').forEach(button=>button.addEventListener('click',()=>{document.querySelector('.p-hospital-strip')?.scrollBy({left:Number(button.dataset.slide)*360,behavior:reduced.matches?'instant':'smooth'});}));
// Icons remain outside translated spans and never replace an input's accessible label.
document.querySelectorAll('.p-auth-card label[for]').forEach(label=>{const id=label.htmlFor;const icon=({email:'mail',password:'lock',fullName:'user',phone:'phone',city:'pin',bloodType:'heart'})[id];if(!icon)return;label.classList.add('p-field-label');const svg=document.createElementNS('http://www.w3.org/2000/svg','svg');svg.setAttribute('class','p-icon');svg.setAttribute('aria-hidden','true');const use=document.createElementNS(svg.namespaceURI,'use');use.setAttribute('href','/images/brand/icons.svg#'+icon);svg.append(use);label.prepend(svg);});
const player=document.querySelector('[data-tutorial-player]');if(player){let topic='about',portrait=matchMedia('(max-width:767px)');const lang=()=>document.documentElement.lang==='my'?'my':'en';const select=(key,load=false)=>{const time=player.currentTime||0;const wasPlaying=!player.paused;player.pause();topic=key;player.src='/videos/'+topic+(portrait.matches?'-portrait':'-landscape')+'.mp4';player.poster='/videos/'+topic+(portrait.matches?'-portrait':'-landscape')+'.webp';player.querySelectorAll('track').forEach(track=>track.remove());for(const language of ['en','my']){const track=document.createElement('track');track.kind='captions';track.srclang=language;track.label=language==='my'?'မြန်မာ':'English';track.src='/captions/'+topic+'-'+language+'.vtt';track.default=language===lang();player.append(track);}document.querySelectorAll('[data-video-topic]').forEach(button=>button.setAttribute('aria-pressed',String(button.dataset.videoTopic===topic)));document.querySelectorAll('[data-video-transcript]').forEach(el=>el.hidden=el.dataset.videoTranscript!==topic);if(load){player.load();if(wasPlaying)player.play().catch(()=>{});}return time;};document.querySelectorAll('[data-video-topic]').forEach(button=>button.addEventListener('click',()=>select(button.dataset.videoTopic,true)));select(topic);document.addEventListener('redhope:language',()=>{for(const track of player.textTracks)track.mode=track.language===lang()?'showing':'disabled';});portrait.addEventListener('change',()=>select(topic,true));if('IntersectionObserver'in window)new IntersectionObserver(entries=>{if(!entries[0].isIntersecting)player.pause();}).observe(player);document.addEventListener('visibilitychange',()=>{if(document.hidden)player.pause();});}
document.querySelectorAll('[data-care-scene]').forEach(scene=>{scene.addEventListener('pointermove',event=>{if(reduced.matches||event.pointerType!=='mouse')return;const r=scene.getBoundingClientRect();scene.style.transform=`translate(${(event.clientX-r.left-r.width/2)*.015}px,${(event.clientY-r.top-r.height/2)*.012}px)`;});scene.addEventListener('pointerleave',()=>scene.style.transform='');});
})();

/* Progressive live results, source-backed article dialogs and controlled gallery motion. */
(()=>{'use strict';if(!document.body.classList.contains('rh-public'))return;
const reduced=matchMedia('(prefers-reduced-motion: reduce)');
const label=(key,en,my)=>window.redhopeText?.(key,en,my)||(document.documentElement.lang==='my'?my:en);
document.querySelectorAll('form[data-live-search]').forEach(form=>{
 const target=document.getElementById(form.dataset.resultsTarget),status=form.parentElement.querySelector('[data-search-status]')||document.querySelector('[data-search-status]');
 if(!target||!status)return;let timer,request,sequence=0,composing=false,failed=false;
 const search=async()=>{
  clearTimeout(timer);request?.abort();const serial=++sequence;failed=false;
  const params=new URLSearchParams(new FormData(form));
  if(target.id==='home-finder-results'&&![...params.values()].some(v=>String(v).trim())){target.hidden=true;target.replaceChildren();target.setAttribute('aria-busy','false');status.textContent='';return;}
  request=new AbortController();target.hidden=false;target.setAttribute('aria-busy','true');
  status.textContent=label('public.search.loading','Searching…','ရှာဖွေနေသည်…');
  try{
   const url=new URL(form.action,location.href);if(url.origin!==location.origin)return;url.search=params.toString();
   const response=await fetch(url,{signal:request.signal,credentials:'same-origin',headers:{Accept:'text/html'}});
   if(!response.ok)throw Error('Search unavailable');
   const html=new DOMParser().parseFromString(await response.text(),'text/html');
   const results=html.querySelector('[data-live-results]');if(!results)throw Error('Missing results');if(serial!==sequence)return;
   target.replaceChildren(...[...results.childNodes].map(node=>document.importNode(node,true)));
   status.textContent=label('public.search.done','Results updated','ရှာဖွေမှုရလဒ် ပြထားပါပြီ');
  }catch(error){if(error.name!=='AbortError'&&serial===sequence){failed=true;status.textContent=label('public.search.retry','Live search is unavailable. Use Search to try again.','တိုက်ရိုက်ရှာဖွေမှု မရပါ။ Search ခလုတ်ဖြင့် ထပ်ရှာပါ။');}}
  finally{if(serial===sequence)target.setAttribute('aria-busy','false');}
 };
 const schedule=()=>{if(composing)return;clearTimeout(timer);request?.abort();sequence++;timer=setTimeout(search,220);};
 form.addEventListener('input',schedule);form.addEventListener('change',schedule);
 form.addEventListener('compositionstart',()=>{composing=true;clearTimeout(timer);request?.abort();sequence++;});
 form.addEventListener('compositionend',()=>{composing=false;schedule();});
 form.addEventListener('submit',event=>{if(failed)return;event.preventDefault();search();});
 document.addEventListener('redhope:language',()=>{if(!target.hidden)search();});
});
const dialog=document.getElementById('health-dialog');let trigger;
if(dialog&&typeof dialog.showModal==='function'){
 document.addEventListener('click',event=>{const link=event.target.closest('[data-guide-open]');if(!link||event.ctrlKey||event.metaKey||event.shiftKey||event.altKey)return;
  const copy=link.closest('.p-guide-card')?.querySelector('[data-guide-copy]');if(!copy)return;event.preventDefault();trigger=link;
  dialog.querySelector('[data-guide-body]').replaceChildren(copy.content.cloneNode(true));dialog.querySelectorAll('[data-i18n]').forEach(el=>{el.textContent=window.redhopeText?.(el.dataset.i18n,el.textContent,el.textContent)||el.textContent;});dialog.showModal();document.documentElement.style.overflow='hidden';dialog.scrollTop=0;
 });
 dialog.querySelector('[data-guide-close]').addEventListener('click',()=>dialog.close());
 dialog.addEventListener('click',event=>{if(event.target===dialog){const r=dialog.getBoundingClientRect();if(event.clientX<r.left||event.clientX>r.right||event.clientY<r.top||event.clientY>r.bottom)dialog.close();}});
 dialog.addEventListener('close',()=>{document.documentElement.style.overflow='';trigger?.focus({preventScroll:true});});
}
document.querySelectorAll('.p-hospital-strip').forEach(strip=>{
 const controls=strip.parentElement.querySelector('.p-slider-controls');if(!controls)return;
 const pause=document.createElement('button');pause.type='button';pause.dataset.slidePause='';pause.setAttribute('aria-pressed','false');controls.prepend(pause);
 let paused=false,visible=false,hover=false,focused=false;
 const caption=()=>{pause.textContent=paused?label('public.slider.play','Resume','ဆက်ပြရန်'):label('public.slider.pause','Pause','ခဏရပ်ရန်');pause.setAttribute('aria-pressed',String(paused));};caption();
 pause.addEventListener('click',()=>{paused=!paused;if(paused)strip.scrollTo({left:strip.scrollLeft,behavior:'instant'});caption();});document.addEventListener('redhope:language',caption);
 strip.addEventListener('pointerenter',()=>hover=true);strip.addEventListener('pointerleave',()=>hover=false);
 strip.parentElement.addEventListener('focusin',()=>focused=true);strip.parentElement.addEventListener('focusout',event=>{focused=strip.parentElement.contains(event.relatedTarget);});
 strip.addEventListener('pointerdown',()=>{paused=true;caption();},{passive:true});
 if('IntersectionObserver'in window)new IntersectionObserver(entries=>{visible=entries[0].isIntersecting;},{threshold:.2}).observe(strip);else visible=true;
 setInterval(()=>{if(paused||!visible||hover||focused||document.hidden||reduced.matches)return;const card=strip.firstElementChild;if(!card)return;
  const gap=parseFloat(getComputedStyle(strip).columnGap)||24;const atEnd=strip.scrollLeft>=strip.scrollWidth-strip.clientWidth-8;
  strip.scrollTo({left:atEnd?0:strip.scrollLeft+card.getBoundingClientRect().width+gap,behavior:'smooth'});
 },4800);
});
const player=document.querySelector('[data-tutorial-player]');if(player){player.volume=.24;const colour=()=>{const topic=document.querySelector('[data-video-topic][aria-pressed=true]')?.dataset.videoTopic;player.closest('.p-player').dataset.topic=topic||'about';};colour();document.querySelectorAll('[data-video-topic]').forEach(button=>button.addEventListener('click',colour));}
})();
