#!/bin/bash
# .upbeater/install-mac.yml の確かめ：apps/slate の変更が main に入ると起き、Mac の Duo Slate が新しい物に置き換わる（一時の HOME で動かす。実物には触れない）
set -euo pipefail
cd "$(dirname "$0")/.."
DEF=.upbeater/install-mac.yml
ruby -ryaml -e 'y = YAML.load_file(ARGV[0]); push = (y["on"] || y[true])["push"]; abort "main への push で起きません" unless push["branches"].include?("main") && push["paths"].include?("apps/slate/**")' "$DEF"
T="$(mktemp -d)"
trap 'rm -rf "$T"' EXIT
NEW="$T/work/apps/slate/build/mac-dd/Build/Products/Release/DuoSlate.app"
mkdir -p "$T/bin" "$NEW" "$T/home/Applications/DuoSlate.app"
echo new > "$NEW/marker"
echo old > "$T/home/Applications/DuoSlate.app/marker"
for c in codesign open pkill; do printf '#!/bin/sh\nexit 0\n' > "$T/bin/$c"; done
printf '#!/bin/sh\nexit 1\n' > "$T/bin/pgrep"
chmod +x "$T/bin/"*
ruby -ryaml -e 'puts YAML.load_file(ARGV[0])["jobs"]["mac"]["steps"].find { |s| s["name"] == "署名を確かめて入れ替える" }["run"]' "$DEF" \
  | sed 's#^LSREGISTER=.*#LSREGISTER=/usr/bin/true#' > "$T/swap.sh"
(cd "$T/work" && HOME="$T/home" PATH="$T/bin:$PATH" bash "$T/swap.sh") > "$T/swap.log"
grep -q "入れ替えが完了しました" "$T/swap.log"
[ "$(cat "$T/home/Applications/DuoSlate.app/marker")" = new ]
[ "$(cat "$T/home/Library/Application Support/DuoSlate/previous/marker")" = old ]
echo "合格：Duo Slate の入れ替え"
