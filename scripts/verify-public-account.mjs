// Run after BilingualExperienceTest. Serves its synthetic Thymeleaf output on loopback only.
// No database, SMTP, production services or real accounts are used by this browser check.
import http from 'node:http';
import fs from 'node:fs/promises';
import path from 'node:path';
import {spawn} from 'node:child_process';
import assert from 'node:assert/strict';

const root=process.cwd(), rendered=path.join(root,'target/t12-rendered');
const artifacts=path.join(root,'target/public-account-browser');
await fs.mkdir(artifacts,{recursive:true});
const staticRoot=path.join(root,'src/main/resources/static');
const checks=[];let posts=0;
const types={'.html':'text/html; charset=utf-8','.json':'application/json; charset=utf-8','.css':'text/css','.js':'text/javascript','.svg':'image/svg+xml','.jpg':'image/jpeg','.webp':'image/webp','.woff2':'font/woff2','.mp4':'video/mp4','.vtt':'text/vtt; charset=utf-8','.png':'image/png','.ico':'image/x-icon'};
const server=http.createServer(async(req,res)=>{
  try {
    const url=new URL(req.url,'http://127.0.0.1');
    if(req.method!=='GET'){posts++;res.writeHead(405);res.end();return;}
    let file;
    if(url.pathname==='/ui/language'){
      const lang=url.searchParams.get('lang')==='en'?'en':'my';
      res.setHeader('Set-Cookie',`redhope-language=${lang}; Path=/; HttpOnly; SameSite=Lax`);
      res.setHeader('Cache-Control','no-store');file=path.join(rendered,`labels-${lang}.json`);
    } else if(url.pathname==='/hospitals'||url.pathname==='/health-information'){
      const lang=/redhope-language=my/.test(req.headers.cookie||'')?'my':'en';
      const name=url.pathname==='/hospitals'?(url.searchParams.get('q')==='none'?'hospitals':'hospitals-filled'):'health-information';
      file=path.join(rendered,`${name}-${lang}.html`);
    } else if(url.pathname.startsWith('/fixture/')){
      const name=url.pathname.slice(9);if(!/^[a-z-]+$/.test(name))throw Error('Invalid fixture');
      const lang=url.searchParams.get('lang')==='my'?'my':'en';file=path.join(rendered,`${name}-${lang}.html`);
    } else {
      const allowed=/^\/(css|js|images|vendor|videos|captions)\/[a-zA-Z0-9_./-]+$/.test(url.pathname);
      if(!allowed||url.pathname.includes('..'))throw Error('Unknown route');
      file=path.join(staticRoot,url.pathname.slice(1));
    }
    const body=await fs.readFile(file);if(req.headers.range){const match=/bytes=(\d+)-(\d*)/.exec(req.headers.range);if(match){const start=Number(match[1]),end=match[2]?Math.min(Number(match[2]),body.length-1):body.length-1;res.writeHead(206,{'Content-Type':types[path.extname(file)]||'application/octet-stream','Accept-Ranges':'bytes','Content-Range':`bytes ${start}-${end}/${body.length}`,'Content-Length':end-start+1});res.end(body.subarray(start,end+1));return;}}res.setHeader('Content-Type',types[path.extname(file)]||'application/octet-stream');
    res.end(body);
  } catch {res.writeHead(404);res.end('Synthetic fixture not found');}
});
await new Promise(resolve=>server.listen(0,'127.0.0.1',resolve));
const origin=`http://127.0.0.1:${server.address().port}`;
const chromePath=process.env.REDHOPE_BROWSER||'C:/Program Files/Google/Chrome/Application/chrome.exe';
const profile=path.join(artifacts,`chrome-${Date.now()}`);
const browser=spawn(chromePath,['--headless=new','--no-first-run','--no-default-browser-check','--disable-background-networking','--enable-unsafe-swiftshader','--use-angle=swiftshader','--remote-debugging-port=0',`--user-data-dir=${profile}`,'about:blank'],{windowsHide:true,stdio:'ignore'});
const pause=ms=>new Promise(resolve=>setTimeout(resolve,ms));
let ws,id=0;const pending=new Map(),events=[];
try {
  let port;
  for(let i=0;i<100;i++){try{port=Number((await fs.readFile(path.join(profile,'DevToolsActivePort'),'utf8')).split('\n')[0]);break;}catch{await pause(100);}}
  assert(port,'Chrome did not start');
  const tabs=await (await fetch(`http://127.0.0.1:${port}/json/list`)).json();
  ws=new WebSocket(tabs.find(tab=>tab.type==='page').webSocketDebuggerUrl);
  await new Promise((resolve,reject)=>{ws.onopen=resolve;ws.onerror=reject;});
  ws.onmessage=event=>{const msg=JSON.parse(event.data);if(msg.id){const entry=pending.get(msg.id);if(entry){pending.delete(msg.id);msg.error?entry.reject(Error(msg.error.message)):entry.resolve(msg.result);}}else events.push(msg);};
  const cdp=(method,params={})=>new Promise((resolve,reject)=>{const call=++id;pending.set(call,{resolve,reject});ws.send(JSON.stringify({id:call,method,params}));});
  const evaluate=async expression=>{
    const result=await cdp('Runtime.evaluate',{expression,returnByValue:true,awaitPromise:true,userGesture:true});
    if(result.exceptionDetails)throw Error(result.exceptionDetails.text+' '+JSON.stringify(result.exceptionDetails.exception));
    return result.result.value;
  };
  const until=async expression=>{for(let i=0;i<300;i++){if(await evaluate(expression))return;await pause(50);}throw Error('Timed out: '+expression);};
  const go=async(name,lang='en')=>{await cdp('Page.navigate',{url:`${origin}/fixture/${name}?lang=${lang}`});await until(`location.pathname === '/fixture/${name}' && document.readyState === "complete" && document.documentElement.lang === '${lang}' && !!document.querySelector(".rh-header,.u-topbar")`);await until('!!window.redhopeText');await pause(100);};
  const check=(name,value)=>{assert(value,name);checks.push(name);console.log('PASS '+name);};
  const screenshot=async name=>{const shot=await cdp('Page.captureScreenshot',{format:'png',captureBeyondViewport:false});await fs.writeFile(path.join(artifacts,name+'.png'),Buffer.from(shot.data,'base64'));};
  await cdp('Page.enable');await cdp('Runtime.enable');await cdp('Network.enable');
  await cdp('Network.setBlockedURLs',{urls:['https://*']});
  const pages=['home','hospitals','hospitals-filled','facility','directory-policy','health-information','health-detail','announcements','urgent-needs','urgent-detail','login','signup','forgot-password','account-password','account-recovery','recovery-success','recovery-invalid','login-error','signup-error','forgot-sent','password-invalid'];
  // Layout/fallback matrix does not need hundreds of simultaneous software GPU contexts.
  // The actual automatic WebGL scene is exercised independently immediately afterwards.
  await cdp('Network.setBlockedURLs',{urls:['https://*','*/vendor/three/*']});
  for(const width of (process.argv.includes('--interactions-only')?[]:[320,360,390,768,1024,1440,1920])){
    await cdp('Emulation.setDeviceMetricsOverride',{width,height:width<768?900:1100,deviceScaleFactor:1,mobile:width<768});
    for(const lang of ['my','en'])for(const name of pages){
      await go(name,lang);
      const layout=await evaluate(`({width:innerWidth,scroll:document.documentElement.scrollWidth,headers:document.querySelectorAll('.p-header').length,main:!!document.getElementById('main-content'),missing:[...document.images].filter(i=>i.loading!=='lazy'&&(!i.complete||i.naturalWidth===0)).map(i=>i.src)})`);
      check(`${name} ${lang} ${width}px fits viewport`,layout.scroll<=width+1);
      check(`${name} ${lang} ${width}px one public shell`,layout.headers===1&&layout.main);
      check(`${name} ${lang} ${width}px visible images load`,layout.missing.length===0);
      if(['home','login','signup','hospitals-filled','health-information','urgent-detail'].includes(name)&&[390,1440].includes(width))await screenshot(`${name}-${lang}-${width}`);
    }
  }
  await cdp('Network.setBlockedURLs',{urls:['https://*']});
  await cdp('Emulation.setDeviceMetricsOverride',{width:390,height:844,deviceScaleFactor:1,mobile:true});
  await go('home');await until(`document.querySelector('[data-care-scene]').dataset.ready==='true'`);
  await until(`getComputedStyle(document.querySelector('[data-care-scene] canvas')).opacity==='1'`);
  check('initial automatic WebGL heart-ribbon scene renders',await evaluate(`document.querySelector('[data-care-scene] canvas').width>0 && getComputedStyle(document.querySelector('[data-care-scene] canvas')).opacity==='1'`));
  await evaluate(`document.querySelector('[data-motion-toggle]').click()`);
  check('continuous motion can be paused',await evaluate(`document.querySelector('[data-motion-toggle]').getAttribute('aria-pressed')==='true'`));
  await evaluate(`document.querySelector('[data-drawer-open]').click()`);
  check('phone sidebar opens with modal focus',await evaluate(`document.getElementById('public-drawer').open && document.getElementById('public-drawer').contains(document.activeElement)`));
  await pause(300);
  await cdp('Input.dispatchKeyEvent',{type:'keyDown',key:'Escape',code:'Escape',windowsVirtualKeyCode:27});await cdp('Input.dispatchKeyEvent',{type:'keyUp',key:'Escape',code:'Escape',windowsVirtualKeyCode:27});await pause(100);
  await until(`!document.getElementById('public-drawer').open && document.activeElement===document.querySelector('[data-drawer-open]')`);check('Escape closes drawer and restores focus',true);
  await evaluate(`document.querySelector('[data-drawer-open]').click();document.querySelector('.p-drawer nav a').focus()`);
  for(let i=0;i<12;i++)await cdp('Input.dispatchKeyEvent',{type:'keyDown',key:'Tab',code:'Tab',windowsVirtualKeyCode:9});
  check('keyboard tab remains within open sidebar',await evaluate(`document.getElementById('public-drawer').contains(document.activeElement)`));
  await evaluate(`document.querySelector('[data-drawer-close]').click()`);
  check('phone bottom dock is visible',await evaluate(`getComputedStyle(document.querySelector('.p-dock')).display==='flex'`));
  check('How to use appears in navbar and sidebar',await evaluate(`[...document.querySelectorAll('.p-nav a,.p-drawer nav a')].filter(a=>a.getAttribute('href')==='/#how-it-works').length===2`));
  check('visible hero omits Unsplash label',await evaluate(`!document.querySelector('.p-photo-note')&&!document.querySelector('.p-hero').innerText.includes('Unsplash')`));
  await evaluate(`document.querySelector('[data-guide-open]').click()`);
  check('health dialog opens escaped bilingual content with visible close button',await evaluate(`(()=>{const d=document.getElementById('health-dialog'),b=d.querySelector('[data-guide-close]'),r=b.getBoundingClientRect(),v=d.getBoundingClientRect();return d.open&&d.textContent.includes('Synthetic body <escaped>')&&!d.querySelector('escaped')&&r.top>=v.top&&r.right<=v.right&&d.contains(document.activeElement);})()`));
  await pause(300);
  await cdp('Input.dispatchKeyEvent',{type:'keyDown',key:'Escape',code:'Escape',windowsVirtualKeyCode:27});await cdp('Input.dispatchKeyEvent',{type:'keyUp',key:'Escape',code:'Escape',windowsVirtualKeyCode:27});await pause(100);
  await until(`!document.getElementById('health-dialog').open&&document.activeElement.matches('[data-guide-open]')`);check('health dialog Escape restores trigger focus',true);
  await evaluate(`document.querySelector('[data-guide-open]').click();document.querySelector('[data-guide-close]').click()`);
  check('health dialog cross closes',await evaluate(`!document.getElementById('health-dialog').open`));
  await evaluate(`document.querySelector('.p-hospital-strip').scrollIntoView();document.activeElement.blur()`);await pause(6000);
  check('hospital gallery slides automatically and has pause control',await evaluate(`document.querySelector('.p-hospital-strip').scrollLeft>0&&!!document.querySelector('[data-slide-pause]')`));
  await evaluate(`document.querySelector('[data-slide-pause]').click()`);await pause(700);await evaluate(`window.pausedSlide=document.querySelector('.p-hospital-strip').scrollLeft`);await pause(5100);
  const pausedGallery=await evaluate(`({pressed:document.querySelector('[data-slide-pause]').getAttribute('aria-pressed'),left:document.querySelector('.p-hospital-strip').scrollLeft,start:window.pausedSlide})`);console.log('Paused gallery '+JSON.stringify(pausedGallery));
  check('gallery pause stops automatic movement',pausedGallery.pressed==='true'&&Math.abs(pausedGallery.left-pausedGallery.start)<2);
  await evaluate(`document.querySelector('.p-finder input[name=q]').value='Y';document.querySelector('.p-finder input[name=q]').dispatchEvent(new Event('input',{bubbles:true}))`);
  await until(`!!document.querySelector('#home-finder-results .p-facility-card')`);
  check('home search displays results after a single typed character',await evaluate(`!document.getElementById('home-finder-results').hidden&&location.pathname==='/fixture/home'`));
  await evaluate(`window.realLiveFetch=fetch;window.fetch=(url,options)=>{if(String(url).includes('/hospitals'))return new Promise(resolve=>setTimeout(()=>window.realLiveFetch(url).then(resolve),String(url).includes('q=old')?650:20));return window.realLiveFetch(url,options);};var f=document.querySelector('.p-finder input[name=q]');f.value='old';f.dispatchEvent(new Event('input',{bubbles:true}));`);await pause(300);
  await evaluate(`var f=document.querySelector('.p-finder input[name=q]');f.value='none';f.dispatchEvent(new Event('input',{bubbles:true}));`);await pause(900);
  check('late live-search response cannot overwrite newer empty results',await evaluate(`!document.querySelector('#home-finder-results .p-facility-card')&&document.querySelector('.p-finder input[name=q]').value==='none'`));
  await evaluate(`window.fetch=(url,options)=>String(url).includes('/hospitals')?Promise.reject(new Error('Synthetic offline')):window.realLiveFetch(url,options);var f=document.querySelector('.p-finder input[name=q]');f.value='fail';f.dispatchEvent(new Event('input',{bubbles:true}));`);await pause(350);
  check('failed live search explains manual retry and keeps entered text',await evaluate(`document.querySelector('.p-finder [data-search-status]').textContent.includes('Use Search')&&document.querySelector('.p-finder input[name=q]').value==='fail'`));
  await evaluate(`window.fetch=window.realLiveFetch`);
  await evaluate(`document.querySelector('.p-finder input[name=q]').value='';document.querySelector('.p-finder input[name=q]').dispatchEvent(new Event('input',{bubbles:true}))`);await until(`document.getElementById('home-finder-results').hidden`);
  for(const topic of ['about','use','request','donate']){
    await evaluate(`document.querySelector('[data-video-topic="${topic}"]').click();document.querySelector('video').scrollIntoView();`);
    await pause(180);await evaluate(`document.querySelector('video').play()`);await until(`document.querySelector('video').currentTime>0`);
    check(`${topic} portrait video plays with two caption tracks`,await evaluate(`(()=>{const v=document.querySelector('video');return v.currentTime>0&&!v.error&&v.videoHeight===854&&v.querySelectorAll('track').length===2&&v.currentSrc.includes('-portrait.mp4');})()`));
    check(`${topic} video has audio at soft initial volume and matching topic design`,await evaluate(`(()=>{const v=document.querySelector('video');return (v.webkitAudioDecodedByteCount>0||v.captureStream().getAudioTracks().length>0)&&v.volume<=.25&&v.closest('.p-player').dataset.topic==='${topic}';})()`));
    await evaluate(`document.querySelector('video').pause()`);
  }
  await screenshot('video-phone');
  await go('signup');await evaluate(`document.getElementById('fullName').value='Synthetic Name';document.getElementById('email').value='synthetic@example.test';document.getElementById('password').value='SyntheticOnly123!';document.querySelector('[data-toggle-password]').click();document.querySelector('[data-language="my"]').click();`);await until(`document.documentElement.lang==='my'`);
  check('account labels contrast with form background',await evaluate(`(()=>{const label=document.querySelector('label[for=email]'),form=label.closest('form');return getComputedStyle(label).color==='rgb(255, 255, 255)'&&getComputedStyle(form).backgroundColor==='rgba(0, 0, 0, 0)';})()`));
  check('language switch retains account fields and password reveal',await evaluate(`document.getElementById('fullName').value==='Synthetic Name'&&document.getElementById('password').value==='SyntheticOnly123!'&&document.getElementById('password').type==='text'`));
  check('signup required fields have persistent labels',await evaluate(`[...document.querySelectorAll('input:not([type=hidden]),select')].every(f=>f.labels.length>0)`));
  const glass=await evaluate(`(()=>{const f=document.getElementById('email'),l=f.labels[0],c=getComputedStyle(f);return {color:c.color,background:c.backgroundImage,labelBottom:l.getBoundingClientRect().bottom,inputTop:f.getBoundingClientRect().top,lineHeight:c.lineHeight,fontSize:c.fontSize};})()`);console.log('Glass metrics '+JSON.stringify(glass));await screenshot('signup-glass-my');
  check('glass inputs show light text with clear label spacing in Myanmar',glass.color==='rgb(255, 255, 255)'&&glass.background.includes('gradient')&&glass.labelBottom<glass.inputTop&&parseFloat(glass.lineHeight)>=28);
  await evaluate(`document.querySelector('[data-toggle-password]').click()`);
  check('password can be concealed again',await evaluate(`document.getElementById('password').type==='password'`));
  await go('account-password');await evaluate(`document.getElementById('password').value='SyntheticOnly123!';document.querySelector('[data-language="my"]').click()`);await until(`document.documentElement.lang==='my'`);
  check('password change language retains new password and native new-password autocomplete',await evaluate(`document.getElementById('password').value==='SyntheticOnly123!'&&document.getElementById('password').autocomplete==='new-password'`));
  await cdp('Page.navigate',{url:`${origin}/fixture/account-recovery?lang=en#id=12&token=synthetic-only`});await until(`document.readyState==='complete' && location.pathname==='/fixture/account-recovery'`);await pause(100);
  check('recovery token moves to hidden field and hash is removed without submitting',await evaluate(`location.hash===''&&document.querySelector('input[name=token]').value==='synthetic-only'&&!document.body.innerText.includes('synthetic-only')`));
  await go('hospitals-filled');
  await evaluate(`document.querySelector('form[data-live-search] input[name=q]').value='M';document.querySelector('form[data-live-search] input[name=q]').dispatchEvent(new Event('input',{bubbles:true}))`);await until(`document.querySelector('[data-search-status]').textContent==='Results updated'`);
  check('directory live search updates without navigation or losing focused input',await evaluate(`document.querySelector('input[name=q]').value==='M'&&document.querySelector('#directory-results').textContent.includes('Synthetic <facility>')&&location.pathname==='/fixture/hospitals-filled'`));
  await go('health-information');await evaluate(`var f=document.querySelector('input[name=q]');f.focus();f.value='S';f.dispatchEvent(new Event('input',{bubbles:true}));`);await until(`document.querySelector('[data-search-status]').textContent==='Results updated'`);
  check('health live search retains focus and dialog works on refreshed cards',await evaluate(`(()=>{var f=document.querySelector('input[name=q]'),focused=document.activeElement===f;document.querySelector('[data-guide-open]').click();return focused&&document.getElementById('health-dialog').open;})()`));
  await screenshot('health-dialog-phone');await evaluate(`document.querySelector('[data-guide-close]').click()`);await go('hospitals-filled');
  check('phone filters expand',await evaluate(`(()=>{const d=document.querySelector('.p-filters');const closed=!d.open;d.querySelector('summary').click();return closed&&d.open;})()`));
  for(const scenario of ['denied','timeout','allow']){
    await evaluate(`window.fixtureLocationRequests=0;Object.defineProperty(navigator,'geolocation',{configurable:true,value:{getCurrentPosition(ok,fail){window.fixtureLocationRequests++;${scenario==='allow'?"ok({coords:{latitude:16.8,longitude:96.1}})":`fail({code:${scenario==='denied'?1:3}})`};}}});window.fixtureCoordinatesInUrl=location.href;`);
    check(`${scenario} location waits for user action`,await evaluate(`window.fixtureLocationRequests===0`));
    if(scenario==='allow')await evaluate(`window.originalFetch=fetch;window.fetch=(url,options)=>{if(url==='/api/public/hospitals/nearby'){window.nearbyRequest=options;return Promise.resolve({ok:true,json:()=>Promise.resolve([{id:12,name:'Synthetic <facility>',region:'Test region',township:'Test township',address:'Synthetic address',phone:'0900000012',mapUrl:'https://www.google.com/maps/search/?api=1&query=Synthetic',status:'PARTNER_SUSPENDED',verificationMethod:'DIRECT_FACILITY',verifiedAt:'2026-12-01T12:00:00',distanceKm:1.2}])});}return window.originalFetch(url,options);};`);
    await evaluate(`document.getElementById('use-device-location').click()`);await pause(100);
    check(`${scenario} location retains manual search`,await evaluate(`window.fixtureLocationRequests===1 && !!document.querySelector('input[name=q]') && location.href===window.fixtureCoordinatesInUrl`));
    if(scenario==='allow'){
      check('nearby uses POST with CSRF and correct suspended/direct-check metadata',await evaluate(`window.nearbyRequest.method==='POST'&&!!window.nearbyRequest.headers['X-CSRF-TOKEN']&&document.getElementById('nearby-results').textContent.includes('suspended')&&document.getElementById('nearby-results').textContent.includes('2026-12-01')&&document.getElementById('nearby-results').textContent.includes('Synthetic <facility>')&&!document.querySelector('#nearby-results facility')`));
      await evaluate(`window.fetch=window.originalFetch`);
    }else check(`${scenario} location explains fallback`,await evaluate(`document.getElementById('location-result').textContent.includes('Search by name')`));
  }
  await cdp('Emulation.setDeviceMetricsOverride',{width:1440,height:1000,deviceScaleFactor:1,mobile:false});await go('home');
  check('desktop navbar hides and returns',await evaluate(`(()=>{const b=document.querySelector('[data-nav-toggle]'),n=document.getElementById('public-navbar');b.click();const hidden=getComputedStyle(n).display==='none';b.click();return hidden&&getComputedStyle(n).display==='flex';})()`));
  await evaluate(`document.querySelector('[data-video-topic="request"]').click();document.querySelector('video').scrollIntoView();document.querySelector('video').play()`);await pause(200);
  check('desktop uses landscape video',await evaluate(`document.querySelector('video').videoWidth===960`));
  await evaluate(`document.querySelector('[data-language="my"]').click()`);await until(`document.documentElement.lang==='my'`);
  check('video captions follow Myanmar language',await evaluate(`[...document.querySelector('video').textTracks].some(t=>t.language==='my'&&t.mode==='showing')`));
  await screenshot('video-desktop');
  await cdp('Emulation.setEmulatedMedia',{features:[{name:'prefers-reduced-motion',value:'reduce'}]});await go('home');
  check('reduced motion keeps content and disables CSS movement',await evaluate(`getComputedStyle(document.querySelector('.p-reveal')).animationName==='none'&&!!document.querySelector('.rh-actions a')`));
  await evaluate(`document.querySelector('.p-hospital-strip').scrollIntoView()`);await pause(5200);
  check('reduced motion prevents automatic gallery scrolling',await evaluate(`document.querySelector('.p-hospital-strip').scrollLeft===0`));
  await cdp('Network.setBlockedURLs',{urls:['https://*','*/vendor/three/*']});await go('home');
  check('WebGL library failure retains poster and actions',await evaluate(`document.querySelector('.p-scene-poster').naturalWidth>0&&document.querySelector('[data-care-scene]').dataset.ready!=='true'&&!!document.querySelector('.rh-actions a')`));
  await cdp('Network.setBlockedURLs',{urls:['https://*']});
  await cdp('Emulation.setDeviceMetricsOverride',{width:720,height:900,deviceScaleFactor:1,mobile:false});await go('signup');
  check('200 percent desktop reflow keeps account form inside 720 CSS pixels',await evaluate(`document.documentElement.scrollWidth<=720&&document.querySelector('.p-auth-card').getBoundingClientRect().right<=720`));
  await cdp('Page.addScriptToEvaluateOnNewDocument',{source:`window.publicLcp=0;window.publicCls=0;new PerformanceObserver(list=>{for(const entry of list.getEntries())window.publicLcp=entry.startTime;}).observe({type:'largest-contentful-paint',buffered:true});new PerformanceObserver(list=>{for(const entry of list.getEntries())if(!entry.hadRecentInput)window.publicCls+=entry.value;}).observe({type:'layout-shift',buffered:true});`});
  await cdp('Emulation.setDeviceMetricsOverride',{width:390,height:844,deviceScaleFactor:1,mobile:true});
  await cdp('Emulation.setEmulatedMedia',{features:[]});await cdp('Network.clearBrowserCache');await cdp('Network.setCacheDisabled',{cacheDisabled:true});await cdp('Network.emulateNetworkConditions',{offline:false,latency:150,downloadThroughput:50000,uploadThroughput:20000});await cdp('Emulation.setCPUThrottlingRate',{rate:4});
  const start=Date.now();await go('home');
  const documentReady=Date.now()-start;await until(`document.querySelector('[data-care-scene]').dataset.ready==='true'`);
  const perf=await evaluate(`({navigation:performance.getEntriesByType('navigation')[0].duration,transfer:performance.getEntriesByType('resource').reduce((a,r)=>a+r.transferSize,0),lcp:window.publicLcp||null,cls:window.publicCls,actions:document.querySelector('.rh-actions').getBoundingClientRect().top,resources:performance.getEntriesByType('resource').map(r=>({path:new URL(r.name).pathname,transfer:r.transferSize,duration:r.duration}))})`);
  perf.documentReady=documentReady;perf.sceneReady=Date.now()-start;
  checks.push(`400kbps/150ms/4xCPU synthetic homepage: document ${documentReady}ms, scene ${perf.sceneReady}ms, resource transfer ${perf.transfer} bytes, LCP ${perf.lcp}ms, CLS ${perf.cls}`);
  await fs.writeFile(path.join(artifacts,'performance.json'),JSON.stringify(perf,null,2));
  await cdp('Network.emulateNetworkConditions',{offline:false,latency:0,downloadThroughput:-1,uploadThroughput:-1});await cdp('Emulation.setCPUThrottlingRate',{rate:1});
  await cdp('Emulation.setScriptExecutionDisabled',{value:true});await cdp('Page.navigate',{url:`${origin}/fixture/home?lang=my`});await pause(700);
  const dom=await cdp('DOM.getDocument'),markup=await cdp('DOM.getOuterHTML',{nodeId:dom.root.nodeId});
  check('no-JS home retains navigation, fallback graphic and task links',markup.outerHTML.includes('care-connection.svg')&&markup.outerHTML.includes('/user/donate-blood')&&markup.outerHTML.includes('p-nav'));
  await screenshot('home-nojs-my');await cdp('Emulation.setScriptExecutionDisabled',{value:false});
  for(const name of ['user-dashboard','hospital-dashboard','admin-dashboard']){await go(name);check(`${name} keeps private shell`,await evaluate(`!document.querySelector('.p-header')&&!document.querySelector('link[href="/css/public-experience.css"]')`));}
  check('browser made no real workflow POSTs',posts===0);
  const exceptions=events.filter(e=>e.method==='Runtime.exceptionThrown');check('no uncaught browser exceptions',exceptions.length===0);
  await fs.writeFile(path.join(artifacts,'results.json'),JSON.stringify({scope:'Real Thymeleaf synthetic MVC render, Chrome/SwiftShader, no DB/SMTP',passed:true,checks,posts},null,2));console.log(`Browser checks passed: ${checks.length}`);
}catch(error){await fs.writeFile(path.join(artifacts,'results.json'),JSON.stringify({passed:false,checks,error:error.message},null,2));console.error(error);process.exitCode=1;}
finally{if(ws)ws.close();browser.kill();server.close();}
