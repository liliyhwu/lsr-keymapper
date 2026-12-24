#!/bin/bash
# 导入账单（Store.plan）的单元测试：纯 JVM 跑，不用手机。先跑过 android-app/build.sh 生成 build/gen/R.java
set -eo pipefail
cd "$(dirname "$0")/.."
J=.tools/android/jdk; [ -d "$J/Contents/Home" ] && J=$J/Contents/Home
JAR=.tools/android/platform/android-34/android.jar
JSON=.tools/json-20240303.jar
O=$(mktemp -d)
"$J/bin/javac" -nowarn -Xlint:-options -encoding UTF-8 -source 11 -target 11 -cp "$JSON:$JAR" -d "$O" \
  $(find android-app/src android-app/build/gen -name '*.java') tests/java/com/lsr/keymapper/BillCheck.java
java -cp "$O:$JSON:$JAR" com.lsr.keymapper.BillCheck          # json.jar 必须排在 android.jar 前面，否则会用到 stub
