package com.yuki.duocruise.main;

/**
 * 起動演出の小さな計算(Android に依存しない。CorporateMotionTest で試験する)。
 */
final class BootMath {
    private BootMath() {}

    /**
     * 素材の元の幅 src を、target を下回らない範囲で 1/2・1/4… に縮める割合(BitmapFactory の inSampleSize)。
     * 起動演出の素材(1024×1024)を、画面に描く大きさ(OTTO で 173px)近くまで縮めて読むために使う。
     */
    static int sampleSize(int src, int target) {
        int n = 1;
        if (src <= 0 || target <= 0) return n;
        while (src / (n * 2) >= target) n *= 2;
        return n;
    }

    /** ロゴの演出が溶ける割合 d(0〜1)のときの不透明度。直線(RhetoricISM LAUNCH-MOTION §4-1)。 */
    static float dissolveAlpha(float d) { return 1f - Math.max(0f, Math.min(1f, d)); }

    /** DuoCruise の起動演出を見せる時間(消える前まで。ms)。動きを減らす設定 > 開き直し > ふつう の順。 */
    static long splashShowMs(boolean still, boolean brief, long animMs, long stillMs, long briefMs) {
        return still ? stillMs : brief ? briefMs : animMs;
    }
}
