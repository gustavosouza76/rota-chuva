/* Rota & Chuva: envio opcional das pesquisas de rota para o servidor do projeto (Firebase Firestore).
   - Só envia se a pessoa marcou "Compartilhar minhas pesquisas de rota" no aviso de privacidade (rc_share = "yes").
   - Envia: código anônimo do aparelho, origem, destino, horário, distância, chance de chuva e início/fim das viagens.
   - NUNCA envia ficha médica, contatos de emergência, histórico do SOS Queda nem a localização do socorro.
   - Enquanto FIREBASE.apiKey estiver vazio, nada é enviado (o código fica desligado).
   Configuração: veja docs/servidor-firebase.md. */
(function(){
"use strict";
var FIREBASE={
  apiKey:"AIzaSyDTRpJQ4vu5QIl-HUGuyQhWFy4WRGVbDx4", /* chave pública do app web no Firebase (não é senha; quem protege os dados são as regras) */
  projectId:"rota-e-chuva"
};
var COL="eventos",VERSION="3.6";
var ON=!!(FIREBASE.apiKey&&FIREBASE.projectId);
var AKEY="rc_cloud_auth";
function share(){try{return localStorage.getItem("rc_share")==="yes"}catch(e){return false}}
function getAuth(){try{return JSON.parse(localStorage.getItem(AKEY)||"null")}catch(e){return null}}
function setAuth(a){try{if(a)localStorage.setItem(AKEY,JSON.stringify(a));else localStorage.removeItem(AKEY)}catch(e){}}
function post(url,body,headers,form){
  return fetch(url,{method:"POST",headers:Object.assign({"Content-Type":form?"application/x-www-form-urlencoded":"application/json"},headers||{}),
    body:form?body:JSON.stringify(body)}).then(function(r){if(!r.ok)throw new Error("HTTP "+r.status);return r.json()});
}
/* Login anônimo do Firebase: cada aparelho ganha um código aleatório, sem nome nem e-mail. */
function token(){
  var a=getAuth(),now=Date.now();
  if(a&&a.idToken&&a.exp>now+60e3)return Promise.resolve(a);
  if(a&&a.refreshToken){
    return post("https://securetoken.googleapis.com/v1/token?key="+FIREBASE.apiKey,"grant_type=refresh_token&refresh_token="+encodeURIComponent(a.refreshToken),null,true)
      .then(function(j){a.idToken=j.id_token;a.refreshToken=j.refresh_token;a.exp=now+(+j.expires_in||3600)*1000;setAuth(a);return a});
  }
  return post("https://identitytoolkit.googleapis.com/v1/accounts:signUp?key="+FIREBASE.apiKey,{returnSecureToken:true})
    .then(function(j){a={uid:j.localId,idToken:j.idToken,refreshToken:j.refreshToken,exp:now+(+j.expiresIn||3600)*1000};setAuth(a);return a});
}
function val(v){
  if(v===null||v===undefined)return {nullValue:null};
  if(typeof v==="boolean")return {booleanValue:v};
  if(typeof v==="number")return Number.isInteger(v)?{integerValue:String(v)}:{doubleValue:v};
  if(typeof v==="object"){var f={};Object.keys(v).forEach(function(k){var x=v[k];if(x===null||x===undefined||(typeof x==="number"&&!isFinite(x)))return;f[k]=val(x)});return {mapValue:{fields:f}}}
  return {stringValue:String(v).slice(0,300)};
}
var base=function(){return "https://firestore.googleapis.com/v1/projects/"+FIREBASE.projectId+"/databases/(default)/documents"};
var queue=Promise.resolve();
function log(kind,data){
  if(!ON||!share()||!navigator.onLine)return;
  queue=queue.then(function(){return token()}).then(function(a){
    var doc={fields:{uid:val(a.uid),tipo:val(kind),em:{timestampValue:new Date().toISOString()},
      plataforma:val(window.RCNative?"android":"web"),versao:val(VERSION),
      idioma:val((document.cookie.match(/googtrans=\/[a-z-]+\/([a-z-]+)/i)||[])[1]||"pt"),dados:val(data||{})}};
    return post(base()+"/"+COL,doc,{Authorization:"Bearer "+a.idToken});
  }).catch(function(){});
}
/* Direito de exclusão (LGPD art. 18): apaga do servidor tudo o que este aparelho enviou. */
function wipe(){
  var a=getAuth();
  if(!ON||!a)return Promise.resolve(0);
  return token().then(function(a){
    var h={Authorization:"Bearer "+a.idToken},n=0;
    return post(base()+":runQuery",{structuredQuery:{from:[{collectionId:COL}],where:{fieldFilter:{field:{fieldPath:"uid"},op:"EQUAL",value:{stringValue:a.uid}}},limit:500}},h)
      .then(function(rows){
        return Promise.all((rows||[]).filter(function(r){return r.document}).map(function(r){n++;
          return fetch("https://firestore.googleapis.com/v1/"+r.document.name,{method:"DELETE",headers:h})}));
      }).then(function(){setAuth(null);return n});
  });
}
window.RCCloud={log:log,wipe:wipe,enabled:ON,id:function(){var a=getAuth();return a&&a.uid||""}};
})();
