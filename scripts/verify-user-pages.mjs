// Run after BilingualExperienceTest. Serves its synthetic Thymeleaf output on loopback only.
// No database, SMTP, production services or real accounts are used by this browser check.
import http from 'node:http';
import fs from 'node:fs/promises';
import path from 'node:path';
import {spawn} from 'node:child_process';
import assert from 'node:assert/strict';

const root=process.cwd(), rendered=path.join(root,'target/t12-rendered');
const artifacts=path.join(root,'target/user-pages-browser');
await fs.mkdir(artifacts,{recursive:true});
const staticRoot=path.join(root,'src/main/resources/static');
const checks=[],metrics={};let posts=0,previews=0,emptyPreview=false;
const types={'.html':'text/html; charset=utf-8','.json':'application/json; charset=utf-8','.css':'text/css','.js':'text/javascript','.svg':'image/svg+xml','.jpg':'image/jpeg','.webp':'image/webp','.woff2':'font/woff2','.mp4':'video/mp4','.vtt':'text/vtt; charset=utf-8','.txt':'text/plain; charset=utf-8'};
const server=http.createServer(async(req,res)=>{
  try {
    const url=new URL(req.url,'http://127.0.0.1');
    if(req.method!=='GET'){posts++;res.writeHead(405);res.end();return;}
    let file;
    if(url.pathname==='/ui/language'){
      const lang=url.searchParams.get('lang')==='en'?'en':'my';
      res.setHeader('Set-Cookie',`redhope-language=${lang}; Path=/; HttpOnly; SameSite=Lax`);
      res.setHeader('Cache-Control','no-store');file=path.join(rendered,`labels-${lang}.json`);
    } else if(url.pathname==='/user/notification-preview'){
      previews++;
      res.setHeader('Cache-Control','no-store');
      file=path.join(rendered,`notification-${emptyPreview?'empty':'preview'}-${req.headers.cookie?.includes('redhope-language=my')?'my':'en'}.html`);
    } else if(url.pathname.startsWith('/fixture/')){
      const name=url.pathname.slice(9);if(!/^[a-z-]+$/.test(name))throw Error('Invalid fixture');
      const lang=url.searchParams.get('lang')==='my'?'my':'en';file=path.join(rendered,`${name}-${lang}.html`);
    } else {
      const allowed=/^\/(css|js|images|vendor|videos|captions)\/[a-zA-Z0-9_./-]+$/.test(url.pathname);
      if(!allowed||url.pathname.includes('..'))throw Error('Unknown route');
      file=path.join(staticRoot,url.pathname.slice(1));
    }
    const body=await fs.readFile(file);res.setHeader('Content-Type',types[path.extname(file)]||'application/octet-stream');
    if(path.extname(file)==='.mp4'){
      res.setHeader('Accept-Ranges','bytes');
      const range=/^bytes=(\d+)-(\d*)$/.exec(req.headers.range||'');
      if(range){
        const start=Number(range[1]),end=range[2]?Math.min(Number(range[2]),body.length-1):body.length-1;
        if(start>end){res.writeHead(416,{'Content-Range':`bytes */${body.length}`});res.end();return;}
        res.writeHead(206,{'Content-Range':`bytes ${start}-${end}/${body.length}`,'Content-Length':end-start+1});
        res.end(body.subarray(start,end+1));return;
      }
    }
    res.end(body);
  } catch {res.writeHead(404);res.end('Synthetic fixture not found');}
});
await new Promise(resolve=>server.listen(0,'127.0.0.1',resolve));
const origin=`http://127.0.0.1:${server.address().port}`;
const chromePath=process.env.REDHOPE_BROWSER||'C:/Program Files/Google/Chrome/Application/chrome.exe';
const profile=path.join(artifacts,`chrome-${Date.now()}`);
const browser=spawn(chromePath,['--headless=new','--no-first-run','--no-default-browser-check','--disable-background-networking','--use-gl=angle','--use-angle=swiftshader','--enable-unsafe-swiftshader','--remote-debugging-port=0',`--user-data-dir=${profile}`,'about:blank'],{windowsHide:true,stdio:'ignore'});
const pause=ms=>new Promise(resolve=>setTimeout(resolve,ms));
let ws,id=0;const pending=new Map(),events=[];
try {
  let port;
  for(let i=0;i<100;i++){try{port=Number((await fs.readFile(path.join(profile,'DevToolsActivePort'),'utf8')).split('\n')[0]);break;}catch{await pause(100);}}
  assert(port,'Chrome did not start');
  const tabs=await (await fetch(`http://127.0.0.1:${port}/json/list`)).json();
  ws=new WebSocket(tabs.find(tab=>tab.type==='page').webSocketDebuggerUrl);
  await new Promise((resolve,reject)=>{ws.onopen=resolve;ws.onerror=reject;});
  ws.onmessage=event=>{const msg=JSON.parse(event.data);if(msg.id){const entry=pending.get(msg.id);if(entry){pending.delete(msg.id);msg.error?entry.reject(Error(msg.error.message)):entry.resolve(msg.result);}}else {events.push(msg);if(msg.method==='Page.javascriptDialogOpening'&&msg.params.type==='beforeunload')ws.send(JSON.stringify({id:++id,method:'Page.handleJavaScriptDialog',params:{accept:true}}));}};
  const cdp=(method,params={})=>new Promise((resolve,reject)=>{const call=++id;pending.set(call,{resolve,reject});ws.send(JSON.stringify({id:call,method,params}));});
  const evaluate=async expression=>{
    const result=await cdp('Runtime.evaluate',{expression,returnByValue:true,awaitPromise:true,userGesture:true});
    if(result.exceptionDetails)throw Error(result.exceptionDetails.text+' '+JSON.stringify(result.exceptionDetails.exception));
    return result.result.value;
  };
  const until=async expression=>{for(let i=0;i<100;i++){if(await evaluate(expression))return;await pause(50);}throw Error('Timed out: '+expression);};
  const keypress=async(key,shift=false)=>{
    const vk={Escape:27,Tab:9,Enter:13}[key];
    const params={key,code:key,modifiers:shift?8:0,windowsVirtualKeyCode:vk,nativeVirtualKeyCode:vk};
    const down=key==='Enter'?{type:'keyDown',text:'\r'}:{type:'rawKeyDown'};
    await cdp('Input.dispatchKeyEvent',{...params,...down});
    await cdp('Input.dispatchKeyEvent',{...params,type:'keyUp'});
  };
  const go=async(name,lang='en')=>{await cdp('Page.navigate',{url:`${origin}/fixture/${name}?lang=${lang}`});await until(`location.pathname === '/fixture/${name}' && document.readyState === "complete" && document.documentElement.lang === '${lang}' && !!document.querySelector(".u-topbar,.rh-header")`);await until('!!window.redhopeText');await pause(100);};
  const check=(name,value)=>{assert(value,name);checks.push(name);console.log('PASS '+name);};
  async function accessibleName(selector){
    const {root}=await cdp('DOM.getDocument');
    const {nodeId}=await cdp('DOM.querySelector',{nodeId:root.nodeId,selector});
    const {nodes}=await cdp('Accessibility.getPartialAXTree',{nodeId,fetchRelatives:false});
    return nodes[0]?.name?.value || '';
  }
  const screenshot=async name=>{const shot=await cdp('Page.captureScreenshot',{format:'png',captureBeyondViewport:false});await fs.writeFile(path.join(artifacts,name+'.png'),Buffer.from(shot.data,'base64'));};
  await cdp('Page.enable');await cdp('Runtime.enable');await cdp('Network.enable');
  await cdp('Network.setBlockedURLs',{urls:['https://*']});

  const pages=['user-dashboard','request','donation','history','request-detail','donation-detail','inbox','preferences','profile'];
  for(const width of (process.env.REDHOPE_UI_QUICK ? [] : [320,390,768,1024,1440])){
    await cdp('Emulation.setDeviceMetricsOverride',{width,height:width<600?850:1000,deviceScaleFactor:1,mobile:width<600});
    for(const lang of ['en','my'])for(const name of pages){
      await go(name,lang);
      // Explicitly load lazy reference photos for this asset audit only.
      await evaluate('Promise.all([...document.images].map(i=>{i.loading="eager";return i.decode().catch(()=>{});} ))');
      const state=await evaluate(`({overflow:document.documentElement.scrollWidth>innerWidth+1,headers:document.querySelectorAll('.u-topbar').length,images:[...document.images].filter(i=>i.getClientRects().length && (!i.complete||!i.naturalWidth)).length,white:[...document.querySelectorAll('input:not([type=hidden]):not([type=checkbox]),textarea,select')].some(i=>getComputedStyle(i).backgroundColor==='rgb(255, 255, 255)')})`);
      check(`${name} ${lang} ${width}px single shell and fits`,!state.overflow&&state.headers===1);
      check(`${name} ${lang} ${width}px readable glass and images`,state.images===0&&!state.white);
      if(name==='user-dashboard' && width<400){
        await until('document.querySelector("[data-care-scene]").dataset.ready==="true"');
        check(`motion control and dock are unobstructed ${lang} ${width}px`,await evaluate(`(() => {
          const button = document.querySelector('[data-motion-toggle]');
          const box = button.getBoundingClientRect();
          return button.contains(document.elementFromPoint(box.x+box.width/2,box.y+box.height/2))
            && box.height >= 44 && [...document.querySelectorAll('.u-dock span')].every(s=>s.scrollWidth<=s.clientWidth+1);
        })()`));
        check(`blood type fits a single line ${lang} ${width}px`,await evaluate(`(() => {
          const type=document.querySelector('.u-blood-type strong');
          return type.offsetHeight<=parseFloat(getComputedStyle(type).lineHeight)+1 && type.scrollWidth<=type.clientWidth+1;
        })()`));
      }
      if((name==='request'||name==='donation') && width<400){
        check(`${name} navigation follows fields without overlap ${lang} ${width}px`,await evaluate(`(() => {
          const step=document.querySelector('[data-step]:not([hidden])');
          const action=document.querySelector('[data-next]');
          return action.getBoundingClientRect().top>=step.getBoundingClientRect().bottom && action.offsetHeight>=44;
        })()`));
      }
      if((width===390||width===1440||width===320)&&lang==='my')await screenshot(`${name}-${lang}-${width}`);
    }
  }
  await cdp('Emulation.setDeviceMetricsOverride',{width:390,height:850,deviceScaleFactor:1,mobile:true});
  await go('user-dashboard');
  check('dashboard shows the full name once',await evaluate('document.querySelector("h1").innerText.includes("Synthetic Tester") && document.body.innerText.split("Synthetic Tester").length===2'));
  check('notification contents start closed and unfetched',previews===0 && await evaluate('!document.querySelector("#user-notifications").open && !document.querySelector("[data-notification-output]").textContent.trim()'));
  const initialBadge=await accessibleName('[data-bell]');
  check('accessibility tree announces the total behind the capped badge',initialBadge.includes('127') && initialBadge.includes('Unread') && !initialBadge.includes('99+'));
  await evaluate('document.querySelector("[data-bell]").click()');await until('document.querySelector("[data-preview-count]")');
  check('bell opens private preview with true unread badge',previews===1 && await evaluate('document.querySelector("#user-notifications").open && document.querySelector(".u-count").textContent === "99+" && document.querySelector("[data-preview-count]").dataset.previewCount==="127" && document.querySelector("[data-preview-count] .is-unread a").pathname==="/user/requests/12"'));
  await screenshot('bell-en-390');
  emptyPreview=true;
  await evaluate('document.querySelector("[data-notification-retry]").click()');
  await until('document.querySelector("[data-preview-count]")?.dataset.previewCount==="0"');
  check('empty notification refresh clears badge and stale details',await evaluate('!document.querySelector(".u-count,[data-preview-count] a") && !!document.querySelector("[data-preview-count] p").innerText.trim()'));
  emptyPreview=false;
  await keypress('Escape');
  await until('!document.querySelector("#user-notifications").open && document.activeElement.matches("[data-bell]")');
  check('Escape returns focus to bell',await evaluate('!document.querySelector("#user-notifications").open && document.activeElement.matches("[data-bell]")'));
  check('accessible unread total refreshes to zero',/Unread\s*0/.test(await accessibleName('[data-bell]')));
  await evaluate('document.querySelector(".u-topbar [data-user-menu]").focus()');
  await keypress('Enter');
  check('phone sidebar opens with focus containment',await evaluate('document.body.classList.contains("u-sidebar-open") && document.querySelector(".u-sidebar").contains(document.activeElement) && document.querySelector(".u-sidebar").getAttribute("aria-modal")==="true"'));
  await screenshot('sidebar-en-390');
  await keypress('Tab',true);
  check('Shift+Tab wraps to the last sidebar control',await evaluate('document.activeElement.matches(".u-sidebar .u-logout button")'));
  await keypress('Tab');
  check('Tab wraps to the first sidebar control with visible focus',await evaluate('document.activeElement.matches("[data-user-close]:focus-visible") && parseFloat(getComputedStyle(document.activeElement).outlineWidth)>0'));
  await keypress('Tab');
  check('keyboard can reach a sidebar link',await evaluate('document.activeElement.matches(".u-sidebar nav a[href]")'));
  await keypress('Escape');
  check('Escape restores focus to the sidebar trigger',await evaluate('document.activeElement.matches(".u-topbar [data-user-menu]") && document.activeElement.getAttribute("aria-expanded")==="false"'));
  await evaluate('document.querySelector(".u-dock [data-user-menu]").click();document.querySelector("[data-user-close]").click()');
  check('closed sidebar cannot receive focus',await evaluate('document.querySelector(".u-sidebar").inert'));
  await evaluate('document.querySelector("[data-account-open]").click()');check('account contains a single safe identity',await evaluate('document.querySelector("#user-account").open && document.querySelectorAll("#account-title").length===1'));await evaluate('document.querySelector("#user-account").close()');
  await go('history');
  const filterHistory=(field,value)=>evaluate(`(()=>{
    const input=document.querySelector('[data-history-${field}]');
    input.value=${JSON.stringify(value)};
    input.dispatchEvent(new Event('input',{bubbles:true}));
  })()`);
  const historyMatches=(...expected)=>evaluate(`(()=>{
    const visible=[...document.querySelectorAll('[data-history-item]')].filter(item=>item.getClientRects().length);
    const paths=visible.map(item=>item.querySelector('a').pathname).sort();
    const expected=${JSON.stringify(expected.sort())};
    return paths.length===expected.length && paths.every((path,index)=>path===expected[index])
      && document.querySelector('[data-history-empty]').hidden===(paths.length>0)
      && parseInt(document.querySelector('[data-history-count]').textContent,10)===paths.length;
  })()`);
  const requests='/user/requests/12',donations='/user/donations/12';
  check('history links to both personal records',await historyMatches(requests,donations));
  await filterHistory('search','bLoOd rEq');
  check('live history search matches partial text regardless of case',await historyMatches(requests));
  await filterHistory('search','nonexistent');
  check('live history search shows no-match state',await historyMatches());
  await evaluate('document.querySelector("[data-history-clear]").click();document.querySelector("[data-history-kind=donation]").click()');
  check('history type filters isolate donations',await historyMatches(donations));
  await filterHistory('status','COMPLETED');
  check('history status excludes pending records',await historyMatches());
  await filterHistory('status','PENDING');
  check('history status and type work together',await historyMatches(donations));
  const submitted=await evaluate('document.querySelector("[data-history-item][data-kind=donation]").dataset.date');
  await filterHistory('from',submitted);
  await filterHistory('to',submitted);
  check('history includes the submission date at both boundaries',await historyMatches(donations));
  await filterHistory('to','');
  await filterHistory('from','2099-01-01');
  check('history excludes submissions before the selected start',await historyMatches());
  await filterHistory('from','');
  await filterHistory('to','2000-01-01');
  check('history excludes submissions after the selected end',await historyMatches());
  await evaluate('document.querySelector("[data-history-clear]").click()');
  check('clearing filters restores all history and resets controls',await historyMatches(requests,donations) && await evaluate(`
    document.querySelector('[data-history-kind=all]').getAttribute('aria-pressed')==='true'
      && [...document.querySelectorAll('.u-filters input,.u-filters select')].every(field=>!field.value)`));
  await go('history-mixed');
  const visibleRecords=()=>evaluate(`[...document.querySelectorAll('[data-history-item]:not([hidden]) a')].map(a=>a.pathname)`);
  const firstTen=await visibleRecords();
  check('history merges both types newest first and limits the first page to ten',firstTen.length===10 && firstTen[0]==='/user/donations/101' && firstTen[1]===requests && firstTen[9]==='/user/donations/109');
  await evaluate('document.querySelector("[data-history-next]").click()');
  check('last history page has two remaining entries, clear focus and disabled next',JSON.stringify(await visibleRecords())===JSON.stringify(['/user/donations/110','/user/donations/111']) && await evaluate('document.activeElement.pathname==="/user/donations/110" && document.querySelector("[data-history-next]").disabled'));
  await filterHistory('status','CANCELLATION_REQUESTED');
  check('pending cancellations have their own filter and reset pagination',await historyMatches(requests) && await evaluate('document.querySelector("[data-history-pagination]").hidden'));
  for(const name of ['request','donation','user-dashboard']){
    await go(name,'my');
    const topic=({'user-dashboard':'use',request:'request',donation:'donate'})[name];
    if(topic!=='use')check(`${name} shows the selected hospital without a second search panel`,await evaluate(`(()=>{
      const choice = document.querySelector('#hospital');
      choice.value = '12';
      choice.dispatchEvent(new Event('change', {bubbles:true}));
      return choice.selectedOptions[0].textContent.includes('Bago General Hospital') &&
        !!document.querySelector('#hospital-contact a[href="tel:052-21511"]') &&
        !document.querySelector('.u-hospital-references,[data-i18n="form.evidence.notice"]');
    })()`));
    check(`${name} tutorial starts at soft volume with attribution`,await evaluate(`document.querySelector('.u-video video').volume===.24 && [...document.links].some(a=>a.pathname==='/videos/CREDITS.txt')`));
    check(`${name} tutorial loads only on demand and includes four translated steps`,await evaluate('document.querySelector(".u-video video").preload==="none" && document.querySelectorAll(".u-transcript li").length===4 && [...document.querySelectorAll(".u-transcript li")].every(i=>i.textContent.trim() && !i.textContent.includes("??"))'));
    await evaluate('document.querySelector(".u-video").open=true;document.querySelector(".u-transcript").open=true');
    check(`${name} transcript opens without playing video`,await evaluate('document.querySelector(".u-video video").paused && document.querySelector(".u-transcript li").getClientRects().length>0'));
    check(`${name} tutorial MP4 is not fetched before playback`,await evaluate(`!performance.getEntriesByName(location.origin+'/videos/${topic}-portrait.mp4').length`));
    const video='document.querySelector(".u-video video")';
    await evaluate(`${video}.scrollIntoView({block:'center'});${video}.play()`);
    await until(`${video}.currentTime>0`);
    check(`${name} plays its own video with controls and two caption tracks`,await evaluate(`(()=>{
      const player=${video};
      return player.controls && player.videoWidth>0 && !player.paused && !player.muted
        && new URL(player.currentSrc).pathname==='/videos/${topic}-portrait.mp4'
        && player.textTracks.length===2 && ['my','en'].every(lang=>
          player.querySelector('track[kind=captions][srclang='+lang+']')?.getAttribute('src')==='/captions/${topic}-'+lang+'.vtt');
    })()`));
    await evaluate(`${video}.pause()`);
    check(`${name} tutorial pauses on demand`,await evaluate(`${video}.paused && ${video}.currentTime>0`));
    const pausedAt=await evaluate(`${video}.currentTime`);
    for(const lang of ['en','my']){
      await evaluate(`document.querySelector('[data-language=${lang}]').click()`);
      await until(`document.documentElement.lang==='${lang}' && [...${video}.textTracks].some(t=>t.language==='${lang}' && t.mode==='showing' && t.cues?.length)`);
      check(`${name} ${lang} captions load four cues and follow site language`,await evaluate(`(()=>{
        const tracks=[...${video}.textTracks].filter(t=>t.mode==='showing');
        return tracks.length===1 && tracks[0].language==='${lang}' && tracks[0].cues.length===4
          && [...tracks[0].cues].every(cue=>cue.text.trim().length>0);
      })()`));
    }
    await evaluate(`${video}.play()`);
    await until(`${video}.currentTime>${pausedAt}`);
    check(`${name} tutorial resumes`,await evaluate(`!${video}.paused`));
    await evaluate('document.querySelector(".u-video > summary").click()');
    await until(`${video}.paused`);
    check(`${name} closing the tutorial stops playback`,await evaluate(`!document.querySelector('.u-video').open && ${video}.paused`));
  }
  await go('user-empty','my');
  check('unknown blood type uses the requested Myanmar wording',await evaluate('document.querySelector(".u-blood-type strong").textContent === "မှတ်တမ်းမတင်ရသေးပါ"'));
  await evaluate('document.querySelector("[data-language=en]").click()');
  await until('document.querySelector(".u-blood-type strong").textContent==="Not recorded"');
  check('unknown type follows language switches',await evaluate('document.documentElement.lang==="en"'));
  await go('request-error');
  check('server validation restores the hospital step, contacts and active request tab',await evaluate(`!document.querySelector('[data-step="1"]').hidden && !!document.querySelector('#hospital option[data-phone]') && document.querySelector('.u-dock [aria-current=page]')?.pathname==='/user/request-blood'`));
  await go('request');await evaluate('document.querySelector("[data-next]").click()');
  check('required request fields retain helpful errors',await evaluate('document.querySelectorAll("[aria-invalid=true]").length>=2'));
  await evaluate(`(()=>{for(const [name,value] of Object.entries({contactPhone:'0900000012',region:'Synthetic region',medicalReason:'Synthetic browser reason',departmentOrOrganizationName:'Synthetic department',departmentContactPhone:'01-222222'})){const f=document.querySelector('[name="'+name+'"]');f.value=value;f.dispatchEvent(new Event('input',{bubbles:true}));}document.querySelector('[data-next]').click();})()`);
  await evaluate(`(()=>{for(const [name,value] of Object.entries({hospitalId:'12',bloodType:'O_POSITIVE',quantity:'2',neededDate:document.getElementById('neededDate').min,urgency:'HIGH'})){document.querySelector('[name="'+name+'"]').value=value;}document.querySelector('[data-next]').click();})()`);
  check('request review shows required data',await evaluate('!document.querySelectorAll("[data-step]")[2].hidden && document.querySelector("[data-review-output]").textContent.includes("Synthetic browser reason")'));
  check('request review separates department details and requester phone',await evaluate(`['Synthetic department','01-222222','0900000012'].every(value=>document.querySelector('[data-review-output]').textContent.includes(value))`));
  await evaluate('window.leaveAttempt=false;window.confirm=()=>{window.leaveAttempt=true;return false};document.querySelector("[data-bell]").click()');
  await until('!!document.querySelector("[data-preview-count]")');
  check('checking notifications keeps a dirty form without a leave prompt',await evaluate('!window.leaveAttempt && document.querySelector("#user-notifications").open && document.querySelector("[name=region]").value==="Synthetic region"'));
  await keypress('Escape');
  await until('!document.querySelector("#user-notifications").open');
  await evaluate('document.querySelectorAll("[data-review-edit]")[1].click()');check('review edit retains hospital and values',await evaluate('!document.querySelectorAll("[data-step]")[1].hidden && document.querySelector("[name=quantity]").value==="2"'));await evaluate('document.querySelector("[data-next]").click()');
  await evaluate('document.querySelector("[data-language=my]").click()');await until('document.documentElement.lang==="my"');
  check('language switch preserves review and input values',await evaluate('document.querySelector("[name=medicalReason]").value==="Synthetic browser reason" && !document.querySelectorAll("[data-step]")[2].hidden'));
  await evaluate('window.confirm=()=>false;document.querySelector(".rh-logo").click()');check('unfinished navigation can be cancelled',await evaluate('location.pathname==="/fixture/request"'));
  await evaluate('window.confirm=()=>true');await go('donation');
  await evaluate(`(()=>{for(const [name,value] of Object.entries({hospitalId:'12',preferredDate:document.querySelector('[name=preferredDate]').min,preferredTime:'09:30'}))document.querySelector('[name="'+name+'"]').value=value;document.querySelector('[data-next]').click();document.querySelector('[data-next]').click();})()`);
  check('donation checklist starts unchecked and blocks progress',await evaluate('!document.querySelectorAll("[data-step]")[1].hidden && document.querySelectorAll("[aria-invalid=true]").length===7'));
  await evaluate('document.querySelectorAll("[data-checklist]").forEach(i=>i.click());document.querySelector("[data-next]").click()');
  check('completed checklist reaches editable review',await evaluate('!document.querySelectorAll("[data-step]")[2].hidden && document.querySelector("[data-review-edit]")'));
  await evaluate('window.confirm=()=>true');await go('preferences','my');await evaluate('document.querySelector("[data-language=en]").click()');await until('document.documentElement.lang==="en"');
  check('site language does not change email preferences',await evaluate('document.querySelector("[name=language]").value==="en" && document.querySelector("[name=reminder]").checked && !document.querySelector("[name=urgent]").checked'));
  await cdp('Emulation.setDeviceMetricsOverride',{width:1440,height:1000,deviceScaleFactor:1,mobile:false});await go('user-dashboard');
  await evaluate('document.querySelector("[data-user-menu]").click()');
  check('icon rail retains accessible link and sign-out names',await evaluate('document.body.classList.contains("u-rail")') && (await accessibleName('.u-sidebar nav a')).length>0 && (await accessibleName('.u-logout button'))==='Sign out');
  await evaluate('document.querySelector("[data-user-menu]").click()');
  check('desktop sidebar can hide',await evaluate('document.body.classList.contains("u-sidebar-hidden") && document.querySelector(".u-sidebar").inert'));
  await evaluate('document.querySelector("[data-user-menu]").click()');
  check('desktop sidebar restores',await evaluate('!document.querySelector(".u-sidebar").inert && !document.body.classList.contains("u-rail")'));
  await until('document.querySelector("[data-care-scene]").dataset.ready === "true"');
  check('dashboard automatically renders Care Connection WebGL',await evaluate('document.querySelector("canvas").width>0'));
  await evaluate('document.querySelector("[data-motion-toggle]").click()');check('3D can pause',await evaluate('document.querySelector("[data-motion-toggle]").getAttribute("aria-pressed")==="true"'));
  await cdp('Emulation.setEmulatedMedia',{features:[{name:'prefers-reduced-motion',value:'reduce'}]});await go('user-dashboard');
  check('reduced motion leaves primary actions usable',await evaluate('document.querySelectorAll(".u-action").length===3 && getComputedStyle(document.querySelector(".u-reveal")).animationName==="none"'));
  await cdp('Emulation.setEmulatedMedia',{features:[]});
  await cdp('Network.setBlockedURLs',{urls:['https://*','*/notification-preview*']});await evaluate('document.querySelector("[data-bell]").click()');await until('document.querySelector("[data-notification-output]").textContent.includes("unavailable")');
  check('notification failure retains inbox and retry actions',await evaluate('document.querySelector("#user-notifications a").pathname==="/user/notifications" && !!document.querySelector("[data-notification-retry]")'));await evaluate('document.querySelector("#user-notifications").close()');
  await cdp('Network.setBlockedURLs',{urls:['https://*','*/three.module.js*']});await go('user-dashboard');
  check('3D failure retains poster and actions',await evaluate('document.querySelector(".u-scene img").naturalWidth>0 && document.querySelectorAll(".u-action").length===3'));
  await cdp('Network.setBlockedURLs',{urls:['https://*']});
  for(const name of ['user-short-name','user-long-name','user-empty','history-empty','inbox-empty','request-cancellation','donation-alternative-proposed','donation-check-failed','hospital-request-detail','hospital-donation-detail','hospital-inbox','hospital-preferences','admin-preferences']){
    await go(name,'my');check(`${name} handles edge state`,await evaluate('document.documentElement.scrollWidth<=innerWidth+1'));await screenshot(`${name}-my`);
    if(name==='history-empty')check('empty history offers translated start actions without redundant filters',await evaluate('!!document.querySelector(".u-history-start h2").innerText.trim() && document.querySelectorAll(".u-history-start a").length===2 && !document.querySelector("[data-history-search]")'));
    if(/^(hospital|admin)-/.test(name))check(`${name} keeps its own role navigation`,await evaluate('!!document.querySelector(".rh-header") && !document.querySelector(".rh-user,.u-topbar,.u-sidebar,.u-dock,[data-bell]")'));
  }
  await cdp('Emulation.setDeviceMetricsOverride',{width:720,height:550,deviceScaleFactor:1,mobile:false});await go('request','my');check('200 percent desktop reflow fits',await evaluate('document.documentElement.scrollWidth<=innerWidth+1'));
  await cdp('Emulation.setScriptExecutionDisabled',{value:true});await cdp('Page.navigate',{url:`${origin}/fixture/request?lang=my`});await pause(600);
  const noJs=await cdp('DOM.getDocument'),markup=await cdp('DOM.getOuterHTML',{nodeId:noJs.root.nodeId});check('no JavaScript retains all fields, navigation and submit',markup.outerHTML.includes('name="medicalReason"')&&!/fieldset[^>]*hidden/.test(markup.outerHTML)&&markup.outerHTML.includes('/user/notifications'));await screenshot('request-nojs');await cdp('Emulation.setScriptExecutionDisabled',{value:false});
  await cdp('Emulation.setDeviceMetricsOverride',{width:390,height:850,deviceScaleFactor:1,mobile:true});await cdp('Network.setCacheDisabled',{cacheDisabled:true});await cdp('Network.emulateNetworkConditions',{offline:false,latency:150,downloadThroughput:50*1024,uploadThroughput:50*1024});
  const began=Date.now();await go('request','my');check('slow connection keeps essential form usable',await evaluate('document.querySelector("[name=contactPhone]") && document.querySelector("[data-next]") && !document.querySelector("[data-next]").hidden'));
  metrics.slowForm={elapsedMs:Date.now()-began,throughputKiBps:50,latencyMs:150};
  await cdp('Network.emulateNetworkConditions',{offline:false,latency:0,downloadThroughput:-1,uploadThroughput:-1});
  check('no workflow POSTs were sent',posts===0);const errors=events.filter(e=>e.method==='Runtime.exceptionThrown');check('no uncaught browser exceptions',errors.length===0);
  await fs.writeFile(path.join(artifacts,'results.json'),JSON.stringify({scope:'Real Chrome + synthetic MVC/Thymeleaf output. No database or SMTP.',passed:true,checks,posts,metrics},null,2));console.log(`Browser checks passed: ${checks.length}`);
} catch(error){
  await fs.writeFile(path.join(artifacts,'results.json'),JSON.stringify({passed:false,checks,posts,metrics,error:error.message},null,2));
  console.error(error);process.exitCode=1;
} finally {if(ws)ws.close();browser.kill();server.close();}
