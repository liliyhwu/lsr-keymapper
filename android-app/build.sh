#!/bin/bash
# LSR：不用 Gradle，直接用 SDK 工具编译。输出 android-app/build/LSR.apk
set -eo pipefail
cd "$(dirname "$0")"
T="$(cd .. && pwd)/.tools/android"; BT=$T/bt/android-14; JAR=$T/platform/android-34/android.jar
# 本机是 Linux 版 JDK；macOS 上为 jdk/Contents/Home
if [ -d "$T/jdk/Contents/Home" ]; then JH=$T/jdk/Contents/Home; else JH=$T/jdk; fi
export JAVA_HOME=$JH PATH="$JH/bin:$PATH"
# 签名：有 signing/keystore.properties 就用 LSR 自己的密钥，没有才退回 debug 签名
#   换签名后手机上的旧版必须先卸载（键位会没，先导出备份），之后才能一直覆盖升级
PROPS=../signing/keystore.properties
KEY=../.tools/android/debug.keystore
SIGN=(-ks $KEY -ks-pass pass:android)
if [ -f "$PROPS" ]; then
  kw() { grep -E "^$1=" "$PROPS" | head -1 | cut -d= -f2-; }
  KEY=$(cd .. && pwd)/$(kw storeFile)          # properties 里的路径以仓库根目录为准
  SIGN=(-ks "$KEY" -ks-pass "pass:$(kw storePassword)" -ks-key-alias "$(kw keyAlias)" -key-pass "pass:$(kw keyPassword)")
else
  [ -f $KEY ] || keytool -genkeypair -keystore $KEY -storepass android -keypass android -alias key -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=Debug" 2>/dev/null
fi
OUT=LSR.apk
rm -rf build; mkdir -p build/gen build/classes
# 内嵌固件（正式版L）：TEST_FW_B=完整固件.bin TEST_NAME=2.0.9 ./build.sh，固件包进 APK，烧录页「正式版L」直接用它
TEST=()
if [ -n "$TEST_FW_B" ]; then mkdir -p build/assets; cp "$TEST_FW_B" build/assets/test_b.bin; TEST=(-A build/assets --version-name "$TEST_NAME" --replace-version); fi
$BT/aapt2 compile --dir res -o build/res.zip
$BT/aapt2 link -I $JAR --manifest AndroidManifest.xml --java build/gen -o build/base.apk ${TEST[@]+"${TEST[@]}"} build/res.zip
javac -nowarn -Xlint:-options -encoding UTF-8 -source 11 -target 11 -classpath $JAR -d build/classes $(find src build/gen -name '*.java')
$BT/d8 --min-api 26 --lib $JAR --output build $(find build/classes -name '*.class')
(cd build && zip -q base.apk classes.dex)
$BT/zipalign -f 4 build/base.apk build/aligned.apk
$BT/apksigner sign --v1-signing-enabled false "${SIGN[@]}" --out build/$OUT build/aligned.apk
$BT/apksigner verify build/$OUT && echo "签名：$( [ -f "$PROPS" ] && echo "LSR 自有密钥" || echo "debug" )" && ls -lh build/$OUT
