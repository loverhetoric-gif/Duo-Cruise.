package com.yuki.duocruise.updater;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** 入れ始めたセッションの結果を待つ間の決まり(2026-12-05 車で、画面を開くたびの確認がセッションを捨てていた)。 */
public class UpdateEngineTest {
    @Test public void waitsForResultUntilDeadlineOrSettled() {
        String pkg = "com.yuki.duocruise.main";
        UpdateEngine.settled(pkg);
        assertFalse(UpdateEngine.inFlight(pkg, 1000));
        UpdateEngine.markInFlight(pkg, 1000 + UpdateEngine.IN_FLIGHT_MS);
        assertTrue(UpdateEngine.inFlight(pkg, 1000));
        assertTrue(UpdateEngine.inFlight(pkg, 1000 + UpdateEngine.IN_FLIGHT_MS - 1));
        assertFalse(UpdateEngine.inFlight(pkg, 1000 + UpdateEngine.IN_FLIGHT_MS));
        assertFalse(UpdateEngine.inFlight("com.yuki.duocruise.updater", 1000));
        UpdateEngine.settled(pkg);
        assertFalse(UpdateEngine.inFlight(pkg, 1000));
        assertFalse(UpdateEngine.inFlight(null, 1000));
    }
}
