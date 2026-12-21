#!/usr/bin/env bash
# Gera o pacote da Play Store (AAB) do Rota & Chuva sem Android Studio/Gradle,
# assinado com a CHAVE DE UPLOAD (nunca a chave de teste).
# Requer (Ubuntu/Debian): sudo apt install aapt dalvik-exchange openjdk-17-jdk
#   (o pacote aapt traz o aapt2) e o bundletool (https://github.com/google/bundletool/releases).
# Uso:
#   BUNDLETOOL=bundletool-all.jar KEYSTORE=upload.p12 KS_PASS=senha KS_ALIAS=upload ./build-aab.sh
# Saída: build/RotaChuva-<versão>.aab e, para testar no celular, build/RotaChuva-<versão>-universal.apk
# (o APK universal é assinado com a mesma chave de upload; o da loja é reassinado pelo Google).
set -euo pipefail
cd "$(dirname "$0")"
: "${BUNDLETOOL:?informe BUNDLETOOL=caminho/bundletool-all.jar}"
: "${KEYSTORE:?informe KEYSTORE=caminho da chave de upload}"
: "${KS_PASS:?informe KS_PASS}"
KS_ALIAS=${KS_ALIAS:-upload}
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
VERSION=$(sed -n 's/.*android:versionName="\([^"]*\)".*/\1/p' AndroidManifest.xml)
case "$VERSION" in *teste*) echo "versionName com 'teste': ajuste o AndroidManifest antes de gerar o AAB"; exit 1;; esac
grep -q 'BUNDLED = true' src/io/github/gustavosouza76/rotachuva/MainActivity.java || echo "Aviso: BUNDLED=false, o app vai carregar o site ao vivo"

W=$OUT/aab
rm -rf "$W" && mkdir -p "$W/gen" "$W/obj" "$W/dex" "$W/assets/site/icons" "$W/module"

# Site embutido (MainActivity.BUNDLED)
cp assets/* "$W/assets/"
( cd .. && cp *.html *.js manifest.webmanifest "android/$W/assets/site/" && cp icons/*.png "android/$W/assets/site/icons/" )

# Recursos no formato do App Bundle (proto)
aapt2 compile --dir res -o "$W/res.zip"
aapt2 link --proto-format -o "$W/base.apk" -I "$RES_JAR" --manifest AndroidManifest.xml \
  -A "$W/assets" --java "$W/gen" --auto-add-overlay "$W/res.zip"

# Código
javac -nowarn -source 8 -target 8 -bootclasspath "$ANDROID_JAR" -d "$W/obj" \
  $(find src "$W/gen" -name '*.java') 2>&1 | grep -v 'warning: \[options\]' || true
[ -n "$(find "$W/obj" -name MainActivity.class)" ] || { echo "javac falhou"; exit 1; }
dalvik-exchange --dex --min-sdk-version=24 --output="$W/dex/classes.dex" "$W/obj"

# Módulo base: manifest/, dex/, res/, assets/, resources.pb
( cd "$W/module" && unzip -q ../base.apk && mkdir manifest dex && mv AndroidManifest.xml manifest/ && cp ../dex/classes.dex dex/ \
  && zip -qr ../base.zip . )
rm -f "$OUT/RotaChuva-$VERSION.aab"
java -jar "$BUNDLETOOL" build-bundle --modules="$W/base.zip" --output="$OUT/RotaChuva-$VERSION.aab"

# Assinatura com a chave de upload
jarsigner -keystore "$KEYSTORE" -storepass "$KS_PASS" -sigalg SHA256withRSA -digestalg SHA-256 \
  "$OUT/RotaChuva-$VERSION.aab" "$KS_ALIAS" >/dev/null
jarsigner -verify "$OUT/RotaChuva-$VERSION.aab" | tail -1
java -jar "$BUNDLETOOL" validate --bundle="$OUT/RotaChuva-$VERSION.aab" >/dev/null && echo "bundletool: AAB válido"

# APK universal para testar no celular antes de enviar
rm -f "$W/u.apks"
java -jar "$BUNDLETOOL" build-apks --bundle="$OUT/RotaChuva-$VERSION.aab" --output="$W/u.apks" --mode=universal \
  --ks="$KEYSTORE" --ks-pass="pass:$KS_PASS" --ks-key-alias="$KS_ALIAS" --key-pass="pass:$KS_PASS"
( cd "$W" && unzip -q -o u.apks universal.apk ) && mv "$W/universal.apk" "$OUT/RotaChuva-$VERSION-universal.apk"
echo "AAB: $OUT/RotaChuva-$VERSION.aab"
echo "APK de teste: $OUT/RotaChuva-$VERSION-universal.apk"
