# Contrato HTTP do BFF de transcrição de áudio (Next.js)

Este documento descreve o comportamento **efetivamente implementado** na etapa IA-01.4: o Route Handler `POST /api/v1/transcricoes` do Next.js, que recebe o áudio do navegador e o repassa à API Spring Boot (contrato em [`transcricao-audio-http.md`](transcricao-audio-http.md)). Código de referência: `frontend/src/app/api/v1/transcricoes/route.ts` e `frontend/src/lib/transcricao/`. Quando houver diferença entre este texto e o código, vale o código.

> **Escopo.** Protótipo acadêmico, para demonstração em ambiente controlado e com **dados sintéticos**. A rota está **desabilitada por padrão**, **não foi homologada com a Groq real** nem clinicamente e **não está autorizada para exposição na internet**. A transcrição é apenas um texto auxiliar: não é diagnóstico, classificação clínica nem substitui o atendimento convencional. A captura opcional de áudio na PWA (IA-01.5) está descrita em [`transcricao-audio-pwa.md`](transcricao-audio-pwa.md).

## 1. Visão geral

Fluxo: PWA Next.js → **BFF Next.js** → API Spring Boot → `TranscreverAudioUseCase` → adaptador Groq/Whisper. O navegador usa o mesmo caminho da API (`/api/v1/transcricoes`) e nunca conhece o endereço interno do backend nem a chave da Groq.

| Método | Rota | Autenticação |
| --- | --- | --- |
| `POST` | `/api/v1/transcricoes` | Nenhuma (fluxo do cidadão). Cookies, `Authorization` e tokens CSRF profissionais **não são lidos nem encaminhados**. |

Runtime Node.js (padrão do App Router). Nenhum outro método é exposto (`GET` retorna `405`). Não há `Access-Control-Allow-*`: CORS não é flexibilizado.

## 2. Habilitação e configuração (somente servidor)

| Variável | Padrão | Efeito |
| --- | --- | --- |
| `BFF_TRANSCRICAO_ENABLED` | ausente (desabilitada) | Somente o literal `true` habilita. Qualquer outro valor mantém `503 SERVICO_NAO_CONFIGURADO`. |
| `BFF_TRANSCRICAO_ALLOWED_ORIGINS` | ausente | Origens do navegador aceitas, separadas por vírgula (esquema, host e porta, sem caminho, query, fragmento ou credenciais). Ausente ou com qualquer entrada inválida: `503`. |
| `BACKEND_API_ORIGIN` | — | Variável já usada pelo registro de ocorrências; o BFF reutiliza a mesma validação e acrescenta o caminho fixo `/api/v1/transcricoes`. |

Nenhuma usa o prefixo `NEXT_PUBLIC_`. A habilitação do BFF **não** habilita o backend: a API também exige `GROQ_TRANSCRICAO_ENABLED=true` e `TRANSCRICAO_HTTP_ENABLED=true`. Sem isso, o backend responde com erro (`401`, por rota inexistente na cadeia protegida) e o BFF devolve `502 RESPOSTA_INVALIDA`.

## 3. Requisição

- Corpo **binário** (sem JSON, Base64 ou multipart).
- `Content-Type`: `audio/webm`, `audio/mp4` ou `audio/ogg`, opcionalmente com o único parâmetro `codecs` (1 a 64 caracteres de `A-Za-z0-9.,+_ -`, opcionalmente entre aspas). Mesma regra do backend; o valor aceito é repassado sem alteração.
- Tamanho: de 1 a **2.097.152 bytes**.
- `Origin`: obrigatório e igual a uma das origens configuradas.

O BFF **não** valida a assinatura do contêiner nem a integridade do áudio: um MIME aceito não comprova um áudio válido. A conferência mínima da assinatura continua no backend (`415 CONTEUDO_INCOMPATIVEL`).

## 4. Respostas

Sucesso, `200`: `{"texto":"..."}` com `Content-Type: application/json` e `Cache-Control: no-store`. O texto é entregue sem alteração; qualquer outro campo do backend é descartado.

Erro: `{"codigo":"...","mensagem":"..."}` (mensagens públicas fixas, sem conteúdo do backend), também com `Cache-Control: no-store`.

| HTTP | `codigo` | Origem |
| --- | --- | --- |
| 400 | `VAZIO`, `CORPO_ILEGIVEL` | BFF ou backend |
| 400 | `REQUISICAO_INVALIDA` | Backend com código não reconhecido |
| 403 | `ORIGEM_NAO_PERMITIDA` | BFF |
| 408 | `ENVIO_EXPIRADO` | BFF: o cliente não terminou de enviar dentro do prazo |
| 413 | `TAMANHO_EXCEDIDO` | BFF ou backend |
| 415 | `FORMATO_NAO_ACEITO` | BFF ou backend |
| 415 | `CONTEUDO_INCOMPATIVEL` | Backend |
| 422 | `TRANSCRICAO_INUTILIZAVEL` | Backend |
| 429 | `CONCORRENCIA_EXCEDIDA` | BFF ou backend (sem `Retry-After`) |
| 429 | `QUOTA_EXCEDIDA` | BFF ou backend (com `Retry-After`) |
| 429 | `LIMITE_EXCEDIDO` | Backend com código não reconhecido |
| 499 | `REQUISICAO_CANCELADA` | BFF: o cliente cancelou; a resposta existe apenas por completude |
| 502 | `FALHA_DE_COMUNICACAO` | Conexão recusada, encerrada, resetada ou resposta cortada |
| 502 | `RESPOSTA_INVALIDA` | Status inesperado (inclusive `401`, `403`, `404`, `408`, `5xx`, redirecionamento), JSON inválido, `texto` ausente, vazio ou não textual, resposta acima de 64 KiB |
| 503 | `TRANSCRICAO_INDISPONIVEL` | Backend |
| 503 | `SERVICO_NAO_CONFIGURADO` | BFF desabilitado ou mal configurado |
| 504 | `TEMPO_ESGOTADO` | BFF: o backend não respondeu em 30 s |

- Para os códigos 400, 413, 415, 422, 429 e 503 do backend, o BFF lê até 64 KiB, aceita apenas `codigo` pertencente à lista permitida para aquele status e descarta o restante (`title`, `detail`, URLs, stack traces).
- `Retry-After` do backend só é preservado em `QUOTA_EXCEDIDA`, quando for inteiro de 1 a 86.400. Nos 429 do BFF, o valor é calculado localmente.
- O `408 ENVIO_EXPIRADO` do backend (prazo de recebimento da API) é tratado como `502 RESPOSTA_INVALIDA`, sem nova tentativa. O BFF encaminha um áudio já completo em memória, então essa expiração indica falha no trecho BFF → API, e não lentidão do cidadão; por isso não é convertida no `408 ENVIO_EXPIRADO` do próprio BFF.
- **Um `401` do backend nunca é repassado como `401`.** O histórico da IA-01.3 registra que uploads interrompidos podem provocar um redispatch interno com `401`; ele não indica sessão inválida do cidadão e não inicia nenhum fluxo de autenticação.

## 5. Validação de origem

Reutiliza `validarOrigem` (BFF profissional): o cabeçalho `Origin` é obrigatório e comparado, por igualdade exata, com a lista configurada. Ficam rejeitados com `403`: ausente, vazio, `null`, malformado, com barra final ou caminho, e esquema, host ou porta diferentes. Cabeçalhos de proxy (`X-Forwarded-*`, `Forwarded`) e o `Host` **não** participam da decisão. Nenhuma origem é aceita por padrão e CORS não é flexibilizado. Não há token CSRF próprio: a rota é anônima e não usa cookies, então não há credencial ambiente a proteger; a verificação de `Origin` impede que outro site use o navegador do usuário para consumir a quota.

## 6. Limite de entrada e memória

1. `Content-Length` numérico acima de 2.097.152 é rejeitado com `413` **sem ler o corpo**.
2. A leitura efetiva é feita em fluxo, num buffer único de 2 MiB, e é interrompida (com cancelamento do fluxo) ao ultrapassar o limite; vale com ou sem `Content-Length` e com `Transfer-Encoding: chunked`.
3. `request.arrayBuffer()` não é usado. Não há arquivos temporários nem persistência.
4. O buffer validado é entregue ao `fetch` sem nova cópia. Com 2 requisições simultâneas, o consumo é de cerca de 4 MiB mais o das conexões.
5. Entradas rejeitadas por origem, formato ou `Content-Length` não consomem quota nem acionam o backend; corpo vazio ou acima do limite durante a leitura consomem quota (como no backend).

## 7. Comunicação com o backend

`POST` para `<BACKEND_API_ORIGIN>/api/v1/transcricoes` com os mesmos bytes, `Content-Type` validado e `Accept: application/json`. Nenhum outro cabeçalho da requisição é copiado. `redirect: "error"`, `credentials: "omit"`, `cache: "no-store"`. **Sem retry**, inclusive após timeout ou conexão interrompida: o resultado remoto é desconhecido e o POST não é reenviado. Nada de áudio ou texto é registrado em log.

## 8. Prazo e cancelamento

Um único prazo de **30 s** cobre a leitura do envio do cliente, o `fetch` e a leitura da resposta (o adaptador Groq tem prazo total de 20 s, mais a latência do backend). Estouro durante o envio: `408`; durante a comunicação com o backend: `504`. O cancelamento do cliente (`request.signal`) aborta o `fetch` em curso e libera a vaga local. O abort é local: ele fecha a conexão com o backend, mas **não garante** que o backend ou a Groq interrompam o trabalho nem que a requisição já recebida não tenha sido processada (e consumido quota).

## 9. Controle de abuso local

Controle pequeno, em memória, por instância do processo Node.js: **2 transcrições simultâneas**, **6 por minuto** e **100 por dia** (janelas deslizantes com monotonic clock, memória limitada aos tetos), sem fila: o excedente recebe `429` imediatamente, antes de ler o corpo. A vaga é liberada em todos os caminhos. Não há identificação por IP nem uso de `X-Forwarded-For`.

Limitações: os contadores são **locais e voláteis** (reiniciam com o processo, não são compartilhados entre processos, réplicas ou execuções serverless), são **globais** (um cliente pode esgotar a quota dos demais) e **não protegem contra ataques volumétricos ou conexões lentas**: o prazo de 30 s limita o tempo de retenção de cada vaga. O backend continua sendo a última barreira de admissão. A exposição fora de laboratório exige limites em proxy reverso (tamanho, tempo de leitura, conexões e taxa).

## 10. O que o BFF não faz

Não grava áudio nem transcrição, não cria ocorrência, não altera a descrição, não classifica clinicamente, não autentica profissionais e não aciona a Groq diretamente. **A revisão humana obrigatória** do texto, e sua aplicação explícita à descrição, são responsabilidade da PWA (IA-01.6).

## 11. Testes

Em `frontend/tests/`: `transcricao-formato-e-admissao.test.ts` (MIME e admissão), `transcricao-handler.test.ts` (contrato, limites, Origin, headers, mapeamento, timeout, abort, reset de conexão e concorrência, contra servidores HTTP locais), `transcricao-rota.test.ts` (habilitação por ambiente) e `http/transcricao-http.test.ts` (`next start` real, `Content-Length`, chunked, Origin e desabilitação). Nenhum deles acessa a Groq real.
