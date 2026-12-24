#!/bin/bash
# 在 Mac／Linux 上用專案內的 zig（.tools/zig）交叉編譯 Windows 版。產物：build/LSR-PC.exe
set -e
cd "$(dirname "$0")"
ROOT=..
ZIG="$ROOT/.tools/zig/zig"
T="-target x86_64-windows-gnu"
DEFS="-DUNICODE -D_UNICODE -U_WIN32_WINNT -D_WIN32_WINNT=0x0A00 -DWINVER=0x0A00 -DNTDDI_VERSION=0x0A000006"
mkdir -p build
"$ZIG" cc $T -Os -ffunction-sections -fdata-sections -c "$ROOT/common/kmlink/kmlink.c" -I"$ROOT/common/kmlink" -o build/kmlink.o
"$ZIG" c++ $T -Os -ffunction-sections -fdata-sections -std=c++17 $DEFS -I"$ROOT/common/kmlink" -Wall -Wno-unused-parameter -Wno-missing-braces \
  src/main.cpp src/io.cpp src/gfx.cpp src/widgets.cpp src/flash.cpp src/net.cpp src/update.cpp build/kmlink.o \
  -ld3d11 -ldxgi -ld2d1 -ldwrite -ldwmapi -lsetupapi -lwinmm -lole32 -luuid -luser32 -lgdi32 -ladvapi32 -lshell32 -lwinhttp -lbcrypt \
  -Wl,--gc-sections -Wl,--subsystem,windows -o build/LSR-PC.exe
ls -l build/LSR-PC.exe
