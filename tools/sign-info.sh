#!/bin/bash
# 打印当前用的签名（指纹要和手机里已装版本一致，才能覆盖升级）
set -eo pipefail
cd "$(dirname "$0")/.."
BT=.tools/android/bt/android-14; J=.tools/android/jdk/bin; [ -d .tools/android/jdk/Contents/Home ] && J=.tools/android/jdk/Contents/Home/bin
export PATH="$J:$PATH"
PROPS=signing/keystore.properties
if [ -f "$PROPS" ]; then
  kw() { grep -E "^$1=" "$PROPS" | head -1 | cut -d= -f2-; }
  keytool -list -v -keystore "$(kw storeFile)" -storepass "$(kw storePassword)" -alias "$(kw keyAlias)" 2>/dev/null \
    | grep -E "Alias name|Owner|Valid from|SHA256"
else
  echo "还没有自己的密钥，现在用的是 debug 签名（打出来的包不能拿去长期升级）"
fi
[ -f android-app/build/LSR.apk ] && "$BT/apksigner" verify --print-certs android-app/build/LSR.apk | grep -E "DN|SHA-256"
