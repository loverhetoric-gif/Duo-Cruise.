package com.yuki.duocruise.main;

import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.os.Build;
import android.os.SystemClock;
import android.provider.Settings;
import android.view.MotionEvent;
import android.view.View;

/**
 * 起動の最初に出す LOVE rhetoric のロゴの演出(短縮版)。DuoCruise 自身の起動演出({@link SplashView})の前に重ねる。
 *
 * <p>形と動きは {@link CorporateMotion}(love-rhetoric-brand 第 4 版の shortLogoMotion)。この View は描くだけ。
 * <ul>
 *   <li>地は LOVE rhetoric の地(昼は白 #FAFAFA・夜は墨 #141414。OS のダーク表示に従う。RhetoricISM LAUNCH-MOTION §3)。
 *       OS の起動画面も同じ色(res の launch_ground)にして切れ目なくつなぎ、DuoCruise の起動演出(純白・純黒の地)へは溶けて移る。
 *       ロゴは昼が白地用、夜が黒地用の色</li>
 *   <li>全編(3.4 秒)は、初めて・更新の後・前の全編から 3 時間以上たった起動だけ。それ以外は完成形を短く見せる</li>
 *   <li>完成後 0.4 秒止め、0.3 秒で溶けるように消えながら、下の DuoCruise の起動演出を始める</li>
 *   <li>演出中に触ると完成形へ飛ぶ。「アニメーションを減らす」では最初から完成形(ぼかさず透明にするだけ)</li>
 * </ul>
 * 時間は自分で測る(起動直後は CPU が 100% 近く、詰まったときはコマを落とし、演出を間延びさせない)。
 * 毎フレームの作り直し(new)はしない。形は最初に一度だけ Path にする。
 */
final class CorporateView extends View {
    /** 完成後に止める時間・溶けて消える時間・短い版で浮かぶ時間(ミリ秒)。 */
    static final long HOLD_MS = 400, DISSOLVE_MS = 300, SHORT_IN_MS = 200, STILL_HOLD_MS = 600;
    /** 溶けるときの、いちばん強いぼかし(dp)。DuoCruise の起動演出(28dp)より控えめ。 */
    static final float BLUR_DP = 10;
    /** 演出の枠の高さ(画面の高さに対する割合)。完成形のロゴ＋アイコンは、この 1/2.2。 */
    static final float BOX_OF_HEIGHT = 0.40f, MAX_OF_WIDTH = 0.62f;

    private final boolean dark, still;
    private final boolean full;
    private final Path word = new Path(), letterL = new Path();
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Matrix base = new Matrix();
    private final RectF square = new RectF((float) CorporateMotion.ICON_LEFT, (float) CorporateMotion.ICON_TOP,
            (float) (CorporateMotion.ICON_LEFT + CorporateMotion.SIDE), (float) (CorporateMotion.ICON_TOP + CorporateMotion.SIDE));
    private final CorporateMotion.Frame f = new CorporateMotion.Frame();
    private double t;          // 演出の時刻(秒)
    private float contentAlpha = 1f;
    private boolean skip;

    CorporateView(Context c, boolean full) {
        super(c);
        dark = (c.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        float scale = 1f;
        try { scale = Settings.Global.getFloat(c.getContentResolver(), Settings.Global.ANIMATOR_DURATION_SCALE, 1f); }
        catch (Exception ignored) { }
        still = scale == 0f;
        this.full = full && !still;
        setBackgroundColor(groundColor(dark));
        setClickable(true); // 出ている間は下へ触らせない
        setContentDescription("LOVE rhetoric");
        CorporateShapes.parse(CorporateShapes.WORD, sink(word));
        CorporateShapes.parse(CorporateShapes.LETTER_L, sink(letterL));
        word.setFillType(Path.FillType.WINDING);
        t = this.full ? 0 : CorporateMotion.DURATION;
        CorporateMotion.frame(t, f);
    }

    private static CorporateShapes.Sink sink(Path p) {
        return new CorporateShapes.Sink() {
            @Override public void move(float x, float y) { p.moveTo(x, y); }
            @Override public void line(float x, float y) { p.lineTo(x, y); }
            @Override public void quad(float cx, float cy, float x, float y) { p.quadTo(cx, cy, x, y); }
            @Override public void close() { p.close(); }
        };
    }

    /** 地の色(CorporateMotion の値。res の launch_ground と同じ)。 */
    static int groundColor(boolean dark) { return CorporateMotion.groundColor(dark); }

    boolean full() { return full; }
    boolean still() { return still; }

    /** 触ったら完成形へ飛ばす(全編の途中だけ)。 */
    @Override public boolean onTouchEvent(MotionEvent e) {
        if (e.getAction() == MotionEvent.ACTION_DOWN && full && t < CorporateMotion.DURATION) skip = true;
        return true;
    }

    /** 外から完成形へ飛ばす(コマンダーのキーなど)。 */
    void skipToEnd() { if (full) skip = true; }

    /**
     * 流す。消え始めたら dissolving(ここで DuoCruise の起動演出を始める)、消え終わったら done を呼ぶ。
     */
    void play(Runnable dissolving, Runnable done) {
        final float dp = getResources().getDisplayMetrics().density;
        final long showMs = full ? Math.round(CorporateMotion.DURATION * 1000) + HOLD_MS
                : still ? STILL_HOLD_MS : SHORT_IN_MS + HOLD_MS;
        postOnAnimation(new Runnable() {
            // 時計は最初のコマから数える。画面を開いた直後は、起動の処理(CarPlay・YouTube の用意)で
            // 最初のコマまで主の流れが 1 秒以上ふさがることがあり、play() から数えると演出の始めが見えないまま進んでしまう
            long start = -1;
            long skipShift = -1; // 飛ばした時、止める時間をそこから数え直す
            boolean announced;
            @Override public void run() {
                if (start < 0) start = SystemClock.uptimeMillis();
                long e = SystemClock.uptimeMillis() - start;
                if (skip && skipShift < 0) skipShift = Math.max(0, Math.round(CorporateMotion.DURATION * 1000) - e);
                long eff = e + Math.max(0, skipShift); // 飛ばした分だけ時計を進める
                if (full) t = Math.min(CorporateMotion.DURATION, eff / 1000.0);
                contentAlpha = full || still ? 1f : Math.min(1f, e / (float) SHORT_IN_MS);
                CorporateMotion.frame(t, f);
                float d = eff <= showMs ? 0f : Math.min(1f, (eff - showMs) / (float) DISSOLVE_MS);
                if (d > 0 && !announced) { announced = true; if (dissolving != null) dissolving.run(); }
                float ease = d * d * (3 - 2 * d);
                setAlpha(1f - ease);
                if (!still && Build.VERSION.SDK_INT >= 31) {
                    float r = BLUR_DP * dp * ease;
                    setRenderEffect(r < 0.5f ? null : android.graphics.RenderEffect.createBlurEffect(r, r, android.graphics.Shader.TileMode.CLAMP));
                }
                invalidate();
                if (d < 1f) postOnAnimation(this);
                else {
                    if (Build.VERSION.SDK_INT >= 31) setRenderEffect(null);
                    done.run();
                }
            }
        });
    }

    @Override protected void onDraw(Canvas cv) {
        int w = getWidth(), h = getHeight();
        if (w == 0 || h == 0) return;
        // 大きさ:演出の枠の高さを画面の高さの 40%(OTTO 1480×480 で 192px。完成形のロゴ＋アイコンは高さ 87px・幅 643px)
        float m = (float) (h * BOX_OF_HEIGHT / CorporateMotion.HEIGHT);
        m = Math.min(m, (float) (w * MAX_OF_WIDTH / CorporateMotion.WIDTH));
        base.reset();
        base.postTranslate((float) -CorporateMotion.CENTER_X, (float) -CorporateMotion.CENTER_Y);
        base.postScale(m, m);
        base.postTranslate(w / 2f, h / 2f);
        int a = Math.round(255 * contentAlpha);

        // ロゴ(アイコンの右の縁から出てくる)
        int s = cv.save();
        cv.concat(base);
        cv.clipRect((float) CorporateMotion.iconRight(f), -100000f, 200000f, 100000f);
        cv.translate((float) f.textX, 0f);
        paint(CorporateMotion.textColor(dark), a);
        cv.drawPath(word, fill);
        cv.drawCircle((float) CorporateMotion.PERIOD_CX, (float) CorporateMotion.PERIOD_CY, (float) CorporateMotion.PERIOD_R, fill);
        cv.restoreToCount(s);

        // アイコン(四角と印の丸)
        s = cv.save();
        cv.concat(base);
        cv.translate((float) f.iconX, (float) f.iconY);
        cv.scale((float) f.iconScale, (float) f.iconScale);
        if (f.fillAlpha > 0) {
            paint(CorporateMotion.squareColor(dark), Math.round(a * (float) f.fillAlpha));
            cv.drawRect(square, fill);
        }
        if (f.dotAlpha > 0) {
            paint(CorporateMotion.dotColor(dark), Math.round(a * (float) f.dotAlpha));
            cv.drawCircle((float) (CorporateMotion.DOT_CX + f.dotX), (float) (CorporateMotion.DOT_CY + f.dotY),
                    (float) (CorporateMotion.DOT_R * f.dotScale), fill);
        }
        cv.restoreToCount(s);

        // L(アイコンの中 → ロゴの頭)
        if (f.lAlpha > 0) {
            s = cv.save();
            cv.concat(base);
            cv.translate((float) f.lX, (float) f.lY);
            cv.scale((float) f.lScale, (float) f.lScale);
            cv.translate(0f, (float) f.lRise);
            paint(CorporateMotion.mix(CorporateMotion.lInsideColor(dark), CorporateMotion.textColor(dark), f.lJoin),
                    Math.round(a * (float) f.lAlpha));
            cv.drawPath(letterL, fill);
            cv.restoreToCount(s);
        }
    }

    private void paint(int color, int alpha) {
        fill.setColor(color);
        fill.setAlpha(Math.max(0, Math.min(255, alpha)));
    }
}
