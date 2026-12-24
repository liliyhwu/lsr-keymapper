#!/bin/bash
# 用 8 并发续编 touch-side（默认按 nproc=2 并联，编译态机器上 syscall 开销大，加并发快很多）
cd "$(dirname "$0")/.."
export IDF_PATH=$PWD/.tools/esp-idf-v5.5.1
export IDF_TOOLS_PATH=$PWD/.tools/espressif
export PYTHONWARNINGS=ignore
. "$IDF_PATH/export.sh" >/dev/null 2>&1
cd touch-side/build
exec ninja -j16
