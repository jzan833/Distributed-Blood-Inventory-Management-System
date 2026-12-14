// Renders the real generated email/error templates in local Chrome.
// The fixtures are synthetic, the server binds to loopback and SMTP is not used.
import assert from 'node:assert/strict';
import fs from 'node:fs/promises';
import http from 'node:http';
import path from 'node:path';
import {spawn} from 'node:child_process';

const root=process.cwd();
const preview=path.join(root,'target','email-error-preview');
const screenshots=path.join(preview,'screenshots');
const staticRoot=path.join(root,'src','main','resources','static');
const chromePath=process.env.REDHOPE_BROWSER||'C:/Program Files/Google/Chrome/Application/chrome.exe';
await fs.mkdir(screenshots,{recursive:true});
await fs.access(chromePath);

const mime={'.html':'text/html; charset=utf-8','.css':'text/css; charset=utf-8','.svg':'image/svg+xml'};
const server=http.createServer(async(req,res)=>{
  try{
    const url=new URL(req.url,'http://127.0.0.1');
    if(req.method!=='GET'){res.writeHead(405).end();return;}
    const relative=url.pathname==='/'?'index.html':url.pathname.slice(1);
    let file;
    if(/^(index\.html|(error-(403|404|500)|account-email|workflow-email)-(en|my)\.html)$/.test(relative)) file=path.join(preview,relative);
    else if(/^css\/error\.css$/.test(relative)||/^images\/brand\/mark\.svg$/.test(relative)) file=path.join(staticRoot,relative);
    else {res.writeHead(404).end('Preview asset not found');return;}
    const body=await fs.readFile(file);
    res.writeHead(200,{'Content-Type':mime[path.extname(file)]||'application/octet-stream','Cache-Control':'no-store','X-Content-Type-Options':'nosniff'}).end(body);
  }catch{res.writeHead(404).end('Preview asset not found');}
});
await new Promise(resolve=>server.listen(0,'127.0.0.1',resolve));
const origin=`http://127.0.0.1:${server.address().port}`;
const profile=path.join(screenshots,`chrome-${Date.now()}`);
const browser=spawn(chromePath,['--headless=new','--no-first-run','--no-default-browser-check','--disable-background-networking','--disable-gpu','--remote-debugging-port=0',`--user-data-dir=${profile}`,'about:blank'],{windowsHide:true,stdio:'ignore'});
const wait=ms=>new Promise(resolve=>setTimeout(resolve,ms));
let ws;const pending=new Map();let nextId=0;const events=[];const checks=[];
const record=(name,condition)=>{assert.ok(condition,name);checks.push(name);};
try{
  let port;
  for(let i=0;i<120;i++){
    try{port=Number((await fs.readFile(path.join(profile,'DevToolsActivePort'),'utf8')).split('\n')[0]);break;}
    catch{await wait(100);}
  }
  assert.ok(port,'Chrome did not start');
  const tabs=await(await fetch(`http://127.0.0.1:${port}/json/list`)).json();
  ws=new WebSocket(tabs.find(tab=>tab.type==='page').webSocketDebuggerUrl);
  await new Promise((resolve,reject)=>{ws.onopen=resolve;ws.onerror=reject;});
  ws.onmessage=event=>{const message=JSON.parse(event.data);if(message.id){const call=pending.get(message.id);if(call){pending.delete(message.id);message.error?call.reject(new Error(message.error.message)):call.resolve(message.result);}}else events.push(message);};
  const cdp=(method,params={})=>new Promise((resolve,reject)=>{const id=++nextId;pending.set(id,{resolve,reject});ws.send(JSON.stringify({id,method,params}));});
  const evaluate=async expression=>{const result=await cdp('Runtime.evaluate',{expression,returnByValue:true,awaitPromise:true});if(result.exceptionDetails)throw new Error(result.exceptionDetails.text);return result.result.value;};
  const until=async expression=>{for(let i=0;i<100;i++){if(await evaluate(expression))return;await wait(50);}throw new Error(`Timed out waiting for ${expression}`);};
  const open=async file=>{await cdp('Page.navigate',{url:`${origin}/${file}`});await until(`document.readyState === 'complete' && location.pathname === '/${file}'`);await until('[...document.images].every(image=>image.complete)');};
  const screenshot=async name=>{const image=await cdp('Page.captureScreenshot',{format:'png',captureBeyondViewport:false});await fs.writeFile(path.join(screenshots,name+'.png'),Buffer.from(image.data,'base64'));};
  await cdp('Page.enable');await cdp('Runtime.enable');await cdp('Network.enable');await cdp('Network.setBlockedURLs',{urls:['https://*']});

  for(const width of [360,390,1440]){
    await cdp('Emulation.setDeviceMetricsOverride',{width,height:width<600?844:1000,deviceScaleFactor:1,mobile:width<600});
    await open('index.html');
    record(`preview index fits ${width}px viewport`,await evaluate('document.documentElement.scrollWidth <= innerWidth + 1'));
    record(`preview index has all 10 bilingual sample links`,await evaluate('document.querySelectorAll("a").length === 10'));
    for(const language of ['en','my']){
      for(const code of ['403','404','500']){
        const file=`error-${code}-${language}.html`;await open(file);
        const state=await evaluate('({width:document.documentElement.scrollWidth,body:document.body.scrollWidth,heading:document.querySelectorAll("h1").length,mark:[...document.images].filter(i=>i.naturalWidth>0).length,login:!!document.querySelector("a[href=\\\"/login\\\"]")})');
        record(`${code} ${language} fits ${width}px viewport`,state.width<=width+1&&state.body<=width+1);
        record(`${code} ${language} branded heading and logo render`,state.heading===1&&state.mark===2);
        record(`${code} ${language} login action visibility`,state.login===(code!=='500'));
        if(width===390&&code==='403'&&language==='my')await screenshot('403-my-mobile');
        if(width===390&&code==='404'&&language==='en')await screenshot('404-en-mobile');
        if(width===1440&&code==='500'&&language==='en')await screenshot('500-en-desktop');
      }
      for(const kind of ['account','workflow']){
        const file=`${kind}-email-${language}.html`;await open(file);
        const state=await evaluate('({width:document.documentElement.scrollWidth,heading:document.querySelector("h1")?.textContent.trim(),brand:[...document.images].filter(i=>i.naturalWidth>0).length,action:document.querySelector("a[style*=background-color]")?.textContent.trim(),settings:[...document.querySelectorAll("a")].some(a=>a.href.includes("notification-settings"))})');
        record(`${kind} email ${language} fits ${width}px viewport`,state.width<=width+1);
        record(`${kind} email ${language} loads logo`,state.brand===1);
        record(`${kind} email ${language} has subject and action`,Boolean(state.heading&&state.action));
        if(kind==='workflow')record(`workflow email ${language} includes preferences link`,state.settings===(language==='en'||language==='my'));
        if(width===390&&language==='my')await screenshot(`${kind}-email-my-mobile`);
        if(width===1440&&language==='en')await screenshot(`${kind}-email-en-desktop`);
      }
    }
  }
  const errors=events.filter(event=>event.method==='Runtime.exceptionThrown');
  record('browser run has no uncaught JavaScript exceptions',errors.length===0);
  const report={scope:'Generated synthetic Thymeleaf email and error templates, local Chrome, network blocked, no database or SMTP',browser:'Chrome headless',viewports:[360,390,1440],checks,passed:true};
  await fs.writeFile(path.join(preview,'results.json'),JSON.stringify(report,null,2));
  console.log(`Browser checks passed: ${checks.length}`);
}catch(error){
  const report={scope:'Generated synthetic Thymeleaf email and error templates, local Chrome, no database or SMTP',checks,error:error.message,passed:false};
  await fs.writeFile(path.join(preview,'results.json'),JSON.stringify(report,null,2));
  console.error(error);process.exitCode=1;
}finally{if(ws)ws.close();browser.kill();server.close();}
