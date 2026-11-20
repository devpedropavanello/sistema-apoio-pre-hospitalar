# Captura opcional de áudio e revisão da transcrição na PWA do cidadão (IA-01.5 e IA-01.6)

Este documento descreve o comportamento **efetivamente implementado** nas etapas IA-01.5 (captura e transcrição) e IA-01.6 (revisão humana e aplicação explícita). Código de referência: `frontend/src/features/ocorrencias/relato-por-audio/`, integrado ao formulário em `frontend/src/features/ocorrencias/registrar-ocorrencia-form.tsx`. Quando houver diferença entre este texto e o código, vale o código.

> **Escopo.** Protótipo acadêmico, com **dados sintéticos**. A transcrição é um texto auxiliar: não é diagnóstico, não classifica risco e não substitui o atendimento de emergência (192). **Nenhuma validação em dispositivo real, em Safari/iPhone ou em PWA instalada foi executada**, e a Groq real não foi testada. A validação integrada com fornecedor simulado e suas pendências estão em [`../validacao-ia-01-7.md`](../validacao-ia-01-7.md) (IA-01.7).

## 1. Comportamento

- A seção "Relato por áudio (opcional)" fica no formulário de registro, logo após a descrição. O formulário manual não muda: nenhuma validação, campo ou comportamento do botão de registro depende do áudio.
- O microfone só é solicitado (`getUserMedia({ audio: true })`) depois que o cidadão aciona **Gravar relato por áudio**. Não há vídeo.
- Controles: gravar, parar, cancelar, ouvir (player nativo `<audio controls>`), transcrever, tentar novamente (somente por ação explícita), gravar novamente e descartar.
- **Nada é enviado automaticamente.** O áudio só vai ao BFF quando o cidadão aciona **Transcrever áudio**. Gravar, parar ou transcrever **não registram a ocorrência** e **não alteram** a descrição, o telefone nem o endereço.
- Ao concluir, o texto transcrito é exibido para revisão dentro da própria seção (ver [seção 8](#8-revisão-humana-e-aplicação-explícita-ia-016)). Ele fica **somente em memória** e nunca é aplicado à descrição sem uma ação explícita do cidadão.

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
- Após o registro ser **confirmado** (HTTP 201 com corpo válido), o formulário remonta a seção de áudio (`key` incrementada apenas nesse desfecho). A desmontagem encerra todo o ciclo de vida: invalida a geração das operações, cancela a gravação e interrompe todos os tracks, aborta a transcrição pendente, revoga a URL temporária e descarta Blob e texto. Uma permissão de microfone concedida depois disso tem os tracks interrompidos imediatamente, sem iniciar gravador, e respostas tardias são ignoradas. O próximo registro começa com a seção em estado inicial. Isso vale também para o texto em revisão (original e editado) e para o estado da aplicação (seção 8).
- Registro recusado (validação local ou HTTP), falha de rede, tempo esgotado ou resultado indeterminado **não** descartam gravação nem transcrição: o cidadão só os perde por ação explícita (descartar, cancelar ou gravar novamente).
- Testes automatizados usam `MediaRecorder`, `getUserMedia` e `fetch` simulados (`frontend/tests/relato-audio-*.test.tsx`); não substituem a validação manual em navegadores e dispositivos reais.

## 8. Revisão humana e aplicação explícita (IA-01.6)

Código de referência: `relato-por-audio/revisao-da-transcricao.tsx` (interface e estado temporário), `relato-por-audio/aplicacao-da-transcricao.ts` (regra de combinação) e `registrar-ocorrencia-form.tsx` (dono do estado da descrição).

- **Revisão humana.** Quando a transcrição termina com sucesso, o texto aparece em um campo de texto editável ("Texto transcrito para revisão"), acompanhado do aviso de que é uma **transcrição automática**, pode conter erros, **não é diagnóstico nem informação clínica validada** e deve ser conferida. O campo não tem `maxlength`: nada é truncado silenciosamente.
- **Edição antes da aplicação.** O cidadão pode corrigir o texto livremente. Editar não altera a descrição, não reenvia o áudio, não dispara nova transcrição e não registra a ocorrência. As edições são mantidas enquanto a gravação associada existir; descartar a gravação ou gravar novamente descarta também o texto em revisão (a interface avisa isso).
- **Aplicação explícita.** Somente o clique no botão de aplicação usa o texto revisado. Gravar, parar, transcrever, editar o texto, cancelar, erro e resposta tardia **nunca** modificam a descrição. Texto vazio ou só com espaços não pode ser aplicado.
  - **Descrição vazia** (ou só com espaços): botão **Usar na descrição**.
  - **Descrição com conteúdo:** o cidadão escolhe **Acrescentar à descrição** ou **Substituir descrição** (nenhuma vem selecionada) e depois aciona **Aplicar à descrição**. Escolher não altera nada. Substituir informa que o conteúdo atual da descrição será removido. **Enter nos botões de opção (radios) não submete o formulário nem seleciona a opção**: Espaço seleciona, as setas navegam entre as opções e só o botão de aplicação (por clique ou Enter) usa o texto. Enter nos demais campos e no botão de registrar mantém o comportamento normal do formulário.
  - **Acrescentar** preserva o relato manual e adiciona o texto revisado depois de uma linha em branco; espaços e quebras finais do relato manual não são duplicados.
- **Valor atual.** A combinação usa o valor da descrição no momento do clique (o formulário é o único dono do estado), inclusive se o cidadão continuou digitando durante a transcrição ou a revisão.
- **Limites.** Valem as mesmas regras da descrição manual: no máximo 4.000 pontos de código, contados após remover espaços das extremidades como a validação do formulário, e sem caractere nulo. Ao acrescentar, o limite considera o conteúdo já presente. Se o resultado excedesse o limite, nada é aplicado, a descrição e o texto editado são preservados e a interface pede para reduzir o texto. O caractere nulo é recusado também quando já está na descrição manual (ao acrescentar): a aplicação não é confirmada, nada é alterado e a interface pede para removê-lo (corrigido na IA-01.7; ao substituir, a descrição anterior é descartada e não interfere). As validações da descrição não foram alteradas.
- **Aplicação duplicada.** Depois de aplicar, o controle fica marcado como indisponível (`aria-disabled`, sem perder o foco) e a interface confirma que o texto foi aplicado. Cliques repetidos não repetem a operação. Uma nova aplicação só é possível depois que o texto em revisão ou a descrição forem alterados, ou com uma nova transcrição, sempre por nova decisão do cidadão. Não há histórico nem desfazer.
- **Durante o envio** do registro, a aplicação fica bloqueada.
- **Sem registro automático e sem classificação.** Aplicar o texto não registra a ocorrência, não classifica risco e não substitui a avaliação humana. O cidadão confere a descrição e decide registrar.
- **Registro confirmado.** Além do descrito na seção 7, o texto original, o texto editado e o estado da aplicação são descartados com a remontagem da seção. Se, depois da remontagem, o foco ficar no corpo da página (por exemplo, quando o botão de registrar é desabilitado durante o envio ou o envio parte de um controle da própria seção), ele volta ao botão de registrar; um foco que já esteja em outro controle não é movido.
- **Falhas e resultado indeterminado** (validação local ou do servidor, 400, 422, 502, 503, rede, tempo esgotado, 201 com corpo inválido) preservam a gravação, o texto em revisão e a descrição (inclusive o texto já aplicado, que passa a fazer parte da edição manual). Não há reenvio automático.
- **Privacidade.** Nada é persistido (sem `localStorage`, `sessionStorage` ou IndexedDB) nem registrado no console.
- **Limitações.** A qualidade da transcrição depende do serviço externo, que só funciona com o BFF e o backend habilitados e configurados (seção 7). Os testes usam `MediaRecorder`, `getUserMedia` e `fetch` simulados (`frontend/tests/relato-audio-revisao.test.tsx`, `relato-audio-aplicacao-texto.test.ts`); **não houve validação em Safari/iPhone nem em dispositivo real**, e nenhuma homologação clínica.
