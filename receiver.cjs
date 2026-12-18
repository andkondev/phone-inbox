'use strict';
const fs = require('node:fs'), path = require('node:path'), os = require('node:os');
const https = require('node:https'), net = require('node:net'), crypto = require('node:crypto');
const {spawn} = require('node:child_process');
process.chdir(__dirname);
const cfg = require('./config.json');
const {ip, port, inbox} = cfg;
const host = ip + ':' + port, origin = 'https://' + host;
const subnet = ip.slice(0, ip.lastIndexOf('.') + 1);
const limit = 10_000_000_000;
let reserved = 0;
const digest = data => crypto.createHash('sha256').update(data).digest('hex');
const page = fs.readFileSync('index.html');
const assets = new Map([['/', ['text/html; charset=utf-8', page]], ['/client.js',['text/javascript',fs.readFileSync('client.js')]], ['/icon.png',['image/png', fs.readFileSync('icon.png')]]]);
let networkTime = 0, active = 0, monitor, status = 'Checking home Wi-Fi', closing = false;
const attempts = new Map();
function home() {
  const age = Date.now() - networkTime;
  return age >= 0 && age < 9500 && os.networkInterfaces()[cfg.adapter]?.some(
    a => a.mac === cfg.mac && a.address === ip && a.netmask === '255.255.255.0');
}
function validFolder() {
  const stat = fs.lstatSync(inbox);
  if (!stat.isDirectory() || stat.isSymbolicLink() ||
      fs.realpathSync.native(inbox).toLowerCase() !== inbox.toLowerCase())
    throw Error('Check the Downloads folder');
}
function authorized(req) {
  const id = /(?:^|; *)__Host-inbox=([a-f0-9]{64})(?:;|$)/.exec(req.headers.cookie || '')?.[1];
  if (!id) return false;
  try { return Number(fs.readFileSync(path.join('devices',digest(id)), 'ascii')) > Date.now(); }
  catch { return false; }
}
function pair(req,res,reply) {
  const peer = req.socket.remoteAddress;
  const minute = Math.floor(Date.now()/60000);
  const count = attempts.get(peer);
  if (count?.minute === minute && count.n >= 6) return reply(429,'Wait a minute before trying another code.');
  attempts.set(peer,{minute,n:count?.minute===minute ? count.n+1 : 1});
  const code = req.headers['x-pair'];
  let ticket;
  try { ticket = JSON.parse(fs.readFileSync('ticket.json','utf8')); } catch {}
  if (!/^\d{12}$/.test(code || '') || !ticket || ticket.until <= Date.now() || digest(code) !== ticket.hash)
    return reply(403,'Invalid, used or expired code. Open Pair Phone on the PC for a new one.');
  fs.unlinkSync('ticket.json');
  const id = crypto.randomBytes(32).toString('hex');
  fs.writeFileSync(path.join('devices',digest(id)),String(Date.now()+34560000000),{flag:'wx'});
  res.setHeader('Set-Cookie','__Host-inbox='+id+'; Max-Age=34560000; Path=/; Secure; HttpOnly; SameSite=Strict');
  reply(200,'Paired');
}
function validName(name) {
  if (!name || name.length>240 || /^ |[ .]$|[<>:"/\\|?*\x00-\x1f\x7f\u202a-\u202e\u2066-\u2069]/.test(name)) return false;
  return !/^(?:con|prn|aux|nul|clock\$|conin\$|conout\$|com[0-9\u00b9\u00b2\u00b3]|lpt[0-9\u00b9\u00b2\u00b3]) *(?:\.|$)/i.test(name);
}
async function receive(req,name,length,reply) {
  validFolder();
  const disk=fs.statfsSync(inbox);
  if(disk.bavail*disk.bsize < length+reserved+1024**3)
    return reply(507,'Not enough space on the PC. Leave 1 GB free after the transfer.');
  const tmp=path.join(inbox,'.phone-inbox-'+crypto.randomUUID()+'.part');
  const ext=path.extname(name);
  const stem=name.substring(0,name.length-ext.length);
  active++; reserved+=length;
  let created=false;
  try {
    const fd=await fs.promises.open(tmp,'wx');
    created=true;
    try {
      // IncomingMessage is an async iterable. Await each write without buffering a whole video.
      let received=0;
      for await (const part of req) {
        received+=part.length;
        if(received>length) return reply(413,'Transfer exceeded its declared size.');
        await fd.writeFile(part);
      }
      if(received!==length || !req.complete) return reply(400,'Transfer interrupted. Try again.');
      await fd.sync();
    } finally { await fd.close(); }
    if(!home() || !authorized(req)) return reply(403,'Check home Wi-Fi and pairing.');
    validFolder();
    // Preserve the payload and use Windows download metadata for non-media files.
    if(process.platform==='win32' && !/^\.(?:jpe?g|jfif|heic|heif|png|gif|webp|avif|mp4|mov|mkv|webm|m4v|mp3|wav|flac|m4a)$/i.test(ext))
      fs.writeFileSync(tmp+':Zone.Identifier','[ZoneTransfer]\r\nZoneId=3\r\n');
    for(let i=0;i<10000;i++){
      const saved=i ? stem+' ('+i+')'+ext : name;
      try { fs.linkSync(tmp,path.join(inbox,saved)); }
      catch(e){ if(e.code==='EEXIST') continue; throw e; }
      return reply(201,'Saved',{saved});
    }
    return reply(409,'Too many copies of this file. Rename it and try again.');
  } finally {
    active--; reserved-=length;
    if(created) await fs.promises.unlink(tmp);
  }
}
async function handle(req,res) {
  const reply=(code,message,extra={})=>{
    res.writeHead(code,{'Content-Type':'application/json; charset=utf-8',Connection:'close'});
    res.end(JSON.stringify({message,...extra}));
  };
  try {
    res.setHeader('Cache-Control','no-store');
    res.setHeader('Content-Security-Policy',"default-src 'none'; script-src 'self'; style-src 'unsafe-inline'; img-src 'self'; connect-src 'self'; base-uri 'none'; frame-ancestors 'none'; form-action 'none'");
    res.setHeader('Referrer-Policy','no-referrer');
    res.setHeader('X-Content-Type-Options','nosniff');
    const h=req.headers;
    if(!home() || h.host!==host || (h.origin && h.origin!==origin)) return reply(403,'Use the home Wi-Fi address.');
    if(req.method==='GET'){
      if(req.url==='/status') return reply(200,'Ready',{paired:authorized(req)});
      const asset=assets.get(req.url);
      if(!asset) return reply(404,'Not found');
      res.writeHead(200,{'Content-Type':asset[0]}); return res.end(asset[1]);
    }
    if(req.method!=='POST' || h.origin!==origin || h['x-inbox']!=='1') return reply(403,'Open Phone Inbox again.');
    if(req.url==='/pair' && !h['transfer-encoding'] && !Number(h['content-length'] || 0)) return pair(req,res,reply);
    if(req.url!=='/upload') return reply(404,'Not found');
    if(!authorized(req)) return reply(401,'Pair this device again on the PC.');
    const length=Number(h['content-length']);
    if(!Number.isSafeInteger(length) || length<0 || length>limit || h['transfer-encoding'])
      return reply(413,'Choose a file up to 10 GB.');
    let name;
    try { name=decodeURIComponent(h['x-name'] || ''); } catch { name=''; }
    if(!validName(name)) return reply(400,'Rename this file using a shorter, Windows-compatible name and try again.');
    if(active>=3) return reply(503,'The PC is busy. Try again shortly.');
    await receive(req,name,length,reply);
  } catch {
    if(!res.headersSent && !res.destroyed) reply(500,'Could not save on the PC. Check the Downloads folder and free space.');
  }
}
const server=https.createServer({key:fs.readFileSync('key.pem'),cert:fs.readFileSync('cert.pem'),
  minVersion:'TLSv1.2',handshakeTimeout:8000,requestTimeout:6*60*60*1000,headersTimeout:10000},handle);
server.maxConnections=24;
server.setTimeout(90000,s=>s.destroy());
const sockets=new Set();
server.on('connection',s=>{
  if(!s.remoteAddress?.startsWith(subnet) || !home()) return s.destroy();
  sockets.add(s); s.on('close',()=>sockets.delete(s));
});
server.on('error',e=>{status='Cannot listen on '+host+' ('+e.code+')';});
server.on('listening',()=>{status='Ready';});
function watch() {
  monitor=spawn(path.join(process.env.SystemRoot,'System32/cscript.exe'),
    ['//B','//Nologo','home.js',cfg.adapter,cfg.network,cfg.gateway,cfg.router],
    {windowsHide:true,stdio:['pipe','pipe','ignore']});
  let sent=0;
  const poll=()=>{
    if(sent) {
      if(Date.now()-sent>9000) monitor.kill();
      return;
    }
    sent=Date.now();
    monitor.stdin.write('check\n');
  };
  monitor.stdin.on('error',()=>{networkTime=0;});
  require('node:readline').createInterface({input:monitor.stdout}).on('line',line=>{
    networkTime=line==='home'?sent:0;
    sent=0;
    tick();
  });
  const timer=setInterval(poll,4000);
  poll();
  monitor.on('error',()=>{networkTime=0;});
  monitor.on('close',()=>{clearInterval(timer);networkTime=0;if(!closing)setTimeout(watch,10000);});
}
function tick(){
  if(fs.existsSync('stop')){
    closing=true; monitor?.kill(); fs.rmSync('status.json',{force:true}); process.exit();
  }
  if(!home()){
    if(server.listening) server.close();
    for(const s of sockets) s.destroy();
    status='Waiting for private home Wi-Fi at '+ip;
  } else if(!server.listening) server.listen(port,ip);
  try { fs.writeFileSync('status.json',JSON.stringify({pid:process.pid,status,time:Date.now()})); } catch {}
}
const lock=net.createServer(s=>s.destroy());
lock.on('error',()=>process.exit(1));
lock.listen('\\\\.\\pipe\\PhoneInbox-'+digest(__dirname).slice(0,20),()=>{
  watch(); setInterval(tick,2000);
});
