#!/bin/bash
# 把 touch-side 编出来的 bootloader / 分区表 / 程式合成一个「完整固件.bin」（从 0x0 开始）。
# APP 烧录页只收这种整包：它会自己解析分区表，只写要动的区段，键位留著。
# 用法：bash tools/make-firmware.sh [输出路径]
set -eo pipefail
cd "$(dirname "$0")/.."
ROOT=$(pwd)
B=touch-side/build
OUT=${1:-$ROOT/firmware-LSR-$(date +%Y%m%d).bin}

IDF=$ROOT/.tools/esp-idf-v5.5.1
export IDF_PATH=$IDF IDF_TOOLS_PATH=$ROOT/.tools/espressif
[ -f "$IDF/export.sh" ] || { echo "找不到 ESP-IDF，先跑 bash idf.sh touch-side build"; exit 1; }
. "$IDF/export.sh" >/dev/null

bash "$ROOT/tools/mark4mb.sh"          # 一律标 4MB 闪存（8MB 的 N8R8 板子才开得起来）

for f in bootloader/bootloader.bin partition_table/partition-table.bin touch_side.bin; do
    [ -f "$B/$f" ] || { echo "缺少 $B/$f，先编译 touch-side"; exit 1; }
done

ESPTOOL=$(command -v esptool.py || command -v esptool)
python3 "$ESPTOOL" --chip esp32s3 merge_bin -o "$OUT" \
    --flash_mode dio --flash_freq 80m --flash_size 4MB \
    0x0 "$B/bootloader/bootloader.bin" \
    0x8000 "$B/partition_table/partition-table.bin" \
    0x10000 "$B/touch_side.bin"

ls -l "$OUT"
echo "固件版本：$(strings "$B/touch_side.bin" | grep -m1 '^KMFW=' || true)"
echo "烧写：TEST_FW_B=$OUT TEST_NAME=<APP 版本，如 2.0.9> bash android-app/build.sh   # 内嵌即烧录页「正式版L」"
