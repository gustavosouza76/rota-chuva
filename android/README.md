# Rota & Chuva + SOS Queda — app Android (versão de teste 3.0)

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
- **SOS Queda (3.0)**: `SosService` é um serviço em primeiro plano (notificação fixa) que funciona com a
  tela desligada ou com o Waze na frente. Detecta a queda pelo acelerômetro depois de passar da velocidade
  mínima (GPS), conta o tempo com bipes, vibração e voz, e no fim manda SMS com o link do mapa para todos
  os contatos (`SEND_SMS`), liga para o 1º contato no viva-voz (`TelecomManager.placeCall`, `CALL_PHONE`)
  e, quando a ligação termina, abre o discador com o 192 pronto (`ACTION_DIAL`: o Android não deixa app
  ligar sozinho para emergência). Toca sirene no canal de alarme (muda sozinha durante ligações), pisca a
  lanterna e mostra o app por cima da tela bloqueada, com a ficha médica, só enquanto há alarme.
- **Alerta de chuva na viagem (3.0)**: a página manda a rota e a previsão por trecho para o serviço
  (`tripStart`), que acompanha o GPS, fala “Atenção, chuva em 8 quilômetros…” e mostra uma notificação.
- **Ponte JS** (`RCNative`): `sosConfig`, `sosProtect`, `sosTest`, `sosCancel`, `sosNow`, `sosFalseAlarm`,
  `sosClose`, `sosStopSiren`, `sosDial192`, `sosState`, `sosTakeHist`, `sosPermStatus`,
  `sosAskPermissions`, `sosWipe`, `tripStart`, `tripUpdate`, `tripStop`, `tripState`. Eventos voltam por
  `window.__rcSos(nome, json)` e `window.__rcTrip(nome, json)`.
- **Dados**: ficha médica, contatos e ajustes ficam nas preferências privadas do app (`sosq`), sem backup
  na nuvem (`allowBackup=false`).
- **Sem anúncios**: o app bloqueia qualquer script de anúncio.
- **Site embutido (3.1-teste)**: com `BUNDLED = true` em `MainActivity`, o `build.sh` copia o site para
  dentro do APK e o app usa essa cópia no mesmo endereço do site. Serve para testar antes de publicar;
  mudanças no site só entram gerando outro APK. Com `false`, volta a carregar o site ao vivo.

Como o app carrega o site ao vivo, toda atualização publicada no GitHub Pages aparece no app sem
precisar gerar outro APK. Só é preciso um APK novo quando mudar algo nesta pasta.

## Compilar

Não usa Android Studio nem Gradle. Num Ubuntu/Debian:

```bash
sudo apt install aapt apksigner zipalign dalvik-exchange openjdk-17-jdk python3-pil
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
- Compila contra o `android.jar` da API 34 (baixado sozinho pelo `build.sh` para `build/`).
- Para a Play Store: pacote AAB, chave de upload, declaração de SMS/telefone ("Physical safety /
  emergency alerts") e de serviço em primeiro plano. Fica para depois dos testes.
- Não testado em celular real nem em emulador até 2026-12-12: só compilado e com a parte web testada
  no navegador.
