/* Rota & Chuva (app Android): troca a Web Speech API do navegador pelo
   reconhecimento de voz e pela fala nativos do Android, que o WebView não tem.
   Injetado no <head> antes dos scripts do site. */
(function () {
  if (window.__rcBridge || !window.RCNative) return;
  window.__rcBridge = true;
  var N = window.RCNative;

  /* ---------- Reconhecimento de voz ---------- */
  var active = {};
  var seq = 0;
  function ev(type, extra) {
    var e = { type: type };
    for (var k in extra) e[k] = extra[k];
    return e;
  }
  function fire(rec, name, e) {
    var fn = rec["on" + name];
    if (typeof fn === "function") { try { fn.call(rec, e); } catch (x) { setTimeout(function () { throw x; }); } }
    var ls = rec._ls[name] || [];
    for (var i = 0; i < ls.length; i++) { try { ls[i].call(rec, e); } catch (x) {} }
  }
  function SR() {
    this.lang = navigator.language || "pt-BR";
    this.interimResults = false;
    this.continuous = false;
    this.maxAlternatives = 1;
    this.onstart = this.onresult = this.onerror = this.onend = null;
    this._ls = {};
    this._id = 0;
  }
  SR.prototype.addEventListener = function (n, f) { (this._ls[n] = this._ls[n] || []).push(f); };
  SR.prototype.removeEventListener = function (n, f) {
    var a = this._ls[n] || []; var i = a.indexOf(f); if (i >= 0) a.splice(i, 1);
  };
  SR.prototype.start = function () {
    if (this._id) throw new Error("InvalidStateError: already started");
    this._id = ++seq;
    active[this._id] = this;
    N.srStart(this._id, String(this.lang || ""), !!this.interimResults);
  };
  SR.prototype.stop = function () { if (this._id) N.srStop(this._id); };
  SR.prototype.abort = function () { if (this._id) N.srAbort(this._id); };

  window.__rcSR = function (id, kind, a, b) {
    var rec = active[id];
    if (!rec) return;
    if (kind === "start") fire(rec, "start", ev("start", {}));
    else if (kind === "result") {
      var r = [{ transcript: a, confidence: 0.9 }];
      r.isFinal = !!b;
      r.item = function (i) { return this[i]; };
      var list = [r];
      list.item = function (i) { return this[i]; };
      fire(rec, "result", ev("result", { resultIndex: 0, results: list }));
    } else if (kind === "error") fire(rec, "error", ev("error", { error: a, message: a }));
    else if (kind === "end") {
      delete active[id];
      rec._id = 0;
      fire(rec, "end", ev("end", {}));
    }
  };
  try {
    Object.defineProperty(window, "SpeechRecognition", { value: SR, configurable: true, writable: true });
    Object.defineProperty(window, "webkitSpeechRecognition", { value: SR, configurable: true, writable: true });
  } catch (e) { window.SpeechRecognition = window.webkitSpeechRecognition = SR; }

  /* ---------- Fala (leitura em voz alta) ---------- */
  var utts = {};
  var useq = 0;
  function Utt(text) {
    this.text = text == null ? "" : String(text);
    this.lang = "";
    this.rate = 1;
    this.pitch = 1;
    this.volume = 1;
    this.voice = null;
    this.onstart = this.onend = this.onerror = null;
    this._ls = {};
  }
  Utt.prototype.addEventListener = SR.prototype.addEventListener;
  Utt.prototype.removeEventListener = SR.prototype.removeEventListener;

  var synth = {
    speaking: false,
    pending: false,
    paused: false,
    onvoiceschanged: null,
    getVoices: function () { return []; },
    speak: function (u) {
      if (!u) return;
      var t = String(u.text || "").trim();
      if (!t || u.volume === 0) return; /* o site manda uma fala muda para liberar o áudio no iPhone */
      var id = "u" + (++useq);
      utts[id] = u;
      synth.speaking = true;
      N.ttsSpeak(id, t, String(u.lang || ""), Number(u.rate) || 1, Number(u.pitch) || 1);
    },
    cancel: function () { utts = {}; synth.speaking = false; N.ttsStop(); },
    pause: function () {},
    resume: function () {},
    addEventListener: function () {},
    removeEventListener: function () {}
  };
  window.__rcTTS = function (id, kind) {
    var u = utts[id];
    if (!u) return;
    if (kind === "start") fire(u, "start", ev("start", { utterance: u }));
    else {
      delete utts[id];
      var left = false;
      for (var k in utts) { left = true; break; }
      synth.speaking = left;
      fire(u, kind === "error" ? "error" : "end", ev(kind, { utterance: u }));
    }
  };
  try {
    Object.defineProperty(window, "speechSynthesis", { value: synth, configurable: true, writable: true });
    Object.defineProperty(window, "SpeechSynthesisUtterance", { value: Utt, configurable: true, writable: true });
  } catch (e) { window.speechSynthesis = synth; window.SpeechSynthesisUtterance = Utt; }
})();
