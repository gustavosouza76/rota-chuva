#!/usr/bin/env bash
# Compila o APK de teste do Rota & Chuva sem Android Studio/Gradle.
# Requer (Ubuntu/Debian): sudo apt install android-sdk-platform-23 aapt apksigner zipalign dalvik-exchange openjdk-17-jdk
# Uso: KEYSTORE=caminho.jks KS_PASS=senha ./build.sh   (sem KEYSTORE, cria uma chave de teste em build/teste.jks)
set -euo pipefail
cd "$(dirname "$0")"
ANDROID_JAR=${ANDROID_JAR:-/usr/lib/android-sdk/platforms/android-23/android.jar}
OUT=build
rm -rf "$OUT/gen" "$OUT/obj" "$OUT/dex" "$OUT"/*.apk
mkdir -p "$OUT/gen" "$OUT/obj" "$OUT/dex"

VERSION=$(sed -n 's/.*android:versionName="\([^"]*\)".*/\1/p' AndroidManifest.xml)

aapt package -f -m -J "$OUT/gen" -M AndroidManifest.xml -S res -A assets -I "$ANDROID_JAR" -F "$OUT/unsigned.apk"
javac -nowarn -source 8 -target 8 -bootclasspath "$ANDROID_JAR" -d "$OUT/obj" \
  $(find src stubs "$OUT/gen" -name '*.java') 2>&1 | grep -v 'warning: \[options\]' || true
[ -n "$(find "$OUT/obj" -name MainActivity.class)" ] || { echo "javac falhou"; exit 1; }
rm -rf "$OUT/obj/android"   # stubs da API 24 não vão para o APK
dalvik-exchange --dex --min-sdk-version=23 --output="$OUT/dex/classes.dex" "$OUT/obj"
( cd "$OUT/dex" && aapt add -k ../unsigned.apk classes.dex >/dev/null )
zipalign -f -p 4 "$OUT/unsigned.apk" "$OUT/aligned.apk"

KEYSTORE=${KEYSTORE:-$OUT/teste.jks}
KS_PASS=${KS_PASS:-rotachuva}
if [ ! -f "$KEYSTORE" ]; then
  keytool -genkeypair -keystore "$KEYSTORE" -storepass "$KS_PASS" -keypass "$KS_PASS" -alias rotachuva \
    -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=Rota e Chuva (teste), O=Rota e Chuva, C=BR" >/dev/null
fi
apksigner sign --ks "$KEYSTORE" --ks-pass "pass:$KS_PASS" --ks-key-alias rotachuva \
  --min-sdk-version 23 --out "$OUT/RotaChuva-$VERSION.apk" "$OUT/aligned.apk"
apksigner verify --print-certs "$OUT/RotaChuva-$VERSION.apk" | head -1
rm -f "$OUT/unsigned.apk" "$OUT/aligned.apk" "$OUT"/*.idsig
echo "APK: $OUT/RotaChuva-$VERSION.apk"
