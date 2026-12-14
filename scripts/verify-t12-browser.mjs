// Run after BilingualExperienceTest. Serves its synthetic Thymeleaf output on loopback only.
// No database, SMTP, production services or real accounts are used by this browser check.
import http from 'node:http';
import fs from 'node:fs/promises';
import path from 'node:path';
import {spawn} from 'node:child_process';
import assert from 'node:assert/strict';

const root=process.cwd(), rendered=path.join(root,'target/t12-rendered');
const artifacts=path.join(root,'target/t12-browser');
await fs.mkdir(artifacts,{recursive:true});
const staticRoot=path.join(root,'src/main/resources/static');
const checks=[];let posts=0;
const types={'.html':'text/html; charset=utf-8','.json':'application/json; charset=utf-8','.css':'text/css','.js':'text/javascript','.svg':'image/svg+xml','.jpg':'image/jpeg','.webp':'image/webp','.woff2':'font/woff2'};
const server=http.createServer(async(req,res)=>{
  try {
    const url=new URL(req.url,'http://127.0.0.1');
    if(req.method!=='GET'){posts++;res.writeHead(405);res.end();return;}
    let file;
    if(url.pathname==='/ui/language'){
      const lang=url.searchParams.get('lang')==='en'?'en':'my';
      res.setHeader('Set-Cookie',`redhope-language=${lang}; Path=/; HttpOnly; SameSite=Lax`);
      res.setHeader('Cache-Control','no-store');file=path.join(rendered,`labels-${lang}.json`);
    } else if(url.pathname.startsWith('/fixture/')){
      const name=url.pathname.slice(9);if(!/^[a-z-]+$/.test(name))throw Error('Invalid fixture');
      const lang=url.searchParams.get('lang')==='my'?'my':'en';file=path.join(rendered,`${name}-${lang}.html`);
    } else {
      const allowed=/^\/(css|js|images|vendor|videos|captions)\/[a-zA-Z0-9_./-]+$/.test(url.pathname);
      if(!allowed||url.pathname.includes('..'))throw Error('Unknown route');
      file=path.join(staticRoot,url.pathname.slice(1));
    }
    const body=await fs.readFile(file);res.setHeader('Content-Type',types[path.extname(file)]||'application/octet-stream');
    res.end(body);
  } catch {res.writeHead(404);res.end('Synthetic fixture not found');}
});
await new Promise(resolve=>server.listen(0,'127.0.0.1',resolve));
const origin=`http://127.0.0.1:${server.address().port}`;
const chromePath=process.env.REDHOPE_BROWSER||'C:/Program Files/Google/Chrome/Application/chrome.exe';
const profile=path.join(artifacts,`chrome-${Date.now()}`);
const browser=spawn(chromePath,['--headless=new','--no-first-run','--no-default-browser-check','--disable-background-networking','--disable-gpu','--remote-debugging-port=0',`--user-data-dir=${profile}`,'about:blank'],{windowsHide:true,stdio:'ignore'});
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
  const until=async expression=>{for(let i=0;i<100;i++){if(await evaluate(expression))return;await pause(50);}throw Error('Timed out: '+expression);};
  const go=async(name,lang='en')=>{await cdp('Page.navigate',{url:`${origin}/fixture/${name}?lang=${lang}`});await until(`location.pathname === '/fixture/${name}' && document.readyState === "complete" && document.documentElement.lang === '${lang}' && !!document.querySelector(".rh-header")`);await until('!!window.redhopeText');await pause(100);};
  const check=(name,value)=>{assert(value,name);checks.push(name);console.log('PASS '+name);};
  const screenshot=async name=>{const shot=await cdp('Page.captureScreenshot',{format:'png',captureBeyondViewport:false});await fs.writeFile(path.join(artifacts,name+'.png'),Buffer.from(shot.data,'base64'));};
  await cdp('Page.enable');await cdp('Runtime.enable');await cdp('Network.enable');
  await cdp('Network.setBlockedURLs',{urls:['https://*']});
  for(const width of [360,390,1440]){
    await cdp('Emulation.setDeviceMetricsOverride',{width,height:width<600?844:1000,deviceScaleFactor:1,mobile:width<600});
    for(const lang of ['my','en']){
      for(const name of ['home','login','signup','request','donation','hospitals','health-information','health-detail','history','request-detail','donation-detail','user-dashboard','hospital-dashboard','admin-dashboard']){
        await go(name,lang);
        const layout=await evaluate('({width:innerWidth,scroll:document.documentElement.scrollWidth,missing:[...document.images].filter(i=>i.loading!=="lazy"&&(!i.complete||i.naturalWidth===0)).length})');
        check(`${name} ${lang} ${width}px fits viewport`,layout.scroll<=width+1);
        check(`${name} ${lang} ${width}px local images load`,layout.missing===0);
      }
    }
    if(width===360){await go('home','my');await screenshot('home-my-360');await go('hospital-dashboard','my');await screenshot('hospital-my-360');}
  }
  await cdp('Emulation.setDeviceMetricsOverride',{width:390,height:844,deviceScaleFactor:1,mobile:true});
  await go('request');
  check('all required workflow controls have accessible labels',await evaluate('[...document.querySelectorAll("[data-step-form] input:not([type=hidden]),[data-step-form] select,[data-step-form] textarea")].every(field=>field.labels.length>0)'));
  await evaluate('document.querySelector("[data-next]").click()');
  check('request invalid fields keep step and expose helpful errors',await evaluate('!document.querySelectorAll("[data-step]")[0].hidden && document.querySelectorAll("[aria-invalid=true]").length >= 2 && document.querySelector("[data-client-summary]").textContent.includes("Please check")'));
  await evaluate(`(()=>{for(const [id,value] of Object.entries({contactPhone:'0900000012',region:'Synthetic region',medicalReason:'Synthetic <reason>'})){const field=document.getElementById(id);field.value=value;field.dispatchEvent(new Event('input',{bubbles:true}));}document.querySelector('[data-next]').click();})()`);
  check('request advances to hospital step',await evaluate('!document.querySelectorAll("[data-step]")[1].hidden'));
  check('Enter on an incomplete step cannot submit',await evaluate('(()=>{const event=new Event("submit",{bubbles:true,cancelable:true});document.querySelector("[data-step-form]").dispatchEvent(event);return event.defaultPrevented && !document.querySelectorAll("[data-step]")[1].hidden;})()'));
  await evaluate(`document.querySelector('[data-language="my"]').click()`);
  await until('document.documentElement.lang === "my"');
  check('language switch preserves entries and step',await evaluate('document.getElementById("medicalReason").value === "Synthetic <reason>" && !document.querySelectorAll("[data-step]")[1].hidden'));
  await evaluate(`(()=>{const values={hospitalId:'12',bloodType:'O_POSITIVE',quantity:'2',neededDate:new Date(Date.now()+86400000).toISOString().slice(0,10)};for(const [name,value] of Object.entries(values)){const field=document.querySelector('[name="'+name+'"]');field.value=value;field.dispatchEvent(new Event('input',{bubbles:true}));}document.querySelector('[data-next]').click();})()`);
  check('request review escapes and retains details',await evaluate('!document.querySelectorAll("[data-step]")[2].hidden && document.querySelector("[data-review-output]").textContent.includes("Synthetic <reason>") && !document.querySelector("[data-review-output] reason")'));
  await evaluate('document.querySelector("[data-final]").click()');
  check('review acknowledgement required',await evaluate('document.querySelector("[data-review-ack]").getAttribute("aria-invalid") === "true"'));
  await evaluate('document.querySelector("[data-back]").click()');
  check('Back preserves hospital and quantity',await evaluate('document.querySelector("[name=hospitalId]").value === "12" && document.getElementById("quantity").value === "2"'));
  await evaluate(`document.querySelector('[data-language="en"]').click()`);await until('document.documentElement.lang === "en"');
  await evaluate('document.querySelector("[data-next]").click()');await screenshot('request-review-en-390');
  await evaluate(`document.querySelector('[data-review-ack]').click();document.querySelector('[name=quantity]').value='3';document.querySelector('[name=quantity]').dispatchEvent(new Event('input',{bubbles:true}));`);
  check('editing invalidates review acknowledgement',await evaluate('!document.querySelector("[data-review-ack]").checked'));
  await evaluate(`window.leaveChecks=0;window.confirm=()=>{window.leaveChecks++;return false;};document.querySelector('.rh-logo').click();`);
  check('unfinished navigation warns and can be cancelled',await evaluate('window.leaveChecks === 1 && location.pathname.includes("request")'));
  check('browser unload warns on unfinished changes',await evaluate('(()=>{const event=new Event("beforeunload",{cancelable:true});window.dispatchEvent(event);return event.defaultPrevented;})()'));
  await evaluate('window.confirm=()=>true;document.querySelector("form").addEventListener("submit",event=>event.preventDefault());document.querySelector("[data-review-ack]").click();document.querySelector("[data-final]").click()');
  check('valid reviewed request reaches submit with sending status',await evaluate('document.querySelector("[data-final]").disabled && document.querySelector("[data-submit-status]").textContent.includes("Sending")'));
  await go('donation','my');
  await evaluate(`(()=>{for(const [name,value] of Object.entries({hospitalId:'12',preferredDate:document.getElementById('preferredDate').min,preferredTime:'09:30'})){document.querySelector('[name="'+name+'"]').value=value;}document.querySelector('[data-next]').click();document.querySelector('[data-next]').click();})()`);
  check('donation checklist blocks unchecked answers',await evaluate('!document.querySelectorAll("[data-step]")[1].hidden && document.querySelectorAll("[aria-invalid=true]").length === 7'));
  await evaluate(`document.querySelectorAll('[data-checklist]').forEach(box=>box.click());document.querySelector('[data-next]').click();`);
  check('donation checklist leads to review without medical clearance claim',await evaluate('!document.querySelectorAll("[data-step]")[2].hidden && document.querySelector("[data-checklist-ack]").checked && document.querySelector("[data-review-output]").textContent.includes("09:30")'));
  await evaluate(`document.querySelector('[data-language="en"]').click()`);await until('document.documentElement.lang === "en"');
  check('donation review switches language with values intact',await evaluate('document.querySelector("[data-review-output]").textContent.includes("Preferred time") && document.querySelector("[name=preferredTime]").value === "09:30"'));
  await screenshot('donation-review-en-390');
  // Complete the synthetic form event to suppress navigation prompts during the remaining checks.
  await evaluate('document.querySelector("form").addEventListener("submit",event=>event.preventDefault());document.querySelector("[data-review-ack]").click();document.querySelector("[data-final]").click()');
  await cdp('Emulation.setEmulatedMedia',{features:[{name:'prefers-reduced-motion',value:'reduce'}]});
  await go('home');
  check('reduced motion disables decorative animation',await evaluate('getComputedStyle(document.querySelector(".p-reveal")).animationName === "none"'));
  check('phone viewport uses the small responsive photograph',await evaluate('document.querySelector("picture img").currentSrc.includes("care-480.webp")'));
  await go('health-detail','my');
  await evaluate(`document.querySelector('[data-language="en"]').click()`);await until('document.documentElement.lang === "en"');
  check('stored article versions follow selected language',await evaluate('getComputedStyle(document.querySelector("[data-content-lang=my]")).display === "none" && getComputedStyle(document.querySelector("[data-content-lang=en]")).display !== "none"'));
  await cdp('Network.emulateNetworkConditions',{offline:false,latency:150,downloadThroughput:50000,uploadThroughput:20000});
  await cdp('Network.setCacheDisabled',{cacheDisabled:true});
  const began=Date.now();await go('home','my');
  check('slow connection keeps primary actions and local photo usable',await evaluate('!!document.querySelector(".rh-actions a.secondary") && document.querySelector("picture img").naturalWidth>0'));
  checks.push(`slow homepage loaded in ${Date.now()-began}ms at 50KB/s + 150ms latency (synthetic fixtures)`);
  await cdp('Network.emulateNetworkConditions',{offline:false,latency:0,downloadThroughput:-1,uploadThroughput:-1});
  await cdp('Emulation.setScriptExecutionDisabled',{value:true});
  await cdp('Page.navigate',{url:`${origin}/fixture/request?lang=my`});await pause(800);
  const noJs=await cdp('DOM.getDocument');const markup=await cdp('DOM.getOuterHTML',{nodeId:noJs.root.nodeId});
  check('without JavaScript all steps and final acknowledgement remain available',markup.outerHTML.includes('data-review-ack')&&!/fieldset[^>]*hidden/.test(markup.outerHTML));
  await screenshot('request-nojs-my-390');
  await cdp('Emulation.setScriptExecutionDisabled',{value:false});
  await cdp('Network.setBlockedURLs',{urls:['https://*','*/ui/language*']});
  await go('request','en');
  await evaluate('document.querySelector("[data-next]").click()');
  check('failed label fetch retains readable validation',await evaluate('document.querySelector("[data-client-summary]").textContent.includes("Please check") && !document.querySelector("[data-client-summary]").textContent.includes("form.required.error")'));
  check('browser checks sent no workflow POSTs',posts===0);
  const errors=events.filter(e=>e.method==='Runtime.exceptionThrown');check('no uncaught browser exceptions',errors.length===0);
  await fs.writeFile(path.join(artifacts,'results.json'),JSON.stringify({scope:'Synthetic Thymeleaf MVC fixtures, real Chrome, no DB or SMTP',checks,posts,passed:true},null,2));
  console.log(`Browser checks passed: ${checks.length}`);
} catch(error){
  await fs.writeFile(path.join(artifacts,'results.json'),JSON.stringify({passed:false,checks,error:error.message},null,2));
  console.error(error);process.exitCode=1;
} finally {if(ws)ws.close();browser.kill();server.close();}
