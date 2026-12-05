package com.yuki.duocruise.main;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * いま開いている CarPlay の音の流れ(audioType)と、そこから決まる YouTube の扱い。Android に頼らない計算だけ(試験: CarAudioTest)。
 *
 * <ul>
 *   <li>ナビの声・通知音(default・alert・compatibility など) → 声の間(YouTube を無音へ・スロー/一時停止)</li>
 *   <li>電話・Siri(telephony・speechrecognition) → YouTube を一時停止</li>
 *   <li>音楽(media) → YouTube はそのまま(メディアキーを CarPlay へ)</li>
 * </ul>
 *
 * <p>2026-12-05 の不具合: CarPlay をつなぎ直す(restartCar)・止める(stopCar)時、音楽・電話の流れ(carSounds)は消していたが、
 * ナビの声の流れ(carVoices)を消していなかった。つなぎ直しの後は、前のつなぎの「流れが閉じた」の知らせが世代の違いで捨てられるため、
 * ナビの声の途中で切れると「声の間」が残り続け、YouTube が無音・スロー(または一時停止)のまま戻らなかった。
 * 流れは一つの集合で持ち、{@link #reset()} で必ず全部を消す。
 */
final class CarAudio {
    private final Set<String> open = new LinkedHashSet<>();

    /** ナビの声・通知音か(この間だけ YouTube を無音へ)。 */
    static boolean isVoiceType(String t) {
        return !t.equals("media") && !t.equals("telephony") && !t.equals("speechrecognition");
    }

    /** 電話・Siri か(この間は YouTube を一時停止)。 */
    static boolean isCallType(String t) {
        return t.equals("telephony") || t.equals("speechrecognition");
    }

    /** 流れが開いた/閉じた。 */
    void set(String audioType, boolean active) {
        if (active) open.add(audioType); else open.remove(audioType);
    }

    /** 全部の流れを消し、消した流れを返す(つなぎ直し・停止・CarPlay の切断)。 */
    List<String> reset() {
        List<String> was = new ArrayList<>(open);
        open.clear();
        return was;
    }

    boolean isEmpty() { return open.isEmpty(); }

    /** 音楽(media)が流れているか。 */
    boolean media() { return open.contains("media"); }

    /** ナビの声・通知音が一つでも開いているか。 */
    boolean voice() {
        for (String t : open) if (isVoiceType(t)) return true;
        return false;
    }

    /** 電話・Siri が開いているか。 */
    boolean call() {
        for (String t : open) if (isCallType(t)) return true;
        return false;
    }

    /** 音楽以外(ナビ・通知・電話・Siri)が開いているか(左右の比率の自動の切り替えに使う)。 */
    boolean nonMedia() {
        for (String t : open) if (!t.equals("media")) return true;
        return false;
    }

    /** 開いているナビの声・通知音の一覧(記録用)。 */
    Set<String> voices() {
        Set<String> v = new LinkedHashSet<>();
        for (String t : open) if (isVoiceType(t)) v.add(t);
        return Collections.unmodifiableSet(v);
    }

    /** 開いている流れの一覧(記録用)。 */
    Set<String> all() { return Collections.unmodifiableSet(new LinkedHashSet<>(open)); }

    @Override public String toString() { return open.toString(); }
}
