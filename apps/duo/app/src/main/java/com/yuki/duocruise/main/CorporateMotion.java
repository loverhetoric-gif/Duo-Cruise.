package com.yuki.duocruise.main;

import jp.loverhetoric.rhetoricism.RILaunch;
import jp.loverhetoric.rhetoricism.RILaunchPalette;
import jp.loverhetoric.rhetoricism.RILaunchState;
import jp.loverhetoric.rhetoricism.RILaunchTimeline;
import jp.loverhetoric.rhetoricism.RILaunchTokens;

/**
 * LOVE rhetoric のロゴの演出(短縮版・約 3.4 秒)を、{@link CorporateView} が描く形に渡すつなぎ。
 *
 * <p>時刻ごとの形は、RhetoricISM の共通部品の計算の核 {@code RILaunch.state}(platforms/android の
 * RhetoricLaunchMotionCore.kt・RhetoricLaunchMotionTokens.kt を写したもの。jp.loverhetoric.rhetoricism)だけが決める。
 * 値は tokens/launch-motion.json(正本は love-rhetoric-brand 第 4 版の shortLogoMotion)。ここで式・値を持たない。
 * DuoCruise の本体は Java で Compose が無いため、描く部品(Compose の RhetoricLaunchMotion)の代わりに
 * {@link CorporateView} が同じ状態を Canvas に描く(RhetoricISM LAUNCH-MOTION.md §4-2:独自の演出があるアプリ)。
 */
final class CorporateMotion {
    private CorporateMotion() {}

    /** 短縮版の時刻の表(アプリの起動画面。§2-2)。 */
    static final RILaunchTimeline TIMELINE = RILaunchTokens.INSTANCE.getShort();
    /** 完成の時刻(秒)。 */
    static final double DURATION = TIMELINE.getCompleteAt();

    // 寸法(ロゴ＋アイコンの SVG の座標。アイコンの一辺 1133.3)
    static final double ICON_LEFT = RILaunchTokens.iconLeft, ICON_TOP = RILaunchTokens.iconTop, SIDE = RILaunchTokens.iconSide;
    static final double CENTER_X = RILaunchTokens.centerX, CENTER_Y = RILaunchTokens.centerY, INTRO_SCALE = RILaunchTokens.introScale;
    static final double DOT_CX = RILaunchTokens.dotCX, DOT_CY = RILaunchTokens.dotCY, DOT_R = RILaunchTokens.dotR;
    static final double PERIOD_CX = RILaunchTokens.periodCX, PERIOD_CY = RILaunchTokens.periodCY, PERIOD_R = RILaunchTokens.periodR;
    /** ロゴ＋アイコンの完成形の幅(アイコンの左の縁から句点の右の縁まで)。 */
    static final double WIDTH = (PERIOD_CX + PERIOD_R) - ICON_LEFT;
    /** 演出の枠の高さ(①〜③の大きいアイコンが入る高さ)。 */
    static final double HEIGHT = INTRO_SCALE * SIDE;

    /** 時刻ごとの形。値は描く側がそのまま使う。 */
    static final class Frame {
        double fillAlpha, dotAlpha, dotX, dotY, dotScale = 1;
        double lAlpha, lRise;
        double iconX, iconY, iconScale = 1;
        double textX;
        double lX, lY, lScale = 1;
        /** アイコンの中の L の色(地の色に合わせて、共通部品が混ぜたもの)。 */
        int lColor;
    }

    /** 時刻 t(秒)・地(dark は黒地)の形を f に入れる。 */
    static Frame frame(double t, boolean dark, Frame f) {
        RILaunchState s = RILaunch.INSTANCE.state(t, dark ? "dark" : "light", TIMELINE);
        f.fillAlpha = s.getSquareOpacity();
        f.dotAlpha = s.getDotOpacity();
        f.dotX = s.getDotX();
        f.dotY = s.getDotY();
        f.dotScale = s.getDotS();
        f.lAlpha = s.getLetterInOpacity();
        f.lRise = s.getLetterInY();
        f.iconX = s.getIconX();
        f.iconY = s.getIconY();
        f.iconScale = s.getIconS();
        f.textX = s.getWordX();
        f.lX = s.getLX();
        f.lY = s.getLY();
        f.lScale = s.getLS();
        f.lColor = opaque(s.getLColor());
        return f;
    }

    /** アイコンの右の縁(ここより左のロゴは隠す)。 */
    static double iconRight(Frame f) { return f.iconScale * (ICON_LEFT + SIDE) + f.iconX; }

    // ───────── 色(共通部品の palette。白地 light・黒地 dark) ─────────

    private static RILaunchPalette palette(boolean dark) { return RILaunchTokens.INSTANCE.getPalette().get(dark ? "dark" : "light"); }
    private static int opaque(long rgb) { return 0xFF000000 | (int) (rgb & 0xFFFFFF); }

    /** 地:白 #FAFAFA・墨 #141414(純白・純黒は使わない。RhetoricISM LAUNCH-MOTION §3)。 */
    static int groundColor(boolean dark) { return opaque(palette(dark).getGround()); }
    static int textColor(boolean dark) { return opaque(palette(dark).getText()); }
    static int squareColor(boolean dark) { return opaque(palette(dark).getSquare()); }
    /** 印の丸の朱(四角の色で選ぶ。黒地 #C8321E・白地 #D3341F。LAUNCH-MOTION §3)。 */
    static int dotColor(boolean dark) { return opaque(palette(dark).getDot()); }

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
