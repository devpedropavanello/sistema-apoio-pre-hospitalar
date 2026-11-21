# Contrato HTTP de transcrição de áudio

Este documento descreve o comportamento **efetivamente implementado** na etapa IA-01.3: a exposição HTTP controlada do serviço de transcrição (`TranscreverAudioUseCase`, IA-01.1, sobre o adaptador Groq/Whisper da IA-01.2). Rotas, limites, códigos e proteções foram conferidos em `TranscricaoController`, `TranscricaoHttpExceptionHandler`, `AdmissaoTranscricao`, `FormatoDeAudio`, `LeitorDeCorpoLimitado`, `ReceptorDeAudio`, `RecebimentoDeAudio`, `SegurancaHttpConfiguration` e nos testes correspondentes. Quando houver diferença entre este texto e o código, vale o código.

> **Escopo.** É um contrato **provisório** de um protótipo acadêmico, para demonstração em ambiente controlado e com **dados sintéticos**. O endpoint **não está publicamente disponível**, **não foi homologado clinicamente** e **não está autorizado para uso real pelo SAMU** nem para processar informações reais de pacientes. Habilitá-lo localmente não equivale a autorização para exposição na internet.

## Sumário

1. [Visão geral](#1-visão-geral)
2. [Habilitação](#2-habilitação)
3. [Requisição](#3-requisição)
4. [Resposta de sucesso](#4-resposta-de-sucesso)
5. [Erros](#5-erros)
6. [Limite de tamanho e leitura do corpo](#6-limite-de-tamanho-e-leitura-do-corpo)
7. [Validação de formato](#7-validação-de-formato)
8. [Segurança e acesso anônimo](#8-segurança-e-acesso-anônimo)
9. [Concorrência e quotas](#9-concorrência-e-quotas)
10. [O que o endpoint não faz](#10-o-que-o-endpoint-não-faz)
11. [Restrições do ambiente de demonstração](#11-restrições-do-ambiente-de-demonstração)
12. [Responsabilidades dos demais componentes](#12-responsabilidades-dos-demais-componentes)
13. [Limitações conhecidas](#13-limitações-conhecidas)
14. [Testes](#14-testes)

## 1. Visão geral

| Método | Rota | Caso de uso | Acesso |
| --- | --- | --- | --- |
| `POST` | `/api/v1/transcricoes` | `TranscreverAudioUseCase` | Anônimo, **somente quando habilitado** |

Fluxo aprovado: PWA Next.js → BFF → API Spring Boot → `TranscreverAudioUseCase` → `ServicoTranscricao` → `GroqTranscricaoAdapter`. Este documento trata do trecho da API; o BFF está descrito em [`transcricao-audio-bff.md`](transcricao-audio-bff.md) e a PWA em [`transcricao-audio-pwa.md`](transcricao-audio-pwa.md).

## 2. Habilitação

O endpoint é **desabilitado por padrão**, independentemente da configuração do adaptador. Dois interruptores explícitos e independentes são necessários:

| Propriedade | Variável | Padrão | Efeito |
| --- | --- | --- | --- |
| `app.transcricao.groq.enabled` | `GROQ_TRANSCRICAO_ENABLED` | `false` | Cria o adaptador Groq (exige `GROQ_API_KEY`). |
| `app.transcricao.http.enabled` | `TRANSCRICAO_HTTP_ENABLED` | `false` | Cria controller, caso de uso, controle de admissão e a cadeia de segurança anônima da rota. |

Somente o valor literal `true` habilita. Valores vazios ou inválidos impedem a inicialização (nunca habilitam).

| HTTP | Groq | Resultado |
| --- | --- | --- |
| desabilitado | desabilitada | Inicialização normal (sem chave); rota inexistente. |
| desabilitado | habilitada | Inicialização normal; **rota indisponível**. |
| habilitado | habilitada (chave válida) | Endpoint funcional. |
| habilitado | desabilitada ou ausente | **Falha explícita na inicialização** (`app.transcricao.http.enabled=true exige um provedor de transcrição configurado`). Nenhum endpoint incompleto é disponibilizado. |
| habilitado | habilitada sem chave | Falha na inicialização (validação existente da IA-01.2). |

Com o HTTP desabilitado, a rota **não é aberta ao acesso anônimo**: a requisição cai na regra `denyAll` da cadeia protegida e recebe `401` sem token.

Limites configuráveis (válidos somente quando habilitado; valores fora da faixa impedem a inicialização):

| Propriedade | Variável | Padrão | Faixa |
| --- | --- | --- | --- |
| `app.transcricao.http.max-concurrent` | `TRANSCRICAO_HTTP_MAX_CONCURRENT` | `2` | 1 a 10 |
| `app.transcricao.http.max-per-minute` | `TRANSCRICAO_HTTP_MAX_PER_MINUTE` | `6` | 1 a 600 |
| `app.transcricao.http.max-per-day` | `TRANSCRICAO_HTTP_MAX_PER_DAY` | `100` | 1 a 10000 |
| `app.transcricao.http.upload-timeout` | `TRANSCRICAO_HTTP_UPLOAD_TIMEOUT` | `5s` | maior que zero, até `30s` |

## 3. Requisição

`POST /api/v1/transcricoes`, com o **áudio binário no corpo**. Sem JSON, sem Base64 e sem multipart entre BFF e API.

| Item | Regra |
| --- | --- |
| `Content-Type` | Obrigatório: `audio/webm`, `audio/mp4` ou `audio/ogg`, sem diferenciar maiúsculas e minúsculas. |
| Parâmetros MIME | Somente `codecs`, com valor de 1 a 64 caracteres entre letras, dígitos, `.`, `,`, `+`, `_`, `-` e espaço (opcionalmente entre aspas). Exemplos aceitos: `audio/webm;codecs=opus`, `audio/mp4;codecs=mp4a.40.2`, `audio/ogg;codecs=opus`. Qualquer outro parâmetro é rejeitado. |
| Corpo | Obrigatório, de 1 a 2.097.152 bytes (2 MiB). |
| `Accept` | Se enviado, deve admitir `application/json`. |

## 4. Resposta de sucesso

`200 OK`

```json
{
  "texto": "Texto transcrito do áudio."
}
```

Cabeçalhos: `Content-Type: application/json` e `Cache-Control: no-store`. A resposta contém **somente** o campo `texto`; nenhuma informação do fornecedor é repassada. Não são criados cookie nem sessão.

## 5. Erros

Corpo no formato `ProblemDetail` (`application/problem+json`) com `title`, `detail`, `status` e `codigo` (e `campo`, quando aplicável). Todas as respostas, inclusive as de erro, trazem `Cache-Control: no-store`. As mensagens são fixas: não incluem áudio, transcrição, corpo do fornecedor, credenciais nem stack trace.

| Condição | HTTP | `codigo` |
| --- | --- | --- |
| Transcrição concluída | 200 | — |
| Corpo ausente ou vazio | 400 | `VAZIO` (`campo`: `conteudo`) |
| Falha ao ler o corpo (conexão interrompida) | 400 | `CORPO_ILEGIVEL` |
| Corpo não recebido por completo dentro do prazo de recebimento | 408 | `ENVIO_EXPIRADO` (`campo`: `conteudo`) |
| Tamanho acima de 2 MiB (declarado ou efetivo) | 413 | `TAMANHO_EXCEDIDO` |
| `Content-Type` ausente, inválido ou não aceito | 415 | `FORMATO_NAO_ACEITO` (`campo`: `formatoMidia`) |
| Conteúdo sem a assinatura do contêiner declarado | 415 | `CONTEUDO_INCOMPATIVEL` |
| Transcrição sem conteúdo utilizável | 422 | `TRANSCRICAO_INUTILIZAVEL` |
| Limite de transcrições simultâneas | 429 | `CONCORRENCIA_EXCEDIDA` |
| Quota por minuto ou diária esgotada | 429 | `QUOTA_EXCEDIDA` (com `Retry-After`) |
| Serviço externo indisponível, rejeitado, expirado ou com resposta inválida | 503 | `TRANSCRICAO_INDISPONIVEL` |
| Falha inesperada | 500 | `ERRO_INTERNO` (handler existente) |

`Retry-After` (em segundos, arredondado para cima) é enviado **somente** nas rejeições por quota, em que a aplicação consegue calculá-lo. Não é enviado em `CONCORRENCIA_EXCEDIDA`, `ENVIO_EXPIRADO` nem em `503`.

O `408 ENVIO_EXPIRADO` refere-se exclusivamente ao **recebimento do corpo pela API** e não se confunde com falhas do fornecedor (`503`) nem com transcrição inutilizável (`422`). Nos testes com o Tomcat HTTP/1.1 desta etapa, a conexão é encerrada pelo servidor após essa resposta, que chega com `Connection: close`; esse é comportamento observado do Tomcat testado, e não uma garantia da aplicação para outros servidores, proxies ou protocolos (por exemplo, HTTP/2). A aplicação não define esse cabeçalho. Quando o cliente já se desconectou, a resposta pode não ser entregue; a liberação dos recursos não depende dela.

**Timeout externo (504) não é distinguido.** A causa de `TranscricaoIndisponivelException` é uma falha interna e não pública do adaptador; classificá-la como timeout exigiria ampliar o contrato aprovado na IA-01.1/IA-01.2. Por isso, timeout, falha de conexão, rejeição de credencial, HTTP 429/5xx do fornecedor e resposta inválida resultam todos em `503`. O código `504` **não é produzido** nesta etapa.

## 6. Limite de tamanho e leitura do corpo

O limite é aplicado na **borda HTTP durante a leitura** e continua existindo como invariante de `TranscreverAudioCommand` (validação antecipada da IA-01.1).

1. `Content-Length` declarado acima de 2.097.152 bytes é rejeitado com `413` **antes** da admissão e da leitura do corpo.
2. Após a admissão, o corpo é lido de forma **não bloqueante** (Servlet 6.1 `ReadListener`, com `DeferredResult` do Spring MVC): a cada notificação do container são lidos apenas os bytes já disponíveis, e nenhuma thread do servidor permanece bloqueada aguardando o cliente. A leitura acumulada é limitada a 2.097.153 bytes (limite mais um); o excesso é detectado sem ler o restante.
3. 2.097.152 bytes são aceitos; 2.097.153 são rejeitados.
4. O limite vale com ou sem `Content-Length` e com `Transfer-Encoding: chunked`; não depende do cabeçalho.
5. Não há `@RequestBody byte[]`, leitura integral ilimitada nem arquivos temporários; o áudio permanece somente em memória.

Memória por requisição: até cerca de 2 MiB do corpo lido, mais cópias defensivas do `TranscreverAudioCommand` e do corpo multipart enviado ao fornecedor. Com o limite padrão de 2 transcrições simultâneas, o consumo é limitado.

Quando a rejeição ocorre sem consumir o corpo (por exemplo, `Content-Length` declarado acima do limite), o servidor HTTP embutido pode manter a conexão aberta para descartar o corpo restante, dentro de seus próprios limites (`maxSwallowSize` e tempos de conexão). Isso **não** é tratado por este controle; veja [limitações](#13-limitações-conhecidas).

### Prazo total de recebimento

- **Definição:** `app.transcricao.http.upload-timeout` (`TRANSCRICAO_HTTP_UPLOAD_TIMEOUT`), padrão **5 s**, maior que zero e no máximo 30 s.
- **Início e abrangência:** a contagem começa **imediatamente após a admissão** (vaga reservada e quota registrada) e cobre **somente o recebimento do corpo**. É um prazo **absoluto**, não de inatividade: um cliente que continua enviando poucos bytes é encerrado da mesma forma.
- **Instante de vencimento:** é calculado com um relógio **monotônico** (`System.nanoTime()`), imune a ajustes do relógio civil: vencimento = referência registrada na admissão + `upload-timeout`. O vencimento é uma propriedade do tempo decorrido e **não depende** de o temporizador ter executado.
- **Aceitação do corpo:** o corpo só é aceito se a transição `RECEBENDO → PROCESSANDO` (conclusão da leitura) ocorrer **antes** do vencimento. Essa verificação é feita sob a trava da máquina de estados, em cada notificação de dados e na conclusão; assim, uma conclusão que chegue após o vencimento é rejeitada com `408 ENVIO_EXPIRADO` mesmo que o agendador ainda não tenha executado a tarefa de expiração. O que conta é o instante em que a API conclui a leitura, e não o momento em que os bytes chegaram à rede.
- **Eventos distintos:** o instante de vencimento, a execução do temporizador, o encerramento lógico da recepção, o envio observável da resposta e o fechamento físico da conexão **não ocorrem necessariamente no mesmo instante**. O temporizador existe para encerrar recepções que não geram novas notificações; ele pode executar com atraso, e o envio da resposta e o fechamento da conexão dependem do container e do cliente.
- **Depois do recebimento:** concluído o corpo dentro do prazo, o temporizador é cancelado e um vencimento posterior não rejeita a requisição. A validação da assinatura e a transcrição não são limitadas por ele, e sim pelo prazo do adaptador Groq (`GROQ_TRANSCRICAO_TIMEOUT`, padrão 20 s). O processamento assíncrono não define timeout próprio do container, preservando o comportamento anterior dessa fase.
- **Escolha do valor padrão:** o BFF aplica um prazo único de 30 s ao envio do cidadão, à chamada à API e à leitura da resposta; com 20 s reservados ao Groq, restam 10 s para os envios. O BFF encaminha à API um áudio já completo em memória, mas o tempo dessa transferência depende da rede, da carga e do ambiente de execução e **não é garantido**; o padrão de 5 s é uma escolha de laboratório, a ser reavaliada em outro ambiente, e não um limite demonstrado. O teto de 30 s corresponde ao prazo total do BFF.
- **Expiração:** a leitura pendente é encerrada (nenhuma leitura adicional é feita e o conteúdo parcial é descartado), a vaga é devolvida e a resposta é `408 ENVIO_EXPIRADO`. No Tomcat HTTP/1.1 testado, a conexão é encerrada **sem drenar** o restante do corpo (comportamento do servidor, não garantia universal da aplicação). Nenhum corpo parcial chega ao caso de uso ou ao Groq e não há nova tentativa automática.
- **Desconexão e erro de leitura:** a vaga é devolvida assim que o container notifica a falha, sem aguardar o prazo, e a resposta (`400 CORPO_ILEGIVEL`) só é entregue se a conexão ainda permitir.
- **Falha ao iniciar o modo assíncrono:** o Spring MVC inicia o ciclo assíncrono depois que o controller retorna. A API verifica `isAsyncSupported()` **antes** de reservar a vaga e consumir quota; se `startAsync()` ainda assim falhar depois da admissão, um interceptor de requisição devolve a vaga ao término da requisição, sem aguardar o prazo. A quota já registrada permanece contabilizada.
- **Concorrência entre eventos:** conclusão do corpo, expiração, erro de leitura, desconexão e encerramento do ciclo assíncrono disputam uma **única transição de estado** protegida por trava. Há exatamente um desfecho por requisição; a vaga é liberada **uma única vez** e **nunca** enquanto uma leitura em andamento ou a transcrição admitida ainda estiver ativa.
- **Recursos:** o temporizador usa uma única thread daemon gerenciada pelo ciclo de vida do Spring (encerrada no desligamento); cada requisição admitida mantém no máximo um agendamento, cancelado ao concluir.

## 7. Validação de formato

- O `Content-Type` é validado **antes** de qualquer leitura do corpo e da transcrição, e normalizado para o tipo base (`audio/webm`, `audio/mp4` ou `audio/ogg`), que é o valor entregue ao caso de uso.
- Após a leitura, é conferida apenas a **assinatura inicial do contêiner**: WebM (EBML, `1A 45 DF A3`), Ogg (`OggS`) e MP4 (`ftyp` a partir do byte 4). O conteúdo deve corresponder ao tipo declarado.
- **Esta verificação não comprova integridade.** Não há validação de codec, duração, integridade multimídia nem ausência de conteúdo malicioso. O tipo MIME e a assinatura inicial não garantem que o arquivo seja um áudio íntegro ou inofensivo. Não foi introduzido parser multimídia nem FFmpeg.

## 8. Segurança e acesso anônimo

O endpoint atende ao fluxo de registro do cidadão, que não exige sessão profissional.

- Quando habilitado, é criada uma cadeia de segurança dedicada (`@Order(1)`, ao lado da cadeia pública de registro) limitada a **`POST` e ao caminho exato** `/api/v1/transcricoes`, com `permitAll`. Nenhum outro caminho ou método é liberado: `GET`, `PUT`, `DELETE` e caminhos vizinhos continuam na cadeia protegida (`denyAll`, `401` sem token).
- A cadeia reutiliza a política base existente: *stateless*, sem sessão, CORS restritivo (nenhuma origem externa autorizada, preflight recusado com `403`) e `Cache-Control: no-store`. **CSRF permanece desabilitado como já estava em todas as cadeias *stateless* da API**; esta etapa não alterou essa política, e a ausência de sessão e de cookies é o que a sustenta.
- **Tokens e cookies profissionais não são interpretados** nesta rota: um `Authorization: Bearer` ou `Cookie` enviado é ignorado, sem validação do JWT e sem autorização implícita.
- Autenticação Keycloak/OIDC, validação de JWT, RBAC, MFA e as regras da REG-01 não foram alteradas. Foram acrescentadas ~12 linhas à `SegurancaHttpConfiguration` (uma constante, o import e o bean condicional da cadeia).
- Com a API iniciada sem o endpoint habilitado, o número de cadeias de segurança permanece **3**; com o endpoint habilitado, **4**.
- O recebimento não bloqueante usa o processamento assíncrono do Servlet. O despacho assíncrono percorre a mesma cadeia dedicada (`POST /api/v1/transcricoes`, `permitAll`); nenhuma regra de autenticação, autorização ou CORS foi alterada.

## 9. Concorrência e quotas

Controle local, pequeno e de memória limitada (`AdmissaoTranscricao`), sem Redis, banco, filas nem armazenamento por IP. O cabeçalho `X-Forwarded-For` não é considerado.

| Limite | Padrão | Comportamento |
| --- | --- | --- |
| Transcrições simultâneas | 2 | Aquisição não bloqueante (semáforo). A requisição excedente é rejeitada imediatamente com `429`, **sem fila**. |
| Solicitações por minuto | 6 | Janela deslizante de 60 s. Excesso: `429` com `Retry-After`. |
| Solicitações por dia | 100 | Janela deslizante de 24 h. Excesso: `429` com `Retry-After`. |

- A admissão ocorre **antes da leitura do corpo**. Rejeições por cabeçalho (formato inválido, `Content-Length` acima do limite) ocorrem antes da admissão e **não consomem quota**; rejeições por concorrência também não. Consomem quota as requisições admitidas, mesmo que depois falhem por corpo vazio, assinatura incompatível ou erro do fornecedor.
- Quando a quota minuto e a diária estão esgotadas ao mesmo tempo, o `Retry-After` é o maior dos dois.
- A vaga simultânea é liberada em **todos** os caminhos (sucesso, validação, prazo de recebimento expirado, desconexão, erro do fornecedor, timeout e falha inesperada), **exatamente uma vez** e somente depois que o trabalho associado terminou (veja [prazo total de recebimento](#prazo-total-de-recebimento)); o fechamento é idempotente.
- Uma requisição admitida cujo envio expira **continua contabilizada** nas quotas por minuto e diária, como as demais requisições admitidas que falham.
- A memória é limitada: cada janela guarda no máximo o respectivo teto (6 e 100 instantes por padrão; no máximo 600 e 10.000 pelos tetos de configuração).
- As quotas são **globais por instância**, **não são distribuídas entre réplicas** e **reiniciam com o processo**.
- Uma conexão lenta admitida deixa de ser aceita ao vencer o prazo de recebimento (5 s por padrão), e a vaga é devolvida quando a recepção é encerrada, o que depende da execução do temporizador ou de uma notificação do container e pode ocorrer com pequeno atraso. Uma recepção concluída no prazo **continua ocupando a vaga enquanto a transcrição estiver ativa**, limitada pelo prazo do adaptador Groq, e não pelo prazo de recebimento. A conexão lenta não ocupa thread do servidor enquanto aguarda bytes. Isso **não** constitui proteção completa contra ataques volumétricos: como as quotas são globais, um único cliente ainda pode esgotá-las ou ocupar as vagas repetidamente dentro delas, e conexões que não chegam à admissão (cabeçalhos lentos, conexões ociosas em grande número) dependem dos limites do servidor HTTP e do proxy reverso, a serem validados no laboratório.

## 10. O que o endpoint não faz

O endpoint **não** cria ocorrência, **não** altera a descrição de uma ocorrência, **não** persiste áudio nem transcrição, **não** executa classificação clínica, **não** aciona central ou hospital e **não** registra áudio, texto transcrito ou dados pessoais em log. Em falhas do fornecedor é registrada apenas uma mensagem genérica com o nome da classe da causa.

O áudio é enviado ao fornecedor externo (Groq) quando a integração está habilitada. **Não há validação clínica** do texto transcrito.

## 11. Restrições do ambiente de demonstração

- Usar **somente dados e áudios sintéticos**; não processar informações reais de pacientes.
- O backend permanece em loopback (`SERVER_ADDRESS=127.0.0.1`) e **fora da internet pública** até a conclusão dos controles de entrada, da integração do BFF e da validação controlada.
- Se for necessário alcançar o backend a partir de outro host do laboratório, restringir a origem por **rede ou proxy reverso** e impor limites de tamanho, tempo e conexões no proxy.
- Não habilitar a integração Groq em ambientes compartilhados. A chave (`GROQ_API_KEY`) é exclusiva do backend.

## 12. Responsabilidades dos demais componentes

- **BFF Next.js (IA-01.4, implementado):** recebe o áudio da PWA, repassa-o à API **sem persisti-lo**, aplica seus próprios limites de tamanho, taxa e tempo, traduz os códigos de erro e nunca expõe a chave nem detalhes internos (contrato em [`transcricao-audio-bff.md`](transcricao-audio-bff.md)).
- **PWA (IA-01.5 e IA-01.6, implementadas):** captura do microfone e reprodução (IA-01.5) e **revisão humana obrigatória** com aplicação explícita à descrição (IA-01.6), descritas em [`transcricao-audio-pwa.md`](transcricao-audio-pwa.md). A transcrição só é aplicada à descrição após revisão e ação **explícitas** do cidadão.
- **IA-02:** estruturação de relatos, fora deste contrato.

## 13. Limitações conhecidas

- `504` não é produzido (veja [Erros](#5-erros)); todo erro externo é `503`.
- Quotas locais, não distribuídas e voláteis (veja [seção 9](#9-concorrência-e-quotas)).
- O prazo de recebimento limita a retenção de vagas por conexões lentas **admitidas**, mas não há proteção própria contra ataques volumétricos, conexões lentas antes da admissão (cabeçalhos) ou excesso de conexões; isso depende de servidor HTTP e proxy. A correção não torna o endpoint apto à exposição pública.
- Ao rejeitar por `Content-Length` declarado sem consumir o corpo, o servidor embutido pode manter a conexão aberta até seus limites internos; o cliente (BFF) deve tratar resets de conexão durante o envio de corpos grandes.
- A validação de assinatura de contêiner é mínima e não comprova integridade do áudio.
- Não há contrato OpenAPI para este endpoint.

## 14. Testes

Em `backend/src/test/java/.../ocorrencia/infrastructure/web/transcricao/`:

- `FormatoDeAudioTest`, `LeitorDeCorpoLimitadoTest`, `AdmissaoTranscricaoTest` e `TranscricaoHttpPropertiesTest`: unidades (inclui concorrência determinística com relógio injetável, verificação do limite de memória das janelas, leitura incremental limitada e validação do prazo de recebimento).
- `RecebimentoDeAudioTest`: máquina de estados do recebimento (conclusão, expiração, erro de leitura, desconexão, encerramento do ciclo assíncrono), incluindo corridas repetidas entre conclusão e expiração e entre desconexão e expiração, espera por callback de leitura em andamento e liberação única da vaga. Com relógio monotônico controlado, cobre o agendador atrasado (conclusão e dados após o vencimento rejeitados sem processar), a fronteira do vencimento, a recepção concluída no prazo não penalizada por atraso posterior e a corrida com o agendador após o vencimento.
- `ReceptorDeAudioTest`: cálculo do vencimento a partir da admissão, com o agendador real ainda pendente e o relógio monotônico avançado além do prazo.
- `TranscricaoControllerTest`: contrato HTTP, formatos, limites, erros, ausência de conteúdo sensível, segurança (acesso anônimo restrito, rotas profissionais protegidas, CORS) e número de cadeias.
- `TranscricaoInicioAssincronoHttpTest`: falha simulada de `startAsync()` depois da admissão (vaga devolvida de imediato, sem chamar o caso de uso, com o prazo de 30 s sem ter transcorrido e a quota mantida) e requisição sem suporte assíncrono (sem vaga nem quota consumidas).
- `TranscricaoAdmissaoHttpTest`: concorrência, quota, `Retry-After`, liberação de vaga após sucesso e falhas e `408 ENVIO_EXPIRADO` com o temporizador real (resposta sanitizada, sem chamar o caso de uso, quota consumida e vaga devolvida). Os testes `@WebMvcTest` usam um fluxo de corpo não bloqueante de teste (`CorpoNaoBloqueanteDeTeste`), pois o `MockMvc` não suporta `ReadListener`.
- `TranscricaoHttpDesabilitadoTest` e `TranscricaoHttpConfigurationTest`: matriz de habilitação e falhas seguras de configuração.
- `TranscricaoHttpIntegrationTest`: servidor HTTP real (Tomcat) com PostgreSQL descartável, adaptador Groq real apontando para um simulador local em loopback (**nenhuma chamada à Groq real**), cobrindo corpo com `Content-Length`, `Transfer-Encoding: chunked`, `Content-Length` declarado acima do limite, três formatos, falhas e timeout do fornecedor, concorrência real, segurança, CORS e ausência de persistência. Com clientes de socket controlados, cobre também: envio incompleto (com `Content-Length` e chunked) respondido com `408` e conexão encerrada pelo servidor; cliente que continua gotejando bytes encerrado pelo prazo total; vagas ocupadas por envios lentos sem threads do servidor bloqueadas em leitura, rejeição por concorrência durante a ocupação e recuperação da capacidade máxima após a expiração; desconexão (normal e abrupta) liberando a vaga antes do prazo; e corpo enviado em partes espaçadas dentro do prazo.
