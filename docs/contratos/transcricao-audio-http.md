# Contrato HTTP de transcrição de áudio

Este documento descreve o comportamento **efetivamente implementado** na etapa IA-01.3: a exposição HTTP controlada do serviço de transcrição (`TranscreverAudioUseCase`, IA-01.1, sobre o adaptador Groq/Whisper da IA-01.2). Rotas, limites, códigos e proteções foram conferidos em `TranscricaoController`, `TranscricaoHttpExceptionHandler`, `AdmissaoTranscricao`, `FormatoDeAudio`, `LeitorDeCorpoLimitado`, `SegurancaHttpConfiguration` e nos testes correspondentes. Quando houver diferença entre este texto e o código, vale o código.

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
| Tamanho acima de 2 MiB (declarado ou efetivo) | 413 | `TAMANHO_EXCEDIDO` |
| `Content-Type` ausente, inválido ou não aceito | 415 | `FORMATO_NAO_ACEITO` (`campo`: `formatoMidia`) |
| Conteúdo sem a assinatura do contêiner declarado | 415 | `CONTEUDO_INCOMPATIVEL` |
| Transcrição sem conteúdo utilizável | 422 | `TRANSCRICAO_INUTILIZAVEL` |
| Limite de transcrições simultâneas | 429 | `CONCORRENCIA_EXCEDIDA` |
| Quota por minuto ou diária esgotada | 429 | `QUOTA_EXCEDIDA` (com `Retry-After`) |
| Serviço externo indisponível, rejeitado, expirado ou com resposta inválida | 503 | `TRANSCRICAO_INDISPONIVEL` |
| Falha inesperada | 500 | `ERRO_INTERNO` (handler existente) |

`Retry-After` (em segundos, arredondado para cima) é enviado **somente** nas rejeições por quota, em que a aplicação consegue calculá-lo. Não é enviado em `CONCORRENCIA_EXCEDIDA` nem em `503`.

**Timeout externo (504) não é distinguido.** A causa de `TranscricaoIndisponivelException` é uma falha interna e não pública do adaptador; classificá-la como timeout exigiria ampliar o contrato aprovado na IA-01.1/IA-01.2. Por isso, timeout, falha de conexão, rejeição de credencial, HTTP 429/5xx do fornecedor e resposta inválida resultam todos em `503`. O código `504` **não é produzido** nesta etapa.

## 6. Limite de tamanho e leitura do corpo

O limite é aplicado na **borda HTTP durante a leitura** e continua existindo como invariante de `TranscreverAudioCommand` (validação antecipada da IA-01.1).

1. `Content-Length` declarado acima de 2.097.152 bytes é rejeitado com `413` **antes** da admissão e da leitura do corpo.
2. A leitura efetiva é limitada a 2.097.153 bytes (limite mais um) por `InputStream.readNBytes`; o excesso é detectado sem ler o restante.
3. 2.097.152 bytes são aceitos; 2.097.153 são rejeitados.
4. O limite vale com ou sem `Content-Length` e com `Transfer-Encoding: chunked`; não depende do cabeçalho.
5. Não há `@RequestBody byte[]`, leitura integral ilimitada nem arquivos temporários; o áudio permanece somente em memória.

Memória por requisição: até cerca de 2 MiB do corpo lido, mais cópias defensivas do `TranscreverAudioCommand` e do corpo multipart enviado ao fornecedor. Com o limite padrão de 2 transcrições simultâneas, o consumo é limitado.

Quando a rejeição ocorre sem consumir o corpo (por exemplo, `Content-Length` declarado acima do limite), o servidor HTTP embutido pode manter a conexão aberta para descartar o corpo restante, dentro de seus próprios limites (`maxSwallowSize` e tempos de conexão). Isso **não** é tratado por este controle; veja [limitações](#13-limitações-conhecidas).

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

## 9. Concorrência e quotas

Controle local, pequeno e de memória limitada (`AdmissaoTranscricao`), sem Redis, banco, filas nem armazenamento por IP. O cabeçalho `X-Forwarded-For` não é considerado.

| Limite | Padrão | Comportamento |
| --- | --- | --- |
| Transcrições simultâneas | 2 | Aquisição não bloqueante (semáforo). A requisição excedente é rejeitada imediatamente com `429`, **sem fila**. |
| Solicitações por minuto | 6 | Janela deslizante de 60 s. Excesso: `429` com `Retry-After`. |
| Solicitações por dia | 100 | Janela deslizante de 24 h. Excesso: `429` com `Retry-After`. |

- A admissão ocorre **antes da leitura do corpo**. Rejeições por cabeçalho (formato inválido, `Content-Length` acima do limite) ocorrem antes da admissão e **não consomem quota**; rejeições por concorrência também não. Consomem quota as requisições admitidas, mesmo que depois falhem por corpo vazio, assinatura incompatível ou erro do fornecedor.
- Quando a quota minuto e a diária estão esgotadas ao mesmo tempo, o `Retry-After` é o maior dos dois.
- A vaga simultânea é liberada em **todos** os caminhos (sucesso, validação, erro do fornecedor, timeout e falha inesperada) por `try-with-resources`; o fechamento é idempotente.
- A memória é limitada: cada janela guarda no máximo o respectivo teto (6 e 100 instantes por padrão; no máximo 600 e 10.000 pelos tetos de configuração).
- As quotas são **globais por instância**, **não são distribuídas entre réplicas** e **reiniciam com o processo**.
- Este controle **não oferece proteção completa contra ataques volumétricos nem contra conexões lentas**: uma conexão lenta que tenha sido admitida mantém a vaga até o término da leitura. A exposição real depende de limites no servidor HTTP e em proxy reverso (tamanho, tempo de leitura do corpo, conexões e taxa), a serem validados no laboratório.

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
- Sem proteção própria contra conexões lentas ou ataques volumétricos; depende de servidor HTTP e proxy.
- Ao rejeitar por `Content-Length` declarado sem consumir o corpo, o servidor embutido pode manter a conexão aberta até seus limites internos; o cliente (BFF) deve tratar resets de conexão durante o envio de corpos grandes.
- A validação de assinatura de contêiner é mínima e não comprova integridade do áudio.
- Não há contrato OpenAPI para este endpoint.

## 14. Testes

Em `backend/src/test/java/.../ocorrencia/infrastructure/web/transcricao/`:

- `FormatoDeAudioTest`, `LeitorDeCorpoLimitadoTest`, `AdmissaoTranscricaoTest` e `TranscricaoHttpPropertiesTest`: unidades (inclui concorrência determinística com relógio injetável e verificação do limite de memória das janelas).
- `TranscricaoControllerTest`: contrato HTTP, formatos, limites, erros, ausência de conteúdo sensível, segurança (acesso anônimo restrito, rotas profissionais protegidas, CORS) e número de cadeias.
- `TranscricaoAdmissaoHttpTest`: concorrência, quota, `Retry-After` e liberação de vaga após sucesso e falhas.
- `TranscricaoHttpDesabilitadoTest` e `TranscricaoHttpConfigurationTest`: matriz de habilitação e falhas seguras de configuração.
- `TranscricaoHttpIntegrationTest`: servidor HTTP real (Tomcat) com PostgreSQL descartável, adaptador Groq real apontando para um simulador local em loopback (**nenhuma chamada à Groq real**), cobrindo corpo com `Content-Length`, `Transfer-Encoding: chunked`, `Content-Length` declarado acima do limite, três formatos, falhas e timeout do fornecedor, concorrência real, segurança, CORS e ausência de persistência.
