package com.yuki.duocruise.main;

/**
 * LOVE rhetoric のロゴの演出(短縮版・約 3.4 秒)の各時刻の形。画面に依らない計算だけ(Android に依らず、試験で確かめる)。
 *
 * <p>原本は love-rhetoric-brand 第 4 版の motion/love-rhetoric_short-motion.html と tokens/motion.json の shortLogoMotion
 * (規定 11 頁)。WORLD order. の LoveRhetoricMainMotion(Swift)と同じ式・同じ値にしてあり、見え方がそろう。
 * <ol>
 *   <li>0〜0.6 秒:四角の色が浮かび上がる(枠線は描かない)</li>
 *   <li>0.5〜1.36 秒:句点が枠の上から落ち、落差の 12%・4% で 2 回弾んで I2 の句点の位置に着く</li>
 *   <li>1.45〜2.0 秒:L が 60 下から、透明から現れる(I2「L.」)</li>
 *   <li>2.1〜3.4 秒:アイコンは 2.2 倍・中心から等倍・完成の位置へ。ロゴはアイコンの右の縁から出て、L はロゴの頭に合流する。
 *       句点は 2.1〜2.9 秒に I4 の印の丸へ</li>
 *   <li>3.4 秒:ロゴ＋アイコンの完成(logo/love-rhetoric_lockup_*.svg と同じ形)</li>
 * </ol>
 * 座標はロゴ＋アイコンの SVG と同じ(アイコンの一辺 1133.3)。
 */
final class CorporateMotion {
    private CorporateMotion() {}

    // 時刻(秒)。shortLogoMotion
    static final double FILL_START = 0, FILL_END = 0.6;
    static final double DOT_START = 0.5, DOT_APPEAR_END = 0.56, DOT_LAND = 0.9;
    static final double BOUNCE1_PEAK = 1.04, BOUNCE1_LAND = 1.18, BOUNCE2_PEAK = 1.27, BOUNCE2_LAND = 1.36;
    static final double L_START = 1.45, L_END = 2.0;
    static final double TRAVEL_START = 2.1, TRAVEL_LENGTH = 1.3, DOT_TRAVEL_END = 2.9;
    /** 完成の時刻(秒)。 */
    static final double DURATION = 3.4;

    // 寸法:完成時のアイコンの左上と一辺、ロゴ＋アイコン全体の中心と幅、①〜③のアイコンの拡大率
    static final double ICON_LEFT = -1271.293, ICON_TOP = 44.693, SIDE = 1133.3;
    static final double CENTER_X = 2899.74, CENTER_Y = 611.34, WIDTH = 8342.059, INTRO_SCALE = 2.2;
    static final double DOT_CX = -460.983, DOT_CY = 855.002, DOT_R = 84.997;
    static final double PERIOD_CX = 6985.766, PERIOD_CY = 855.0, PERIOD_R = 85.0;
    /** 演出の枠の高さ(①〜③の大きいアイコンが入る高さ)。 */
    static final double HEIGHT = INTRO_SCALE * SIDE;
    /** 完成形(ロゴ＋アイコン)だけの高さ。 */
    static final double LOCKUP_HEIGHT = SIDE;

    private static final double K = (SIDE / 1000) * 0.302734 / 0.445822;
    private static final double LX0 = ICON_LEFT + (SIDE / 1000) * 252.35 - 100 * K, LY0 = ICON_TOP + (SIDE / 1000) * 725.68 - 940 * K;
    private static final double A = CENTER_X + INTRO_SCALE * 704.643, B = CENTER_Y * (1 - INTRO_SCALE);
    private static final double TEXT_X0 = (A + INTRO_SCALE * -137.993) - 7070.766;
    private static final double DOT_X2 = -19.3, DOT_Y2 = -44.2, DOT_S2 = 0.667;
    private static final double DOT_TOP = ICON_TOP + 85 * DOT_S2 - 855;

    /** 時刻ごとの形。値は描く側がそのまま使う(作り直さずに使い回す)。 */
    static final class Frame {
        double fillAlpha, dotAlpha, dotX, dotY, dotScale = 1;
        double lAlpha, lRise;
        double iconX, iconY, iconScale = 1;
        double textX;
        double lX, lY, lScale = 1, lJoin;
    }

    // 動き方(tokens/motion.json の easing)
    static final double[] STANDARD = {0.65, 0, 0.35, 1}, OUT = {0.22, 1, 0.36, 1}, IN_OUT = {0.42, 0, 0.58, 1};
    static final double[] FALL = {0.55, 0, 1, 0.45}, RISE = {0, 0.55, 0.45, 1}, LINEAR = {0, 0, 1, 1};

    /** 三次ベジェの緩急(CSS の cubic-bezier と同じ)。 */
    static double curve(double[] c, double t) {
        if (t <= 0) return 0;
        if (t >= 1) return 1;
        double lo = 0, hi = 1, u = t;
        for (int i = 0; i < 30; i++) {
            u = (lo + hi) / 2;
            if (bez(u, c[0], c[2]) < t) lo = u; else hi = u;
        }
        return bez(u, c[1], c[3]);
    }

    private static double bez(double u, double p1, double p2) {
        double v = 1 - u;
        return 3 * v * v * u * p1 + 3 * v * u * u * p2 + u * u * u;
    }

    /** 区切り(時刻, 値, 次までの動き方)の並びから、時刻 t の値。 */
    private static double track(double t, double[] times, double[] vals, double[][] curves) {
        if (t <= times[0]) return vals[0];
        for (int i = 1; i < times.length; i++) {
            if (t < times[i]) {
                double u = (t - times[i - 1]) / (times[i] - times[i - 1]);
                return vals[i - 1] + (vals[i] - vals[i - 1]) * curve(curves[i - 1], u);
            }
        }
        return vals[vals.length - 1];
    }

    private static double two(double t, double t0, double v0, double t1, double v1, double[] c) {
        if (t <= t0) return v0;
        if (t >= t1) return v1;
        return v0 + (v1 - v0) * curve(c, (t - t0) / (t1 - t0));
    }

    private static double cubic(double u) { return u < 0.5 ? 4 * u * u * u : 1 - Math.pow(-2 * u + 2, 3) / 2; }

    private static double smooth(double e0, double e1, double x) {
        double u = Math.min(1, Math.max(0, (x - e0) / (e1 - e0)));
        return u * u * (3 - 2 * u);
    }

    private static final double H = DOT_Y2 - DOT_TOP;
    private static final double[] DOT_Y_T = {DOT_START, DOT_LAND, BOUNCE1_PEAK, BOUNCE1_LAND, BOUNCE2_PEAK, BOUNCE2_LAND, TRAVEL_START, DOT_TRAVEL_END};
    private static final double[] DOT_Y_V = {DOT_TOP, DOT_Y2, DOT_Y2 - H * 0.12, DOT_Y2, DOT_Y2 - H * 0.04, DOT_Y2, DOT_Y2, 0};
    private static final double[][] DOT_Y_C = {FALL, RISE, FALL, RISE, LINEAR, LINEAR, STANDARD, LINEAR};

    /** 時刻 t(秒)の形を f に入れる。 */
    static Frame frame(double t, Frame f) {
        // ① 四角の色(短縮版は枠線を描かない)
        f.fillAlpha = two(t, FILL_START, 0, FILL_END, 1, IN_OUT);
        // ② 句点:枠の上の縁から落ち、2 回弾んで I2 の句点の位置へ。④で I4 の位置へ
        f.dotAlpha = two(t, DOT_START, 0, DOT_APPEAR_END, 1, LINEAR);
        f.dotY = track(t, DOT_Y_T, DOT_Y_V, DOT_Y_C);
        f.dotX = two(t, TRAVEL_START, DOT_X2, DOT_TRAVEL_END, 0, STANDARD);
        f.dotScale = two(t, TRAVEL_START, DOT_S2, DOT_TRAVEL_END, 1, STANDARD);
        // ③ L
        f.lAlpha = two(t, L_START, 0, L_END, 1, OUT);
        f.lRise = two(t, L_START, 60, L_END, 0, OUT);
        // ④ アイコンは左へ。ロゴはアイコンの右の縁から出る。L はロゴの頭に追いついたら合流する
        double u = Math.min(1, Math.max(0, (t - TRAVEL_START) / TRAVEL_LENGTH)), p = cubic(u);
        double z = INTRO_SCALE + (1 - INTRO_SCALE) * p;
        f.iconScale = z;
        f.iconX = A * (1 - p);
        f.iconY = B * (1 - p);
        f.textX = TEXT_X0 * (1 - p);
        double s1 = z * K, x1 = z * LX0 + f.iconX, y1 = z * LY0 + f.iconY;
        double w = u >= 1 ? 1 : smooth(-260, 260, (180.25 + f.textX) - (s1 * 180.25 + x1));
        f.lX = x1 + (f.textX - x1) * w;
        f.lY = y1 * (1 - w);
        f.lScale = s1 + (1 - s1) * w;
        f.lJoin = w;
        return f;
    }

    /** アイコンの右の縁(ここより左のロゴは隠す)。 */
    static double iconRight(Frame f) { return f.iconScale * (ICON_LEFT + SIDE) + f.iconX; }

    // ───────── 色(ブランドの tokens。画面の色ではなくロゴの色) ─────────

    /** 地:白 #FAFAFA・墨 #141414(純白・純黒は使わない。RhetoricISM LAUNCH-MOTION §3)。 */
    static int groundColor(boolean dark) { return dark ? 0xFF141414 : 0xFFFAFAFA; }

    /** 文字・四角・印の丸・アイコンの中の L。dark は黒地用。 */
    static int textColor(boolean dark) { return dark ? 0xFFF4F2EE : 0xFF141414; }
    static int squareColor(boolean dark) { return textColor(dark); }
    /**
     * 印の丸の朱。ロゴ＋アイコンの SVG(lockup_light は #D3341F、lockup_dark は #C8321E)・motion.json・WORLD order. に合わせる。
     * (ブランドの README の表は逆の組み合わせを書いているが、完成形の正である SVG に従う。2026-12-05)
     */
    static int dotColor(boolean dark) { return dark ? 0xFFC8321E : 0xFFD3341F; }
    static int lInsideColor(boolean dark) { return dark ? 0xFF141414 : 0xFFF4F2EE; }

    /** 二つの色を w(0〜1)で混ぜる(不透明の色)。 */
    static int mix(int c0, int c1, double w) {
        int r = (int) Math.round(((c0 >> 16) & 0xFF) + (((c1 >> 16) & 0xFF) - ((c0 >> 16) & 0xFF)) * w);
        int g = (int) Math.round(((c0 >> 8) & 0xFF) + (((c1 >> 8) & 0xFF) - ((c0 >> 8) & 0xFF)) * w);
        int b = (int) Math.round((c0 & 0xFF) + ((c1 & 0xFF) - (c0 & 0xFF)) * w);
        return 0xFF000000 | (r << 16) | (g << 8) | b;
    }

    // ───────── 起動のたびの長さ(DuoCruise の決まり) ─────────

    /** 全編(3.4 秒)を流すのは、前に全編を流してから、この時間が過ぎた最初の起動だけ。 */
    static final long FULL_AGAIN_AFTER_MS = 3 * 60 * 60 * 1000L;

    /**
     * 全編を流すか。初めて・更新の後(版が変わった)・前の全編から 3 時間以上たった起動では全編、
     * それ以外(同じドライブの中の開き直し・再起動)は完成形を短く見せるだけにする。時計が戻った時も全編。
     */
    static boolean playFull(long now, long lastFullAt, int version, int lastFullVersion) {
        if (lastFullAt <= 0 || version != lastFullVersion) return true;
        long gap = now - lastFullAt;
        return gap < 0 || gap >= FULL_AGAIN_AFTER_MS;
    }
}
