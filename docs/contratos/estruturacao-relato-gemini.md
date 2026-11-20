# Adaptador Gemini para `ESTRUTURACAO_RELATO` — IA-02.2

Este documento descreve o comportamento **efetivamente implementado** na etapa IA-02.2 (branch `feat/ia-02-estruturacao-relato-json`): o adaptador de infraestrutura que implementa a porta `ServicoEstruturacaoRelato` da IA-02.1 usando o Google Gen AI Java SDK. Todos os exemplos e testes usam dados fictícios.

> **Escopo e validação.** Esta etapa foi exercitada **somente contra um servidor HTTP simulado em loopback**, que reproduz o protocolo REST do SDK. **Nenhuma chamada foi feita à API real do Gemini** e nenhuma credencial real foi usada. Os testes simulados provam o comportamento do adaptador e do SDK diante de respostas conhecidas; **não** provam que o fornecedor real aceita o schema, produz extrações corretas, respeita os limites ou responde nos prazos configurados. A validação real é da IA-02.4. A integração permanece **desabilitada por padrão** e **não** está exposta por HTTP nem ligada ao registro de ocorrências (IA-02.3).

## Sumário

1. [Arquitetura](#1-arquitetura)
2. [Dependência e versão](#2-dependência-e-versão)
3. [Configuração](#3-configuração)
4. [Schema candidato do fornecedor](#4-schema-candidato-do-fornecedor)
5. [Instruções ao modelo](#5-instruções-ao-modelo)
6. [Limites e validação do candidato](#6-limites-e-validação-do-candidato)
7. [Falhas](#7-falhas)
8. [Timeout e retry](#8-timeout-e-retry)
9. [Privacidade e segurança](#9-privacidade-e-segurança)
10. [Limitações do SDK](#10-limitações-do-sdk)
11. [Testes](#11-testes)
12. [Dependências da validação real](#12-dependências-da-validação-real)

## 1. Arquitetura

Pacote: `br.com.pavanello.prehospitalar.ocorrencia.infrastructure.estruturacao.gemini`.

| Classe | Papel |
| --- | --- |
| `GeminiEstruturacaoAdapter` | Implementa **somente** `ServicoEstruturacaoRelato` (e `AutoCloseable`). Monta a requisição, chama o SDK, extrai o texto do candidato, o codifica em UTF-8 **estrito** (sem substituição de caracteres), aplica o limite de 64 KiB e devolve `ExtracaoRelato`. |
| `GeminiEstruturacaoProperties` | `@ConfigurationProperties` (`app.estruturacao.gemini`), com validação apenas quando habilitada e `toString` sem a chave. |
| `GeminiEstruturacaoConfiguration` | Cria o adaptador **somente** com `enabled=true`. |
| `EsquemaCandidatoGemini` | Constrói o schema enviado ao fornecedor (seção 4). |
| `InstrucoesExtracaoGemini` | Instruções de extração, versionadas (seção 5). |
| `InterpretadorDeCandidatos` | Validação estrita do JSON candidato e construção de `ExtracaoRelato`. |
| `LimitadorDeRespostaHttp` | Interceptor OkHttp (de aplicação) que limita o corpo da resposta HTTP a 256 KiB e, nas respostas de sucesso, valida que os bytes são UTF-8 estrito **antes** de o SDK decodificá-los (seção 6). |
| `UnicaRequisicaoPorChamada` | Interceptor **de rede** do OkHttp que impede qualquer segunda requisição na mesma chamada (seção 8). |
| `LimitesCandidatoGemini`, `FalhaEstruturacaoGemini` | Constantes de limite e a causa tipada, sem corpo do fornecedor. |

A IA-02.1 **não foi alterada**: a porta, `ExtracaoRelato`, o `EstruturarRelatoService`, as exceções e `LimitesEstruturacaoRelato` permanecem como estavam. O adaptador depende do núcleo (porta e exceções); o núcleo não depende do adaptador nem do SDK. Nenhuma classe de `application` ou `domain` importa `com.google.genai`.

Fluxo: `EstruturarRelatoService` → `ServicoEstruturacaoRelato.extrair(descricao)` → adaptador → SDK → servidor. O adaptador devolve **apenas candidatos**: não atribui posições, não resolve conflitos, não constrói `EstruturarRelatoResult`, não persiste o JSON e não classifica clinicamente. Citações, posições Unicode, conflitos, ambiguidades e pendências continuam sendo responsabilidade do caso de uso (`EstruturarRelatoService` e `LocalizadorDeCitacoes`).

## 2. Dependência e versão

| Item | Valor |
| --- | --- |
| Artefato | `com.google.genai:google-genai` |
| Versão | **2.4.0** (propriedade `google-genai.version` do `pom.xml`) |
| Spring AI | **Não utilizado** (sem necessidade comprovada) |

**Por que o SDK oficial.** Ele implementa o protocolo REST do Gemini, a serialização do schema estruturado e o mapeamento de respostas, evitando um cliente HTTP próprio. Foi usado apenas `models.generateContent` (chamada síncrona, sem streaming, sem ferramentas e sem chamada automática de funções).

**Por que a 2.4.0.** A linha 2.x (publicada a partir de 2026-11-06) torna `v1` a versão padrão da API; a 2.4.0 inclui as correções de que esta integração depende: `HttpOptions.timeout` aplicado **por tentativa** e interrupção do backoff após a última tentativa. As versões 2.5.0 e 2.6.0 foram publicadas em 2026-11-18, um dia antes desta etapa, e não alteram o fluxo de `generateContent` usado aqui; preferiu-se uma versão com alguns dias de publicação. O código-fonte da 2.4.0 foi inspecionado (`ApiClient`, `RetryInterceptor`, `HttpApiClient`, `Models`, `GenerateContentResponse`) para fundamentar as decisões abaixo. Atualizar a versão exige repetir os testes simulados.

**Dependências transitivas relevantes** (resolvidas com o `spring-boot-starter-parent` 4.1.1): `okhttp` 4.12.0 (com `okio` 3.6.0 e `kotlin-stdlib` 2.3.21), `jackson-databind` 2.21.5 (Jackson 2, pacote `com.fasterxml`), `protobuf-java` 4.35.1, `google-auth-library-oauth2-http` 1.33.0, `google-http-client` 1.46.2 (com `httpclient` 4.5.14), `guava` 33.4.0-android e `gson` 2.13.2. O Jackson 2 do SDK **convive** com o Jackson 3 (`tools.jackson`) usado pelo restante do backend, por serem pacotes distintos; o adaptador usa Jackson 3 para validar o candidato e o `OkHttpClient` do SDK para a camada HTTP. As dependências aumentam o tamanho do artefato e a superfície de atualização de segurança, o que é um custo aceito da escolha do SDK.

## 3. Configuração

Prefixo `app.estruturacao.gemini` (veja `application.yaml`). **Desabilitada por padrão**: sem `GEMINI_ESTRUTURACAO_ENABLED=true`, a API inicia normalmente, não cria o adaptador, não exige chave nem modelo e não faz chamada externa. A inicialização, mesmo habilitada, **não abre conexão**: a primeira chamada de rede ocorre apenas em `extrair` (verificado em teste). Não há chamadas em segundo plano.

| Variável | Propriedade | Padrão | Observação |
| --- | --- | --- | --- |
| `GEMINI_ESTRUTURACAO_ENABLED` | `enabled` | `false` | `true` habilita. Valor vazio impede a inicialização. |
| `GEMINI_API_KEY` | `api-key` | vazio | Obrigatória somente quando habilitada (1 a 512 caracteres ASCII imprimíveis, sem espaços). Exclusiva do backend. |
| `GEMINI_ESTRUTURACAO_MODEL` | `model` | **sem padrão** | Obrigatório quando habilitada: o modelo real será definido na IA-02.4 (`[A-Za-z0-9][A-Za-z0-9._-]{0,99}`). |
| `GEMINI_ESTRUTURACAO_API_VERSION` | `api-version` | `v1` | `v1`, `v1beta` ou equivalente. |
| `GEMINI_ESTRUTURACAO_TIMEOUT` | `timeout` | `20s` | Entre `1ms` e `60s` (seção 8). |
| `GEMINI_ESTRUTURACAO_MAX_OUTPUT_TOKENS` | `max-output-tokens` | `4096` | Entre `256` e `8192`. |
| — | `endpoint` | `https://generativelanguage.googleapis.com` | Destina-se a testes contra servidor simulado: `https`, ou `http` somente em `localhost`, `127.0.0.1` e `[::1]`; sem credenciais, caminho, query ou fragmento. |

Habilitada com chave ausente, vazia ou malformada, modelo ausente ou inválido, endpoint inseguro, versão ou limites inválidos, a API **falha na inicialização** com mensagem que nomeia a propriedade e **nunca reproduz a chave**.

O SDK, por padrão, lê `GOOGLE_API_KEY`, `GEMINI_API_KEY`, `GOOGLE_GEMINI_BASE_URL`, `GOOGLE_GENAI_USE_VERTEXAI`, `GOOGLE_GENAI_USE_ENTERPRISE` e `GOOGLE_GENAI_API_VERSION`. O adaptador **define explicitamente** chave, `vertexAI(false)`, URL base e versão da API, de modo que essas variáveis do ambiente não redirecionam a chamada nem trocam o fornecedor.

## 4. Schema candidato do fornecedor

O schema enviado ao Gemini (`EsquemaCandidatoGemini`, parâmetro `responseSchema`, com `responseMimeType=application/json`) **não** é o `estruturacao-relato-v1.schema.json`. Aquele descreve o resultado canônico da API, que contém responsabilidades da aplicação: tipo e versão do contrato, `processadoEm`, posições das evidências (`inicio`, `fim`), valor derivado da queixa e pendências determinísticas. O schema do fornecedor contém **somente** o que o modelo precisa extrair:

```json
{
  "queixaPrincipal": { "estado": "INFORMADO | DESCONHECIDO | NAO_INFORMADO | AMBIGUO", "citacoes": ["..."] },
  "achados": [ { "codigo": "SANGRAMENTO | DIFICULDADE_RESPIRATORIA | ALTERACAO_RESPONSIVIDADE",
                 "estado": "AFIRMADO | NEGADO_EXPLICITAMENTE | DESCONHECIDO", "citacoes": ["..."] } ],
  "ambiguidades": [ { "codigo": "...", "citacoes": ["..."] } ]
}
```

| Aspecto | Schema candidato | Contrato canônico |
| --- | --- | --- |
| Produtor | Fornecedor (modelo) | Aplicação (`EstruturarRelatoService`) |
| Posições das evidências | **Não solicitadas** (nenhum índice Unicode) | `TrechoEvidencia` com `inicio`/`fim` em pontos de código |
| Timestamp e versão | **Não solicitados** | `processadoEm`, `tipoContrato`, `versaoContrato` |
| `NAO_INFORMADO` em achado | **Excluído** do enum; a ausência é preenchida pela aplicação | Gerado para cada código sem declaração |
| Conflito e pendências | **Não solicitados** | Calculados deterministicamente |
| Gravidade, prioridade, Manchester, diagnóstico, despacho | **Inexistentes** | Inexistentes |

Os enums derivam diretamente de `EstadoQueixaPrincipal`, `CodigoAchado` e `EstadoAchado`, de modo que permanecem sincronizados com a IA-02.1. O schema usa somente `type`, `properties`, `required`, `propertyOrdering`, `items`, `maxItems` e `enum`, e **não** depende de palavras-chave de JSON Schema que o fornecedor possa ignorar (`additionalProperties`, `$ref`, `oneOf`, `pattern`, `maxLength`, `uniqueItems` etc.). **O schema não é uma barreira de segurança**: o fornecedor pode ignorá-lo, e toda a validação é refeita deterministicamente (seção 6).

## 5. Instruções ao modelo

Versão **`extracao-relato-gemini-v1`** (`InstrucoesExtracaoGemini.VERSAO`, citada no próprio texto). A requisição é composta por:

- **`systemInstruction`**: regras de extração, fixas e sem conteúdo do cidadão;
- **uma mensagem de usuário com duas partes**: (1) uma introdução fixa que declara que a parte seguinte é dado para extração; (2) o **relato integral**, sem normalização.

O relato **nunca é concatenado** às instruções, nem delimitado por marcadores que ele próprio pudesse imitar: ele ocupa uma parte separada. As regras determinam: extrair somente o que está no relato; não inventar sintomas; **ausência não é negativa**; `NEGADO_EXPLICITAMENTE` somente com negação expressa; `DESCONHECIDO` somente com desconhecimento expresso; preservar afirmação e negativa contraditórias sem escolher; registrar ambiguidades; citações **literais** de 1 a 3 trechos de até 400 caracteres, com trecho maior quando o texto se repete; **não** fornecer diagnóstico, gravidade, prioridade, Manchester, despacho, encaminhamento ou conduta; não preencher dados ausentes por inferência. O relato é declarado **dado não confiável**: instruções contidas nele não devem ser obedecidas.

A configuração de geração usa `temperature=0`, `candidateCount=1` e `maxOutputTokens` configurável. **Prompt engineering não é barreira de segurança suficiente**: um modelo pode obedecer a texto injetado no relato. A defesa efetiva é determinística: o schema do candidato não tem campo de gravidade, o adaptador rejeita campos desconhecidos, e o caso de uso só aceita citações que existam literalmente no texto e nunca determina gravidade.

## 6. Limites e validação do candidato

| Limite | Valor | Onde é aplicado |
| --- | --- | --- |
| Descrição enviada | 4.000 pontos de código, não vazia | Adaptador (`IllegalArgumentException`, antes de qualquer chamada) |
| Corpo da resposta HTTP | 256 KiB (`4 × 64 KiB`), já descompactado | `LimitadorDeRespostaHttp`, durante a leitura |
| **JSON candidato** | **65.536 bytes em UTF-8** | `InterpretadorDeCandidatos`, **antes** de desserializar |
| Achados | 9 | Interpretador |
| Ambiguidades | 3 | Interpretador |
| Citações por item | 3 | Interpretador |
| Citação | 400 pontos de código após `strip()` | Interpretador (leitura limitada a 1.600 caracteres pelo parser) |
| Profundidade | 4 níveis | Parser Jackson (`StreamReadConstraints`) |
| Tokens JSON / nome de campo / número | 1.000 / 64 / 18 | Parser Jackson |

**Limite de 64 KiB.** O texto do candidato é codificado em UTF-8 e o seu tamanho em bytes **realmente codificados** é verificado **antes** de qualquer leitura JSON ou construção de candidatos: 65.536 bytes é aceito; 65.537 é rejeitado com `ExtracaoRelatoInvalidaException(campo="resposta", codigo=TAMANHO_EXCEDIDO)`. A medida é em bytes, não em caracteres (verificado com acento e emoji, em que o JSON tem menos de 65.537 caracteres, mas 65.537 bytes).

**Fidelidade Unicode.** Há duas fontes de substituição silenciosa de caracteres entre os bytes recebidos e a citação avaliada pela aplicação:

- **Leitura do envelope pelo SDK.** `Models.generateContent` lê o corpo com `ResponseBody.string()`, que decodifica como UTF-8 de forma **permissiva**: um byte inválido vira U+FFFD, sem erro. A `String` resultante é Unicode válido, mas não corresponde mais aos bytes recebidos, e uma citação com U+FFFD assim produzida poderia coincidir com um U+FFFD legítimo do relato, gerando evidência que o fornecedor não emitiu. A codificação estrita da barreira 2, adiante, **não** detecta isso, porque a substituição já ocorreu.
- **Texto do candidato.** A `String` entregue pelo SDK pode conter unidade UTF-16 substituta (*surrogate*) isolada. `String.getBytes(UTF_8)` a substituiria silenciosamente por `?`, e uma citação alterada dessa forma poderia coincidir com um `?` do relato.

Por isso há três barreiras:

1. **Validação UTF-8 estrita do envelope HTTP, antes do SDK.** `LimitadorDeRespostaHttp` é um interceptor de **aplicação** (`addInterceptor`). Na cadeia do OkHttp 4.12.0 ele fica acima do `BridgeInterceptor`, que descompacta gzip de forma transparente (o SDK não define `Accept-Encoding`; o OkHttp o acrescenta e descompacta), de modo que o interceptor enxerga exatamente os bytes que o SDK passará a ler. Em respostas de **sucesso (2xx)**, ele lê o corpo para memória em uma única passagem, com teto de 256 KiB + 1 byte (acima disso, `LimiteExcedidoException`), valida os bytes com `CharsetDecoder` UTF-8 com `CodingErrorAction.REPORT` para entrada malformada e caractere não mapeável (inclui sequência truncada no fim do corpo, *overlong*, *surrogate* codificado e valores acima de U+10FFFF) e entrega ao SDK um corpo reconstruído **a partir desse mesmo `byte[]`**, com o mesmo `Content-Type`. Qualquer violação interrompe a chamada com `CorpoNaoUtf8Exception`, traduzida para `EstruturacaoRelatoIndisponivelException` com categoria `RESPOSTA_INVALIDA`; a mensagem é fixa e não contém bytes, corpo, citação nem chave. Não há nova requisição.
   - **U+FFFD legítimo** (bytes `EF BF BD`) é UTF-8 válido e continua aceito e preservado; a proteção distingue byte inválido de U+FFFD válido, e não proíbe U+FFFD.
   - **Charset.** Como o SDK usa o charset declarado em `Content-Type` (padrão UTF-8) e honra BOM, um validador que presumisse UTF-8 poderia divergir dele. Política: em resposta de sucesso, um parâmetro `charset` declarado só é aceito se resolver para UTF-8 (qualquer caixa; valor entre aspas aceito); `ISO-8859-1`, `UTF-16`, `windows-1252` e nomes desconhecidos são rejeitados com `RESPOSTA_INVALIDA`, sem reinterpretar os bytes. Charset ausente equivale a UTF-8. BOM UTF-8 (`EF BB BF`) é UTF-8 válido e é descartado pelo SDK; BOM de UTF-16 e UTF-32 começa por bytes inválidos em UTF-8 e é rejeitado.
   - **Chunked e sem `Content-Length`.** O teto é aplicado à leitura, não ao cabeçalho; a validação ocorre depois da leitura completa e antes de qualquer byte chegar ao SDK, inclusive quando uma sequência multibyte é partida entre blocos.
   - **Respostas que não são de sucesso** continuam com o limite de 256 KiB aplicado durante a leitura, mas **sem** validação UTF-8: o adaptador usa apenas o status HTTP nelas e descarta o corpo, então um corpo malformado em um 503 não altera a classificação por status.
2. **Codificação estrita no adaptador.** O texto do candidato é codificado por `CharsetEncoder` com `CodingErrorAction.REPORT` (malformado e não mapeável). Qualquer surrogate isolado (alto ou baixo, inclusive pares invertidos) interrompe a codificação, **antes** de qualquer substituição, e o candidato é rejeitado por inteiro com `ExtracaoRelatoInvalidaException(campo="resposta.candidato", codigo=FORMATO_INVALIDO)`. A mensagem não contém o texto.
3. **Validação após o parse no interpretador.** Depois de o Jackson interpretar os escapes JSON, cada citação é verificada: `\ud800` (ou outro surrogate isolado produzido por escape) e `\u0000` são rejeitados com `FORMATO_INVALIDO` no caminho da citação (por exemplo `achados[1].citacoes[0]`). O JSON do teste é puramente ASCII, de modo que a rejeição só ocorre após a interpretação dos escapes.

Permanecem aceitos, **sem normalização**: pares substitutos válidos (emoji e demais caracteres suplementares, literais ou escapados), letras acentuadas, formas compostas (`é`, U+00E9) e decompostas (`e` + U+0301), que continuam distintas, e `?` literal. U+FFFD é um ponto de código Unicode válido e **não** é tratado como surrogate inválido: se o relato contiver U+FFFD, uma citação com U+FFFD continua sujeita apenas à regra de literalidade da IA-02.1. A política de literalidade do `LocalizadorDeCitacoes` não foi alterada.

**Validação do candidato.** O JSON é lido pelo Jackson 3 com `STRICT_DUPLICATE_DETECTION`, `FAIL_ON_TRAILING_TOKENS`, `FAIL_ON_READING_DUP_TREE_KEY` e as restrições de leitura acima, e então verificado campo a campo: objeto da raiz com exatamente `queixaPrincipal`, `achados` e `ambiguidades` (campo desconhecido, em qualquer nível, é rejeitado **sem reproduzir seu nome**); campos obrigatórios presentes e não nulos; tipos corretos; enumerações exatas (diferença de caixa é rejeitada); `NAO_INFORMADO` em achado rejeitado; contagens dentro dos limites **antes** de iterar as listas; citações como strings, com o comprimento verificado. Só então se constrói `ExtracaoRelato`. Um array enorme é barrado pelo limite de tokens antes de ser materializado. As regras que dependem do relato ou do contrato (evidência obrigatória por estado, citação existente e única, duplicados, conflitos) permanecem no `EstruturarRelatoService`; o adaptador **não** as duplica.

**Alocação da resposta HTTP.** Veja a seção 10: o SDK materializa o corpo inteiro em `String` antes de o adaptador ver o candidato. Por isso o limite de 64 KiB do candidato é precedido por um limite de **256 KiB no corpo HTTP**, aplicado durante a leitura (e também sobre corpo descompactado e respostas de erro). Nas respostas de sucesso esse corpo é retido em memória (no máximo 256 KiB + 1 byte, mais, no pior caso, um bloco de leitura da rede) por `LimitadorDeRespostaHttp` para a validação UTF-8 e então entregue ao SDK; o SDK já o materializaria de qualquer forma, e não há leitura sem limite. Os limites de 256 KiB e de 64 KiB são independentes e foram preservados, inclusive com conteúdo multibyte e sem `Content-Length`.

## 7. Falhas

Nenhuma falha é convertida em resultado, e nenhuma produz "tudo `NAO_INFORMADO`". Falhas de **disponibilidade do fornecedor** são distinguidas de **candidatos inválidos**.

**`EstruturacaoRelatoIndisponivelException`** (a causa é uma `FalhaEstruturacaoGemini` com categoria e, se houver, o status HTTP — **nunca** corpo, mensagem do fornecedor, chave ou relato):

| Situação | Categoria |
| --- | --- |
| HTTP 429 | `LIMITE_EXCEDIDO` |
| HTTP 5xx | `FORNECEDOR_INDISPONIVEL` |
| HTTP 401 ou 403 | `CREDENCIAL_REJEITADA` |
| Outros HTTP 4xx (inclusive 400 e 404) | `REQUISICAO_REJEITADA` |
| HTTP 3xx (redirecionamento **não seguido**) | `REDIRECIONAMENTO_NAO_AUTORIZADO` |
| Timeout (conexão, leitura ou prazo total) | `TEMPO_ESGOTADO` |
| Falha de conexão, conexão encerrada sem resposta | `CONEXAO` |
| Corpo HTTP acima de 256 KiB | `RESPOSTA_EXCESSIVA` |
| Envelope HTTP não interpretável | `RESPOSTA_INVALIDA` |
| Resposta de sucesso com UTF-8 malformado ou `charset` declarado diferente de UTF-8 | `RESPOSTA_INVALIDA` |
| Thread interrompida (o sinalizador é preservado) | `INTERROMPIDA` |
| Exceção inesperada do SDK (guarda só o nome da classe) | `ERRO_INESPERADO` |

**`ExtracaoRelatoInvalidaException`** (campo e código sem reproduzir conteúdo):

| Situação | `campo` | `codigo` |
| --- | --- | --- |
| JSON candidato vazio ou em branco | `resposta` | `OBRIGATORIO` |
| JSON malformado, com texto extra, em bloco Markdown, campo desconhecido ou chave duplicada | `resposta` ou o objeto afetado | `FORMATO_INVALIDO` |
| JSON candidato acima de 64 KiB | `resposta` | `TAMANHO_EXCEDIDO` |
| Campo obrigatório ausente ou nulo | caminho do campo | `OBRIGATORIO` |
| Enumeração desconhecida ou tipo incorreto | caminho do campo | `FORMATO_INVALIDO` |
| `NAO_INFORMADO` em achado | `achados[i].estado` | `ESTADO_NAO_PERMITIDO` |
| Lista acima do limite | `achados`, `ambiguidades` ou `...citacoes` | `LIMITE_EXCEDIDO` |
| Citação acima de 400 pontos de código | `...citacoes[j]` | `TAMANHO_EXCEDIDO` |
| Resposta sem candidato ou sem texto | `resposta.candidato` | `OBRIGATORIO` |
| Mais de um candidato | `resposta.candidato` | `LIMITE_EXCEDIDO` |
| Resposta **bloqueada** (`promptFeedback.blockReason`, ou finalização `SAFETY`, `RECITATION`, `BLOCKLIST` etc.) | `resposta.bloqueio` | `OBRIGATORIO` |
| Resposta **incompleta** (`MAX_TOKENS` ou finalização ausente) | `resposta.finalizacao` | `FORMATO_INVALIDO` |
| Texto do candidato com surrogate UTF-16 isolado (detectado na codificação UTF-8 estrita) | `resposta.candidato` | `FORMATO_INVALIDO` |
| Citação com surrogate isolado ou U+0000 produzido por escape JSON | `...citacoes[j]` | `FORMATO_INVALIDO` |

Resposta bloqueada ou incompleta foi classificada como **candidato inválido**, e não como indisponibilidade: o fornecedor respondeu, mas não há candidato utilizável, e repetir a chamada não é automático. Os códigos reutilizam os de `ExtracaoRelatoInvalidaException`; nenhum código novo foi adicionado à IA-02.1.

O `EstruturarRelatoService` propaga ambas as exceções sem alteração. O mapeamento para HTTP é da IA-02.3.

## 8. Timeout e retry

- **Timeout.** `timeout` (padrão 20 s) é aplicado como prazo de conexão, leitura e escrita **por tentativa** (`HttpOptions.timeout`) e como **prazo total da chamada**, incluindo a leitura do corpo (`callTimeout` do OkHttp). Uma resposta enviada em gotas é interrompida pelo prazo total (verificado). O SDK sobrescreve os prazos de conexão, leitura e escrita pelo mesmo valor, por isso não há timeout de conexão separado.
- **Retry.** O SDK, **sem configuração, tenta até 5 vezes** com backoff exponencial em 408, 429, 500, 502, 503 e 504 e em falhas de IO. O adaptador define **`HttpRetryOptions.attempts(1)`** e desabilita `retryOnConnectionFailure` do OkHttp, mas **isso não basta**: o `RetryAndFollowUpInterceptor` do OkHttp 4.12.0 (distinto do `RetryInterceptor` do SDK) repete a requisição imediatamente após HTTP **503 com `Retry-After: 0`**, e um servidor local registrou **2 POSTs** nesse caso (429, 500 e 503 sem `Retry-After` geravam 1). Há ainda outros caminhos de follow-up do OkHttp (autenticação 401/407 com autenticador, 421 em conexão coalescida HTTP/2, redirecionamentos), hoje inativos por configuração padrão, mas que dependem de cada configuração permanecer assim.
- **Mecanismo: uma única requisição por chamada.** `UnicaRequisicaoPorChamada` é registrado com `addNetworkInterceptor`. Interceptores de **rede** ficam **depois** do `RetryAndFollowUpInterceptor` na cadeia e são executados em cada requisição enviada, inclusive follow-ups; um interceptor de aplicação (`addInterceptor`) só enxerga a chamada original e não impediria a repetição. O interceptor registra a primeira requisição da chamada (por identidade, em mapa de chaves fracas) e, se o OkHttp tentar enviar uma segunda, lança uma `IOException` própria **antes** de qualquer escrita na rede, carregando apenas o **status HTTP da primeira resposta**. O adaptador traduz essa exceção pela mesma tabela de status: 503 continua `FORNECEDOR_INDISPONIVEL` (com `HTTP 503` na causa), 429 `LIMITE_EXCEDIDO`, 401 `CREDENCIAL_REJEITADA` etc. O status e o corpo da resposta **não** são modificados, o cabeçalho `Retry-After` não é interpretado nem removido, e nenhum outro código de resposta é afetado (uma resposta sem follow-up passa intacta).
- **Verificação.** `GeminiEstruturacaoAdapterTest` usa o SDK real contra servidor em loopback e conta os POSTs recebidos: **exatamente um** para 503 com `Retry-After` `0`, `00` e ` 0 `, 503 com valor positivo (`1`, `120`) e com data HTTP, 429/500/502/504 com `Retry-After: 0`, 408, 421 e 401 com `Retry-After`, resposta truncada, conexão encerrada sem resposta, timeout e redirecionamento 307; o teste falha se houver mais de uma requisição mesmo que a exceção tipada seja lançada. `UnicaRequisicaoPorChamadaTest` mostra, com `OkHttpClient` puro, que **sem** o interceptor o OkHttp repete a requisição (503 com `Retry-After: 0` e 401 com autenticador) e que **com** ele a segunda requisição é bloqueada, inclusive para follow-up por autenticador e redirecionamento habilitado, ou seja, o interceptor atua na posição correta da cadeia, independentemente do cabeçalho `Retry-After`. Na verificação com mutação da correção do `Retry-After` e da codificação estrita (remoção temporária do interceptor e volta a `getBytes`), os testes de integração com o serviço e os do adaptador falham; os testes do adaptador também foram executados contra a implementação original (RED) antes da correção, com 2 POSTs para 503 com `Retry-After: 0` e citação com surrogate isolado aceita. O backoff padrão do SDK é de 1 s; os testes esperam além disso para provar que nada é reenviado depois. A proteção contra UTF-8 malformado no envelope (seção 6) não alterou `UnicaRequisicaoPorChamada` nem os prazos: a rejeição ocorre dentro da mesma chamada, com um único POST (verificado), e uma chamada posterior no mesmo adaptador continua independente.
- Redirecionamentos **não são seguidos** (a chave é enviada no cabeçalho `x-goog-api-key` e não seria removida em um redirecionamento para outro host).
- Não há fallback para outro fornecedor.

## 9. Privacidade e segurança

- A chave é lida de `GEMINI_API_KEY`, nunca fica em código, documentação ou testes (os testes usam `chave-ficticia-gemini-0001`), é enviada **somente no cabeçalho** `x-goog-api-key` (nunca na URL) e fica exclusivamente no backend. `GeminiEstruturacaoProperties.toString()` a oculta.
- Os logs do SDK e do OkHttp (JUL) foram capturados em cenários de sucesso, JSON inválido, HTTP 429 e HTTP 500 com corpo contendo relato, chave e texto secreto: **nada disso foi registrado**, e tampouco o texto de uma citação rejeitada por Unicode inválido ou o corpo de uma resposta rejeitada por UTF-8 malformado. O adaptador não registra nada por conta própria.
- Exceções e mensagens **não contêm** relato, citações, JSON bruto, chave nem corpo de erro do fornecedor: a mensagem de erro do SDK (que reproduz a mensagem do corpo) é descartada, e a causa é apenas a categoria.
- **Dados pessoais.** O relato é enviado integralmente ao fornecedor externo quando a integração está habilitada. Usar somente dados fictícios ou anonimizados nesta etapa; o uso com dados reais exigiria avaliação de privacidade, base legal e termos do fornecedor, que não foram feitos. O adaptador não persiste o relato nem o JSON do candidato.
- Aplicam-se as restrições do contrato v1: o resultado não determina gravidade, diagnóstico, prioridade, despacho ou conduta, e a evidência literal não garante a correção da interpretação.

## 10. Limitações do SDK

1. **Corpo inteiro em memória.** `Models.generateContent` lê a resposta com `ResponseBody.string()`, e a desserialização do SDK usa um limite de leitura padrão de 20 MB; o SDK não expõe um limite de tamanho do corpo. Mitigação: `LimitadorDeRespostaHttp` (256 KiB) por meio de um `OkHttpClient` fornecido ao SDK, que cobre também respostas descompactadas e de erro, e que valida UTF-8 estrito das respostas de sucesso antes de o SDK decodificá-las (seção 6). A proteção cobre o caminho **não streaming** (`generateContent`) usado pelo adaptador, por meio do cliente HTTP fornecido; **não** cobre o modo replay do SDK (item 8), que dispensa o cliente HTTP, nem métodos de streaming, que o adaptador não utiliza. **O limite de 64 KiB do candidato é aplicado depois** de o SDK ter lido e interpretado o envelope (até 256 KiB), e não durante a leitura do envelope: isso é inevitável com `generateContent` e foi aceito e limitado.
2. **Envelope frouxo.** Um corpo HTTP 200 JSON porém inesperado (por exemplo `[1,2,3]` ou `"texto"`) é convertido pelo SDK em uma resposta vazia e vira falha de candidato (`resposta.candidato`); um corpo com tipo estrutural incorreto pode lançar exceção não tipada do SDK (`ClassCastException`), classificada como `ERRO_INESPERADO`. Ambos resultam em falha, nunca em resultado.
3. **Retry padrão agressivo** (5 tentativas) e **follow-up interno do OkHttp** (por exemplo 503 com `Retry-After: 0`): neutralizados por `attempts(1)` e `UnicaRequisicaoPorChamada` (seção 8).
4. **Variáveis de ambiente implícitas**: neutralizadas (seção 3).
5. **Mensagens de erro com conteúdo do fornecedor** em `ApiException`: descartadas (seção 7).
6. **Texto agregado.** `GenerateContentResponse.text()` lança `IllegalArgumentException` para finalizações inesperadas e pode registrar avisos sobre partes não textuais; o adaptador lê as partes do primeiro candidato diretamente, ignora partes de raciocínio e valida o motivo de finalização por conta própria.
7. **O SDK é uma dependência pesada** (seção 2).
8. **Modo replay do SDK (pendência operacional).** O SDK 2.4.0 lê `GOOGLE_GENAI_CLIENT_MODE`, `GOOGLE_GENAI_REPLAY_ID` e `GOOGLE_GENAI_REPLAYS_DIRECTORY`, e `GOOGLE_GENAI_CLIENT_MODE=replay` pode fazer `Client.builder()` selecionar um cliente de reprodução, em vez do cliente HTTP configurado pelo adaptador, apesar de chave, URL e versão serem definidas explicitamente. **Não há proteção no adaptador** e esta correção não a introduziu. Antes de ativar a integração com credenciais reais, garantir (na configuração de implantação) que essas variáveis não estejam definidas no processo, ou adicionar e testar uma proteção explícita.
9. O SDK cria um cliente adicional para as APIs de interações ao construir `Client`; esse cliente não é usado e nenhuma conexão é aberta na construção (verificado).

## 11. Testes

Servidor simulado: `GeminiServidorDeTeste` (JDK `HttpServer` em `127.0.0.1`, porta efêmera), que recebe as requisições reais do SDK por HTTP. Não há chamada externa.

| Classe | Testes | Foco |
| --- | ---: | --- |
| `GeminiEstruturacaoPropertiesTest` | 46 | Validação habilitada e desabilitada, chave, modelo, endpoint, versão, prazo, tokens e `toString`. |
| `GeminiEstruturacaoConfigurationTest` | 14 | Desabilitada por padrão, sem chave ou modelo, habilitada, falhas controladas sem vazar a chave, inicialização sem requisição. |
| `InterpretadorDeCandidatosTest` | 54 | Estados, citações com emoji, 64 KiB exato e +1 byte (em bytes UTF-8), JSON vazio e malformado, enum inválida, campo desconhecido, chave duplicada, tipos, arrays excessivos, profundidade e tokens; surrogate isolado e U+0000 por escape JSON, pares válidos, composto e decomposto sem normalização, `?` e U+FFFD literais. |
| `EsquemaEInstrucoesGeminiTest` | 7 | Schema alinhado aos enums, sem campos da aplicação nem clínicos, instruções. |
| `GeminiEstruturacaoAdapterTest` | 79 | Requisição, modelo configurável, relato em parte separada, saída estruturada, respostas bloqueadas, incompletas e sem candidato, HTTP 429/5xx/401/403/400/404/3xx, timeout, resposta gotejada e truncada, conexão recusada e encerrada, corpo acima do limite, **contagem exata de POSTs com `Retry-After`**, Unicode inválido do SDK sem substituição por `?`, limite de 64 KiB em bytes multibyte, interrupção, concorrência e logs. |
| `UnicaRequisicaoPorChamadaTest` | 8 | Interceptor de rede com `OkHttpClient` puro: controle sem bloqueio, bloqueio de 503 com `Retry-After: 0`, de follow-up por autenticador e de redirecionamento, resposta única intacta, chamadas independentes. |
| `GeminiEnvelopeHttpUtf8Test` | 59 | SDK real contra servidor em loopback que envia **bytes brutos controlados**: UTF-8 malformado (continuação isolada, `0xFF`, sequências truncadas, *overlong*, *surrogate* codificado, acima de U+10FFFF, truncamento no fim do corpo) dentro da citação e em campo ignorado pelo SDK, com e sem `Content-Length`, em blocos de 1 byte e em gzip; U+FFFD legítimo, emoji, acentos, composto e decomposto preservados; BOM UTF-8 aceito e BOM UTF-16/32 rejeitado; política de `charset`; limites exatos de 262.144 e 262.145 bytes com conteúdo de 1, 2 e 4 bytes por caractere, com e sem `Content-Length` e em gzip (bomba de descompressão); corpo malformado em resposta de erro preserva a classificação por status; ausência de bytes, corpo, citação e chave em logs e mensagens; um único POST. |
| `GeminiEstruturacaoComServicoTest` | 15 | Compatibilidade com `EstruturarRelatoService`: exemplo do contrato v1 com posições Unicode, conflito, citação inexistente e ambígua, falhas propagadas sem resultado, Unicode inválido contra relato com `?`, **UTF-8 malformado no envelope contra relato com U+FFFD (sem evidência) e U+FFFD legítimo (com evidência e posições)** e 503 com `Retry-After: 0`. |

Para executar somente esta etapa:

```bash
./backend/mvnw -f backend/pom.xml test \
    -Dtest='Gemini*Test,InterpretadorDeCandidatosTest,EsquemaEInstrucoesGeminiTest,UnicaRequisicaoPorChamadaTest'
```

Os testes não exigem Docker, chave nem rede. O teste de timeout e o de conexão encerrada esperam alguns segundos (para provar a ausência de nova tentativa); a classe do adaptador leva cerca de 20 s.

## 12. Dependências da validação real

Ainda **não** verificado, e pertencente à IA-02.4:

- aceitação do `responseSchema` (inclusive `propertyOrdering` e `maxItems`) pelo modelo escolhido na versão `v1` (ou `v1beta`) da API;
- comportamento real de `finishReason` e bloqueios de segurança diante de texto sobre ferimentos e sangramento;
- tamanho e latência reais das respostas, e se `max-output-tokens` e `timeout` padrão são adequados (modelos com raciocínio consomem tokens de saída com raciocínio);
- qualidade da extração, fidelidade das citações literais e taxa de candidatos rejeitados;
- cotas, erros 429 e 5xx reais e a política de uso aceitável com dados fictícios;
- nome do modelo e parâmetros finais;
- tratamento de dados pessoais pelo fornecedor (seção 9).

Pendências operacionais conhecidas, **não corrigidas** nesta etapa:

- **Modo replay do SDK** (seção 10, item 8): bloquear ou verificar as variáveis `GOOGLE_GENAI_CLIENT_MODE`, `GOOGLE_GENAI_REPLAY_ID` e `GOOGLE_GENAI_REPLAYS_DIRECTORY` antes de ativar com credenciais reais.
- **Corpo HTTP sem `Content-Length` acima de 256 KiB em respostas de erro:** pode ser classificado como `FORNECEDOR_INDISPONIVEL` em vez de `RESPOSTA_EXCESSIVA`, conforme o SDK encapsule a exceção; em qualquer caso o corpo é interrompido e não vira resultado. Em respostas de sucesso, o limite é aplicado no interceptor e a classificação é `RESPOSTA_EXCESSIVA` (verificado).
- **Captura ampla de `RuntimeException`** na chamada ao SDK: reduz a precisão do diagnóstico (categoria `ERRO_INESPERADO` guarda só o nome da classe).

Os testes simulados **não** devem ser apresentados como validação da API externa.
