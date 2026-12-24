#!/bin/bash
# 重新生成一把自己的签名密钥（会覆盖 signing/ 里的旧密钥！旧签名装的 APP 就再也升级不了）
# 用法：bash tools/new-keystore.sh [口令]
set -eo pipefail
cd "$(dirname "$0")/.."
J=.tools/android/jdk/bin; [ -d .tools/android/jdk/Contents/Home ] && J=.tools/android/jdk/Contents/Home/bin
PW="${1:-$(head -c 12 /dev/urandom | base64 | tr -d '/+=' | head -c 14)}"
mkdir -p signing
export PATH="$J:$PATH"
keytool -genkeypair -keystore signing/lsr-release.jks -alias lsr -keyalg RSA -keysize 3072 -validity 12000 \
  -dname "CN=LSR Keymapper, O=LSR, C=CN" -storepass "$PW" -keypass "$PW"
cat > signing/keystore.properties <<PROPS
# LSR 自己的签名。这个文件和 lsr-release.jks 要一起备份，丢了就装不上「升级包」
storeFile=signing/lsr-release.jks
storePassword=$PW
keyAlias=lsr
keyPassword=$PW
PROPS
echo "口令：$PW"
bash tools/sign-info.sh
