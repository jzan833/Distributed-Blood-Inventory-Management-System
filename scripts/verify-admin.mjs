// Run after BilingualExperienceTest. Serves its synthetic Thymeleaf output on loopback only.
// No database, SMTP, production services or real accounts are used by this browser check.
import http from 'node:http';
import fs from 'node:fs/promises';
import path from 'node:path';
import {spawn} from 'node:child_process';
import assert from 'node:assert/strict';

const root=process.cwd(), rendered=path.resolve(process.env.ADMIN_FIXTURES || 'target/t12-rendered');
const artifacts=path.join(root,'target/admin-browser');
await fs.mkdir(artifacts,{recursive:true});
const staticRoot=path.join(root,'src/main/resources/static');
const checks=[];let posts=0;
const types={'.html':'text/html; charset=utf-8','.json':'application/json; charset=utf-8','.css':'text/css','.js':'text/javascript','.svg':'image/svg+xml','.jpg':'image/jpeg','.webp':'image/webp','.woff2':'font/woff2'};
const server=http.createServer(async(req,res)=>{
  try {
    const url=new URL(req.url,'http://127.0.0.1');
    if(req.method!=='GET'){posts++;res.writeHead(405);res.end();return;}
    let file;
    const pages = new Map([
      ['/hospital/dashboard','hospital-dashboard'], ['/admin/dashboard','admin-dashboard'],
      ['/hospital/requests','ops-requests'], ['/hospital/donations','ops-donations'],
      ['/admin/hospitals','ops-hospitals'], ['/admin/users','ops-users'],
      ['/hospital/inventory','ops-stock'],
      ['/hospital/urgent-needs','ops-urgent'],
      ['/hospital/urgent-needs/new','ops-new'],
      ['/admin/directory','ops-directory'],
      ['/admin/directory/new','ops-facility'],
      ['/admin/public-content','ops-content'],
      ['/admin/public-content/new','ops-article'],
      ['/admin/notification-deliveries','ops-mail'],
      ['/admin/reports','ops-reports'], ['/admin/activity','ops-history'], ['/admin/support','admin-support'], ['/hospital/support','hospital-support'],
      ['/admin/inventory-adjustments','ops-audit'],
      ['/admin/hospitals/12/location','ops-location'],
      ['/hospital/notifications','hospital-inbox'],
      ['/hospital/notification-settings','hospital-preferences'],
      ['/admin/notification-settings','admin-preferences'],
      ['/hospital/requests/50','hospital-request-detail'], ['/hospital/donations/51','hospital-donation-detail']
    ]);
    if (pages.has(url.pathname)) url.pathname='/fixture/'+pages.get(url.pathname);
    if (url.pathname === '/') {
      res.setHeader('Content-Type','text/html; charset=utf-8');
      res.end('<h1>Redhope · Read-only preview</h1><p><a href="/hospital/dashboard">Hospital Admin</a></p><p><a href="/admin/dashboard">Super Admin</a></p>');
      return;
    }
    if(url.pathname==='/ui/language'){
      const lang=url.searchParams.get('lang')==='en'?'en':'my';
      res.setHeader('Set-Cookie',`redhope-language=${lang}; Path=/; HttpOnly; SameSite=Lax`);
      res.setHeader('Cache-Control','no-store');file=path.join(rendered,`labels-${lang}.json`);
    } else if(url.pathname.startsWith('/fixture/')){
      const name=url.pathname.slice(9);if(![...pages.values()].includes(name))throw Error('Invalid fixture');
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
await new Promise(resolve=>server.listen(process.argv.includes('--preview') ? 18086 : 0,'127.0.0.1',resolve));
const origin=`http://127.0.0.1:${server.address().port}`;
if (process.argv.includes('--preview')) {
  console.log(origin);
  await new Promise(() => {});
}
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
  const go=async(name,lang='en')=>{await cdp('Page.navigate',{url:`${origin}/fixture/${name}?lang=${lang}`});await until(`location.pathname === '/fixture/${name}' && document.readyState === "complete" && document.documentElement.lang === '${lang}' && !!document.querySelector(".rh-header")`);await until('!!window.redhopeText');await pause(40);};
  const check=(name,value)=>{assert(value,name);checks.push(name);console.log('PASS '+name);};
  const screenshot=async name=>{const shot=await cdp('Page.captureScreenshot',{format:'png',captureBeyondViewport:false});await fs.writeFile(path.join(artifacts,name+'.png'),Buffer.from(shot.data,'base64'));};
  await cdp('Page.enable');await cdp('Runtime.enable');await cdp('Network.enable');
  await cdp('Network.setBlockedURLs',{urls:['https://*']});
  for (const width of [320,360,390,768,1024,1440]) {
    await cdp('Emulation.setDeviceMetricsOverride',{width,height:900,deviceScaleFactor:1,mobile:width<600});
    for (const lang of ['my','en']) {
      for (const name of ['hospital-dashboard','admin-dashboard','ops-requests','ops-donations','ops-hospitals','ops-users','ops-stock','ops-urgent','ops-new','ops-directory','ops-facility','ops-content','ops-article','ops-mail','ops-audit','ops-history','ops-reports','admin-support','hospital-support','ops-location','hospital-inbox','hospital-preferences','admin-preferences','hospital-request-detail','hospital-donation-detail']) {
        await go(name,lang);
        const label = name+' '+lang+' '+width;
        check(label+' fits',await evaluate('document.documentElement.scrollWidth <= innerWidth + 1 && !!document.querySelector("#ops-nav [aria-current=page]")'));
        if (width < 960) {
          await evaluate('document.querySelector(".ops-toggle").click()');
          check(label+' navigation focus',await evaluate('document.activeElement.closest("#ops-nav") !== null'));
          await cdp('Input.dispatchKeyEvent',{type:'keyDown',key:'Escape',code:'Escape'});
          check(label+' focus restored',await evaluate('document.querySelector("#ops-nav").hidden && document.activeElement.matches(".ops-toggle")'));
        }
        if (lang==='en' && width===1440 && name.includes('dashboard')) await screenshot(name);
      }
    }
  }
  await go('ops-hospitals');
  check('draft contact and bilingual address',await evaluate(`(() => {
    const form=document.querySelector('#addHospitalForm');
    for(const [key,value] of Object.entries({name:'Example <Clinic>',nameMy:'ဆေးရုံ',address:'1 Street',township:'Example',region:'East',contactPhone:'+95 1234'}))
      form.elements.namedItem(key).value=value;
    form.dispatchEvent(new Event('input'));
    const card=form.querySelector('.ops-preview');
    return card.querySelector('[lang=my] h4').textContent==='ဆေးရုံ' &&
      card.querySelector('[lang=en] h4').textContent==='Example <Clinic>' &&
      card.querySelector('[data-call]').href==='tel:+951234' &&
      new URL(card.querySelector('[data-map]').href).searchParams.get('query')==='Example <Clinic>, 1 Street, Example, East';
  })()`));
  await cdp('Emulation.setEmulatedMedia',{features:[{name:'prefers-reduced-motion',value:'reduce'}]});
  for (const page of ['hospital-dashboard','admin-dashboard']) {
    await go(page);
    await evaluate('document.body.style.zoom="200%"');
    await pause(200);
    check(page+' CSS zoom reflow',await evaluate('document.documentElement.scrollWidth<=innerWidth+1'));
    check(page+' reduced motion',await evaluate('matchMedia("(prefers-reduced-motion: reduce)").matches && !document.getAnimations().some(a=>a.playState==="running")'));
    const tree=await cdp('Accessibility.getFullAXTree');
    check(page+' accessible heading and table', ['heading','table'].every(role=>tree.nodes.some(n=>n.role?.value===role && !n.ignored)));
  }
  await go('ops-requests');
  await evaluate('document.querySelector("[data-language=my]").click()');
  await until('document.documentElement.lang === "my"');
  check('filters retained', await evaluate('document.querySelector("select[name=type]").value==="A_POSITIVE"'));
  check('browser checks sent no workflow POSTs',posts===0);
  const errors=events.filter(e=>e.method==='Runtime.exceptionThrown');check('no uncaught browser exceptions',errors.length===0);
  await fs.writeFile(path.join(artifacts,'results.json'),JSON.stringify({scope:'Synthetic Thymeleaf MVC fixtures, real Chrome, no DB or SMTP',checks,posts,passed:true},null,2));
  console.log(`Browser checks passed: ${checks.length}`);
} catch(error){
  await fs.writeFile(path.join(artifacts,'results.json'),JSON.stringify({passed:false,checks,error:error.message},null,2));
  console.error(error);process.exitCode=1;
} finally {if(ws)ws.close();browser.kill();server.close();}
