package io.github.gustavosouza76.rotachuva;

import android.Manifest;
import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.view.KeyEvent;
import android.webkit.CookieManager;
import android.webkit.GeolocationPermissions;
import android.webkit.JavascriptInterface;
import android.webkit.PermissionRequest;
import android.webkit.ServiceWorkerClient;
import android.webkit.ServiceWorkerController;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * App de teste do Rota & Chuva: abre o site publicado num WebView e liga
 * GPS, microfone, reconhecimento de voz e fala nativos do Android.
 */
public class MainActivity extends Activity {

    static final String START_URL = "https://gustavosouza76.github.io/rota-chuva/";
    static final String SITE_HOST = "gustavosouza76.github.io";
    static final String UA_SUFFIX = " RotaChuvaApp/2.1";

    static final int REQ_LOCATION = 1;
    static final int REQ_AUDIO = 2;

    /* Bloqueia o AdSense dentro do app: o AdSense não permite anúncios em WebView
       de app. No app de verdade os anúncios virão do AdMob. */
    static final String[] BLOCKED_HOSTS = {
        "pagead2.googlesyndication.com", "googleads.g.doubleclick.net",
        "tpc.googlesyndication.com", "adservice.google.com", "fundingchoicesmessages.google.com"
    };
    static final String AD_CSS = "<style>.ad,.adwrap,ins.adsbygoogle{display:none!important}</style>";

    WebView web;
    String bridgeJs = "";
    volatile String userAgent = "RotaChuvaApp/2.1";

    GeolocationPermissions.Callback geoCallback;
    String geoOrigin;

    SpeechRecognizer recognizer;
    int srId;
    boolean srDone = true;
    int pendingSrId;
    String pendingSrLang;
    boolean pendingSrInterim;

    TextToSpeech tts;
    boolean ttsReady;
    final List<String[]> ttsQueue = new ArrayList<String[]>();

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        bridgeJs = readAsset("bridge.js");

        web = new WebView(this);
        web.setBackgroundColor(Color.parseColor("#1d2126"));
        setContentView(web);
        WebView.setWebContentsDebuggingEnabled(true);

        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setGeolocationEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setSupportMultipleWindows(false);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        s.setUserAgentString(s.getUserAgentString() + UA_SUFFIX);
        userAgent = s.getUserAgentString();

        CookieManager.getInstance().setAcceptCookie(true);
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, true);

        web.addJavascriptInterface(new NativeBridge(), "RCNative");
        web.setWebViewClient(new Client());
        web.setWebChromeClient(new Chrome());

        // Service worker do site (modo sem internet): Android 7+.
        if (Build.VERSION.SDK_INT >= 24) {
            ServiceWorkerController swc = ServiceWorkerController.getInstance();
            swc.getServiceWorkerWebSettings().setAllowContentAccess(false);
            swc.getServiceWorkerWebSettings().setCacheMode(WebSettings.LOAD_DEFAULT);
            swc.setServiceWorkerClient(new ServiceWorkerClient() {
                @Override
                public WebResourceResponse shouldInterceptRequest(WebResourceRequest r) {
                    return intercept(r, false);
                }
            });
        }

        tts = new TextToSpeech(this, new TextToSpeech.OnInitListener() {
            @Override
            public void onInit(int status) {
                ttsReady = status == TextToSpeech.SUCCESS;
                if (!ttsReady) return;
                tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                    @Override public void onStart(String id) { jsTts(id, "start"); }
                    @Override public void onDone(String id) { jsTts(id, "end"); }
                    @Override public void onError(String id) { jsTts(id, "error"); }
                    @Override public void onStop(String id, boolean interrupted) { jsTts(id, "end"); }
                });
                for (String[] q : ttsQueue) speakNow(q[0], q[1], q[2], Float.parseFloat(q[3]), Float.parseFloat(q[4]));
                ttsQueue.clear();
            }
        });

        if (state != null) web.restoreState(state);
        else web.loadUrl(START_URL);
    }

    @Override protected void onSaveInstanceState(Bundle out) { super.onSaveInstanceState(out); web.saveState(out); }
    @Override protected void onPause() { super.onPause(); web.onPause(); }
    @Override protected void onResume() { super.onResume(); web.onResume(); }

    @Override
    protected void onDestroy() {
        if (recognizer != null) recognizer.destroy();
        if (tts != null) tts.shutdown();
        web.destroy();
        super.onDestroy();
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_BACK && web.canGoBack()) { web.goBack(); return true; }
        return super.onKeyDown(keyCode, event);
    }

    // ---------------------------------------------------------------- navegação

    static boolean isInternal(Uri u) {
        return u != null && "https".equals(u.getScheme()) && SITE_HOST.equalsIgnoreCase(u.getHost());
    }

    boolean handleUrl(Uri u) {
        if (isInternal(u)) return false;
        String scheme = u.getScheme() == null ? "" : u.getScheme();
        if (scheme.equals("about") || scheme.equals("data") || scheme.equals("blob") || scheme.equals("javascript")) return false;
        try {
            Intent i;
            if (scheme.equals("intent")) i = Intent.parseUri(u.toString(), Intent.URI_INTENT_SCHEME);
            else i = new Intent(Intent.ACTION_VIEW, u);
            i.addCategory(Intent.CATEGORY_BROWSABLE);
            startActivity(i);
        } catch (ActivityNotFoundException e) {
            // nada para abrir
        } catch (Exception e) {
            // link inválido
        }
        return true;
    }

    class Client extends WebViewClient {
        // API 24+ (sem @Override: compilamos contra a API 23)
        public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) { return handleUrl(r.getUrl()); }

        @SuppressWarnings("deprecation")
        @Override
        public boolean shouldOverrideUrlLoading(WebView v, String url) { return handleUrl(Uri.parse(url)); }

        @Override
        public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest r) {
            return intercept(r, r.isForMainFrame());
        }

        @Override
        public void onReceivedError(WebView v, WebResourceRequest r, WebResourceError e) {
            if (r.isForMainFrame()) showOffline();
        }
    }

    static boolean isPage(Uri u) {
        String p = u.getPath() == null ? "/" : u.getPath();
        return p.endsWith("/") || p.endsWith(".html");
    }

    static boolean isBlocked(Uri u) {
        String host = u.getHost() == null ? "" : u.getHost().toLowerCase(Locale.ROOT);
        for (String b : BLOCKED_HOSTS) if (host.equals(b)) return true;
        return false;
    }

    /**
     * Usado pelo WebView e pelo service worker do site.
     * - Anúncios do AdSense: bloqueados.
     * - Páginas do site: baixadas aqui para injetar a ponte de voz; a cópia fica guardada no
     *   aparelho e é usada quando não há internet.
     */
    WebResourceResponse intercept(WebResourceRequest r, boolean mainFrame) {
        Uri u = r.getUrl();
        if (isBlocked(u)) return new WebResourceResponse("text/plain", "utf-8", new ByteArrayInputStream(new byte[0]));
        if (!"GET".equals(r.getMethod()) || !isInternal(u) || !isPage(u)) return null;
        String html = fetchPage(u);
        if (html != null) savePage(u, html);
        else html = loadPage(u);
        if (html == null) return null; // o WebView / service worker seguem sozinhos
        return htmlResponse(inject(html));
    }

    String inject(String html) {
        String inject = "<script>" + bridgeJs + "</script>" + AD_CSS;
        int head = html.toLowerCase(Locale.ROOT).indexOf("<head");
        int at = head >= 0 ? html.indexOf('>', head) + 1 : 0;
        return html.substring(0, at) + inject + html.substring(at);
    }

    static WebResourceResponse htmlResponse(String html) {
        Map<String, String> h = new HashMap<String, String>();
        h.put("Cache-Control", "no-cache");
        h.put("Access-Control-Allow-Origin", "*");
        try {
            return new WebResourceResponse("text/html", "utf-8", 200, "OK", h,
                    new ByteArrayInputStream(html.getBytes("UTF-8")));
        } catch (Exception e) {
            return null;
        }
    }

    String fetchPage(Uri u) {
        HttpURLConnection c = null;
        try {
            String url = u.toString();
            c = (HttpURLConnection) new URL(url).openConnection();
            c.setConnectTimeout(5000);
            c.setReadTimeout(8000);
            c.setUseCaches(false);
            c.setRequestProperty("User-Agent", userAgent);
            c.setRequestProperty("Accept", "text/html");
            c.setRequestProperty("Accept-Language", Locale.getDefault().toLanguageTag() + ",pt-BR;q=0.9");
            String cookie = CookieManager.getInstance().getCookie(url);
            if (cookie != null) c.setRequestProperty("Cookie", cookie);
            int code = c.getResponseCode();
            String type = c.getContentType();
            if (code != 200 || type == null || !type.toLowerCase(Locale.ROOT).contains("text/html")) return null;
            InputStream in = c.getInputStream();
            ByteArrayOutputStream buf = new ByteArrayOutputStream();
            byte[] b = new byte[16384];
            int n;
            while ((n = in.read(b)) > 0) buf.write(b, 0, n);
            in.close();
            return buf.toString("UTF-8");
        } catch (Exception e) {
            return null;
        } finally {
            if (c != null) c.disconnect();
        }
    }

    File pageFile(Uri u) {
        String p = u.getPath() == null ? "/" : u.getPath();
        if (p.endsWith("/")) p += "index.html";
        String name = p.replaceAll("[^A-Za-z0-9._-]", "_");
        File dir = new File(getFilesDir(), "paginas");
        dir.mkdirs();
        return new File(dir, name);
    }

    synchronized void savePage(Uri u, String html) {
        try {
            File f = pageFile(u);
            File tmp = new File(f.getPath() + ".tmp");
            FileOutputStream out = new FileOutputStream(tmp);
            out.write(html.getBytes("UTF-8"));
            out.close();
            tmp.renameTo(f);
        } catch (Exception e) {
            // sem espaço: segue sem cópia
        }
    }

    synchronized String loadPage(Uri u) {
        try {
            File f = pageFile(u);
            if (!f.exists()) return null;
            FileInputStream in = new FileInputStream(f);
            ByteArrayOutputStream buf = new ByteArrayOutputStream();
            byte[] b = new byte[16384];
            int n;
            while ((n = in.read(b)) > 0) buf.write(b, 0, n);
            in.close();
            return buf.toString("UTF-8");
        } catch (Exception e) {
            return null;
        }
    }

    void showOffline() {
        String html = "<!doctype html><html><head><meta name=viewport content='width=device-width,initial-scale=1'>"
                + "<style>body{background:#1d2126;color:#e9ebe8;font:16px sans-serif;display:grid;place-items:center;"
                + "min-height:90vh;text-align:center;margin:0;padding:24px}a{display:inline-block;margin-top:18px;"
                + "background:#f2a900;color:#1b1f23;padding:12px 22px;border-radius:8px;text-decoration:none;font-weight:600}</style>"
                + "</head><body><div><h2>Sem conexão</h2><p>O Rota &amp; Chuva precisa de internet para buscar a rota e a previsão.</p>"
                + "<a href='" + START_URL + "'>Tentar de novo</a></div></body></html>";
        web.loadDataWithBaseURL(null, html, "text/html", "utf-8", null);
    }

    // ---------------------------------------------------------------- permissões

    boolean has(String perm) { return checkSelfPermission(perm) == PackageManager.PERMISSION_GRANTED; }

    class Chrome extends WebChromeClient {
        @Override
        public void onGeolocationPermissionsShowPrompt(String origin, GeolocationPermissions.Callback cb) {
            if (has(Manifest.permission.ACCESS_FINE_LOCATION) || has(Manifest.permission.ACCESS_COARSE_LOCATION)) {
                cb.invoke(origin, true, false);
                return;
            }
            geoCallback = cb;
            geoOrigin = origin;
            requestPermissions(new String[]{Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION}, REQ_LOCATION);
        }

        @Override
        public void onPermissionRequest(final PermissionRequest req) {
            // getUserMedia: só libera o microfone, e só para o site do app.
            runOnUiThread(new Runnable() {
                @Override public void run() {
                    boolean ok = isInternal(req.getOrigin()) && has(Manifest.permission.RECORD_AUDIO);
                    for (String r : req.getResources()) {
                        if (!PermissionRequest.RESOURCE_AUDIO_CAPTURE.equals(r)) ok = false;
                    }
                    if (ok) req.grant(new String[]{PermissionRequest.RESOURCE_AUDIO_CAPTURE});
                    else req.deny();
                }
            });
        }
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] perms, int[] results) {
        boolean granted = false;
        for (int r : results) if (r == PackageManager.PERMISSION_GRANTED) granted = true;
        if (code == REQ_LOCATION && geoCallback != null) {
            geoCallback.invoke(geoOrigin, granted, false);
            geoCallback = null;
        } else if (code == REQ_AUDIO && pendingSrId != 0) {
            int id = pendingSrId;
            pendingSrId = 0;
            if (granted) startRecognition(id, pendingSrLang, pendingSrInterim);
            else { jsSr(id, "error", "not-allowed", false); jsSr(id, "end", null, false); }
        }
    }

    // ---------------------------------------------------------------- ponte JS

    void js(final String code) {
        runOnUiThread(new Runnable() {
            @Override public void run() { if (web != null) web.evaluateJavascript(code, null); }
        });
    }

    void jsSr(int id, String kind, String a, boolean b) {
        js("window.__rcSR&&window.__rcSR(" + id + "," + JSONObject.quote(kind) + ","
                + (a == null ? "null" : JSONObject.quote(a)) + "," + b + ")");
    }

    void jsTts(String id, String kind) {
        js("window.__rcTTS&&window.__rcTTS(" + JSONObject.quote(id) + "," + JSONObject.quote(kind) + ")");
    }

    class NativeBridge {
        @JavascriptInterface
        public void srStart(final int id, final String lang, final boolean interim) {
            runOnUiThread(new Runnable() {
                @Override public void run() {
                    if (has(Manifest.permission.RECORD_AUDIO)) { startRecognition(id, lang, interim); return; }
                    pendingSrId = id;
                    pendingSrLang = lang;
                    pendingSrInterim = interim;
                    requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_AUDIO);
                }
            });
        }

        @JavascriptInterface
        public void srStop(final int id) {
            runOnUiThread(new Runnable() {
                @Override public void run() { if (id == srId && recognizer != null && !srDone) recognizer.stopListening(); }
            });
        }

        @JavascriptInterface
        public void srAbort(final int id) {
            runOnUiThread(new Runnable() {
                @Override public void run() {
                    if (id != srId || srDone) return;
                    if (recognizer != null) recognizer.cancel();
                    finishSr(id, "aborted");
                }
            });
        }

        @JavascriptInterface
        public void ttsSpeak(final String id, final String text, final String lang, final double rate, final double pitch) {
            runOnUiThread(new Runnable() {
                @Override public void run() {
                    if (ttsReady) speakNow(id, text, lang, (float) rate, (float) pitch);
                    else ttsQueue.add(new String[]{id, text, lang, String.valueOf(rate), String.valueOf(pitch)});
                }
            });
        }

        @JavascriptInterface
        public void ttsStop() {
            runOnUiThread(new Runnable() {
                @Override public void run() { ttsQueue.clear(); if (tts != null && ttsReady) tts.stop(); }
            });
        }
    }

    // ---------------------------------------------------------------- fala

    void speakNow(String id, String text, String lang, float rate, float pitch) {
        if (lang != null && lang.length() > 0) {
            Locale loc = Locale.forLanguageTag(lang.replace('_', '-'));
            int r = tts.isLanguageAvailable(loc);
            if (r >= TextToSpeech.LANG_AVAILABLE) tts.setLanguage(loc);
        }
        tts.setSpeechRate(rate);
        tts.setPitch(pitch);
        Bundle p = new Bundle();
        if (tts.speak(text, TextToSpeech.QUEUE_ADD, p, id) != TextToSpeech.SUCCESS) jsTts(id, "error");
    }

    // ---------------------------------------------------------------- reconhecimento de voz

    void finishSr(int id, String error) {
        if (id != srId || srDone) return;
        srDone = true;
        if (error != null) jsSr(id, "error", error, false);
        jsSr(id, "end", null, false);
    }

    void startRecognition(final int id, String lang, boolean interim) {
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            jsSr(id, "error", "service-not-available", false);
            jsSr(id, "end", null, false);
            return;
        }
        if (recognizer != null) {
            if (!srDone) { recognizer.cancel(); finishSr(srId, "aborted"); }
            recognizer.destroy();
        }
        srId = id;
        srDone = false;
        recognizer = SpeechRecognizer.createSpeechRecognizer(this);
        recognizer.setRecognitionListener(new RecognitionListener() {
            @Override public void onReadyForSpeech(Bundle b) { if (id == srId && !srDone) jsSr(id, "start", null, false); }
            @Override public void onBeginningOfSpeech() {}
            @Override public void onRmsChanged(float v) {}
            @Override public void onBufferReceived(byte[] b) {}
            @Override public void onEndOfSpeech() {}
            @Override public void onEvent(int t, Bundle b) {}

            @Override public void onPartialResults(Bundle b) {
                String t = best(b);
                if (t != null && id == srId && !srDone) jsSr(id, "result", t, false);
            }

            @Override public void onResults(Bundle b) {
                if (id != srId || srDone) return;
                String t = best(b);
                if (t != null && t.length() > 0) { jsSr(id, "result", t, true); finishSr(id, null); }
                else finishSr(id, "no-speech");
            }

            @Override public void onError(int e) { finishSr(id, mapError(e)); }
        });
        Intent i = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE, lang == null || lang.length() == 0 ? "pt-BR" : lang);
        i.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, interim);
        i.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1);
        i.putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, getPackageName());
        try {
            recognizer.startListening(i);
        } catch (Exception ex) {
            finishSr(id, "audio-capture");
        }
    }

    static String best(Bundle b) {
        if (b == null) return null;
        ArrayList<String> r = b.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
        return r == null || r.isEmpty() ? null : r.get(0);
    }

    static String mapError(int e) {
        switch (e) {
            case SpeechRecognizer.ERROR_NO_MATCH:
            case SpeechRecognizer.ERROR_SPEECH_TIMEOUT: return "no-speech";
            case SpeechRecognizer.ERROR_NETWORK:
            case SpeechRecognizer.ERROR_NETWORK_TIMEOUT:
            case SpeechRecognizer.ERROR_SERVER: return "network";
            case SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS: return "not-allowed";
            case SpeechRecognizer.ERROR_AUDIO: return "audio-capture";
            case SpeechRecognizer.ERROR_CLIENT: return "aborted";
            case SpeechRecognizer.ERROR_RECOGNIZER_BUSY: return "busy";
            default: return "error-" + e;
        }
    }

    String readAsset(String name) {
        try {
            InputStream in = getAssets().open(name);
            ByteArrayOutputStream buf = new ByteArrayOutputStream();
            byte[] b = new byte[8192];
            int n;
            while ((n = in.read(b)) > 0) buf.write(b, 0, n);
            in.close();
            return buf.toString("UTF-8");
        } catch (Exception e) {
            return "";
        }
    }
}
