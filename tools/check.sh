#!/bin/bash
# Duo Cruise の検査（check）を 1 本で動かす。.upbeater/check.yml はこれを呼ぶだけ。
# 自宅の Mac のランナーでも、作業場所（WORLD ruler. の test_run）でも同じ命令「bash tools/check.sh」で回す。
# 中身は以前 check.yml に並べていた 4 つの手順そのまま（GITHUB_ENV・GITHUB_PATH は、この中で次の手順へ受け渡す）
set -euo pipefail
cd "$(dirname "$0")/.."
ROOT="$PWD"
export BT_SIGN="${BT_SIGN:-34.0.0}" BT_READ="${BT_READ:-37.0.0}"
export RUNNER_TEMP="${RUNNER_TEMP:-$(mktemp -d)}"
export GITHUB_ENV="$(mktemp)" GITHUB_PATH="$(mktemp)"
carry() {  # 手順が GITHUB_ENV・GITHUB_PATH に書いた値を、次の手順へ渡す
  set -a; . "$GITHUB_ENV"; set +a
  while IFS= read -r p; do [ -n "$p" ] && PATH="$p:$PATH"; done < "$GITHUB_PATH"; export PATH
}

echo "== ツールをそろえる（Java 17・21・25、Gradle、Android SDK）"
(
cd "$ROOT"
set -euo pipefail
TOOLS="$HOME/.duo-cruise/tools"
mkdir -p "$TOOLS"
# Java は「そのバージョンの JDK（javac を持ち、バージョンが合うもの）」を使う。Mac に無いバージョンは Eclipse Temurin から
# ~/.duo-cruise/tools/jdk-<バージョン> にダウンロードする（公開元の SHA-256 と照らし合わせてから使う。Mac の全体には入れない）
ok_jdk() { [ -n "$1" ] && [ -x "$1/bin/javac" ] && "$1/bin/java" -version 2>&1 | grep -qE "version \"$2[\".]"; }
case "$(uname -m)" in arm64) ARCH=aarch64 ;; x86_64) ARCH=x64 ;; *) echo "この Mac の種類に対応していません：$(uname -m)"; exit 1 ;; esac
JAVA_PATHS=""
for v in 17 21 25; do
  H="$TOOLS/jdk-$v/Contents/Home"
  ok_jdk "$H" "$v" || H="$(/usr/libexec/java_home -v "$v" 2>/dev/null || true)"
  if ! ok_jdk "$H" "$v"; then
    echo "Java $v の JDK をダウンロードします（Mac にあったもの：${H:-なし}）"
    T="$(mktemp -d)"
    curl -fsSL -o "$T/a.json" "https://api.adoptium.net/v3/assets/latest/$v/hotspot?os=mac&architecture=$ARCH&image_type=jdk&vendor=eclipse"
    PICK="$(python3 -c 'import json,sys; p=json.load(open(sys.argv[1]))[0]["binary"]["package"]; print(p["link"], p["checksum"])' "$T/a.json")"
    URL="${PICK%% *}"; SUM="${PICK##* }"
    case "$URL" in https://github.com/adoptium/*|https://*.adoptium.net/*) ;; *) echo "ダウンロード先が Temurin ではありません：$URL"; exit 1 ;; esac
    curl -fsSL -o "$T/jdk.tar.gz" "$URL"
    [ "$(shasum -a 256 "$T/jdk.tar.gz" | cut -d' ' -f1)" = "$SUM" ] || { echo "Java $v の SHA-256 が合いません"; exit 1; }
    mkdir -p "$T/x" && tar -xzf "$T/jdk.tar.gz" -C "$T/x"
    rm -rf "$TOOLS/jdk-$v"
    mv "$T/x/"*/ "$TOOLS/jdk-$v"
    rm -rf "$T"
    H="$TOOLS/jdk-$v/Contents/Home"
    ok_jdk "$H" "$v" || { echo "ダウンロードした Java $v を使えません"; exit 1; }
  fi
  echo "Java ${v}：${H}"
  JAVA_PATHS="${JAVA_PATHS:+$JAVA_PATHS,}$H"
  [ "$v" = 21 ] && echo "JAVA_HOME=$H" >> "$GITHUB_ENV"
done
# この手順の中の Gradle・sdkmanager にも、そろえた Java 21 を使わせる（作業場所には JAVA_HOME が無い）
export JAVA_HOME="$(sed -n 's/^JAVA_HOME=//p' "$GITHUB_ENV" | tail -1)"
# Gradle の設定は、このビルド専用の置き場所のファイルで渡す（場所に空白があっても崩れない）
GH="$HOME/.duo-cruise/gradle-home"
mkdir -p "$GH"
printf 'org.gradle.java.installations.paths=%s\norg.gradle.java.installations.auto-download=false\n' "$JAVA_PATHS" > "$GH/gradle.properties"
echo "GRADLE_USER_HOME=$GH" >> "$GITHUB_ENV"
# Gradle（Actions のときと同じ 8.14.3。配布元の SHA-256 と照らし合わせてから使う）
GV=8.14.3
if [ ! -x "$TOOLS/gradle-$GV/bin/gradle" ]; then
  echo "Gradle $GV をダウンロードします"
  T="$(mktemp -d)"
  curl -fsSL -o "$T/g.zip" "https://services.gradle.org/distributions/gradle-$GV-bin.zip"
  WANT="$(curl -fsSL "https://services.gradle.org/distributions/gradle-$GV-bin.zip.sha256" | tr -d '[:space:]')"
  GOT="$(shasum -a 256 "$T/g.zip" | cut -d' ' -f1)"
  [ -n "$WANT" ] && [ "$WANT" = "$GOT" ] || { echo "Gradle の SHA-256 が合いません"; exit 1; }
  unzip -q "$T/g.zip" -d "$TOOLS"
  rm -rf "$T"
fi
echo "$TOOLS/gradle-$GV/bin" >> "$GITHUB_PATH"
"$TOOLS/gradle-$GV/bin/gradle" --version | grep -E "^Gradle "
# Android SDK（あればそれを使う。無ければ Google の一覧から cmdline-tools をダウンロードし、SHA-1 を照らし合わせる）
SDK="${ANDROID_HOME:-$HOME/Library/Android/sdk}"
SDKM="$SDK/cmdline-tools/latest/bin/sdkmanager"
if [ ! -x "$SDKM" ]; then
  echo "Android SDK の cmdline-tools をダウンロードします：$SDK"
  T="$(mktemp -d)"
  curl -fsSL -o "$T/repo.xml" https://dl.google.com/android/repository/repository2-3.xml
  PICK="$(python3 -c 'import sys, xml.etree.ElementTree as ET
r = ET.parse(sys.argv[1]).getroot()
for p in r.iter():
    if p.tag.endswith("remotePackage") and p.get("path") == "cmdline-tools;latest":
        for a in p.iter():
            if a.tag.endswith("archive") and next((x.text for x in a.iter() if x.tag.endswith("host-os")), "") == "macosx":
                print(next(x.text for x in a.iter() if x.tag.endswith("url")), next(x.text for x in a.iter() if x.tag.endswith("checksum"))); sys.exit(0)
sys.exit("cmdline-tools が一覧に見つかりません")' "$T/repo.xml")"
  URL="${PICK%% *}"; SHA1="${PICK##* }"
  curl -fsSL -o "$T/c.zip" "https://dl.google.com/android/repository/$URL"
  [ "$(shasum -a 1 "$T/c.zip" | cut -d' ' -f1)" = "$SHA1" ] || { echo "cmdline-tools の SHA-1 が合いません"; exit 1; }
  mkdir -p "$SDK/cmdline-tools"
  rm -rf "$SDK/cmdline-tools/latest"
  unzip -q "$T/c.zip" -d "$T/x"
  mv "$T/x/cmdline-tools" "$SDK/cmdline-tools/latest"
  rm -rf "$T"
fi
echo "ANDROID_HOME=$SDK" >> "$GITHUB_ENV"
yes | "$SDKM" --licenses > /dev/null || true
"$SDKM" "platforms;android-34" "platforms;android-37.0" "build-tools;$BT_SIGN" "build-tools;$BT_READ" \
  "ndk;27.0.12077973" "ndk;28.2.13676358" "cmake;3.22.1" > /dev/null
echo "ツールがそろいました"
)
carry

echo "== tools の構文を確かめる"
(
cd "$ROOT"
set -euo pipefail
for f in tools/*.py; do python3 -m py_compile "$f"; echo "py_compile 合格：$f"; done
find tools -name '*.pyc' -delete; find tools -name __pycache__ -type d -exec rmdir {} + 2>/dev/null || true
for f in tools/*/worker.js; do node --check "$f"; echo "node --check 合格：$f"; done
for f in tools/*.sh; do bash -n "$f"; echo "bash -n 合格：$f"; done
)
carry

echo "== 更新アプリ（Duo Cruise Market）の単体試験"
(
cd "$ROOT/apps/updater"
set -euo pipefail
echo "sdk.dir=$ANDROID_HOME" > local.properties
gradle --no-daemon testDebugUnitTest -Pvc=1
)
carry

echo "== Duo Cruise 本体のコンパイルと試験（PanesLogicTest・TurnPlanTest・DialServerTest・CorporateMotionTest・CarAudioTest）"
(
cd "$ROOT/apps/duo"
set -euo pipefail
echo "sdk.dir=$ANDROID_HOME" > local.properties
if [ -f gradlew ]; then chmod +x gradlew; ./gradlew --no-daemon compileDebugJavaWithJavac -Pvc=1; else gradle --no-daemon compileDebugJavaWithJavac -Pvc=1; fi
CLS="app/build/intermediates/javac/debug/compileDebugJavaWithJavac/classes"
RJAR="app/build/intermediates/compile_r_class_jar/debug/generateDebugRFile/R.jar"
# RhetoricISM の起動演出の計算の核(Kotlin。jp.loverhetoric.rhetoricism)は、AGP の組み込みの Kotlin が別の場所に作る。Kotlin の標準ライブラリも足す
KCLS="app/build/intermediates/built_in_kotlinc/debug/compileDebugKotlin/classes"
[ -d "$KCLS/jp/loverhetoric/rhetoricism" ] || { echo "起動演出の共通部品(Kotlin)のクラスが見つかりません：$KCLS"; exit 1; }
KSTD="$(find "$GRADLE_USER_HOME/caches/modules-2/files-2.1/org.jetbrains.kotlin/kotlin-stdlib" -name 'kotlin-stdlib-2.*.jar' ! -name '*-sources.jar' 2>/dev/null | sort -V | tail -1)"
[ -n "$KSTD" ] || { echo "Kotlin の標準ライブラリが見つかりません"; exit 1; }
CP="$CLS:$KCLS:$KSTD:$RJAR:$ANDROID_HOME/platforms/android-34/android.jar"
OUT="$RUNNER_TEMP/duo-test-classes"
rm -rf "$OUT" && mkdir -p "$OUT"
for t in main.PanesLogicTest main.TurnPlanTest main.tv.DialServerTest main.CorporateMotionTest main.CarAudioTest; do
  f="app/src/test/java/com/yuki/duocruise/$(echo "$t" | tr . /).java"
  "$JAVA_HOME/bin/javac" -encoding UTF-8 --release 17 -cp "$CP" -d "$OUT" "$f"
  "$JAVA_HOME/bin/java" -cp "$OUT:$CP" "com.yuki.duocruise.$t" > "$OUT/$t.log" 2>&1 || { cat "$OUT/$t.log"; echo "$t が不合格です"; exit 1; }
  grep -q "すべて合格" "$OUT/$t.log" || { cat "$OUT/$t.log"; echo "$t に「すべて合格」が出ません"; exit 1; }
  echo "$t: $(grep 'すべて合格' "$OUT/$t.log")"
done
)
carry

echo "== Mac の入れ替えの定義の確かめ"
bash "$ROOT/tools/test-install-mac.sh"

echo "検査はすべて合格"
