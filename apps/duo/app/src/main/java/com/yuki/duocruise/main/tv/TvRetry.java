package com.yuki.duocruise.main.tv;

/** YouTube の枠を、ネットが無くて読めなかった時に読み直す決まり(Android に依らない。試験で確かめる)。 */
public final class TvRetry {
    private TvRetry() {}

    /**
     * ネットの都合の失敗か(WebViewClient の ERROR_HOST_LOOKUP -2・ERROR_CONNECT -6・ERROR_IO -7・ERROR_TIMEOUT -8)。
     * ERR_INTERNET_DISCONNECTED は -2 で来る。ページの不具合(-1 など)では読み直さない(読み直しが止まらなくなるため)。
     */
    public static boolean isNetError(int code) {
        return code == -2 || code == -6 || code == -7 || code == -8;
    }

    /** n 回目(0 から)の読み直しまでの待ち(ミリ秒)。3→6→12→24→30 秒、以後 30 秒。 */
    public static long delayMs(int n) {
        return Math.min(30_000L, 3_000L << Math.min(4, Math.max(0, n)));
    }
}
