#!/bin/sh
set -e
cd "$(dirname "$0")/.."; O=$(mktemp -d)
F="-std=c11 -Wall -Wextra -g -fsanitize=address,undefined -Icommon/kmlink -Icommon/mapper"
cc $F tests/test_host.c common/kmlink/kmlink.c input-side/main/hid_iface.c input-side/main/iface_order.c input-side/main/mouse_parser.c input-side/main/kbd_parser.c input-side/main/usb_watch.c -o "$O/a" && "$O/a"
cc $F tests/test_mapper.c common/mapper/mapper.c common/mapper/profile.c common/mapper/hand.c -lm -o "$O/b" && "$O/b"
python3 tests/android_touch_extract.py touch-side/main/usb.c > "$O/android.inc"
cc $F -I"$O" -Itouch-side/main tests/test_android_touch.c common/mapper/mapper.c common/mapper/profile.c common/mapper/hand.c -lm -o "$O/android"
"$O/android"
python3 tests/ios_pad_extract.py touch-side/main/usb.c > "$O/pad.inc"
cc $F -I"$O" tests/test_ios_pad.c common/mapper/mapper.c common/mapper/profile.c common/mapper/hand.c -lm -o "$O/i" && "$O/i"
cc $F -Itouch-side/main tests/test_phone_link.c -o "$O/l" && "$O/l"
cc $F -Itouch-side/main tests/test_map_schedule.c -o "$O/schedule" && "$O/schedule"
cc $F -Itouch-side/main tests/test_usbid.c touch-side/main/usbid.c -o "$O/u" && "$O/u"
J=.tools/android/jdk/bin
$J/javac -encoding UTF-8 -d "$O/j" android-app/src/com/lsr/keymapper/Profile.java android-app/src/com/lsr/keymapper/Keys.java android-app/src/com/lsr/keymapper/Hand.java android-app/src/com/lsr/keymapper/Panel.java tests/java/com/lsr/keymapper/Dump.java tests/java/com/lsr/keymapper/PanelCheck.java android-app/src/com/lsr/keymapper/Signed.java android-app/src/com/lsr/keymapper/Fetch.java tests/java/com/lsr/keymapper/UpdateCheck.java android-app/src/com/lsr/keymapper/BoardId.java android-app/src/com/lsr/keymapper/UsbPairs.java android-app/src/com/lsr/keymapper/Mirror.java tests/java/com/lsr/keymapper/MirrorCheck.java tests/java/com/lsr/keymapper/BoardIdCheck.java
$J/java -cp "$O/j" com.lsr.keymapper.MirrorCheck
$J/java -cp "$O/j" com.lsr.keymapper.BoardIdCheck
$J/java -cp "$O/j" com.lsr.keymapper.PanelCheck
python3 tests/update_test.py "$O/j"
$J/javac -encoding UTF-8 -d "$O/j" android-app/src/com/lsr/keymapper/KeyCodec.java tests/java/com/lsr/keymapper/CodecCheck.java
$J/java -cp "$O/j" com.lsr.keymapper.CodecCheck
python3 tests/json_fields.py
python3 tests/web_page.py
$J/java -cp "$O/j" com.lsr.keymapper.Dump "$O/p1" "$O/p2" "$O/p3" "$O/p4" "$O/p5" "$O/p6" "$O/h1" "$O/h3"
$J/javac -encoding UTF-8 -cp .tools/android/platform/android-34/android.jar -d "$O/j" android-app/src/com/lsr/keymapper/Spring.java tests/java/com/lsr/keymapper/SpringCheck.java
$J/java -cp "$O/j:.tools/android/platform/android-34/android.jar" com.lsr.keymapper.SpringCheck
$J/javac -encoding UTF-8 -d "$O/j" android-app/src/com/lsr/keymapper/EspRom.java tests/java/com/lsr/keymapper/EspRomCheck.java
$J/java -cp "$O/j" com.lsr.keymapper.EspRomCheck
node tests/web_hand.js "$O/h1" "$O/h2"
cc $F tests/test_profile.c common/mapper/profile.c common/mapper/hand.c -lm -o "$O/c" && "$O/c" "$O/p1" "$O/p2" "$O/p3" "$O/p4" "$O/p5" "$O/p6" "$O/h1" "$O/h2" "$O/h3"
node tests/web_profile.js "$O/p1" "$O/p2" "$O/p3" "$O/p4" "$O/p5" "$O/p6"
cc $F tests/fuzz_profile.c common/mapper/mapper.c common/mapper/profile.c common/mapper/hand.c -lm -o "$O/f" && "$O/f" 400000
cc $F tests/test_stress.c common/mapper/mapper.c common/mapper/profile.c common/mapper/hand.c -lm -o "$O/s" && "$O/s"
python3 tests/flash_size.py
