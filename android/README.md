# Rota & Chuva — app Android (versão de teste)

App Android simples que abre o site publicado (https://gustavosouza76.github.io/rota-chuva/)
dentro de um WebView e liga os recursos do celular:

- **GPS**: pede a permissão de localização do Android quando o site usa "Minha localização".
- **Comando de voz**: o WebView do Android não tem reconhecimento de voz, então `assets/bridge.js`
  troca `SpeechRecognition` pelo reconhecedor nativo do Android (`SpeechRecognizer`).
- **Resumo falado**: `speechSynthesis` passa a usar o `TextToSpeech` do Android.
- **Sem internet (2.1)**: o service worker do site funciona dentro do app (Android 7+), e o app
  também guarda no aparelho uma cópia de cada página aberta. Sem conexão, o app abre essa cópia, e o
  site mostra as rotas salvas e o mapa guardado.
- **Links externos** (Google Maps, Waze, sites de parceiros) abrem no app certo ou no navegador.
- **Sem AdSense no app**: o AdSense não permite anúncios em WebView de app, então o app bloqueia
  os anúncios do site. No app definitivo os anúncios virão do AdMob.

Como o app carrega o site ao vivo, toda atualização publicada no GitHub Pages aparece no app sem
precisar gerar outro APK. Só é preciso um APK novo quando mudar algo nesta pasta.

## Compilar

Não usa Android Studio nem Gradle. Num Ubuntu/Debian:

```bash
sudo apt install android-sdk-platform-23 aapt apksigner zipalign dalvik-exchange openjdk-17-jdk python3-pil
./build.sh
```

O APK sai em `build/RotaChuva-<versão>.apk`. Sem `KEYSTORE`, o script cria uma chave de teste em
`build/teste.jks`. Para o celular aceitar uma atualização por cima da versão instalada, use sempre a
mesma chave: `KEYSTORE=caminho/teste.jks KS_PASS=senha ./build.sh`. A chave nunca vai para o
repositório (está no `.gitignore`).

Ícone: `python3 tools/make_icon.py res` gera os PNGs de `res/mipmap-*` e `icon-512.png`.

## Limites desta versão

- Assinada com chave de teste, serve para instalar direto no celular, não para a Play Store
  (a loja exige pacote AAB e chave de upload; isso entra no app definitivo em Expo/React Native).
- Na primeira vez precisa de internet. Se nunca abriu com internet, mostra a tela "Sem conexão".
- `stubs/` tem só as assinaturas das classes de service worker da API 24, para compilar contra o
  `android.jar` da API 23. Elas não entram no APK.
