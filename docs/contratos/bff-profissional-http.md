# Contrato HTTP do BFF profissional (Next.js)

Este documento descreve o comportamento **efetivamente implementado** do BFF profissional no frontend Next.js (`frontend/`), nas etapas BFF-01.1 (infraestrutura OIDC e sessões), BFF-01.2 (login e sessão), BFF-01.3 (renovação de tokens e listagem de ocorrências), incluindo as correções da revisão BFF-01.3-R1, BFF-01.4 (logout local e cancelamento de transações OIDC identificáveis), incluindo as correções da revisão BFF-01.4-R1 (respostas tardias de sessões encerradas e login com sessão vigente), BFF-01.5 (interface profissional mínima em `/profissional`, destino fixo do callback e representação HTML dos erros de navegação) REG-01.5-A (BFF de detalhe de ocorrência), REG-01.5-B (BFF de avaliação manual), REG-01.5-C (interface profissional de detalhe e avaliação manual) e SEG-LOGOUT-A (reautenticação obrigatória no login profissional, com Pushed Authorization Requests e validação de `auth_time`). As rotas, os códigos e os limites foram conferidos em `frontend/src/lib/autenticacao/`, `frontend/src/lib/ocorrencias/consulta-profissional-handler.ts`, `frontend/src/lib/ocorrencias/detalhe-profissional-handler.ts`, `frontend/src/lib/ocorrencias/avaliacao-profissional-handler.ts`, `frontend/src/app/api/profissional/`, `frontend/src/app/profissional/`, `frontend/src/features/profissional/` e nos testes correspondentes. Quando houver diferença entre o planejamento e o código, vale o código.

> **Escopo.** Protótipo **acadêmico**, para execução local, somente com **dados sintéticos**. O BFF **não** está homologado com o Keycloak real, **não** está em produção, e o client `pre-hospitalar-bff` permanece **desabilitado** no realm versionado. A autorização final continua sendo da API Spring Boot ([contrato HTTP das consultas](consulta-ocorrencias-http.md)).

## Sumário

1. [Rotas](#1-rotas)
2. [Sessão e cookies](#2-sessão-e-cookies)
3. [Listagem de ocorrências](#3-listagem-de-ocorrências)
4. [Renovação do access token](#4-renovação-do-access-token)
5. [Erros da listagem](#5-erros-da-listagem)
6. [Validade e tipo do token no callback](#6-validade-e-tipo-do-token-no-callback)
7. [Logout local](#7-logout-local)
8. [Erros de navegação em HTML](#8-erros-de-navegação-em-html)
9. [Interface profissional](#9-interface-profissional)
10. [Testes e ordem de execução](#10-testes-e-ordem-de-execução)
11. [Limitações](#11-limitações)
12. [Pendências para homologação com Keycloak real](#12-pendências-para-homologação-com-keycloak-real)

## 1. Rotas

| Método | Rota | Função |
| --- | --- | --- |
| `GET` | `/api/profissional/auth/csrf` | Com sessão profissional vigente, devolve o token CSRF **da sessão** (`200 {"csrfToken": "..."}`), sem cookie e sem contexto novo. Sem sessão vigente, cria (ou devolve) o contexto CSRF pré-login e o cookie de transação. |
| `POST` | `/api/profissional/auth/login` | Valida `Origin` e o token CSRF (`X-CSRF-Token` ou campo `csrfToken` de formulário), envia a solicitação de autorização ao provedor por PAR (PKCE `S256`, `state`, `nonce`, `acr_values`, `prompt=login` e `max_age=0`) e redireciona (`303`) ao endpoint de autorização somente com `client_id` e o `request_uri` emitido pelo provedor (subseção "Autenticação recente e PAR"). Com sessão profissional vigente no navegador, responde `409 SESSAO_JA_AUTENTICADA` sem iniciar autenticação (seção 7). Erros em HTML quando a navegação prefere `text/html` (seção 8). |
| `GET` | `/api/profissional/auth/callback` | Troca o código no servidor, valida ID token (assinatura `RS256`, `iss`, `aud`, `nonce`, `acr >= 2` e `auth_time` dentro da janela da transação, a partir do segundo de início, inclusive), cria a sessão opaca e redireciona (`303`) ao destino fixo `<BFF_PUBLIC_ORIGIN>/profissional` (até a BFF-01.4, à raiz da origem pública). Erros em HTML quando a navegação prefere `text/html` (seção 8). |
| `GET` | `/api/profissional/auth/sessao` | `200 {"autenticado": true}` ou `401` (`SESSAO_AUSENTE`). |
| `POST` | `/api/profissional/auth/logout` | Logout **local**: valida `Origin` e o token CSRF da sessão (`X-CSRF-Token`), invalida a sessão no servidor, cancela a transação OIDC identificável e responde `204` com os cookies expirados (seção 7). |
| `GET` | `/api/profissional/ocorrencias` | Listagem paginada de ocorrências pelo BFF (seção 3). |
| `GET` | `/api/profissional/ocorrencias/{id}` | Detalhe de uma ocorrência e capacidade de apresentação `podeAvaliar` (seção 3, REG-01.5-A). |
| `POST` | `/api/profissional/ocorrencias/{id}/avaliacao` | Avaliação manual de uma ocorrência: valida `Origin`, sessão e token CSRF da sessão e encaminha somente as observações à API (seção 3, REG-01.5-B). |

- `HEAD` em `/csrf`, `/callback` e `/ocorrencias` responde `405` com `Allow: GET`, sem efeitos colaterais, sem ler a sessão e sem emitir cookie.
- `HEAD` e `OPTIONS` em `/ocorrencias/{id}` são definidos explicitamente e respondem `405` com `Allow: GET` e os cabeçalhos de segurança, sem ler a sessão, sem renovar tokens, sem consultar a API e sem cabeçalhos CORS. Sem essa definição, o Next.js 16 executaria o `GET` para atender `HEAD` e responderia `OPTIONS` com `204` sem os cabeçalhos de segurança. `POST`, `PUT`, `PATCH` e `DELETE` recebem o `405` padrão do Next.js, sem executar o handler.
- `GET`, `HEAD`, `OPTIONS`, `PUT`, `PATCH` e `DELETE` em `/ocorrencias/{id}/avaliacao` são definidos explicitamente e respondem `405` com `Allow: POST`, corpo vazio e os cabeçalhos de segurança, sem ler a sessão, sem renovar tokens, sem consultar a API, sem `Set-Cookie` e sem cabeçalhos CORS.
- `GET` e `HEAD` em `/logout` respondem `405` com `Allow: POST`, sem corpo, sem ler a sessão e sem emitir cookie.
- Todas as respostas JSON do BFF trazem `Cache-Control: no-store`, `Referrer-Policy: no-referrer` e `X-Content-Type-Options: nosniff`. As representações HTML de erro (seção 8) mantêm esses cabeçalhos.
- O destino do callback é fixo e derivado somente de `BFF_PUBLIC_ORIGIN`, validada na configuração (HTTPS, sem caminho, query, fragmento ou credenciais). Não existem parâmetros `returnTo`/`next`, e `Host`, `X-Forwarded-Host` e parâmetros da URL do callback não influenciam o destino. A redirect URI OIDC registrada (`<BFF_PUBLIC_ORIGIN>/api/profissional/auth/callback`) não mudou.
- O `POST /api/v1/ocorrencias` (BFF público do cidadão) permanece independente do OIDC, da sessão e das variáveis `BFF_OIDC_*`.

### Autenticação recente e PAR (SEG-LOGOUT-A)

Todo novo login profissional exige autenticação interativa recente, inclusive quando a sessão SSO anterior do Keycloak continua ativa após o logout local (seção 7). A exigência vale somente para a **criação** de sessão pelo login; consultas, detalhe, avaliação e a renovação transparente de tokens de uma sessão vigente não são afetadas.

**Solicitação de autorização.**

- O BFF envia a solicitação ao `pushed_authorization_request_endpoint` (RFC 9126) com `buildAuthorizationUrlWithPAR` do `openid-client` 6.8.9, autenticando o client confidencial com `client_secret_basic` (o segredo não trafega no corpo). Parâmetros enviados: `response_type=code`, `client_id`, `redirect_uri` fixa, `scope=openid`, `state`, `nonce`, `code_challenge` (`S256`), `acr_values` (piso configurado, mínimo 2), `prompt=login` e `max_age=0`.
- O `303` aponta para o endpoint de autorização somente com `client_id` e o `request_uri` devolvido pelo provedor (`201`). `state`, `nonce`, PKCE e os parâmetros de reautenticação **não** aparecem na URL do navegador.
- A descoberta só aceita o provedor se ele anunciar `pushed_authorization_request_endpoint` **exatamente igual** à rota canônica do Keycloak 26.8.1 sob o issuer configurado: `<issuer>/protocol/openid-connect/ext/par/request`, em HTTPS, sem usuário ou senha embutidos, sem query (nem vazia) e sem fragmento (SEG-LOGOUT-A-R1). A comparação é literal com o issuer configurado, de modo que qualquer origem, porta ou caminho-base legítimo do issuer é aceito, enquanto outro host, outra porta, outro realm, prefixo semelhante, outra rota (mais curta, mais longa, com barra final ou com diferença de maiúsculas), separadores codificados (`%2F`) e segmentos relativos (`.`, `..`), ainda que normalizem para dentro do issuer, são recusados. Sem esse endpoint, a descoberta falha e o login responde `503 PROVEDOR_INDISPONIVEL`. A rota canônica foi confirmada contra um Keycloak 26.8.1 real com o realm versionado: o teste `KeycloakRealmImportacaoRealTest.discoveryAnunciaOEndpointParNaRotaCanonicaSobOIssuer` lê o documento de discovery e exige exatamente `<issuer>/protocol/openid-connect/ext/par/request`.
- **Sem fallback:** qualquer falha do PAR (rede, tempo esgotado de 5 s, status diferente de `201`, `4xx`/`5xx`, corpo não JSON, `request_uri` ausente ou vazio, `expires_in` ausente ou sem validade útil) resulta em `503 PROVEDOR_INDISPONIVEL`, sem `Location`, sem `Set-Cookie`, sem transação e sem solicitação de autorização comum. A mensagem é a genérica do código; detalhes do provedor não são repassados. O contexto CSRF pré-login é preservado, de modo que o login pode ser repetido quando o provedor se restabelece.
- **Validade útil da resposta PAR (SEG-LOGOUT-A-R1).** Antes de publicar qualquer transação, o BFF exige que a resposta `201` do endpoint PAR traga `expires_in` como inteiro seguro **estritamente positivo**. `expires_in` igual a `0`, negativo, fracionário, nulo, booleano, numérico em texto (`"60"`) ou acima de `Number.MAX_SAFE_INTEGER` resulta em `503 PROVEDOR_INDISPONIVEL`, sem `Location`, sem cookie e sem transação; o contexto CSRF pré-login é preservado e a tentativa pode ser repetida. A verificação é do BFF, aplicada à resposta obtida pela própria biblioteca (`openid-client` continua sendo o único transporte; não há cliente HTTP próprio nem reimplementação do protocolo), porque o `openid-client` 6.8.9 aceita `expires_in` igual a `0` e converte textos numéricos. As requisições ao endpoint PAR usam `redirect: "manual"`, de modo que uma resposta `3xx` não retransmite as credenciais do client a outro destino: o redirecionamento não é seguido e o login responde `503`.
- O instante de início (relógio do BFF, em milissegundos) é registrado **antes** do envio do PAR e guardado na transação OIDC (`iniciadaEm`), no mesmo armazenamento em memória, com o prazo (5 min), a reivindicação única e o cancelamento já existentes. Não há armazenamento paralelo.

**Validação de `auth_time` no callback.** Depois da validação criptográfica e protocolar do ID token pelo `openid-client` (assinatura, `iss`, `aud`, `nonce`, PKCE, `iat`/`exp`) e da verificação de `acr`, o BFF exige `auth_time`:

| Situação | Resultado |
| --- | --- |
| `auth_time` ausente, não numérico, não finito ou negativo | `401 AUTENTICACAO_REJEITADA`, sem sessão |
| `auth_time` < ⌊`iniciadaEm` / 1000⌋ (autenticação anterior ao segundo de início da transação, por exemplo reaproveitada de uma sessão SSO anterior) | `401 AUTENTICACAO_REJEITADA`, sem sessão |
| `auth_time` > ⌊`agora` / 1000⌋ + 5 s (futuro além da tolerância de relógio) | `401 AUTENTICACAO_REJEITADA`, sem sessão |
| `auth_time` > ⌊(`iniciadaEm` + 5 min) / 1000⌋ (fora do prazo da transação) | `401 AUTENTICACAO_REJEITADA`, sem sessão |
| Demais valores | prossegue para as verificações de prazo do access token e para a publicação da sessão |

- **Precisão.** `auth_time` é NumericDate em segundos; o Keycloak o emite truncado. O início da transação é truncado ao segundo antes da comparação, para que uma autenticação concluída no mesmo segundo do início não seja recusada. Não há tolerância para o passado: o limite inferior é exatamente o segundo de início. A tolerância de 5 s vale apenas para o futuro (relógio do provedor adiantado). Diferenças entre os relógios do provedor e do BFF podem ocasionar `401 AUTENTICACAO_REJEITADA` mesmo após autenticação válida, especialmente com o relógio do provedor atrasado (`auth_time` anterior ao segundo de início).
- **`maxAge` do `openid-client` não é usado.** Na versão instalada, `maxAge` compara `auth_time + maxAge` com o relógio da própria biblioteca e a tolerância padrão de 30 s, sem vínculo com a transação; a verificação do BFF é mais estrita e usa o relógio injetável do BFF. Quando `auth_time` está presente, a biblioteca ainda recusa tipos não numéricos e valores negativos.
- **`iat`, `auth_time` e `acr` são distintos.** `iat` (emissão do token) continua validado pela biblioteca; `auth_time` comprova autenticação recente; `acr >= 2` continua obrigatório e comprova o nível. `auth_time` recente não substitui `acr`, e nenhum dos dois comprova isoladamente a execução de senha e TOTP: essa garantia depende do fluxo `browser-mfa` do Keycloak, comprovado em laboratório (seção 10).
- Uma rejeição por `auth_time` conclui a transação (callback repetido: `400 TRANSACAO_INVALIDA`) e expira o cookie de transação.

**Configuração do provedor.** O client `pre-hospitalar-bff` deve exigir PAR (`require.pushed.authorization.requests=true`; no console: *Clients → pre-hospitalar-bff → Advanced → Pushed authorization request required*). O atributo está versionado **somente** nesse client em `infra/keycloak/pre-hospitalar-realm.json`; nenhum outro client nem política compartilhada foi alterado. Em ambientes que não importam o realm versionado, o atributo precisa ser configurado manualmente. Alterar o JSON versionado **não** aplica a exigência a um realm persistente já existente, porque o `--import-realm` ignora realms que já existem; a atualização de um realm existente segue o procedimento oficial (Admin Console ou Admin API, após backup) e não foi executada em ambiente persistente. BFF e Keycloak precisam ser configurados de forma coordenada: o BFF usa PAR incondicionalmente, e um client sem a exigência aceitaria solicitações de autorização comuns montadas fora do BFF. Com a exigência, o Keycloak recusa solicitações de autorização sem `request_uri` para esse client, e o navegador não consegue substituir os parâmetros protegidos (seção 10).

## 2. Sessão e cookies

- Cookies `__Host-aph-transacao` e `__Host-aph-sessao`, com `Path=/; HttpOnly; Secure; SameSite=Lax`. O valor é um identificador opaco aleatório (32 bytes, base64url); o servidor guarda somente o hash SHA-256.
- O cookie de sessão é **obrigatório** para a listagem. Cookie ausente, duplicado, malformado, forjado ou expirado resulta em `401`; quando o identificador lido **na entrada da requisição** não corresponde a uma sessão vigente, a resposta também expira o cookie (`Max-Age=0`), assim como em `GET /auth/sessao` e no logout.
- **Invalidação no servidor e expiração no navegador são separadas (BFF-01.4-R1).** Quando a sessão é encerrada **durante** a consulta, depois de uma operação assíncrona (renovação rejeitada, indeterminada ou descartada pelo compare-and-swap, ou `401` da API), a sessão é removida do armazenamento, mas a resposta (`401 SESSAO_AUSENTE` ou `503 PROVEDOR_INDISPONIVEL`) **não** traz `Set-Cookie` de expiração. Motivo: `Set-Cookie` não permite expirar um cookie condicionalmente pelo valor anterior; uma resposta tardia de uma sessão já encerrada pelo logout poderia chegar depois de o navegador instalar o cookie de uma nova autenticação e removê-lo. O cookie inválido que permanece no navegador **não** autentica: a requisição seguinte responde `401` e expira o cookie na entrada; `GET /csrf` volta ao fluxo pré-login e `POST /login` não o considera sessão vigente.
- Sessão: **15 minutos de inatividade** e **60 minutos absolutos**. Transações e contextos CSRF: 5 minutos. Capacidade: 100 sessões, 100 transações e 100 contextos por processo.
- Access token, refresh token e ID token **ficam somente na memória do servidor**. O navegador nunca recebe tokens, o segredo do client nem o identificador do profissional.
- Sessões invalidadas não podem ser restauradas por operações concorrentes antigas (compare-and-swap na publicação de credenciais).
- O logout (seção 7) continua expirando `__Host-aph-sessao` e `__Host-aph-transacao` com `Max-Age=0` e os mesmos atributos (`Path=/; HttpOnly; Secure; SameSite=Lax`, sem `Domain`). A expiração no navegador é complementar: o que encerra a sessão é a remoção do registro no servidor; um cookie antigo reapresentado depois do logout resulta em `401`.

## 3. Listagem de ocorrências

`GET /api/profissional/ocorrencias?page=0&size=20`

O BFF encaminha **somente** um `GET` fixo para `${BACKEND_API_ORIGIN}/api/v1/ocorrencias`, com `Authorization: Bearer <access token da sessão>` e `Accept: application/json`. O Bearer é anexado **exclusivamente pelo servidor**: um `Authorization` enviado pelo navegador é ignorado e não substitui a sessão. Cookies, `Origin`, `Referer`, `X-Forwarded-*` e quaisquer outros cabeçalhos do navegador **não** são repassados. Redirecionamentos da API não são seguidos.

### Paginação e compatibilidade com o Spring

| Situação | Comportamento do BFF |
| --- | --- |
| `page`/`size` presentes | Encaminha o **primeiro** valor de cada um, como texto, sem normalização. |
| Parâmetro repetido (`?page=1&page=2`) | Encaminha só o primeiro (`page=1`). Nunca escolhe o segundo, mesmo quando o primeiro é inválido. |
| Primeiro valor vazio (`?page=` ou `?page=&page=2`) | Não encaminha o parâmetro; a API usa o padrão. |
| Outros parâmetros (`sort`, filtros, etc.) | Descartados; não são encaminhados. |

A conversão numérica e os limites (`page >= 0`, `size` de 1 a 50, `page * size <= 2147483647`) são decididos **pela API Java**; o BFF não reimplementa o conversor. O comportamento do conversor foi conferido executando o `OcorrenciaController` compilado com Spring 7.0.9 (sem alterá-lo): `+1`, ` 1` (espaço), `007`, `0x10` e `#10` são aceitos (`1`, `1`, `7`, `16`, `16`); `2147483648`, ` ` (só espaço) e `1_0` resultam em `400 PARAMETRO_INVALIDO`. A codificação é preservada no encaminhamento (`%2B1` chega à API como `+1`; ` 1` chega como ` 1`).

**Divergência conhecida.** Chamada **diretamente**, a API responde `400 PARAMETRO_INVALIDO` para `?page=&page=2` (primeiro valor vazio seguido de outro), embora o contrato Java documente "vazio usa o padrão" e "repetido usa o primeiro". Pelo BFF, como só o primeiro valor é considerado e o vazio é omitido, a mesma consulta usa o padrão (`page=0`). O controller Java não foi alterado.

### Resposta `200`

Somente os campos aprovados, revalidados pelo BFF:

```json
{
  "itens": [{ "id": "9c634733-8067-4ad6-9ddc-a792a1b95b0f", "status": "RECEBIDA", "registradaEm": "2026-10-20T15:00:00.123456Z" }],
  "page": 0,
  "size": 20,
  "totalElementos": 1,
  "totalPaginas": 1
}
```

| Regra | Origem no Java |
| --- | --- |
| `page`, `size`, `totalElementos`, `totalPaginas` são inteiros seguros não negativos | Tipos `int`/`long` de `PaginaOcorrenciasResponse` |
| `size` de 1 a 50 | `PaginacaoOcorrencias.SIZE_MINIMO/SIZE_MAXIMO` |
| `page * size <= 2147483647` | `PaginacaoOcorrencias.OFFSET_MAXIMO` |
| `itens.length <= size` | `PaginaOcorrenciasResult` |
| `totalPaginas = ceil(totalElementos / size)` (aritmética inteira exata) | `PaginaOcorrenciasResult.totalPaginas()` (`Math.ceilDiv`) |
| `id` UUID; `status` `RECEBIDA` ou `AVALIADA`; `registradaEm` instante ISO-8601 válido | `OcorrenciaResumoResponse`; `AVALIADA` é aceito antecipadamente pelo BFF (REG-01.1), e o backend atual produz somente `RECEBIDA` |

- **Status aceitos (REG-01.1).** O BFF e o cliente da interface profissional reconhecem estritamente `RECEBIDA` e `AVALIADA`; qualquer outro valor (inclusive variações de caixa ou estados desconhecidos) torna a resposta inválida (`502 RESPOSTA_INVALIDA` no BFF; "resposta incompatível" na interface). A compatibilidade é **antecipada**: o backend atual continua produzindo somente `RECEBIDA` (enum `StatusOcorrencia` e restrição `ck_ocorrencias_status`), e a transição para `AVALIADA` ainda não foi implementada. A REG-01.1 não alterou endpoints, payloads, autorização nem regras de negócio. A confirmação do `POST /api/v1/ocorrencias` (BFF público do cidadão) continua restrita a `RECEBIDA`.
- Página vazia além do total (`itens: []`, `page >= totalPaginas`) é aceita, como na API. O BFF não exige que a quantidade de itens corresponda ao total global (a API não oferece essa garantia sob escritas concorrentes).
- Metadados inconsistentes **não** são corrigidos: resultam em `502 RESPOSTA_INVALIDA`.
- `registradaEm` é repassado como texto, preservando os microssegundos.
- Campos extras da página ou dos itens (por exemplo, `descricao`, `telefoneContato`) são descartados.
- Corpo da API limitado a **64 KiB**; acima disso, ou JSON/UTF-8 inválido: `502`.
- **Timeout** da API: **10 segundos** (inclui a leitura do corpo): `504`.

### Detalhe de uma ocorrência (REG-01.5-A)

`GET /api/profissional/ocorrencias/{id}`

O BFF encaminha **somente** um `GET` fixo para `${BACKEND_API_ORIGIN}/api/v1/ocorrencias/{id}` ([contrato da API](consulta-ocorrencias-http.md#4-detalhamento)), com as mesmas garantias da listagem: origem e caminho fixos (somente a origem de `BACKEND_API_ORIGIN` é usada), `Authorization: Bearer` anexado exclusivamente pelo servidor, `Accept: application/json`, sem cookies, `Origin`, `Referer`, `X-Forwarded-*`, query string ou outros cabeçalhos do navegador, `credentials: "omit"`, `cache: "no-store"`, `redirect: "error"`, corpo limitado a **64 KiB** e timeout de **10 segundos** (inclusive a leitura do corpo).

- **Ordem:** cookie de sessão → sessão vigente → formato do `id` → configuração de `BACKEND_API_ORIGIN` → access token (com renovação, se necessária) → API. Requisições rejeitadas em qualquer etapa anterior não renovam tokens nem consultam a API.
- **Identificador:** UUID canônico `8-4-4-4-12` hexadecimal, aceitando maiúsculas e minúsculas, como a API. Qualquer outro valor (vazio, abreviado como `1-1-1-1-1`, sem hífens, com chaves, espaços, barras, travessias, dígitos Unicode ou quebra de linha) resulta em `400 {"codigo": "PARAMETRO_INVALIDO", "campo": "id", "mensagem": "..."}`. O valor aceito é encaminhado sem alteração. A sub-rota `/{id}/avaliacao` aceita somente `POST` (REG-01.5-B); um `GET` nela responde `405` sem consultar a API.
- **Renovação compartilhada:** a listagem e o detalhe usam a **mesma instância** do renovador criada em `producao.ts`. O single-flight por sessão, o compare-and-swap, a invalidação e a proteção contra respostas tardias (seções 2, 4 e 7) valem igualmente para as duas rotas, inclusive entre si: uma listagem e um detalhe simultâneos da mesma sessão compartilham uma única renovação. Instâncias separadas reenviariam o mesmo refresh token, e a rotação de uso único encerraria a sessão.

Resposta `200`:

```json
{
  "ocorrencia": {
    "id": "9c634733-8067-4ad6-9ddc-a792a1b95b0f",
    "status": "RECEBIDA",
    "registradaEm": "2026-10-20T15:00:00.123456Z",
    "descricao": "Descrição sintética.",
    "telefoneContato": "+5500000000000",
    "localizacao": { "latitude": null, "longitude": null, "enderecoInformado": "Endereço fictício" }
  },
  "podeAvaliar": true
}
```

Validação da resposta da API, antes da projeção (regras de `OcorrenciaDetalheResponse`, do domínio e das restrições da migration V1):

| Campo | Regra |
| --- | --- |
| `id` | UUID canônico e igual, sem distinção de caixa, ao `id` solicitado |
| `status` | `RECEBIDA` ou `AVALIADA` |
| `registradaEm` | Instante ISO-8601 válido, repassado como texto (microssegundos preservados) |
| `descricao` | Texto de 1 a 4000 pontos de código, não composto apenas por espaços, sem NUL; repassado **sem normalização** (bordas e conteúdos históricos, como uma tabulação isolada, são preservados) |
| `telefoneContato` | E.164 (`^\+[1-9][0-9]{1,14}$`) |
| `localizacao` | Objeto com `latitude`, `longitude` e `enderecoInformado` **presentes**; coordenadas ambas `null` ou ambas números finitos em `[-90, 90]` e `[-180, 180]`; endereço `null` ou texto de 1 a 500 pontos de código, não composto apenas por espaços, sem NUL; ao menos coordenadas ou endereço |

- Coordenadas zero são valores reais e são devolvidas como `0`, nunca como ausência; campos opcionais ausentes são devolvidos como `null`.
- Campos extras do detalhe ou da localização são descartados. Violações não são corrigidas: resultam em `502 RESPOSTA_INVALIDA`.

**Capacidade `podeAvaliar`.** Calculada somente no servidor. É `true` apenas quando, cumulativamente: (1) a API respondeu `200` com corpo válido; (2) o **mesmo** access token usado na consulta (o renovado, quando houve renovação) contém `REGULADOR` em `resource_access["pre-hospitalar-api"].roles`; (3) a ocorrência está `RECEBIDA`. O payload do JWT é apenas decodificado (base64url estrito, UTF-8 estrito, JSON objeto, propriedades próprias): **não** há validação criptográfica no BFF, e o booleano é exclusivamente de **apresentação**, não autoriza nenhuma operação. A autorização definitiva continua no Spring Security da API. Resultam em `false`: `CENTRAL` isolado, papéis de outros clients, `realm_access`, papéis no topo do token, `scope`, `authorities`, variações de caixa ou prefixo (`regulador`, `ROLE_REGULADOR`, ` REGULADOR`), `roles` que não seja lista de textos, estruturas ausentes ou malformadas, token opaco ou com segmentos inválidos, status `AVALIADA`, e qualquer cabeçalho ou parâmetro enviado pelo navegador. Tokens, claims e papéis nunca aparecem na resposta.

Erros do detalhe (corpos somente com `codigo`, `mensagem` e, quando aplicável, `campo` ou `autenticado: false`; sempre com `Cache-Control: no-store`, `Referrer-Policy: no-referrer` e `X-Content-Type-Options: nosniff`):

| Status | `codigo` | Situação |
| --- | --- | --- |
| `400` | `PARAMETRO_INVALIDO` (`campo` `id`) | `id` fora do formato UUID canônico, rejeitado antes da API. |
| `401` | `SESSAO_AUSENTE` | Mesmas regras da listagem (seções 2 e 5): sessão desconhecida na entrada expira o cookie; renovação rejeitada, logout durante a renovação e `401` da API encerram a sessão sem `Set-Cookie`. |
| `403` | `ACESSO_NEGADO` | `403` da API; a sessão é mantida. |
| `404` | `OCORRENCIA_NAO_ENCONTRADA` | `404` da API com o código `OCORRENCIA_NAO_ENCONTRADA`; `detail`, `instance` e demais campos do problema não são repassados. Um `404` sem esse código resulta em `502 RESPOSTA_INVALIDA`. |
| `500` | `ERRO_INTERNO` | Falha inesperada no BFF. |
| `502` | `FALHA_DE_COMUNICACAO`, `RESPOSTA_INVALIDA` | Falha de conexão, resposta truncada, redirecionamento, status inesperado; corpo inválido, acima do limite, fora do contrato ou `400` da API para um `id` já validado (incompatibilidade de contrato). |
| `503` | `CONSULTA_NAO_CONFIGURADA`, `SERVICO_INDISPONIVEL`, `PROVEDOR_INDISPONIVEL`, `SERVICO_NAO_CONFIGURADO` | Como na listagem. |
| `504` | `TEMPO_ESGOTADO` | A API não respondeu em 10 segundos. |

- O `GET` não exige token CSRF: é uma leitura sem efeitos na API. A política CSRF continua restrita às operações de escrita (login, logout e, desde a REG-01.5-B, avaliação).
- Como na listagem, uma consulta que **já obteve** o access token antes do logout pode concluir normalmente (seção 7); consultas seguintes respondem `401` sem acessar a API.
- Nenhum dado da ocorrência é mantido em cache ou armazenamento no BFF, e nada é registrado em log.

### Avaliação manual de uma ocorrência (REG-01.5-B)

`POST /api/profissional/ocorrencias/{id}/avaliacao`, com:

- cookie `__Host-aph-sessao` (único e válido);
- `Origin` exatamente igual a `BFF_PUBLIC_ORIGIN`;
- `X-CSRF-Token` com o token CSRF **da própria sessão** (o mesmo de `GET /auth/csrf` e do logout);
- `Content-Type: application/json` (com ou sem parâmetros, sem distinção de caixa) e corpo `{"observacoes": "..."}`.

O BFF encaminha **um único** `POST` para `${BACKEND_API_ORIGIN}/api/v1/ocorrencias/{id}/avaliacao` ([contrato da API](avaliacao-ocorrencia-http.md)), com as garantias de transporte do detalhe: somente a origem de `BACKEND_API_ORIGIN` é usada (caminho, query e fragmento da variável são descartados), cabeçalhos construídos pelo servidor (`Authorization: Bearer <access token da sessão>`, `Accept: application/json`, `Content-Type: application/json`), corpo reconstruído com **somente** `observacoes`, `credentials: "omit"`, `cache: "no-store"`, `redirect: "error"`, corpo da resposta limitado a **64 KiB** e timeout de **10 segundos** (inclusive a leitura do corpo). Cookies, `Origin`, `Referer`, `X-CSRF-Token`, `Authorization` do navegador, `X-Forwarded-*`, `X-Role` e quaisquer outros cabeçalhos do navegador **não** são repassados. A autoria continua derivada exclusivamente de `iss`/`sub` do JWT validado pela API, e a autorização por `REGULADOR` continua no Spring Security; `podeAvaliar` **não** é consultado para autorizar o `POST`.

**Ordem:** configuração OIDC (`BFF_PUBLIC_ORIGIN`) e `BACKEND_API_ORIGIN` → `Origin` → cookie de sessão → sessão vigente → token CSRF → formato do `id` → `Content-Type` → leitura limitada e validação estrutural do corpo → access token (com renovação, se necessária) → **reconfirmação da sessão** → envio. A `Origin` é validada **antes** de ler a sessão (uma `Origin` rejeitada não renova a inatividade), como no logout. Requisições rejeitadas em qualquer etapa anterior ao envio não renovam tokens nem acessam a API. A reconfirmação ocorre sem `await` entre ela e o início do `fetch`: se a sessão foi encerrada durante a renovação ou entre a obtenção do token e o envio, a resposta é `401 SESSAO_AUSENTE` (sem `Set-Cookie`) e a avaliação **não** é enviada.

**Payload.** Somente objeto JSON com a propriedade `observacoes`. O texto é encaminhado **exatamente** como recebido (sem `trim`, normalização Unicode ou substituição de caracteres); a reserialização preserva o valor, inclusive caracteres suplementares e whitespace, e representa NUL e surrogates isolados por escapes JSON, para que a API aplique as regras de domínio. O BFF **não** reimplementa as regras do domínio (`strip()`, 4000 pontos de código, NUL e surrogates): elas continuam na API, e seu `422` é repassado.

| Situação | Status | `codigo` | Envia à API |
| --- | --- | --- | --- |
| `Content-Type` diferente de `application/json` (ou ausente) | `415` | `TIPO_DE_CONTEUDO_NAO_SUPORTADO` | não |
| Corpo acima de 64 KiB | `413` | `CORPO_MUITO_GRANDE` | não |
| Corpo vazio, JSON malformado, UTF-8 inválido, caractere de controle cru, raiz que não seja objeto, `observacoes` não textual ou qualquer propriedade adicional (`issuer`, `subject`, `autor`, `papel`, `status`, `avaliadaEm`, `id`, `__proto__` etc.) | `400` | `CORPO_INVALIDO` | não |
| `observacoes` ausente ou `null` | `422` | `OBRIGATORIO` (`campo` `observacoes`) | não |
| Texto vazio, somente whitespace, acima de 4000 pontos de código após `strip()`, NUL ou surrogate isolado | `422` da API repassado (`OBRIGATORIO`, `TAMANHO_EXCEDIDO` ou `FORMATO_INVALIDO`, `campo` `observacoes`) | — | sim |

Propriedades duplicadas seguem o `JSON.parse` (prevalece a última), como no leitor Jackson da API, que não habilita detecção de duplicatas para esse DTO.

Resposta `200`, somente quando a API responde `200` com `id` UUID igual (sem distinção de caixa) ao solicitado, `status` exatamente `AVALIADA` e `avaliadaEm` instante UTC (`Z`) válido com até 6 casas decimais (contrato temporal da API: relógio do servidor truncado em microssegundos). Campos adicionais (observações, autoria, papel ou outros) são descartados:

```json
{
  "id": "9c634733-8067-4ad6-9ddc-a792a1b95b0f",
  "status": "AVALIADA",
  "avaliadaEm": "2026-11-13T15:00:00.123456Z"
}
```

Erros (corpos somente com `codigo`, `mensagem` e, quando aplicável, `campo`, `autenticado: false` ou `avaliacaoIncerta: true`; sempre com `Cache-Control: no-store`, `Referrer-Policy: no-referrer` e `X-Content-Type-Options: nosniff`; `detail`, `instance`, `WWW-Authenticate` e demais dados da API não são repassados):

| Status | `codigo` | Situação | `avaliacaoIncerta` |
| --- | --- | --- | --- |
| `400` | `PARAMETRO_INVALIDO` (`campo` `id`), `CORPO_INVALIDO` | Identificador fora do UUID canônico; corpo estruturalmente inválido. | — |
| `401` | `SESSAO_AUSENTE` (`autenticado: false`) | Sessão ausente, desconhecida (expira o cookie na entrada), encerrada durante a renovação ou antes do envio (sem `Set-Cookie`). | — |
| `401` | `AUTENTICACAO_REJEITADA` (`autenticado: false`) | A API rejeitou o Bearer (`401`). A sessão é invalidada no servidor, sem `Set-Cookie` (seção 2); nada foi escrito pela API. | — |
| `403` | `CSRF_INVALIDO` | `Origin` ausente, `null` ou divergente; token CSRF ausente, vazio, incorreto, de outra sessão ou do contexto pré-login. Sessão e cookies preservados; o token não é consumido. | — |
| `403` | `ACESSO_NEGADO` | `403` da API (perfil sem `REGULADOR`). A sessão é mantida. | — |
| `404` | `OCORRENCIA_NAO_ENCONTRADA` | `404` da API com esse código. | — |
| `409` | `OCORRENCIA_JA_AVALIADA` | `409` da API com esse código; nenhuma sobrescrita. | — |
| `413`, `415` | `CORPO_MUITO_GRANDE`, `TIPO_DE_CONTEUDO_NAO_SUPORTADO` | Ver tabela de payload. | — |
| `422` | `OBRIGATORIO`, `TAMANHO_EXCEDIDO`, `FORMATO_INVALIDO` (`campo` `observacoes`) | Ausência/nulidade local ou rejeição de domínio da API, com mensagem fixa do BFF. | — |
| `500` | `ERRO_INTERNO` | Falha inesperada no BFF **antes** do envio. | — |
| `500` | `ERRO_INTERNO` | Falha inesperada no BFF **depois** de iniciado o envio. | `true` |
| `502` | `FALHA_DE_COMUNICACAO` | Falha de conexão, conexão encerrada, resposta truncada, redirecionamento, `500` da API ou status inesperado. | `true` |
| `502` | `RESPOSTA_INVALIDA` | `200` com corpo incompatível (id divergente, status diferente de `AVALIADA`, `avaliadaEm` inválido, JSON/UTF-8 inválido, acima de 64 KiB); `400`, `404`, `409` ou `422` fora do contrato. | `true` |
| `503` | `SERVICO_NAO_CONFIGURADO`, `PROVEDOR_INDISPONIVEL` | OIDC ou `BACKEND_API_ORIGIN` ausente/inválida; renovação indisponível ou indeterminada (seção 4). Antes do envio. | — |
| `503` | `SERVICO_INDISPONIVEL` | `503` da API. | `true` |
| `504` | `TEMPO_ESGOTADO` | A API não respondeu (ou não concluiu o corpo) em 10 segundos. | `true` |

**Resultado indeterminado.** Depois que o `POST` é iniciado, toda resposta que não seja uma confirmação válida ou uma rejeição determinística reconhecida (`401`, `403`, `404`, `409`, `422` do contrato) traz `avaliacaoIncerta: true` e uma mensagem que afirma somente que a avaliação **pode** ter sido registrada e deve ser verificada pela consulta da ocorrência. O BFF nunca afirma rollback por timeout, conexão interrompida ou `500`. Falhas de conexão também são marcadas como incertas, pois não é possível distinguir com segurança uma recusa de conexão de uma interrupção após o envio. A reconciliação por `GET` pertence à interface (REG-01.5-C) e não é feita pelo BFF.

**Sem retry.** O handler contém uma única chamada `fetch` por requisição autorizada; nenhum status (`401`, `5xx`, timeout, rede) provoca nova tentativa do `POST`, e o `401` da API não dispara renovação seguida de reenvio. Uma repetição manual sobre avaliação já confirmada resulta em `409`, sem sobrescrita (garantia da API).

**Concorrência.** A avaliação usa a **mesma instância** do renovador da listagem e do detalhe, criada em `producao.ts`; avaliação, detalhe e listagem simultâneos da mesma sessão compartilham uma única renovação. Não há bloqueio global nem serialização de avaliações no BFF: duas avaliações simultâneas enviam um `POST` cada, e a API decide pela atualização condicional atômica (uma confirma, a outra recebe `409`). Logout durante a renovação ou antes do envio impede o envio (`401`, sem `Set-Cookie`). Uma avaliação **já enviada** antes do logout devolve o resultado real da API (por exemplo, `200`), sem `Set-Cookie`; requisições seguintes respondem `401`. Respostas tardias não expiram cookies de sessões posteriores (seção 7).

Nada da avaliação (observações, confirmação, tokens) é mantido em cache ou armazenamento no BFF, e nada é registrado em log.

## 4. Renovação do access token

- Sob demanda: quando faltam **30 segundos ou menos** para a expiração conhecida do access token, a requisição renova pela API oficial do `openid-client` (`refreshTokenGrant`) antes de consultar a API. Sem prazo informado pelo provedor, o token atual é usado sem renovação.
- **Single-flight por sessão**: requisições simultâneas da mesma sessão compartilham uma única renovação e o mesmo resultado. A entrada é liberada após sucesso ou falha. Sessões diferentes renovam de forma independente.
- **Rotação**: quando o provedor devolve novo refresh token, ele substitui o anterior; caso contrário, o anterior e seu prazo são mantidos.
- A publicação das novas credenciais usa **compare-and-swap**: se a sessão foi invalidada, expirou (por inatividade ou pelo limite absoluto) ou foi alterada durante a renovação, as credenciais obtidas são descartadas e a sessão é encerrada.
- **Não há retry automático** de refresh. Um refresh token cujo resultado ficou indeterminado nunca é reutilizado: a sessão é encerrada.

Classificação das falhas:

| Falha | Momento | Sessão | Resposta do BFF |
| --- | --- | --- | --- |
| `invalid_grant` com HTTP `400` ou `401` (rejeição da concessão) | Após envio do refresh token | Encerrada | `401 SESSAO_AUSENTE` (sem `Set-Cookie`) |
| `invalid_client`, `unauthorized_client`, `temporarily_unavailable`, outros códigos OAuth2, challenge `WWW-Authenticate` | Após envio | Encerrada (conservador) | `503 PROVEDOR_INDISPONIVEL` (sem `Set-Cookie`) |
| HTTP `429` ou `5xx` (com ou sem corpo OAuth2, inclusive `invalid_grant`), timeout, falha de rede, resposta malformada ou incompleta, falha do JWKS ao validar o ID token renovado | Após envio | Encerrada (conservador) | `503 PROVEDOR_INDISPONIVEL` (sem `Set-Cookie`) |
| Discovery indisponível | Antes do envio | Preservada | `503 PROVEDOR_INDISPONIVEL` |
| Configuração OIDC ausente ou inválida | Antes do envio | Preservada | `503 SERVICO_NAO_CONFIGURADO` |

Respostas `503` são sanitizadas: não trazem o código OAuth2, a descrição do provedor, URLs internas nem tokens. Até a BFF-01.4, as linhas "Encerrada" também expiravam o cookie; desde a BFF-01.4-R1, a sessão é encerrada no servidor e o cookie é expirado somente na requisição seguinte (seção 2).

## 5. Erros da listagem

| Status | `codigo` | Situação |
| --- | --- | --- |
| `400` | `PAGE_NEGATIVA`, `SIZE_FORA_DO_INTERVALO`, `OFFSET_NAO_SUPORTADO`, `PARAMETRO_INVALIDO` (com `campo` `page` ou `size`) | Rejeição efetiva da API repassada sem os demais campos do problema. Outro `400` da API: `502`. |
| `401` | `SESSAO_AUSENTE` | Sessão ausente/inválida/expirada, `invalid_grant` com HTTP `400` ou `401` na renovação, ou `401` da API. Com `401` da API, a sessão é **invalidada**, inclusive quando o `401` se refere a um token anterior já renovado (comportamento conservador). O cookie é expirado somente quando a sessão já era desconhecida na entrada; o `401` da API e o da renovação não trazem `Set-Cookie` (seção 2). |
| `403` | `ACESSO_NEGADO` | `403` da API (perfil sem permissão). A sessão é mantida. |
| `500` | `ERRO_INTERNO` | Falha inesperada no BFF. |
| `502` | `FALHA_DE_COMUNICACAO`, `RESPOSTA_INVALIDA` | Falha de conexão, redirecionamento, status inesperado, corpo inválido, acima do limite ou fora do contrato. |
| `503` | `CONSULTA_NAO_CONFIGURADA`, `SERVICO_INDISPONIVEL`, `PROVEDOR_INDISPONIVEL`, `SERVICO_NAO_CONFIGURADO` | `BACKEND_API_ORIGIN` ausente/inválida; `503` da API; provedor de identidade indisponível; OIDC não configurado. |
| `504` | `TEMPO_ESGOTADO` | A API não respondeu em 10 segundos. |

Os corpos de erro têm somente `codigo`, `mensagem` e, quando aplicável, `campo` ou `autenticado: false`.

## 6. Validade e tipo do token no callback

- `token_type` precisa ser `Bearer` (sem distinção de caixa). `DPoP` e outros tipos são rejeitados (`401 AUTENTICACAO_REJEITADA`), pois o BFF só encaminha Bearer.
- `expires_in` **ausente**: sessão criada sem prazo conhecido (o token é usado sem renovação antecipada).
- `expires_in` **positivo**: prazo calculado pelo relógio do servidor.
- `expires_in` **zero**, negativo, não numérico ou cujo instante calculado não é finito: callback rejeitado (`401`), **sem** criar sessão, com ou sem refresh token.
- `refresh_expires_in` ausente, zero ou inválido não cria prazo artificial para o refresh token.
- Assinatura, `iss`, `aud`, `nonce`, PKCE e `acr` mínimo 2 continuam obrigatórios.
- Desde a SEG-LOGOUT-A, `auth_time` também é obrigatório e precisa estar dentro da janela da transação: o limite inferior é **inclusivo** e corresponde ao segundo de início (⌊`iniciadaEm`/1000⌋), não a um instante estritamente posterior (seção 1, "Autenticação recente e PAR").

## 7. Logout local

`POST /api/profissional/auth/logout`, sem corpo, com:

- cookie `__Host-aph-sessao` (único e válido);
- `Origin` exatamente igual a `BFF_PUBLIC_ORIGIN`;
- `X-CSRF-Token` com o token CSRF **da própria sessão**, obtido por `GET /api/profissional/auth/csrf` na mesma origem e mantido somente em memória pela interface.

O logout não redireciona, não consulta o provedor de identidade, não recebe tokens do navegador e não acessa a API Java.

### Respostas

| Situação | Status | Corpo | Cookies |
| --- | --- | --- | --- |
| Logout válido | `204` | vazio | sessão e transação expirados |
| Cookie de sessão ausente ou duplicado | `401` | `SESSAO_AUSENTE` (`autenticado: false`) | nenhum |
| Cookie de sessão malformado, desconhecido ou expirado | `401` | `SESSAO_AUSENTE` (`autenticado: false`) | sessão expirado |
| `Origin` ausente, `null`, divergente ou cross-site | `403` | `CSRF_INVALIDO` | nenhum |
| Token CSRF ausente, vazio, incorreto, de outra sessão ou do contexto pré-login | `403` | `CSRF_INVALIDO` | nenhum |
| Configuração OIDC ausente ou inválida | `503` | `SERVICO_NAO_CONFIGURADO` | nenhum |
| Falha interna (inclusive do armazenamento) | `500` | `ERRO_INTERNO` | nenhum |
| `GET` ou `HEAD` | `405` (`Allow: POST`) | vazio | nenhum |

- Ordem de validação: configuração → `Origin` → sessão → token CSRF. A `Origin` é validada **antes** de ler a sessão; uma `Origin` rejeitada não renova a inatividade. `Host` e `X-Forwarded-Host` do cliente não são considerados. Não há cabeçalhos CORS.
- O token é aceito **somente** no cabeçalho `X-CSRF-Token`; query string, `Authorization`, corpo JSON e corpo de formulário são ignorados. A comparação reutiliza o comparador em tempo constante existente. O token **não é consumido**: uma rejeição não o invalida, e `GET /csrf` continua devolvendo o mesmo token enquanto a sessão existir.
- Rejeições por `Origin` ou CSRF preservam a sessão, a transação e os cookies.
- Respostas mantêm `Cache-Control: no-store`, `Referrer-Policy: no-referrer` e `X-Content-Type-Options: nosniff`; o `204` não tem `Content-Type`. `Clear-Site-Data` não é usado.
- Idempotência sobre o **estado**: a primeira chamada responde `204` e a repetição `401`; em ambos os casos a sessão permanece encerrada. Dois logouts simultâneos da mesma sessão produzem um `204` e um `401`.
- Somente a sessão identificada pelo cookie é encerrada. Outras sessões do mesmo profissional permanecem válidas; o BFF não percorre sessões pelo `sub`.
- Falha da invalidação local resulta em `500`, nunca em `204`. Uma falha posterior à invalidação também resulta em `500`, e a sessão **não** é restaurada.

### `GET /csrf` com sessão autenticada

- Sessão vigente: `200 {"csrfToken": "<token da sessão>"}`, sem `Set-Cookie`, sem criar contexto pré-login e sem alterar transação pendente (o token da sessão tem prioridade). O corpo não contém identificador de sessão, `sub`, papéis nem tokens. A leitura conta como atividade da sessão, como em `GET /auth/sessao`.
- Sem sessão vigente (cookie ausente, duplicado, desconhecido ou expirado): mantém o fluxo pré-login inalterado, inclusive `409 LOGIN_EM_ANDAMENTO` com transação pendente, capacidade, prazo e cookies.
- Consequência: com sessão vigente, o navegador não obtém contexto pré-login; um novo login exige logout prévio (ou expiração da sessão). Desde a BFF-01.4-R1, essa regra também é aplicada no próprio `POST /login` (subseção seguinte), pois um contexto pré-login obtido antes da autenticação, ou instalado tardiamente, pode coexistir com a sessão.

### `POST /login` com sessão vigente (BFF-01.4-R1)

Um navegador autenticado precisa executar logout antes de iniciar outra autenticação profissional.

| Situação | Status | Corpo | Efeitos |
| --- | --- | --- | --- |
| `Origin` e CSRF do contexto válidos, com cookie `__Host-aph-sessao` único de sessão vigente | `409` | `{"codigo": "SESSAO_JA_AUTENTICADA", "mensagem": "..."}` | nenhum |
| `Origin` inválida, contexto ausente/expirado ou token incorreto, com ou sem sessão vigente | `403 CSRF_INVALIDO` ou `400 TRANSACAO_INVALIDA` (inalterado) | inalterado | nenhum; a sessão não é lida |
| Cookie de sessão ausente, duplicado, malformado, forjado, expirado ou já encerrado pelo logout | fluxo pré-login inalterado (`303`) | — | — |

- Ordem: configuração → `Origin` e token CSRF do contexto pré-login → sessão vigente → descoberta do provedor → consumo do contexto e criação da transação. A sessão só é lida depois de `Origin` e CSRF válidos; rejeições por `Origin` ou CSRF não renovam a inatividade da sessão. O `409` conta como atividade da sessão, como `GET /csrf`.
- O `409` não consome o contexto nem o token CSRF, não executa descoberta, não cria transação, não redireciona, não emite `Set-Cookie` e preserva a sessão. O código `SESSAO_JA_AUTENTICADA` é novo; `LOGIN_EM_ANDAMENTO` (também `409`) continua significando transação pendente em `GET /csrf`.
- Cookie de sessão duplicado não identifica sessão (mesma regra de `GET /csrf` e do logout) e mantém o fluxo pré-login.
- **Concorrência.** A sessão é verificada antes da descoberta. Até a SEG-LOGOUT-A, a descoberta era o único `await` do login; desde então, o envio do PAR é um segundo `await`, também anterior ao consumo do contexto. Um identificador apresentado sem sessão vigente nunca se torna vigente depois (identificadores aleatórios e sessões encerradas nunca restauradas); por isso, reler a sessão após a descoberta não acrescentaria proteção. O ponto de revalidação após a descoberta e o PAR é o **consumo atômico do contexto**, sem `await` até a criação da transação: se outra autenticação do mesmo navegador usou o mesmo contexto durante a descoberta (e até concluiu o callback), o login retido responde `400 TRANSACAO_INVALIDA`, sem transação e sem cookie. Uma autenticação concluída por outro contexto ou em outro navegador não é correlacionável e não é bloqueada; não há bloqueio global nem armazenamento distribuído. A SEG-LOGOUT-A-R1 cobriu esse intervalo com testes de concorrência determinísticos (`tests/autenticacao-login-concorrencia-par.test.ts`), que retêm a resposta do PAR sem esperas arbitrárias: dois logins simultâneos com o mesmo contexto publicam **no máximo uma** transação (o perdedor recebe `400 TRANSACAO_INVALIDA`, sem cookie); contexto expirado, cancelado pelo logout ou substituído durante o PAR não gera transação utilizável; perfis de navegador independentes concluem os dois logins com `state`, `nonce` e verificador PKCE distintos e com `acr_values=2`, `prompt=login` e `max_age=0` preservados; a resposta tardia da tentativa perdedora não cria segunda transação; nenhum callback cria sessão a partir de contexto cancelado; e a falha do PAR após o logout é tratada como indisponibilidade (`503`), sem restaurar o identificador de sessão invalidado. Nenhuma correção de produção foi necessária: a atomicidade já era garantida pelo consumo do contexto. A suficiência desses testes foi conferida por mutação (consumo não atômico do contexto e consumo antecipado ao PAR fizeram falhar 2 e 4 testes, respectivamente).
- `GET /auth/sessao` mantém o corpo `{"autenticado": true}`.

### Ordem do encerramento

Depois das validações, sem nenhum `await` intermediário: (1) remove a sessão do armazenamento; (2) se o cookie `__Host-aph-transacao` for **inequívoco**, cancela a transação OIDC (pendente ou já reivindicada pelo callback) e descarta o contexto CSRF pré-login com esse identificador; (3) monta a resposta `204` com os cookies expirados. Com cookie temporário duplicado, nenhuma transação é escolhida nem cancelada, mas a sessão inequívoca é encerrada e o cookie é expirado no navegador.

### Transações OIDC: reivindicação única e cancelável

O callback deixou de remover a transação no início do processamento. O protocolo é:

1. **Reivindicação**: o callback reivindica a transação de forma atômica (síncrona). Só uma reivindicação é aceita; um segundo callback recebe `400 TRANSACAO_INVALIDA`. A transação reivindicada continua no armazenamento, identificável pelo cookie, contando para a capacidade (100) e para o prazo **original** de 5 minutos, que não é reiniciado nem prolongado. Enquanto reivindicada, `GET /csrf` com esse cookie responde `409 LOGIN_EM_ANDAMENTO`.
2. **Verificação após a descoberta**: se a transação foi cancelada ou expirou durante a descoberta do provedor, o código **não** é trocado.
3. **Verificação final e publicação**: depois da troca do código e da validação do ID token, a conclusão (verificação de vigência e remoção do registro) e a criação da sessão ocorrem **sem `await` intermediário**. Transação cancelada ou expirada nesse intervalo resulta em `400 TRANSACAO_INVALIDA`, sem sessão e sem cookie de sessão; os tokens recebidos são descartados.
4. **Liberação**: sucesso, rejeição (`state`, `nonce`, assinatura, `acr` etc.) ou exceção liberam o registro. Registro concluído, cancelado ou expirado não pode ser reivindicado de novo (sem replay) nem restaurado.

O cancelamento cobre somente a sessão local identificada e a transação identificada **de forma inequívoca** pelo cookie enviado no logout. Uma autenticação cujo cookie não acompanha o logout (outro navegador, resposta de login ou de callback ainda não recebida pelo navegador, cookie temporário já substituído) **não** é correlacionável e não é cancelada. Como, com sessão vigente, o navegador não obtém contexto pré-login, a coexistência de sessão e transação no mesmo navegador é rara; o cancelamento é uma defesa adicional para esses casos.

### Concorrência com renovação e consultas

- O logout não aguarda descoberta nem refresh em andamento e não altera o single-flight.
- Logout durante a descoberta: o refresh token não é enviado. Logout durante o refresh ou depois da rotação remota: o provedor pode concluir a operação, mas o compare-and-swap rejeita a publicação, a sessão não é recriada e a consulta responde `401` (ou `503`, se o refresh falhar de forma indeterminada), sempre sem restaurar a sessão.
- Uma consulta que **já obteve** o access token antes do logout pode terminar normalmente; o logout não a interrompe retroativamente. Consultas seguintes respondem `401` sem acessar a API.
- A política de `401` da API (invalidação conservadora) não foi alterada; desde a BFF-01.4-R1, esse `401` não expira o cookie (seção 2).

### Respostas tardias de sessões encerradas (BFF-01.4-R1)

Cenário corrigido: com a sessão S1, uma consulta inicia refresh (ou já foi encaminhada à API) e fica pendente; o profissional faz logout de S1, autentica-se de novo e o navegador instala o cookie de S2; em seguida a operação antiga termina com `401` (ou `503`). Antes da R1, essa resposta trazia `Set-Cookie: __Host-aph-sessao=; Max-Age=0` e removia o cookie de S2 do navegador, embora S2 continuasse válida no servidor.

Garantias atuais:

- A operação antiga continua rejeitada (`401 SESSAO_AUSENTE`, ou `503` em falha indeterminada do refresh), sem `Set-Cookie`.
- S1 permanece encerrada; o compare-and-swap descarta as credenciais do refresh tardio e nenhuma credencial de S1 é restaurada ou publicada em S2.
- S2 permanece válida no armazenamento e no cookie jar do navegador; `GET /auth/sessao` responde `200` e a listagem usa o Bearer de S2.
- O logout explícito continua expirando os cookies; uma requisição que já chega com cookie de sessão desconhecido também.

Limites: a proteção cobre as respostas determinadas **depois** de uma operação assíncrona da consulta, que são as que podem atravessar um ciclo completo de logout e novo login. Respostas determinadas na entrada (cookie já desconhecido) ainda expiram o cookie; se uma delas fosse enviada antes da instalação de S2 e entregue depois dela (reordenação de rede entre conexões ou abas), poderia remover o cookie de S2. Não há proteção universal contra reordenação de todas as respostas HTTP entre abas. Operações já autorizadas antes do logout podem concluir normalmente.

### O que o logout local não faz

- **Não** revoga access token nem refresh token no provedor (`tokenRevocation` não é usado). O refresh token deixa de estar disponível no armazenamento local, mas tokens já emitidos podem continuar válidos no provedor e na API Java até expirarem.
- **Não** executa RP-Initiated Logout: não usa `end_session_endpoint`, `buildEndSessionUrl`, `id_token_hint` nem `post_logout_redirect_uri`, e não redireciona ao Keycloak. O ID token continua não armazenado.
- A sessão SSO do Keycloak **pode permanecer ativa** depois do logout local. Até a SEG-LOGOUT-A, um novo login podia reaproveitá-la sem novo desafio de senha ou de MFA. Desde a SEG-LOGOUT-A, todo novo login exige autenticação recente (PAR com `prompt=login` e `max_age=0`, validação de `auth_time`; seção 1): com a sessão SSO residual, o Keycloak pede novamente senha e TOTP, comprovado em laboratório com Keycloak 26.8.1 (seção 10). A sessão SSO residual **não** é encerrada; o RP-Initiated Logout continua pendente (SEG-LOGOUT-B).

## 8. Erros de navegação em HTML

Desde a BFF-01.5, os erros de `POST /api/profissional/auth/login` e `GET /api/profissional/auth/callback` têm uma representação HTML para navegações do navegador (formulário nativo de login e retorno do provedor). As demais rotas do BFF continuam somente JSON.

**Negociação pelo cabeçalho `Accept`.** A resposta é HTML somente quando `text/html` aparece **explicitamente**, com qualidade válida e **estritamente maior** que a qualidade atribuída a `application/json` pela faixa mais específica que o abrange (`application/json`, `application/*` ou `*/*`). Em todos os demais casos, o JSON legado é preservado integralmente.

| `Accept` | Formato |
| --- | --- |
| Navegação do Firefox (`text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8`) ou do Chromium | HTML |
| `text/html`, `application/json;q=0.5, text/html`, `text/html, */*;q=0.1` | HTML |
| Ausente, vazio, `application/json`, `*/*`, `text/*` | JSON |
| `text/html;q=0`, empate (`application/json, text/html`), `text/html;q=0.5, */*`, `text/html;q=0.4, application/*;q=0.6` | JSON |
| Qualidade inválida (`q=2`, `q=alta`, `q=`, `q=-1`), `q` sem valor (`text/html;q`), `q` repetido na mesma faixa (`text/html;q=0.8;q=1`, `text/html;q=alta;q=1`) ou tipo semelhante (`text/htmlx`) | JSON |

Uma faixa com `q` inválido, sem valor ou repetido é descartada por inteiro: o `q` seguinte não a torna válida, ela não é lida como qualidade 1 e `text/html` não é inferido de `text/*` ou `*/*`. As demais faixas continuam sendo avaliadas de forma independente (`application/json;q, text/html` resulta em HTML).

**Aspas e escapes.** Vírgula e ponto e vírgula separam faixas e parâmetros somente **fora** de valores entre aspas duplas; dentro delas, uma barra invertida escapa o caractere seguinte (`\"`, `\\`, `\,`). O conteúdo entre aspas nunca inicia uma faixa nem contribui com `q`: `application/xml;note="a,text/html,b";q=0.5` resulta em JSON, e `text/html;note="a;q=1";q=0.9, application/json;q=0.5` resulta em HTML com qualidade 0,9 para `text/html`. Se as aspas ficarem sem fechamento (inclusive por escape incompleto no fim), a posição das faixas seguintes é indeterminável: o cabeçalho inteiro é desconsiderado e o JSON é preservado. `q` entre aspas (`q="0.9"`) é inválido e descarta a faixa. Nenhum parâmetro do `Accept` é refletido na página HTML.

**Garantias da representação HTML:**

- Mesmo status e mesmo código de erro da resposta JSON; somente erros produzidos pelo próprio BFF são convertidos. Sucessos (`303`) nunca são convertidos, e erros não viram redirecionamentos.
- Todos os `Set-Cookie` são preservados (inclusive múltiplos), assim como `Cache-Control: no-store`, `Referrer-Policy: no-referrer` e `X-Content-Type-Options: nosniff`. A invalidação de contextos, transações e sessões não muda: a conversão ocorre depois que o handler concluiu seus efeitos.
- Documento estático e acessível (`lang="pt-BR"`, um `main`, título de nível 1), com a mensagem sanitizada da tabela de erros do BFF, o código (por exemplo, `TRANSACAO_INVALIDA`), o status e um link fixo para `/profissional`. Não reflete URL, `code`, `state`, `error`, `error_description`, mensagens do provedor nem parâmetros arbitrários.
- Sem JavaScript. `Content-Security-Policy: default-src 'none'; style-src 'sha256-…'; img-src 'self'; base-uri 'none'; form-action 'none'; frame-ancestors 'none'` (o estilo inline é autorizado somente pelo hash; `img-src 'self'` permite o ícone do próprio site).
- `Content-Type: text/html; charset=utf-8`. Não há `Vary: Accept`, porque as respostas são `no-store`.

## 9. Interface profissional

A página `/profissional` (BFF-01.5) é um Server Component que fornece o conteúdo institucional estático da entrada (aviso de protótipo acadêmico e indicação de uso restrito, UI-UX-02-D) a Client Components pequenos: `AreaProfissional` (sessão, login, logout e a estrutura da página por estado), `SidebarProfissional` (marca, navegação profissional, indicação de sessão ativa e "Encerrar sessão", UI-UX-02-A), `ListaOcorrencias` (total, atualização, cards, paginação e seleção), `StatusOcorrencia` (rótulo textual do status), `DetalheOcorrencia` (detalhe, envio e reconciliação, REG-01.5-C) e `AvaliarOcorrenciaForm` (campo, revisão e confirmação, REG-01.5-C). Sem sessão autenticada (verificando, não autenticado, indeterminado e encerrando), `AreaProfissional` apresenta a entrada profissional descrita abaixo; com sessão autenticada, `AreaProfissional` apresenta o portal da central (UI-UX-02): barra lateral e conteúdo principal com o título "Central de Regulação", uma nota acadêmica compacta, o total conhecido e "Atualizar lista", e os painéis adjacentes de listagem e detalhe. A região de avisos da sessão e o elemento `main` mantêm a mesma posição nos dois arranjos. O módulo `cliente-bff.ts` interpreta as respostas dos endpoints, sem React. Os tipos `ResumoOcorrenciaProfissional` e `PaginaOcorrenciasProfissional` foram extraídos para `lib/ocorrencias/tipos.ts` (sem `server-only`); toda a validação de resposta continua no BFF. Não há middleware de autenticação, biblioteca de estado, persistência local nem polling.

### Entrada profissional (UI-UX-02-D)

A entrada sem sessão autenticada usa uma composição dividida: à esquerda (58% da largura em telas a partir de 56,25 rem), uma fotografia autoral de ambulâncias (`public/ambulancia-entrada-profissional.webp`, 1024 × 683 px, fornecida e autorizada pelo autor do projeto, incorporada sem alterações) com duas camadas de ondas vermelhas decorativas (SVG local) na base; à direita, o painel de acesso, com uma onda vermelha de duas camadas junto à marca. A fotografia é decorativa (`next/image` com `fill`, `sizes` e `alt=""`, em contêiner `aria-hidden`). Em telas a partir de 56,25 rem, ela ocupa um quadro com 90% da altura do painel, com recorte por `object-fit: cover`, `object-position` ajustado por ponto de quebra e transição em máscara na borda inferior; a faixa restante é preenchida por um degradê opaco, por um véu avermelhado e pelas ondas. Essa escala moderada evita a ampliação excessiva da fotografia 3:2 em um painel predominantemente vertical e preserva a fachada, o portão e as duas ambulâncias quando o espaço permite. Abaixo de 56,25 rem, a fotografia preenche integralmente a faixa superior. Ela só é carregada nos estados não autenticado e indeterminado: durante a verificação inicial e o encerramento, a mesma área apresenta somente o degradê opaco, o véu avermelhado e as ondas, sem deslocamento de layout, e o HTML inicial não referencia a imagem. A fotografia contém veículos reais do SAMU apenas como ilustração; não indica parceria, autorização institucional, homologação nem operação real do sistema.

O painel apresenta a marca do portal (ícone `/icons/icon-192.png`, filete vermelho, "Apoio Pré-Hospitalar" e "Portal da Central", no cabeçalho da página), o título único `h1` "Acesso profissional", a orientação "Acesse o portal da central de regulação.", um cartão de acesso com a região de avisos da sessão e o conteúdo do estado, o link "Voltar à área pública" (navegação "Área pública"), o aviso de protótipo acadêmico (`role="note"`, com os quatro significados: protótipo acadêmico; sem integração operacional com o SAMU e sem homologação com o provedor de identidade institucional; somente dados sintéticos; proibição de uso em atendimentos reais) e a indicação "Uso restrito a profissionais autorizados.". No estado não autenticado, o cartão explica "Você será redirecionado ao provedor de identidade para autenticação." e oferece o botão "Acessar o sistema" ("Preparando o acesso…" e "Redirecionando…" durante a operação). Não há campos de e-mail, usuário, senha, código TOTP, recuperação de senha nem ajuda: as credenciais continuam exclusivamente no provedor de identidade, e o formulário é o mesmo formulário nativo descrito em "Login por navegação nativa", com um único campo oculto `csrfToken` inicialmente vazio. Nos estados de verificação e encerramento, o cartão apresenta um `h2` com indicador de carregamento e `aria-busy`; no indeterminado, o `h2` "Estado da sessão indeterminado" e "Verificar novamente".

Os estilos da entrada ficam isolados em `entrada-profissional.module.css`, com tokens próprios (vermelho `#c00715`, grafite e superfícies claras) e adaptação ao tema escuro por `prefers-color-scheme`; a composição autenticada e a PWA pública não foram alteradas. Abaixo de 56,25 rem, a composição é empilhada: uma faixa fotográfica compacta (de 7 a 20 rem de altura), a marca e o painel, com margens laterais de 1 rem; em 320 × 568 px, no estado não autenticado sem avisos, "Acessar o sistema" fica na primeira dobra sem ocultar avisos nem reduzir fontes de forma artificial, e a página rola verticalmente quando necessário. Controles têm ao menos 48 px de altura, contorno de foco de 3 px e contraste textual superior a 4,5:1 nos temas claro e escuro.

### Estados de sessão

| Resultado de `GET /auth/sessao` | Estado apresentado |
| --- | --- |
| `200 {"autenticado": true}` | Portal da central (barra lateral com "Encerrar sessão", cabeçalho e listagem) |
| `401` | Não autenticado, com o formulário nativo de login ("Acessar o sistema") |
| `5xx`, falha de rede, tempo esgotado ou JSON incompatível | Indeterminado: não afirma que a sessão foi encerrada e oferece "Verificar novamente" |

A sessão é revalidada ao recuperar foco ou visibilidade (eventos `focus`, `visibilitychange` e `pageshow` restaurado do cache), sem requisições duplicadas: uma verificação em andamento, ou um login ou logout em andamento, impede outra. Na revalidação, somente resultados definitivos alteram o estado (`401` oculta os dados; `200` apresenta a área autenticada); falhas de comunicação mantêm o estado atual.

Como `GET /auth/sessao` responde apenas `{"autenticado":true}`, uma nova confirmação não comprova que a sessão é a mesma (outra aba pode ter encerrado a sessão e autenticado outro usuário). Por isso, a revalidação de uma área já autenticada avança a geração **antes** da consulta: a listagem, o detalhe, as observações em edição e a capacidade de avaliar são desmontados, suas requisições são abortadas e respostas tardias são descartadas; enquanto a verificação está pendente, nenhum conteúdo profissional é apresentado (sem total, sem "Atualizar lista" e sem cards; somente a navegação e "Encerrar sessão" permanecem disponíveis) e o foco que estava nesse conteúdo vai ao título "Central de Regulação", que permanece montado durante a suspensão e a retomada. Com `200` ou falha de comunicação, a área continua apresentada como autenticada e a listagem é consultada novamente desde a primeira página; com `401`, a área não autenticada é apresentada. Se um `POST` de avaliação estava em andamento, seu resultado não é usado nem repetido, e um aviso informa que o resultado não foi confirmado e que a avaliação pode ter sido registrada (o aborto local não cancela a transação na API); esse aviso só é emitido depois de o `POST` ter sido efetivamente iniciado (marcador acionado imediatamente antes do `fetch`), e não durante a preparação local do envio. Se a revalidação interrompe uma reconciliação ainda não esclarecida (consulta de verificação pendente ou concluída sem esclarecer), um aviso genérico informa que o resultado da tentativa não foi esclarecido, sem afirmar sucesso nem rollback; o rascunho, o detalhe e os dados da geração anterior não são preservados, nada é repetido e uma nova avaliação exige consulta, edição, revisão e confirmação. Fechar o detalhe antes da revalidação encerra esse contexto por ação do usuário e não gera o aviso. **Trade-off:** a retomada legítima da mesma sessão também descarta o detalhe aberto, o rascunho e a página atual da listagem.

**Vínculo da avaliação com a sessão de origem (REG-01.5-C-FIX-01B).** A revalidação depende de eventos; sem eles, outra aba pode substituir o cookie (encerrar A e autenticar B) enquanto observações preparadas sob A aguardam confirmação. Para que essas observações não sejam encaminhadas silenciosamente com B, cada geração autenticada obtém o token CSRF da sessão (`GET /auth/csrf`) **antes** da primeira consulta da listagem e o mantém somente em memória, associado à geração (nunca em armazenamento do navegador, URL, DOM ou logs). Enquanto essa aquisição está pendente, nada é consultado nem editável ("Preparando a sessão…"); se ela falhar (rede, `409 LOGIN_EM_ANDAMENTO`, `503` ou resposta incompatível), nenhuma ocorrência é consultada e a área oferece apenas "Tentar novamente", que repete a aquisição antes de qualquer consulta. O `POST` de avaliação usa **exclusivamente** esse token: nenhum CSRF é obtido na confirmação, e uma troca do cookie para outra sessão não atualiza o vínculo. Como o BFF compara o token com o da sessão do cookie, a requisição é recusada com `403 CSRF_INVALIDO` antes de renovar tokens ou acessar a API; a interface informa que a avaliação não foi registrada e que a sessão pode ter sido alterada, sem retry nem obtenção de outro token. Revalidação, logout e desmontagem descartam o vínculo junto com a listagem (`key` por geração); a nova geração estabelece o próprio vínculo, e respostas tardias da aquisição anterior são descartadas. A renovação do access token preserva o CSRF da sessão. **Limites:** uma troca de sessão ocorrida **antes** da aquisição (entre `GET /auth/sessao` e `GET /auth/csrf`) vincula a geração à sessão nova, pois o contrato de `/auth/sessao` não distingue sessões; nesse caso, porém, todo o conteúdo profissional apresentado é consultado depois do vínculo. Uma substituição por **nova** sessão do mesmo usuário também é recusada (o token pertence à sessão, não à pessoa), exigindo recarregar a página. A proteção foi verificada com os handlers reais do BFF em testes automatizados (jsdom); a troca real de cookies entre abas de um navegador não foi ensaiada.

### Login por navegação nativa

Ao acionar "Acessar o sistema" (clique, Enter ou Espaço): `GET /auth/csrf` (token mantido somente em memória) → `GET /auth/sessao` (com sessão vigente, apresenta a área autenticada e não inicia login) → preenchimento do campo oculto `csrfToken` → `HTMLFormElement.submit()` de um formulário `POST` `application/x-www-form-urlencoded` para `/api/profissional/auth/login`. O navegador envia `Origin` e cookies e segue o `303` ao provedor; nada disso é definido manualmente, e o POST de login não usa `fetch`. Acionamentos repetidos são ignorados. `409 LOGIN_EM_ANDAMENTO`, falhas ao obter o CSRF e sessão indeterminada são informados sem submeter. O BFF continua responsável por validar a sessão e recusar login duplicado (`409 SESSAO_JA_AUTENTICADA`).

### Listagem e paginação

- Usa somente `GET /api/profissional/ocorrencias?page=<n>&size=20`. Exibe somente `id`, `status` (rótulo textual "Recebida" ou "Avaliada", com pictograma, nunca apenas por cor) e `registradaEm` em horário de Brasília (`20/10/2026, 12:00:00 (Brasília)`, para o instante `2026-10-20T15:00:00Z`), preservando o ISO original em `<time datetime>`. Campos extras são descartados no cliente.
- **Apresentação de horários (REG-06).** Os contratos continuam transportando instantes absolutos (ISO-8601, com `Z` ou deslocamento), e a API e a persistência (`TIMESTAMPTZ`) não são alteradas. A conversão é responsabilidade exclusiva do frontend: o formatador único `formatar-instante.ts` usa `Intl.DateTimeFormat` com `pt-BR` e o fuso IANA explícito `America/Sao_Paulo`, sem depender do fuso do navegador ou do servidor, e é reutilizado pela listagem (`<time>`), pelo detalhe (`<time>`) e pela confirmação da avaliação. Os rótulos indicam "horário de Brasília". Um valor que não seja instante ISO-8601 com fuso e dia de calendário válidos é apresentado como "Horário inválido", nunca como data.
- Lista semântica (`ul`/`li`) de cards compactos, nomeada "Ocorrências da página N de M"; cada card tem um único botão nativo cujo nome acessível começa pela abreviação visível do identificador e inclui o UUID integral, por exemplo "`8ac13e3e…c0d1` ver detalhe da ocorrência `<id>`" (rótulo visível contido no nome; UUIDs com a mesma abreviação permanecem distinguíveis pelo valor integral, também apresentado no detalhe). A área clicável cobre o card, sem controles aninhados. A ordem recebida é preservada, sem busca, filtros ou ordenação no cliente, e os cards não consultam o detalhe de cada ocorrência.
- O cabeçalho apresenta o total informado pela consulta (`totalElementos`, por exemplo "12 ocorrências"), somente enquanto há uma página válida da geração vigente, e o único comando "Atualizar lista", que consulta novamente a página atual.
- Página inicial `0`, tamanho fixo `20`, numeração apresentada a partir de 1 ("Página N de M") e controles Anterior e Próxima. Próxima respeita `totalPaginas` e o limite de deslocamento da API (`page * 20 <= 2147483647`). O nome da lista e o resumo anunciado descrevem sempre a página efetivamente exibida.
- Conjunto vazio (`totalElementos = 0`): "Nenhuma ocorrência registrada." Página vazia além do total: mensagem própria com "Ir para a última página". Falhas nunca são apresentadas como listagem vazia.
- O cliente confere que a página recebida corresponde à solicitada, com `size` 20, totais inteiros não negativos, no máximo 20 itens, UUID e `status` `RECEBIDA` ou `AVALIADA`; caso contrário, apresenta "resposta incompatível".

| Resposta da listagem | Comportamento |
| --- | --- |
| `400` | Página inválida, com "Voltar à primeira página" |
| `401` | Oculta os dados e apresenta a área não autenticada |
| `403` | Sem permissão; a sessão é mantida |
| `500` / `502` / `503` / `504` | Falha interna / comunicação ou resposta inválida / indisponibilidade / tempo esgotado; a sessão é mantida |
| `503 PROVEDOR_INDISPONIVEL` | Consulta `GET /auth/sessao` uma única vez: `401` oculta os dados; `200` informa que a sessão continua ativa; falha informa que a sessão não pôde ser confirmada |
| Falha de rede, JSON incompatível, tempo esgotado no cliente (20 s) | Mensagem específica; a sessão é mantida |

### Logout local

"Encerrar sessão" bloqueia novos cliques, avança a geração local, cancela as consultas pendentes e oculta os resultados imediatamente; em seguida, obtém o CSRF da sessão (`GET /auth/csrf`) e envia `POST /auth/logout` sem corpo com `X-CSRF-Token`. O corpo de `204` não é lido.

| Resultado | Comportamento |
| --- | --- |
| `204` | Logout local confirmado; permanece em `/profissional` e informa que a sessão no provedor de identidade pode continuar ativa |
| `401` | Área não autenticada ("a sessão já não estava ativa") |
| `403` | Consulta a sessão e, se ativa, restaura a área autenticada permitindo nova tentativa |
| `500`, `503`, rede, tempo esgotado ou falha ao obter o CSRF | Não declara o logout concluído; consulta a sessão e informa o estado observado |
| Falha da reconciliação | Estado indeterminado |

O POST nunca é repetido automaticamente, cookies `HttpOnly` não são manipulados e o encerramento da sessão SSO do Keycloak não é prometido. Após mudanças de estado provocadas pelo usuário, o foco vai ao título do novo estado; quando a entrada não autenticada é confirmada (logout concluído ou sessão ausente), o foco vai ao título "Acesso profissional".

### Respostas obsoletas

- Cada consulta tem um identificador de requisição e um `AbortController`; a área mantém uma geração de sessão, avançada no logout e quando a sessão deixa de estar ativa. Resultados só alteram o estado se a requisição ainda for a vigente, se o sinal não tiver sido abortado e se a geração não tiver mudado. Na listagem, o resultado é aplicado em um único ponto, protegido, depois de `try/catch`; na área, cada continuação após `await` confere a geração e o sinal antes de alterar o estado, e o `finally` só libera a operação que ele próprio iniciou.
- A espera é feita em corrida com o sinal de aborto, de modo que a substituição, a desmontagem e o tempo limite não dependem de o `fetch` respeitar o aborto. Abortar o `fetch` **não** garante cancelamento no servidor: uma consulta já autorizada pode terminar no BFF, mas seu resultado é descartado na interface.
- A desmontagem aborta as operações pendentes. A listagem pertence à geração em que foi montada (`key`), então dados de uma geração anterior não são restaurados após o logout. A geração entregue à listagem é sempre a vigente: o cleanup dos efeitos (inclusive a desmontagem e remontagem simuladas do `StrictMode`) avança a geração e a propaga ao estado que alimenta a listagem, de modo que um `401` vigente é processado e um `401` de geração anterior é descartado.

### Detalhe e avaliação manual (REG-01.5-C)

Cada card da listagem tem o botão "`<abreviação>` ver detalhe da ocorrência `<id>`"; o card selecionado recebe destaque visual (fundo e contorno vermelhos suaves), `aria-current` e o nome "`<abreviação>` detalhe aberto da ocorrência `<id>`". Em telas a partir de 64 rem, o detalhe é apresentado no painel à direita da listagem, alinhado ao topo; sem seleção, o painel mostra apenas "Selecione uma ocorrência." e nada é consultado. Abaixo de 64 rem, a listagem e o detalhe ocupam a largura integral alternadamente (a listagem fica oculta, inclusive para o teclado, enquanto há seleção) e "Fechar detalhe" retorna à listagem. Tudo ocorre na mesma página e na mesma árvore de componentes, sem modal nem nova rota, e consome somente `GET /api/profissional/ocorrencias/{id}` e `POST /api/profissional/ocorrencias/{id}/avaliacao`. A página atual da listagem é preservada. Não há polling nem persistência local de ocorrências ou observações (nada em `localStorage`, `sessionStorage` ou cookies).

- **Detalhe.** Exibe somente os campos do contrato, nesta ordem: identificação (UUID integral selecionável) e status, instante em horário de Brasília, "Relato do cidadão" (descrição integral, com quebras de linha), "Contato" (telefone) e "Local da ocorrência" (endereço informado, latitude e longitude), em cards com pictogramas, como texto React (nunca HTML interpretado), preservando coordenadas `0` e apresentando `null` como "Não informada/Não informado". `AVALIADA` é apresentada como avaliação manual registrada, sem significado clínico, de prioridade ou de despacho. Há carregamento, erro por origem (`403`, `404`, `5xx`, rede, tempo esgotado, resposta incompatível, com "Tentar novamente"), `401` (oculta os dados e solicita autenticação) e `503 PROVEDOR_INDISPONIVEL` (consulta a sessão uma vez). O detalhe pode ser fechado (o foco volta ao botão da linha; se a listagem estiver sendo atualizada ou paginada no momento do fechamento, o foco vai ao título da listagem, destino estável que não desaparece com a resposta) ou trocado; enquanto o `POST` está em andamento, fechar e trocar ficam bloqueados.
- **Capacidade.** O formulário só existe quando o detalhe devolve `podeAvaliar === true` (ausente ou diferente de `true` equivale a falso). A interface não decodifica tokens nem calcula papéis; `CENTRAL` consulta sem receber a ação. `podeAvaliar` não é autorização: a API decide, e um `403 ACESSO_NEGADO` remove a capacidade localmente, mesmo que a releitura ainda indique `true`.
- **Formulário.** Etapas edição → revisão → confirmação. A etapa de edição ("Avaliação do regulador") fica no próprio painel de detalhe, logo após as informações da ocorrência; o campo "Observações" tem rótulo, orientação curta e erro associados (`aria-describedby`, `aria-invalid`), sem `maxLength`. O texto é mantido e enviado **exatamente** como digitado, sem `trim` nem normalização; a única verificação local é texto vazio (`""`). A orientação descreve as regras reais da API (remoção de espaços das bordas, até 4.000 pontos de código Unicode, rejeição de vazio, apenas espaços e caracteres não permitidos); a validação semântica continua na API, e seus `422` (`OBRIGATORIO`, `TAMANHO_EXCEDIDO`, `FORMATO_INVALIDO`) são exibidos junto ao campo, com retorno à edição e foco no campo. A revisão é um card no lugar da edição (sem modal): identifica a ocorrência pelo UUID integral, exibe o texto integral, avisa que uma avaliação registrada não pode ser sobrescrita e oferece "Voltar à edição" (o rascunho é preservado) e "Confirmar avaliação", a única ação que envia.
- **Envio.** Um único `POST` com `Content-Type: application/json`, `X-CSRF-Token` com o token vinculado à geração (sem nova obtenção na confirmação; veja o vínculo com a sessão de origem acima) e corpo `{"observacoes": "..."}` (sem autoria, status, papel ou outros campos; `Origin` e cookies são do navegador). Uma trava síncrona (`useRef`) impede `POST` simultâneo por duplo clique ou submissões repetidas, além do estado visual (controles desabilitados, "Enviando avaliação…"). Não há retry automático. A confirmação só é aceita para `200` com `id` igual, `status` `AVALIADA` e `avaliadaEm` presente; não há atualização otimista.
- **Sucesso.** O detalhe e o card da listagem passam a `AVALIADA`, a edição é encerrada, o comprovante ("Avaliação registrada", com o instante `avaliadaEm` retornado e a ação "Voltar às ocorrências", que usa o mesmo fechamento do detalhe) recebe o foco e o detalhe e a página atual são relidos. Um conjunto local de ocorrências observadas como `AVALIADA` (o estado é irreversível) impede que uma releitura obsoleta restaure `RECEBIDA`. Se a releitura do detalhe falhar, a confirmação é preservada e a falha da atualização é informada.
- **Falhas determinísticas.** `400`/`415`: requisição inválida; `401 SESSAO_AUSENTE`: oculta os dados e solicita autenticação; `401 AUTENTICACAO_REJEITADA`: revalida a sessão (`401` oculta os dados; caso contrário informa que a avaliação não foi registrada e que a sessão não pôde ser confirmada); `401` sem `codigo` contratual (HTML, corpo vazio ou malformado, código ausente, inválido ou desconhecido) **não** é determinístico: é tratado como resultado indeterminado (sem afirmar registro nem rollback, sem repetir o `POST` e sem exibir o corpo recebido) e segue para a reconciliação abaixo; `403 CSRF_INVALIDO`: rejeição de segurança sem afirmar avaliação, informando que a sessão pode ter sido alterada e orientando recarregar a página (nenhum outro token é obtido); `403 ACESSO_NEGADO`: remove a capacidade e relê o detalhe; `404`: ocorrência não encontrada; `413`: observações acima do tamanho; `500`/`503` sem `avaliacaoIncerta` (`ERRO_INTERNO`, `SERVICO_NAO_CONFIGURADO`, `PROVEDOR_INDISPONIVEL`): falha **antes** do envio, com a avaliação não registrada.
- **Reconciliação.** Após `409 OCORRENCIA_JA_AVALIADA` ou qualquer resultado indeterminado (`avaliacaoIncerta: true`, falha de rede, tempo esgotado no cliente, `200` incompatível ou resposta fora do contrato), a interface **não repete o `POST`** e consulta o detalhe:

| Consulta de verificação | Apresentação |
| --- | --- |
| `AVALIADA` | Informa que a ocorrência está avaliada; não afirma que as observações da tentativa foram as persistidas, nem atribui autoria ou sucesso. Em `409`, informa que nenhuma avaliação foi sobrescrita. O formulário desaparece. |
| `RECEBIDA` | Informa apenas que a ocorrência ainda aparece recebida, sem afirmar que a tentativa falhou ou foi revertida. O formulário volta à edição com o texto preservado; uma nova tentativa exige nova revisão e nova confirmação, com aviso da incerteza anterior. |
| Falha | Mantém a incerteza ("pode ter sido registrada"), bloqueia nova revisão e oferece apenas "Consultar novamente", que repete somente a consulta de verificação (`GET`). |

- **Sessão e concorrência.** O detalhe pertence à geração da listagem: logout ou sessão encerrada o desmontam, abortando consulta, envio e reconciliação, e o estado (texto digitado inclusive) é descartado. Abortar o `fetch` não cancela a transação no servidor: o resultado de um `POST` já enviado é descartado na interface, e o estado real é visto na próxima consulta. Cada detalhe tem seu próprio controle de requisições (`key` por ocorrência), de modo que respostas de outra ocorrência não alteram a selecionada.
- **Acessibilidade.** O foco vai ao título do detalhe ao abrir, ao título da revisão, ao campo em erro de validação e ao aviso (`tabIndex=-1`, região `role="status"`) após erros e confirmações; indicadores de carregamento e envio em regiões `aria-live`; controles `disabled` durante o envio; o botão de confirmação fica abaixo do texto e do aviso da revisão (posição distinta do botão "Revisar avaliação") e ignora cliques de contagem maior que 1. As cores usam as variáveis dos temas claro e escuro existentes e o layout cabe em 320 px.

### Acessibilidade e responsividade

Um único `main` e um único `h1` por estado ("Acesso profissional" na entrada; "Central de Regulação" no portal), hierarquia `h1` → `h2` ("Ocorrências", "Sessão profissional ativa") → `h3` (detalhe) → `h4` (avaliação e revisão), navegação nomeada "Navegação profissional" com o item "Ocorrências" em `aria-current="page"` e o link "Área pública", regiões `role="status"` (polite) para estados e avisos e `role="alert"` para erros da listagem, `aria-busy` nos carregamentos, botões nativos com nomes acessíveis (`aria-disabled` durante operações, preservando o foco), `:focus-visible` com contorno de 3 px, pictogramas decorativos (`aria-hidden`) e avisos com título textual (por exemplo, "Resultado incerto", "Ocorrência já avaliada"), além da cor. A identidade do portal (vermelho `#c00715`, superfícies brancas e fundo cinza claro) usa tokens locais do módulo profissional, com adaptação ao tema escuro por `prefers-color-scheme`; a entrada sem sessão usa tokens próprios (UI-UX-02-D) e a PWA pública mantém seus estilos. O layout é fluido, com pontos de quebra em 80, 64, 48 e 30 rem: abaixo de 64 rem, a barra lateral vira uma barra compacta com navegação expansível ("Menu profissional", `aria-expanded`, fechamento por Escape e conteúdo oculto ao teclado quando recolhido). A mudança de largura preserva a instância do formulário e não inicia chamadas funcionais às APIs profissionais (o prefetch público do Next.js para o link da área pública pode ocorrer); quando a passagem para menos de 64 rem oculta o controle que tinha o foco, o foco vai a um destino visível (link ou "Encerrar sessão" do menu recolhido → alternador "Menu profissional"; card da listagem oculta pelo detalhe aberto → título do detalhe); na passagem para 64 rem ou mais, o alternador "Menu profissional" focado, que deixa de ser exibido, entrega o foco ao link "Ocorrências" da barra lateral, e o foco que já havia deixado o alternador não é capturado; controles que continuam visíveis, como o campo de observações e a revisão, mantêm o foco. O carregamento usa indicador animado que respeita `prefers-reduced-motion`.

## 10. Testes e ordem de execução

Executar dentro de `frontend/`:

```bash
npm run test       # testes unitários e de handlers (não exigem build)
npm run lint
npm run typecheck
npm run test:http  # gera o build de produção e executa a suíte HTTP obrigatória
```

- `npm run test` exclui `tests/http/**`; os testes unitários continuam independentes do build.
- `npm run test:http` executa `next build` e, em seguida, `vitest run --config vitest.http.config.mts`. A suíte **falha** (não é ignorada) quando `.next/BUILD_ID` não existe ou é anterior a qualquer arquivo de `src/`, `public/`, `next.config.ts`, `package.json`, `package-lock.json` ou `tsconfig.json`.
- A suíte HTTP inicia `next start` isolado em `127.0.0.1` e porta aleatória, e o encerra ao final.
- `tests/http/consulta-ocorrencias-concorrencia.test.ts` prova o single-flight na **composição real de produção** do Next.js: login completo (CSRF, PKCE, callback) contra um provedor OIDC sintético em **HTTPS local** (certificado autoassinado gerado com `openssl` em diretório temporário e confiado pelo processo Next via `NODE_EXTRA_CA_CERTS`, sem desabilitar a verificação TLS), API sintética em loopback, access token com prazo curto e duas requisições HTTP simultâneas. O provedor retém a resposta do refresh até a segunda requisição ter sido enviada e o servidor ter atendido uma requisição posterior. Como o token renovado também vence em menos de 30 segundos, qualquer requisição que não compartilhe a renovação em andamento dispararia um segundo refresh; a asserção de **exatamente um** refresh, com as duas consultas usando o token renovado, só é satisfeita pelo compartilhamento. O provedor rejeita a reutilização de refresh tokens (rotação de uso único). A verificação por mutação (remoção temporária do single-flight) fez a prova falhar com `[200, 401]`.
- `tests/http/autenticacao-logout.test.ts` (BFF-01.4) usa a mesma composição real: login completo, `GET /csrf` autenticado, `POST /logout` com `204` e cookies expirados aplicados por um cliente de teste com cookie jar, `401` em `/auth/sessao` e `/ocorrencias` inclusive com o cookie antigo reapresentado, `405` para `GET`/`HEAD`, `403` sem `Origin`, com `Origin` divergente e com CSRF inválido, logout durante refresh retido no provedor, callback retido na troca do código e cancelado pelo logout, nova autenticação após o logout, `POST` público antes e depois do logout e ausência de tokens, segredo e `sub` em todas as respostas observadas.
- Testes unitários da BFF-01.4: `tests/autenticacao-logout.test.ts` (contrato, `Origin`, CSRF, falhas, `GET /csrf` autenticado), `tests/autenticacao-transacao-cancelavel.test.ts` (reivindicação, cancelamento e corridas do callback com barreiras determinísticas) e `tests/autenticacao-logout-concorrencia.test.ts` (logout concorrente com descoberta, refresh, rotação, publicação e consultas).
- Verificação por mutação (BFF-01.4, revertida após a execução): remover a verificação final antes da publicação, a verificação após a descoberta, a liberação do registro, o cancelamento no logout, a exclusividade da reivindicação, a validação de `Origin` ou a prioridade da sessão em `GET /csrf` fez falhar testes específicos; na suíte HTTP, remover a verificação final fez falhar o teste do callback retido.
- Resultado da execução da BFF-01.4: `npm run test` com 26 arquivos e **933** testes aprovados; `npm run test:http` (com `next build`) com 3 arquivos e **18** testes aprovados; `lint` e `typecheck` sem erros; nenhum teste ignorado. Resultados anteriores (846 unitários e 8 HTTP) correspondem ao final da BFF-01.3.
- Resultado da execução da BFF-01.4-R1: `npm run test` com 28 arquivos e **950** testes aprovados; `npm run test:http` (com `next build`) com 3 arquivos e **21** testes aprovados; `lint` e `typecheck` sem erros; nenhum teste ignorado.
- Testes da BFF-01.4-R1: `tests/autenticacao-resposta-tardia.test.ts` (refresh tardio com sucesso, `invalid_grant` e falha indeterminada; `401` tardio da API; expiração preservada na entrada), `tests/autenticacao-login-sessao-vigente.test.ts` (`409` com contexto válido por cabeçalho e formulário, contexto inválido, `Origin` divergente, sessão expirada, forjada, malformada e duplicada, sessão criada durante a descoberta, novo login após logout) e três cenários acrescentados a `tests/http/autenticacao-logout.test.ts` (refresh tardio e `401` tardio da API com o mesmo cookie jar aplicando os `Set-Cookie` na ordem de chegada, e `409` com contexto pré-login instalado tardiamente). As asserções da BFF-01.3/01.4 que exigiam cookie expirado nas respostas assíncronas foram ajustadas ao novo contrato, mantendo a verificação de que a sessão é invalidada no servidor e de que a requisição seguinte expira o cookie.
- Verificação por mutação (BFF-01.4-R1, revertida após a execução): restaurar a expiração do cookie nas respostas assíncronas e remover a verificação de sessão vigente no `POST /login` fez falhar os três cenários HTTP acrescentados (e os testes unitários correspondentes).
- Requisitos locais da suíte HTTP: Node.js, `openssl` no `PATH` e portas livres em loopback. Não usa Keycloak, serviços externos nem credenciais reais.
- Testes da REG-01.5-A: `tests/detalhe-ocorrencia-profissional.test.ts` (sessão ausente, forjada, duplicada, expirada e invalidada; identificadores válidos e inválidos sem renovação nem consulta; projeção fiel, coordenadas zero, campos opcionais e descrição histórica; `podeAvaliar` com `REGULADOR`, `CENTRAL`, `AVALIADA`, namespaces errados e claims malformadas; token renovado; erros, redirecionamento, truncamento, timeout, limite e contrato da API; renovação concorrente com a listagem; logout e substituição de sessão durante a consulta), `tests/detalhe-ocorrencia-rota.test.ts` (métodos exportados, `HEAD`/`OPTIONS` sem efeitos, composição de produção com um único renovador compartilhado) e `tests/http/detalhe-ocorrencia-profissional.test.ts` (composição real com provedor OIDC HTTPS sintético emitindo access tokens JWT com papéis: detalhe com `REGULADOR` e `CENTRAL`, `404`, identificadores codificados, métodos não previstos, renovação única compartilhada entre detalhe e listagem, logout durante a renovação e ausência de tokens, segredo, `sub` e claims nas respostas). A fixture `provedor-oidc-https.ts` ganhou `definirPapeisAccessToken`; sem chamá-la, os access tokens continuam opacos. `tests/autenticacao-rotas.test.ts` passou a incluir a nova rota.
- Verificação por mutação (REG-01.5-A, revertida após a execução): criar um renovador separado para o detalhe fez falhar o teste de composição e, na suíte HTTP, a renovação concorrente com a listagem (`[200, 401]`, por reutilização do refresh token); remover a exigência de `RECEBIDA`, a exigência de roles textuais, a conferência do `id` solicitado, a validação do UUID, a exigência de coordenadas ou endereço, a conferência do código no `404`, a invalidação no `401`, a expiração do cookie na entrada, ou usar o token anterior à renovação no cálculo de `podeAvaliar`, seguir redirecionamentos ou encaminhar o cookie fez falhar testes específicos.
- Testes da REG-01.5-B: `tests/avaliacao-ocorrencia-profissional.test.ts` (configuração; `Origin` ausente, `null`, divergente e variantes; sessão ausente, forjada, duplicada, expirada e encerrada; CSRF ausente, vazio, incorreto, de outra sessão, do contexto pré-login e fora do cabeçalho; identificadores inválidos; `415`, `413`, `400` estrutural, propriedades de autoria/papel/estado, `422` local; preservação de Unicode, whitespace, NFD, suplementares, NUL e surrogates escapados; 4000/4001 pontos de código; projeção da confirmação e respostas `200` incompatíveis; `401`, `403`, `404`, `409`, `422`, `500`, `503`, status inesperados, redirecionamento, conexão encerrada, timeout, truncamento, limite e UTF-8 inválido; falhas internas antes e depois do envio; renovação; concorrência com detalhe e listagem, logout durante a renovação, sessão encerrada antes do envio, respostas tardias e ausência de retry), `tests/avaliacao-ocorrencia-rota.test.ts` (métodos exportados, `405` sem efeitos, `503`/`403`/`401` pela rota e composição de produção com um único renovador para listagem, detalhe e avaliação) e `tests/http/avaliacao-ocorrencia-profissional.test.ts` (composição real do Next.js com provedor OIDC HTTPS e API sintéticos: confirmação, `409`, `Origin`/CSRF/sessão, payloads rejeitados sem renovação nem envio, Unicode e limite de 4000 pontos de código, `404`, `403`, `401`, resultados incertos com exatamente um `POST`, métodos rejeitados, renovação única compartilhada com detalhe e listagem, logout durante a renovação e ausência de tokens, segredo, `sub` e claims nas respostas). `tests/autenticacao-rotas.test.ts` passou a incluir a nova rota, e o caso "subrota" de `tests/http/detalhe-ocorrencia-profissional.test.ts` passou a esperar `405` (antes `404`), mantendo a verificação de que nada chega à API.
- Verificação por mutação (REG-01.5-B, revertida após a execução): remover a reconfirmação da sessão antes do envio, a validação de `Origin`, a validação do token CSRF, a rejeição de propriedades adicionais, a conferência do `id` da confirmação, a exigência de instante UTC, a exigência de `AVALIADA`, a indicação `avaliacaoIncerta`, a invalidação no `401` da API ou o `422` local; seguir redirecionamentos; encaminhar o cookie; repetir o `POST` em `5xx`; ou criar um renovador separado para a avaliação fez falhar testes específicos.
- Testes da REG-01.5-C: `tests/cliente-bff-profissional.test.ts` (acrescentadas `consultarDetalhe` e `avaliarOcorrencia`: rota, método e cabeçalhos, corpo exclusivo `observacoes` sem normalização, projeção do detalhe com coordenadas zero e campos extras descartados, `podeAvaliar` somente quando `true`, `200` incompatível, cada status e código dos contratos, resultado incerto por rede, tempo esgotado e aborto, sem repetição do `POST`), `tests/avaliar-ocorrencia-form.test.tsx` (rótulo e orientação associados, ausência de `maxLength`, texto vazio, revisão sem normalização, voltar à edição, confirmação única, clique duplo, erro de campo, controles bloqueados, aviso de incerteza e ausência de armazenamento) e `tests/detalhe-avaliacao-profissional.test.tsx` (seleção, detalhe abaixo da tabela, campos opcionais, troca de seleção e detalhe fechado com respostas tardias, página preservada, `podeAvaliar` por perfil, erros de consulta, envio com CSRF e payload exclusivo, submissões antes da nova renderização, bloqueio durante o envio, ausência de atualização otimista, `422` por campo, sucesso com releitura obsoleta e falha de releitura, falhas determinísticas, `409`, resultado indeterminado com `AVALIADA`, `RECEBIDA` e falha na reconciliação, sem retry, nova tentativa com nova revisão e confirmação, logout durante consulta, envio e reconciliação, desmontagem e `StrictMode`). A asserção de colunas da tabela em `tests/area-profissional.test.tsx` passou a incluir a coluna "Detalhe".
- Testes da REG-01.5-C-FIX-01B: `tests/avaliacao-sessao-de-origem.test.ts` (componente real em jsdom com `fetch` roteado aos handlers reais de `/auth/sessao`, `/auth/csrf`, listagem, detalhe e avaliação, sobre o mesmo serviço de sessões, e API sintética: troca A → B sem eventos durante a revisão e depois do vínculo, com `403 CSRF_INVALIDO`, nenhum `POST` na API, nenhum sucesso e nova confirmação ainda com o token de A; sessão estável com vínculo anterior à listagem e `Bearer` da própria sessão; renovação do access token preservando o CSRF; `CENTRAL` sem capacidade) e o grupo "vínculo do CSRF com a geração autenticada" em `tests/detalhe-avaliacao-profissional.test.tsx` (aquisição antes da listagem, falhas da aquisição com nova tentativa, resposta tardia da geração anterior, revalidação, logout e remontagem com novo vínculo). Os testes de componentes existentes passaram a programar o CSRF de cada montagem da listagem e a verificar que a confirmação não obtém outro token; em `StrictMode`, a requisição descartada pela remontagem passou a ser a aquisição do vínculo.
- Verificação por mutação (REG-01.5-C, revertida após a execução): remover a trava síncrona do envio, a sobreposição de `AVALIADA` na listagem, o aborto do envio na desmontagem, a normalização monotônica do detalhe, a remoção da capacidade após `403 ACESSO_NEGADO`, a reconciliação após resultado incerto, a guarda de clique duplo ou introduzir `trim()` no payload fez falhar testes específicos. A conferência de requisição vigente na leitura do detalhe é redundante por construção (o cliente já descarta respostas após o aborto) e não foi isolada por teste.
- Resultado da execução da REG-01.5-C: `npm run test` com 38 arquivos e **1700** testes aprovados; `npm run test:http` (com `next build`) com 6 arquivos e **79** testes aprovados; `lint` e `typecheck` sem erros; nenhum teste ignorado. Linha de base antes da etapa: 36 arquivos e 1567 testes unitários; 6 arquivos e 79 testes HTTP. Nenhum teste HTTP foi acrescentado: a interface foi exercitada somente com `fetch` simulado em jsdom, sem navegador real, Keycloak ou PostgreSQL.
- Resultado da execução da REG-01.5-B: `npm run test` com 36 arquivos e **1567** testes aprovados; `npm run test:http` (com `next build`) com 6 arquivos e **79** testes aprovados; `lint` e `typecheck` sem erros; nenhum teste ignorado. Linha de base antes da etapa: 34 arquivos e 1384 testes unitários; 5 arquivos e 51 testes HTTP.
- Resultado da execução da REG-01.5-A: `npm run test` com 34 arquivos e **1384** testes aprovados; `npm run test:http` (com `next build`) com 5 arquivos e **51** testes aprovados; `lint` e `typecheck` sem erros; nenhum teste ignorado. Linha de base antes da etapa: 32 arquivos e 1220 testes unitários.
- Resultado da execução da BFF-01.5: `npm run test` com 32 arquivos e **1206** testes aprovados; `npm run test:http` (com `next build`) com 4 arquivos e **32** testes aprovados; `lint` e `typecheck` sem erros; nenhum teste ignorado.
- Testes da BFF-01.5: `tests/autenticacao-erros-html.test.ts` (negociação de `Accept`, HTML por código de erro, `Set-Cookie` múltiplos, CSP, confidencialidade, JSON legado, invalidação preservada), caso de destino fixo em `tests/autenticacao-callback.test.ts`, `tests/cliente-bff-profissional.test.ts` (interpretação dos endpoints, validação da página, tempo limite e aborto sem cooperação do `fetch`), `tests/pagina-profissional.test.tsx` (estrutura da página e página pública preservada), `tests/area-profissional.test.tsx` (estados de sessão, login nativo, listagem, paginação, erros, revalidação, logout e respostas obsoletas, inclusive em `StrictMode`) e `tests/http/interface-profissional.test.ts` (`GET /profissional`, página inicial e manifesto, login por formulário com callback para `/profissional`, listagem, logout, HTML e JSON dos erros, POST público e ausência de segredos). As asserções de destino do callback em `tests/http/autenticacao-logout.test.ts` e `tests/http/consulta-ocorrencias-concorrencia.test.ts` passaram a exigir `/profissional`.
- Verificação por mutação (BFF-01.5, revertida após a execução): remover a conferência da requisição vigente na listagem, a conferência de geração na verificação de sessão, a corrida com o sinal de aborto, o bloqueio de revalidação duplicada, o aborto na desmontagem, o bloqueio de login duplicado ou o critério de desempate da negociação fez falhar testes específicos. Três proteções são redundantes por construção e não foram isoladas por testes: a conferência de geração no `401` da listagem e o avanço de geração no logout (a desmontagem da listagem já descarta seus resultados) e o bloqueio de clique duplo no Sair (o botão deixa de existir após o primeiro clique).
- **Ensaio em navegador real (BFF-01.5)**, executado com ferramentas já instaladas e **sem** dependências novas: Firefox 159 headless controlado por WebDriver BiDi, com `acceptInsecureCerts=false`; HTTPS local em `https://localhost` por proxy na frente do `next start` de produção; CA temporária confiada somente por um perfil temporário do Firefox (`certutil`) e pelo processo Next (`NODE_EXTRA_CA_CERTS`); provedor OIDC sintético com endpoint de autorização navegável e API sintética com 25 ocorrências fictícias. Nos temas claro e escuro, foram comprovados: formulário nativo (`POST` `application/x-www-form-urlencoded` com `Origin` e `Accept: text/html`, `303`), autorização com PKCE `S256` e `acr_values=2`, callback `303` para `/profissional`, cookie `__Host-aph-sessao` `HttpOnly`, `Secure`, `SameSite=Lax` e `Path=/` (inacessível a `document.cookie`), listagem com três colunas e data UTC, paginação, logout `204` com cookies removidos e foco no título, recarga sem sessão, página HTML de erro do callback sem reflexão de parâmetros e com link funcional, página pública preservada, nenhum token, segredo ou assunto no documento, `localStorage`, `sessionStorage` e IndexedDB vazios, ausência de rolagem horizontal em 320 px e em 640 px (equivalente a 200% de zoom), tabela sem rolagem interna em 320 px, contraste mínimo medido de 6,39:1 (claro) e 8,52:1 (escuro) nos elementos verificados e nenhum erro no console. **Limitação:** as teclas sintetizadas pelo BiDi nesse ambiente não ativam nem um `<button>` nativo isolado e não acionam `:focus-visible`; por isso, a ativação foi feita por clique de ponteiro, e a ordem de foco por `Tab` foi comprovada, mas a ativação por teclado e o contorno de foco **não** foram comprovados em navegador. O ensaio não usa Keycloak e não constitui homologação.

- Testes da SEG-LOGOUT-A: `tests/autenticacao-login.test.ts` (redirecionamento somente com `client_id` e `request_uri`; parâmetros enviados ao PAR, inclusive `prompt=login`, `max_age=0` e `acr_values=2`; autenticação Basic do client sem segredo no corpo; instante de início associado à transação; PAR rejeitado, `401`, `5xx`, sem `request_uri`, com `request_uri` vazio, sem `expires_in`, com `200`, corpo não JSON e falha de rede, sempre `503` sem `Location`, sem cookie, sem transação e sem solicitação comum; ausência de detalhes do provedor; recuperação com o mesmo contexto; provedor sem endpoint PAR), `tests/autenticacao-oidc.test.ts` (descoberta recusada sem endpoint PAR, com endpoint vazio, malformado, em HTTP, em outro host, em outro realm, em realm de prefixo semelhante, com segmentos relativos e com credenciais embutidas), `tests/autenticacao-callback-auth-time.test.ts` (ausente, texto, nulo, booleano, objeto, lista, negativo, sessão SSO anterior, um segundo antes do início, fracionário anterior, mesmo segundo do início com 999 ms de deslocamento, instante entre o início e o callback, limites da tolerância futura, limites do prazo da transação, transação expirada, `acr` insuficiente ou ausente com `auth_time` válido, cancelamento durante a troca do código) e, em `tests/http/autenticacao-logout.test.ts`, PAR indisponível depois do logout local (sem sessão, sem fallback, com recuperação). Os provedores sintéticos (`tests/helpers/provedor-oidc-falso.ts` e `tests/http/helpers/provedor-oidc-https.ts`) passaram a expor o endpoint PAR, a registrar as solicitações e a controlar `auth_time`; o provedor HTTPS rejeita autorização sem `request_uri` válido, como o Keycloak com PAR obrigatório. Testes que liam `state` e `nonce` da URL de redirecionamento passaram a lê-los da solicitação PAR, e os literais de transação passaram a informar `iniciadaEm`.
- Testes da SEG-LOGOUT-A-R1: `tests/autenticacao-oidc.test.ts` (rota canônica do endpoint PAR — recusa de outra rota, rota mais curta ou mais longa, barra final, maiúsculas, query, query vazia, fragmento, separador codificado, segmentos relativos, credenciais embutidas, porta divergente e HTTP; aceitação da rota canônica em issuers com porta padrão, porta explícita, caminho-base e outra origem; validade da resposta PAR obtida pelo `fetch` padrão, com redirecionamento manual), `tests/autenticacao-login.test.ts` (resposta PAR validada pelo provedor de produção: `expires_in` zero, negativo, fracionário, texto numérico, texto com sufixo, nulo, booleano e acima do maior inteiro seguro resultam em `503` sanitizado, sem transação, sem cookie e sem autorização comum, com o contexto preservado para nova tentativa; `3xx` do endpoint PAR não é seguido nem retransmite credenciais) e `tests/autenticacao-login-concorrencia-par.test.ts` (concorrência durante o PAR, seção 7).
- Verificação por mutação (SEG-LOGOUT-A-R1, revertida após a execução): aceitar o endpoint PAR por prefixo do issuer, aceitar `expires_in` igual a zero, aceitar texto numérico, remover a validação da resposta PAR, consumir o contexto de forma não atômica e consumir o contexto antes do envio do PAR fizeram falhar, respectivamente, 11, 2, 3, 6, 2 e 4 testes.
- Verificação por mutação (SEG-LOGOUT-A, revertida após a execução): remover o truncamento do início, o limite do prazo da transação ou a validação de `auth_time`, ampliar a tolerância futura para 6 s ou a janela anterior em 1 s, remover `prompt=login` ou `max_age=0`, ou recorrer à autorização comum quando o PAR falha fez falhar testes específicos.
- Resultado da execução da SEG-LOGOUT-A: `npm run test` com 60 arquivos e **2858** testes aprovados; `npm run test:http` (com `next build`) com 8 arquivos e **122** testes aprovados; `lint` e `typecheck` sem erros; nenhum teste ignorado. Linha de base dos testes de autenticação antes da etapa: 22 arquivos e 645 testes.
- **Laboratório com Keycloak real (SEG-LOGOUT-A)**, descartável (Compose INT-01 em projeto exclusivo, PostgreSQL em `tmpfs`, loopback, CA própria, Keycloak 26.8.1 com o realm versionado e o tema profissional, Next.js e API de uma cópia isolada, navegador Brave headless com perfis e HOME temporários e a CA confiada somente no NSS desse HOME): com sessão SSO residual após o logout local `204` e consultas `401`, o novo acesso exigiu senha e TOTP, sem cookie de sessão antes do TOTP; a URL de autorização continha somente `client_id` e `request_uri`; autorização comum sem PAR (inclusive com `prompt=none`) e solicitação sem `request_uri` foram recusadas sem `code`; `prompt=none`, `max_age` e `acr_values=1` acrescentados na URL de autorização não alteraram o resultado observado (formulário de reautenticação e, após a senha, TOTP). Com `redirect_uri`, `state` e `scope` conflitantes (cenário B2), o formulário de senha foi apresentado, sem redirecionamento externo até esse ponto; o cenário não prosseguiu até o callback e não observou retorno com o `state` original, nem permite atribuir garantias experimentais a `response_mode`; PAR sem autenticação do client ou com segredo incorreto respondeu `401`; troca de CENTRAL para REGULADOR pelo "reiniciar login" nativo do Keycloak exigiu senha e TOTP; CENTRAL consultou e recebeu `403 ACESSO_NEGADO` na avaliação; REGULADOR consultou e avaliou; a revalidação entre abas descartou os dados; com o Keycloak parado, o logout local respondeu `204` e o login `503 PROVEDOR_INDISPONIVEL` sem navegação ao provedor, com recuperação após o restabelecimento; após reiniciar o BFF, o novo login também exigiu senha e TOTP. Registros sanitizados fora do Git. Observação sobre o `request_uri`: o Keycloak aceitou **abrir** o mesmo `request_uri` mais de uma vez dentro da validade (60 s), inclusive em outro perfil de navegador, e apresentou o formulário de senha; os ensaios de reutilização **não concluíram senha e TOTP**, sem comprovação experimental de conclusão cruzada entre navegadores. A garantia de consumo da transação do BFF (`code` aceito somente com o cookie e o `state` da transação original, de uso único) é atribuída ao código e aos testes, e não há vínculo criptográfico comprovado entre o `request_uri` e o navegador que iniciou a autenticação. A reautenticação completa com SSO residual (novo desafio de senha e de TOTP, sessão do BFF ausente durante os desafios e estabelecida somente após a autenticação completa) foi comprovada na validação complementar SEG-LOGOUT-A-R1-I (cenário I-04, fase 1b).

## 11. Limitações

- **Armazenamento em memória**: sessões, transações e o controle de single-flight vivem no processo Node. Reiniciar o processo encerra todas as sessões. Exige **um único processo Node** (sem cluster, múltiplas réplicas ou serverless); com mais de um processo, a unicidade da renovação e o compare-and-swap **não** valem entre processos.
- **Sem rate limiting operacional** no BFF; a capacidade é limitada apenas pelos limites de memória (100 sessões).
- **Logout somente local**: sem revogação de tokens, sem RP-Initiated Logout e sem encerramento da sessão SSO do Keycloak (seção 7). A sessão SSO residual não permite novo login sem senha e TOTP (SEG-LOGOUT-A), mas continua ativa no provedor até expirar. O cancelamento de autenticações em andamento cobre apenas a transação identificada pelo cookie enviado no logout.
- Sem painel de regulação, triagem, despacho ou atendimento. A interface profissional (seção 9) é mínima: login, listagem paginada, detalhe, avaliação manual pelo `REGULADOR` e logout local. O detalhe por ID (REG-01.5-A) e a avaliação manual (REG-01.5-B) são consumidos pela interface desde a REG-01.5-C, que reconcilia por `GET` os resultados incertos.
- A avaliação pelo BFF foi validada somente com provedor OIDC e API sintéticos; o E2E com Keycloak e PostgreSQL reais é uma etapa posterior.
- `podeAvaliar` decorre da leitura local, sem verificação de assinatura, das claims do access token obtido do provedor pelo próprio servidor. É uma indicação de apresentação; não substitui nem antecipa a autorização da API.
- A interface não tem paginação refletida na URL nem atualização automática; a revalidação ocorre apenas ao recuperar foco ou visibilidade.
- O `401` da API invalida a sessão mesmo quando se refere a um token anterior já renovado (falha fechada, pode causar novo login desnecessário).
- Depois de um encerramento assíncrono (refresh rejeitado ou indeterminado, `401` da API), o cookie inválido permanece no navegador até a próxima requisição, que responde `401` e o expira. Ele nunca autentica (seção 2).
- A proteção contra respostas tardias não cobre respostas determinadas na entrada que sejam reordenadas pela rede depois de um novo login (seção 7). Na interface, respostas obsoletas são descartadas (seção 9), mas isso não impede que um `Set-Cookie` tardio do servidor seja aplicado pelo navegador.
- O callback ainda classifica falhas `4xx` do endpoint de token como `401 AUTENTICACAO_REJEITADA` (comportamento da BFF-01.2, fora do escopo da R1).
- Somente dados sintéticos e ambiente acadêmico; não há isolamento institucional na API.

## 12. Pendências para homologação com Keycloak real

- **Login real com Keycloak não realizado** pelo BFF nem pela interface `/profissional`: os testes e o ensaio de navegador usam provedores OIDC sintéticos.
- Ativação dos controles por teclado (`Enter`/`Espaço`) e indicador `:focus-visible` não comprovados em navegador automatizado (seção 10); validar manualmente.
- Exercitar o detalhe e a avaliação (REG-01.5-C) em navegador real, contra Keycloak e PostgreSQL reais (REG-01.5-D): até lá, o fluxo só foi comprovado por testes automatizados com `fetch` simulado (React Testing Library/jsdom), sem verificação visual de layout, contraste, foco real ou leitor de tela.
- Habilitar o client `pre-hospitalar-bff` (hoje desabilitado) com redirect URI exata (`<BFF_PUBLIC_ORIGIN>/api/profissional/auth/callback`) e segredo fornecido externamente.
- Confirmar `token_type`, `expires_in` e `refresh_expires_in` emitidos pelo Keycloak 26.8.1 e o comportamento de `refresh_expires_in: 0` (tokens offline).
- Avaliar a política de rotação de refresh token no realm (`revokeRefreshToken` não está configurado no realm versionado) e os códigos de erro reais de refresh (`invalid_grant`, `invalid_client`, limitação de chamadas).
- Validar a cadeia completa navegador → BFF → API com MFA (`acr=2`) e papéis `CENTRAL`/`REGULADOR`.
- Confirmar, com tokens reais do Keycloak, que os papéis do client `pre-hospitalar-api` chegam em `resource_access` do access token emitido para o BFF (mapeadores do client scope) e que `podeAvaliar` reflete o papel `REGULADOR`. Os testes da REG-01.5-A usam provedores sintéticos.
- Validar a cadeia navegador → BFF → API → PostgreSQL da avaliação manual com tokens reais (`REGULADOR` confirma; `CENTRAL` recebe `403`; repetição recebe `409`; autoria persistida a partir do `sub` real). Os testes da REG-01.5-B usam provedores sintéticos.
- Configurar `require.pushed.authorization.requests=true` no client `pre-hospitalar-bff` de todo ambiente que não importe o realm versionado; sem essa exigência no provedor, o BFF continua usando PAR, mas o Keycloak aceitaria solicitações comuns montadas fora do BFF, e a proteção contra reaproveitamento da sessão SSO passaria a depender somente da validação de `auth_time` no callback.
- Encerramento remoto da sessão SSO (SEG-LOGOUT-B) não implementado.
- Avaliar revogação de tokens (`revocation_endpoint`) e RP-Initiated Logout (`end_session_endpoint`, `post_logout_redirect_uri`, eventual retenção do ID token para `id_token_hint`) no Keycloak real, com as respectivas URIs de logout no client. Nenhum deles foi implementado na BFF-01.4.
