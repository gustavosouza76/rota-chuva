package io.github.gustavosouza76.rotachuva;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;
import android.media.ToneGenerator;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.Vibrator;
import android.speech.tts.TextToSpeech;
import android.telecom.TelecomManager;
import android.telephony.SmsManager;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;

/**
 * Serviço em primeiro plano do SOS Queda e do alerta de chuva na viagem.
 * Funciona com a tela desligada ou com outro app (Waze, Maps) na frente:
 * - detecta a queda pelo acelerômetro, só depois de passar da velocidade mínima (GPS);
 * - conta o tempo para cancelar, com bipes, vibração e aviso falado;
 * - pede socorro: SMS com o link do mapa para todos os contatos, ligação para o 1º contato
 *   e o 192 (SAMU) discado esperando um toque (o Android não deixa um app ligar sozinho para emergência);
 * - depois da queda: sirene, lanterna piscando e ficha médica na tela bloqueada;
 * - na viagem, acompanha o GPS e avisa por voz quando há chuva no caminho.
 * Os dados (ficha, contatos, ajustes) ficam só no aparelho, nas preferências privadas do app.
 */
public class SosService extends Service implements SensorEventListener, LocationListener {

    public interface Listener { void onEvent(String kind, String name, String json); }

    static volatile SosService inst;
    static volatile Listener listener;

    static final String PREFS = "sosq";
    static final String CH_PROT = "protecao", CH_ALARM = "alarme_queda", CH_RAIN = "chuva_viagem";
    static final int N_MAIN = 1, N_ALARM = 2, N_RAIN = 3;

    // ------------------------------------------------------------ comandos (MainActivity -> serviço)

    static void cmd(Context c, String cmd, String a, boolean b) {
        Intent i = new Intent(c, SosService.class).putExtra("cmd", cmd).putExtra("a", a).putExtra("b", b);
        try {
            if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i); else c.startService(i);
        } catch (Exception e) {
            // Android 12+ bloqueia iniciar serviço em segundo plano; só acontece se a página chamar sem estar na tela
        }
    }

    static SharedPreferences prefs(Context c) { return c.getSharedPreferences(PREFS, MODE_PRIVATE); }

    // ------------------------------------------------------------ estado

    final Handler h = new Handler(Looper.getMainLooper());
    SharedPreferences sp;
    JSONObject cfg = new JSONObject();
    final Set<String> sources = new LinkedHashSet<String>();
    SensorManager sm;
    LocationManager lm;
    PowerManager.WakeLock wake;
    TextToSpeech tts;
    boolean ttsReady;
    boolean sensing, locating, foreground;

    volatile Location loc;
    volatile int speed = -1;
    volatile long lastFast, lastFix;
    /** As duas últimas leituras de GPS confiável acima da velocidade mínima (para exigir movimento antes do impacto). */
    volatile long fast1, fast2;
    volatile String status = "off";

    // detecção
    long candT0;
    final ArrayList<float[]> buf = new ArrayList<float[]>();

    // alarme
    volatile boolean alarm, alarmTest;
    volatile int left, total;
    // socorro acionado
    volatile boolean sent, sentTest, smsSent, callPlaced, dialDone, sirenStopped;
    volatile JSONArray steps = new JSONArray();
    volatile String link = "";
    long sentAt;

    // ------------------------------------------------------------ ciclo de vida

    @Override public IBinder onBind(Intent i) { return null; }

    @Override
    public void onCreate() {
        super.onCreate();
        inst = this;
        sp = prefs(this);
        sm = (SensorManager) getSystemService(SENSOR_SERVICE);
        lm = (LocationManager) getSystemService(LOCATION_SERVICE);
        loadCfg();
        try {
            JSONArray a = new JSONArray(sp.getString("sources", "[]"));
            for (int i = 0; i < a.length(); i++) sources.add(a.getString(i));
        } catch (Exception e) { }
        channels();
        goForeground();
        tts = new TextToSpeech(this, new TextToSpeech.OnInitListener() {
            @Override public void onInit(int s) { ttsReady = s == TextToSpeech.SUCCESS; }
        });
        if (sp.getString("trip", null) != null) tripLoad();
    }

    @Override
    public int onStartCommand(Intent i, int flags, int id) {
        goForeground();
        String c = i == null ? null : i.getStringExtra("cmd");
        String a = i == null ? null : i.getStringExtra("a");
        boolean b = i != null && i.getBooleanExtra("b", false);
        if (c != null) handle(c, a, b);
        update();
        return START_STICKY;
    }

    void handle(String c, String a, boolean b) {
        if (c.equals("config")) loadCfg();
        else if (c.equals("protect")) {
            if (b) sources.add(a); else sources.remove(a);
            sp.edit().putString("sources", new JSONArray(sources).toString()).apply();
        } else if (c.equals("test")) startAlarm(true);
        else if (c.equals("cancel")) cancel();
        else if (c.equals("now")) { if (alarm) fire("Pedido de ajuda pelo botão"); }
        else if (c.equals("false")) falseAlarm();
        else if (c.equals("close")) closeSent();
        else if (c.equals("siren")) { sirenStopped = true; sirenOff(); torch(false); }
        else if (c.equals("trip_start")) tripLoad();
        else if (c.equals("trip_update")) tripUpdate();
        else if (c.equals("trip_stop")) tripStop(false);
        else if (c.equals("wipe")) {
            sources.clear();
            sp.edit().clear().apply();
            cfg = new JSONObject();
            tripStop(false);
        }
    }

    @Override
    public void onDestroy() {
        stopSensing();
        stopLocating();
        sirenOff();
        torch(false);
        if (tts != null) tts.shutdown();
        if (wake != null && wake.isHeld()) wake.release();
        inst = null;
        super.onDestroy();
    }

    void loadCfg() {
        try { cfg = new JSONObject(sp.getString("cfg", "{}")); } catch (Exception e) { cfg = new JSONObject(); }
    }

    boolean has(String p) { return checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED; }

    /** Liga/desliga sensores, GPS e o próprio serviço conforme o que está ativo. */
    void update() {
        boolean protect = !sources.isEmpty();
        boolean need = protect || trip != null || alarm || sent;
        if (!need) {
            stopSensing();
            stopLocating();
            if (wake != null && wake.isHeld()) wake.release();
            status = "off";
            emitState();
            stopForeground(true);
            foreground = false;
            stopSelf();
            return;
        }
        if (wake == null) {
            wake = ((PowerManager) getSystemService(POWER_SERVICE)).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "rotachuva:sos");
            wake.setReferenceCounted(false);
        }
        if (!wake.isHeld()) wake.acquire();
        if (protect) startSensing(); else stopSensing();
        startLocating();
        refreshStatus();
    }

    void refreshStatus() {
        String s = sources.isEmpty() ? "off" : (System.currentTimeMillis() - lastFast < 60000 ? "armed" : "waiting");
        status = s;
        notifyMain();
        emitState();
    }

    // ------------------------------------------------------------ notificações

    void channels() {
        if (Build.VERSION.SDK_INT < 26) return;
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        NotificationChannel p = new NotificationChannel(CH_PROT, "Proteção e viagem", NotificationManager.IMPORTANCE_LOW);
        p.setDescription("Fica visível enquanto o SOS Queda ou o alerta de chuva estão ligados");
        p.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
        nm.createNotificationChannel(p);
        NotificationChannel a = new NotificationChannel(CH_ALARM, "Alarme de queda", NotificationManager.IMPORTANCE_HIGH);
        a.setDescription("Contagem e pedido de socorro depois de uma queda");
        a.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
        a.setBypassDnd(true);
        a.setSound(null, null);
        nm.createNotificationChannel(a);
        NotificationChannel r = new NotificationChannel(CH_RAIN, "Chuva no caminho", NotificationManager.IMPORTANCE_HIGH);
        r.setDescription("Aviso de chuva à frente durante a viagem");
        r.setSound(null, null);
        nm.createNotificationChannel(r);
    }

    @SuppressWarnings("deprecation")
    Notification.Builder builder(String ch) {
        Notification.Builder b = Build.VERSION.SDK_INT >= 26 ? new Notification.Builder(this, ch) : new Notification.Builder(this);
        b.setSmallIcon(R.drawable.ic_stat).setColor(0xFFF2A900).setShowWhen(false);
        return b;
    }

    PendingIntent openApp(int req, String extra) {
        Intent i = new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        if (extra != null) i.putExtra(extra, true);
        if (extra != null && extra.equals("sos")) i.setData(Uri.parse("rotachuva://sos"));
        return PendingIntent.getActivity(this, req, i, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    PendingIntent svc(int req, String cmd) {
        Intent i = new Intent(this, SosService.class).putExtra("cmd", cmd);
        int f = PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE;
        return Build.VERSION.SDK_INT >= 26 ? PendingIntent.getForegroundService(this, req, i, f) : PendingIntent.getService(this, req, i, f);
    }

    Notification mainNotif() {
        String title, text;
        if (trip != null) {
            title = "Viagem com alerta de chuva" + (sources.isEmpty() ? "" : " · SOS " + (status.equals("armed") ? "ativo" : "pronto"));
            text = tripLine != null ? tripLine : "Acompanhando a rota pelo GPS";
        } else if (status.equals("armed")) {
            title = "SOS Queda ativo";
            text = "Detecção de queda ligada" + (speed >= 0 ? " · " + speed + " km/h" : "");
        } else {
            title = "SOS Queda pronto";
            text = "Liga sozinho acima de " + cfg.optInt("speed", 20) + " km/h";
        }
        Notification.Builder b = builder(CH_PROT).setContentTitle(title).setContentText(text).setOngoing(true)
                .setContentIntent(openApp(10, null)).setVisibility(Notification.VISIBILITY_PUBLIC);
        if (trip != null) b.addAction(0, "Encerrar viagem", svc(11, "trip_stop"));
        return b.build();
    }

    void goForeground() {
        Notification n = mainNotif();
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                int type = has(Manifest.permission.ACCESS_FINE_LOCATION) || has(Manifest.permission.ACCESS_COARSE_LOCATION)
                        ? ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION : 0;
                if (type == 0 && Build.VERSION.SDK_INT >= 34) type = ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE;
                startForeground(N_MAIN, n, type);
            } else startForeground(N_MAIN, n);
            foreground = true;
        } catch (Exception e) {
            // Android 14+: sem poder usar localização agora (ex.: reinício em segundo plano), usa o tipo "uso especial"
            try {
                if (Build.VERSION.SDK_INT >= 34) startForeground(N_MAIN, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
                else startForeground(N_MAIN, n);
                foreground = true;
            } catch (Exception e2) { }
        }
    }

    void notifyMain() {
        if (!foreground) return;
        try { ((NotificationManager) getSystemService(NOTIFICATION_SERVICE)).notify(N_MAIN, mainNotif()); } catch (Exception e) { }
    }

    String medText() {
        JSONObject m = cfg.optJSONObject("med");
        if (m == null || !cfg.optBoolean("lockMed", true)) return "";
        StringBuilder s = new StringBuilder();
        add(s, "Nome", m.optString("nome"));
        add(s, "Sangue", m.optString("sangue"));
        add(s, "Alergias", m.optString("alergias"));
        add(s, "Condições", m.optString("doencas"));
        add(s, "Remédios", m.optString("remedios"));
        add(s, "Plano", m.optString("plano"));
        add(s, "Obs.", m.optString("obs"));
        JSONArray c = cfg.optJSONArray("contacts");
        if (c != null && c.length() > 0) add(s, "Contato", c.optJSONObject(0).optString("n") + " " + c.optJSONObject(0).optString("t"));
        return s.toString();
    }

    static void add(StringBuilder s, String k, String v) {
        if (v == null || v.length() == 0) return;
        if (s.length() > 0) s.append('\n');
        s.append(k).append(": ").append(v);
    }

    void alarmNotif(String title, String text, boolean full) {
        String med = medText();
        Notification.Builder b = builder(CH_ALARM).setContentTitle(title).setContentText(text)
                .setStyle(new Notification.BigTextStyle().bigText(text + (med.length() > 0 ? "\n\nFICHA MÉDICA\n" + med : "")))
                .setOngoing(true).setCategory(Notification.CATEGORY_ALARM).setPriority(Notification.PRIORITY_MAX)
                .setVisibility(Notification.VISIBILITY_PUBLIC).setContentIntent(openApp(20, "sos"));
        if (full) b.setFullScreenIntent(openApp(21, "sos"), true);
        if (alarm) {
            b.addAction(0, "Estou bem", svc(22, "cancel"));
            b.addAction(0, "Ajuda agora", svc(23, "now"));
        } else if (sent) {
            Intent d = new Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", emergNum(), null)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            b.addAction(0, "Ligar " + cfg.optString("emergShow", emergNum()), PendingIntent.getActivity(this, 24, d, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE));
            if (!sirenStopped) b.addAction(0, "Parar sirene", svc(25, "siren"));
            b.addAction(0, "Alarme falso", svc(26, "false"));
        }
        try { ((NotificationManager) getSystemService(NOTIFICATION_SERVICE)).notify(N_ALARM, b.build()); } catch (Exception e) { }
    }

    void clearAlarmNotif() {
        ((NotificationManager) getSystemService(NOTIFICATION_SERVICE)).cancel(N_ALARM);
    }

    // ------------------------------------------------------------ eventos para a página

    void emit(String kind, String name, JSONObject d) {
        Listener l = listener;
        if (l != null) l.onEvent(kind, name, d == null ? "{}" : d.toString());
    }

    void emitState() {
        try {
            JSONObject d = new JSONObject();
            d.put("status", status);
            d.put("speed", speed < 0 ? JSONObject.NULL : speed);
            d.put("sources", new JSONArray(sources));
            emit("sos", "state", d);
        } catch (Exception e) { }
    }

    /** Estado completo para a página (chamado pela ponte JS). */
    static String stateJson() {
        SosService s = inst;
        JSONObject d = new JSONObject();
        try {
            if (s == null) { d.put("status", "off"); d.put("sources", new JSONArray()); return d.toString(); }
            d.put("status", s.status);
            d.put("speed", s.speed < 0 ? JSONObject.NULL : s.speed);
            d.put("sources", new JSONArray(s.sources));
            if (s.alarm) {
                JSONObject a = new JSONObject();
                a.put("left", s.left); a.put("total", s.total); a.put("test", s.alarmTest);
                d.put("alarm", a);
            }
            if (s.sent) d.put("sent", s.sentJson());
            if (s.trip != null) {
                JSONObject t = new JSONObject();
                t.put("active", true); t.put("km", s.tripKm); t.put("start", s.tripStart); t.put("gps", s.loc != null);
                d.put("trip", t);
            }
        } catch (Exception e) { }
        return d.toString();
    }

    JSONObject sentJson() throws Exception {
        JSONObject o = new JSONObject();
        o.put("test", sentTest);
        o.put("steps", steps);
        o.put("link", link);
        o.put("flash", cfg.optBoolean("lanterna", true) && !sirenStopped);
        return o;
    }

    void hist(String t, String x) {
        synchronized (MainActivity.class) { histLocked(t, x); }
        emit("sos", "hist", null);
    }

    void histLocked(String t, String x) {
        try {
            JSONArray a = new JSONArray(sp.getString("hist", "[]"));
            JSONObject o = new JSONObject();
            o.put("at", System.currentTimeMillis()); o.put("t", t); o.put("x", x);
            a.put(o);
            sp.edit().putString("hist", a.toString()).commit();
        } catch (Exception e) { }
    }

    // ------------------------------------------------------------ sensores e GPS

    void startSensing() {
        if (sensing || sm == null) return;
        Sensor acc = sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);
        if (acc == null) return;
        sm.registerListener(this, acc, SensorManager.SENSOR_DELAY_GAME, h);
        sensing = true;
    }

    void stopSensing() {
        if (!sensing) return;
        sm.unregisterListener(this);
        sensing = false;
        candT0 = 0;
    }

    void startLocating() {
        if (locating || lm == null) return;
        if (!has(Manifest.permission.ACCESS_FINE_LOCATION) && !has(Manifest.permission.ACCESS_COARSE_LOCATION)) return;
        try {
            if (lm.isProviderEnabled(LocationManager.GPS_PROVIDER))
                lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000, 0, this, Looper.getMainLooper());
            if (lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER))
                lm.requestLocationUpdates(LocationManager.NETWORK_PROVIDER, 5000, 0, this, Looper.getMainLooper());
            locating = true;
        } catch (SecurityException e) { }
    }

    void stopLocating() {
        if (!locating) return;
        try { lm.removeUpdates(this); } catch (Exception e) { }
        locating = false;
    }

    @Override
    public void onLocationChanged(Location l) {
        long now = System.currentTimeMillis();
        boolean gps = LocationManager.GPS_PROVIDER.equals(l.getProvider());
        Location prev = loc;
        if (!gps && prev != null && LocationManager.GPS_PROVIDER.equals(prev.getProvider()) && now - lastFix < 10000) return;
        float v = -1;
        // Só o GPS com boa precisão conta como velocidade: a localização pela rede pula dentro de casa e inventa velocidade.
        boolean good = gps && l.hasAccuracy() && l.getAccuracy() <= 30;
        if (l.hasSpeed()) v = l.getSpeed() * 3.6f;
        else if (prev != null && gps && LocationManager.GPS_PROVIDER.equals(prev.getProvider())) {
            float dt = (l.getTime() - prev.getTime()) / 1000f;
            if (dt > 0.5f && dt < 30) v = prev.distanceTo(l) / dt * 3.6f;
        }
        loc = l;
        lastFix = now;
        speed = v < 0 ? -1 : Math.round(v);
        if (good && v >= cfg.optInt("speed", 20)) { lastFast = now; fast2 = fast1; fast1 = now; }
        String before = status;
        refreshStatusQuiet();
        if (!before.equals(status)) notifyMain();
        if (trip != null) tripTick(l, now);
        emitState();
    }

    void refreshStatusQuiet() {
        status = sources.isEmpty() ? "off" : (System.currentTimeMillis() - lastFast < 60000 ? "armed" : "waiting");
    }

    @Override public void onStatusChanged(String p, int s, Bundle b) { }
    @Override public void onProviderEnabled(String p) { }
    @Override public void onProviderDisabled(String p) { }
    @Override public void onAccuracyChanged(Sensor s, int a) { }

    static float impactG(String sens) { return "baixa".equals(sens) ? 5f : "alta".equals(sens) ? 2.6f : 3.6f; }
    static float stillTol(String sens) { return "baixa".equals(sens) ? 1.2f : "alta".equals(sens) ? 2.0f : 1.6f; }

    /** Queda = andando antes (2 leituras de GPS acima da velocidade mínima nos 6 s antes do impacto)
     *  + impacto forte + 10 s parado e sem velocidade logo depois. Celular batido na mesa não dispara. */
    @Override
    public void onSensorChanged(SensorEvent e) {
        if (alarm || sent) return;
        float x = e.values[0], y = e.values[1], z = e.values[2];
        float m = (float) Math.sqrt(x * x + y * y + z * z);
        long now = System.currentTimeMillis();
        String sens = cfg.optString("sens", "media");
        boolean movingBefore = now - fast2 < 6000;
        if (candT0 == 0) {
            if (movingBefore && m >= impactG(sens) * 9.81f) { candT0 = now; buf.clear(); }
            return;
        }
        if (now - candT0 < 1500) return;
        buf.add(new float[]{now - candT0, m});
        while (!buf.isEmpty() && (now - candT0) - buf.get(0)[0] > 10000) buf.remove(0);
        if (buf.size() > 60 && (now - candT0) - buf.get(0)[0] >= 9800) {
            float mn = 1e9f, mx = -1e9f;
            for (float[] b : buf) { mn = Math.min(mn, b[1]); mx = Math.max(mx, b[1]); }
            boolean moving = now - lastFix < 5000 && speed >= 10;
            if (mx - mn < stillTol(sens) * 2 && !moving) {
                candT0 = 0;
                startAlarm(false);
                return;
            }
        }
        if (now - candT0 > 30000) candT0 = 0;
    }

    // ------------------------------------------------------------ alarme

    ToneGenerator tone;
    final Runnable tick = new Runnable() {
        @Override public void run() {
            if (!alarm) return;
            left--;
            beep(left <= 5);
            vibrate(new long[]{0, 200});
            try { JSONObject d = new JSONObject(); d.put("left", left); d.put("total", total); emit("sos", "tick", d); } catch (Exception e) { }
            if (left <= 0) { fire("Contagem terminou sem resposta"); return; }
            if (left % 5 == 0) alarmNotif(alarmTest ? "Teste do alarme" : "Queda detectada", "Pedindo socorro em " + left + " s. Toque em Estou bem para cancelar.", false);
            h.postDelayed(this, 1000);
        }
    };

    void beep(boolean high) {
        try {
            if (tone == null) tone = new ToneGenerator(AudioManager.STREAM_ALARM, 100);
            tone.startTone(high ? ToneGenerator.TONE_PROP_BEEP2 : ToneGenerator.TONE_PROP_BEEP, high ? 300 : 180);
        } catch (Exception e) { }
    }

    @SuppressWarnings("deprecation")
    void vibrate(long[] p) {
        try { ((Vibrator) getSystemService(VIBRATOR_SERVICE)).vibrate(p, -1); } catch (Exception e) { }
    }

    void startAlarm(boolean test) {
        if (alarm || sent) return;
        alarm = true;
        alarmTest = test;
        total = Math.max(10, Math.min(60, cfg.optInt("secs", 20)));
        left = total;
        update();
        try { JSONObject d = new JSONObject(); d.put("left", left); d.put("total", total); d.put("test", test); emit("sos", "alarm", d); } catch (Exception e) { }
        alarmNotif(test ? "Teste do alarme" : "Queda detectada", "Pedindo socorro em " + left + " s. Toque em Estou bem para cancelar.", true);
        bringToFront();
        vibrate(new long[]{0, 500, 200, 500});
        beep(false);
        if (cfg.optBoolean("voz", true))
            speak(test ? "Teste do alarme de queda." : "Queda detectada. Se estiver bem, toque em Estou bem. Vou pedir socorro em " + left + " segundos.", true);
        h.postDelayed(tick, 1000);
    }

    void bringToFront() {
        try {
            Intent i = new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP).putExtra("sos", true);
            startActivity(i);
        } catch (Exception e) { /* em segundo plano o Android usa a notificação de tela cheia */ }
    }

    void cancel() {
        if (!alarm) return;
        alarm = false;
        h.removeCallbacks(tick);
        if (!alarmTest) hist("Cancelado", "Cancelado com " + left + " s restantes");
        clearAlarmNotif();
        emit("sos", "cancelled", null);
        if (tts != null && ttsReady) tts.stop();
        update();
    }

    /** Número de emergência escolhido nos Ajustes (padrão 192 SAMU). */
    String emergNum() { String n = cfg.optString("emergNum", "192"); return n.length() == 0 ? "192" : n; }
    String emergLabel() { return cfg.optString("emergShow", emergNum()) + " (" + cfg.optString("emergName", "SAMU") + ")"; }
    /** Número comum (não de emergência): o app pode ligar sozinho. */
    boolean emergAuto() { return cfg.optBoolean("emergAuto", false); }

    String num(JSONObject c) { return c == null ? "" : c.optString("t", ""); }

    void step(String txt, Boolean ok) {
        try {
            JSONObject s = new JSONObject();
            s.put("txt", txt);
            s.put("ok", ok == null ? JSONObject.NULL : ok);
            steps.put(s);
        } catch (Exception e) { }
    }

    Location bestLocation() {
        Location l = loc;
        if (l != null) return l;
        try {
            Location g = lm.getLastKnownLocation(LocationManager.GPS_PROVIDER);
            Location n = lm.getLastKnownLocation(LocationManager.NETWORK_PROVIDER);
            if (g == null) return n;
            if (n == null) return g;
            return g.getTime() >= n.getTime() - 60000 ? g : n;
        } catch (Exception e) { return null; }
    }

    void fire(String why) {
        boolean test = alarmTest;
        alarm = false;
        h.removeCallbacks(tick);
        sent = true;
        sentTest = test;
        sentAt = System.currentTimeMillis();
        smsSent = false; callPlaced = false; dialDone = false; sirenStopped = false;
        steps = new JSONArray();
        Location l = bestLocation();
        link = l == null ? "" : String.format(Locale.US, "https://maps.google.com/?q=%.5f,%.5f", l.getLatitude(), l.getLongitude());
        JSONArray cs = cfg.optJSONArray("contacts");
        int n = cs == null ? 0 : cs.length();
        if (!test) {
            hist("Socorro", why);
            // 1) SMS para todos
            if (cfg.optBoolean("sms", true) && n > 0) {
                if (has(Manifest.permission.SEND_SMS)) {
                    String msg = cfg.optString("msg", "Sofri uma possível queda de moto. Minha localização: {link} . Se eu não atender, chame o SAMU 192.");
                    String lk = link.length() > 0 ? link : "(localização indisponível)";
                    msg = msg.contains("{link}") ? msg.replace("{link}", lk) : msg + " " + lk;
                    int ok = 0;
                    for (int i = 0; i < n; i++) if (sms(num(cs.optJSONObject(i)), msg)) ok++;
                    smsSent = ok > 0;
                    step(ok > 0 ? "SMS com a localização enviado para " + ok + " contato(s)" : "Não consegui enviar o SMS", ok > 0);
                } else step("SMS não enviado: falta a permissão de SMS", false);
            } else if (n == 0) step("Nenhum contato de emergência cadastrado", false);
            // 2) ligação para o 1º contato
            if (cfg.optBoolean("callFam", true) && n > 0) {
                JSONObject c0 = cs.optJSONObject(0);
                if (has(Manifest.permission.CALL_PHONE)) {
                    callPlaced = call(num(c0));
                    step(callPlaced ? "Ligando para " + c0.optString("n") + " (viva-voz)" : "Não consegui ligar para " + c0.optString("n"), callPlaced);
                } else step("Ligação não feita: falta a permissão de telefone", false);
            }
            step(emergAuto() ? "Depois, ligação automática para " + emergLabel() : emergLabel() + " discado: falta só o seu toque", null);
        }
        clearAlarmNotif();
        alarmNotif(test ? "Teste: socorro" : "Socorro acionado", test ? "Teste: nada foi enviado." : "Não tire o capacete. Espere o socorro.", true);
        try { JSONObject d = sentJson(); emit("sos", "sent", d); } catch (Exception e) { }
        bringToFront();
        if (cfg.optBoolean("voz", true) && !callPlaced)
            speak(test ? "Teste concluído. Nada foi enviado." : "Socorro acionado. Não tire o capacete.", true);
        if (cfg.optBoolean("sirene", true)) sirenOn();
        if (cfg.optBoolean("lanterna", true)) blink();
        h.postDelayed(watchCall, 2500);
        update();
    }

    /** Depois que a ligação para o contato termina (ou se não houve ligação), abre o discador com o 192. */
    final Runnable watchCall = new Runnable() {
        @Override public void run() {
            if (!sent || dialDone) return;
            if (inCall()) { h.postDelayed(this, 1500); return; }
            if (callPlaced && System.currentTimeMillis() - sentAt < 6000) { h.postDelayed(this, 1500); return; }
            dialDone = true;
            if (sentTest) return;
            if (emergAuto() && has(Manifest.permission.CALL_PHONE) && call(emergNum())) return;
            Listener l = listener;
            if (l != null) l.onEvent("sos", "dial", "{}");
            else {
                try {
                    Intent i = new Intent(SosService.this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("dial192", true);
                    startActivity(i);
                } catch (Exception e) { }
            }
        }
    };

    boolean inCall() {
        int m = ((AudioManager) getSystemService(AUDIO_SERVICE)).getMode();
        return m == AudioManager.MODE_IN_CALL || m == AudioManager.MODE_IN_COMMUNICATION || m == AudioManager.MODE_RINGTONE;
    }

    @SuppressWarnings("deprecation")
    boolean sms(String to, String msg) {
        if (to == null || to.length() < 3) return false;
        try {
            SmsManager s = Build.VERSION.SDK_INT >= 31 ? getSystemService(SmsManager.class) : SmsManager.getDefault();
            if (s == null) s = SmsManager.getDefault();
            ArrayList<String> parts = s.divideMessage(msg);
            s.sendMultipartTextMessage(to, null, parts, null, null);
            return true;
        } catch (Exception e) { return false; }
    }

    boolean call(String to) {
        if (to == null || to.length() < 3) return false;
        try {
            TelecomManager tm = (TelecomManager) getSystemService(TELECOM_SERVICE);
            Bundle b = new Bundle();
            b.putBoolean(TelecomManager.EXTRA_START_CALL_WITH_SPEAKERPHONE, true);
            tm.placeCall(Uri.fromParts("tel", to, null), b);
            return true;
        } catch (Exception e) {
            try {
                startActivity(new Intent(Intent.ACTION_CALL, Uri.fromParts("tel", to, null)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                return true;
            } catch (Exception e2) { return false; }
        }
    }

    void falseAlarm() {
        if (!sent) return;
        boolean test = sentTest;
        boolean notify = smsSent;
        int ok = 0;
        if (!test && notify && has(Manifest.permission.SEND_SMS)) {
            JSONArray cs = cfg.optJSONArray("contacts");
            String msg = cfg.optString("falseMsg", "Estou bem, foi alarme falso do SOS Queda.");
            for (int i = 0; cs != null && i < cs.length(); i++) if (sms(num(cs.optJSONObject(i)), msg)) ok++;
        }
        if (!test) hist("Alarme falso", ok > 0 ? "Contatos avisados por SMS: “" + cfg.optString("falseMsg", "Estou bem") + "”" : "Marcado como alarme falso");
        endSent();
        try { JSONObject d = new JSONObject(); d.put("sms", ok > 0); d.put("test", test); emit("sos", "false", d); } catch (Exception e) { }
    }

    void closeSent() {
        if (!sent) return;
        endSent();
        emit("sos", "closed", null);
    }

    void endSent() {
        sent = false;
        h.removeCallbacks(watchCall);
        sirenOff();
        torch(false);
        clearAlarmNotif();
        update();
    }

    // ------------------------------------------------------------ sirene e lanterna

    volatile Thread siren;
    int savedVol = -1;

    void sirenOn() {
        if (siren != null || sirenStopped) return;
        final AudioManager am = (AudioManager) getSystemService(AUDIO_SERVICE);
        try {
            savedVol = am.getStreamVolume(AudioManager.STREAM_ALARM);
            am.setStreamVolume(AudioManager.STREAM_ALARM, am.getStreamMaxVolume(AudioManager.STREAM_ALARM), 0);
        } catch (Exception e) { }
        siren = new Thread(new Runnable() {
            @SuppressWarnings("deprecation")
            @Override public void run() {
                int rate = 22050, chunk = rate / 2;
                AudioTrack t = null;
                try {
                    t = new AudioTrack(AudioManager.STREAM_ALARM, rate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT,
                            Math.max(AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT), chunk * 2),
                            AudioTrack.MODE_STREAM);
                    t.play();
                    short[] buf = new short[chunk];
                    boolean up = true;
                    double ph = 0;
                    while (siren == Thread.currentThread()) {
                        boolean mute = inCall();
                        double f = up ? 960 : 640;
                        for (int i = 0; i < chunk; i++) {
                            ph += 2 * Math.PI * f / rate;
                            buf[i] = mute ? 0 : (short) (Math.sin(ph) >= 0 ? 12000 : -12000);
                        }
                        t.write(buf, 0, chunk);
                        up = !up;
                    }
                } catch (Exception e) {
                } finally {
                    if (t != null) { try { t.stop(); t.release(); } catch (Exception e) { } }
                }
            }
        });
        siren.start();
    }

    void sirenOff() {
        siren = null;
        if (savedVol >= 0) {
            try { ((AudioManager) getSystemService(AUDIO_SERVICE)).setStreamVolume(AudioManager.STREAM_ALARM, savedVol, 0); } catch (Exception e) { }
            savedVol = -1;
        }
    }

    boolean torchOn;
    final Runnable blinker = new Runnable() {
        @Override public void run() {
            if (!sent || sirenStopped) { torch(false); return; }
            torch(!torchOn);
            h.postDelayed(this, 500);
        }
    };

    void blink() { h.removeCallbacks(blinker); h.post(blinker); }

    void torch(boolean on) {
        if (!on) h.removeCallbacks(blinker);
        try {
            CameraManager cm = (CameraManager) getSystemService(CAMERA_SERVICE);
            for (String id : cm.getCameraIdList()) {
                Boolean f = cm.getCameraCharacteristics(id).get(CameraCharacteristics.FLASH_INFO_AVAILABLE);
                if (f != null && f) { cm.setTorchMode(id, on); torchOn = on; return; }
            }
        } catch (Exception e) { }
    }

    // ------------------------------------------------------------ fala

    void speak(String text, boolean flush) {
        if (tts == null || !ttsReady || text == null) return;
        try {
            String lang = trip != null ? trip.optString("lang", "pt-BR") : "pt-BR";
            Locale l = Locale.forLanguageTag(lang);
            if (tts.isLanguageAvailable(l) >= TextToSpeech.LANG_AVAILABLE) tts.setLanguage(l);
            Bundle p = new Bundle();
            p.putInt(TextToSpeech.Engine.KEY_PARAM_STREAM, AudioManager.STREAM_MUSIC);
            tts.speak(text, flush ? TextToSpeech.QUEUE_FLUSH : TextToSpeech.QUEUE_ADD, p, "rc" + System.nanoTime());
        } catch (Exception e) { }
    }

    // ------------------------------------------------------------ viagem: chuva no caminho

    JSONObject trip;
    double[][] tc;     // [lon, lat]
    double[] tcum;     // km
    double[][] tsegs;  // a, b, m, t(s), i
    double[][] ttk;    // km, s
    long[][] htime;    // por trecho: horas (s)
    int[][] hp;        // por trecho: chance (%)
    double tD;
    int tMin = 50, tHint = -1;
    double tAhead = 40, tNear = 4, tripKm;
    long tripStart, lastProg;
    String tripLine;
    final ArrayList<double[]> alerted = new ArrayList<double[]>(); // faixas de chuva já avisadas: {fimKm, perto(0/1), chance, quando}

    void tripLoad() {
        try {
            String s = sp.getString("trip", null);
            if (s == null) return;
            JSONObject t = new JSONObject(s);
            JSONArray c = t.getJSONArray("coords"), cum = t.getJSONArray("cum"), sg = t.getJSONArray("segs"), tk = t.getJSONArray("tk");
            tc = new double[c.length()][];
            tcum = new double[c.length()];
            for (int i = 0; i < c.length(); i++) {
                JSONArray p = c.getJSONArray(i);
                tc[i] = new double[]{p.getDouble(0), p.getDouble(1)};
                tcum[i] = cum.getDouble(i);
            }
            tsegs = new double[sg.length()][];
            for (int i = 0; i < sg.length(); i++) {
                JSONObject o = sg.getJSONObject(i);
                tsegs[i] = new double[]{o.getDouble("a"), o.getDouble("b"), o.getDouble("m"), o.getDouble("t"), o.getInt("i")};
            }
            ttk = new double[tk.length()][];
            for (int i = 0; i < tk.length(); i++) ttk[i] = new double[]{tk.getJSONArray(i).getDouble(0), tk.getJSONArray(i).getDouble(1)};
            if (tc.length < 2 || ttk.length < 1) throw new Exception("rota vazia");
            tD = t.getDouble("D");
            tMin = t.optInt("min", 50);
            tAhead = t.optDouble("ahead", 40);
            tNear = t.optDouble("near", 4);
            readHs(t.getJSONArray("hs"));
            boolean fresh = trip == null;
            trip = t;
            if (fresh) {
                tripStart = t.optLong("startedAt", System.currentTimeMillis());
                tripKm = 0; tHint = -1; alerted.clear(); tripLine = null;
                if (!t.has("startedAt")) {
                    t.put("startedAt", tripStart);
                    sp.edit().putString("trip", t.toString()).putBoolean("trip_speak", t.optBoolean("speak", true)).apply();
                    JSONObject x = t.optJSONObject("txt");
                    if (x != null && tripVoice()) speak(x.optString("start"), true);
                }
            }
            update();
            notifyMain();
        } catch (Exception e) {
            trip = null;
        }
    }

    void readHs(JSONArray hs) throws Exception {
        htime = new long[hs.length()][];
        hp = new int[hs.length()][];
        for (int i = 0; i < hs.length(); i++) {
            JSONObject o = hs.getJSONObject(i);
            JSONArray ti = o.getJSONArray("time"), p = o.getJSONArray("p");
            htime[i] = new long[ti.length()];
            hp[i] = new int[ti.length()];
            for (int k = 0; k < ti.length(); k++) { htime[i][k] = ti.getLong(k); hp[i][k] = p.isNull(k) ? 0 : p.getInt(k); }
        }
    }

    /** Narração dos alertas de chuva (4.3): o usuário pode desligar no app; o alarme de queda continua falando. */
    boolean tripVoice() { return sp.getBoolean("trip_speak", true); }

    void tripUpdate() {
        try {
            String s = sp.getString("trip_hs", null);
            if (s == null || trip == null) return;
            readHs(new JSONArray(s));
        } catch (Exception e) { }
    }

    void tripStop(boolean arrived) {
        if (trip == null) return;
        trip = null;
        sp.edit().remove("trip").remove("trip_hs").apply();
        ((NotificationManager) getSystemService(NOTIFICATION_SERVICE)).cancel(N_RAIN);
        try { JSONObject d = new JSONObject(); d.put("arrived", arrived); emit("trip", "end", d); } catch (Exception e) { }
        update();
        notifyMain();
    }

    static double hav(double lon1, double lat1, double lon2, double lat2) {
        double r = Math.PI / 180, dLa = (lat2 - lat1) * r, dLo = (lon2 - lon1) * r;
        double x = Math.sin(dLa / 2) * Math.sin(dLa / 2) + Math.cos(lat1 * r) * Math.cos(lat2 * r) * Math.sin(dLo / 2) * Math.sin(dLo / 2);
        return 2 * 6371000 * Math.asin(Math.sqrt(x));
    }

    double tAtKm(double km) {
        for (int i = 1; i < ttk.length; i++) {
            if (km <= ttk[i][0]) {
                double span = ttk[i][0] - ttk[i - 1][0];
                double f = span == 0 ? 0 : (km - ttk[i - 1][0]) / span;
                return ttk[i - 1][1] + (ttk[i][1] - ttk[i - 1][1]) * f;
            }
        }
        return ttk[ttk.length - 1][1];
    }

    /** Chance de chuva (%) do trecho no horário ts (segundos), ou -1 fora da previsão. */
    int probAt(int seg, double ts) {
        if (htime == null || seg < 0 || seg >= htime.length) return -1;
        long[] t = htime[seg];
        int[] p = hp[seg];
        if (t.length < 2 || ts > t[t.length - 1] || ts < t[0] - 3600) return -1;
        int i = 0;
        if (ts <= t[0]) i = 0;
        else if (ts >= t[t.length - 1]) i = t.length - 2;
        else while (i < t.length - 2 && t[i + 1] < ts) i++;
        double f = Math.min(1, Math.max(0, (ts - t[i]) / (double) (t[i + 1] - t[i])));
        return (int) Math.round(p[i] + (p[i + 1] - p[i]) * f);
    }

    void tripTick(Location l, long now) {
        if (tc == null || tc.length == 0 || ttk == null || ttk.length == 0) return;
        double lat = l.getLatitude(), lon = l.getLongitude();
        int n = tc.length, best = -1;
        double bd = 1e12;
        int from = tHint >= 0 ? Math.max(0, tHint - 40) : 0, to = tHint >= 0 ? Math.min(n, tHint + 800) : n;
        for (int i = from; i < to; i++) { double d = hav(lon, lat, tc[i][0], tc[i][1]); if (d < bd) { bd = d; best = i; } }
        if (tHint >= 0 && bd > 800) { tHint = -1; tripTick(l, now); return; }
        tHint = best;
        double km = tcum[best], off = bd / 1000;
        tripKm = Math.max(tripKm, km);
        // próxima chuva
        double t0 = tAtKm(km);
        int seg = -1, p = 0;
        double endKm = 0;
        double ahead = 0, ts = 0;
        if (off <= 3) {
            for (int s = 0; s < tsegs.length; s++) {
                double[] g = tsegs[s];
                if (g[1] <= km) continue;
                double a = Math.max(g[0], km) - km;
                if (a > tAhead) break;
                double eta = now / 1000.0 + (tAtKm(Math.max(g[2], km)) - t0);
                int pr = probAt((int) g[4], eta);
                if (pr >= tMin) {
                    seg = s; p = pr; ahead = a; ts = eta;
                    int e = s;
                    while (e < tsegs.length - 1) {
                        double[] q = tsegs[e + 1];
                        double eq = now / 1000.0 + (tAtKm(q[2]) - t0);
                        if (probAt((int) q[4], eq) >= tMin) e++; else break;
                    }
                    endKm = tsegs[e][1];
                    break;
                }
            }
        }
        JSONObject txt = trip.optJSONObject("txt");
        if (txt == null) txt = new JSONObject();
        if (seg >= 0) {
            boolean near = ahead <= tNear;
            double startKm = km + ahead;
            double[] z = null;
            for (double[] e : alerted) if (e[0] + 0.5 >= startKm) { z = e; break; }
            boolean fire = false;
            if (z == null) { alerted.add(new double[]{endKm, near ? 1 : 0, p, now}); fire = true; }
            else {
                z[0] = Math.max(z[0], endKm);
                if ((near && z[1] == 0 && now - z[3] > 90000) || p >= z[2] + 20) { fire = true; z[2] = Math.max(z[2], p); z[3] = now; }
                if (near) z[1] = 1;
            }
            if (fire) {
                String hhmm = hm(ts);
                String say = ahead < 0.05 ? txt.optString("rainHere") : ahead < 1 ? txt.optString("under1") : txt.optString("rain").replace("{km}", String.valueOf(Math.round(ahead)));
                if (tripVoice()) speak(say.replace("{p}", String.valueOf(p)).replace("{t}", hhmm), true);
                String show = (ahead < 0.05 ? txt.optString("showHere") : txt.optString("show").replace("{km}", ahead < 1 ? "menos de 1" : String.valueOf(Math.round(ahead))))
                        .replace("{p}", String.valueOf(p)).replace("{t}", hhmm.replace(":", "h"));
                rainNotif(show);
                try {
                    JSONObject d = new JSONObject();
                    d.put("km", ahead); d.put("p", p); d.put("ts", (long) (ts * 1000)); d.put("near", near);
                    emit("trip", "rain", d);
                } catch (Exception e) { }
            }
            tripLine = "Próxima chuva: " + (ahead < 1 ? "menos de 1" : String.valueOf(Math.round(ahead))) + " km, " + p + "%, por volta das " + hm(ts).replace(":", "h");
        } else tripLine = off > 1.5 ? "Fora da rota planejada" : "Sem chuva prevista nos próximos " + Math.round(tAhead) + " km";
        if (now - lastProg > 3000) {
            lastProg = now;
            notifyMain();
            try {
                JSONObject d = new JSONObject();
                d.put("km", km); d.put("D", tD); d.put("off", off); d.put("gps", true);
                if (seg >= 0) { JSONObject nx = new JSONObject(); nx.put("km", ahead); nx.put("p", p); nx.put("ts", (long) (ts * 1000)); d.put("next", nx); }
                emit("trip", "progress", d);
            } catch (Exception e) { }
        }
        if (tD - km < 0.3 && off < 0.5) {
            if (txt != null && tripVoice()) speak(txt.optString("arrived"), false);
            tripStop(true);
        }
    }

    static String hm(double tsSec) {
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis((long) (tsSec * 1000));
        return String.format(Locale.US, "%02d:%02d", c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.MINUTE));
    }

    void rainNotif(String text) {
        Notification.Builder b = builder(CH_RAIN).setContentTitle("Chuva no caminho").setContentText(text)
                .setStyle(new Notification.BigTextStyle().bigText(text)).setAutoCancel(true)
                .setVisibility(Notification.VISIBILITY_PUBLIC).setContentIntent(openApp(30, null));
        try { ((NotificationManager) getSystemService(NOTIFICATION_SERVICE)).notify(N_RAIN, b.build()); } catch (Exception e) { }
    }
}
