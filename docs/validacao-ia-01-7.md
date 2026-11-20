# Validação integrada da transcrição de áudio (IA-01.7-E1)

Este documento registra as evidências da etapa **IA-01.7-E1**: validação integrada da transcrição de áudio (IA-01.1 a IA-01.6) **com fornecedor simulado**, sem transmitir áudio à Groq real. Complementa os contratos [HTTP](contratos/transcricao-audio-http.md), [BFF](contratos/transcricao-audio-bff.md) e [PWA](contratos/transcricao-audio-pwa.md).

> **Escopo.** Protótipo acadêmico, com **dados e áudios sintéticos**, em ambiente local. Este documento **não** declara homologação clínica, validação junto ao SAMU nem prontidão para produção. **A Groq real não foi utilizada. Nenhum teste foi executado em Safari/iPhone, com microfone real, em PWA instalada ou atrás de proxy reverso HTTPS real.**

> **Datas.** A E1 foi executada em **19/11/2026** (horários de Brasília, conforme os logs: Maven 10:40–11:13, harness de integração 11:17–11:20, captura no Firefox 11:21). O texto deste relatório foi revisado na correção documental **IA-01.7-R1-A1**, também em 19/11/2026; a revisão **não** reexecutou o harness nem as suítes completas. Os ajustes finais da auditoria R2 (**IA-01.7-R2-A1**, seção 16) também foram exclusivamente documentais.

## Sumário

1. [Natureza das evidências](#1-natureza-das-evidências)
2. [Ambiente e versões](#2-ambiente-e-versões)
3. [Configuração necessária](#3-configuração-necessária)
4. [Arquitetura exercitada](#4-arquitetura-efetivamente-exercitada)
5. [Testes automatizados](#5-testes-automatizados)
6. [Integração HTTP BFF ↔ Spring com fornecedor simulado](#6-integração-http-bff--spring-com-fornecedor-simulado)
7. [Reprodutibilidade e rastreabilidade das 81 entradas](#7-reprodutibilidade-e-rastreabilidade-das-81-entradas)
8. [Fluxo do cidadão e navegadores](#8-fluxo-do-cidadão-e-navegadores)
9. [Pendências P3 tratadas](#9-pendências-p3-tratadas)
10. [Achados](#10-achados)
11. [Casos não executados e condições para autorização](#11-casos-não-executados-e-condições-para-autorização)
12. [Roteiro manual Safari/iPhone](#12-roteiro-manual-safariiphone)
13. [Limitações, riscos residuais e restrições de uso](#13-limitações-riscos-residuais-e-restrições-de-uso)
14. [Veredito](#14-veredito)
15. [Registro da correção documental R1-A1](#15-registro-da-correção-documental-r1-a1)
16. [Registro da correção documental R2-A1](#16-registro-da-correção-documental-r2-a1)

## 1. Natureza das evidências

| Categoria | Significado | Onde |
| --- | --- | --- |
| **Automatizada, executada nesta etapa** | Comando executado na E1, com código de saída e contagem verificados. | Seção 5 |
| **Integração real BFF ↔ Spring, fornecedor simulado (harness E1)** | `next start` e o jar do Spring reais, em processos separados, por HTTP, com PostgreSQL descartável, um **proxy intermediário de observação** e um **simulador local da Groq** em loopback. Cliente: script HTTP. | Seções 6 e 7 |
| **Testes versionados (Vitest e JUnit)** | Testes do repositório, repetíveis. São a **fonte** das conclusões sobre ausência de retry, cancelamento local e bytes da parte `file` do multipart (o harness da E1 não as comprova sozinho). | Seções 5 e 6.5 |
| **Testes isolados com mocks / jsdom** | Componentes React com `MediaRecorder`, `getUserMedia` e `fetch` simulados; **não** são navegador real. | Seções 5 e 8 |
| **Groq real** | **Não executada.** | Seção 11 |
| **Navegador real** | Apenas renderização estática em Firefox headless (sem microfone). | Seção 8 |
| **Safari/iPhone** | **Não executado.** Roteiro manual na seção 12. | Seções 11 e 12 |

O harness da seção 6 é um script temporário mantido **fora do repositório** (não versionado). Os resultados são o registro daquela execução. A seção 7 documenta a topologia, os parâmetros, os comandos recuperáveis, as limitações dos predicados e a localização temporária dos artefatos originais, para que um auditor consiga compreender e repetir os cenários relevantes (por meio dos testes versionados ou recriando o script) e saiba o que depende de artefatos temporários.

## 2. Ambiente e versões

| Item | Versão / estado |
| --- | --- |
| Branch / HEAD | `feat/ia-01-transcricao-audio` / `f708b47`. Árvore limpa no início da E1 (registro da E1); as alterações da IA-01.7 ainda não estão versionadas. |
| Java / Maven | OpenJDK 25.0.5 / Apache Maven 3.10.0 (Maven Wrapper) |
| Spring Boot | 4.1.1 |
| Node.js / npm | v22.23.1 / 10.9.8 |
| Next.js / React / TypeScript | 16.4.5 / 19.3.1 / 6.0.3 |
| Vitest / jsdom | 5.1.0 / 30.1.3 |
| Testcontainers | 2.0.5 (log do Maven) |
| Docker | **Dois daemons distintos, com versões diferentes:** **Docker Engine 29.10.0** (API 1.57, `/var/run/docker.sock`) e **Docker Desktop 29.6.2** (API 1.55, `~/.docker/desktop/docker.sock`). Versões conferidas nos logs do Maven e por `docker version` em cada socket. |
| Navegador disponível | Firefox 160.0 (sistema). Sem Chrome/Chromium, Playwright, Selenium ou WebDriver instalados. |
| HTTPS local | O Caddy usado na PWA-02 **não está no `PATH` nem versionado**; o repositório fornece `infra/int01/proxy-https.mjs`. Nenhum certificado, proxy ou firewall foi alterado ou regenerado. |

**Daemon Docker e Testcontainers.** Sem `DOCKER_HOST`, o Testcontainers conectou-se ao **Docker Engine 29.10.0** (log da primeira execução do Maven: `Server Version: 29.10.0`, sistema operacional Fedora). As imagens `postgres:17.11` e `quay.io/keycloak/keycloak:26.8.1`, exigidas pelos testes Keycloak reais, existem **somente no Docker Desktop 29.6.2** (conferido com `docker images` em cada daemon); entre as imagens `postgres` e Keycloak, o Engine possui apenas `postgres:17` e `postgres:18`.

- **Primeira execução do Maven (sem `DOCKER_HOST`): não passou.** `./mvnw clean verify` terminou em `BUILD FAILURE`, 2.629 testes, 0 falhas, **7 erros**, em 4 min 49 s. Os sete erros estão em sete classes de teste, todas Keycloak reais (`AvaliacaoOcorrenciaKeycloakRealIntegrationTest`, `ConsultaOcorrenciasKeycloakRealIntegrationTest`, `KeycloakRealmImportacaoRealTest`, `SegurancaAtivacaoInicialKeycloakHttpTest`, `SegurancaMfaTotpKeycloakHttpTest`, `SegurancaProvisionamentoProfissionalKeycloakHttpTest`, `SegurancaTokensReaisKeycloakHttpTest`), com a mensagem `Imagem postgres:17.11 ausente no daemon Docker usado pelo Testcontainers`. Causa: seleção do daemon, não defeito de código.
- **Reexecução (resultado final):** `DOCKER_HOST=unix:///home/pavanellodev/.docker/desktop/docker.sock ./mvnw clean verify`, com a variável definida **somente no ambiente desse processo Maven**. Não houve alteração global nem persistente da seleção de daemon. Resultado: `BUILD SUCCESS`, **2.730 testes, 0 falhas, 0 erros, 0 ignorados**, 25 min 38 s (log do Maven; o auditor R1 conferiu logs e XMLs, mas **não** repetiu a suíte completa).
- O PostgreSQL descartável do harness foi iniciado explicitamente no **Docker Engine** (`docker -H unix:///var/run/docker.sock`, imagem `postgres:17`), independentemente do `DOCKER_HOST` usado no Maven.
- Registro da E1: containers pré-existentes (`sfimoveis-postgres-1`, `prehosp-a1-homolog-…`) não foram iniciados, parados nem removidos; os containers descartáveis dos testes foram removidos pelos próprios testes. Esse estado final **não** foi reverificado na revisão documental.

## 3. Configuração necessária

Sem valores secretos. Detalhes nos contratos.

| Componente | Variável | Observação |
| --- | --- | --- |
| Spring | `TRANSCRICAO_HTTP_ENABLED=true` | Expõe `POST /api/v1/transcricoes`. Padrão `false`. |
| Spring | `GROQ_TRANSCRICAO_ENABLED=true`, `GROQ_API_KEY` | Habilita o adaptador. A chave é exclusiva do backend. |
| Spring | `TRANSCRICAO_HTTP_MAX_CONCURRENT` / `_MAX_PER_MINUTE` / `_MAX_PER_DAY` | Padrões `2` / `6` / `100`. |
| Spring | `GROQ_TRANSCRICAO_TIMEOUT` / `GROQ_TRANSCRICAO_CONNECT_TIMEOUT` | Padrões `20s` / `2s` (`application.yaml`). |
| Spring | `app.transcricao.groq.endpoint` | Somente para testes: `https`, ou `http` em loopback. **Usado aqui para apontar ao simulador.** |
| BFF | `BFF_TRANSCRICAO_ENABLED=true` | Somente o literal `true`. Padrão desabilitado. |
| BFF | `BFF_TRANSCRICAO_ALLOWED_ORIGINS` | Origens exatas do navegador (incluindo a origem HTTPS pública do laboratório). |
| BFF | `BACKEND_API_ORIGIN` | Origem do Spring. |

Nenhuma variável do BFF usa o prefixo `NEXT_PUBLIC_`.

## 4. Arquitetura efetivamente exercitada

```
Cliente HTTP (script) ──► BFF Next.js real (next start) ──► proxy intermediário (loopback) ──► Spring Boot real (jar)
                                                                                                      │
                                                                           PostgreSQL 17 descartável (Docker Engine)
                                                                                                      ▼
                                                                    GroqTranscricaoAdapter real ──► SIMULADOR Groq (loopback)
```

- A PWA **não** foi exercitada em navegador nessa cadeia: o cliente foi um script HTTP. O comportamento da PWA foi verificado por testes jsdom (seção 8).
- O **proxy intermediário** (entre BFF e Spring) lê o corpo inteiro, registra cabeçalhos, tamanho e SHA-256 do corpo recebido e, **em modo normal**, reenvia ao Spring uma nova requisição com os mesmos cabeçalhos e o mesmo corpo em memória. Em **modo de retenção** (usado no grupo F), ele registra a requisição e **não a encaminha** ao Spring nem responde. Ele não altera o corpo.
- Para o Spring direto (grupo I), o cliente fala com o Spring sem passar pelo BFF nem pelo proxy.
- O Spring usou configuração OIDC sintética (hosts `.invalid`), sem contato com provedor de identidade.
- Dados e áudios sintéticos (cabeçalhos de contêiner mínimos válidos e bytes determinísticos com marcador conhecido), **não** áudio codificado por codec real.

## 5. Testes automatizados

Todos executados na E1 (19/11/2026). Duração e contagens são as da execução final de cada comando.

| Comando | Código de saída | Resultado | Duração |
| --- | --- | --- | --- |
| `DOCKER_HOST=<socket do Docker Desktop> ./mvnw clean verify` | **0** | 2.730 testes, 0 falhas, 0 erros, 0 ignorados. `BUILD SUCCESS` | 25 min 38 s |
| `npm --prefix frontend run test` | **0** | 54 arquivos, 2.206 testes aprovados | 1 min 41 s |
| `npm --prefix frontend run lint` | **0** | Sem avisos | — |
| `npm --prefix frontend run typecheck` | **0** | Sem erros | — |
| `npm --prefix frontend run test:http` (inclui `next build`) | **0** | 7 arquivos, 89 testes aprovados | 43 s |

Execuções anteriores que **não** representam o resultado final, registradas por transparência:

1. **`./mvnw clean verify` sem `DOCKER_HOST`: falhou** (saída 1; 2.629 testes, 7 erros por seleção de daemon). Detalhes na seção 2. Não é apresentado como aprovado.
2. **`npm run test` executado em paralelo com a suíte backend** (início 10:40:43, com o Maven iniciado às 10:40:40, **antes** dos três testes do NUL): `2 arquivos com falha | 52 aprovados`, **6 testes falharam, 2.197 aprovados, 2.203 no total**, em 136 s. As seis falhas são de dois tipos:
   - **3 *timeouts* de 5 s**: dois em `relato-audio-formulario.test.tsx` (`mantém o registro manual funcionando em navegador sem suporte à gravação` e `gravar, parar e transcrever não registram a ocorrência nem alteram nenhum campo`) e um em `relato-audio-revisao.test.tsx` (`Enter no radio Substituir descrição …`);
   - **3 falhas de consulta ao DOM** em `relato-audio-formulario.test.tsx` (`getByLabelText` da descrição, `getByRole("group")` do relato por áudio e `getAllByRole("textbox")`), todas com corpo da página vazio (`<body><div /></body>`) e duração de 42–58 ms, logo depois dos dois *timeouts* do mesmo arquivo.
   - A **execução separada posterior** (11:13:22, sem concorrência, 13 s depois do fim do Maven) passou integralmente: 54 arquivos, 2.206 testes. A contenção de CPU e memória durante a execução paralela (≈ 14 min de CPU de usuário em 2 min 19 s de tempo real) é **compatível** com os resultados, mas a causa específica das três falhas de consulta ao DOM **não foi isolada**: a hipótese de efeito cascata dos *timeouts* anteriores no mesmo arquivo não está comprovada, e não se afirma causa raiz para os seis casos. Nenhum teste foi alterado por causa dessas falhas (achado P3-C na seção 10).

Os 2.206 testes do frontend incluem os 3 testes acrescentados para o NUL (seção 9.1). Cobertura relevante já existente (não reexecutada isoladamente na E1): `TranscricaoControllerTest`, `TranscricaoAdmissaoHttpTest`, `TranscricaoHttpIntegrationTest` (Tomcat real + PostgreSQL descartável + simulador Groq), `Groq*Test` (adaptador contra servidor local), `transcricao-handler.test.ts`, `http/transcricao-http.test.ts` (`next start` contra *upstream* falso) e os `relato-audio-*.test.ts(x)`.

**Verificação independente (auditoria R1; resultados informados pela auditoria, não repetidos na correção documental).** Backend dirigido: **338** testes aprovados. Frontend completo: **2.206** aprovados. Frontend dirigido: **105** aprovados. Testes HTTP (`test:http`): **89** aprovados. Lint e typecheck aprovados. A auditoria **não** repetiu os 2.730 testes completos do backend: essa contagem vem da E1 (log do Maven e relatórios XML).

## 6. Integração HTTP BFF ↔ Spring com fornecedor simulado

Resultado do harness: **81 entradas registradas, 81 com resultado `OK`, 0 `FALHA`** (`TOTAL=81 OK=81 FALHAS=0`). **As 81 entradas não são 81 provas independentes de comportamentos distintos:** incluem uma confirmação de inicialização, várias asserções sobre a mesma resposta, repetições por formato e predicados com limitações. A seção 7.5 detalha a natureza de cada grupo e a 7.7 lista as limitações dos predicados. Uma primeira execução do script terminou por defeito do próprio script (referência incorreta a uma variável), antes de completar; foi corrigido e a execução completa foi repetida. O log dessa primeira execução **não foi recuperado**. Não houve alteração no código do produto por causa disso.

### 6.1 Estados de configuração (jar real do Spring, 8 entradas)

| Caso | Resultado | Observação |
| --- | --- | --- |
| Nada habilitado, sem chave Groq | Inicia normalmente (entrada marcada como `OK` **sem predicado próprio**, após o processo responder) | A inicialização é confirmada pela resposta da rota no caso seguinte. |
| Mesmo caso: rota de transcrição | `401` (a rota não é aberta ao anonimato) | |
| `TRANSCRICAO_HTTP_ENABLED=true` sem provedor Groq | Falha na inicialização (saída ≠ 0; observada `1`) | Causa no log do Spring: `app.transcricao.http.enabled=true exige um provedor de transcrição configurado`. |
| Groq habilitada sem chave | Falha na inicialização (saída `1`) | Causa no log: `api-key deve ser informada quando a integração está habilitada`. |
| `TRANSCRICAO_HTTP_ENABLED=sim` (valor não literal) | Falha na inicialização (saída `1`); não habilita | Causa no log: `Invalid boolean value 'sim'`. |
| Groq habilitada, HTTP desabilitado | Inicia; rota `401` | |
| Mesmo caso: contador do simulador | **Zero** chamadas ao simulador (contador acumulado desde o início do harness) | |
| Endpoint do fornecedor em `http` fora de loopback | Falha na inicialização (saída `1`) | Causa no log: `endpoint deve usar https (http somente em loopback)`. |

Os predicados de falha verificam apenas saída ≠ 0 dentro de 60 s; as **causas** acima foram lidas nos logs `spring-A2…A6` e não fazem parte do predicado.

### 6.2 Fluxo principal e preservação binária (webm, mp4 e ogg)

Para cada formato (24 entradas: 3 formatos × 8 asserções), com um áudio sintético de 4.096 bytes:

- BFF devolve `200` com `{"texto": …}` (somente essa chave), `Cache-Control: no-store` e `application/json`.
- **O SHA-256 do corpo enviado pelo cliente foi comparado com o do corpo recebido pelo proxy intermediário** (saída do BFF), com o mesmo tamanho. O proxy então **reenviou o corpo ao Spring**. O harness **não** registrou SHA-256 do corpo no Spring.
- O **simulador** verificou que o corpo multipart que recebeu **contém a sequência completa de bytes do áudio original** (busca de subsequência). Isso comprova presença da sequência no multipart, **não** um SHA-256 independente da parte `file`.
- `Content-Type` repassado sem alteração (`audio/webm;codecs=opus`, `audio/mp4;codecs=mp4a.40.2`, `audio/ogg;codecs=opus`), observado no proxy.
- O fornecedor simulado recebeu somente `Authorization` com a chave fictícia do backend e **nenhum** `Cookie`; o multipart não contém o cookie sintético do cliente.

**Complemento nos testes versionados.** Os bytes recebidos pelo *upstream* e a parte `file` extraída do multipart são verificados por: `frontend/tests/transcricao-handler.test.ts` (`encaminha %s sem alterar bytes nem tipo…`, igualdade de bytes do corpo recebido pelo *upstream* para webm, mp4 e ogg); `frontend/tests/http/transcricao-http.test.ts` (`next start` real, corpo de 2 MiB, igualdade de bytes no *upstream*); e `GroqTranscricaoAdapterTest.enviaOAudioIntegroComNomeTecnicoFixoEContentTypeCoerente` (parte `file` extraída do multipart, `assertArrayEquals` com os bytes originais, para webm, mp4 e ogg). `TranscricaoHttpIntegrationTest` verifica apenas a **presença** dos bytes no multipart (`contem`), com força equivalente à do harness.

**Limite da conclusão.** As amostras são sintéticas (cabeçalho mínimo de contêiner e bytes determinísticos). Elas **não** comprovam compatibilidade com codecs reais nem com o `MediaRecorder` do Safari: só a preservação dos bytes no caminho observado.

### 6.3 Credenciais

O cliente enviou `Cookie` e `Authorization: Bearer`. O **proxy intermediário** (que reencaminha ao Spring os cabeçalhos recebidos, sem alteração) **não** os recebeu do BFF; portanto não foram encaminhados ao Spring. Cabeçalhos observados no proxy: `host, connection, content-type, accept, accept-language, sec-fetch-mode, user-agent, pragma, cache-control, accept-encoding, content-length`. Não houve `Origin` encaminhado. A chave Groq não aparece nas respostas ao cliente dos casos de fluxo e de erro do fornecedor. Chamada direta ao Spring com Bearer inválido e Cookie: ignorados (`200` anônimo), sem `Set-Cookie`.

### 6.4 Limites e validação

| Caso | Resultado |
| --- | --- |
| 2 MiB exatos, com `Content-Length` | `200`; SHA-256 do corpo no proxy igual ao do cliente |
| 2 MiB exatos, *chunked* (sem `Content-Length`) | `200`; SHA-256 no proxy igual ao do cliente |
| 2 MiB + 1, com `Content-Length` | **HTTP 413 `TAMANHO_EXCEDIDO` observado** (status e código no log da execução); Spring não acionado (nenhuma requisição nova no proxy). **Limitação do predicado:** o harness aceitaria também `status 0` (falha de transporte) e não verificava o código; a conclusão sobre este caso baseia-se no resultado efetivamente observado (413) e **não** se generaliza a partir do predicado isolado. Comprovação por testes versionados: `http/transcricao-http.test.ts` (`rejeita Content-Length acima do limite com 413 sem acionar o backend`) e `transcricao-handler.test.ts` (`rejeita Content-Length declarado acima do limite sem consumir o corpo nem acionar o backend`, com código `TAMANHO_EXCEDIDO`). |
| 2 MiB + 1, *chunked* | `413 TAMANHO_EXCEDIDO` (status e código verificados no predicado); Spring não acionado |
| Corpo vazio | `400 VAZIO` |
| `audio/wav`; sem `Content-Type`; parâmetro `charset` | `415`, Spring não acionado para `audio/wav` |
| Assinatura mp4 declarada como webm | `415 CONTEUDO_INCOMPATIVEL` (rejeitado pelo Spring: uma requisição a mais no proxy) |
| `Origin` ausente, de outro host, com barra final, `null`, esquema diferente | `403 ORIGEM_NAO_PERMITIDA`; nenhuma requisição nova no proxy |
| `GET` no BFF | `405` |
| Pré-voo `OPTIONS` no BFF | `204`, sem `Access-Control-Allow-*` |
| Spring direto, 2 MiB + 1 (com e sem `Content-Length`) | `413 TAMANHO_EXCEDIDO` |
| Spring direto, 2 MiB exatos | `200` |

### 6.5 Erros do fornecedor, prazos e cancelamento

Cada linha indica **o que foi observado**, **o que demonstra** e **o que não demonstra**.

| Caso | Observado no harness | O que demonstra | O que **não** demonstra |
| --- | --- | --- | --- |
| Fornecedor `500` | `503 TRANSCRICAO_INDISPONIVEL`; texto do corpo de erro do fornecedor ausente na resposta | Mapeamento do erro do fornecedor e ausência de vazamento na resposta ao cliente | — |
| Fornecedor `401` | `503`; a resposta não contém `401` | Causa não exposta ao cliente | — |
| Transcrição em branco | `422 TRANSCRICAO_INUTILIZAVEL` | Tratamento de texto vazio | — |
| Fornecedor sem resposta (simulador em modo de retenção; prazo do adaptador `GROQ_TRANSCRICAO_TIMEOUT=2s`, padrão 20 s) | `503` em 2.042 ms; **uma** chamada recebida pelo simulador entre o início da requisição e 500 ms após a resposta (contagem antes/depois) | Prazo do adaptador acionado e mapeado em `503` | Ausência de retry em geral: a janela de observação é curta. A ausência de retry é atribuída aos **testes versionados** (abaixo). |
| Spring/backend sem resposta | Proxy em modo de retenção (**o Spring não foi acionado**); BFF responde `504 TEMPO_ESGOTADO` em 30.016 ms (prazo padrão de 30 s do BFF) | O prazo de 30 s do BFF produz `504` em ≈ 30 s | **Não** demonstra cancelamento remoto, nem comportamento do Spring ou da Groq. |
| Cliente não conclui o envio | `408 ENVIO_EXPIRADO` em 30.034 ms | Prazo de envio do BFF | — |
| Cancelamento do cliente (`F-cancel`, entrada 1) | Cliente destrói a requisição após 1,5 s; o proxy marcou `abortada=true` | Apenas que o cliente abortou e que o proxy não havia respondido | **Não** comprova que o BFF fechou a conexão com o proxy: o predicado `abortada` é verdadeiro sempre que o evento `close` da requisição de entrada ocorre antes de a resposta ser encerrada, e esse evento também ocorre ao término da leitura do corpo no Node (observado na revisão R1-A1 com Node v22.23.1: `end` e `close` com 1 ms de diferença, cliente ainda conectado 500 ms depois, resposta não encerrada). Como o proxy retém a requisição, o predicado é satisfeito sem cancelamento. |
| Nova requisição depois do cancelamento (`F-cancel`, entrada 2) | `200` | Que o BFF continuou atendendo | **Não** comprova liberação de vaga: o limite de concorrência é 2 e a primeira requisição **nunca chegou ao Spring**; com uma vaga ainda livre, a requisição seguinte seria atendida mesmo se a primeira vaga vazasse. |
| Ausência de retry após o `504` (`F-cancel`, entrada 4) | Predicado: `proxy.registros.filter(p => p.hash).length >= 1`, sobre registros **acumulados** no bloco F | Nada além de que ao menos uma requisição foi registrada (por construção do script, o bloco registra três requisições com corpo: a cancelada, a bem-sucedida e a do `504`; o predicado seria verdadeiro com uma) | **Não** comprova uma única tentativa por operação. **Não é evidência de ausência de retry.** |

**Evidências de cancelamento local, *timeout* e ausência de retry nos testes versionados** (executados nas suítes da E1 e repetidos pela auditoria R1):

- **Cancelamento local e liberação de vaga (BFF).** `frontend/tests/transcricao-handler.test.ts`:
  - `interrompe a leitura quando o cliente aborta durante o upload e libera a vaga`: admissão com **limite de uma transcrição simultânea**, resposta `499` e requisição seguinte com `200`;
  - `propaga o cancelamento do cliente ao backend enquanto aguarda a resposta e libera a vaga`: o servidor HTTP **local de teste** observou o fechamento da conexão (`cancelamentosObservados() === 1`, com uma única requisição recebida) e, com limite de uma transcrição simultânea, a requisição seguinte obteve `200`;
  - `não aciona o backend nem consome quota quando o cliente já abortou antes do envio`.
  - `frontend/tests/http/transcricao-http.test.ts` (`next start` real contra *upstream* falso): `propaga ao backend o cancelamento do cliente feito enquanto aguarda a resposta` (`cancelamentosObservados() === 1`).
  - **Alcance:** o fechamento da conexão foi observado em um servidor HTTP local de teste. **Não** se estende ao Spring nem à Groq.
- **`504` do BFF, sem retry.** `transcricao-handler.test.ts`, `expira com 504 quando o backend demora além do prazo, sem retry, e observa o cancelamento no backend` (`timeoutMs: 150`; uma única requisição ao *upstream*; uma observação de cancelamento).
- **Ausência de retry (contagem de chamadas por operação).**
  - BFF, `transcricao-handler.test.ts`: os testes `responde 502 e não repete o POST quando o backend encerra a conexão sem responder`, `… reseta a conexão durante o upload` e `… a resposta é interrompida no meio do corpo` (`recebidasIniciadas() === 1` em cada um), além do teste de `504` acima.
  - Adaptador Groq, `backend/src/test/java/br/com/pavanello/prehospitalar/ocorrencia/infrastructure/transcricao/groq/GroqTranscricaoAdapterTest.java`: `enviaUmaUnicaRequisicaoPostParaOEndpointConfigurado`, `classificaErrosDoFornecedorSemRepetirNemVazarDetalhes`, `esgotaOPrazoQuandoOFornecedorNaoResponde`, `oPrazoTotalTambemCobreALeituraLentaDoCorpo`, `classificaConexaoEncerradaAntesDaRespostaSemRepetir` e `classificaConexaoEncerradaNoMeioDoCorpoSemRepetir`, todos com `servidor.requisicoes().size() == 1`.
- **Sem evidência de interrupção remota.** Nenhuma das evidências acima observa interrupção de trabalho no Spring ou na Groq. O cancelamento é local, como os contratos já ressalvam, e HTTP 499 não é tratado como resposta pública garantida.

### 6.6 Concorrência e quotas

Parâmetros: BFF com os **padrões documentados no contrato do BFF** (2 simultâneas, 6 por minuto, 100 por dia; o harness não os alterou). Spring do harness principal com concorrência padrão `2`, `TRANSCRICAO_HTTP_MAX_PER_MINUTE=600` e `TRANSCRICAO_HTTP_MAX_PER_DAY=10000`; Spring do caso `J-quota` com `TRANSCRICAO_HTTP_MAX_PER_MINUTE=2`. Simulador com atraso de 1,2 s nos casos de concorrência.

| Caso | Resultado |
| --- | --- |
| 3 requisições simultâneas no BFF | `200, 200, 429 CONCORRENCIA_EXCEDIDA` (sem `Retry-After`) |
| Quota por minuto do BFF (6/min) | Sequência de seis requisições seguintes: `200, 200, 200, 200, 429, 429` (seis admitidas no total, contando as duas do caso anterior); o predicado exige apenas a presença de um `429`. Requisição seguinte: `429 QUOTA_EXCEDIDA` com `Retry-After` inteiro positivo (59 s observado) |
| 3 requisições simultâneas direto no Spring | `200, 200, 429 CONCORRENCIA_EXCEDIDA`; **uma** requisição posterior, feita depois da conclusão das duas primeiras, obteve `200`. Isso demonstra a readmissão de **pelo menos uma vaga**. O teste versionado `TranscricaoHttpIntegrationTest.rejeitaATerceiraTranscricaoSimultaneaELiberaAsVagasAoConcluir` tem a mesma estrutura (duas em curso, a terceira com `429 CONCORRENCIA_EXCEDIDA`, as duas concluídas com `200` e **uma única** chamada posterior com `200`) e comprova o mesmo. **Não** demonstra, de forma independente, a disponibilidade simultânea de duas vagas após a conclusão. |
| Spring com 2/min via BFF | `200, 200, 429 QUOTA_EXCEDIDA`; o cliente observou `Retry-After: 60`. O predicado do harness exigia apenas um inteiro positivo e **não** comparava o cabeçalho com o valor retornado pelo Spring; portanto o harness sozinho **não** comprova a equivalência dos valores. A preservação do valor do cabeçalho vem do teste versionado `frontend/tests/transcricao-handler.test.ts` (`preserva Retry-After válido somente na quota`, linha 495: *upstream* falso responde `429 QUOTA_EXCEDIDA` com `Retry-After: 42` e o BFF devolve `42`; o mesmo arquivo verifica o descarte de valores inválidos e a omissão em `CONCORRENCIA_EXCEDIDA` e `503`) |

Os limites e as quotas são **locais, em memória, por instância**, e servem como proteção limitada de laboratório. **Não** constituem mitigação suficiente para exposição pública (sem proteção contra ataques volumétricos ou conexões lentas; exigem limites em proxy reverso).

### 6.7 BFF desabilitado ou mal configurado

Sem variáveis; habilitado sem origens; origem inválida na lista (`*`); valor não literal (`TRUE`): todos `503 SERVICO_NAO_CONFIGURADO`, sem nova requisição no proxy (backend não acionado).

### 6.8 Privacidade e persistência

- Os 20 logs de processos da execução (8 do Spring e 12 do BFF) foram varridos em busca de seis marcadores específicos (marcador do áudio, texto transcrito sintético, chave Groq fictícia, cookie sintético, token sintético e corpo de erro do fornecedor): nenhum foi encontrado. A varredura cobre esses marcadores e esses logs; não é uma auditoria geral de logs.
- Nenhuma linha foi criada no banco (contagem de linhas das tabelas do schema `public`, exceto o histórico do Flyway: somente `ocorrencias`, `0` antes e depois). Não foi executada busca por arquivos temporários no sistema de arquivos; a ausência de persistência de áudio em disco decorre do código (leitura em memória) e dos testes existentes, não de uma varredura desta etapa.
- **Texto aplicado e registro.** Quando a transcrição é aplicada à descrição e o cidadão confirma o registro, esse texto passa a integrar a ocorrência persistida pelo fluxo normal de registro. Isso **não** é persistência do áudio nem da transcrição temporária: o áudio, o texto em revisão e o estado da aplicação são descartados após o registro confirmado.

## 7. Reprodutibilidade e rastreabilidade das 81 entradas

Esta seção usa apenas informações verificáveis nos artefatos da E1 (script, resultados, logs) e nos arquivos do repositório. O que não pôde ser reconstruído fielmente está declarado.

### 7.1 Componentes executados

| Componente | Detalhe |
| --- | --- |
| Servidor Next.js real | `next start` (Next.js 16.4.5, `NODE_ENV=production`), em `127.0.0.1`, porta livre sorteada, **uma instância por grupo de casos** (B1, C1, D1, E1, F1, G1, H1, J1, K0–K3). Requer build de produção prévio em `frontend/`. |
| Aplicação Spring Boot real | `java -jar backend/target/pre-hospitalar-api-0.0.1-SNAPSHOT.jar` (o harness escolhe `pre-hospitalar*.jar`, exceto `*original*`). Instâncias: A1–A6 (estados de configuração), `B-integrado` (grupos B a I e L) e `J-quota`. |
| PostgreSQL descartável | `postgres:17` no Docker Engine, porta publicada em `127.0.0.1`, usuário, banco e senha aleatórios, removido ao final (`docker rm -f`). |
| Simulador HTTP local da Groq | Servidor Node em loopback, modos `ok`, `atraso`, `status`, `vazio` e `pendurar`; registra cabeçalhos e corpo de cada requisição. |
| Proxy intermediário de observação | Servidor Node em loopback entre BFF e Spring (seção 4); modos normal e retenção. |
| Cliente | O próprio script (`node:http`), não um navegador. |

### 7.2 Fluxo de requisições

Cliente → BFF (`POST /api/v1/transcricoes`, com cabeçalho `Origin` sintético) → proxy intermediário → Spring → `GroqTranscricaoAdapter` → simulador Groq. Para o grupo I, cliente → Spring direto. Para `J-quota`, uma segunda cadeia completa (Spring com 2/min, novo proxy e novo BFF).

### 7.3 Variáveis e valores sintéticos (somente nomes e valores não secretos)

| Alvo | Variável / argumento | Valor usado |
| --- | --- | --- |
| Spring (todos) | `SERVER_PORT`, `DB_URL`, `DB_USERNAME`, `DB_PASSWORD` | Porta livre sorteada; credenciais do PostgreSQL descartável (aleatórias; **não registradas**) |
| Spring (todos) | `OIDC_ISSUER_URI`, `OIDC_JWK_SET_URI`, `OIDC_AUDIENCES`, `OIDC_AUTHORIZED_PARTY`, `OIDC_MINIMUM_ACR` | Valores sintéticos (`.invalid`, `api-sintetica`, `cliente-sintetico`, `2`) |
| Spring (B a I, J) | `TRANSCRICAO_HTTP_ENABLED`, `GROQ_TRANSCRICAO_ENABLED` | `true` |
| Spring (B a I, J) | `GROQ_API_KEY` | Chave fictícia gerada a cada execução (**não registrada**) |
| Spring (B a I, J) | `GROQ_TRANSCRICAO_TIMEOUT` | `2s` (padrão `20s`) |
| Spring (B a I) | `TRANSCRICAO_HTTP_MAX_PER_MINUTE` / `TRANSCRICAO_HTTP_MAX_PER_DAY` | `600` / `10000` |
| Spring (J) | `TRANSCRICAO_HTTP_MAX_PER_MINUTE` | `2` |
| Spring (B a J) | `--app.transcricao.groq.endpoint` | `http://127.0.0.1:<porta do simulador>/openai/v1/audio/transcriptions` |
| Spring (A1–A6) | `TRANSCRICAO_HTTP_ENABLED`, `GROQ_TRANSCRICAO_ENABLED`, `GROQ_API_KEY` e `--app.transcricao.groq.endpoint` | Combinações da seção 6.1 (`sim`, ausente, endpoint `http://api.groq.com/…`) |
| BFF (B a J) | `BFF_TRANSCRICAO_ENABLED` / `BFF_TRANSCRICAO_ALLOWED_ORIGINS` | `true` / `https://relato.laboratorio.test:8443` (origem sintética) |
| BFF (K0–K3) | mesmas variáveis | Ausentes; só `ENABLED`; origem + `*`; `TRUE` com origem válida |
| BFF | `BACKEND_API_ORIGIN` | `http://127.0.0.1:<porta do proxy>` |
| BFF | `NODE_ENV`, `NEXT_TELEMETRY_DISABLED` | `production`, `1` |

Prazos do BFF (30 s) e quotas do BFF (2 simultâneas, 6/min, 100/dia) são os padrões do contrato; **o harness não os configurou**. A concorrência do Spring (2) também é o padrão.

### 7.4 Comandos essenciais

Reconstruídos a partir do script e dos logs. A **linha de comando exata** usada na E1 para iniciar o harness **não está registrada**; o script lê `RAIZ` e `SCRATCH` do ambiente e usa *top-level await* (módulo ESM).

```
# PostgreSQL descartável (usuário, banco e senha aleatórios)
docker -H unix:///var/run/docker.sock run -d --rm --label tcc.ia017=descartavel \
  -e POSTGRES_PASSWORD=<aleatória> -e POSTGRES_DB=<aleatório> -e POSTGRES_USER=<aleatório> \
  -p 127.0.0.1::5432 postgres:17

# Spring (variáveis da seção 7.3; endpoint do simulador como argumento)
java -jar backend/target/pre-hospitalar-api-0.0.1-SNAPSHOT.jar --app.transcricao.groq.endpoint=http://127.0.0.1:<porta>/openai/v1/audio/transcriptions

# BFF (executado a partir de frontend/, após build de produção)
node node_modules/next/dist/bin/next start --hostname 127.0.0.1 --port <porta>

# Harness (reconstrução; linha original não registrada)
RAIZ=<raiz do repositório> SCRATCH=<diretório de saída> node integracao.mjs
```

Dependências de execução: Node v22.23.1; Java 25; Docker Engine com a imagem `postgres:17`; jar do backend já construído (a origem do jar não está registrada nos artefatos); build de produção do frontend (o `next build` do `npm run test:http` rodou às 11:15, antes do harness às 11:17, mas o comando de build efetivamente usado para o harness não está registrado).

**Cenários repetíveis a partir do repositório (sem o harness).** Frontend: `npm --prefix frontend run test -- tests/transcricao-handler.test.ts` (executado na revisão R1-A1: 104 testes aprovados em 2,7 s) e `npm --prefix frontend run test:http` (executado na E1: 89 aprovados). Backend: classes citadas na seção 6.5 pelo filtro padrão do Surefire (`./mvnw -Dtest=<Classe> test`; **comando não executado nesta correção**; `TranscricaoHttpIntegrationTest` e a suíte completa dependem de Docker).

### 7.5 Natureza das 81 entradas, por grupo

Classificação feita na revisão R1-A1 a partir da leitura do script; uma entrada que combina critérios foi classificada pelo critério principal. Total: **5** entradas de inicialização ou saída de processo, **54** asserções sobre a resposta recebida pelo cliente (status, código, cabeçalhos, corpo ou tempo; algumas conjugadas com observação no proxy), **20** observações laterais no proxy ou simulador (hash, cabeçalhos, contagem de chamadas, conteúdo do multipart) e **2** varreduras de artefatos.

| Grupo | Entradas | Resultado | Natureza e observações |
| --- | --- | --- | --- |
| A-config | 8 | 8 `OK` | **1** confirmação de inicialização sem predicado próprio; **4** saídas de processo ≠ 0; **2** respostas `401`; **1** contador do simulador (acumulado, `0`). |
| B-fluxo | 24 | 24 `OK` | 3 formatos × 8 asserções do mesmo mecanismo (9 sobre a resposta, 15 laterais: hash no proxy, `Content-Type` no proxy, cabeçalhos no proxy, multipart no simulador, credenciais no fornecedor). Mesmo código para os três formatos. |
| C-limites | 5 | 5 `OK` | Respostas e hash no proxy; o predicado de 2 MiB + 1 com `Content-Length` aceita `413` ou `0` (seção 6.4). |
| D-validacao | 12 | 12 `OK` | 11 sobre a resposta; 1 lateral (rejeições de `Origin` não acionam o Spring). |
| E-erros | 6 | 6 `OK` | 5 sobre a resposta; 1 lateral (contagem de chamadas ao simulador na janela da requisição). |
| F-cancel | 4 | 4 `OK` | 2 sobre a resposta (`200` posterior e `504`); 2 laterais com predicados **insuficientes** (`abortada`, `>= 1`). Ver 6.5. |
| G-envio | 1 | 1 `OK` | `408` em 30.034 ms. |
| H-quotas | 3 | 3 `OK` | Concorrência, quota por minuto (predicado `includes(429)`) e `Retry-After`. |
| I-spring | 11 | 11 `OK` | Spring direto: segurança, 413, concorrência e liberação. |
| J-quota | 1 | 1 `OK` | Quota do Spring propagada pelo BFF (`429 QUOTA_EXCEDIDA`; `Retry-After: 60` observado, predicado de inteiro positivo; preservação do valor nos testes versionados, seção 6.6). |
| K-bff-config | 4 | 4 `OK` | `503 SERVICO_NAO_CONFIGURADO` sem requisição nova no proxy. |
| L-privacidade | 2 | 2 `OK` | Varredura de 20 logs por seis marcadores; contagem de linhas no banco. |
| **Total** | **81** | **81 `OK`, 0 falhas** | |

**Integração efetiva comprovada pelo harness:** B (resposta `200` por BFF, proxy, Spring, adaptador e simulador), C, D, E, H, I, J e K. **O que depende dos testes versionados:** ausência de retry por operação, cancelamento local e liberação de vaga, bytes da parte `file`.

### 7.6 Evidências por grupo e correspondência com os testes versionados

| Tema | Harness E1 | Testes versionados |
| --- | --- | --- |
| Bytes preservados | SHA-256 cliente × proxy; multipart no simulador contém a sequência | `transcricao-handler.test.ts`, `http/transcricao-http.test.ts`, `GroqTranscricaoAdapterTest` (parte `file`) |
| Limites 2 MiB | Seção 6.4 | `transcricao-handler.test.ts` (grupo `limite e leitura do corpo`), `http/transcricao-http.test.ts`, `TranscricaoHttpIntegrationTest` |
| Origin, formato, desabilitação | Grupos D e K | `transcricao-handler.test.ts`, `transcricao-rota.test.ts`, `transcricao-formato-e-admissao.test.ts` |
| Concorrência e quota | Grupos H, I e J | `transcricao-handler.test.ts` (grupo `controle de concorrência e quotas`), `TranscricaoHttpIntegrationTest`, `AdmissaoTranscricaoTest` |
| Retry, cancelamento, timeout | Seção 6.5 (limitado) | Seção 6.5 (arquivos e testes citados) |

### 7.7 Limitações do harness

- Script **não versionado** e **não reexecutado** na correção documental (escopo exclusivamente documental).
- Predicados com limitações já descritas: A1 (confirmação sem predicado), A2–A6 (causa não verificada pelo predicado), C `2 MiB + 1 com Content-Length` (aceita `status 0`), E retry (janela de 500 ms), F `abortada` (verdadeiro após o fim da leitura do upload), F `>= 1` (acumulado), H `includes(429)`, J `Retry-After` (inteiro positivo, sem comparação com o valor do Spring), B multipart (presença da sequência, sem SHA-256 da parte `file`).
- O proxy bufferiza o corpo inteiro antes de encaminhar; em modo de retenção, o Spring não é acionado.
- O Spring `B-integrado` e o simulador (`groq.modo`) são compartilhados entre os grupos B a I; o estado de um grupo pode influenciar o seguinte (quotas altas no Spring mitigam esse efeito).
- Cliente é script HTTP, não navegador. Áudios sintéticos. Sem Groq real, sem HTTPS real, sem proxy reverso real.
- A varredura de privacidade cobre seis marcadores em 20 logs; não varre o sistema de arquivos.
- A primeira execução do script (interrompida por defeito do próprio script) não foi preservada.

### 7.8 Localização temporária das evidências originais

Fora do repositório, em diretório temporário da sessão (volátil: pode ser removido pelo sistema; **não** versionado e **não** copiado para o repositório nesta correção):

`/tmp/claude-1000/-home-pavanellodev-DevProjects-sistema-apoio-pre-hospitalar/bc248550-dceb-4c0d-909b-6b19cb42a72a/scratchpad/`

| Arquivo | Conteúdo | SHA-256 |
| --- | --- | --- |
| `harness/integracao.mjs` | Script de integração | `a19710c16e27821baa66502349e93cb70f2af326c031ceca8c4858636e93931e` |
| `integracao-resultados.json` | As 81 entradas (`grupo`, `nome`, `ok`, `detalhe`) | `c3cc5472f14d19e9245eb96e4e7f551366ce13451b7e828ebb859db3fac1215a` |
| `integracao.out` | Saída padrão do harness | `3c1feb0fae171d1543856139762a0db77c5d9c09d42413db39dabdb2e1c781e6` |
| `spring-*.log` (8), `bff-*.log` (12) | Logs dos processos do harness | — |
| `backend-verify.log`, `backend-verify2.log` | Primeira (falha) e segunda (sucesso) execuções do Maven | — |
| `fe-test.log`, `fe-test2.log`, `fe-http.log`, `fe-lint*.log`, `fe-tc*.log` | Execuções do frontend | — |
| `pagina-390x844.png`, `pagina-1280x800.png` | Capturas do Firefox headless | — |

O auditor R1 recuperou esses artefatos antes desta revisão. Se o diretório não existir mais, as afirmações da seção 6 que dependem do harness só podem ser verificadas recriando o script; as que dependem dos testes versionados continuam repetíveis.

## 8. Fluxo do cidadão e navegadores

### 8.1 Verificado por testes jsdom (simulados, **não** navegador real)

Os testes `relato-audio-*.test.ts(x)` (aprovados na seção 5) cobrem, com `MediaRecorder`, `getUserMedia` e `fetch` simulados: gravar, parar, reproduzir, transcrever, revisar, editar, acrescentar/substituir, aplicação explícita e não duplicada; descrição vazia e preenchida; cancelamento durante gravação e transcrição; permissão negada (`NotAllowedError`, `NotFoundError`); formato fora do contrato; limites de duração e de 2 MiB; erro do serviço; registro recusado, resultado indeterminado (HTTP 502, 201 com corpo inválido, *timeout*); descarte de áudio, texto original, texto editado e estado da aplicação após **registro confirmado**; preservação do trabalho em falhas e resultados incertos; formulário manual utilizável sem suporte a gravação; nenhuma transcrição altera a descrição nem registra a ocorrência.

### 8.2 Navegador real

| Item | Resultado |
| --- | --- |
| Renderização do formulário em Firefox 160 headless (390×844 e 1280×800), servida por `next start` | **Executado.** A seção "Relato por áudio (opcional)" e o botão **Gravar relato por áudio** aparecem; sem rolagem horizontal; o aviso de protótipo e de urgência (192) é exibido. Captura de tela inspecionada visualmente, não versionada. |
| `MediaRecorder`, permissão do microfone, MIME efetivo, reprodução do Blob | **Não executado** (sem autorização de microfone real; sem Playwright/WebDriver). |
| Navegação por teclado, aplicação explícita e limpeza em navegador real | **Não executado.** Teclado coberto apenas em jsdom. |
| Comportamento sob HTTPS | **Não executado** (a página foi servida em `http://127.0.0.1`, contexto seguro, sem TLS). |
| Safari / iPhone / PWA instalada | **Não executado.** Ver seção 12. |

## 9. Pendências P3 tratadas

### 9.1 Caractere nulo na descrição manual — **reproduzido e corrigido** (correção aprovada na auditoria R1)

- **Reprodução (antes da correção).** `combinarDescricao` só verificava o caractere nulo no texto transcrito. Com a descrição manual `"antes\0depois"` e a opção **Acrescentar**, a aplicação retornava sucesso e o texto era aplicado; a recusa só vinha depois, na validação do registro (`FORMATO_INVALIDO`). Foi comprovado em teste unitário e em teste de interface.
- **Correção mínima.** `frontend/src/features/ocorrencias/relato-por-audio/aplicacao-da-transcricao.ts:33`: a verificação passou a incidir sobre a **descrição resultante** (após remover espaços das extremidades como a validação do registro), mantendo a ordem anterior (antes do limite). A mensagem em `revisao-da-transcricao.tsx:47` passou a mencionar "o texto ou a descrição". Nenhuma regra da validação da descrição nem contrato foi alterado. Ao substituir, a descrição anterior é descartada e não interfere.
- **Testes acrescentados (três).** Em `relato-audio-aplicacao-texto.test.ts`: (1) `ao acrescentar, recusa caractere nulo já presente na descrição manual, como a validação do registro` e (2) `ao substituir, o caractere nulo da descrição manual é descartado junto com ela`. Em `relato-audio-revisao.test.tsx`: (3) `não confirma a aplicação ao acrescentar quando a descrição manual contém caractere nulo`.
- **Contraprova RED (função original).** A auditoria R1 executou os testes contra a função original: **dois falharam** (o unitário de **Acrescentar** e o de interface) e o de **Substituir passou nas duas versões**. O teste de Substituir **não é contraprova**: registra regra que a correção preserva (a descrição anterior é descartada e não interfere). A análise do diff é consistente com esse resultado (a versão original só verificava o texto transcrito e, no modo substituir, a descrição não participa do resultado). O log do RED da E1 não está entre os artefatos recuperados. Os três testes passam com a correção (suíte de 2.206 testes da seção 5).

### 9.2 Contrato HTTP desatualizado — **corrigido**

`docs/contratos/transcricao-audio-http.md`: removido "IA-01.6 ainda não implementada" e "nesta etapa existe apenas o trecho da API"; a seção 12 passou a descrever BFF, IA-01.5 e IA-01.6 como implementados (título renomeado para "Responsabilidades dos demais componentes"). Também ajustados: `README.md` (pendência da validação integrada; duas frases que afirmavam "não há transcrição de áudio" em seções sobre o relato estruturado) e `docs/contratos/transcricao-audio-pwa.md` (referência a este relatório e ao comportamento do caractere nulo).

## 10. Achados

Classificação: P0 bloqueante grave; P1 defeito grave; P2 defeito relevante; P3 melhoria ou ressalva. Os identificadores `P3-A` a `P3-E` desta tabela são os da **E1**; os achados da auditoria R1 são citados como `R1-P3-A` a `R1-P3-D` na seção 15.

| Id | Sev. | Descrição | Local | Impacto | Estado |
| --- | --- | --- | --- | --- | --- |
| P3-A | P3 | Aplicação do texto com NUL na descrição manual confirmava sucesso antes de a validação rejeitar | `aplicacao-da-transcricao.ts:33` | Falsa confirmação ao cidadão; nenhum dado perdido | **Corrigido** (seção 9.1) |
| P3-B | P3 | Referências desatualizadas sobre o estágio da IA-01 | `transcricao-audio-http.md` (linhas 30 e 169 originais); `README.md` | Documentação contraditória | **Corrigido** (seção 9.2) |
| P3-C | P3 | **Observação:** durante a execução paralela do frontend com a suíte backend, 6 testes falharam (3 *timeouts* de 5 s e 3 falhas de consulta ao DOM, seção 5). **Execução separada posterior:** passou integralmente (54 arquivos, 2.206 testes). **Hipótese:** contenção de recursos, compatível com os resultados. **Não isolado:** a causa específica das três falhas de consulta ao DOM; não se afirma causa raiz para os seis casos. Nenhuma investigação adicional foi feita | `frontend/tests/relato-audio-formulario.test.tsx`, `relato-audio-revisao.test.tsx` | Possíveis falsos negativos ao executar a suíte em paralelo com outra carga pesada | **Não alterado** (fora do escopo). Prática adotada: executar a suíte frontend separadamente da backend |
| P3-D | P3 | **Dependência ambiental:** a suíte backend completa exige um daemon Docker acessível e preparado com as imagens usadas pelos testes Keycloak reais (`postgres:17.11` e `quay.io/keycloak/keycloak:26.8.1`). **Observação nesta máquina:** o Docker Engine selecionado inicialmente não possuía essas imagens (7 erros em 7 classes, seção 2); o Docker Desktop as possuía, e a seleção dele por `DOCKER_HOST` no processo Maven permitiu concluir a suíte. O Docker Desktop foi a solução **deste** ambiente, não um requisito da suíte | `IdentidadeDescartavel.java:213` (mensagem existente) | Falha enganosa quando o daemon selecionado não tem as imagens | **Documentado** (seção 2); sem alteração de configuração Docker |
| P3-E | P3 | Roteiro de HTTPS no iPhone depende de Caddy local não versionado; só há o `proxy-https.mjs` versionado, com limite de inatividade de origem de 30 s (igual ao prazo do BFF) | `infra/int01/proxy-https.mjs` | Reprodutibilidade do ambiente do iPhone | **Informado**; sem alteração |

**Nenhum achado P0, P1 ou P2 foi identificado.**

## 11. Casos não executados e condições para autorização

| Caso | Condição para executar |
| --- | --- |
| Integração com a **Groq real** (qualidade, latência, limites do fornecedor, `429`/`5xx` reais, formatos aceitos de fato) | Autorização explícita para consumir a API, chave própria fora do repositório, áudio exclusivamente sintético, ambiente local controlado e orçamento/limite definidos |
| Interrupção efetiva do trabalho no Spring e na Groq após cancelamento do cliente | Não verificada; os contratos já ressalvam que o cancelamento é local. Exigiria instrumentar o backend e a Groq real |
| Compatibilidade de codecs reais e do `MediaRecorder` com os formatos aceitos | Gravação em navegador real; as amostras sintéticas não a comprovam |
| Gravação, MIME efetivo e reprodução em navegador real (Chrome, Firefox, Safari) | Autorização de acesso ao microfone real; navegador/driver disponível (hoje ausentes) |
| Safari/iPhone e PWA instalada | Dispositivo físico, CA local confiável no iPhone, HTTPS local (Caddy ou `proxy-https.mjs`) com origem incluída em `BFF_TRANSCRICAO_ALLOWED_ORIGINS`, e execução do roteiro da seção 12 |
| Perda de conexão (sem conexão ao iniciar e durante a operação) e resultado indeterminado do registro em dispositivo real | Passos 20 a 27 do roteiro da seção 12 |
| Execução do BFF em HTTPS real e atrás de proxy reverso com limites | Ambiente HTTPS local configurado pelo operador |
| Ataques volumétricos e conexões lentas | Fora do escopo; exigiria proxy reverso com limites |
| Varredura de arquivos temporários do sistema | Não executada nesta etapa |

## 12. Roteiro manual Safari/iPhone

**Nenhum item abaixo foi executado.** Registrar resultado, data, versão do iOS e do Safari, e usar apenas áudio sintético (leitura de um texto fictício). Pré-requisitos: backend e BFF com a transcrição habilitada e apontados para um **simulador** (ou, com autorização, para a Groq real); origem HTTPS do laboratório em `BFF_TRANSCRICAO_ALLOWED_ORIGINS`; CA local confiável no iPhone. Para os passos 20 a 27, o operador também precisa acessar os logs do BFF e do backend e conferir, **por um meio independente e autorizado** no ambiente de laboratório (por exemplo, painel profissional autenticado ou consulta ao banco descartável), se uma ocorrência foi criada: a PWA do cidadão não possui tela de consulta do registro. Para o cenário B (passos 22 a 25), o simulador deve responder com atraso suficiente para manter a requisição pendente enquanto a rede é desligada (inferior aos prazos de 30 s do BFF e de 35 s da PWA, para que o desfecho observado dependa da perda de conexão e não do prazo).

| # | Passo | Resultado esperado | Resultado obtido |
| --- | --- | --- | --- |
| 1 | Abrir a origem HTTPS no **Safari** | Sem aviso de certificado; formulário carregado | |
| 2 | Conferir a seção "Relato por áudio (opcional)" | Botão **Gravar relato por áudio** visível; formulário manual intacto | |
| 3 | Tocar em **Gravar relato por áudio** | Pedido de permissão do microfone **somente agora** | |
| 4 | Conceder permissão e gravar ~10 s | Indicador de gravação; botões Parar e Cancelar | |
| 5 | Registrar o **MIME efetivo** (anotar: esperado `audio/mp4`) | MIME aceito pelo contrato; se não, mensagem de indisponibilidade | |
| 6 | Parar e **reproduzir** o áudio | Player nativo reproduz | |
| 7 | Tocar em **Transcrever áudio** | Texto exibido para revisão; descrição **inalterada** | |
| 8 | Editar o texto transcrito | Descrição inalterada; nenhuma nova requisição | |
| 9 | Com descrição vazia: **Usar na descrição**; com descrição preenchida: escolher **Acrescentar** ou **Substituir** e **Aplicar à descrição** | Aplicação só após a ação; sem registro automático | |
| 10 | Conferir a descrição final | Texto esperado, sem duplicação | |
| 11 | Preencher telefone e endereço e **Registrar ocorrência** | Confirmação de registro | |
| 12 | Após a confirmação | Áudio, player e texto em revisão **descartados**; formulário pronto para nova ocorrência | |
| 13 | Repetir com **Cancelar** durante a gravação | Microfone liberado (indicador do Safari desligado); nada enviado | |
| 14 | Repetir com **Cancelar** durante a transcrição | Mensagem informa que o serviço pode já ter processado o áudio | |
| 15 | Negar a permissão do microfone | Mensagem clara; formulário manual continua utilizável | |
| 16 | Gravar além de 60 s | Encerramento no limite, áudio preservado | |
| 17 | Registro recusado (por exemplo, telefone inválido) | Áudio e texto **preservados** | |
| 18 | Adicionar à Tela de Início, **fechar** e **reabrir** a PWA | Abre em modo de aplicativo; **nenhum** áudio nem texto persistido da sessão anterior; pedir o microfone de novo funciona | |
| 19 | Com a transcrição desabilitada no BFF | Gravação funciona; transcrição informa indisponibilidade | |
| 20 | **Cenário A: sem conexão ao iniciar a transcrição.** Com uma gravação pronta e a descrição manual preenchida, desligar a rede do iPhone (modo avião, ou Wi-Fi sem dados móveis) **antes** de tocar em **Transcrever áudio**; em seguida, tocar em **Transcrever áudio** | Mensagem de falha de conexão ("Não foi possível enviar o áudio: falha de conexão. Verifique a rede e tente novamente." ou a do prazo esgotado); **descrição manual, gravação e player preservados**; nenhum envio automático | |
| 21 | **Recuperação após o cenário A.** Restabelecer a rede e aguardar; observar os logs do BFF | **Nenhuma** requisição automática ao reconectar; a transcrição só ocorre por ação explícita (**Transcrever áudio** ou tentar novamente); descrição e gravação continuam preservadas | |
| 22 | **Cenário B: conexão perdida durante a operação (início).** Com a rede ativa, uma gravação pronta, a descrição manual preenchida e o simulador com atraso, tocar em **Transcrever áudio**. Confirmar que a operação está **pendente** (a interface indica transcrição em andamento e os logs do BFF registram a requisição recebida, sem resposta) | Operação pendente observada antes de qualquer interrupção; descrição manual, gravação e player ainda presentes | |
| 23 | **Cenário B: interrupção.** Enquanto a transcrição está pendente, desligar a rede do iPhone. Observar a interface até que apresente uma resposta ou o prazo local (35 s) se esgote; anotar a mensagem e o tempo decorrido | A interface sai do estado pendente com uma mensagem de falha de conexão, de serviço sem resposta a tempo ou de prazo local esgotado (que informa que o serviço pode ter processado o áudio). **Não** presumir que a requisição remota foi cancelada: o BFF, o backend e a Groq podem ter concluído o processamento (conferir nos logs do BFF e do backend) | |
| 24 | **Cenário B: preservação do trabalho.** Após o desfecho do passo 23, conferir áudio, player, descrição manual e a seção de revisão | **Gravação, player e descrição manual preservados** (falha de rede ou tempo esgotado não os descartam, conforme o contrato PWA). Como a transcrição só é iniciada a partir de gravação pronta ou de erro repetível, ainda não havia texto em revisão: **nenhum** texto de revisão deve surgir nem alterar a descrição, mesmo que o processamento remoto tenha terminado | |
| 25 | **Cenário B: recuperação.** Restabelecer a rede, aguardar e observar os logs do BFF | **Nenhuma** requisição automática ao reconectar; o texto de uma resposta tardia não é exibido nem aplicado; nova transcrição somente por ação explícita do cidadão (**Transcrever áudio** ou tentar novamente) | |
| 26 | **Resultado indeterminado do registro.** Com gravação, texto transcrito aplicado à descrição e telefone e endereço preenchidos, tocar em **Registrar ocorrência** e, em seguida, interromper a conexão (rede do iPhone desligada logo após o toque, ou operador interrompendo o backend). Anotar a técnica usada | Mensagem de resultado incerto ("Não foi possível confirmar o registro. A ocorrência pode ter sido registrada. Um novo envio pode criar um registro duplicado; seus dados continuam preenchidos."); **descrição manual com o texto aplicado, texto em revisão e áudio preservados**; seção de áudio **não descartada** nem remontada (descarte só após registro **confirmado**); nenhum reenvio automático | |
| 27 | **Conferência antes de qualquer nova tentativa.** Restabelecer a rede e observar os logs. O operador confere, **por um meio independente e autorizado** (painel profissional ou banco descartável do laboratório), se a ocorrência foi criada, e anota o resultado. **Somente tentar novamente após confirmar que a ocorrência não foi criada.** Se não for possível confirmar, manter o resultado como **indeterminado** e **não** submeter de novo, pois um novo envio pode duplicar a ocorrência. Se a ocorrência já existir, anotar que um novo envio a duplicaria | Nenhum reenvio automático após a reconexão; um novo envio ocorre apenas por ação explícita do cidadão e somente depois da confirmação de que a ocorrência não existe. **A conferência externa pelo operador não faz a PWA descartar áudio e texto:** a limpeza automática da seção continua vinculada à confirmação de registro (HTTP 201 com corpo válido) pelo fluxo da própria aplicação, como no passo 12 | |

## 13. Limitações, riscos residuais e restrições de uso

**Dependência do fornecedor externo.** O áudio, quando a integração real está habilitada, é enviado à Groq. A disponibilidade, a latência, a qualidade e o tratamento dos dados dependem desse terceiro e **não foram validados**. Não há validação clínica do texto transcrito.

**Riscos residuais.**

- Quotas e controle de concorrência locais, em memória, globais por instância e voláteis; sem proteção própria contra ataques volumétricos e conexões lentas.
- Validação de contêiner apenas pela assinatura inicial; não comprova integridade nem ausência de conteúdo malicioso.
- **Cancelamento é local:** os testes versionados comprovam o fechamento da conexão do BFF com um servidor HTTP local de teste e a liberação da vaga local; o trabalho no Spring ou na Groq pode continuar e **não foi observado**.
- **Ausência de retry** comprovada pelos testes versionados (seção 6.5), não pelo harness integrado.
- `504` só é produzido pelo BFF; o Spring converte toda falha externa em `503`.
- Os 81 registros do harness têm independência limitada e predicados com limitações (seção 7.5 e 7.7); o harness não é versionado e seus artefatos estão em diretório temporário.
- As amostras de áudio são sintéticas: a compatibilidade com codecs reais e o comportamento real de `MediaRecorder` (MIME, intervalo de blocos, liberação do microfone) em Safari/iOS **não foram observados**.
- A rota é anônima e protegida somente por `Origin` exato e pelos limites locais; não há CSRF próprio (sem cookies).
- **Persistência.** O fluxo de transcrição não persiste áudio. O texto aplicado à descrição e confirmado no registro passa a fazer parte da ocorrência persistida, como qualquer descrição manual.

**Restrições de uso.** Somente dados e áudios sintéticos; ambiente local controlado; backend em loopback; **não** publicar na internet; não habilitar a integração real em ambiente compartilhado; a transcrição é texto auxiliar, não diagnóstico, não classifica risco e não dispensa a revisão humana nem o atendimento de emergência (192).

## 14. Veredito

**APROVADO COM RESSALVAS.**

- Aprovado: integração BFF ↔ Spring real com fornecedor simulado (81 entradas `OK`, ver 7.5 sobre a independência), contratos e segurança verificados nos pontos da seção 6, regressões automatizadas verdes (seção 5), P3 corrigidos.
- Ressalvas: Groq real, navegador real com microfone, Safari/iPhone, PWA instalada e proxy reverso HTTPS real **não foram executados**; o cancelamento remoto não foi verificado; a ausência de retry e o cancelamento local dependem dos testes versionados; achados P3-C a P3-E permanecem abertos; o script de integração não está versionado.
- Sem P0, P1 ou P2 bloqueantes.

## 15. Registro da correção documental R1-A1

Correção exclusivamente documental de `docs/validacao-ia-01-7.md`, em 19/11/2026, sem reexecução do harness nem das suítes completas e sem alteração de código, testes ou contratos.

| Achado R1 | Correção |
| --- | --- |
| `R1-P3-A` Cancelamento e retry superestimados | Seção 6.5 reescrita (observado × demonstra × não demonstra); evidências por arquivo e teste; sem extensão ao Spring ou à Groq; `504` descrito sem apresentar cancelamento remoto; limitações em 7.7, 11 e 13 |
| `R1-P3-B` Reprodutibilidade das 81 entradas | Nova seção 7; seção 6.2 (SHA-256 entre cliente e proxy, presença no multipart, testes versionados); seção 6.4 (caso 413 e limitação do predicado); contagem do grupo A corrigida de 7 para 8 |
| `R1-P3-C` Precisão histórica e resultados | Datas de 19/11/2026; Engine 29.10.0 × Desktop 29.6.2; primeira execução do Maven registrada como falha; seis falhas do frontend descritas como 3 *timeouts* + 3 consultas ao DOM, sem causa raiz afirmada; contraprova RED do NUL com 2 de 3 testes |
| `R1-P3-D` Roteiro Safari/iPhone | Passos 20 a 23 (perda de conexão, resultado indeterminado, conferência e recuperação); nenhum apresentado como executado. Numeração ampliada para 20 a 27 na R2-A1 (seção 16) |

Itens não recuperáveis ou não reverificados, declarados nas seções indicadas: primeira execução do script (6), linha de comando exata do harness e origem do jar e do build do frontend (7.4), log do RED da E1 (9.1) e estado final dos containers pré-existentes (2).

## 16. Registro da correção documental R2-A1

Correção exclusivamente documental de `docs/validacao-ia-01-7.md`, em 19/11/2026, após a auditoria R2 (**APROVADO COM RESSALVAS**, sem P0, P1 ou P2). Não houve reexecução de testes, do harness ou de integração externa, nem alteração de código, testes, contratos ou configurações.

| Achado R2 (P3) | Correção |
| --- | --- |
| Quotas e concorrência (6.6) | Readmissão de vagas delimitada a **pelo menos uma vaga** (uma única chamada posterior à conclusão das duas); `Retry-After: 60` do `J-quota` descrito como observado com predicado de inteiro positivo, e a preservação do valor atribuída ao teste versionado `transcricao-handler.test.ts` (linha 495); ajustes correlatos em 7.5 e 7.7 |
| Precisão dos achados (10) | P3-C separado em observação, hipótese e causa não isolada; P3-D reescrito como dependência ambiental (daemon Docker acessível e com as imagens necessárias), com o Docker Desktop apresentado como solução daquele ambiente |
| Roteiro Safari/iPhone (12) | Cenário A (sem conexão ao iniciar) e cenário B (conexão perdida durante a operação) distinguidos; critério de nova tentativa após resultado indeterminado com conferência independente; conferência externa distinguida da limpeza automática da PWA; passos 20 a 27; nenhum apresentado como executado |
