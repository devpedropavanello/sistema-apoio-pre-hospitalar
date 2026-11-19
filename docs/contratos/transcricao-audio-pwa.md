# Captura opcional de áudio na PWA do cidadão (IA-01.5)

Este documento descreve o comportamento **efetivamente implementado** na etapa IA-01.5. Código de referência: `frontend/src/features/ocorrencias/relato-por-audio/`, integrado ao formulário em `frontend/src/features/ocorrencias/registrar-ocorrencia-form.tsx`. Quando houver diferença entre este texto e o código, vale o código.

> **Escopo.** Protótipo acadêmico, com **dados sintéticos**. A transcrição é um texto auxiliar: não é diagnóstico, não classifica risco e não substitui o atendimento de emergência (192). **Nenhuma validação em dispositivo real, em Safari/iPhone ou em PWA instalada foi executada**, e a Groq real não foi testada. A revisão humana e a aplicação do texto à descrição pertencem à IA-01.6 e **não existem ainda**.

## 1. Comportamento

- A seção "Relato por áudio (opcional)" fica no formulário de registro, logo após a descrição. O formulário manual não muda: nenhuma validação, campo ou comportamento do botão de registro depende do áudio.
- O microfone só é solicitado (`getUserMedia({ audio: true })`) depois que o cidadão aciona **Gravar relato por áudio**. Não há vídeo.
- Controles: gravar, parar, cancelar, ouvir (player nativo `<audio controls>`), transcrever, tentar novamente (somente por ação explícita), gravar novamente e descartar.
- **Nada é enviado automaticamente.** O áudio só vai ao BFF quando o cidadão aciona **Transcrever áudio**. Gravar, parar ou transcrever **não registram a ocorrência** e **não alteram** a descrição, o telefone nem o endereço.
- Ao concluir, a interface apenas informa que a transcrição terminou. O texto fica **somente em memória** no estado do hook (`useRelatoPorAudio`) para a IA-01.6 e não é exibido nem aplicado.

## 2. Requisitos do navegador

Exige contexto seguro (HTTPS, ou `localhost`) e as APIs `navigator.mediaDevices.getUserMedia`, `MediaRecorder` (com `isTypeSupported`), `URL.createObjectURL` e `URL.revokeObjectURL`. Sem elas, a seção informa a indisponibilidade e o formulário manual continua disponível. A instalação da PWA **não** é exigida.

## 3. Formatos

O formato é escolhido pelo suporte real do navegador (`MediaRecorder.isTypeSupported`), na ordem: `audio/webm;codecs=opus`, `audio/mp4;codecs=mp4a.40.2`, `audio/mp4`, `audio/ogg;codecs=opus`. Depois de criar o gravador, vale o `mimeType` efetivo (ou o solicitado, se o navegador não o informar); ele é validado com a mesma regra do BFF (`validarFormatoDeAudio`) **antes** da gravação e **antes** do envio. Formato fora do contrato resulta em indisponibilidade, sem conversão, FFmpeg ou troca silenciosa de `Content-Type`. O `Content-Type` enviado é exatamente o do Blob gravado.

## 4. Limites

- Duração: **60 s** (encerramento normal, preservando o áudio). A duração é medida com `performance.now()`; os blocos de `dataavailable` chegam a cada 1 s e não são usados como relógio.
- Tamanho: **2.097.152 bytes**. Acima disso a gravação é interrompida e **descartada** (o áudio parcial não é enviado). Gravação vazia é rejeitada. O bitrate solicitado é de 64 kbit/s, adequado à voz; o navegador pode ignorá-lo.
- Prazo local da transcrição: **35 s** (o BFF tem prazo total de 30 s). Sem retry automático.

## 5. Ciclo de vida e limpeza

- Uma gravação e uma transcrição ativas por vez; um contador de geração invalida callbacks de operações canceladas, substituídas ou de componente desmontado.
- Todos os `MediaStreamTrack` são interrompidos na parada normal, no cancelamento, em erro, ao exceder limites, ao regravar e na desmontagem. Permissão que chega depois do cancelamento ou da desmontagem tem os tracks interrompidos imediatamente, sem iniciar gravação.
- A URL temporária (`URL.createObjectURL`) existe apenas para áudio válido, é única, e é revogada ao descartar, regravar e desmontar. Nada é persistido (`localStorage`, `sessionStorage`, IndexedDB, arquivos).
- Parar (`stop`) preserva o último bloco: o Blob só é montado no evento `stop` do gravador. Cancelar descarta tudo e ignora eventos tardios.
- Cancelar a transcrição aborta apenas a requisição do navegador (`AbortController`); o serviço **pode** já ter recebido ou processado o áudio, e a interface informa isso.

## 6. Requisição e erros

`POST /api/v1/transcricoes` (mesma origem), corpo binário (o próprio Blob), cabeçalho `Content-Type` apenas; `credentials: "omit"`, `cache: "no-store"`, `redirect: "error"`. O `Origin` é enviado pelo navegador e validado pelo BFF.

Os erros seguem o [contrato do BFF](transcricao-audio-bff.md) por status (400, 403, 408, 413, 415, 422, 429, 499, 502, 503, 504), com mensagens públicas fixas. Um `401` inesperado é tratado como resposta inesperada, nunca como erro de autenticação do cidadão. `Retry-After` de 1 a 86.400 s em respostas 429 é apresentado como **orientação**, sem garantia de disponibilidade. Cancelamento do usuário e prazo local são decididos pelo estado local do `AbortController`, não por HTTP 499.

## 7. Configuração e limitações

- A transcrição só funciona com o BFF e o backend habilitados e configurados (ver [BFF](transcricao-audio-bff.md) e [HTTP](transcricao-audio-http.md)). A PWA **não** sabe se o BFF está habilitado: com a integração desabilitada (padrão), a gravação funciona, mas a transcrição retorna `503` e a interface informa que o serviço está indisponível ou não habilitado.
- Após o registro ser **confirmado** (HTTP 201 com corpo válido), o formulário remonta a seção de áudio (`key` incrementada apenas nesse desfecho). A desmontagem encerra todo o ciclo de vida: invalida a geração das operações, cancela a gravação e interrompe todos os tracks, aborta a transcrição pendente, revoga a URL temporária e descarta Blob e texto. Uma permissão de microfone concedida depois disso tem os tracks interrompidos imediatamente, sem iniciar gravador, e respostas tardias são ignoradas. O próximo registro começa com a seção em estado inicial.
- Registro recusado (validação local ou HTTP), falha de rede, tempo esgotado ou resultado indeterminado **não** descartam gravação nem transcrição: o cidadão só os perde por ação explícita (descartar, cancelar ou gravar novamente).
- Testes automatizados usam `MediaRecorder`, `getUserMedia` e `fetch` simulados (`frontend/tests/relato-audio-*.test.tsx`); não substituem a validação manual em navegadores e dispositivos reais.
