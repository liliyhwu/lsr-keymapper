#!/bin/bash
# 一次跑完：等固件编译结束 → 改版本号再增量编 → 合成完整固件 → 打出内建测试固件的 APK。
# 用法：bash tools/pipeline.sh
set -eo pipefail
cd "$(dirname "$0")/.."
ROOT=$(pwd)
LOG=$ROOT/.tools/pipeline.log
say() { echo "[$(date +%H:%M:%S)] $*" | tee -a "$LOG"; }

say "等正在跑的编译结束"
while pgrep -f "ninja all" >/dev/null; do sleep 5; done

say "改固件版本号"
python3 - "$ROOT/touch-side/main/version.h" <<'PY'
import re, sys
p = sys.argv[1]
s = open(p, encoding='utf-8').read()
s = re.sub(r'#define FW_BUILD \d+', '#define FW_BUILD 2026121601', s, count=1)
open(p, 'w', encoding='utf-8').write(s)
PY
grep -m1 "define FW_BUILD" touch-side/main/version.h | tee -a "$LOG"

say "增量编译 touch-side"
bash idf.sh touch-side build >> "$LOG" 2>&1
say "编译完成"

say "合成完整固件"
bash tools/make-firmware.sh "$ROOT/LSR-固件-2026121601.bin" >> "$LOG" 2>&1
ls -l "$ROOT/LSR-固件-2026121601.bin" | tee -a "$LOG"

say "打包测试版 APK（内建固件）"
cd "$ROOT/android-app"
TEST_FW_B="$ROOT/LSR-固件-2026121601.bin" TEST_NAME="2.0.2-测试1" bash build.sh >> "$LOG" 2>&1
cp build/LSR.apk "$ROOT/LSR-2.0.2-测试1.apk"
ls -l "$ROOT/LSR-2.0.2-测试1.apk" | tee -a "$LOG"
say "全部完成"
