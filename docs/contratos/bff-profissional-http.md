# Contrato HTTP do BFF profissional (Next.js)

Este documento descreve o comportamento **efetivamente implementado** do BFF profissional no frontend Next.js (`frontend/`), nas etapas BFF-01.1 (infraestrutura OIDC e sessões), BFF-01.2 (login e sessão), BFF-01.3 (renovação de tokens e listagem de ocorrências), incluindo as correções da revisão BFF-01.3-R1, e BFF-01.4 (logout local e cancelamento de transações OIDC identificáveis), incluindo as correções da revisão BFF-01.4-R1 (respostas tardias de sessões encerradas e login com sessão vigente). As rotas, os códigos e os limites foram conferidos em `frontend/src/lib/autenticacao/`, `frontend/src/lib/ocorrencias/consulta-profissional-handler.ts`, `frontend/src/app/api/profissional/` e nos testes correspondentes. Quando houver diferença entre o planejamento e o código, vale o código.

> **Escopo.** Protótipo **acadêmico**, para execução local, somente com **dados sintéticos**. O BFF **não** está homologado com o Keycloak real, **não** está em produção, e o client `pre-hospitalar-bff` permanece **desabilitado** no realm versionado. A autorização final continua sendo da API Spring Boot ([contrato HTTP das consultas](consulta-ocorrencias-http.md)).

## Sumário

1. [Rotas](#1-rotas)
2. [Sessão e cookies](#2-sessão-e-cookies)
3. [Listagem de ocorrências](#3-listagem-de-ocorrências)
4. [Renovação do access token](#4-renovação-do-access-token)
5. [Erros da listagem](#5-erros-da-listagem)
6. [Validade e tipo do token no callback](#6-validade-e-tipo-do-token-no-callback)
7. [Logout local](#7-logout-local)
8. [Testes e ordem de execução](#8-testes-e-ordem-de-execução)
9. [Limitações](#9-limitações)
10. [Pendências para homologação com Keycloak real](#10-pendências-para-homologação-com-keycloak-real)

## 1. Rotas

| Método | Rota | Função |
| --- | --- | --- |
| `GET` | `/api/profissional/auth/csrf` | Com sessão profissional vigente, devolve o token CSRF **da sessão** (`200 {"csrfToken": "..."}`), sem cookie e sem contexto novo. Sem sessão vigente, cria (ou devolve) o contexto CSRF pré-login e o cookie de transação. |
| `POST` | `/api/profissional/auth/login` | Valida `Origin` e o token CSRF (`X-CSRF-Token` ou campo `csrfToken` de formulário) e redireciona (`303`) ao provedor com PKCE `S256`, `state`, `nonce` e `acr_values`. Com sessão profissional vigente no navegador, responde `409 SESSAO_JA_AUTENTICADA` sem iniciar autenticação (seção 7). |
| `GET` | `/api/profissional/auth/callback` | Troca o código no servidor, valida ID token (assinatura `RS256`, `iss`, `aud`, `nonce`, `acr >= 2`), cria a sessão opaca e redireciona (`303`) à raiz da origem pública. |
| `GET` | `/api/profissional/auth/sessao` | `200 {"autenticado": true}` ou `401` (`SESSAO_AUSENTE`). |
| `POST` | `/api/profissional/auth/logout` | Logout **local**: valida `Origin` e o token CSRF da sessão (`X-CSRF-Token`), invalida a sessão no servidor, cancela a transação OIDC identificável e responde `204` com os cookies expirados (seção 7). |
| `GET` | `/api/profissional/ocorrencias` | Listagem paginada de ocorrências pelo BFF (seção 3). |

- `HEAD` em `/csrf`, `/callback` e `/ocorrencias` responde `405` com `Allow: GET`, sem efeitos colaterais, sem ler a sessão e sem emitir cookie.
- `GET` e `HEAD` em `/logout` respondem `405` com `Allow: POST`, sem corpo, sem ler a sessão e sem emitir cookie.
- Todas as respostas JSON do BFF trazem `Cache-Control: no-store`, `Referrer-Policy: no-referrer` e `X-Content-Type-Options: nosniff`.
- O `POST /api/v1/ocorrencias` (BFF público do cidadão) permanece independente do OIDC, da sessão e das variáveis `BFF_OIDC_*`.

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
- **Concorrência.** A sessão é verificada antes da descoberta, que é o único `await` do login. Um identificador apresentado sem sessão vigente nunca se torna vigente depois (identificadores aleatórios e sessões encerradas nunca restauradas); por isso, reler a sessão após a descoberta não acrescentaria proteção. O ponto de revalidação após a descoberta é o **consumo atômico do contexto**, sem `await` até a criação da transação: se outra autenticação do mesmo navegador usou o mesmo contexto durante a descoberta (e até concluiu o callback), o login retido responde `400 TRANSACAO_INVALIDA`, sem transação e sem cookie. Uma autenticação concluída por outro contexto ou em outro navegador não é correlacionável e não é bloqueada; não há bloqueio global nem armazenamento distribuído.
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
- A sessão SSO do Keycloak **pode permanecer ativa**; um novo login pode reaproveitá-la, sem novo desafio de senha ou de MFA.

## 8. Testes e ordem de execução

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

## 9. Limitações

- **Armazenamento em memória**: sessões, transações e o controle de single-flight vivem no processo Node. Reiniciar o processo encerra todas as sessões. Exige **um único processo Node** (sem cluster, múltiplas réplicas ou serverless); com mais de um processo, a unicidade da renovação e o compare-and-swap **não** valem entre processos.
- **Sem rate limiting operacional** no BFF; a capacidade é limitada apenas pelos limites de memória (100 sessões).
- **Logout somente local**: sem revogação de tokens, sem RP-Initiated Logout e sem encerramento da sessão SSO do Keycloak (seção 7). O cancelamento de autenticações em andamento cobre apenas a transação identificada pelo cookie enviado no logout.
- Sem consulta por ID, sem interface profissional nem painel.
- O `401` da API invalida a sessão mesmo quando se refere a um token anterior já renovado (falha fechada, pode causar novo login desnecessário).
- Depois de um encerramento assíncrono (refresh rejeitado ou indeterminado, `401` da API), o cookie inválido permanece no navegador até a próxima requisição, que responde `401` e o expira. Ele nunca autentica (seção 2).
- A proteção contra respostas tardias não cobre respostas determinadas na entrada que sejam reordenadas pela rede depois de um novo login (seção 7).
- O callback ainda classifica falhas `4xx` do endpoint de token como `401 AUTENTICACAO_REJEITADA` (comportamento da BFF-01.2, fora do escopo da R1).
- Somente dados sintéticos e ambiente acadêmico; não há isolamento institucional na API.

## 10. Pendências para homologação com Keycloak real

- **Login real com Keycloak não realizado** pelo BFF: os testes usam provedores OIDC sintéticos.
- Habilitar o client `pre-hospitalar-bff` (hoje desabilitado) com redirect URI exata (`<BFF_PUBLIC_ORIGIN>/api/profissional/auth/callback`) e segredo fornecido externamente.
- Confirmar `token_type`, `expires_in` e `refresh_expires_in` emitidos pelo Keycloak 26.8.1 e o comportamento de `refresh_expires_in: 0` (tokens offline).
- Avaliar a política de rotação de refresh token no realm (`revokeRefreshToken` não está configurado no realm versionado) e os códigos de erro reais de refresh (`invalid_grant`, `invalid_client`, limitação de chamadas).
- Validar a cadeia completa navegador → BFF → API com MFA (`acr=2`) e papéis `CENTRAL`/`REGULADOR`.
- Avaliar revogação de tokens (`revocation_endpoint`) e RP-Initiated Logout (`end_session_endpoint`, `post_logout_redirect_uri`, eventual retenção do ID token para `id_token_hint`) no Keycloak real, com as respectivas URIs de logout no client. Nenhum deles foi implementado na BFF-01.4.
