/* Rota & Chuva: service worker para funcionar sem internet.
   - Páginas do site: rede primeiro (até 4 s), cópia salva se a conexão cair.
   - Imagens do mapa (CARTO, Esri, OSM): cópia salva primeiro, rede se não tiver. Limite de MAX_TILES imagens.
   - Fontes do Google: cópia salva, atualizada em segundo plano.
   - Rota e previsão NÃO passam por aqui: o próprio app guarda o resultado no aparelho (IndexedDB).
   - Analytics, APIs e o servidor de pesquisas (Firebase) não são guardados. */
const VERSION="4.0.0";
const SHELL="rc-shell-"+VERSION, TILES="rc-tiles-v1", FONTS="rc-fonts-v1";
const MAX_TILES=2500;
const SHELL_FILES=["./","index.html","lang.js","consent.js","sos.html","sos.js","tema.js","nuvem.js","ajuda.html","manifest.webmanifest",
  "icons/icon-192.png","icons/icon-512.png","icons/apple-touch-icon.png",
  "sobre.html","dicas-chuva.html","privacidade.html","contato.html","versoes.html"];
const TILE_HOSTS=/(^|\.)basemaps\.cartocdn\.com$|^server\.arcgisonline\.com$|^tile\.openstreetmap\.org$/;
const FONT_HOSTS=/^fonts\.(googleapis|gstatic)\.com$/;

self.addEventListener("install",e=>{
  e.waitUntil(caches.open(SHELL).then(c=>c.addAll(SHELL_FILES)).then(()=>self.skipWaiting()));
});
self.addEventListener("activate",e=>{
  e.waitUntil(caches.keys().then(ks=>Promise.all(ks.filter(k=>k.startsWith("rc-shell-")&&k!==SHELL).map(k=>caches.delete(k))))
    .then(()=>self.clients.claim()));
});

function timeout(ms){return new Promise((_,no)=>setTimeout(()=>no(new Error("timeout")),ms))}

async function page(req){
  const c=await caches.open(SHELL);
  try{
    const r=await Promise.race([fetch(req),timeout(4000)]);
    if(r&&r.ok){c.put(req,r.clone())}
    return r;
  }catch(e){
    return (await c.match(req,{ignoreSearch:true}))||(await c.match("./"))||new Response("Sem conexão",{status:503,headers:{"Content-Type":"text/plain; charset=utf-8"}});
  }
}
async function staleWhileRevalidate(req,name){
  const c=await caches.open(name);
  const hit=await c.match(req,{ignoreSearch:name===SHELL});
  const net=fetch(req).then(r=>{if(r&&(r.ok||r.type==="opaque"))c.put(req,r.clone());return r}).catch(()=>null);
  return hit||(await net)||new Response("",{status:504});
}
let puts=0;
async function trim(c){
  const keys=await c.keys();
  if(keys.length>MAX_TILES) await Promise.all(keys.slice(0,keys.length-MAX_TILES).map(k=>c.delete(k)));
}
async function tile(req){
  const c=await caches.open(TILES);
  const hit=await c.match(req.url);
  if(hit) return hit;
  try{
    /* Busca com CORS para a cópia não ocupar espaço extra (respostas "opacas" contam ~7 MB cada na cota). */
    const r=await fetch(req.url,{mode:"cors",credentials:"omit"});
    if(r.ok){await c.put(req.url,r.clone());if(++puts%50===0)trim(c)}
    return r;
  }catch(e){
    try{return await fetch(req)}catch(e2){return new Response("",{status:504,statusText:"offline"})}
  }
}

self.addEventListener("fetch",e=>{
  const req=e.request;
  if(req.method!=="GET") return;
  const u=new URL(req.url);
  if(u.origin===self.location.origin){
    if(req.mode==="navigate"||req.destination==="document") e.respondWith(page(req));
    else e.respondWith(staleWhileRevalidate(req,SHELL));
    return;
  }
  if(TILE_HOSTS.test(u.hostname)){e.respondWith(tile(req));return}
  if(FONT_HOSTS.test(u.hostname)){e.respondWith(staleWhileRevalidate(req,FONTS));return}
  /* Demais (APIs de rota/previsão, Analytics, Firebase): direto na rede, sem cópia. */
});
