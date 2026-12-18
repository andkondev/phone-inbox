'use strict';
const $ = id => document.getElementById(id);
const lost = 'Could not confirm a save. Check the folder before retrying. Keep the PC awake and allow local Wi-Fi in both VPNs.';
const incoming = location.hash.slice(1);
history.replaceState(null,'','/');
async function check(code) {
  $('retry').hidden = true;
  $('message').textContent = '';
  try {
    if(code) {
      const res = await fetch('/pair',{method:'POST',headers:{'X-Inbox':'1','X-Pair':code},signal:AbortSignal.timeout(12000)});
      if(!res.ok) $('message').textContent=(await res.json()).message;
    }
    const response=await fetch('/status',{signal:AbortSignal.timeout(12000)});
    if(!response.ok) throw Error();
    const {paired}=await response.json();
    $('state').textContent=paired?'Paired':'Not paired';
    $('state').className=paired?'ok':'';
    $('pairing').hidden=paired;
    $('send').hidden=!paired;
    if (code && !paired && !$('message').textContent) $('message').textContent='Allow cookies for this page, then pair again.';
  } catch {
    $('state').textContent='Offline';
    $('state').className='';
    $('message').textContent='Cannot reach the PC. Check home Wi-Fi and VPN local network access.';
    $('retry').hidden=false;
  }
}
document.querySelector('form').onsubmit=e=>{
  e.preventDefault();
  const code=$('code').value.replace(/\s/g,'');
  if(!/^\d{12}$/.test(code)) return $('message').textContent='Enter all 12 digits.';
  $('code').value=''; check(code);
};
$('retry').onclick=()=>check();
$('choose').onclick=()=>$('files').click();
function upload(file,bar,detail){
  return new Promise(resolve=>{
    const xhr=new XMLHttpRequest();
    xhr.open('POST','/upload');
    xhr.timeout=6*60*60*1000+15000;
    xhr.setRequestHeader('X-Inbox','1');
    xhr.setRequestHeader('X-Name',encodeURIComponent(file.name));
    xhr.upload.onprogress=e=>{if(e.lengthComputable && e.total){
      bar.value=e.loaded/e.total;
      detail.textContent=e.loaded===e.total?'Saving…':'Sending · '+Math.floor(bar.value*100)+'%';
    }};
    xhr.responseType='json';
    xhr.onloadend=()=>resolve({status:xhr.status,...xhr.response});
    xhr.send(file);
  });
}
$('files').onchange=async e=>{
  const files=Array.from(e.target.files);
  e.target.value='';
  if(!files.length)return;
  $('choose').disabled=true;
  $('results').replaceChildren();
  const summary=$('summary');
  summary.hidden=false;
  let saved=0, failed=0, unpaired=false, offline=false;
  for(const [i,file] of files.entries()){
    summary.textContent='Sending '+(i+1)+' of '+files.length+' · Keep this page open';
    const row=document.createElement('li'),detail=document.createElement('span'),bar=document.createElement('progress');
    row.textContent=file.name;
    row.append(detail,bar); $('results').append(row);
    detail.textContent='Sending…';
    let result;
    if(file.size>10_000_000_000) result={message:'Choose a file up to 10 GB.'};
    else if(unpaired || offline) result={message:'Not sent. Reconnect and select this file again.'};
    else try { result=await upload(file,bar,detail); } catch { result={status:0}; }
    bar.remove();
    if(result.status===201 && result.saved){
      saved++; row.className='good';
      detail.textContent=result.saved===file.name?'✓ Saved':'✓ Saved as '+result.saved;
    } else {
      failed++; row.className='bad'; detail.textContent=result.message || lost;
      if(result.status===401) unpaired=true;
      if(result.status===0) offline=true;
    }
  }
  summary.textContent=saved+' of '+files.length+' saved'+(failed?' · '+failed+' unconfirmed':'');
  $('choose').disabled=false;
  if(unpaired || offline) check();
};
check(/^\d{12}$/.test(incoming)?incoming:null);
