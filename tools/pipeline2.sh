#!/bin/bash
# 全自动：编译固件 → 合成完整固件 → 打出内建固件的测试版 APK。可以 unattended 跑完。
set -x
cd "$(dirname "$0")/.."
ROOT=$(pwd)
LOG=$ROOT/.tools/pipeline.log
exec >> "$LOG" 2>&1

echo "=== $(date +%H:%M:%S) 开始"
# 1. 等别的编译退出
while pgrep -x ninja >/dev/null; do sleep 5; done

# 2. 固件版本号（今天第 1 版）
python3 - "$ROOT/touch-side/main/version.h" <<'PY'
import re, sys
p = sys.argv[1]
s = open(p, encoding='utf-8').read()
s = re.sub(r'#define FW_BUILD \d+', '#define FW_BUILD 2026121601', s, count=1)
open(p, 'w', encoding='utf-8').write(s)
PY

# 3. 编译
bash tools/fast-build.sh || exit 1
echo "=== 编译完成 $(date +%H:%M:%S)"

# 4. 合成完整固件
bash tools/make-firmware.sh "$ROOT/LSR-固件-2026121601.bin" || exit 1

# 5. 测试版 APK（内建固件）
cd "$ROOT/android-app"
TEST_FW_B="$ROOT/LSR-固件-2026121601.bin" TEST_NAME="2.0.2-测试1" bash build.sh || exit 1
cp build/LSR.apk "$ROOT/LSR-2.0.2-测试1.apk"
echo "=== 全部完成 $(date +%H:%M:%S)"
