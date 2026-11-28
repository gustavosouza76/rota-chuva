# Rota & Chuva

MVP web para motociclistas: traça a rota e mostra a chance de chuva em cada trecho, no horário em que você vai passar por ele.

- Mapa: CARTO / OpenStreetMap (Leaflet embutido)
- Rotas: OSRM · Busca: Photon / Nominatim
- Previsão: Open-Meteo (CC BY 4.0) · Radar: RainViewer
- Anúncios: Google AdSense (configuração no topo do script em `index.html`: `ADSENSE_CLIENT` e `ADSENSE_SLOTS`)

- Voz: fale a rota ("de Campinas até Santos, saindo às 7") pelo Web Speech API e ouça o resumo (speechSynthesis). No iPhone o reconhecimento do navegador é limitado: use o microfone do teclado.
- Melhor horário: compara saídas a cada 30 min nas próximas 12 h e recomenda a de menor chance de chuva, com horário de chegada.

Página única (`index.html`), publicada via GitHub Pages.
