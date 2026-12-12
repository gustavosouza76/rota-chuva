# Servidor das pesquisas de rota (Firebase Firestore)

O app pode enviar para um banco de dados só seu as **pesquisas de rota** (origem, destino, horário,
distância, chance de chuva) e o **início e fim das viagens**. Só envia quando a pessoa marca
"Compartilhar minhas pesquisas de rota" no aviso de privacidade.

**Nunca vão para o servidor:** ficha médica, contatos de emergência, histórico do SOS Queda e a
localização enviada no socorro. Esses dados ficam só no celular.

Enquanto `FIREBASE.apiKey` estiver vazio em `nuvem.js`, nada é enviado.

## Como ligar (uns 10 minutos)

1. Entre em <https://console.firebase.google.com> com a sua conta Google e clique em **Criar projeto**
   (por exemplo, `rota-e-chuva`). O Google Analytics do projeto pode ficar desligado.
2. Menu **Criação > Firestore Database > Criar banco de dados**. Escolha o local
   **southamerica-east1 (São Paulo)** e o **modo de produção**.
3. Na aba **Regras** do Firestore, apague o que estiver lá, cole o conteúdo de
   [`firestore.rules`](firestore.rules) e clique em **Publicar**.
4. Menu **Criação > Authentication > Vamos começar > Anônimo**: ative e salve.
5. Na engrenagem **Configurações do projeto > Seus apps**, clique no ícone **</>** (Web), dê um nome
   (ex.: `site`) e registre. Copie os valores `apiKey` e `projectId`.
6. Ainda em Authentication, aba **Configurações > Domínios autorizados**, confira que
   `gustavosouza76.github.io` está na lista (adicione se não estiver).
7. Me mande o `apiKey` e o `projectId` (não são senhas: o `apiKey` do Firebase é público e fica no
   site; quem protege os dados são as regras do passo 3). Eu coloco em `nuvem.js`.

## Segurança (versão 3.5)

- Só a conta Google dona do projeto entra no console e vê todos os dados.
- O login anônimo do app só grava; não lista nem lê dados de outros aparelhos.
- As regras aceitam só os tipos de evento e campos previstos, com tipo e tamanho máximos, e a data
  tem de ser a do momento do envio. Testado no emulador do Firestore (15 casos).
- Recomendado: verificação em duas etapas na conta Google do dono. App Check (Play Integrity)
  fica para quando o app estiver na Play Store, porque bloquearia o APK instalado por fora.

## Como ver os dados

No console do Firebase, **Firestore Database > Dados > eventos**. Só quem é dono do projeto no
Google entra no console. Pelo app ninguém lê os dados dos outros: cada aparelho só consegue ler e
apagar o que ele mesmo enviou (é assim que funciona o botão "Apagar meus dados do servidor" da
página de Privacidade).

Para exportar: Firestore > **Importar/exportar** (precisa do plano Blaze) ou peça que eu faça um
script de exportação para planilha.

## O que é gravado em cada evento

| Campo | Exemplo |
|---|---|
| `uid` | código anônimo do aparelho (login anônimo do Firebase) |
| `tipo` | `busca`, `viagem_inicio`, `viagem_fim` ou `alerta_chuva` |
| `em` | data e hora |
| `plataforma` | `web` ou `android` |
| `dados.origem`, `dados.destino` | texto digitado, ex.: "Campinas — SP" |
| `dados.origem_lat` … | coordenadas arredondadas (cerca de 100 m) |
| `dados.saida`, `dados.km`, `dados.minutos` | horário de saída, distância e tempo |
| `dados.chuva_max`, `dados.trechos_chuva` | maior chance de chuva e trechos com 50% ou mais |

## Custos

O plano gratuito (Spark) do Firestore cobre 20 mil gravações e 50 mil leituras por dia, bem mais do
que o teste fechado precisa.

## LGPD

- Base legal: consentimento (art. 7º, I), pedido separado no aviso de privacidade, desmarcado por padrão.
- A pessoa pode retirar o consentimento e apagar o que enviou na página de Privacidade.
- Você (Gustavo) é o controlador dos dados. O Google atua como operador (Firebase).
