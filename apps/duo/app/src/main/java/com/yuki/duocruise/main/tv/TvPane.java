package com.yuki.duocruise.main.tv;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.MediaCodecInfo;
import android.media.MediaCodecList;
import android.media.MediaDrm;
import android.net.Uri;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.CookieManager;
import android.webkit.PermissionRequest;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;

import org.json.JSONObject;
import org.json.JSONTokener;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * 右(または左)の枠に置く TV 向け YouTube(youtube.com/tv を WebView で TV として開く)。
 *
 * <p>約束の API:{@code TvPane(Activity)}、{@link #view()}、{@link #onKey(KeyEvent)}、{@link #onResume()}、
 * {@link #onPause()}、{@link #destroy()}、{@link #status()}。追加で {@link #command(String)}(記録シートの指示用)。
 *
 * <p>iPhone の YouTube の送信ボタンに「Duo Cruise」を出すため、{@link DialServer} を起動・停止する。
 */
public final class TvPane {
    public static final String TV_URL = "https://www.youtube.com/tv";
    public static final String FRIENDLY_NAME = "Duo Cruise";

    /** YouTube に TV として見せる UA(3種)。どれが通るかは実機で決める。 */
    static final String[] UA_NAMES = {"Tizen", "Cobalt", "AndroidTV"};

    private static final long COOKIE_FLUSH_MS = 30_000;
    private static final long POLL_MS = 5_000;

    private final Activity act;
    private final Context app;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final SharedPreferences prefs;
    private final FrameLayout root;
    private WebView web;
    private View customView;
    private WebChromeClient.CustomViewCallback customCallback;

    private volatile DialServer dial;
    private WifiManager.MulticastLock multicastLock;

    private int uaIndex;
    private int uaAutoTries;
    private String lastUrl = "";
    private String loadState = "未読込";
    private String probeJava = "";
    private String probeWeb = "";
    private String playState = "";
    private boolean playing;
    private long lastQualityLog;
    private boolean destroyed;
    /**
     * ネットにつながらず読み込めなかったときの読み直し。機器の起動直後は回線(Wi-Fi・携帯)がまだ無く、
     * youtube.com/tv が ERR_INTERNET_DISCONNECTED で失敗して、右の枠が黒いまま戻らなかった(2026-12-05 01:07 の接続の記録)。
     * 回線が「使える(validated)」になった時と、念のための時計(3→6→12→24→30 秒)の早い方で読み直す。
     */
    private String retryUrl;
    private int retries;
    private boolean loadFailed;
    private android.net.ConnectivityManager.NetworkCallback netCb;
    private final Runnable retryNow = this::retryLoad;
    /** CarPlay の音(ナビなど)に合わせて下げている音量。1＝そのまま。 */
    private float duck = 1f;

    private final AudioManager audio;
    private AudioFocusRequest focusRequest;
    private boolean hasFocus, pausedForFocus;

    public TvPane(Activity activity) {
        this.act = activity;
        this.app = activity.getApplicationContext();
        this.prefs = app.getSharedPreferences("duo_tv", Context.MODE_PRIVATE);
        this.audio = (AudioManager) app.getSystemService(Context.AUDIO_SERVICE);
        this.uaIndex = Math.max(0, Math.min(UA_NAMES.length - 1, prefs.getInt("ua", 0)));
        root = new FrameLayout(activity);
        root.setBackgroundColor(Color.BLACK);
        buildWebView();
        web.loadUrl(startUrl());
        TvLog.state(app, "TV 枠を作成: UA=" + UA_NAMES[uaIndex] + " WebView=" + webViewVersion());
        main.postDelayed(cookieFlusher, COOKIE_FLUSH_MS);
        main.postDelayed(poller, POLL_MS);
        new Thread(this::probeJavaSide, "duo-tv-probe").start();
        startDial();
        startAudioWatch();
    }

    // ---------------- 約束の API ----------------

    public View view() { return root; }

    /** コマンダーのキーを YouTube へ。届けたら true。戻る=Esc、決定=Enter、上下左右=矢印。 */
    public boolean onKey(KeyEvent e) {
        if (web == null || destroyed) return false;
        lastUserAt = SystemClock.elapsedRealtime();
        // 再生・一時停止のキー(ステアリング等)は、TV 向けがキーとして受けないので、動画を直接操作する
        switch (e.getKeyCode()) {
            case KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE: case KeyEvent.KEYCODE_HEADSETHOOK:
                if (e.getAction() == KeyEvent.ACTION_UP) web.evaluateJavascript(
                        "(function(){var v=document.querySelector('video');if(!v)return;if(v.paused)v.play();else v.pause();})()", null);
                return true;
            case KeyEvent.KEYCODE_MEDIA_PLAY:
                if (e.getAction() == KeyEvent.ACTION_UP) playVideo();
                return true;
            case KeyEvent.KEYCODE_MEDIA_PAUSE:
                if (e.getAction() == KeyEvent.ACTION_UP) pauseVideo();
                return true;
            default: break;
        }
        // 再生中の戻る: TV 向けは操作の表示(再生バー)が出ていると 1 回目は表示を消すだけで、戻らなかった(2026-10-29)。
        // Esc を送り、まだ再生の画面(#/watch)なら 0.45 秒おきに最大 3 回まで送り直す(1 回の戻るで一覧へ)
        if (e.getKeyCode() == KeyEvent.KEYCODE_BACK) {
            if (e.getAction() == KeyEvent.ACTION_UP) back();
            return true;
        }
        KeyEvent k = translate(e);
        if (k == null) return false;
        // 操作すると TV 向けの操作の表示が出るので、アンビエントを 6 秒止める(表示を隠さない)
        if (e.getAction() == KeyEvent.ACTION_DOWN) web.evaluateJavascript("if(window.__duoAmb)__duoAmb.hold=Date.now()+6000", null);
        if (!web.hasFocus()) web.requestFocus();
        web.dispatchKeyEvent(k);
        return true;
    }

    /**
     * タッチパッドの iPhone のキーボードで確定した文字を打つ。英数字は1文字ずつキーとして、
     * キーにできない文字(日本語など)はまとめて1つの「文字の出来事」として、ページへ渡す。
     */
    public void typeText(String text) {
        if (web == null || destroyed || text.isEmpty()) return;
        lastUserAt = SystemClock.elapsedRealtime();
        if (!web.hasFocus()) web.requestFocus();
        android.view.KeyCharacterMap map = android.view.KeyCharacterMap.load(android.view.KeyCharacterMap.VIRTUAL_KEYBOARD);
        KeyEvent[] keys = map.getEvents(text.toCharArray());
        if (keys != null) { for (KeyEvent k : keys) web.dispatchKeyEvent(k); return; }
        web.dispatchKeyEvent(new KeyEvent(SystemClock.uptimeMillis(), text, android.view.KeyCharacterMap.VIRTUAL_KEYBOARD, 0));
    }

    /** 再生の画面から出るまで、間をあけて Esc を送り直す(残り n 回)。 */
    private void leaveWatch(int n) {
        if (n <= 0) return;
        main.postDelayed(() -> {
            if (web == null || destroyed) return;
            web.evaluateJavascript("location.href", h -> {
                if (h != null && h.contains("/watch")) { escape(); leaveWatch(n - 1); }
            });
        }, 450);
    }

    /**
     * TV 向け YouTube の「戻る」。再生中(/watch)は操作の表示が出ていると 1 回目で戻らないので、
     * 一覧へ戻るまで 0.45 秒おきに最大 3 回 Esc を送り直す。ハードの戻るキーとコマンダー割り当ての両方から使う。
     */
    public void back() {
        if (web == null || destroyed) return;
        if (!web.hasFocus()) web.requestFocus();
        web.evaluateJavascript("location.href", h -> {
            escape();
            if (h != null && h.contains("/watch")) leaveWatch(3);
        });
    }

    /** Esc を 1 回(TV 向けの「戻る」)。 */
    private void escape() {
        if (web == null || destroyed) return;
        long t = SystemClock.uptimeMillis();
        web.dispatchKeyEvent(new KeyEvent(t, t, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ESCAPE, 0));
        web.dispatchKeyEvent(new KeyEvent(t, SystemClock.uptimeMillis(), KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ESCAPE, 0));
    }

    /** タッチパッドからの1つのキー(消す・改行など)を、そのままページへ渡す。 */
    public void typeKey(int code) {
        if (web == null || destroyed) return;
        lastUserAt = SystemClock.elapsedRealtime();
        if (!web.hasFocus()) web.requestFocus();
        long t = SystemClock.uptimeMillis();
        web.dispatchKeyEvent(new KeyEvent(t, t, KeyEvent.ACTION_DOWN, code, 0));
        web.dispatchKeyEvent(new KeyEvent(t, SystemClock.uptimeMillis(), KeyEvent.ACTION_UP, code, 0));
    }

    // 2本指スクロール: TV 向けは矢印キーで項目を移動する(指でのスクロールは効かない)
    private float scrollAccX, scrollAccY;
    private static final float SCROLL_NOTCH = 36f;

    public void scroll(float dx, float dy) {
        scrollAccX += dx; scrollAccY += dy;
        // 大きく動いている向きだけを矢印にする(斜めで両方出ないように)
        if (Math.abs(scrollAccY) >= Math.abs(scrollAccX)) {
            while (scrollAccY >= SCROLL_NOTCH) { typeKey(KeyEvent.KEYCODE_DPAD_DOWN); scrollAccY -= SCROLL_NOTCH; }
            while (scrollAccY <= -SCROLL_NOTCH) { typeKey(KeyEvent.KEYCODE_DPAD_UP); scrollAccY += SCROLL_NOTCH; }
        } else {
            // 左右は、指を動かした向きに選択が動くよう入れ替え(2026-10-28 実機で左右が逆だった)
            while (scrollAccX >= SCROLL_NOTCH) { typeKey(KeyEvent.KEYCODE_DPAD_LEFT); scrollAccX -= SCROLL_NOTCH; }
            while (scrollAccX <= -SCROLL_NOTCH) { typeKey(KeyEvent.KEYCODE_DPAD_RIGHT); scrollAccX += SCROLL_NOTCH; }
        }
    }

    public void scrollEnd() { scrollAccX = 0; scrollAccY = 0; }

    public void onResume() {
        if (web == null) return;
        web.onResume();
        web.resumeTimers();
    }

    /** 画面が後ろに回っても再生は止めない(音を続ける)。ログインが消えないよう Cookie を保存する。 */
    public void onPause() {
        flushCookies();
    }

    public void destroy() {
        if (destroyed) return;
        destroyed = true;
        main.removeCallbacksAndMessages(null);
        stopNetWatch();
        stopDial();
        stopAudioWatch();
        abandonFocus();
        flushCookies();
        if (web != null) {
            root.removeAllViews();
            web.destroy();
            web = null;
        }
        TvLog.log(app, "TV 枠を閉じました");
    }

    /** 今の状態(1行)。 */
    public String status() {
        return "TV: UA=" + UA_NAMES[uaIndex] + " 読込=" + loadState + " URL=" + shortUrl(lastUrl)
                + (playState.isEmpty() ? "" : " 再生=" + playState)
                + " | " + (dial == null ? "DIAL 未起動" : dial.status())
                + (probeJava.isEmpty() ? "" : " | 端末=" + probeJava)
                + (probeWeb.isEmpty() ? "" : " | ページ=" + probeWeb);
    }

    /**
     * 記録シートの指示(「com.yuki.duocruise.main:tv-…」)を受ける。結果は kind=result でも送る。
     * tv-status / tv-ua(一覧) / tv-ua:0〜2(UA を変えて読み直す) / tv-reload / tv-home / tv-probe / tv-dial-restart
     */
    public String command(String cmd) {
        String c = cmd == null ? "" : cmd.trim();
        String r;
        if (c.equals("tv-status")) {
            r = status();
        } else if (c.equals("tv-ua")) {
            StringBuilder b = new StringBuilder("UA: 今=" + uaIndex + "(" + UA_NAMES[uaIndex] + ")");
            for (int i = 0; i < UA_NAMES.length; i++) b.append(" / ").append(i).append('=').append(UA_NAMES[i]);
            r = b.toString();
        } else if (c.startsWith("tv-ua:")) {
            try {
                int i = Integer.parseInt(c.substring(6).trim());
                if (i < 0 || i >= UA_NAMES.length) throw new NumberFormatException();
                setUa(i, true);
                uaAutoTries = UA_NAMES.length; // 手で選んだら自動の切り替えはしない
                r = "UA を " + UA_NAMES[i] + " にして読み直します";
            } catch (NumberFormatException e) {
                r = "番号は 0〜" + (UA_NAMES.length - 1);
            }
        } else if (c.startsWith("tv-ambient:")) {
            setAmbient(c.endsWith("1")); // 確かめる用(本体の設定は変えない。次に設定が変わると設定の値に戻る)
            r = "アンビエント: " + (ambient ? "オン" : "オフ");
        } else if (c.equals("tv-reload")) {
            if (web != null) web.reload();
            r = "読み直します";
        } else if (c.equals("tv-home")) {
            if (web != null) web.loadUrl(TV_URL);
            r = "TV 向けのホームを開きます";
        } else if (c.equals("tv-probe")) {
            probeWebSide();
            new Thread(this::probeJavaSide, "duo-tv-probe").start();
            r = "確認を始めました(結果は state で届きます)";
        } else if (c.equals("tv-dial-restart")) {
            stopDial();
            startDial();
            r = "DIAL を起動し直しました";
        } else {
            r = "知らない指示: " + c;
        }
        TvLog.result(app, c + " → " + r);
        return r;
    }

    // ---------------- WebView ----------------

    @SuppressLint("SetJavaScriptEnabled")
    private void buildWebView() {
        if ((app.getApplicationInfo().flags & ApplicationInfo.FLAG_DEBUGGABLE) != 0) {
            WebView.setWebContentsDebuggingEnabled(true);
        }
        web = new KeepPlayingWebView(act);
        // 画面に直に触れた時刻(止まった原因を「分からない」にしないため)。触れた操作はそのままページへ渡す
        web.setOnTouchListener((v, e) -> {
            if (e.getActionMasked() == android.view.MotionEvent.ACTION_DOWN) lastTouchAt = SystemClock.elapsedRealtime();
            return false;
        });
        web.setBackgroundColor(Color.BLACK);
        web.setFocusable(true);
        web.setFocusableInTouchMode(true);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setUserAgentString(uaString(uaIndex));
        s.setLoadWithOverviewMode(true);
        s.setUseWideViewPort(true);
        s.setTextZoom(100);
        s.setSupportMultipleWindows(false);
        CookieManager.getInstance().setAcceptCookie(true);
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, true);
        web.setWebChromeClient(new Chrome());
        web.setWebViewClient(new Client());
        root.addView(web, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    /** 描画の処理が落ちたとき、WebView を作り直して開き直す(アプリごと落ちないように)。 */
    private void rebuildWebView(String why) {
        TvLog.error(app, "WebView を作り直します: " + why);
        if (web != null) {
            root.removeView(web);
            try { web.destroy(); } catch (Exception ignored) { }
            web = null;
        }
        if (destroyed) return;
        buildWebView();
        web.loadUrl(TV_URL);
    }

    // ---------------- ネットが無くて読めなかった時の読み直し ----------------

    private void scheduleRetry(String url) {
        if (destroyed) return;
        retryUrl = url;
        long wait = TvRetry.delayMs(retries);
        com.yuki.duocruise.main.ConnLog.event("youtube", "retry-wait", "tries", retries, "waitS", wait / 1000);
        main.removeCallbacks(retryNow);
        main.postDelayed(retryNow, wait);
        startNetWatch();
    }

    private void retryLoad() {
        if (destroyed || web == null || retryUrl == null) return;
        main.removeCallbacks(retryNow);
        retries++;
        TvLog.state(app, "読み直します(" + retries + " 回目)");
        web.loadUrl(retryUrl);
    }

    /** 既定の回線が「使える」になったら、少し待って(切り替わりの揺れを避けて)読み直す。 */
    private void startNetWatch() {
        if (netCb != null) return;
        try {
            android.net.ConnectivityManager cm = (android.net.ConnectivityManager) app.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm == null) return;
            netCb = new android.net.ConnectivityManager.NetworkCallback() {
                @Override public void onCapabilitiesChanged(android.net.Network n, android.net.NetworkCapabilities c) {
                    if (!c.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED)) return;
                    main.post(() -> {
                        if (destroyed || retryUrl == null) return;
                        main.removeCallbacks(retryNow);
                        main.postDelayed(retryNow, 500);
                    });
                }
            };
            cm.registerDefaultNetworkCallback(netCb, main);
        } catch (Throwable t) {
            netCb = null;
            TvLog.error(app, "回線の見張りを始められません: " + t);
        }
    }

    private void stopNetWatch() {
        if (netCb == null) return;
        try {
            android.net.ConnectivityManager cm = (android.net.ConnectivityManager) app.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm != null) cm.unregisterNetworkCallback(netCb);
        } catch (Throwable ignored) { }
        netCb = null;
    }

    private final class Client extends WebViewClient {
        @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
            String scheme = r.getUrl().getScheme();
            if ("http".equals(scheme) || "https".equals(scheme)) return false;
            TvLog.log(app, "外のアプリへ飛ぶ読み込みを止めました: " + scheme);
            return true;
        }

        @Override public void onPageStarted(WebView v, String url, Bitmap favicon) {
            keepVisible(v);
            loadState = "読込中";
            loadFailed = false;
        }

        @Override public void onPageFinished(WebView v, String url) {
            if (v != web) return;
            if (loadFailed) return; // 失敗の画面(読み直しを待っている)
            if (retries > 0) {
                com.yuki.duocruise.main.ConnLog.event("youtube", "recovered", "tries", retries);
                TvLog.state(app, "ネットにつながったので読み込めました(読み直し " + retries + " 回目)");
            }
            retries = 0;
            retryUrl = null;
            main.removeCallbacks(retryNow);
            stopNetWatch();
            lastUrl = url == null ? "" : url;
            boolean onTv = isTvUrl(lastUrl);
            loadState = onTv ? "TV 向け" : "TV 向けでない";
            TvLog.state(app, "読み込み完了: UA=" + UA_NAMES[uaIndex] + " URL=" + shortUrl(lastUrl) + (onTv ? "" : " (TV 向けから外れた)"));
            flushCookies();
            if (onTv) {
                if (prefs.getInt("ua", -1) != uaIndex) prefs.edit().putInt("ua", uaIndex).apply();
                main.postDelayed(TvPane.this::probeWebSide, 4000);
            } else if (isBrowserYouTube(lastUrl) && uaAutoTries < UA_NAMES.length - 1) {
                // ブラウザと判定されて普通の YouTube に飛ばされた → 次の UA で試す
                uaAutoTries++;
                int next = (uaIndex + 1) % UA_NAMES.length;
                TvLog.error(app, "TV 向けから外された(UA=" + UA_NAMES[uaIndex] + ")。次は " + UA_NAMES[next] + " で試します");
                setUa(next, true);
            }
        }

        @Override public void onReceivedError(WebView v, WebResourceRequest r, WebResourceError e) {
            if (r.isForMainFrame()) {
                loadState = "失敗";
                com.yuki.duocruise.main.ConnLog.ytError("読み込み失敗 " + e.getErrorCode() + " " + e.getDescription());
                TvLog.error(app, "読み込み失敗: " + e.getErrorCode() + " " + e.getDescription() + " URL=" + shortUrl(r.getUrl().toString()));
                if (v == web && TvRetry.isNetError(e.getErrorCode())) {
                    loadFailed = true;
                    scheduleRetry(r.getUrl().toString());
                }
            }
        }

        @Override public boolean onRenderProcessGone(WebView v, RenderProcessGoneDetail d) {
            if (v != web) return true;
            final String why = d.didCrash() ? "クラッシュ" : "メモリ不足で止められた";
            com.yuki.duocruise.main.ConnLog.ytError("WebView の描画が止まった: " + why);
            main.post(() -> rebuildWebView(why));
            return true;
        }
    }

    private final class Chrome extends WebChromeClient {
        /** DRM(Widevine)だけを許可。カメラ・マイク等は断る。 */
        @Override public void onPermissionRequest(PermissionRequest r) {
            List<String> ok = new ArrayList<>();
            for (String res : r.getResources()) {
                if (PermissionRequest.RESOURCE_PROTECTED_MEDIA_ID.equals(res)) ok.add(res);
            }
            if (ok.isEmpty()) {
                r.deny();
                TvLog.log(app, "許可の求めを断りました: " + String.join(",", r.getResources()));
            } else {
                r.grant(ok.toArray(new String[0]));
            }
        }

        /** 全画面の求めは、この枠の中いっぱいに出す。 */
        @Override public void onShowCustomView(View v, CustomViewCallback cb) {
            if (customView != null) { cb.onCustomViewHidden(); return; }
            customView = v;
            customCallback = cb;
            root.addView(v, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            if (web != null) web.setVisibility(View.INVISIBLE);
        }

        @Override public void onHideCustomView() {
            if (customView != null) root.removeView(customView);
            customView = null;
            if (customCallback != null) customCallback.onCustomViewHidden();
            customCallback = null;
            if (web != null) web.setVisibility(View.VISIBLE);
        }

        /** 再生前の灰色の再生ボタン画像を出さない。 */
        @Override public Bitmap getDefaultVideoPoster() {
            Bitmap b = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888);
            b.eraseColor(Color.BLACK);
            return b;
        }
    }

    // ---------------- ユーザーエージェント(UA) ----------------

    private void setUa(int i, boolean reload) {
        uaIndex = i;
        prefs.edit().putInt("ua", i).apply();
        if (web == null) return;
        web.getSettings().setUserAgentString(uaString(i));
        TvLog.state(app, "UA を " + UA_NAMES[i] + " に変更");
        if (reload) web.loadUrl(TV_URL);
    }

    static String uaString(int i) {
        switch (i) {
            case 1: // Cobalt(本物の TV が使う実行環境)風
                return "Mozilla/5.0 (Linux armeabi-v7a; Android 13) Cobalt/25.lts.1.1034943-gold (unlike Gecko) v8/8.8.278.17-jit gles Starboard/15, "
                        + "Ottocast_SM6225_2025/13 (Ottocast, P3Pro, Wireless)";
            case 2: { // Android TV の Chrome 風(前回の CrKey は Chromecast と誤認されるので外した)
                String v = webViewVersion();
                if (v.isEmpty() || v.equals("?")) v = "101.0.4951.61";
                return "Mozilla/5.0 (Linux; Android 13; Android TV) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/" + v + " Safari/537.36";
            }
            default: // Samsung の TV(Tizen)風
                return "Mozilla/5.0 (SMART-TV; LINUX; Tizen 6.0) AppleWebKit/537.36 (KHTML, like Gecko) 85.0.4183.93/6.0 TV Safari/537.36";
        }
    }

    static String webViewVersion() {
        try {
            PackageInfo p = WebView.getCurrentWebViewPackage();
            return p == null ? "?" : p.versionName;
        } catch (Exception e) {
            return "?";
        }
    }

    static boolean isTvUrl(String url) {
        try {
            Uri u = Uri.parse(url);
            String path = u.getPath() == null ? "" : u.getPath();
            return isYouTubeHost(url) && (path.equals("/tv") || path.startsWith("/tv/"));
        } catch (Exception e) {
            return false;
        }
    }

    /** ブラウザ向けの YouTube(TV 向けから飛ばされた先)。同意画面などは含めない。 */
    static boolean isBrowserYouTube(String url) {
        try {
            String h = Uri.parse(url).getHost();
            return "www.youtube.com".equals(h) || "m.youtube.com".equals(h) || "youtube.com".equals(h);
        } catch (Exception e) {
            return false;
        }
    }

    static boolean isYouTubeHost(String url) {
        try {
            String h = Uri.parse(url).getHost();
            return h != null && (h.equals("youtube.com") || h.endsWith(".youtube.com"));
        } catch (Exception e) {
            return false;
        }
    }

    // ---------------- キー ----------------

    /** 戻る→Esc、決定→Enter。上下左右・メディアキーはそのまま。それ以外は渡さない(null)。 */
    static KeyEvent translate(KeyEvent e) {
        int code = e.getKeyCode();
        switch (code) {
            case KeyEvent.KEYCODE_BACK:
                code = KeyEvent.KEYCODE_ESCAPE;
                break;
            case KeyEvent.KEYCODE_DPAD_CENTER:
                code = KeyEvent.KEYCODE_ENTER;
                break;
            case KeyEvent.KEYCODE_DPAD_UP: case KeyEvent.KEYCODE_DPAD_DOWN:
            case KeyEvent.KEYCODE_DPAD_LEFT: case KeyEvent.KEYCODE_DPAD_RIGHT:
            case KeyEvent.KEYCODE_ENTER: case KeyEvent.KEYCODE_ESCAPE:
            case KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE: case KeyEvent.KEYCODE_MEDIA_PLAY:
            case KeyEvent.KEYCODE_MEDIA_PAUSE: case KeyEvent.KEYCODE_MEDIA_NEXT:
            case KeyEvent.KEYCODE_MEDIA_PREVIOUS: case KeyEvent.KEYCODE_MEDIA_FAST_FORWARD:
            case KeyEvent.KEYCODE_MEDIA_REWIND: case KeyEvent.KEYCODE_TAB:
                break;
            default:
                return null;
        }
        return new KeyEvent(e.getDownTime(), SystemClock.uptimeMillis(), e.getAction(), code, e.getRepeatCount(), e.getMetaState());
    }

    // ---------------- Cookie・状態の定期チェック ----------------

    private void flushCookies() {
        try { CookieManager.getInstance().flush(); } catch (Exception ignored) { }
    }

    private final Runnable cookieFlusher = new Runnable() {
        @Override public void run() {
            if (destroyed) return;
            flushCookies();
            main.postDelayed(this, COOKIE_FLUSH_MS);
        }
    };

    private static final String POLL_JS =
            "(function(){var v=document.querySelector('video');"
            + "var m=(location.hash||'').match(/[?&]v=([\\w-]{11})/),id=m?m[1]:'';"
            + "if(!v)return JSON.stringify({nv:1,id:id});"
            + "var q=v.getVideoPlaybackQuality?v.getVideoPlaybackQuality():null;"
            + "return JSON.stringify({p:!v.paused&&!v.ended,w:v.videoWidth,h:v.videoHeight,"
            + "d:q?q.droppedVideoFrames:-1,f:q?q.totalVideoFrames:-1,m:v.muted,id:id,t:v.currentTime,"
            + "rs:v.readyState,sk:v.seeking,en:v.ended,vol:Math.round(v.volume*100),rate:v.playbackRate,"
            + "va:window.__duoVoiceActive?(window.__duoVoiceActive()?1:0):0,"
            + "ec:v.error?v.error.code:0,em:v.error?(v.error.message||''):''});})()";


    /**
     * アンビエント: YouTube の枠より動画が細いとき(マップクローズなどで上下に黒い帯が出るとき)、
     * 帯を動画の色の光で埋める。中身は assets/tv-ambient.js(見え方の決まりもそこに書いてある)。
     * オン・オフは本体の設定(画面 → YouTube の余白を光で)から setAmbient で受ける。
     */
    private String ambientJs;
    private boolean ambient = true;

    public void setAmbient(boolean on) {
        ambient = on;
        injectAmbient();
    }

    private void injectAmbient() {
        if (web == null || destroyed) return;
        if (ambientJs == null) {
            try (java.io.InputStream in = app.getAssets().open("tv-ambient.js")) {
                java.io.ByteArrayOutputStream o = new java.io.ByteArrayOutputStream();
                byte[] buf = new byte[8192]; int n;
                while ((n = in.read(buf)) > 0) o.write(buf, 0, n);
                ambientJs = o.toString("UTF-8");
            } catch (Exception e) {
                ambientJs = "";
                TvLog.error(app, "アンビエントを読めません: " + e);
            }
        }
        if (!ambientJs.isEmpty()) web.evaluateJavascript(ambientJs + "(" + ambient + ")", null);
    }

    private final Runnable poller = new Runnable() {
        @Override public void run() {
            if (destroyed) return;
            if (web != null) web.evaluateJavascript(POLL_JS, TvPane.this::onPoll);
            injectAmbient(); // 読み直しで消えても次の確認で戻る(2回目以降は設定を渡すだけ)
            keepVisible(web);
            if (voiceOn) sendVoice(); // ナビの声の間にページが読み直されても、無音・スローに戻す
            // 動画が切り替わると音量が戻ることがあるので、下げている間は5秒ごとにかけ直す
            if (web != null && duck < 1f && !voiceOn) web.evaluateJavascript(
                    "(function(){var v=document.querySelector('video');"
                    + "if(v&&!window.__duoFade&&!(window.__duoVoiceActive&&window.__duoVoiceActive()))v.volume=" + duck + ";})()", null);
            main.postDelayed(this, POLL_MS);
        }
    };

    private void onPoll(String raw) {
        try {
            Object v = new JSONTokener(raw).nextValue();
            if (!(v instanceof String) || ((String) v).isEmpty()) return;
            JSONObject o = new JSONObject((String) v);
            remember(o);
            if (o.optInt("nv") == 1) { com.yuki.duocruise.main.ConnLog.yt("no-video", null, null); return; }
            boolean p = o.optBoolean("p");
            String res = o.optInt("w") + "x" + o.optInt("h");
            if (o.optInt("w") > 0 && o.optInt("h") > 0) { videoW = o.optInt("w"); videoH = o.optInt("h"); }
            int dropped = o.optInt("d", -1), total = o.optInt("f", -1);
            String now = (p ? "再生中 " : "停止 ") + res + (o.optBoolean("m") ? " 消音" : "");
            // 接続の記録: 再生・一時停止・読み込み待ち・エラー(MediaError の番号と文)・画質
            int ec = o.optInt("ec");
            String ytState = ec != 0 ? "error" : o.optBoolean("en") ? "ended"
                    : (!o.optBoolean("p") && o.optInt("rs", 4) < 3 && !o.optBoolean("sk")) ? "paused"
                    : (o.optInt("rs", 4) < 3 || o.optBoolean("sk")) ? "loading" : p ? "playing" : "paused";
            com.yuki.duocruise.main.ConnLog.yt(ytState, res, ec != 0 ? "MediaError " + ec + " " + o.optString("em") : null);
            String media = "vol=" + o.optInt("vol", -1) + " rate=" + o.optDouble("rate", 1) + (o.optBoolean("m") ? " 消音" : "")
                    + (!com.yuki.duocruise.main.ConnLog.screenVisible ? " 画面が隠れている" : "") + (o.optInt("va") == 1 ? " 声の対応中" : "");
            com.yuki.duocruise.main.ConnLog.ytMedia(media);
            checkSilent(p, o, media);
            if (playing && !p && !o.optBoolean("en") && ec == 0) notePause(o, media);
            boolean changed = !now.equals(playState);
            playState = now;
            if (changed) TvLog.state(app, "再生の状態: " + now);
            long t = SystemClock.elapsedRealtime();
            if (p && total > 0 && t - lastQualityLog > 60_000) {
                lastQualityLog = t;
                TvLog.state(app, String.format(Locale.ROOT, "画質: %s 落ちたコマ %d/%d (%.1f%%)", res, dropped, total, 100.0 * dropped / total));
            }
            if (p != playing) {
                playing = p;
                // 音の主導権(オーディオフォーカス)は WebView(Chromium)自身が管理する。
                // ここで Duo が取りに行くと、WebView の再生から主導権を奪ってしまい、
                // 「再生して1〜2秒で止まる」を起こしていた(2026-10-28 DevTools で確定)。だから何もしない。
            }
        } catch (Exception ignored) {
            // ページ切り替え中など
        }
    }

    // ---------------- 画面が隠れても再生を続ける ----------------

    /**
     * 窓が隠れても、WebView(Chromium)には「見えている」と伝える WebView。
     * Android の Chromium は、窓が隠れると動画を自分で一時停止する(ページの pause() を通らない。
     * 2026-12-05 エミュレーターで確認: 設定アプリを前に出すと pause の出来事だけが出て止まり、戻すと再開)。
     * 車では Duo Cruise の上に更新アプリの確認・OTTO のボタン帯のホームなどが出るたびに、YouTube の音が止まっていた。
     */
    static final class KeepPlayingWebView extends WebView {
        KeepPlayingWebView(Context c) { super(c); }

        @Override protected void onWindowVisibilityChanged(int visibility) {
            if (visibility != View.VISIBLE) com.yuki.duocruise.main.ConnLog.event("youtube", "window-hidden-kept", "v", visibility);
            super.onWindowVisibilityChanged(View.VISIBLE);
        }
    }

    /**
     * ページから見て、いつも「見えている」ことにする。
     * 2026-12-05 エミュレーター(1480×480)で再現: Duo Cruise の上に別の画面(設定・更新アプリの確認・OTTO の
     * フローティングボールのホームなど)が出ると、WebView のページが visibilityState=hidden になり、
     * TV 向け YouTube は再生の画面(#/watch)を離れてホームへ戻り、動画を捨てていた(pause の出来事も出ずに音が止まる)。
     * document.hidden・visibilityState を「見えている」に固定し、visibilitychange をページへ渡さない。
     * 読み込みの始まり・終わりと 5 秒ごとの確認で入れ直す(何度入れても 1 回だけ効く)。
     */
    static final String KEEP_VISIBLE_JS = "(function(){if(window.__duoVisible)return;window.__duoVisible=1;"
            + "try{Object.defineProperty(Document.prototype,'hidden',{configurable:true,get:function(){return false;}});"
            + "Object.defineProperty(Document.prototype,'visibilityState',{configurable:true,get:function(){return 'visible';}});"
            + "Object.defineProperty(Document.prototype,'webkitHidden',{configurable:true,get:function(){return false;}});"
            + "Object.defineProperty(Document.prototype,'webkitVisibilityState',{configurable:true,get:function(){return 'visible';}});}catch(e){}"
            + "var stop=function(e){e.stopImmediatePropagation();};"
            + "['visibilitychange','webkitvisibilitychange','pagehide','freeze'].forEach(function(n){"
            + "window.addEventListener(n,stop,true);document.addEventListener(n,stop,true);});"
            + "window.addEventListener('blur',stop,true);})()";

    private void keepVisible(WebView v) {
        if (v != null && !destroyed) v.evaluateJavascript(KEEP_VISIBLE_JS, null);
    }

    // ---------------- 音が止まった時の原因の記録と、取り残された無音の戻し ----------------

    /** 利用者がコマンダー・タッチパッドで YouTube を操作した時刻(一時停止の原因を見分ける)。 */
    private long lastUserAt;
    /** Duo Cruise 自身が止めた/動かした時刻(電話・Siri の一時停止など)。 */
    private long lastDuoAt;
    /** 利用者が YouTube の画面に直に触れた時刻。 */
    private long lastTouchAt;
    private int silentPolls;

    /**
     * 再生中→停止になった(終わり・エラーでない)。誰が止めたかを接続の記録に残す:
     * 利用者の操作(3 秒以内) / Duo Cruise(電話・Siri・ナビの声。2 秒以内) / 画面に触れた(3 秒以内) /
     * CarPlay を出した・隠した(5 秒以内) / 画面が隠れていた / 分からない(iPhone の YouTube・他のアプリの音など)。
     * 2026-12-05 の走行で、CarPlay を隠した前後に「分からない」で 1 回止まった。触れた・隠したを見分けて次に原因を絞る。
     */
    private void notePause(JSONObject o, String media) {
        long now = SystemClock.elapsedRealtime();
        String by = now - lastDuoAt < 2_000 || held || (voiceOn && voicePause) ? "duo"
                : now - lastUserAt < 3_000 ? "user"
                : now - lastTouchAt < 3_000 ? "touch"
                : now - com.yuki.duocruise.main.ConnLog.layoutAt < 5_000 ? "layout"
                : !com.yuki.duocruise.main.ConnLog.screenVisible ? "hidden" : "unknown";
        com.yuki.duocruise.main.ConnLog.event("youtube", "pause-cause", "by", by, "media", media,
                "players", otherPlayers, "out", outputs);
        TvLog.state(app, "再生が止まった: 原因=" + by + " " + media + " 他の音=" + otherPlayers + " 出力=" + outputs);
    }

    /**
     * 再生中なのに音が出ない状態(音量 0・消音・スロー)が、ナビの声の間でも音量を下げる理由も無いのに 2 回続いた(約 10 秒)。
     * 記録に残し、ナビの声の間を終わらせて音量を戻す(声の終わりの知らせを取りこぼしても、音が戻らないままにしない)。
     */
    private void checkSilent(boolean p, JSONObject o, String media) {
        boolean silent = p && (o.optBoolean("m") || o.optInt("vol", 100) <= 2 || o.optDouble("rate", 1) < 0.2
                || o.optInt("va") == 1);
        boolean meant = voiceOn || duck <= 0.05f || held;
        if (!silent || meant) { silentPolls = 0; return; }
        if (++silentPolls < 2) return;
        silentPolls = 0;
        com.yuki.duocruise.main.ConnLog.event("youtube", "silent-heal", "media", media, "duck", Math.round(duck * 100));
        TvLog.error(app, "再生中なのに音が出ない状態が続いたので戻します: " + media);
        if (web == null) return;
        web.evaluateJavascript("(function(){if(window.__duoVoice)window.__duoVoice(false,{base:" + duck + ",mode:'slow'});"
                + "var v=document.querySelector('video');if(!v)return;if(v.playbackRate<0.2)v.playbackRate=1;"
                + "if(v.muted)v.muted=false;if(v.volume<0.03)v.volume=" + duck + ";})()", null);
    }

    // ---------------- ほかのアプリの音・音の出口(記録用) ----------------

    /** いま鳴っている(このアプリ以外も含む)音の使い道の一覧。例「media,navigation」。 */
    private volatile String otherPlayers = "";
    /** 音の出口(スピーカー・Bluetooth・USB など)。 */
    private volatile String outputs = "";
    private AudioManager.AudioPlaybackCallback playbackCb;
    private android.media.AudioDeviceCallback deviceCb;

    private void startAudioWatch() {
        if (audio == null) return;
        try {
            playbackCb = new AudioManager.AudioPlaybackCallback() {
                @Override public void onPlaybackConfigChanged(List<android.media.AudioPlaybackConfiguration> configs) {
                    String now = players(configs);
                    if (now.equals(otherPlayers)) return;
                    otherPlayers = now;
                    com.yuki.duocruise.main.ConnLog.event("youtube", "players", "list", now);
                }
            };
            audio.registerAudioPlaybackCallback(playbackCb, main);
            otherPlayers = players(audio.getActivePlaybackConfigurations());
            deviceCb = new android.media.AudioDeviceCallback() {
                @Override public void onAudioDevicesAdded(android.media.AudioDeviceInfo[] added) { outputsChanged("added"); }
                @Override public void onAudioDevicesRemoved(android.media.AudioDeviceInfo[] removed) { outputsChanged("removed"); }
            };
            audio.registerAudioDeviceCallback(deviceCb, main);
        } catch (Throwable t) {
            TvLog.error(app, "音の様子を見る準備に失敗: " + t);
        }
    }

    private void stopAudioWatch() {
        if (audio == null) return;
        try { if (playbackCb != null) audio.unregisterAudioPlaybackCallback(playbackCb); } catch (Throwable ignored) { }
        try { if (deviceCb != null) audio.unregisterAudioDeviceCallback(deviceCb); } catch (Throwable ignored) { }
        playbackCb = null;
        deviceCb = null;
    }

    private void outputsChanged(String how) {
        StringBuilder b = new StringBuilder();
        for (android.media.AudioDeviceInfo d : audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS)) {
            if (b.length() > 0) b.append(',');
            b.append(d.getType());
        }
        String now = b.toString();
        if (now.equals(outputs)) return;
        outputs = now;
        com.yuki.duocruise.main.ConnLog.event("youtube", "outputs", "how", how, "types", now);
    }

    /** 鳴っている音の使い道(USAGE_*)の名前を並べる。状態が「再生中」のものだけ。 */
    static String players(List<android.media.AudioPlaybackConfiguration> configs) {
        java.util.TreeSet<String> u = new java.util.TreeSet<>();
        if (configs != null) for (android.media.AudioPlaybackConfiguration c : configs) {
            AudioAttributes a = c.getAudioAttributes();
            if (a != null) u.add(usageName(a.getUsage()));
        }
        return String.join(",", u);
    }

    static String usageName(int usage) {
        switch (usage) {
            case AudioAttributes.USAGE_MEDIA: return "media";
            case AudioAttributes.USAGE_GAME: return "game";
            case AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE: return "navigation";
            case AudioAttributes.USAGE_ASSISTANCE_SONIFICATION: return "sonification";
            case AudioAttributes.USAGE_NOTIFICATION: return "notification";
            case AudioAttributes.USAGE_ALARM: return "alarm";
            case AudioAttributes.USAGE_VOICE_COMMUNICATION: return "voice-call";
            case AudioAttributes.USAGE_NOTIFICATION_RINGTONE: return "ringtone";
            case AudioAttributes.USAGE_ASSISTANT: return "assistant";
            case AudioAttributes.USAGE_ASSISTANCE_ACCESSIBILITY: return "accessibility";
            default: return "usage" + usage;
        }
    }

    // ---------------- 音のフォーカス ----------------

    private final AudioManager.OnAudioFocusChangeListener focusListener = change -> main.post(() -> {
        switch (change) {
            // 止めない: 再生を始めると WebView 自身が音の主導権を取るため、ここで止めると
            // 「再生して2秒で止まる」を繰り返していた(2026-10-27 車で確認)。
            // ナビ・電話のときの音量は Duo Cruise が自分で下げる(DuoActivity.applyDuck)
            case AudioManager.AUDIOFOCUS_LOSS:
                hasFocus = false;
                pausedForFocus = false;
                TvLog.state(TvPane.this.app, "音の主導権が他へ(止めずに再生を続ける)");
                break;
            case AudioManager.AUDIOFOCUS_LOSS_TRANSIENT:
                TvLog.state(TvPane.this.app, "音の主導権が一時的に他へ(止めずに再生を続ける)");
                break;
            case AudioManager.AUDIOFOCUS_GAIN:
                hasFocus = true;
                if (pausedForFocus) { pausedForFocus = false; playVideo(); TvLog.state(TvPane.this.app, "音が戻ったので再開"); }
                break;
            default:
                break; // 小さくする(ダック)は Android に任せる
        }
    });

    private void requestFocus() {
        if (hasFocus || audio == null) return;
        if (focusRequest == null) {
            focusRequest = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                    .setAudioAttributes(new AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE).build())
                    .setOnAudioFocusChangeListener(focusListener, main)
                    .build();
        }
        int r = audio.requestAudioFocus(focusRequest);
        hasFocus = r == AudioManager.AUDIOFOCUS_REQUEST_GRANTED;
        TvLog.state(app, "音のフォーカス: " + (hasFocus ? "得た" : "得られない(" + r + ")"));
    }

    private void abandonFocus() {
        if (!hasFocus || audio == null || focusRequest == null) return;
        audio.abandonAudioFocusRequest(focusRequest);
        hasFocus = false;
    }

    /**
     * YouTube の音量を level へ、約0.3秒かけてなめらかに変える(Apple の機器でナビが割り込むときと同じ動き)。
     * 再生は止めない。端末の音量ではなく、ページの動画の音量だけを変える。
     */
    public void setDuck(float level) { setDuck(level, 300); }

    /**
     * 音量を fadeMs かけて level へ。フェードはページの中で1回だけ(呼ぶ側で刻まない)。
     * なめらかに聞こえるよう、時間はゆっくり始まりゆっくり終わる曲線(smoothstep)、音量は耳の感じ方に合わせて二乗で動かす。
     */
    public void setDuck(float level, long fadeMs) {
        level = Math.max(0f, Math.min(1f, level));
        if (level == duck) return;
        duck = level;
        TvLog.state(app, level >= 1f ? "音量を戻した" : "CarPlay の音のため音量を " + Math.round(level * 100) + "% に下げた");
        if (web == null) return;
        if (voiceOn) { sendVoice(); return; } // ナビの声の間は音量を tv-voice.js が持つ。戻す先の音量だけ伝える
        long ms = Math.max(0, Math.min(3000, fadeMs));
        web.evaluateJavascript("(function(t,d){var v=document.querySelector('video');if(!v)return;"
                + "clearInterval(window.__duoFade);var s=Math.sqrt(v.volume),e=Math.sqrt(t),t0=Date.now();"
                + "if(d<=0){v.volume=t;window.__duoFade=0;return;}"
                + "window.__duoFade=setInterval(function(){var x=Math.min(1,(Date.now()-t0)/d),k=x*x*(3-2*x),a=s+(e-s)*k;"
                + "v.volume=Math.max(0,Math.min(1,a*a));"
                + "if(x>=1){clearInterval(window.__duoFade);window.__duoFade=0;}},16);})(" + level + "," + ms + ")", null);
    }

    /** いま再生中の動画の横÷縦(定期の様子見で取った値)。分からなければ 0。 */
    public float videoAspect() { return videoH > 0 ? videoW / (float) videoH : 0f; }
    private int videoW, videoH;

    // ---------------- ナビの声の間(クロスフェード → 無音でスロー → 戻す) ----------------

    /** 中身は assets/tv-voice.js(動きの決まりもそこに書いてある)。 */
    private String voiceJs;
    private boolean voiceOn, voicePause;

    /**
     * ナビの声が始まった/終わった。始まり: 音量を 0 へクロスフェードし、0 になってから無音のままスロー(または一時停止)。
     * 終わり: 無音のまま速さを戻し、ごく小さい音からなめらかに音量を戻す。スローの音は一切出さない。
     */
    public void setVoice(boolean on, boolean pause) {
        if (on == voiceOn && pause == voicePause) return;
        voiceOn = on;
        voicePause = pause;
        TvLog.state(app, on ? "ナビの声: YouTube を無音へ(" + (pause ? "一時停止" : "スロー") + ")" : "ナビの声が終わった: YouTube を戻す");
        sendVoice();
    }

    private void sendVoice() {
        if (web == null || destroyed) return;
        if (voiceJs == null) {
            try (java.io.InputStream in = app.getAssets().open("tv-voice.js")) {
                java.io.ByteArrayOutputStream o = new java.io.ByteArrayOutputStream();
                byte[] buf = new byte[8192]; int n;
                while ((n = in.read(buf)) > 0) o.write(buf, 0, n);
                voiceJs = o.toString("UTF-8");
            } catch (Exception e) {
                voiceJs = "";
                TvLog.error(app, "ナビの声の間の動きを読めません: " + e);
            }
        }
        if (voiceJs.isEmpty()) return;
        web.evaluateJavascript(voiceJs + ";window.__duoVoice(" + voiceOn + ",{base:" + duck
                + ",mode:'" + (voicePause ? "pause" : "slow") + "'});", null);
    }

    // ---------------- 電話・Siri の間の一時停止 ----------------

    private boolean held, heldWasPlaying;

    /** 電話・Siri が始まったら止め、終わったら、止める前に再生していたときだけ再開する。 */
    public void setHold(boolean on) {
        if (on == held) return;
        held = on;
        if (on) {
            heldWasPlaying = playing;
            if (playing) { pauseVideo(); TvLog.state(app, "電話・Siri・ナビの声のため一時停止"); }
        } else if (heldWasPlaying) {
            heldWasPlaying = false;
            playVideo();
            TvLog.state(app, "電話・Siri・ナビの声が終わったので再開");
        }
    }

    // ---------------- 前回の続き(エンジンをかけたら、見ていた動画のその位置から) ----------------

    /** 前回見ていた動画を覚えておく長さ。これより前のものは続きにしない。 */
    private static final long RESUME_WITHIN_MS = 12 * 60 * 60 * 1000L;
    private String seekVid;
    private double seekT;

    /** 再生の様子を覚える(見ている動画・位置・再生中か)。 */
    private void remember(JSONObject o) {
        String id = o.optString("id", "");
        if (o.optInt("nv") == 1) {
            if (id.isEmpty()) prefs.edit().putBoolean("lastPlaying", false).apply(); // 動画を離れた
            return;
        }
        if (id.isEmpty()) return;
        if (seekVid != null && seekVid.equals(id) && seekT > 1) { // 続きの位置へ一度だけ送る
            double t = seekT;
            seekVid = null; seekT = 0;
            web.evaluateJavascript("(function(){var v=document.querySelector('video');if(v)v.currentTime=" + t + ";})()", null);
            TvLog.state(app, "前回の続きから再生: " + Math.round(t) + " 秒");
            return;
        }
        prefs.edit().putString("lastVid", id).putFloat("lastT", (float) o.optDouble("t", 0))
                .putBoolean("lastPlaying", o.optBoolean("p") || held).putLong("lastAt", System.currentTimeMillis()).apply();
    }

    /** 開くページ。前回、動画を再生したまま終わっていれば、その動画を開く(位置は再生が始まってから送る)。 */
    private String startUrl() {
        String vid = prefs.getString("lastVid", null);
        boolean was = prefs.getBoolean("lastPlaying", false);
        long at = prefs.getLong("lastAt", 0);
        if (vid == null || !was || System.currentTimeMillis() - at > RESUME_WITHIN_MS) return TV_URL;
        seekVid = vid;
        seekT = prefs.getFloat("lastT", 0);
        TvLog.state(app, "前回の続きを開きます");
        return TV_URL + "#/watch?v=" + vid;
    }

    private void pauseVideo() {
        lastDuoAt = SystemClock.elapsedRealtime();
        if (web != null) web.evaluateJavascript("(function(){var v=document.querySelector('video');if(v)v.pause();})()", null);
    }

    private void playVideo() {
        lastDuoAt = SystemClock.elapsedRealtime();
        if (web != null) web.evaluateJavascript("(function(){var v=document.querySelector('video');if(v)v.play();})()", null);
    }

    // ---------------- 再生能力の確認(VP9/AV1・Widevine) ----------------

    private static final String PROBE_JS =
            "(function(){var r={};window.__duoProbe=r;"
            + "try{var M=window.MediaSource;"
            + "r.vp9=!!(M&&M.isTypeSupported('video/webm; codecs=\"vp9\"'));"
            + "r.av1=!!(M&&M.isTypeSupported('video/mp4; codecs=\"av01.0.05M.08\"'));"
            + "r.h264=!!(M&&M.isTypeSupported('video/mp4; codecs=\"avc1.4d401f\"'));"
            + "r.opus=!!(M&&M.isTypeSupported('audio/webm; codecs=\"opus\"'));}catch(e){r.err=String(e);}"
            + "function wv(rob,key){try{navigator.requestMediaKeySystemAccess('com.widevine.alpha',[{initDataTypes:['cenc'],"
            + "videoCapabilities:[{contentType:'video/mp4; codecs=\"avc1.4d401f\"',robustness:rob}]}])"
            + ".then(function(){r[key]=true;},function(e){r[key]=false;});}catch(e){r[key]='err';}}"
            + "wv('HW_SECURE_ALL','wvHw');wv('SW_SECURE_CRYPTO','wvSw');"
            + "return 'ok';})()";

    private void probeWebSide() {
        if (web == null || destroyed) return;
        web.evaluateJavascript(PROBE_JS, null);
        main.postDelayed(() -> {
            if (web == null) return;
            web.evaluateJavascript("JSON.stringify(window.__duoProbe||{})", raw -> {
                try {
                    Object v = new JSONTokener(raw).nextValue();
                    JSONObject o = new JSONObject(v instanceof String ? (String) v : "{}");
                    probeWeb = "VP9=" + yn(o.opt("vp9")) + " AV1=" + yn(o.opt("av1")) + " H264=" + yn(o.opt("h264"))
                            + " Opus=" + yn(o.opt("opus")) + " Widevine(HW)=" + yn(o.opt("wvHw")) + " Widevine(SW)=" + yn(o.opt("wvSw"))
                            + (o.has("err") ? " 誤り=" + o.optString("err") : "");
                    TvLog.state(app, "ページから見た再生能力: " + probeWeb);
                } catch (Exception e) {
                    TvLog.error(app, "再生能力の確認に失敗: " + e);
                }
            });
        }, 3000);
    }

    private static String yn(Object o) {
        if (o == null) return "?";
        if (Boolean.TRUE.equals(o)) return "可";
        if (Boolean.FALSE.equals(o)) return "不可";
        return String.valueOf(o);
    }

    /** 端末側:ハード再生の有無と Widevine のレベル。 */
    private void probeJavaSide() {
        StringBuilder b = new StringBuilder();
        b.append("VP9=").append(decoders("video/x-vnd.on2.vp9"));
        b.append(" AV1=").append(decoders("video/av01"));
        b.append(" H264=").append(decoders("video/avc"));
        MediaDrm drm = null;
        try {
            drm = new MediaDrm(new UUID(0xEDEF8BA979D64ACEL, 0xA3C827DCD51D21EDL));
            b.append(" Widevine=").append(drm.getPropertyString("securityLevel"))
                    .append("/").append(drm.getPropertyString("version"));
        } catch (Exception e) {
            b.append(" Widevine=なし(").append(e.getClass().getSimpleName()).append(")");
        } finally {
            if (drm != null) try { drm.close(); } catch (Exception ignored) { }
        }
        b.append(" WebView=").append(webViewVersion());
        probeJava = b.toString();
        TvLog.state(app, "端末の再生能力: " + probeJava);
    }

    private static String decoders(String mime) {
        boolean hw = false, sw = false;
        try {
            for (MediaCodecInfo i : new MediaCodecList(MediaCodecList.REGULAR_CODECS).getCodecInfos()) {
                if (i.isEncoder()) continue;
                for (String t : i.getSupportedTypes()) {
                    if (!t.equalsIgnoreCase(mime)) continue;
                    boolean isHw = Build.VERSION.SDK_INT >= 29 ? i.isHardwareAccelerated() : !i.getName().startsWith("c2.android") && !i.getName().startsWith("OMX.google");
                    if (isHw) hw = true; else sw = true;
                }
            }
        } catch (Exception e) {
            return "?";
        }
        return hw ? "ハード" : sw ? "ソフトのみ" : "なし";
    }

    // ---------------- DIAL(iPhone の送信ボタンに出る) ----------------

    private void startDial() {
        new Thread(() -> {
            try {
                WifiManager wm = (WifiManager) app.getSystemService(Context.WIFI_SERVICE);
                if (wm != null && multicastLock == null) {
                    multicastLock = wm.createMulticastLock("duo-dial");
                    multicastLock.setReferenceCounted(false);
                    multicastLock.acquire();
                }
            } catch (SecurityException e) {
                TvLog.error(app, "マルチキャストの許可がない(CHANGE_WIFI_MULTICAST_STATE)。自動で見つからない恐れ");
            } catch (Exception e) {
                TvLog.error(app, "マルチキャストの準備に失敗: " + e);
            }
            String id = prefs.getString("dialUuid", null);
            if (id == null) { id = UUID.randomUUID().toString(); prefs.edit().putString("dialUuid", id).apply(); }
            DialServer d = new DialServer(FRIENDLY_NAME, id, new DialServer.Listener() {
                @Override public void onLaunch(String query, String from) { main.post(() -> launchFromPhone(query, from)); }
                @Override public void onStop(String from) {
                    // iPhone の YouTube から「停止」(キャストの終わり)。TV 向けのホームへ戻すので、再生も止まる。原因を見分けるため記録する
                    com.yuki.duocruise.main.ConnLog.event("youtube", "dial-stop", "from", from);
                    main.post(() -> { if (web != null) web.loadUrl(TV_URL); });
                }
                @Override public void log(String line) { TvLog.log(app, line); }
            });
            try {
                d.start();
                dial = d;
                if (destroyed) stopDial();
            } catch (Exception e) {
                TvLog.error(app, "DIAL を起動できない: " + e);
            }
        }, "duo-dial-start").start();
    }

    private void stopDial() {
        DialServer d = dial;
        dial = null;
        if (d != null) new Thread(d::stop, "duo-dial-stop").start();
        try { if (multicastLock != null && multicastLock.isHeld()) multicastLock.release(); } catch (Exception ignored) { }
        multicastLock = null;
    }

    /** iPhone から送られてきた依頼(pairingCode など)で TV 向けを開き直す。 */
    private void launchFromPhone(String query, String from) {
        if (web == null || destroyed) return;
        DialServer d = dial;
        String url = TV_URL + (query.isEmpty() ? "" : "?" + query);
        if (d != null && d.httpPort() > 0) {
            url += (query.isEmpty() ? "?" : "&") + "additionalDataUrl="
                    + Uri.encode("http://localhost:" + d.httpPort() + "/apps/YouTube/dial_data");
        }
        TvLog.state(app, "iPhone から送信を受けました: " + from + " → TV 向けを開き直します");
        web.loadUrl(url);
    }

    private static String shortUrl(String u) {
        if (u == null) return "";
        // pairingCode 等の値は記録に出さない(項目名だけ)
        int q = u.indexOf('?');
        if (q < 0) return u;
        StringBuilder b = new StringBuilder(u.substring(0, q)).append("?");
        for (String part : u.substring(q + 1).split("&")) {
            int i = part.indexOf('=');
            b.append(i < 0 ? part : part.substring(0, i)).append("&");
        }
        return b.substring(0, b.length() - 1);
    }
}
