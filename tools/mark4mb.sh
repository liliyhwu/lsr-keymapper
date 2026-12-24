#!/bin/bash
# 把编好的 bootloader / 程式重新标成 4MB 闪存（2026-12-16 上游同步）。
# 原因：标 16MB 时，8MB 的板子（N8R8）开机检查不过、一直重启。标 4MB 在 4/8/16MB 板上都能跑。
# 直接对已有的 .elf 重跑 elf2image，不改 sdkconfig，所以不会触发全量重编。
set -eo pipefail
cd "$(dirname "$0")/.."
ROOT=$(pwd)
B=touch-side/build
IDF=$ROOT/.tools/esp-idf-v5.5.1
PY=$ROOT/.tools/espressif/python_env/idf5.5_py3.12_env/bin/python
ESP=$IDF/components/esptool_py/esptool/esptool.py
[ -f "$PY" ] && [ -f "$ESP" ] || { echo "找不到 esptool，先跑 bash idf.sh touch-side build"; exit 1; }
[ -f "$B/bootloader/bootloader.elf" ] && [ -f "$B/touch_side.elf" ] || { echo "缺少 elf，先编 touch-side"; exit 1; }

"$PY" "$ESP" --chip esp32s3 elf2image --flash_mode dio --flash_freq 80m --flash_size 4MB \
    --min-rev-full 0 --max-rev-full 99 -o "$B/bootloader/bootloader.bin" "$B/bootloader/bootloader.elf" >/dev/null
"$PY" "$ESP" --chip esp32s3 elf2image --flash_mode dio --flash_freq 80m --flash_size 4MB \
    --elf-sha256-offset 0xb0 --min-rev-full 0 --max-rev-full 99 -o "$B/touch_side.bin" "$B/touch_side.elf" >/dev/null

python3 - "$B" <<'EOF'
import sys, pathlib
b = pathlib.Path(sys.argv[1])
for f in ("bootloader/bootloader.bin", "touch_side.bin"):
    d = (b / f).read_bytes()
    assert d[0] == 0xE9 and d[3] >> 4 == 2, f"{f} 标的闪存不是 4MB（{d[3]:#x}）"
    print(f"{f}: 闪存标记 4MB ✓  大小 {len(d)}")
EOF
