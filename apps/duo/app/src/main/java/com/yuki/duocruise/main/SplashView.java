package com.yuki.duocruise.main;

import android.animation.ValueAnimator;
import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.media.AudioAttributes;
import android.media.MediaPlayer;
import android.provider.Settings;
import android.view.View;
import android.view.animation.LinearInterpolator;

/**
 * 起動演出(仕様と素材はリポジトリの assets/brand/。README に時間・配置・昼夜の決まりがある)。
 *
 * ・昼は白地、夜は黒地。どちらにするかは OS のダーク表示に従う
 * ・上にシンボル、下にロゴ。横も縦も中央
 * ・モノクロバージョンとカラーバージョンを同じ位置・同じ大きさで重ね、モノクロバージョンを上に置く
 *   カラーバージョン: 0.5〜2.0 秒で透明→不透明 / モノクロバージョン: 1.4〜2.9 秒で不透明→透明(どちらも ease-in-out)
 *   同時に切り替えると途中で濁るので、必ずこの時間差にする
 * ・起動音「ブルーム」を同時に鳴らす(音の中で 0.5 秒から鳴り始める)。設定で切れる
 * ・「アニメーションを減らす」がオンなら動かさず、カラーバージョンをそのまま出す(音も鳴らさない)
 * 演出の後は、面ごと 0.7 秒で滲みながら消える(ぼかしを強めつつ透明に)。同時に、後ろのメイン画面が
 * 滲んだところから澄んで現れる(DuoActivity が受け持つ。CarPlay の枠では、同じシンボルの
 * 「つながるまでの演出」が始まっているので、起動演出が地続きで続いて見える)。
 */
final class SplashView extends View {
    /**
     * 2026-12-05 刷新: 2900＋700 ms から 1500＋500 ms へ(起動から左右の窓が見えるまでを縮める。
     * 一色→色付きの移り変わりの形は同じまま、時間だけ縮めた)。
     */
    static final long ANIM_MS = 1500, FADE_MS = 500, STILL_MS = 900;
    /**
     * 同じドライブの中の開き直し(LOVE rhetoric のロゴの演出が完成形だけの時)は、一色→色付きの移り変わりを省き、
     * 色付きの完成形を少し見せてから消える(ms)。全編は前の全編から 3 時間以上たった起動などで流れる(CorporateMotion.playFull)。
     */
    static final long BRIEF_MS = 700;
    /** 開き直しで、色付きの完成形が浮かぶ時間(ms)。ロゴの演出が溶ける 0.3 秒と重なっても、二つのロゴが同じ濃さで重ならないように。 */
    static final long BRIEF_IN_MS = 400;
    /** 素材の読み終わりを待つ上限(ms)。 */
    static final long LOAD_WAIT_MS = 1000;
    /** 消えるときの、いちばん強いぼかし(dp)。 */
    static final float BLUR_DP = 28;
    /** シンボルの一辺・ロゴの幅(画面の高さに対する割合。試作と同じ)。 */
    static final float SYM_OF_H = 0.36f, LOGO_W_OF_H = 0.92f;

    private final boolean night, still;
    /** 素材は裏の流れで、描く大きさに近い大きさへ縮めて読む(読み終わるまで null)。 */
    private volatile Bitmap monoSym, colSym, monoLogo, colLogo;
    private volatile boolean loaded;
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final RectF symBox = new RectF(), logoBox = new RectF();
    private float t = 0; // 経過(ms)
    private float briefIn = 1f; // 開き直しで、完成形が浮かぶ割合
    private MediaPlayer sound;

    SplashView(Context c) {
        super(c);
        night = (c.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        float scale = 1f;
        try { scale = Settings.Global.getFloat(c.getContentResolver(), Settings.Global.ANIMATOR_DURATION_SCALE, 1f); }
        catch (Exception ignored) { }
        still = scale == 0f;
        setBackgroundColor(night ? Theme.INK : Theme.WHITE); // ロゴの演出と同じ地(純白・純黒にしない)
        setClickable(true); // 出ている間は下へ触らせない
        // 2026-12-05: 素材 4 枚(シンボルは 1024×1024・1 枚 4.2MB)を、最初のコマの前に主の流れで読んでいた。
        // 画面に描くのはシンボル 173px・ロゴ幅 442px(OTTO 1480×480)なので、裏の流れで描く大きさ近くまで縮めて読む。
        // 上には LOVE rhetoric のロゴの演出(0.6 秒以上)が出ているので、その間に読み終わる
        final android.content.res.Resources res = c.getResources();
        final int screenH = Math.min(res.getDisplayMetrics().heightPixels, res.getDisplayMetrics().widthPixels);
        Thread t = new Thread(() -> {
            long at = android.os.SystemClock.uptimeMillis();
            int sym = Math.round(screenH * SYM_OF_H), logo = Math.round(screenH * LOGO_W_OF_H);
            monoSym = bmp(res, night ? R.drawable.boot_symbol_mono_white : R.drawable.boot_symbol_mono_black, sym);
            colSym = bmp(res, night ? R.drawable.boot_symbol_for_black : R.drawable.boot_symbol_for_white, sym);
            monoLogo = bmp(res, night ? R.drawable.boot_logo_for_black : R.drawable.boot_logo_for_white, logo);
            colLogo = bmp(res, night ? R.drawable.boot_logo_gradient_glow_for_black : R.drawable.boot_logo_gradient_for_white, logo);
            loaded = true;
            DuoLog.local("state", "起動演出の素材: " + (android.os.SystemClock.uptimeMillis() - at) + "ms で読み終わり");
            postInvalidateOnAnimation();
        }, "duo-splash-decode");
        t.setPriority(Thread.NORM_PRIORITY + 1);
        t.start();
    }

    /** 素材を、幅 target 以上のうちいちばん小さい 2 の累乗分の 1 で読む(読めなければ null。演出は地だけになる)。 */
    private static Bitmap bmp(android.content.res.Resources res, int id, int target) {
        try {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inScaled = false;
            o.inJustDecodeBounds = true;
            BitmapFactory.decodeResource(res, id, o);
            o.inSampleSize = BootMath.sampleSize(o.outWidth, target);
            o.inJustDecodeBounds = false;
            return BitmapFactory.decodeResource(res, id, o);
        } catch (Throwable e) {
            DuoLog.error("起動演出の素材を読めません: " + DuoLog.why(e));
            return null;
        }
    }


    /**
     * 出す。消え終わったら done を呼ぶ。withSound=false なら音は鳴らさない。
     * 時間は ValueAnimator に任せず自分で測る(「アニメーションを減らす」で ValueAnimator が 0 秒になっても、
     * カラーバージョンを見せる時間を保つため)。
     */
    void play(boolean withSound, Runnable fading, Runnable done) { play(withSound, false, fading, done); }

    /** brief=true は、同じドライブの中の開き直し(色付きの完成形から始めて短く消える)。 */
    void play(boolean withSound, boolean brief, Runnable fading, Runnable done) {
        final long total = BootMath.splashShowMs(still, brief, ANIM_MS, STILL_MS, BRIEF_MS) + FADE_MS;
        final long called = android.os.SystemClock.uptimeMillis();
        final float dp = getResources().getDisplayMetrics().density;
        postOnAnimation(new Runnable() {
            boolean announced;
            long start = -1;
            @Override public void run() {
                // 時計と音は、素材が読み終わった最初のコマから(読み終わる前は地の色だけを見せて待つ。
                // 1 秒たっても読めない時は、素材なしで進める)
                if (start < 0) {
                    if (!loaded && android.os.SystemClock.uptimeMillis() - called < LOAD_WAIT_MS) { postOnAnimation(this); return; }
                    start = android.os.SystemClock.uptimeMillis();
                    if (withSound && !still) startSound();
                }
                long e = android.os.SystemClock.uptimeMillis() - start;
                t = still || brief ? ANIM_MS : Math.min(ANIM_MS, e);
                briefIn = brief && !still ? ease(e / (float) BRIEF_IN_MS) : 1f;
                long fadeFrom = total - FADE_MS;
                float f = e <= fadeFrom ? 0f : ease((e - fadeFrom) / (float) FADE_MS);
                if (f > 0 && !announced) { announced = true; if (fading != null) fading.run(); }
                setAlpha(1f - f);
                // 滲んで消える(動きを減らす設定のときは、ぼかさず透明にするだけ)
                if (!still && android.os.Build.VERSION.SDK_INT >= 31) {
                    float r = BLUR_DP * dp * f;
                    setRenderEffect(r < 0.5f ? null : android.graphics.RenderEffect.createBlurEffect(r, r, android.graphics.Shader.TileMode.CLAMP));
                }
                invalidate();
                if (e < total) postOnAnimation(this);
                else { setRenderEffect(null); releaseSound(); done.run(); }
            }
        });
    }

    /** 動きを減らす設定か(メイン画面の現れ方も合わせる)。 */
    boolean still() { return still; }

    private void startSound() {
        try {
            sound = MediaPlayer.create(getContext(), night ? R.raw.boot_bloom_night : R.raw.boot_bloom_day,
                    new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build(), 0);
            if (sound != null) sound.start();
        } catch (Exception e) { DuoLog.error("起動音を鳴らせません: " + DuoLog.why(e)); }
    }

    private void releaseSound() {
        MediaPlayer s = sound;
        sound = null;
        if (s == null) return;
        // 余韻(約 4 秒)を切らないよう、鳴り終わってから手放す
        if (s.isPlaying()) s.setOnCompletionListener(MediaPlayer::release); else s.release();
    }

    /** ease-in-out(三次の S 字。CSS の ease-in-out に近い)。 */
    private static float ease(float x) {
        x = Math.max(0f, Math.min(1f, x));
        return x < 0.5f ? 4 * x * x * x : 1 - (float) Math.pow(-2 * x + 2, 3) / 2;
    }

    @Override protected void onDraw(Canvas cv) {
        int w = getWidth(), h = getHeight();
        Bitmap monoSym = this.monoSym, colSym = this.colSym, monoLogo = this.monoLogo, colLogo = this.colLogo;
        if (w == 0 || h == 0 || monoSym == null || monoLogo == null) return;
        // 大きさ: シンボルは画面の高さの 36%、ロゴは高さの 92% の幅、間は 6.5%(試作と同じ)
        float symS = h * SYM_OF_H, logoW = h * LOGO_W_OF_H;
        float logoH = logoW * monoLogo.getHeight() / monoLogo.getWidth();
        float gap = h * 0.065f;
        float top = (h - (symS + gap + logoH)) / 2f;
        symBox.set((w - symS) / 2f, top, (w + symS) / 2f, top + symS);
        logoBox.set((w - logoW) / 2f, top + symS + gap, (w + logoW) / 2f, top + symS + gap + logoH);
        float col = ease((t - 150) / 850f);        // 0.15〜1.0 秒
        float mono = 1 - ease((t - 650) / 850f);   // 0.65〜1.5 秒
        draw(cv, colSym, symBox, col * briefIn);
        draw(cv, colLogo, logoBox, col * briefIn);
        draw(cv, monoSym, symBox, mono);           // モノクロバージョンを上に
        draw(cv, monoLogo, logoBox, mono);
    }

    private void draw(Canvas cv, Bitmap b, RectF box, float a) {
        if (b == null || a <= 0.001f) return;
        p.setAlpha(Math.round(255 * Math.min(1f, a)));
        cv.drawBitmap(b, null, box, p);
    }
}
