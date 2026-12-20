/* SOS Queda: detecção de queda de moto e pedido de socorro.
   Usado pela página do módulo (sos.html) e pelo planejador (index.html), que liga a proteção durante a viagem.

   Dois motores com a mesma interface:
   - App Android (window.RCNative com sosConfig): o serviço nativo detecta a queda com a tela desligada,
     liga sozinho para o 1º contato, manda os SMS, deixa o 192 discado, toca a sirene e pisca a lanterna.
   - Navegador: detecta só com a página aberta; ligação e SMS abrem com um toque (tel: / sms:).

   Dados (ficha médica, contatos, ajustes, histórico) ficam só no aparelho: localStorage "sosq"
   e, no app Android, também na área privada do app. Nada vai para servidor. */
(function(){
"use strict";
if(window.SOSQ)return;
const KEY="sosq";
const N=(window.RCNative&&typeof window.RCNative.sosConfig==="function")?window.RCNative:null;

const DEF={
  auto:true,secs:20,sens:"media",speed:20,
  callFam:true,sms:true,sirene:true,lanterna:true,lockMed:true,motoboy:false,voz:true,
  msg:"Sofri uma possível queda de moto. Minha localização: {link} . Se eu não atender, chame o SAMU 192.",
  falseMsg:"Estou bem, foi alarme falso do SOS Queda. Pode desconsiderar a mensagem anterior.",
  emerg:"192",emergNum:"",emergName:"",
  med:{nome:"",sangue:"",alergias:"",doencas:"",remedios:"",plano:"",obs:""},
  contacts:[],hist:[],onb:false,jornada:null
};
const clone=o=>JSON.parse(JSON.stringify(o));
function load(){
  let s={};try{s=JSON.parse(localStorage.getItem(KEY)||"{}")||{}}catch(e){}
  const o=Object.assign(clone(DEF),s);o.med=Object.assign(clone(DEF.med),s.med||{});
  if(!Array.isArray(o.contacts))o.contacts=[];if(!Array.isArray(o.hist))o.hist=[];
  o.secs=Math.min(60,Math.max(10,+o.secs||20));o.speed=Math.min(60,Math.max(5,+o.speed||20));
  if(!["baixa","media","alta"].includes(o.sens))o.sens="media";
  return o;
}
let S=load();
const HIST_MAX=50;

/* ---------- utilidades ---------- */
const esc=s=>String(s??"").replace(/[&<>"']/g,c=>({"&":"&amp;","<":"&lt;",">":"&gt;",'"':"&quot;","'":"&#39;"}[c]));
const pad=n=>String(n).padStart(2,"0");
function stamp(ms){const d=new Date(ms||Date.now());return pad(d.getDate())+"/"+pad(d.getMonth()+1)+" "+pad(d.getHours())+":"+pad(d.getMinutes())}
/* Telefone para discagem: (92) 99999-0101 vira +5592999990101. Números com 0 ou + na frente ficam como estão. */
function dialable(t){
  let s=String(t||"").trim();const plus=s.startsWith("+");s=s.replace(/\D/g,"");
  if(!s)return "";
  if(plus)return "+"+s;
  if(s.startsWith("0"))return s;
  if(s.length===10||s.length===11)return "+55"+s;
  return s;
}
function mapLink(p){return p?"https://maps.google.com/?q="+p.lat.toFixed(5)+","+p.lon.toFixed(5):""}
function smsText(p){const l=mapLink(p)||"(localização indisponível no momento)";return S.msg.includes("{link}")?S.msg.split("{link}").join(l):S.msg+" "+l}

/* Número de emergência que fica discado depois da queda (padrão: 192 SAMU). */
const EMERG={"192":"SAMU","190":"Polícia","191":"PRF","193":"Bombeiros"};
/* Serviço de emergência: o Android só deixa discado, esperando um toque. Outro número: o app Android liga sozinho. */
function isEmergency(n){const d=String(n||"").replace(/\D/g,"");return d.length<=3||/^(190|191|192|193|194|197|198|199|100|112|911)$/.test(d)}
function emerg(){
  if(S.emerg==="outro"){const n=dialable(S.emergNum)||String(S.emergNum||"").replace(/[^\d+]/g,"");
    if(n)return {num:n,show:S.emergNum,name:S.emergName||"número escolhido",auto:!isEmergency(n)}}
  const k=EMERG[S.emerg]?S.emerg:"192";return {num:k,show:k,name:EMERG[k],auto:false};
}
const subs=[];
function emit(ev,d){subs.forEach(f=>{try{f(ev,d||{})}catch(e){setTimeout(()=>{throw e})}})}

function save(){
  try{localStorage.setItem(KEY,JSON.stringify(S))}catch(e){}
  if(N){try{N.sosConfig(JSON.stringify(nativeCfg()))}catch(e){}}
  emit("config");
}
function nativeCfg(){
  const em=emerg();
  return {emergNum:em.num,emergName:em.name,emergShow:em.show,emergAuto:em.auto,secs:S.secs,sens:S.sens,speed:S.speed,callFam:S.callFam,sms:S.sms,sirene:S.sirene,lanterna:S.lanterna,lockMed:S.lockMed,voz:S.voz,
    msg:S.msg,falseMsg:S.falseMsg,med:S.med,contacts:S.contacts.map(c=>({n:c.n,t:dialable(c.t)})).filter(c=>c.t)};
}
function addHist(t,x,at){S.hist.unshift({d:stamp(at),at:at||Date.now(),t,x});S.hist.length=Math.min(S.hist.length,HIST_MAX);save()}

/* Sensibilidade: pico de aceleração (em g) que conta como impacto. */
const IMPACT_G={baixa:5,media:3.6,alta:2.6};
const STILL_TOL={baixa:1.2,media:1.6,alta:2.0}; /* variação máxima (m/s²) para "sem movimento" */

/* =====================================================================
   Motor do navegador
   ===================================================================== */
function WebEngine(){
  const st={sources:new Set(),status:"off",speed:null,lastFast:0,pos:null,watch:null,motion:false,
    cand:null,buf:[],alarm:null,sent:null,wake:null,timer:null,siren:null,strobe:null};
  let ac=null;
  function audio(){try{ac=ac||new (window.AudioContext||window.webkitAudioContext)();if(ac.state==="suspended")ac.resume()}catch(e){}return ac}
  function beep(f,d){const a=audio();if(!a)return;try{const o=a.createOscillator(),g=a.createGain();o.frequency.value=f||880;o.connect(g);g.connect(a.destination);g.gain.value=.25;o.start();o.stop(a.currentTime+(d||.15))}catch(e){}}
  function sirenOn(){if(st.siren||!S.sirene)return;const a=audio();if(!a)return;try{const o=a.createOscillator(),g=a.createGain();o.type="square";g.gain.value=.2;o.connect(g);g.connect(a.destination);o.start();let up=true;
    const t=setInterval(()=>{o.frequency.setValueAtTime(up?960:640,a.currentTime);up=!up},450);st.siren={o,t}}catch(e){}}
  function sirenOff(){if(!st.siren)return;clearInterval(st.siren.t);try{st.siren.o.stop()}catch(e){}st.siren=null}
  function vib(p){try{navigator.vibrate&&navigator.vibrate(p)}catch(e){}}
  async function wakeOn(){try{if(navigator.wakeLock&&!st.wake){st.wake=await navigator.wakeLock.request("screen");st.wake.addEventListener("release",()=>{st.wake=null})}}catch(e){}}
  function wakeOff(){try{st.wake&&st.wake.release()}catch(e){}st.wake=null}
  document.addEventListener("visibilitychange",()=>{if(document.visibilityState==="visible"&&st.sources.size)wakeOn()});

  function setStatus(){
    const armed=st.sources.size&&(Date.now()-st.lastFast<60e3);
    const s=!st.sources.size?"off":armed?"armed":"waiting";
    if(s!==st.status){st.status=s}
    emit("state",{status:st.status,speed:st.speed,sources:[...st.sources],motion:st.motion,native:false});
  }
  function onPos(p){
    const c=p.coords,now=p.timestamp||Date.now();
    let v=(c.speed!=null&&!isNaN(c.speed))?c.speed*3.6:null;
    /* só leitura precisa conta: localização pela rede pula dentro de casa e inventa velocidade */
    const good=c.accuracy!=null&&c.accuracy<=30;
    if(v==null&&good&&st.pos&&st.pos.acc!=null&&st.pos.acc<=30){const dt=(now-st.pos.t)/1000;if(dt>0.5&&dt<30){const R=6371000,r=Math.PI/180,dLa=(c.latitude-st.pos.lat)*r,dLo=(c.longitude-st.pos.lon)*r;
      const x=Math.sin(dLa/2)**2+Math.cos(st.pos.lat*r)*Math.cos(c.latitude*r)*Math.sin(dLo/2)**2;v=2*R*Math.asin(Math.sqrt(x))/dt*3.6}}
    st.pos={lat:c.latitude,lon:c.longitude,t:now,acc:c.accuracy};st.speed=v==null?null:Math.round(v);
    if(good&&v!=null&&v>=S.speed){st.lastFast=now;st.fast2=st.fast1||0;st.fast1=now}
    setStatus();
  }
  function startGps(){if(st.watch!=null||!navigator.geolocation)return;
    st.watch=navigator.geolocation.watchPosition(onPos,()=>{},{enableHighAccuracy:true,maximumAge:3000,timeout:20000})}
  function stopGps(){if(st.watch!=null){navigator.geolocation.clearWatch(st.watch);st.watch=null}}

  /* Queda = andando antes (2 leituras precisas acima da velocidade mínima nos 6 s antes do impacto)
     + impacto forte + 10 s parado e sem velocidade logo depois. Celular batido na mesa não dispara. */
  function onMotion(e){
    const a=e.accelerationIncludingGravity;if(!a||a.x==null)return;
    st.motion=true;
    const m=Math.sqrt(a.x*a.x+a.y*a.y+a.z*a.z),now=Date.now();
    if(st.alarm||st.sent)return;
    const movingBefore=now-(st.fast2||0)<6000;
    if(!st.cand){
      if(movingBefore&&m>=IMPACT_G[S.sens]*9.81){st.cand={t0:now};st.buf=[]}
      return;
    }
    if(now-st.cand.t0<1500)return;
    st.buf.push([now,m]);
    while(st.buf.length&&now-st.buf[0][0]>10000)st.buf.shift();
    if(st.buf.length>30&&now-st.buf[0][0]>=9800){
      let mn=1e9,mx=-1e9;st.buf.forEach(b=>{mn=Math.min(mn,b[1]);mx=Math.max(mx,b[1])});
      const moving=st.pos&&Date.now()-st.pos.t<5000&&st.speed!=null&&st.speed>=10;
      if(mx-mn<STILL_TOL[S.sens]*2&&!moving){st.cand=null;startAlarm(false,"Queda detectada pelos sensores");return}
    }
    if(now-st.cand.t0>30000)st.cand=null;
  }
  function startMotion(){if(st.motionOn)return;st.motionOn=true;addEventListener("devicemotion",onMotion)}
  function stopMotion(){st.motionOn=false;removeEventListener("devicemotion",onMotion)}

  function protect(src,on){
    if(on)st.sources.add(src);else st.sources.delete(src);
    if(st.sources.size){startGps();startMotion();wakeOn();if(!st.tick)st.tick=setInterval(setStatus,5000)}
    else{stopGps();stopMotion();wakeOff();clearInterval(st.tick);st.tick=null}
    setStatus();
  }

  function startAlarm(test,why){
    if(st.alarm||st.sent)return;
    audio();
    st.alarm={left:S.secs,total:S.secs,test:!!test,why:why||""};
    emit("alarm",{left:st.alarm.left,total:st.alarm.total,test:st.alarm.test});
    beep(880,.2);vib([400,200,400]);
    st.timer=setInterval(()=>{
      if(!st.alarm)return;
      st.alarm.left--;emit("tick",{left:st.alarm.left,total:st.alarm.total});
      beep(st.alarm.left<=5?1200:880);vib(200);
      if(st.alarm.left<=0)fire("Contagem terminou sem resposta");
    },1000);
  }
  function cancel(){
    if(!st.alarm)return;clearInterval(st.timer);
    const a=st.alarm;st.alarm=null;
    if(!a.test)addHist("Cancelado","Cancelado com "+a.left+" s restantes");
    emit("cancelled",{test:a.test});
  }
  function fire(why){
    const a=st.alarm||{test:false};clearInterval(st.timer);st.alarm=null;
    const p=st.pos;
    const c=S.contacts.filter(x=>dialable(x.t));
    const nums=c.map(x=>dialable(x.t));
    const ua=navigator.userAgent||"",ios=/iPhone|iPad|iPod/.test(ua);
    const body=encodeURIComponent(smsText(p));
    const smsHref=nums.length?(ios?"sms:/open?addresses="+nums.join(",")+"&body="+body:"sms:"+nums.join(",")+"?body="+body):"";
    st.sent={test:a.test,at:Date.now(),pos:p,steps:[],smsHref,falseHref:nums.length?(ios?"sms:/open?addresses="+nums.join(",")+"&body=":"sms:"+nums.join(",")+"?body=")+encodeURIComponent(S.falseMsg):"",
      callHref:S.callFam&&nums[0]?"tel:"+nums[0]:"",callName:c[0]?c[0].n:""};
    if(!a.test)addHist("Socorro",why||"Pedido de socorro");
    sirenOn();strobe(true);
    emit("sent",Object.assign({native:false,link:mapLink(p)},st.sent));
  }
  function strobe(on){/* sem lanterna no navegador: a tela pisca */emit("strobe",{on:on&&S.lanterna})}
  function falseAlarm(){
    if(!st.sent)return;const s=st.sent;st.sent=null;sirenOff();strobe(false);
    if(!s.test){const h=S.hist[0];if(h&&h.t==="Socorro"){h.t="Alarme falso";h.x="Marcado como alarme falso";save()}}
    emit("false",{test:s.test,falseHref:s.test?"":s.falseHref});
  }
  function close(){if(st.sent){st.sent=null;sirenOff();strobe(false)}emit("closed")}
  return {native:false,protect,startAlarm,cancel,now:()=>{if(st.alarm)fire("Pedido de ajuda pelo botão")},
    falseAlarm,close,stopSiren:sirenOff,dial192:()=>{location.href="tel:"+emerg().num},
    state:()=>({status:st.status,speed:st.speed,sources:[...st.sources],alarm:st.alarm,sent:st.sent,native:false}),
    unlockAudio:audio,perms:()=>({native:false})};
}

/* =====================================================================
   Motor do app Android (ponte RCNative)
   ===================================================================== */
function NativeEngine(){
  let last={status:"off",sources:[],native:true};
  /* O app chama window.__rcSos(evento, json) */
  window.__rcSos=function(ev,json){
    let d={};try{d=json?JSON.parse(json):{}}catch(e){}
    if(ev==="state"){last=Object.assign({native:true},d)}
    if(ev==="hist"){pullHist();return}
    emit(ev,Object.assign({native:true},d));
  };
  function pullHist(){
    try{const a=JSON.parse(N.sosTakeHist()||"[]");if(a.length){a.forEach(h=>{S.hist.unshift({d:stamp(h.at),at:h.at,t:h.t,x:h.x})});S.hist.sort((x,y)=>(y.at||0)-(x.at||0));S.hist.length=Math.min(S.hist.length,HIST_MAX);save()}}catch(e){}
  }
  pullHist();
  try{N.sosConfig(JSON.stringify(nativeCfg()))}catch(e){}
  return {native:true,
    protect:(src,on)=>{try{N.sosProtect(src,!!on)}catch(e){}},
    startAlarm:test=>{try{N.sosTest()}catch(e){}},
    cancel:()=>N.sosCancel(),now:()=>N.sosNow(),falseAlarm:()=>N.sosFalseAlarm(),close:()=>N.sosClose(),
    stopSiren:()=>N.sosStopSiren(),dial192:()=>N.sosDial192(),
    state:()=>{try{return Object.assign({native:true},JSON.parse(N.sosState()||"{}"))}catch(e){return last}},
    unlockAudio:()=>{},
    perms:()=>{try{return Object.assign({native:true},JSON.parse(N.sosPermStatus()||"{}"))}catch(e){return {native:true}}},
    askPerms:()=>{try{N.sosAskPermissions()}catch(e){}},
    pullHist};
}

const E=N?NativeEngine():WebEngine();

/* =====================================================================
   Tela de alarme (contagem, socorro acionado, ficha médica)
   ===================================================================== */
const CSS=`
#sosq-ov{position:fixed;inset:0;z-index:9000;display:flex;flex-direction:column;overflow-y:auto;font:16px/1.45 Barlow,system-ui,sans-serif;-webkit-font-smoothing:antialiased}
#sosq-ov *{box-sizing:border-box}
#sosq-ov h2{font:800 40px/1.05 "Barlow Condensed",Barlow,sans-serif;margin:0}
#sosq-ov .in{width:100%;max-width:460px;margin:0 auto;padding:max(28px,env(safe-area-inset-top)) 20px max(24px,env(safe-area-inset-bottom));display:flex;flex-direction:column;gap:12px;min-height:100%}
#sosq-ov.al{background:#e3262b;color:#fff;text-align:center}
#sosq-ov.al.test{background:#b3161b}
#sosq-ov .cnt{position:relative;width:min(230px,58vw);aspect-ratio:1;margin:8px auto}
#sosq-ov .cnt svg{width:100%;height:100%;transform:rotate(-90deg)}
#sosq-ov .cnt span{position:absolute;inset:0;display:grid;place-items:center;font:800 min(96px,24vw)/1 "Barlow Condensed",sans-serif}
#sosq-ov button,#sosq-ov a.b{display:block;width:100%;border:0;border-radius:14px;padding:14px;min-height:56px;font:700 18px/1.2 Barlow,system-ui,sans-serif;text-align:center;text-decoration:none;cursor:pointer}
#sosq-ov .ok{background:#fff;color:#e3262b;font-size:22px;min-height:76px}
#sosq-ov .ghost{background:transparent;color:inherit;border:2px solid currentColor;opacity:.9}
#sosq-ov.sent{background:#101214;color:#f1f2f3}
#sosq-ov.sent.flash{animation:sosqf .5s steps(1) infinite}
@keyframes sosqf{50%{background:#fff;color:#101214}}
#sosq-ov .t192{background:#ffd21f;color:#16181b;font-size:24px;min-height:76px}
#sosq-ov .act{background:#1f9d55;color:#fff}
#sosq-ov .wa{background:#25d366;color:#0b1f12;min-height:50px;font-size:17px}
#sosq-ov .helm{background:#e3262b;color:#fff;border-radius:14px;padding:12px 14px;font-weight:700;font-size:18px}
#sosq-ov .card{background:#1c1f23;border:1px solid #2c3036;border-radius:16px;padding:14px}
#sosq-ov .step{display:flex;gap:10px;align-items:flex-start;padding:5px 0}
#sosq-ov .dot{flex:none;width:22px;height:22px;border-radius:50%;background:#1f9d55;color:#fff;display:grid;place-items:center;font-size:13px;margin-top:2px}
#sosq-ov .dot.w{background:#6b7177}#sosq-ov .dot.x{background:#e3262b}
#sosq-ov .med{background:#fff;color:#16181b;border-radius:16px;padding:14px;border-top:8px solid #e3262b}
#sosq-ov .med b.t{font:700 22px/1.1 "Barlow Condensed",sans-serif;display:block;margin-bottom:6px}
#sosq-ov dl{display:grid;grid-template-columns:auto minmax(0,1fr);gap:4px 12px;margin:0;font-size:16px}
#sosq-ov dt{color:#5d636b}#sosq-ov dd{margin:0;font-weight:600;overflow-wrap:anywhere}
#sosq-ov .small{font-size:14px;opacity:.85;margin:0}
#sosq-ov .row{display:flex;gap:8px}#sosq-ov .row>*{flex:1}
@media (prefers-reduced-motion:reduce){#sosq-ov.sent.flash{animation:none}}
`;
let ov=null;
function overlay(cls){
  if(!document.getElementById("sosq-css")){const s=document.createElement("style");s.id="sosq-css";s.textContent=CSS;document.head.appendChild(s)}
  if(!ov){ov=document.createElement("div");ov.id="sosq-ov";ov.setAttribute("role","alertdialog");ov.setAttribute("aria-modal","true");document.body.appendChild(ov)}
  ov.className=cls;ov.hidden=false;return ov;
}
function hideOverlay(){if(ov){ov.hidden=true;ov.innerHTML=""}}
function medCard(){
  const m=S.med,v=x=>x?esc(x):'<span style="color:#9aa0a6">não preenchido</span>',c=S.contacts[0];
  if(!S.lockMed)return "";
  return `<div class="med"><b class="t">Ficha médica · para quem for socorrer</b><dl>
  <dt>Nome</dt><dd>${v(m.nome)}</dd><dt>Sangue</dt><dd>${v(m.sangue)}</dd><dt>Alergias</dt><dd>${v(m.alergias)}</dd>
  <dt>Condições</dt><dd>${v(m.doencas)}</dd><dt>Remédios</dt><dd>${v(m.remedios)}</dd><dt>Plano</dt><dd>${v(m.plano)}</dd>
  ${m.obs?`<dt>Obs.</dt><dd>${esc(m.obs)}</dd>`:""}<dt>Contato</dt><dd>${c?esc(c.n)+" "+esc(c.t):"–"}</dd></dl></div>`;
}
const C=2*Math.PI*100;
function showAlarm(d){
  const o=overlay("al"+(d.test?" test":""));const first=S.contacts[0];
  o.innerHTML=`<div class="in"><h2>${d.test?"Teste do alarme":"Queda detectada"}</h2>
  <p style="margin:0">${d.test?"É só um teste: no fim da contagem nada é enviado.":"Você está bem? Se não cancelar, vamos avisar "+esc(first?first.n:"seus contatos")+" e "+(emerg().auto?"ligar para ":"deixar o ")+esc(emerg().name+" "+emerg().show)+(emerg().auto?".":" a um toque.")}</p>
  <div class="cnt"><svg viewBox="0 0 220 220" aria-hidden="true"><circle cx="110" cy="110" r="100" fill="none" stroke="#fff3" stroke-width="14"/><circle id="sosq-arc" cx="110" cy="110" r="100" fill="none" stroke="#fff" stroke-width="14" stroke-linecap="round" stroke-dasharray="${C}" stroke-dashoffset="${C*(1-d.left/d.total)}"/></svg><span id="sosq-cnt" aria-live="assertive">${d.left}</span></div>
  <button type="button" class="ok" data-sq="cancel">Estou bem, cancelar</button>
  <button type="button" class="ghost" data-sq="now">Preciso de ajuda agora</button></div>`;
  try{o.querySelector(".ok").focus()}catch(e){}
}
function tick(d){const c=document.getElementById("sosq-cnt"),a=document.getElementById("sosq-arc");if(c)c.textContent=d.left;if(a)a.setAttribute("stroke-dashoffset",C*(1-d.left/d.total))}
function showSent(d){
  const o=overlay("sent");const steps=[];
  if(d.test){steps.push(["w","Teste: nenhuma ligação ou SMS foi feito."])}
  else if(d.native){(d.steps||[]).forEach(s=>steps.push([s.ok?"":s.ok===false?"x":"w",s.txt]))}
  const link=d.link?`<a href="${esc(d.link)}" target="_blank" rel="noopener" style="color:#ffd21f">${esc(d.link.replace("https://",""))}</a>`:"localização indisponível";
  let acts="";
  /* Reserva: WhatsApp com a mensagem e a localização prontas (um toque por contato) */
  const wa=d.test?"":S.contacts.map(c=>{const n=dialable(c.t).replace(/\D/g,"");if(!n)return "";
    const t=S.msg.includes("{link}")?S.msg.split("{link}").join(d.link||"(localização indisponível)"):S.msg+" "+(d.link||"");
    return `<a class="b wa" href="https://wa.me/${n}?text=${encodeURIComponent(t)}" target="_blank" rel="noopener">WhatsApp: ${esc(c.n)}</a>`}).join("");
  if(d.native&&!d.test){
    const smsFail=(d.steps||[]).some(x=>x.ok===false&&/SMS/i.test(x.txt));
    const nums=S.contacts.map(c=>dialable(c.t)).filter(Boolean);
    if(smsFail&&nums.length){const t=S.msg.includes("{link}")?S.msg.split("{link}").join(d.link||""):S.msg+" "+(d.link||"");
      acts+=`<a class="b act" href="sms:${nums.join(",")}?body=${encodeURIComponent(t)}">Enviar SMS pelo app de mensagens</a>`}
  }
  if(!d.native&&!d.test){
    if(d.callHref)acts+=`<a class="b act" href="${esc(d.callHref)}">Ligar para ${esc(d.callName||"o 1º contato")}</a>`;
    if(d.smsHref)acts+=`<a class="b act" href="${esc(d.smsHref)}">Enviar SMS com a localização</a>`;
    if(!d.callHref&&!d.smsHref)acts+=`<p class="small">Nenhum contato de emergência cadastrado.</p>`;
    acts+=`<p class="small">No navegador, cada ligação e SMS precisa de um toque. O app Android faz isso sozinho.</p>`;
  }
  o.innerHTML=`<div class="in"><h2 style="color:#ff5a5e">${d.test?"Teste: socorro":"Socorro acionado"}</h2>
  <p class="small">${link}</p>
  ${steps.length?`<div class="card">${steps.map(s=>`<div class="step"><span class="dot ${s[0]}">${s[0]==="x"?"!":s[0]==="w"?"…":"✓"}</span><span>${esc(s[1])}</span></div>`).join("")}</div>`:""}
  ${acts}
  <a class="b t192" href="tel:${esc(emerg().num)}" data-sq="dial">Ligar ${esc(emerg().show)} · ${esc(emerg().name)}</a>
  ${wa?`<p class="small">Avise também pelo WhatsApp (abre com a mensagem e a localização prontas):</p>${wa}`:""}
  ${emerg().auto?"":`<p class="small">O Android exige um toque para ligar para números de emergência.</p>`}
  <div class="helm">⚠ Não tire o capacete. Espere o socorro.</div>
  ${medCard()}
  <div class="row"><button type="button" class="ghost" data-sq="siren">Parar sirene</button><button type="button" class="ghost" data-sq="false">Foi alarme falso</button></div>
  ${d.test?`<button type="button" class="ghost" data-sq="close">Fechar teste</button>`:""}</div>`;
  if(d.flash)o.classList.add("flash");
}
function showFalse(d){
  const o=overlay("sent");
  o.innerHTML=`<div class="in"><h2>Que bom que você está bem</h2>
  ${d.native?`<p>${d.sms?"Os contatos foram avisados por SMS: “"+esc(S.falseMsg)+"”":"Nenhum SMS precisou ser enviado."}</p>`:
   d.falseHref?`<p>Avise seus contatos de que foi alarme falso:</p><a class="b act" href="${esc(d.falseHref)}">Enviar SMS “estou bem”</a>`:"<p>Nada foi enviado.</p>"}
  <button type="button" class="ghost" data-sq="close">Fechar</button></div>`;
}
document.addEventListener("click",e=>{
  const b=e.target.closest&&e.target.closest("[data-sq]");if(!b||!ov||!ov.contains(b))return;
  const a=b.dataset.sq;
  if(a==="cancel")E.cancel();
  else if(a==="now")E.now();
  else if(a==="false")E.falseAlarm();
  else if(a==="siren"){E.stopSiren();ov.classList.remove("flash");b.disabled=true;b.textContent="Sirene parada"}
  else if(a==="close"){E.close();hideOverlay()}
  else if(a==="dial"&&E.native){e.preventDefault();E.dial192()}
});
subs.push((ev,d)=>{
  if(ev==="alarm")showAlarm(d);
  else if(ev==="tick")tick(d);
  else if(ev==="cancelled"||ev==="closed")hideOverlay();
  else if(ev==="sent")showSent(d);
  else if(ev==="false")showFalse(d);
  else if(ev==="strobe"&&ov){ov.classList.toggle("flash",!!d.on)}
});

/* Ao abrir a página no app Android com um alarme em andamento, mostra a tela certa. */
function restore(){
  const s=E.state();
  if(s.alarm)showAlarm(Object.assign({native:E.native},s.alarm));
  else if(s.sent)showSent(Object.assign({native:E.native},s.sent));
}

/* Proteção automática e jornada (modo motoboy) ligam ao abrir o app */
function boot(){
  if(!S.onb)return;
  if(S.auto)E.protect("auto",true);
  if(S.motoboy&&S.jornada)E.protect("jornada",true);
}

window.SOSQ={
  get S(){return S},save,reload(){S=load();return S},
  native:E.native,engine:E,on:f=>subs.push(f),
  protect:(src,on)=>E.protect(src,on),
  trip:on=>{if(!S.onb)return false;E.protect("trip",!!on);return true},
  test:()=>{E.unlockAudio();E.startAlarm(true)},
  state:()=>E.state(),perms:()=>E.perms(),askPerms:()=>E.askPerms&&E.askPerms(),
  addHist,dialable,stamp,esc,medCard,boot,emerg,EMERG,isEmergency,
  wipe(){try{localStorage.removeItem(KEY)}catch(e){}if(N){try{N.sosWipe()}catch(e){}}S=load();emit("config")}
};
if(document.readyState==="loading")document.addEventListener("DOMContentLoaded",()=>{restore();boot()});else{restore();boot()}
})();
