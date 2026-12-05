package com.yuki.duocruise.main;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * CarPlay の音の流れと YouTube の扱いの単体試験(JUnit なし。check.yml が javac で作って動かす)。
 *
 * 2026-12-05 の「YouTube の音声が止まる」不具合の再現と、直した後に止まらないことを確かめる:
 * ナビの声(default)の途中で CarPlay をつなぎ直すと、前は carSounds だけ消して carVoices が残り、
 * YouTube が無音・スローのまま戻らなかった。
 */
public final class CarAudioTest {
    private static int fails = 0, checks = 0;

    private static void ok(boolean c, String what) {
        checks++;
        if (!c) { fails++; System.out.println("NG: " + what); }
    }

    public static void main(String[] a) {
        oldBugReproduced();
        resetClearsVoice();
        types();
        System.out.println(fails == 0 ? "すべて合格(" + checks + " 件)" : fails + " 件 不合格 / " + checks);
        if (fails != 0) System.exit(1);
    }

    /** 前の作り(流れを 2 つの集合で持ち、つなぎ直しで片方だけ消す)では、声の間が残ることを示す。 */
    private static void oldBugReproduced() {
        Set<String> carSounds = new HashSet<>(), carVoices = new HashSet<>();
        // ナビの声が開く
        carSounds.add("default"); carVoices.add("default");
        // 走行中に CarPlay が切れ、自動のつなぎ直し(restartCar)。前の作りは carSounds.clear() だけ
        carSounds.clear();
        // 前のつなぎの「流れが閉じた」は世代が違うので届かない(CarPlayPane の myGeneration == generation)
        boolean voiceStuck = !carVoices.isEmpty();
        ok(voiceStuck, "前の作りでは、つなぎ直しの後も声の間(YouTube 無音・スロー)が残る(不具合の再現)");
    }

    /** 今の作り: つなぎ直し・停止・切断で reset() すると、声の間も電話の間も必ず終わる。 */
    private static void resetClearsVoice() {
        CarAudio c = new CarAudio();
        c.set("default", true);
        ok(c.voice(), "ナビの声が開くと声の間");
        c.set("telephony", true);
        ok(c.call(), "電話が開くと一時停止");
        c.set("media", true);
        ok(c.media(), "音楽が開いている");
        List<String> was = c.reset();
        ok(was.size() == 3, "reset は開いていた 3 つを返す: " + was);
        ok(!c.voice(), "reset の後は声の間でない(YouTube の音が戻る)");
        ok(!c.call(), "reset の後は一時停止でない(YouTube が再開する)");
        ok(!c.media(), "reset の後は音楽でない");
        ok(c.isEmpty(), "reset の後は空");
        // 前のつなぎの「閉じた」が遅れて届いても、壊れない
        c.set("default", false);
        ok(!c.voice(), "遅れた閉じるの知らせでも声の間にならない");
        // 新しいつなぎで声が開けば、また声の間になる
        c.set("alert", true);
        ok(c.voice() && c.voices().contains("alert"), "新しいつなぎの声は効く");
        c.set("alert", false);
        ok(!c.voice(), "閉じれば声の間が終わる");
    }

    private static void types() {
        ok(CarAudio.isVoiceType("default"), "default はナビの声");
        ok(CarAudio.isVoiceType("alert"), "alert は通知音");
        ok(CarAudio.isVoiceType("compatibility"), "compatibility は声の扱い");
        ok(!CarAudio.isVoiceType("media"), "media は声でない");
        ok(!CarAudio.isVoiceType("telephony") && CarAudio.isCallType("telephony"), "telephony は電話");
        ok(!CarAudio.isVoiceType("speechrecognition") && CarAudio.isCallType("speechrecognition"), "Siri は電話の扱い");
        CarAudio c = new CarAudio();
        c.set("media", true);
        ok(!c.nonMedia(), "音楽だけなら比率を変えない");
        c.set("alert", true);
        ok(c.nonMedia(), "通知音が加わると比率を変える");
    }
}
