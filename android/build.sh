#!/usr/bin/env bash
# Compila o APK de teste do Rota & Chuva sem Android Studio/Gradle.
# Requer (Ubuntu/Debian): sudo apt install aapt apksigner zipalign dalvik-exchange openjdk-17-jdk
# e o android.jar da API 36 com recursos (baixado sozinho para build/android-36.jar na primeira vez,
# do projeto aberto Reginer/aosp-android-jar; só é usado para compilar, não entra no APK).
# Uso: KEYSTORE=caminho.jks KS_PASS=senha ./build.sh   (sem KEYSTORE, cria uma chave de teste em build/teste.jks)
set -euo pipefail
cd "$(dirname "$0")"
OUT=build
ANDROID_JAR=${ANDROID_JAR:-$OUT/android-36.jar}
if [ ! -f "$ANDROID_JAR" ]; then
  mkdir -p "$(dirname "$ANDROID_JAR")"
  curl -fL -o "$ANDROID_JAR" https://raw.githubusercontent.com/Reginer/aosp-android-jar/main/android-36/android.jar
fi
# Os recursos são ligados contra a API 34: o aapt/aapt2 do Ubuntu não lê a tabela de recursos da API 36.
# O código continua compilado contra a API 36 (targetSdk 36).
RES_JAR=${RES_JAR:-$OUT/android-34.jar}
[ -f "$RES_JAR" ] || curl -fL -o "$RES_JAR" https://raw.githubusercontent.com/Reginer/aosp-android-jar/main/android-34/android.jar
rm -rf "$OUT/gen" "$OUT/obj" "$OUT/dex" "$OUT"/RotaChuva-*.apk
mkdir -p "$OUT/gen" "$OUT/obj" "$OUT/dex"

VERSION=$(sed -n 's/.*android:versionName="\([^"]*\)".*/\1/p' AndroidManifest.xml)

# Site embutido (MainActivity.BUNDLED): copia os arquivos do site da pasta acima para assets/site
rm -rf "$OUT/assets" && mkdir -p "$OUT/assets/site/icons"
cp assets/* "$OUT/assets/"
( cd .. && cp *.html *.js manifest.webmanifest "android/$OUT/assets/site/" && cp icons/*.png "android/$OUT/assets/site/icons/" )

aapt package -f -m -J "$OUT/gen" -M AndroidManifest.xml -S res -A "$OUT/assets" -I "$RES_JAR" -F "$OUT/unsigned.apk"
javac -nowarn -source 8 -target 8 -bootclasspath "$ANDROID_JAR" -d "$OUT/obj" \
  $(find src "$OUT/gen" -name '*.java') 2>&1 | grep -v 'warning: \[options\]' || true
[ -n "$(find "$OUT/obj" -name MainActivity.class)" ] || { echo "javac falhou"; exit 1; }
dalvik-exchange --dex --min-sdk-version=24 --output="$OUT/dex/classes.dex" "$OUT/obj"
( cd "$OUT/dex" && aapt add -k ../unsigned.apk classes.dex >/dev/null )
zipalign -f -p 4 "$OUT/unsigned.apk" "$OUT/aligned.apk"

KEYSTORE=${KEYSTORE:-$OUT/teste.jks}
KS_PASS=${KS_PASS:-rotachuva}
if [ ! -f "$KEYSTORE" ]; then
  keytool -genkeypair -keystore "$KEYSTORE" -storepass "$KS_PASS" -keypass "$KS_PASS" -alias rotachuva \
    -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=Rota e Chuva (teste), O=Rota e Chuva, C=BR" >/dev/null
fi
apksigner sign --ks "$KEYSTORE" --ks-pass "pass:$KS_PASS" --ks-key-alias rotachuva \
  --min-sdk-version 24 --out "$OUT/RotaChuva-$VERSION.apk" "$OUT/aligned.apk"
apksigner verify --print-certs "$OUT/RotaChuva-$VERSION.apk" | head -1
rm -f "$OUT/unsigned.apk" "$OUT/aligned.apk" "$OUT"/*.idsig
echo "APK: $OUT/RotaChuva-$VERSION.apk"
