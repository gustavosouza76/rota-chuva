# Rota & Chuva

App para motociclistas com dois módulos, publicado via GitHub Pages:

- **Rota e Chuva** (`index.html`): traça a rota e mostra a chance de chuva em cada trecho, no horário em que você vai passar por ele. Durante a viagem, acompanha o GPS e avisa na tela e por voz quando há chuva no caminho.
- **SOS Queda** (`sos.html` + `sos.js`): detecta queda de moto pelos sensores, conta o tempo para cancelar e pede socorro (SMS com localização, ligação para o 1º contato, 192 a um toque, sirene, lanterna, ficha médica).

Sem anúncios.

- Mapa: CARTO / OpenStreetMap (Leaflet embutido)
- Rotas: OSRM · Busca: Photon / Nominatim
- Previsão: Open-Meteo (CC BY 4.0) · Radar: RainViewer
- Voz: Web Speech API (fala a rota, ouve o resumo e os alertas de chuva)
- Pesquisas de rota no servidor (opcional, com consentimento): `nuvem.js` + Firebase Firestore. Veja `docs/servidor-firebase.md`.
- App Android (WebView + serviço nativo do SOS Queda e do alerta de chuva): pasta `android/`.

Ficha médica e contatos de emergência ficam só no aparelho (localStorage `sosq` no navegador; área privada do app no Android). Veja `privacidade.html`.
