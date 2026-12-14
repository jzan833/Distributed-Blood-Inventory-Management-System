import {chromium} from '../target/t15-tools/node_modules/playwright-core/index.mjs';
import assert from 'node:assert/strict';
import http from 'node:http';
const [, , port, sender] = process.argv;
const password = process.env.T15_FIXTURE;
delete process.env.T15_FIXTURE;
assert(password && /^\d+$/.test(port) && /^\d+$/.test(sender));
const base = 'http://127.0.0.1:' + port;
let step = 'Chrome';
async function workflows() {
  const browser = await chromium.launch({channel:'chrome',headless:true});
  try {
    async function signIn(name,role) {
      step = 'login '+role;
      const p = await browser.newPage({baseURL:base});
      p.setDefaultTimeout(8000);
      await p.route('**/*',r=>new URL(r.request().url()).origin===base?r.continue():r.abort());
      p.on('dialog',d=>d.accept());
      if(name==='member'){
        await p.goto('/signup');
        for (const [field,value] of Object.entries({fullName:'Synthetic member',email:'member@example.test',phone:'0900000012',city:'Example',password}))
          await p.locator('#'+field).fill(value);
        await submit(p,'form[action="/signup"]');
        assert.equal(new URL(p.url()).pathname,'/login');
      }
      await p.goto('/login');
      await p.fill('[name=email]',name+'@example.test');
      await p.fill('[name=password]',password);
      await submit(p,'form[action="/login"]');
      assert.equal(new URL(p.url()).pathname,'/'+role+'/dashboard');
      return p;
    }
    async function submit(p,selector,button='button:not([type=button])') {
      const [response] = await Promise.all([p.waitForNavigation({waitUntil:'domcontentloaded'}),p.locator(selector).locator(button).first().click()]);
      assert.equal(response.status(),200);
    }
    const root = await signIn('operator','admin');
    const user = await signIn('member','user');
    const a = await signIn('site1','hospital');
    const b = await signIn('site2','hospital');
    step='support open';
    await user.goto('/user/support');
    await user.selectOption('#topic','WEBSITE');
    await submit(user,'form:has(#topic)');
    const ticket = new URL(user.url()).pathname.split('/').pop();
    assert.match(ticket,/^\d+$/);
    step='support reply';
    await root.goto('/admin/support/'+ticket);
    await root.fill('#answer','Synthetic reply');
    await submit(root,'form:has(#answer)');
    await user.reload();
    assert((await user.locator('body').innerText()).includes('Synthetic reply'));
    await user.selectOption('#answer','NEED_HELP');
    await submit(user,'form:has(#answer)');
    console.log('T15 support passed');
    step='transfer request';
    const path='/hospital/transfers';
    await b.goto(path);
    await b.selectOption('[name=sender]',sender);
    await b.selectOption('[name=type]','O_POSITIVE');
    await b.fill('[name=units]','2');
    await submit(b,'form:has([name=sender])');
    await a.goto(path);
    const action = await a.locator('form:has(button[value=APPROVE])').first().getAttribute('action');
    const id=action.split('/').pop();
    for(const [page,operation] of [[a,'APPROVE'],[a,'SHIP'],[b,'RECEIVE']]){
      step='transfer '+operation;
      const form='form[action="'+action+'"]';
      if(page===b){await b.reload();await b.locator(form+' [name=quantity]').fill('2');}
      await submit(page,form,'button[value='+operation+']');
    }
    console.log('T15 transfer passed');
    step='report filters';
    await root.goto('/admin/reports');
    await root.selectOption('[name=kind]','TRANSFERS');
    await root.selectOption('[name=siteId]',sender);
    await submit(root,'form.ops-filter');
    const rows=root.locator('tbody tr');
    assert.equal(await rows.count(),25);
    assert.equal(await rows.first().locator('td').first().innerText(),id);
    await root.locator('a[href*="page=1"]').click();
    assert.equal(await rows.count(),1);
    assert.equal(new URL(root.url()).searchParams.get('siteId'),sender);
    console.log('T15 report filter and pagination passed');
    step='hospital suspension';
    await root.goto('/admin/hospitals');
    const suspend='form[action="/admin/hospitals/'+sender+'/suspend"]';
    await root.locator(suspend+' [name=reason]').fill('Synthetic review');
    await submit(root,suspend,'button[type=submit]');
    assert.equal((await a.goto(path)).status(),403);
    assert.equal((await a.goto('/hospital/requests')).status(),200);
    step='user suspension';
    await root.goto('/admin/users?email=member%40example.test');
    const ban='form[action$="/ban"]';
    await root.locator(ban+' [name=reason]').fill('Synthetic review');
    await submit(root,ban,'button[type=submit]');
    assert.equal((await user.goto('/user/dashboard')).status(),401);
    console.log('T15 active session restrictions passed');
  } finally { await browser.close(); }
}

async function load(){
  const paths=['/','/hospitals','/urgent-needs','/login'];
  const agents=Array.from({length:300},()=>new http.Agent({keepAlive:true,maxSockets:1}));
  function request(path,agent){
    return new Promise(resolve=>{
      const start=performance.now();
      const done=ok=>resolve({path,ok,ms:performance.now()-start});
      const req=http.get(base+path,{agent,timeout:20000},res=>{
        let size=0;
        res.on('data',chunk=>size+=chunk.length);
        res.on('end',()=>done(res.statusCode===200 && size>500));
        res.on('error',()=>done(false));
      });
      req.on('timeout',()=>req.destroy());
      req.on('error',()=>done(false));
    });
  }
  try {
    // Warm the JVM equally for each page. Measured rounds still use 300 simultaneous clients.
    for (let n=0;n<8;n++) {
      const warm=await Promise.all(agents.slice(0,32).map((a,i)=>request(paths[i%4],a)));
      assert(warm.every(r=>r.ok));
    }
    const results=[];
    for(let round=0;round<4;round++)
      results.push(...await Promise.all(agents.map((agent,i)=>request(paths[(i+round)%4],agent))));
    for (const path of [...paths,'all']){
      const sample=results.filter(x=>path==='all'||path===x.path).sort((a,b)=>a.ms-b.ms);
      const p95=sample[Math.ceil(.95*sample.length)-1].ms;
      const errors=sample.filter(x=>!x.ok).length;
      console.log('T15 load',path,sample.length,'p95ms',Math.ceil(p95),'errors',errors,'within3s',sample.filter(x=>x.ok&&x.ms<=3000).length);
      if (errors || p95>3000) process.exitCode=1;
    }
  } finally {agents.forEach(agent=>agent.destroy());}
}
try {await load();}catch {console.log('T15 load failed');process.exitCode=1;}
try {await workflows();}catch(e){
  console.log('T15 failed',step,e.name,e.code==='ERR_ASSERTION'&&typeof e.actual==='number'?e.actual:'');
  process.exitCode=1;
}
