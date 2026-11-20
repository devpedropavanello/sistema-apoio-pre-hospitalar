# Contrato interno `ESTRUTURACAO_RELATO` — versão 1

Este documento descreve o comportamento **efetivamente implementado** na etapa IA-02.1 (branch `feat/ia-02-estruturacao-relato-json`). As referências a classes, campos, códigos de erro e limites foram conferidas nas classes de `ocorrencia/application` e nos testes. Todos os exemplos usam dados fictícios.

> **Escopo.** É um contrato **interno** de um protótipo acadêmico. Na etapa IA-02.1 existiam apenas o contrato, o caso de uso e a porta de saída. O adaptador Gemini da porta de saída foi adicionado na IA-02.2 e está descrito em [`estruturacao-relato-gemini.md`](estruturacao-relato-gemini.md); foi exercitado somente com servidor simulado e permanece desabilitado por padrão. A exposição HTTP sobre ocorrências já registradas foi adicionada na IA-02.3 e está descrita em [`estruturacao-relato-http.md`](estruturacao-relato-http.md). **Continua não existindo persistência** do resultado: ele é produzido em memória e devolvido na resposta.

## Sumário

1. [Finalidade](#1-finalidade)
2. [Versão e identificação](#2-versão-e-identificação)
3. [Relação com os contratos existentes](#3-relação-com-os-contratos-existentes)
4. [Componentes](#4-componentes)
5. [Entrada e normalização](#5-entrada-e-normalização)
6. [Candidatos do fornecedor](#6-candidatos-do-fornecedor)
7. [Resultado canônico e estados](#7-resultado-canônico-e-estados)
8. [Evidências e posições Unicode](#8-evidências-e-posições-unicode)
9. [Ambiguidades](#9-ambiguidades)
10. [Conflitos](#10-conflitos)
11. [Significado da ausência de informação](#11-significado-da-ausência-de-informação)
12. [Limites](#12-limites)
13. [Falhas](#13-falhas)
14. [Restrições de uso clínico](#14-restrições-de-uso-clínico)
15. [Exemplo sintético](#15-exemplo-sintético)
16. [JSON Schema](#16-json-schema)
17. [Testes](#17-testes)
18. [Limitações e etapas seguintes](#18-limitações-e-etapas-seguintes)

## 1. Finalidade

Receber a descrição textual de um relato e devolver um resultado **tipado, versionado e validado** com: queixa principal, achados do catálogo existente, declarações afirmativas e negativas, desconhecimento explícito, informações não extraídas, ambiguidades, conflitos e **evidências rastreáveis ao texto processado**.

O fornecedor de IA (futuramente o Gemini, na IA-02.2) produz apenas **candidatos com citações literais**. A API valida a estrutura, localiza cada citação no texto, calcula as posições, detecta conflitos e monta o resultado final. O contrato é independente de qualquer fornecedor.

## 2. Versão e identificação

| Campo | Valor | Origem |
| --- | --- | --- |
| `tipoContrato` | `ESTRUTURACAO_RELATO` | Definido pela aplicação (`EstruturarRelatoResult.TIPO_CONTRATO`). |
| `versaoContrato` | `1` | Definido pela aplicação (`EstruturarRelatoResult.VERSAO_CONTRATO`). |
| `processadoEm` | Instante UTC | Gerado com o `Clock` injetado, truncado para microssegundos. |

`tipoContrato` e `versaoContrato` não são componentes do `record`: são métodos que devolvem constantes, de modo que um resultado não pode declarar outra versão.

## 3. Relação com os contratos existentes

| Contrato / tipo existente | Tratamento |
| --- | --- |
| `relato-estruturado-v1` (relato manual) | **Intacto.** `EstadoInformacao` não foi alterado; `AMBIGUO` pertence apenas a este contrato (`EstadoQueixaPrincipal`). |
| `pre-avaliacao-interna` | **Intacto.** Este contrato não produz `DadosPreAvaliacao`, nem `ResultadoPreAvaliacao`. |
| `avaliacao-ocorrencia-interna` | **Intacto.** |
| `CodigoAchado` | **Reutilizado** sem alteração (`SANGRAMENTO`, `DIFICULDADE_RESPIRATORIA`, `ALTERACAO_RESPONSIVIDADE`). |
| `EstadoAchado` | **Reutilizado** sem alteração (`AFIRMADO`, `NEGADO_EXPLICITAMENTE`, `DESCONHECIDO`, `NAO_INFORMADO`). |
| `MotivoPendencia` | **Reutilizado** apenas com `AMBIGUIDADE` e `CONFLITO`; `PendenciaExtracao` rejeita `CONTEUDO_NAO_REPRESENTAVEL`. |
| `EvidenciaRef` (`fonte` UUID + `revisao`) | **Não reutilizado.** Referencia a revisão de uma fonte, e não um intervalo de texto; por isso foi criado `TrechoEvidencia`. |

Tipos novos, todos imutáveis (`record`): `EstruturarRelatoResult`, `QueixaPrincipalExtraida`, `AchadoExtraido`, `PendenciaExtracao`, `AlvoPendencia`, `TrechoEvidencia`, além de `EstadoQueixaPrincipal` e `LimitesEstruturacaoRelato`.

## 4. Componentes

Pacote base: `br.com.pavanello.prehospitalar.ocorrencia.application`.

| Pacote | Tipo | Papel |
| --- | --- | --- |
| `port.in` | `EstruturarRelatoUseCase` | Porta de entrada: `estruturar(EstruturarRelatoCommand)`. |
| `port.in.command` | `EstruturarRelatoCommand` | Valida e normaliza a descrição. |
| `port.in.result` | `EstruturarRelatoResult` e tipos acima | Resultado canônico. |
| `port.out` | `ServicoEstruturacaoRelato` | Porta de saída: `extrair(String descricao)`. |
| `port.out` | `ExtracaoRelato` | Candidatos devolvidos pelo fornecedor (citações literais). |
| `service` | `EstruturarRelatoService` | Implementa o caso de uso; composição explícita, sem `@Service`. |
| `service` | `LocalizadorDeCitacoes` | Localiza citações no texto (visibilidade de pacote). |
| `exception` | `EstruturacaoRelatoEntradaInvalidaException`, `ExtracaoRelatoInvalidaException`, `EstruturacaoRelatoIndisponivelException` | Falhas tipadas (seção 13). |

O serviço é criado por `new EstruturarRelatoService(servicoEstruturacaoRelato, clock)`. Nenhuma configuração Spring foi adicionada: ainda não existe implementação da porta de saída para registrar.

## 5. Entrada e normalização

`EstruturarRelatoCommand(String descricao)` aplica, nesta ordem:

1. `null` ou texto vazio após `strip()` → `OBRIGATORIO`.
2. Mais de **4.000 pontos de código** após `strip()` → `TAMANHO_EXCEDIDO` (mesmo limite de `Ocorrencia.TAMANHO_MAXIMO_DESCRICAO`).
3. Presença de **U+0000** ou de unidade UTF-16 substituta isolada → `FORMATO_INVALIDO`.

**Normalização:** somente `String.strip()` (remove espaços e quebras de linha das extremidades), exatamente como `Ocorrencia.create`. Não há normalização Unicode (NFC/NFD), troca de caixa nem alteração de espaços internos. O texto resultante é o **texto processado**: é o que a porta de saída recebe e o que serve de base para todas as posições.

Uma entrada inválida falha na construção do command, **antes** de qualquer chamada ao fornecedor.

## 6. Candidatos do fornecedor

`ServicoEstruturacaoRelato.extrair(descricao)` devolve um `ExtracaoRelato`:

| Campo | Conteúdo |
| --- | --- |
| `queixaPrincipal` | **Obrigatória.** `estado` (`EstadoQueixaPrincipal`) e `citacoes`. O fornecedor deve declarar explicitamente `NAO_INFORMADO`; omitir a queixa é uma resposta inválida. |
| `achados` | Lista (pode ser vazia) de `codigo`, `estado` e `citacoes`. Um estado `NAO_INFORMADO` **não é aceito** do fornecedor: a ausência é preenchida pela aplicação. |
| `ambiguidades` | Lista (pode ser vazia) de `codigo` de achado e `citacoes`. A ambiguidade da queixa é expressa apenas pelo estado `AMBIGUO`. |

O fornecedor **não informa posições**. As citações são strings literais do texto processado.

## 7. Resultado canônico e estados

`EstruturarRelatoResult` contém `processadoEm`, `queixaPrincipal`, `achados` e `pendencias` (mais `tipoContrato` e `versaoContrato`).

### Queixa principal (`EstadoQueixaPrincipal`)

| Estado | Significado | `valor` | Evidências | Pendência |
| --- | --- | --- | --- | --- |
| `INFORMADO` | Queixa declarada. | **Derivado** das evidências (abaixo). | 1 a 3, obrigatórias. | Não. |
| `DESCONHECIDO` | Desconhecimento explicitamente relatado. | `null` | 1 a 3, obrigatórias. | Não. |
| `NAO_INFORMADO` | Nenhuma declaração extraída. | `null` | Nenhuma. | Não. |
| `AMBIGUO` | Significado não determinado. | `null` | 1 a 3, obrigatórias. | `AMBIGUIDADE` sobre `QUEIXA_PRINCIPAL`, com as mesmas evidências. |

**Valor derivado:** o `valor` de uma queixa `INFORMADO` nunca vem de paráfrase do fornecedor. É a concatenação dos trechos validados, **na ordem do texto**, separados por `" [...] "`. Com um único trecho, o valor é o próprio trecho. O construtor de `QueixaPrincipalExtraida` rejeita qualquer valor diferente do derivado.

### Achados (`AchadoExtraido`)

Usam `CodigoAchado` e `EstadoAchado` existentes. Regras do resultado:

- **Todos os códigos do catálogo aparecem** ao menos uma vez, na ordem do enum.
- Um código sem declaração aparece **uma única vez** como `NAO_INFORMADO`, sem evidências.
- Um código com declarações tem **no máximo uma entrada por estado** (`AFIRMADO`, `NEGADO_EXPLICITAMENTE`, `DESCONHECIDO`), na ordem do enum de estados. `NAO_INFORMADO` nunca coexiste com outro estado do mesmo código.
- `AFIRMADO`, `NEGADO_EXPLICITAMENTE` e `DESCONHECIDO` exigem de 1 a 3 evidências; `NAO_INFORMADO` não admite nenhuma.

### Pendências (`PendenciaExtracao`)

Apenas `AMBIGUIDADE` e `CONFLITO`. Cada uma tem `alvo` (`AlvoPendencia`: `QUEIXA_PRINCIPAL` ou `ACHADO` com `codigo`), `motivo` e evidências (sempre pelo menos uma). Há no máximo **uma pendência por par alvo/motivo**. Ordem: queixa principal primeiro, depois achados na ordem do enum, e `AMBIGUIDADE` antes de `CONFLITO`.

O construtor de `EstruturarRelatoResult` verifica a coerência entre as partes: queixa `AMBIGUO` ⇔ existe `AMBIGUIDADE` da queixa; afirmação e negativa do mesmo código ⇔ existe `CONFLITO` desse código, com as evidências das duas declarações.

## 8. Evidências e posições Unicode

`TrechoEvidencia(inicio, fim, trecho)`:

- `inicio` é **inclusivo** e `fim` é **exclusivo**;
- ambos são **índices em pontos de código Unicode**, iniciando em **zero**, sobre o **texto processado** (seção 5);
- `0 <= inicio < fim <= 4.000` (`LimitesEstruturacaoRelato.MAX_PONTOS_CODIGO_DESCRICAO`, o mesmo limite da descrição); um `fim` acima disso é `TAMANHO_EXCEDIDO` e um `fim` menor ou igual ao `inicio` é `FORMATO_INVALIDO`, ambos em `fim`;
- `fim - inicio` é igual ao número de pontos de código de `trecho`, conferido somente depois de o intervalo ter sido validado, sem risco de estouro de `int`;
- `trecho` é o texto literal, não vazio, sem espaços nas extremidades, sem U+0000, sem unidade UTF-16 substituta isolada e com até 400 pontos de código.

Essas invariantes valem na construção direta de `TrechoEvidencia`, e não apenas no caminho do localizador.

Procedimento aplicado a cada citação:

1. Citação `null` → `OBRIGATORIO`; vazia ou em branco → `CITACAO_VAZIA`.
2. A citação sofre `strip()`. Contendo U+0000 ou unidade substituta isolada → `FORMATO_INVALIDO`; mais de 400 pontos de código → `TAMANHO_EXCEDIDO`.
3. Busca **literal** (sensível a caixa e a acentos, sem normalização) no texto processado.
4. Nenhuma ocorrência → `CITACAO_INEXISTENTE`.
5. Mais de uma ocorrência — **inclusive sobrepostas**, como `aa` em `aaa` — → `CITACAO_AMBIGUA`.
6. Ocorrência única: `inicio` = pontos de código antes da ocorrência; `fim = inicio + pontos de código da citação`.

**Desambiguação por contexto:** se a citação se repete no texto, o fornecedor deve enviar um trecho **maior** que a torne única (por exemplo, `Sangra pouco` no lugar de `Sangra`). A evidência registrada é o trecho inteiro enviado; a aplicação não escolhe uma ocorrência por conta própria e não cria posições artificiais.

**Por que pontos de código:** em UTF-16 (`String` de Java e JavaScript), um emoji como 🚑 ocupa duas unidades, mas é um ponto de código. Índices em pontos de código são independentes da linguagem do consumidor.

**Validade das posições:** as posições valem **somente** para o texto processado. A descrição enviada ao fornecedor é a mesma sobre a qual as posições são calculadas. Quem as reutilizar sobre outro texto (por exemplo, a descrição de uma ocorrência já registrada ou editada) deve **verificar que o texto nas posições é igual a `trecho`** antes de usá-las; o campo `trecho` existe também para essa conferência.

**Coerência interna do resultado:** `EstruturarRelatoResult` compara, por ponto de código e sem normalização Unicode, todas as evidências da queixa, dos achados e das pendências. Duas evidências que cubram a mesma posição precisam ter o mesmo ponto de código nela; caso contrário o resultado é rejeitado com `campo` `evidencias` e `codigo` `COMBINACAO_INVALIDA`. Isso cobre o mesmo intervalo com textos diferentes e sobreposições parciais incompatíveis. Evidências idênticas reutilizadas em itens diferentes, sobrepostas e harmônicas, adjacentes ou distantes continuam válidas.

O resultado **não recebe o relato** e, portanto, **não consegue comprovar** que cada trecho existe nele. Essa garantia continua sendo do `LocalizadorDeCitacoes`, no caso de uso. A validação do resultado garante apenas que as evidências não se contradizem entre si.

Dentro de um mesmo item, as evidências são ordenadas por `inicio` e depois por `fim`, sem repetição. Citações idênticas, ou que resolvem para o mesmo intervalo, geram uma única evidência.

## 9. Ambiguidades

- **Queixa:** o fornecedor devolve estado `AMBIGUO` com as citações; a aplicação cria a pendência `AMBIGUIDADE` sobre `QUEIXA_PRINCIPAL` com as mesmas evidências. Uma queixa ambígua não tem `valor`.
- **Achado:** o fornecedor devolve um item de `ambiguidades` com `codigo` e `citacoes`; a aplicação cria a pendência `AMBIGUIDADE` sobre `ACHADO`. A pendência **não altera** o estado do achado e **não o converte** em afirmado ou negado: um código só mencionado de forma ambígua continua `NAO_INFORMADO`, e a pendência sinaliza que há menção a esclarecer.
- Ambiguidade sem citação, ou duas ambiguidades para o mesmo código, tornam a extração inválida.

## 10. Conflitos

Quando o mesmo código tem `AFIRMADO` e `NEGADO_EXPLICITAMENTE`, **as duas declarações são mantidas**. A aplicação **não escolhe** uma delas e gera uma pendência `CONFLITO` sobre o achado, cujas evidências são a **união ordenada e sem repetição** das evidências das duas declarações (até 6).

- A detecção é determinística e **independe da ordem** em que o fornecedor lista as declarações.
- **Decisão desta versão:** somente o par `AFIRMADO` × `NEGADO_EXPLICITAMENTE` é tratado como incompatível, o mesmo critério já usado pelo `MotorPreAvaliacao`. `DESCONHECIDO` pode coexistir com `AFIRMADO` ou `NEGADO_EXPLICITAMENTE` sem gerar `CONFLITO`, pois pode refletir momentos ou fontes diferentes no relato. Ampliar esse conjunto exige nova versão e decisão documentada.
- Não há tratamento temporal: o contrato não tenta decidir qual declaração é mais recente.
- Conflito não existe para a queixa principal, que tem um único estado.

## 11. Significado da ausência de informação

**Ausência não é negativa clínica.** `NAO_INFORMADO` significa apenas que **nenhuma declaração foi extraída** do texto, e não que o achado não ocorreu. Somente `NEGADO_EXPLICITAMENTE`, sempre com evidência literal, representa uma negativa relatada. A aplicação nunca converte ausência em negativa, e `NAO_INFORMADO` nunca tem evidências.

Esse estado também **não** significa que a extração tenha falhado: uma falha do fornecedor nunca produz um resultado (seção 13).

## 12. Limites

Centralizados em `LimitesEstruturacaoRelato`:

| Constante | Valor | Aplicação |
| --- | --- | --- |
| `Ocorrencia.TAMANHO_MAXIMO_DESCRICAO` (reutilizada) | 4.000 pontos de código | Aplicado no command. |
| `MAX_PONTOS_CODIGO_DESCRICAO` | 4.000 pontos de código | Reutiliza `Ocorrencia.TAMANHO_MAXIMO_DESCRICAO`; limite superior de `fim` em `TrechoEvidencia`. |
| `MAX_CITACOES_POR_ITEM` | 3 | Citações por queixa, achado e ambiguidade; também o máximo de evidências por item e por `AMBIGUIDADE`. |
| `MAX_PONTOS_CODIGO_CITACAO` | 400 | Por citação, após `strip()`. |
| `MAX_EVIDENCIAS_CONFLITO` | 6 | Evidências de um `CONFLITO` (3 + 3). |
| `LIMITE_JSON_CANDIDATO_BYTES` | 65.536 (64 KiB) | Não aplicado pelo caso de uso; **aplicado pelo adaptador Gemini (IA-02.2)**. |

> **O limite de 64 KiB não é validado pelo núcleo.** Ele se refere ao tamanho em bytes do JSON bruto do candidato e só pode ser verificado onde houver processamento binário desse JSON. Na IA-02.1 não existe leitura de JSON. Na IA-02.2, o adaptador Gemini mede o JSON candidato em bytes UTF-8 **antes** de desserializá-lo e de construir o `ExtracaoRelato` (detalhes e limitações do SDK em [`estruturacao-relato-gemini.md`](estruturacao-relato-gemini.md)).

## 13. Falhas

Nenhuma falha é convertida em resultado. **Um candidato inválido é rejeitado integralmente**, mesmo que contenha itens válidos, e uma falha do fornecedor **nunca** resulta em "tudo `NAO_INFORMADO`". As exceções não reproduzem o relato nem as citações.

| Exceção | Origem | Conteúdo |
| --- | --- | --- |
| `EstruturacaoRelatoEntradaInvalidaException` | Command | `campo` (`descricao`) e `codigo`: `OBRIGATORIO`, `TAMANHO_EXCEDIDO`, `FORMATO_INVALIDO`. |
| `ExtracaoRelatoInvalidaException` | Serviço, ao validar o candidato | `campo` (caminho, como `achados[1].citacoes[0]`) e `codigo`: `OBRIGATORIO`, `ESTADO_NAO_PERMITIDO`, `EVIDENCIA_OBRIGATORIA`, `EVIDENCIA_NAO_PERMITIDA`, `LIMITE_EXCEDIDO`, `TAMANHO_EXCEDIDO`, `FORMATO_INVALIDO`, `DUPLICADO`, `CITACAO_VAZIA`, `CITACAO_INEXISTENTE`, `CITACAO_AMBIGUA`. |
| `EstruturacaoRelatoIndisponivelException` | Adaptador da porta de saída (futuro) | Causa original encapsulada. O serviço a **propaga sem alteração**, sem nova tentativa. |

Qualquer outra exceção lançada pela porta de saída também é propagada, sem ser mascarada. O `Command` nulo é erro de programação (`NullPointerException`). Mapeamentos para HTTP ficam para etapas futuras.

Resposta inválida inclui: extração ou queixa ausentes; listas `null`; elementos `null`; código ou estado `null`; estado `NAO_INFORMADO` em achado; `NAO_INFORMADO` na queixa com citações; declaração sem citação; par código/estado duplicado; ambiguidade duplicada; mais de 3 citações; citação inexistente, ambígua, vazia ou malformada.

## 14. Restrições de uso clínico

- O resultado **não** determina gravidade, diagnóstico, prioridade Manchester, despacho nem conduta clínica, e não possui campo para isso (o teste `resultadoNaoPossuiNenhumCampoDeClassificacaoClinica` protege essa propriedade).
- É um apoio de leitura do relato, sujeito a erro do fornecedor, da transcrição e do próprio relato. A existência de evidência literal prova que o trecho está no texto, **não** que a interpretação do fornecedor esteja correta.
- Não substitui a avaliação profissional, o protocolo clínico, a regulação nem a decisão humana.
- O registro da ocorrência permanece independente: este caso de uso não registra, altera ou avalia ocorrências.
- Usar somente dados fictícios ou anonimizados.

## 15. Exemplo sintético

Texto processado (136 unidades UTF-16 e **135 pontos de código**; o emoji ocupa duas unidades):

```text
Homem caiu da moto 🚑 e está sangrando muito da perna. Disse que não tem falta de ar. Depois falou que está sem ar. Não sei se desmaiou.
```

Candidatos devolvidos pela porta de saída (representação ilustrativa):

| Item | Estado | Citações |
| --- | --- | --- |
| Queixa principal | `INFORMADO` | `caiu da moto` |
| `DIFICULDADE_RESPIRATORIA` | `NEGADO_EXPLICITAMENTE` | `não tem falta de ar` |
| `DIFICULDADE_RESPIRATORIA` | `AFIRMADO` | `está sem ar` |
| `SANGRAMENTO` | `AFIRMADO` | `sangrando muito da perna` |
| `ALTERACAO_RESPONSIVIDADE` | `DESCONHECIDO` | `Não sei se desmaiou` |

Resultado canônico, com `Clock` fixo em `2026-02-10T15:30:00.123456789Z` (truncado para microssegundos):

```json
{
  "tipoContrato": "ESTRUTURACAO_RELATO",
  "versaoContrato": 1,
  "processadoEm": "2026-02-10T15:30:00.123456Z",
  "queixaPrincipal": {
    "estado": "INFORMADO",
    "valor": "caiu da moto",
    "evidencias": [{ "inicio": 6, "fim": 18, "trecho": "caiu da moto" }]
  },
  "achados": [
    {
      "codigo": "SANGRAMENTO",
      "estado": "AFIRMADO",
      "evidencias": [{ "inicio": 28, "fim": 52, "trecho": "sangrando muito da perna" }]
    },
    {
      "codigo": "DIFICULDADE_RESPIRATORIA",
      "estado": "AFIRMADO",
      "evidencias": [{ "inicio": 102, "fim": 113, "trecho": "está sem ar" }]
    },
    {
      "codigo": "DIFICULDADE_RESPIRATORIA",
      "estado": "NEGADO_EXPLICITAMENTE",
      "evidencias": [{ "inicio": 64, "fim": 83, "trecho": "não tem falta de ar" }]
    },
    {
      "codigo": "ALTERACAO_RESPONSIVIDADE",
      "estado": "DESCONHECIDO",
      "evidencias": [{ "inicio": 115, "fim": 134, "trecho": "Não sei se desmaiou" }]
    }
  ],
  "pendencias": [
    {
      "alvo": { "tipo": "ACHADO", "codigo": "DIFICULDADE_RESPIRATORIA" },
      "motivo": "CONFLITO",
      "evidencias": [
        { "inicio": 64, "fim": 83, "trecho": "não tem falta de ar" },
        { "inicio": 102, "fim": 113, "trecho": "está sem ar" }
      ]
    }
  ]
}
```

Observações:

- `sangrando muito da perna` começa no índice **28** em pontos de código, mas no índice **29** em UTF-16, por causa do emoji anterior.
- A afirmação e a negativa de `DIFICULDADE_RESPIRATORIA` coexistem e geram o `CONFLITO`; nenhuma é descartada.
- Todos os intervalos acima são verificados pelo teste `exemploDaDocumentacaoProduzOsIntervalosPublicados`.
- O JSON é a forma canônica descrita pelo schema (nomes iguais aos componentes dos `record`s). **A serialização ainda não está implementada**; os nomes dos campos e os valores refletem o contrato.

## 16. JSON Schema

Arquivo: `backend/src/main/resources/ia/estruturacao-relato-v1.schema.json` (JSON Schema 2020-12).

- Descreve o **resultado canônico produzido pela API**, e **não** a resposta bruta de nenhum fornecedor. O schema enviado ao Gemini é distinto e está descrito em [`estruturacao-relato-gemini.md`](estruturacao-relato-gemini.md).
- Expressa estados e evidências obrigatórias ou proibidas, enumerações, limites de itens e de comprimento, e `additionalProperties: false`.
- Limites aplicados: `achados` com 3 a 9 itens (3 códigos × 3 estados de declaração); `pendencias` com no máximo 7 (ambiguidade da queixa, mais ambiguidade e conflito por código); `inicio` de 0 a 3.999; `fim` de 1 a 4.000; `trecho` de 1 a 400; `valor` da queixa com até 1.214 pontos de código (3 × 400 mais dois separadores de 7); evidências por item até 3 e por conflito até 6.
- `processadoEm` mantém `format: date-time` e recebe o `pattern` `^(?!.*\\.[0-9]{7})`, que rejeita mais de seis dígitos fracionários. O padrão não restringe fuso, separadores nem a presença da fração.
- **Não** expressa regras que dependem do texto ou de relações entre campos distantes: consistência `fim - inicio` com `trecho`, ordenação das evidências, valor derivado da queixa, completude do catálogo por código, unicidade alvo/motivo e coerência entre conflitos, ambiguidades e achados. Essas regras são garantidas pelos construtores dos tipos Java.
- O teste `EstruturarRelatoSchemaTest` confere o arquivo contra o código: JSON válido, tipo e versão, campos de cada objeto, enumerações e limites. **Não** executa um validador de JSON Schema sobre instâncias, pois o projeto não possui essa biblioteca e nenhuma dependência foi adicionada. Os limites são conferidos lendo as propriedades do schema e comparando-as com as constantes e a estrutura do Java; o `pattern` de `processadoEm` é exercitado com `java.util.regex` sobre amostras válidas e inválidas, o que não equivale a um validador completo.

## 17. Testes

| Classe | Foco |
| --- | --- |
| `EstruturarRelatoCommandTest` | Normalização, 4.000 e 4.001 pontos de código (inclusive com emoji), branco, U+0000, unidade substituta isolada e ausência da descrição na mensagem. |
| `EstruturarRelatoResultTest` | Invariantes de `TrechoEvidencia` (overflow, limites do intervalo, unidades substitutas, pontos de código), `QueixaPrincipalExtraida`, `AchadoExtraido`, `PendenciaExtracao`, `AlvoPendencia` e do resultado (catálogo completo, duplicados, coerência de conflito e ambiguidade, coerência textual entre evidências, estrutura máxima de 9 achados e 7 pendências, precisão do instante, imutabilidade). |
| `EstruturarRelatoServiceTest` | Fluxo completo com Mockito e `Clock.fixed`: estados, evidências e posições, emoji, citação inexistente, repetida e desambiguada, limites, conflito, duplicados, respostas inválidas, falhas do fornecedor, determinismo, imutabilidade, ausência de classificação clínica e o exemplo desta documentação. |
| `EstruturarRelatoSchemaTest` | Sincronia entre o schema e os tipos Java, inclusive limites de itens, intervalos, `valor` e padrão de precisão do instante. |

## 18. Limitações e etapas seguintes

- **Sem fornecedor real:** a porta é simulada nos testes do caso de uso. O adaptador Gemini, o schema de entrada do modelo, a configuração e o limite de 64 KiB foram implementados na **IA-02.2** e exercitados somente com servidor simulado; a validação com o fornecedor real é da **IA-02.4**.
- **Integração parcial:** a ligação com a ocorrência registrada foi implementada na **IA-02.3** ([`estruturacao-relato-http.md`](estruturacao-relato-http.md)); a revisão humana e a validação integrada são da **IA-02.4**.
- **Sem persistência:** o resultado é exposto pelo endpoint da IA-02.3, mas **não é gravado** em nenhum momento.
- **Evidência literal ≠ correção:** o contrato garante rastreabilidade, não acerto da interpretação.
- **Catálogo restrito:** apenas os três códigos existentes; novos códigos exigem nova versão.
- **Literalidade estrita:** variações de normalização Unicode, caixa ou pontuação entre a citação e o texto levam à rejeição do candidato.
- **Ordem na construção direta:** o serviço produz a ordem canônica de achados e pendências, mas o construtor público de `EstruturarRelatoResult` conserva a ordem recebida. Pendência não bloqueante.
- **Cópia de listas de candidatos:** candidatos inválidos podem causar cópias proporcionais ao tamanho da entrada antes da rejeição. O adaptador da IA-02.2 limita o JSON bruto a 64 KiB antes de construir os candidatos.
- **Tratamento temporal ausente:** o contrato não distingue mudança de estado de divergência entre declarações.
