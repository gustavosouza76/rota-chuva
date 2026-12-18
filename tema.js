/* Rota & Chuva — aparência (tema) escolhida pelo usuário, válida para todas as telas.
   localStorage "rc_theme": "auto" (segue o celular), "dark", "light" ou "contrast" (alto contraste).
   Carregar no <head> de cada página, sem defer, para não piscar a cor errada. */
(function(){
var KEY="rc_theme",OPTS=[["auto","Automático"],["dark","Escuro"],["light","Claro"],["contrast","Alto contraste"]];
function get(){try{var v=localStorage.getItem(KEY);return /^(dark|light|contrast)$/.test(v)?v:"auto"}catch(e){return "auto"}}
var R="html:root";
/* Cada página usa nomes de variáveis um pouco diferentes; aqui vão os dois conjuntos. */
var LIGHT="--bg:#f3f4f2;--panel:#fff;--card:#fff;--ink:#1b1f23;--muted:#5e6670;--sub:#5d636b;--line:#dde0dc;--field:#f7f8f6;--asphalt:#1d2126;--amber:#f2a900;--amber-ink:#1b1f23;--link:#0b63b6;--blue:#0b63b6;--r0:#2e9e5b;--r1:#e8c21a;--r2:#f07c1c;--r3:#d63a2f;color-scheme:light";
var DARK="--bg:#111417;--panel:#181c20;--card:#1c1f23;--ink:#e9ebe8;--muted:#9aa3ab;--sub:#a3a9b1;--line:#2a3036;--field:#1f2429;--asphalt:#0c0e10;--amber:#f5b51f;--amber-ink:#14171a;--link:#6cb4ff;--blue:#6cb4ff;--r0:#3fbf73;--r1:#f0cd2c;--r2:#ff8f33;--r3:#ff5a4d;color-scheme:dark";
var HC="--bg:#000;--panel:#000;--card:#000;--ink:#fff;--muted:#fff;--sub:#fff;--line:#fff;--field:#000;--asphalt:#000;--amber:#ffd400;--amber-ink:#000;--link:#ffeb3b;--blue:#ffeb3b;--ok:#00e676;--red:#ff3b30;--r0:#00e676;--r1:#ffeb3b;--r2:#ff9100;--r3:#ff3b30;color-scheme:dark";
var css=R+'[data-theme="light"]{'+LIGHT+'}'+R+'[data-theme="dark"]{'+DARK+'}'+R+'[data-theme="contrast"]{'+HC+'}'
 +'html[data-theme="contrast"] body{background:#000;color:#fff}'
 +'html[data-theme="contrast"] a{color:#ffeb3b;text-decoration:underline}'
 +'html[data-theme="contrast"] input,html[data-theme="contrast"] select,html[data-theme="contrast"] textarea{background:#000;color:#fff;border:2px solid #fff}'
 +'html[data-theme="contrast"] .stat,html[data-theme="contrast"] .best,html[data-theme="contrast"] .best .trip div,html[data-theme="contrast"] .card{border:2px solid #fff}'
 +'html[data-theme="contrast"] .seg button[aria-pressed="true"],html[data-theme="contrast"] .chip.on{background:#ffd400!important;color:#000!important}'
 +'html[data-theme="contrast"] :focus-visible{outline:3px solid #ffeb3b!important;outline-offset:2px}'
 /* seletor de aparência */
 +'.themesel{display:grid;grid-template-columns:repeat(2,minmax(0,1fr));gap:6px}'
 +'.themesel button{font:inherit;font-size:14px;font-weight:600;min-height:44px;padding:8px;border-radius:10px;cursor:pointer;background:transparent;color:inherit;border:1px solid currentColor;opacity:.8}'
 +'.themesel button[aria-pressed="true"]{opacity:1;border-width:3px;background:rgba(127,127,127,.18)}'
 +'.themesel button i{display:inline-block;width:14px;height:14px;border-radius:50%;margin-right:6px;vertical-align:-2px;border:1px solid currentColor}';
function apply(v){
  var d=document.documentElement;
  if(v==="auto")d.removeAttribute("data-theme");else d.setAttribute("data-theme",v);
  var m=document.querySelector('meta[name="theme-color"]');
  if(m&&!m.hasAttribute("data-fixed"))m.setAttribute("content",v==="light"?"#f3f4f2":v==="contrast"?"#000000":"#1d2126");
}
var st=document.createElement("style");st.id="rc-tema";st.textContent=css;
(document.head||document.documentElement).appendChild(st);
apply(get());
var SW={auto:"linear-gradient(90deg,#f3f4f2 50%,#111417 50%)",dark:"#111417",light:"#f3f4f2",contrast:"linear-gradient(90deg,#000 50%,#ffd400 50%)"};
function mount(el){
  el.classList.add("themesel");el.setAttribute("role","group");if(!el.getAttribute("aria-label"))el.setAttribute("aria-label","Aparência");
  var cur=get();
  el.innerHTML=OPTS.map(function(o){return '<button type="button" data-theme-opt="'+o[0]+'" aria-pressed="'+(o[0]===cur)+'"><i style="background:'+SW[o[0]]+'"></i>'+o[1]+'</button>'}).join("");
}
function mountAll(){var l=document.querySelectorAll("[data-themesel]");for(var i=0;i<l.length;i++)mount(l[i])}
function set(v){
  try{if(v==="auto")localStorage.removeItem(KEY);else localStorage.setItem(KEY,v)}catch(e){}
  apply(v);mountAll();
  try{window.dispatchEvent(new CustomEvent("rc-theme",{detail:v}))}catch(e){}
}
document.addEventListener("click",function(e){var b=e.target.closest&&e.target.closest("[data-theme-opt]");if(b)set(b.getAttribute("data-theme-opt"))});
window.addEventListener("storage",function(e){if(e.key===KEY){apply(get());mountAll()}});
if(document.readyState==="loading")document.addEventListener("DOMContentLoaded",mountAll);else mountAll();
window.RCTheme={get:get,set:set,mount:mount,mountAll:mountAll,options:OPTS};
})();
