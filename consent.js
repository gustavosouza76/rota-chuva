/* Rota & Chuva: aviso de cookies e consentimento (LGPD) + modo de consentimento do Google.
   O padrão (negado até a pessoa escolher) é definido no <head> de cada página, antes do Google Tag Manager.
   Aqui fica só o aviso e a atualização da escolha.
   Escolhas guardadas em localStorage: rc_consent = "all" | "essential", rc_consent_at = data ISO. */
(function(){
"use strict";
var KEY="rc_consent";
function get(){try{return localStorage.getItem(KEY)}catch(e){return null}}
function gtag(){(window.dataLayer=window.dataLayer||[]).push(arguments)}
function apply(choice){
  var g=choice==="all"?"granted":"denied";
  gtag("consent","update",{ad_storage:g,ad_user_data:g,ad_personalization:g,analytics_storage:g});
}
function save(choice){
  try{localStorage.setItem(KEY,choice);localStorage.setItem(KEY+"_at",new Date().toISOString())}catch(e){}
  apply(choice);
  (window.dataLayer=window.dataLayer||[]).push({event:"consent_choice",consent:choice});
  close();
  try{document.dispatchEvent(new CustomEvent("rc-consent",{detail:choice}))}catch(e){}
}
var box=null;
function css(){
  if(document.getElementById("rc-consent-css"))return;
  var s=document.createElement("style");s.id="rc-consent-css";
  s.textContent=".rc-consent{position:fixed;z-index:3000;left:12px;right:12px;bottom:calc(12px + env(safe-area-inset-bottom,0px));max-width:560px;margin:0 auto;background:var(--panel,#fff);color:var(--ink,#1b1f23);border:2px solid var(--asphalt,#1d2126);border-radius:12px;padding:14px 16px;box-shadow:0 10px 30px rgba(0,0,0,.35);font:15px/1.45 var(--f-body,system-ui,sans-serif)}"+
  ".rc-consent b{display:block;font:700 19px/1.2 var(--f-display,'Arial Narrow',sans-serif);text-transform:uppercase;letter-spacing:.03em;margin-bottom:4px}"+
  ".rc-consent p{margin:0 0 10px}.rc-consent a{color:var(--link,#0b63b6)}"+
  ".rc-consent .row{display:flex;gap:8px;flex-wrap:wrap}"+
  ".rc-consent button{flex:1 1 150px;min-height:46px;border-radius:10px;font:600 15px/1.1 var(--f-body,system-ui,sans-serif);cursor:pointer;padding:10px 12px}"+
  ".rc-consent .yes{background:var(--amber,#f2a900);color:#111;border:2px solid #111}"+
  ".rc-consent .no{background:transparent;color:inherit;border:2px solid var(--line,#dde0dc)}";
  document.head.appendChild(s);
}
function open(){
  if(box){box.hidden=false;return}
  css();
  box=document.createElement("div");box.className="rc-consent";box.setAttribute("role","dialog");box.setAttribute("aria-label","Cookies e dados no aparelho");
  box.innerHTML='<b>Seus dados, sua escolha</b>'+
    '<p>Guardamos no seu aparelho as rotas que você consulta e suas preferências, para o app lembrar delas e funcionar sem internet. Isso fica só com você. '+
    'Com sua permissão, o Google também usa cookies para medir as visitas e personalizar anúncios. <a href="privacidade.html#cookies">Saiba mais</a></p>'+
    '<div class="row"><button type="button" class="yes">Aceitar todos</button><button type="button" class="no">Só os essenciais</button></div>';
  box.querySelector(".yes").addEventListener("click",function(){save("all")});
  box.querySelector(".no").addEventListener("click",function(){save("essential")});
  document.body.appendChild(box);
}
function close(){if(box)box.hidden=true}
window.rcConsent={open:open,get:get,set:save};
function init(){
  document.querySelectorAll("[data-consent-open]").forEach(function(a){a.addEventListener("click",function(e){e.preventDefault();open()})});
  if(!get())open();
}
if(document.readyState==="loading")document.addEventListener("DOMContentLoaded",init);else init();
})();
