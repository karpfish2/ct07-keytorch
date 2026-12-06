#!/bin/bash
# Установка на CT07: права на камеру + WRITE_SECURE_SETTINGS, вычеркнуть из «режима мыши», запустить.
set -euo pipefail
DIR="$(cd "$(dirname "$0")" && pwd)"
PKG=io.github.keytorch
if [ -z "${ANDROID_SERIAL:-}" ]; then
    ANDROID_SERIAL=$(adb devices | awk 'NR>1 && $2=="device" && $1 !~ /^emulator-/ {print $1; exit}')
    export ANDROID_SERIAL
fi
"$DIR/scripts/ct07-install.sh" "$DIR/build/app.apk" .TorchActivity
adb shell pm grant $PKG android.permission.CAMERA
adb shell am force-stop $PKG
adb shell am start -n $PKG/.TorchActivity >/dev/null
echo "• права на камеру выданы, перезапущено"
