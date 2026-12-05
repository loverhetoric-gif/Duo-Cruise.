package com.yuki.duocruise.main;

/**
 * CorporateMotion(LOVE rhetoric のロゴの演出・短縮版)の試験。JUnit は使わない main で動くプログラム(.upbeater/check.yml で動かす)。
 * 数値の正は love-rhetoric-brand 第 4 版の tokens/motion.json の shortLogoMotion と logo/love-rhetoric_lockup_*.svg。
 */
public final class CorporateMotionTest {
    private static int failures, passes;

    public static void main(String[] args) {
        CorporateMotion.Frame f = new CorporateMotion.Frame();

        // 始め:四角は透明、句点・L は出ていない、アイコンは 2.2 倍で中心
        CorporateMotion.frame(0, false, f);
        near("t=0 四角は透明", f.fillAlpha, 0);
        near("t=0 句点は出ていない", f.dotAlpha, 0);
        near("t=0 L は出ていない", f.lAlpha, 0);
        near("t=0 アイコンは 2.2 倍", f.iconScale, 2.2);
        // 2.2 倍のアイコンの中心が、ロゴ＋アイコン全体の中心に来る
        double cx = f.iconScale * (CorporateMotion.ICON_LEFT + CorporateMotion.SIDE / 2) + f.iconX;
        double cy = f.iconScale * (CorporateMotion.ICON_TOP + CorporateMotion.SIDE / 2) + f.iconY;
        near("t=0 アイコンの中心(横)", cx, CorporateMotion.CENTER_X, 1.0);
        near("t=0 アイコンの中心(縦)", cy, CorporateMotion.CENTER_Y, 1.0);

        // ① 0.6 秒で四角の色が出そろう
        CorporateMotion.frame(0.6, false, f);
        near("t=0.6 四角は不透明", f.fillAlpha, 1);
        CorporateMotion.frame(0.3, false, f);
        check("t=0.3 四角は浮かぶ途中", f.fillAlpha > 0.2 && f.fillAlpha < 0.8);

        // ② 0.9 秒に着地(I2 の句点の位置)、1.04 秒は弾みの頂点(落差の 12% 上)
        CorporateMotion.frame(0.9, false, f);
        near("t=0.9 句点は I2 の位置(縦)", f.dotY, -44.2);
        near("t=0.9 句点は I2 の位置(横)", f.dotX, -19.3);
        near("t=0.9 句点は I2 の大きさ", f.dotScale, 0.667);
        double top = CorporateMotion.ICON_TOP + 85 * 0.667 - 855, h = -44.2 - top;
        CorporateMotion.frame(1.04, false, f);
        near("t=1.04 1 回目の弾みは落差の 12%", f.dotY, -44.2 - h * 0.12, 0.5);
        CorporateMotion.frame(1.27, false, f);
        near("t=1.27 2 回目の弾みは落差の 4%", f.dotY, -44.2 - h * 0.04, 0.5);
        CorporateMotion.frame(0.5, false, f);
        near("t=0.5 句点は枠の上の縁から", f.dotY, top, 0.5);

        // ③ L は 2.0 秒で出そろう
        CorporateMotion.frame(2.0, false, f);
        near("t=2.0 L は不透明", f.lAlpha, 1);
        near("t=2.0 L は定位置", f.lRise, 0);

        // ⑤ 3.4 秒で完成形(ロゴ＋アイコンの SVG と同じ:変形なし、L はロゴの頭に合流、句点は I4 の印の丸)
        CorporateMotion.frame(CorporateMotion.DURATION, false, f);
        near("完成 アイコンは等倍", f.iconScale, 1);
        near("完成 アイコンは完成の位置(横)", f.iconX, 0);
        near("完成 アイコンは完成の位置(縦)", f.iconY, 0);
        near("完成 ロゴは完成の位置", f.textX, 0);
        check("完成 L はロゴの文字の色(白地は墨)", f.lColor == CorporateMotion.textColor(false));
        check("完成 L はロゴの文字の色(黒地は生成り)", CorporateMotion.frame(CorporateMotion.DURATION, true, new CorporateMotion.Frame()).lColor == CorporateMotion.textColor(true));
        check("始め L はアイコンの中の色(白地は生成り)", CorporateMotion.frame(1.5, false, new CorporateMotion.Frame()).lColor == 0xFFF4F2EE);
        near("完成 L は等倍", f.lScale, 1);
        near("完成 L は位置どおり(横)", f.lX, 0);
        near("完成 L は位置どおり(縦)", f.lY, 0);
        near("完成 句点は I4 の印の丸(横)", f.dotX, 0);
        near("完成 句点は I4 の印の丸(縦)", f.dotY, 0);
        near("完成 句点は I4 の大きさ", f.dotScale, 1);
        near("完成 アイコンの右の縁は SVG の四角の右", CorporateMotion.iconRight(f), CorporateMotion.ICON_LEFT + CorporateMotion.SIDE);
        // 完成の後は動かない
        CorporateMotion.Frame g = CorporateMotion.frame(10, false, new CorporateMotion.Frame());
        near("完成の後も同じ", g.textX + g.iconX + g.dotY + g.lX, 0);

        // 動きは途切れない(1/60 秒ごとに、アイコンの位置が大きく跳ばない)
        double maxJump = 0, px = Double.NaN;
        for (int i = 0; i <= 204; i++) {
            CorporateMotion.frame(i / 60.0, false, f);
            if (!Double.isNaN(px)) maxJump = Math.max(maxJump, Math.abs(f.iconX - px));
            px = f.iconX;
        }
        check("アイコンの動きが途切れない(1 コマ " + Math.round(maxJump) + " 以下)", maxJump < 400);

        // 色:SVG の lockup_light / lockup_dark と同じ
        check("地は白 #FAFAFA・墨 #141414(純白・純黒でない)", CorporateMotion.groundColor(false) == 0xFFFAFAFA && CorporateMotion.groundColor(true) == 0xFF141414);
        check("白地の文字は墨",CorporateMotion.textColor(false) == 0xFF141414);
        check("黒地の文字は生成り", CorporateMotion.textColor(true) == 0xFFF4F2EE);
        check("白地の印の丸は #D3341F", CorporateMotion.dotColor(false) == 0xFFD3341F);
        check("黒地の印の丸は #C8321E", CorporateMotion.dotColor(true) == 0xFFC8321E);

        // 共通部品(RhetoricISM の RILaunch)の短縮版を使っている:完成 3.4 秒、2 回目の弾みの下りは fall(前の Java の写しは直線だった)
        near("完成の時刻は短縮版の 3.4 秒", CorporateMotion.DURATION, 3.4);
        CorporateMotion.frame(1.315, false, f);
        double fallMid = f.dotY;
        check("2 回目の弾みの下りは fall の緩急(始めが遅い。" + Math.round(fallMid * 10) / 10.0 + ")", fallMid < -44.2 - h * 0.04 * 0.5);

        // 形:文字と L の形が読める(命令の数)
        int[] n = new int[4];
        CorporateShapes.Sink s = new CorporateShapes.Sink() {
            @Override public void move(float x, float y) { n[0]++; }
            @Override public void line(float x, float y) { n[1]++; }
            @Override public void quad(float cx, float cy, float x, float y) { n[2]++; }
            @Override public void close() { n[3]++; }
        };
        CorporateShapes.parse(CorporateShapes.WORD, s);
        check("文字の形:M 16・L 69・Q 136・Z 16(" + n[0] + "・" + n[1] + "・" + n[2] + "・" + n[3] + ")", n[0] == 16 && n[1] == 69 && n[2] == 136 && n[3] == 16);
        n[0] = n[1] = n[2] = n[3] = 0;
        CorporateShapes.parse(CorporateShapes.LETTER_L, s);
        check("L の形:M 1・L 5・Z 1", n[0] == 1 && n[1] == 5 && n[2] == 0 && n[3] == 1);

        // 起動のたびの長さ
        long H = 60 * 60 * 1000L, now = 100 * H;
        check("初めては全編", CorporateMotion.playFull(now, 0, 2010, 0));
        check("更新の後は全編", CorporateMotion.playFull(now, now - 60_000, 2011, 2010));
        check("同じ版で 10 分後は完成形だけ", !CorporateMotion.playFull(now, now - 10 * 60_000, 2010, 2010));
        check("3 時間たったら全編", CorporateMotion.playFull(now, now - 3 * H, 2010, 2010));
        check("時計が戻ったら全編", CorporateMotion.playFull(now, now + H, 2010, 2010));

        // YouTube の読み直しの待ち(3→6→12→24→30 秒)
        check("読み直しの待ち 3・6・12・24・30・30 秒",
                com.yuki.duocruise.main.tv.TvRetry.delayMs(0) == 3000 && com.yuki.duocruise.main.tv.TvRetry.delayMs(1) == 6000
                        && com.yuki.duocruise.main.tv.TvRetry.delayMs(2) == 12000 && com.yuki.duocruise.main.tv.TvRetry.delayMs(3) == 24000
                        && com.yuki.duocruise.main.tv.TvRetry.delayMs(4) == 30000 && com.yuki.duocruise.main.tv.TvRetry.delayMs(9) == 30000);
        check("ネットの失敗だけ読み直す(-2 名前・-6 接続・-8 時間切れ・-7 入出力。-1・-10 は読み直さない)",
                com.yuki.duocruise.main.tv.TvRetry.isNetError(-2) && com.yuki.duocruise.main.tv.TvRetry.isNetError(-6)
                        && com.yuki.duocruise.main.tv.TvRetry.isNetError(-8) && com.yuki.duocruise.main.tv.TvRetry.isNetError(-7)
                        && !com.yuki.duocruise.main.tv.TvRetry.isNetError(-1) && !com.yuki.duocruise.main.tv.TvRetry.isNetError(-10));

        // 起動演出の素材の縮め方:OTTO(高さ 480)でシンボル 1024→256(描く 173px を下回らない)、ロゴ 1100→550(描く 442px)
        check("シンボル 1024 を 173px 用に読むと 1/4", BootMath.sampleSize(1024, 173) == 4);
        check("ロゴ 1100 を 442px 用に読むと 1/2", BootMath.sampleSize(1100, 442) == 2);
        check("描く大きさが元より大きい時は縮めない", BootMath.sampleSize(1024, 2000) == 1 && BootMath.sampleSize(1024, 1024) == 1);
        check("幅が分からない時は縮めない", BootMath.sampleSize(0, 173) == 1 && BootMath.sampleSize(1024, 0) == 1);
        check("縮めても描く大きさを下回らない", 1024 / BootMath.sampleSize(1024, 300) >= 300 && 1024 / BootMath.sampleSize(1024, 257) >= 257);
        // ロゴの演出が溶ける:不透明度は直線で 1→0(LAUNCH-MOTION §4-1)
        near("溶け始めは不透明", BootMath.dissolveAlpha(0f), 1);
        near("半分で 0.5(直線)", BootMath.dissolveAlpha(0.5f), 0.5);
        near("溶け終わりは透明", BootMath.dissolveAlpha(1f), 0);
        near("範囲の外は丸める", BootMath.dissolveAlpha(1.4f), 0);
        // 完成後 0.4 秒止め、0.3 秒で溶ける(共通部品の launchScreen.holdAfter・fadeOut)
        check("止める 0.4 秒・溶ける 0.3 秒", CorporateView.HOLD_MS == 400 && CorporateView.DISSOLVE_MS == 300);
        // DuoCruise の起動演出の長さ:ふつう 1.5 秒、同じドライブの中の開き直し 0.7 秒、動きを減らす設定 0.9 秒(こちらが優先)
        check("ふつうは 1.5 秒", BootMath.splashShowMs(false, false, SplashView.ANIM_MS, SplashView.STILL_MS, SplashView.BRIEF_MS) == 1500);
        check("開き直しは 0.7 秒", BootMath.splashShowMs(false, true, SplashView.ANIM_MS, SplashView.STILL_MS, SplashView.BRIEF_MS) == 700);
        check("動きを減らす設定が優先(0.9 秒)", BootMath.splashShowMs(true, true, SplashView.ANIM_MS, SplashView.STILL_MS, SplashView.BRIEF_MS) == 900);

        if (failures == 0) System.out.println("すべて合格(" + passes + " 件)");
        else { System.out.println(failures + " 件 不合格"); System.exit(1); }
    }

    private static void near(String what, double got, double want) { near(what, got, want, 1e-3); }

    private static void near(String what, double got, double want, double tol) {
        check(what + "(" + round(got) + " ≒ " + round(want) + ")", Math.abs(got - want) <= tol);
    }

    private static String round(double v) { return String.valueOf(Math.round(v * 1000) / 1000.0); }

    private static void check(String what, boolean ok) {
        if (ok) { passes++; System.out.println("合格: " + what); }
        else { failures++; System.out.println("不合格: " + what); }
    }
}
