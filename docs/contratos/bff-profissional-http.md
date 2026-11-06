# Contrato HTTP do BFF profissional (Next.js)

Este documento descreve o comportamento **efetivamente implementado** do BFF profissional no frontend Next.js (`frontend/`), nas etapas BFF-01.1 (infraestrutura OIDC e sessões), BFF-01.2 (login e sessão) e BFF-01.3 (renovação de tokens e listagem de ocorrências), incluindo as correções da revisão BFF-01.3-R1. As rotas, os códigos e os limites foram conferidos em `frontend/src/lib/autenticacao/`, `frontend/src/lib/ocorrencias/consulta-profissional-handler.ts`, `frontend/src/app/api/profissional/` e nos testes correspondentes. Quando houver diferença entre o planejamento e o código, vale o código.

> **Escopo.** Protótipo **acadêmico**, para execução local, somente com **dados sintéticos**. O BFF **não** está homologado com o Keycloak real, **não** está em produção, e o client `pre-hospitalar-bff` permanece **desabilitado** no realm versionado. A autorização final continua sendo da API Spring Boot ([contrato HTTP das consultas](consulta-ocorrencias-http.md)).

## Sumário

1. [Rotas](#1-rotas)
2. [Sessão e cookies](#2-sessão-e-cookies)
3. [Listagem de ocorrências](#3-listagem-de-ocorrências)
4. [Renovação do access token](#4-renovação-do-access-token)
5. [Erros da listagem](#5-erros-da-listagem)
6. [Validade e tipo do token no callback](#6-validade-e-tipo-do-token-no-callback)
7. [Testes e ordem de execução](#7-testes-e-ordem-de-execução)
8. [Limitações](#8-limitações)
9. [Pendências para homologação com Keycloak real](#9-pendências-para-homologação-com-keycloak-real)

## 1. Rotas

| Método | Rota | Função |
| --- | --- | --- |
| `GET` | `/api/profissional/auth/csrf` | Cria (ou devolve) o contexto CSRF pré-login: `200 {"csrfToken": "..."}` e cookie de transação. |
| `POST` | `/api/profissional/auth/login` | Valida `Origin` e o token CSRF (`X-CSRF-Token` ou campo `csrfToken` de formulário) e redireciona (`303`) ao provedor com PKCE `S256`, `state`, `nonce` e `acr_values`. |
| `GET` | `/api/profissional/auth/callback` | Troca o código no servidor, valida ID token (assinatura `RS256`, `iss`, `aud`, `nonce`, `acr >= 2`), cria a sessão opaca e redireciona (`303`) à raiz da origem pública. |
| `GET` | `/api/profissional/auth/sessao` | `200 {"autenticado": true}` ou `401` (`SESSAO_AUSENTE`). |
| `GET` | `/api/profissional/ocorrencias` | Listagem paginada de ocorrências pelo BFF (seção 3). |

- `HEAD` em `/csrf`, `/callback` e `/ocorrencias` responde `405` com `Allow: GET`, sem efeitos colaterais, sem ler a sessão e sem emitir cookie.
- Todas as respostas JSON do BFF trazem `Cache-Control: no-store`, `Referrer-Policy: no-referrer` e `X-Content-Type-Options: nosniff`.
- O `POST /api/v1/ocorrencias` (BFF público do cidadão) permanece independente do OIDC, da sessão e das variáveis `BFF_OIDC_*`.

## 2. Sessão e cookies

- Cookies `__Host-aph-transacao` e `__Host-aph-sessao`, com `Path=/; HttpOnly; Secure; SameSite=Lax`. O valor é um identificador opaco aleatório (32 bytes, base64url); o servidor guarda somente o hash SHA-256.
- O cookie de sessão é **obrigatório** para a listagem. Cookie ausente, duplicado, malformado, forjado ou expirado resulta em `401`; quando o identificador lido não corresponde a uma sessão vigente, a resposta também expira o cookie (`Max-Age=0`).
- Sessão: **15 minutos de inatividade** e **60 minutos absolutos**. Transações e contextos CSRF: 5 minutos. Capacidade: 100 sessões, 100 transações e 100 contextos por processo.
- Access token, refresh token e ID token **ficam somente na memória do servidor**. O navegador nunca recebe tokens, o segredo do client nem o identificador do profissional.
- Sessões invalidadas não podem ser restauradas por operações concorrentes antigas (compare-and-swap na publicação de credenciais).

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
| `id` UUID; `status` `RECEBIDA`; `registradaEm` instante ISO-8601 válido | `OcorrenciaResumoResponse` |

- Página vazia além do total (`itens: []`, `page >= totalPaginas`) é aceita, como na API. O BFF não exige que a quantidade de itens corresponda ao total global (a API não oferece essa garantia sob escritas concorrentes).
- Metadados inconsistentes **não** são corrigidos: resultam em `502 RESPOSTA_INVALIDA`.
- `registradaEm` é repassado como texto, preservando os microssegundos.
- Campos extras da página ou dos itens (por exemplo, `descricao`, `telefoneContato`) são descartados.
- Corpo da API limitado a **64 KiB**; acima disso, ou JSON/UTF-8 inválido: `502`.
- **Timeout** da API: **10 segundos** (inclui a leitura do corpo): `504`.

## 4. Renovação do access token

- Sob demanda: quando faltam **30 segundos ou menos** para a expiração conhecida do access token, a requisição renova pela API oficial do `openid-client` (`refreshTokenGrant`) antes de consultar a API. Sem prazo informado pelo provedor, o token atual é usado sem renovação.
- **Single-flight por sessão**: requisições simultâneas da mesma sessão compartilham uma única renovação e o mesmo resultado. A entrada é liberada após sucesso ou falha. Sessões diferentes renovam de forma independente.
- **Rotação**: quando o provedor devolve novo refresh token, ele substitui o anterior; caso contrário, o anterior e seu prazo são mantidos.
- A publicação das novas credenciais usa **compare-and-swap**: se a sessão foi invalidada, expirou (por inatividade ou pelo limite absoluto) ou foi alterada durante a renovação, as credenciais obtidas são descartadas e a sessão é encerrada.
- **Não há retry automático** de refresh. Um refresh token cujo resultado ficou indeterminado nunca é reutilizado: a sessão é encerrada.

Classificação das falhas:

| Falha | Momento | Sessão | Resposta do BFF |
| --- | --- | --- | --- |
| `invalid_grant` com HTTP `400` ou `401` (rejeição da concessão) | Após envio do refresh token | Encerrada | `401 SESSAO_AUSENTE` (cookie expirado) |
| `invalid_client`, `unauthorized_client`, `temporarily_unavailable`, outros códigos OAuth2, challenge `WWW-Authenticate` | Após envio | Encerrada (conservador) | `503 PROVEDOR_INDISPONIVEL` (cookie expirado) |
| HTTP `429` ou `5xx` (com ou sem corpo OAuth2, inclusive `invalid_grant`), timeout, falha de rede, resposta malformada ou incompleta, falha do JWKS ao validar o ID token renovado | Após envio | Encerrada (conservador) | `503 PROVEDOR_INDISPONIVEL` (cookie expirado) |
| Discovery indisponível | Antes do envio | Preservada | `503 PROVEDOR_INDISPONIVEL` |
| Configuração OIDC ausente ou inválida | Antes do envio | Preservada | `503 SERVICO_NAO_CONFIGURADO` |

Respostas `503` são sanitizadas: não trazem o código OAuth2, a descrição do provedor, URLs internas nem tokens.

## 5. Erros da listagem

| Status | `codigo` | Situação |
| --- | --- | --- |
| `400` | `PAGE_NEGATIVA`, `SIZE_FORA_DO_INTERVALO`, `OFFSET_NAO_SUPORTADO`, `PARAMETRO_INVALIDO` (com `campo` `page` ou `size`) | Rejeição efetiva da API repassada sem os demais campos do problema. Outro `400` da API: `502`. |
| `401` | `SESSAO_AUSENTE` | Sessão ausente/inválida/expirada, `invalid_grant` com HTTP `400` ou `401` na renovação, ou `401` da API. Com `401` da API, a sessão é **invalidada**, inclusive quando o `401` se refere a um token anterior já renovado (comportamento conservador). |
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

## 7. Testes e ordem de execução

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
- Requisitos locais da suíte HTTP: Node.js, `openssl` no `PATH` e portas livres em loopback. Não usa Keycloak, serviços externos nem credenciais reais.

## 8. Limitações

- **Armazenamento em memória**: sessões, transações e o controle de single-flight vivem no processo Node. Reiniciar o processo encerra todas as sessões. Exige **um único processo Node** (sem cluster, múltiplas réplicas ou serverless); com mais de um processo, a unicidade da renovação e o compare-and-swap **não** valem entre processos.
- **Sem rate limiting operacional** no BFF; a capacidade é limitada apenas pelos limites de memória (100 sessões).
- **Sem logout**, sem consulta por ID, sem interface profissional nem painel.
- O `401` da API invalida a sessão mesmo quando se refere a um token anterior já renovado (falha fechada, pode causar novo login desnecessário).
- O callback ainda classifica falhas `4xx` do endpoint de token como `401 AUTENTICACAO_REJEITADA` (comportamento da BFF-01.2, fora do escopo da R1).
- Somente dados sintéticos e ambiente acadêmico; não há isolamento institucional na API.

## 9. Pendências para homologação com Keycloak real

- **Login real com Keycloak não realizado** pelo BFF: os testes usam provedores OIDC sintéticos.
- Habilitar o client `pre-hospitalar-bff` (hoje desabilitado) com redirect URI exata (`<BFF_PUBLIC_ORIGIN>/api/profissional/auth/callback`) e segredo fornecido externamente.
- Confirmar `token_type`, `expires_in` e `refresh_expires_in` emitidos pelo Keycloak 26.8.1 e o comportamento de `refresh_expires_in: 0` (tokens offline).
- Avaliar a política de rotação de refresh token no realm (`revokeRefreshToken` não está configurado no realm versionado) e os códigos de erro reais de refresh (`invalid_grant`, `invalid_client`, limitação de chamadas).
- Validar a cadeia completa navegador → BFF → API com MFA (`acr=2`) e papéis `CENTRAL`/`REGULADOR`.
