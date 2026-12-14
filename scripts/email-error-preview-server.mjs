// Serves the generated local email/error-page preview over loopback only.
import fs from 'node:fs/promises';
import http from 'node:http';
import path from 'node:path';

const root=process.cwd();
const preview=path.join(root,'target','email-error-preview');
const staticRoot=path.join(root,'src','main','resources','static');
const port=Number(process.env.REDHOPE_PREVIEW_PORT||18084);
const mime={'.html':'text/html; charset=utf-8','.json':'application/json; charset=utf-8','.css':'text/css; charset=utf-8','.svg':'image/svg+xml','.png':'image/png'};
const server=http.createServer(async(req,res)=>{
  try{
    const url=new URL(req.url,'http://127.0.0.1');
    if(req.method!=='GET'){res.writeHead(405).end();return;}
    const relative=url.pathname==='/'?'index.html':url.pathname.slice(1);
    let file;
    if(/^(index\.html|results\.json|(error-(403|404|500)|account-email|workflow-email)-(en|my)\.html)$/.test(relative))file=path.join(preview,relative);
    else if(/^screenshots\/[a-z0-9-]+\.png$/i.test(relative))file=path.join(preview,relative);
    else if(/^css\/error\.css$/.test(relative)||/^images\/brand\/mark\.svg$/.test(relative))file=path.join(staticRoot,relative);
    else{res.writeHead(404).end('Preview asset not found');return;}
    const body=await fs.readFile(file);
    res.writeHead(200,{'Content-Type':mime[path.extname(file)]||'application/octet-stream','Cache-Control':'no-store','X-Content-Type-Options':'nosniff'}).end(body);
  }catch{res.writeHead(404).end('Preview asset not found');}
});
server.listen(port,'127.0.0.1',()=>process.stdout.write(`Redhope preview available at http://127.0.0.1:${port}/\n`));
for(const signal of ['SIGINT','SIGTERM'])process.on(signal,()=>server.close(()=>process.exit(0)));
