# Contrato JSON V1 do relato estruturado

Este documento descreve o comportamento **efetivamente implementado** no código da branch `feat/relato-estruturado`. Quando houve diferença entre o planejamento e o código, vale o código. As referências a classes, campos, códigos de erro e limites foram conferidas diretamente nas classes de `ocorrencia/` e nos testes.

> **Escopo.** É um contrato **interno** de um protótipo acadêmico. Não existe endpoint HTTP específico, não há persistência desse documento e nenhum caso de uso o produz. Todos os exemplos usam dados fictícios.

## Sumário

1. [Finalidade](#1-finalidade)
2. [Relação com a ocorrência](#2-relação-com-a-ocorrência)
3. [Separação em camadas](#3-separação-em-camadas)
4. [Objetos de valor](#4-objetos-de-valor)
5. [Envelope de aplicação](#5-envelope-de-aplicação)
6. [Versão do contrato](#6-versão-do-contrato)
7. [Origem do relato](#7-origem-do-relato)
8. [Origem da informação](#8-origem-da-informação)
9. [Estados de informação](#9-estados-de-informação)
10. [Regras de validação](#10-regras-de-validação)
11. [Precisão temporal](#11-precisão-temporal)
12. [Limites de tamanho](#12-limites-de-tamanho)
13. [Tratamento de erros](#13-tratamento-de-erros)
14. [Exemplos](#14-exemplos)
15. [Limitações atuais](#15-limitações-atuais)
16. [Integrações futuras](#16-integrações-futuras)
17. [Testes](#17-testes)

## 1. Finalidade

O relato estruturado representa, em um documento JSON versionado, informações relatadas sobre uma ocorrência, de modo que cada informação indique **se foi informada, não foi informada ou é desconhecida** e **de onde veio**. O objetivo é evitar que ausência de dado, desconhecimento e texto informado sejam confundidos.

A versão atual contém **apenas** a `queixaPrincipal`. Essa informação, isoladamente, **não permite determinar gravidade clínica**, e o contrato não atribui classificação de risco (incluindo Manchester), diagnóstico, conduta ou prioridade.

## 2. Relação com a ocorrência

- O envelope referencia a ocorrência pelo campo `ocorrenciaId`, um `OcorrenciaId` (o mesmo identificador tipado do agregado `Ocorrencia`).
- O código **não verifica** se a ocorrência existe: não há consulta ao repositório. Isso caberá ao chamador.
- A ocorrência mínima continua sendo registrada pelo fluxo existente (`POST /api/v1/ocorrencias` e `RegistrarOcorrenciaUseCase`). Esse fluxo não foi alterado e não gera nem recebe o relato estruturado.

## 3. Separação em camadas

Pacote base: `backend/src/main/java/br/com/pavanello/prehospitalar/ocorrencia/`.

| Camada | Caminho | Elementos |
| --- | --- | --- |
| Domínio | `domain/model/` | `EstadoInformacao`, `OrigemInformacao`, `InformacaoRelatada`, `RelatoEstruturado` |
| Aplicação | `application/port/in/result/` | `OrigemRelato`, `RelatoEstruturadoResult` |
| Infraestrutura | `infrastructure/serialization/` | `RelatoEstruturadoJsonMapper` |

- O domínio e a aplicação **não dependem de Jackson**, de Spring nem de JPA. Somente o mapper conhece o formato JSON e a biblioteca (Jackson 3, pacote `tools.jackson`).
- O mapper cria seu próprio `JsonMapper`, configurado só para este contrato. Não é um bean Spring e não altera o `JsonMapper` global da aplicação.
- Nenhum código de produção fora dessas classes referencia o relato estruturado.

## 4. Objetos de valor

### `InformacaoRelatada`

Objeto de valor imutável (classe `final`, campos `final`), criado por `InformacaoRelatada.create(estado, valor, origem)`. Expõe `estado()`, `valor()` e `origem()` (os dois últimos como `Optional`) e implementa `equals` e `hashCode` por conteúdo. A criação valida a combinação de estado, valor e origem (seções 9 e 10) e lança `OcorrenciaInvalidaException` quando ela é inválida.

### `RelatoEstruturado`

Objeto de valor imutável criado por `RelatoEstruturado.create(queixaPrincipal)`. Agrupa as informações do relato. Hoje há uma única, `queixaPrincipal`, que é **obrigatória**: `null` é rejeitado com `OBRIGATORIO` no campo `queixaPrincipal`. Observe que "obrigatória" significa existir uma `InformacaoRelatada`, que pode estar no estado `NAO_INFORMADO`.

## 5. Envelope de aplicação

`RelatoEstruturadoResult` é um `record` com quatro componentes, todos obrigatórios (`null` é rejeitado com `OBRIGATORIO`, no campo correspondente):

| Componente | Tipo | Campo JSON |
| --- | --- | --- |
| `ocorrenciaId` | `OcorrenciaId` | `ocorrenciaId` |
| `origemRelato` | `OrigemRelato` | `origemRelato` |
| `processadoEm` | `Instant` | `processadoEm` |
| `informacoes` | `RelatoEstruturado` | `informacoes` |

Além de exigir os quatro componentes, o construtor rejeita `processadoEm` com precisão superior a microssegundos (seção 11). A versão do contrato **não** faz parte do envelope: ela existe apenas no JSON, e o mapper a escreve e confere.

Estrutura do JSON:

```text
{
  versaoContrato   inteiro (1)
  ocorrenciaId     texto (UUID)
  origemRelato     texto (enumeração)
  processadoEm     texto (instante UTC)
  informacoes {
    queixaPrincipal {
      estado       texto (enumeração)
      valor        texto, conforme o estado
      origem       texto (enumeração), conforme o estado
    }
  }
}
```

A ordem das propriedades **não** faz parte do contrato.

## 6. Versão do contrato

- `versaoContrato` é um inteiro JSON e o único valor aceito é **`1`** (`RelatoEstruturadoJsonMapper.VERSAO_CONTRATO`).
- A versão é verificada **antes** das demais propriedades. Assim, um documento de versão futura (por exemplo, `2` com propriedades novas) recebe `VERSAO_NAO_SUPORTADA`, e não um erro de propriedade desconhecida.
- Ausente ou `null`: `OBRIGATORIO`. Número não inteiro (`1.0`, `1e0`), texto (`"1"`), booleano, array ou objeto: `TIPO_INVALIDO`. Inteiro diferente de `1`, inclusive fora do intervalo de `int`: `VERSAO_NAO_SUPORTADA`.
- O mapper só reconhece a versão 1. Não há conversão entre versões.

## 7. Origem do relato

`origemRelato` indica a origem do relato como um todo e usa a enumeração `OrigemRelato`, que hoje tem **um único valor**: `DESCRICAO_OCORRENCIA`.

- A comparação diferencia maiúsculas e minúsculas: `"descricao_ocorrencia"` é rejeitado.
- Qualquer outro texto é rejeitado com `FORMATO_INVALIDO`, inclusive `ESTRUTURACAO_MANUAL`, que pertence a outra enumeração, e valores como `AUDIO` ou `IA`.
- Ausente ou `null`: `OBRIGATORIO`. Não texto: `TIPO_INVALIDO`.

## 8. Origem da informação

`origem`, dentro de cada informação, indica a proveniência daquela informação e usa a enumeração `OrigemInformacao`, que hoje tem **um único valor**: `ESTRUTURACAO_MANUAL`.

- Mesmas regras de comparação e de erro da seção anterior (`FORMATO_INVALIDO` para texto fora da enumeração, `TIPO_INVALIDO` para não texto).
- A presença de `origem` depende do estado (seção 9).
- O código não verifica se a origem declarada é verdadeira. Ela é uma declaração contida no documento (seção 15).

## 9. Estados de informação

`estado` é obrigatório e usa a enumeração `EstadoInformacao`.

| Estado | `valor` | `origem` | Significado |
| --- | --- | --- | --- |
| `INFORMADO` | Obrigatório | Obrigatória | Existe um texto relatado e a sua origem. |
| `NAO_INFORMADO` | Deve estar ausente | Deve estar ausente | Representa a **ausência de informação**. |
| `DESCONHECIDO` | Deve estar ausente | Obrigatória | Representa **desconhecimento explícito** e exige proveniência. |

Combinações contraditórias são rejeitadas ao criar o objeto de valor (e, portanto, também ao ler o JSON), com `COMBINACAO_INVALIDA` ou `OBRIGATORIO` (seção 13). Nos estados que exigem ausência, `null` é tratado como ausente, mas um texto, **inclusive vazio** (`""`), é uma presença e causa `COMBINACAO_INVALIDA`.

### Ausência de informação x resposta negativa

`NAO_INFORMADO` significa que **nada foi informado** sobre aquele item. Não equivale a uma resposta negativa. `DESCONHECIDO` também não é uma negativa: indica que o desconhecimento foi declarado de forma explícita e por uma origem.

A versão 1 **não possui estado nem representação própria para resposta negativa**. Por isso, nenhum consumidor deve interpretar `NAO_INFORMADO` ou `DESCONHECIDO` como "o paciente não apresenta" ou "não houve".

## 10. Regras de validação

Resumo por campo. A coluna "Erro" usa os códigos da seção 13.

| Campo | Regra | Erro |
| --- | --- | --- |
| Documento | Não pode ser `null`, vazio ou só espaços, e a raiz deve ser um objeto JSON. | `ESTRUTURA_INVALIDA` |
| Documento | Máximo de 64 KiB em UTF-8 (seção 12). | `TAMANHO_EXCEDIDO` |
| Documento, `informacoes` e cada informação | Somente as propriedades do contrato (listadas na seção 5). Outras são rejeitadas, em qualquer nível. | `ESTRUTURA_INVALIDA` |
| Documento | JSON malformado, chaves duplicadas em qualquer nível, conteúdo adicional após o documento (por exemplo `{}`, `x`, `null`) e aninhamento excessivo. | `ESTRUTURA_INVALIDA` |
| `versaoContrato` | Inteiro `1` (seção 6). | `OBRIGATORIO`, `TIPO_INVALIDO`, `VERSAO_NAO_SUPORTADA` |
| `ocorrenciaId` | Texto no formato canônico de UUID: `8-4-4-4-12` dígitos hexadecimais, com maiúsculas ou minúsculas. Sem espaços, chaves, nem forma sem hífens. A versão e a variante do UUID não são verificadas. | `OBRIGATORIO`, `TIPO_INVALIDO`, `FORMATO_INVALIDO` |
| `origemRelato` | `DESCRICAO_OCORRENCIA`. | `OBRIGATORIO`, `TIPO_INVALIDO`, `FORMATO_INVALIDO` |
| `processadoEm` | Instante UTC terminado em `Z`, com precisão de até microssegundos (seção 11). | `OBRIGATORIO`, `TIPO_INVALIDO`, `FORMATO_INVALIDO` |
| `informacoes` | Objeto obrigatório. Pode ser `{}`. | `OBRIGATORIO`, `TIPO_INVALIDO` |
| `informacoes.queixaPrincipal` | Objeto. Ausente ou `null` é tratado como `NAO_INFORMADO` (veja abaixo). | `TIPO_INVALIDO` |
| `estado` | Um valor de `EstadoInformacao`. | `OBRIGATORIO`, `TIPO_INVALIDO`, `FORMATO_INVALIDO` |
| `valor` | Texto, conforme o estado, com as regras abaixo. | `OBRIGATORIO`, `TIPO_INVALIDO`, `TAMANHO_EXCEDIDO`, `FORMATO_INVALIDO`, `COMBINACAO_INVALIDA` |
| `origem` | Um valor de `OrigemInformacao`, conforme o estado. | `OBRIGATORIO`, `TIPO_INVALIDO`, `FORMATO_INVALIDO`, `COMBINACAO_INVALIDA` |

### Regras do texto de `valor` (estado `INFORMADO`)

Aplicadas pelo domínio, nesta ordem:

1. `strip()`: remove espaços das extremidades, preservando o conteúdo interno. O texto guardado e serializado é o normalizado.
2. Vazio ou só espaços após o `strip()`, ou `null`: `OBRIGATORIO`.
3. Mais de **4000 pontos de código** após o `strip()`: `TAMANHO_EXCEDIDO`. A contagem é por ponto de código Unicode, e não por `char` (um emoji conta como 1).
4. Presença de `U+0000`: `FORMATO_INVALIDO`. Em JSON, o escape `\u0000` decodifica para `U+0000` e é rejeitado. O caractere de controle cru dentro de uma string JSON é recusado na leitura, como JSON malformado. O texto literal formado pelos seis caracteres `\u0000` (barra invertida, `u` e quatro zeros) não é `U+0000` e é aceito.

O texto não é truncado, substituído nem filtrado em silêncio.

### Propriedades ausentes e `null`

Conferido diretamente em `RelatoEstruturadoJsonMapper`:

| Propriedade | Ausente | `null` |
| --- | --- | --- |
| `versaoContrato`, `ocorrenciaId`, `origemRelato`, `processadoEm` | `OBRIGATORIO` | `OBRIGATORIO` |
| `informacoes` | `OBRIGATORIO` | `OBRIGATORIO` |
| `informacoes.queixaPrincipal` | Tratada como `NAO_INFORMADO` | Tratada como `NAO_INFORMADO` |
| `estado` | `OBRIGATORIO` | `OBRIGATORIO` |
| `valor` e `origem` | Ausentes (ver regra do estado) | Equivale a ausente (ver regra do estado) |

Consequência importante: ao **ler** um documento sem `queixaPrincipal` (ou com `queixaPrincipal: null`), o resultado é um relato com a queixa em `NAO_INFORMADO`. Ao **escrever** esse relato, o mapper emite o objeto explícito `{"estado":"NAO_INFORMADO"}`. A ausência da propriedade não é preservada em um _round trip_.

Na escrita, `valor` e `origem` ausentes são **omitidos** (o mapper não emite `null`).

### Tipos sem coerção

Nenhum tipo é convertido. Número ou booleano onde se espera texto, texto onde se espera inteiro (`"1"` em `versaoContrato`), e número onde se espera texto de instante (`1792886400`) são rejeitados com `TIPO_INVALIDO`.

## 11. Precisão temporal

- `processadoEm` é um instante em **UTC**: o texto deve terminar em `Z` maiúsculo. Deslocamentos como `+00:00` ou `-03:00`, valores sem fuso, só data e `z` minúsculo são rejeitados com `FORMATO_INVALIDO`.
- A precisão efetiva máxima é de **microssegundos**: a parte fracionária pode ter de 0 a 6 dígitos significativos. Dígitos além do sexto só são aceitos se forem zeros (`.123456000Z` é aceito e vale `.123456Z`).
- Um instante com precisão **superior** a microssegundos (qualquer nanossegundo não nulo além do sexto dígito, como `.123456789Z` ou `.000000001Z`) é **rejeitado** com `FORMATO_INVALIDO`.
- A rejeição ocorre tanto na leitura do JSON quanto na construção de `RelatoEstruturadoResult` (campo `processadoEm`, código `FORMATO_INVALIDO`). **Não há truncamento nem arredondamento automático** ao criar o envelope: quem o criar deve fornecer o instante já com precisão de até microssegundos.
- Na escrita, o instante usa a representação textual padrão de `Instant`: a fração é omitida quando zero e aparece em grupos de 3 dígitos quando existe (`...00Z`, `...00.123Z`, `...00.123456Z`).
- É a mesma precisão adotada para `registrada_em` (`TIMESTAMPTZ(6)`) no registro de ocorrências. Este documento, porém, não é persistido.

`processadoEm` indica o instante em que o relato foi processado. **Não** representa o início dos sintomas, a hora do fato, a hora da chamada nem o horário do atendimento. O código não define quem fornece esse instante. Recomenda-se que a aplicação o gere, em vez de aceitá-lo de um cliente.

## 12. Limites de tamanho

| Limite | Valor | Observação |
| --- | --- | --- |
| Documento JSON | 64 KiB (65.536 bytes) em UTF-8 | Inclusive espaços em branco. Exatamente 65.536 bytes é aceito e 65.537 é rejeitado. |
| `valor` de uma informação | 4000 pontos de código | Contados após o `strip()`. |

- O limite do documento é medido em **bytes UTF-8**, e não em caracteres. É verificado **antes** da análise do JSON na leitura, e depois da geração do texto na escrita. O erro é `TAMANHO_EXCEDIDO` no campo `documento`.
- Na escrita, o teste automatizado do limite usa um construtor de visibilidade de pacote com limite reduzido. Não há teste que gere um documento de 64 KiB reais por serialização.

## 13. Tratamento de erros

Os erros são lançados como `OcorrenciaInvalidaException` (`domain/model`), com:

- `getCampo()`: caminho do campo, em notação com pontos;
- `getCodigo()`: código do erro;
- mensagem fixa no formato `Campo '<campo>' inválido: <CODIGO>`.

**Somente o primeiro erro encontrado é informado.** A mensagem nunca inclui o conteúdo do documento, o valor rejeitado nem o texto de erros do Jackson, e a exceção do mapper não tem causa associada (`getCause()` é `null`). Essas propriedades são cobertas por testes com conteúdo sentinela.

### Campos informados

`documento`, `versaoContrato`, `ocorrenciaId`, `origemRelato`, `processadoEm`, `informacoes`, `informacoes.queixaPrincipal`, `informacoes.queixaPrincipal.estado`, `informacoes.queixaPrincipal.valor` e `informacoes.queixaPrincipal.origem`.

Para propriedade desconhecida, o campo informado é o do **objeto que a contém** (`documento`, `informacoes` ou `informacoes.queixaPrincipal`), e não o nome da propriedade.

### Códigos

| Código | Origem | Quando |
| --- | --- | --- |
| `OBRIGATORIO` | Domínio, envelope e mapper | Valor obrigatório ausente, `null` ou, para `valor`, vazio. |
| `TAMANHO_EXCEDIDO` | Domínio e mapper | `valor` com mais de 4000 pontos de código, ou documento com mais de 64 KiB. |
| `FORMATO_INVALIDO` | Domínio, envelope e mapper | `U+0000` em `valor`, UUID mal formado, enumeração fora dos valores aceitos, instante inválido, sem `Z` ou com precisão superior a microssegundos. |
| `COMBINACAO_INVALIDA` | Domínio | `valor` ou `origem` presentes onde o estado exige ausência. |
| `ESTRUTURA_INVALIDA` | Mapper | Documento `null`, vazio, malformado, sem raiz objeto, com chave duplicada, com conteúdo residual ou com propriedade desconhecida. |
| `TIPO_INVALIDO` | Mapper | Tipo JSON diferente do esperado (sem coerção). |
| `VERSAO_NAO_SUPORTADA` | Mapper | `versaoContrato` inteiro diferente de `1`. |

### Ordem das verificações na leitura

1. Documento `null` (`ESTRUTURA_INVALIDA`).
2. Tamanho em bytes (`TAMANHO_EXCEDIDO`).
3. Análise do JSON e raiz objeto (`ESTRUTURA_INVALIDA`).
4. `versaoContrato`.
5. Propriedades desconhecidas do documento.
6. `ocorrenciaId`, `origemRelato`, `processadoEm` e `informacoes`, nessa ordem.
7. Dentro de `informacoes`: propriedades desconhecidas, depois `queixaPrincipal`: propriedades desconhecidas, `estado`, tipo de `valor`, `origem` e, por fim, as regras do domínio.

### Outras exceções

- `serializar(null)` lança `NullPointerException` (erro de programação do chamador, e não de dados).
- Os construtores dos objetos de valor e de `RelatoEstruturadoResult` lançam `OcorrenciaInvalidaException` com o campo do próprio objeto (por exemplo, `ocorrenciaId` ou `queixaPrincipal`), sem o prefixo `informacoes.`.

Não existe mapeamento para resposta HTTP: como não há endpoint, nenhum código de status foi definido para esses erros.

## 14. Exemplos

Todos os dados são sintéticos. O `ocorrenciaId` é fictício e não corresponde a ocorrência real. O mapper produz o JSON compacto, sem espaços ou quebras de linha; abaixo ele aparece formatado para leitura. Os exemplos foram conferidos contra o mapper real (leitura seguida de escrita).

### Estado `INFORMADO`

Exige `valor` e `origem`.

Entrada:

```json
{
  "versaoContrato": 1,
  "ocorrenciaId": "11111111-2222-4333-8444-555555555555",
  "origemRelato": "DESCRICAO_OCORRENCIA",
  "processadoEm": "2026-10-25T12:00:00.123456Z",
  "informacoes": {
    "queixaPrincipal": {
      "estado": "INFORMADO",
      "valor": "  Relato sintético de exemplo.  ",
      "origem": "ESTRUTURACAO_MANUAL"
    }
  }
}
```

Saída (após _round trip_): o `valor` aparece normalizado, sem os espaços das extremidades.

```json
{
  "versaoContrato": 1,
  "ocorrenciaId": "11111111-2222-4333-8444-555555555555",
  "origemRelato": "DESCRICAO_OCORRENCIA",
  "processadoEm": "2026-10-25T12:00:00.123456Z",
  "informacoes": {
    "queixaPrincipal": {
      "estado": "INFORMADO",
      "valor": "Relato sintético de exemplo.",
      "origem": "ESTRUTURACAO_MANUAL"
    }
  }
}
```

### Estado `NAO_INFORMADO`

Representa a ausência de informação. Não aceita `valor` nem `origem`.

Entrada:

```json
{
  "versaoContrato": 1,
  "ocorrenciaId": "11111111-2222-4333-8444-555555555555",
  "origemRelato": "DESCRICAO_OCORRENCIA",
  "processadoEm": "2026-10-25T12:00:00Z",
  "informacoes": {
    "queixaPrincipal": {
      "estado": "NAO_INFORMADO"
    }
  }
}
```

Saída: mesmo conteúdo da entrada (`valor` e `origem` continuam omitidos, não aparecem como `null`).

Entrada equivalente: `"informacoes": {}` ou `"informacoes": { "queixaPrincipal": null }` produz o mesmo relato, e a saída traz o objeto explícito acima.

### Estado `DESCONHECIDO`

Representa desconhecimento explícito. Exige `origem` e não aceita `valor`.

Entrada:

```json
{
  "versaoContrato": 1,
  "ocorrenciaId": "11111111-2222-4333-8444-555555555555",
  "origemRelato": "DESCRICAO_OCORRENCIA",
  "processadoEm": "2026-10-25T12:00:00.123Z",
  "informacoes": {
    "queixaPrincipal": {
      "estado": "DESCONHECIDO",
      "origem": "ESTRUTURACAO_MANUAL"
    }
  }
}
```

Saída: mesmo conteúdo da entrada.

### Exemplos de rejeição

Cada exemplo mostra apenas o trecho relevante do documento e o primeiro erro (`campo` e `codigo`) que o mapper informa:

| Situação | Campo | Código |
| --- | --- | --- |
| `"estado": "NAO_INFORMADO"` com `"valor": "texto"` | `informacoes.queixaPrincipal.valor` | `COMBINACAO_INVALIDA` |
| `"estado": "DESCONHECIDO"` sem `origem` | `informacoes.queixaPrincipal.origem` | `OBRIGATORIO` |
| `"estado": "INFORMADO"` com `"valor": "   "` | `informacoes.queixaPrincipal.valor` | `OBRIGATORIO` |
| `"estado": "TALVEZ"` | `informacoes.queixaPrincipal.estado` | `FORMATO_INVALIDO` |
| `"processadoEm": "2026-10-25T00:00:00.123456789Z"` | `processadoEm` | `FORMATO_INVALIDO` |
| `"versaoContrato": 2` | `versaoContrato` | `VERSAO_NAO_SUPORTADA` |
| `"versaoContrato": "1"` | `versaoContrato` | `TIPO_INVALIDO` |
| Propriedade extra na raiz (por exemplo, `"gravidade": "..."`) | `documento` | `ESTRUTURA_INVALIDA` |
| Chave `"estado"` repetida | `documento` | `ESTRUTURA_INVALIDA` |

## 15. Limitações atuais

**Escopo funcional**

- O contrato é **interno**. Não existe endpoint HTTP específico para o relato estruturado e não há contrato OpenAPI para ele.
- Não existe **persistência** desse documento: sem tabela, entidade, migration ou repositório.
- Nenhum caso de uso produz ou consome o relato. O mapper e o envelope existem, mas não são usados pelo fluxo de produção.
- Contém somente `queixaPrincipal`. Não há outras informações clínicas ou de contexto.
- Cada enumeração de origem tem um único valor (`DESCRICAO_OCORRENCIA` e `ESTRUTURACAO_MANUAL`).
- Não há estado nem representação para resposta negativa (seção 9).
- A existência da ocorrência referenciada não é verificada.

**O que o sistema não faz**

- Não há integração com IA.
- Não há transcrição de áudio.
- Não há classificação Manchester, e o motor Manchester não foi implementado.
- Não há decisão clínica automatizada.
- Não existe despacho de ambulâncias.
- O relato, isoladamente, não permite determinar gravidade clínica.

**Segurança e confiança**

- O JSON **não comprova a autenticidade** da identidade nem da proveniência. `origemRelato`, `origem` e `ocorrenciaId` são declarações dentro do documento e não são verificadas criptograficamente nem contra um registro.
- O documento **não representa autorização** para acessar os dados. Não há autenticação, autorização nem controle de acesso por perfil no projeto (veja o README).
- A aplicação futura deverá controlar os metadados confiáveis (identificador, origens e instante) e validar o acesso aos dados sensíveis.
- O texto de `valor` pode conter dados pessoais ou sensíveis em uso real. O projeto usa somente dados fictícios ou anonimizados, e **não afirma conformidade regulatória**, incluindo a LGPD.
- O contrato é um artefato de um protótipo acadêmico e não é um sistema de emergência operacional.

**Compatibilidade**

- Um leitor da versão 1 rejeita valores de enumeração e propriedades que não conheça (comportamento estrito, intencional e coberto por testes). Acrescentar valores ou propriedades exigirá decidir a estratégia de versionamento e atualizar o mapper.

## 16. Integrações futuras

Itens abaixo são **possibilidades não implementadas** e não fazem parte do escopo atual. Servem para registrar o que a aplicação futura deverá considerar.

- Um caso de uso que produza o `RelatoEstruturadoResult` a partir de uma ocorrência registrada, obtendo `ocorrenciaId` e `processadoEm` de fonte confiável da aplicação, e nunca do cliente.
- Verificar a existência da ocorrência e aplicar autenticação e autorização antes de qualquer leitura ou escrita do relato.
- Um endpoint HTTP e/ou persistência, com migration própria, se forem necessários. Isso exigirá nova decisão de contrato e de modelo de dados.
- Novas informações no relato e novas origens (por exemplo, derivadas de voz ou de IA), que exigirão novos valores de enumeração e a revisão do versionamento (seção 15, "Compatibilidade"). Em conformidade com `AGENTS-projeto.md`, voz, IA e HL7 FHIR são evoluções futuras, fora do núcleo inicial.
- Qualquer classificação de risco exigirá fonte e justificativa documentadas, conforme `AGENTS-projeto.md`, e não é derivada deste contrato.

## 17. Testes

Testes unitários puros, sem Spring, sem Docker e sem banco:

| Classe | Cobertura |
| --- | --- |
| `InformacaoRelatadaTest` | Combinações por estado, `strip()`, limite de 4000 pontos de código (inclusive suplementares), `U+0000`, imutabilidade, igualdade e mensagens sem o valor rejeitado. |
| `RelatoEstruturadoTest` | Obrigatoriedade e preservação da `queixaPrincipal`, igualdade. |
| `RelatoEstruturadoResultTest` | Componentes obrigatórios, precisão de microssegundos (aceitação e rejeição, sem truncamento), imutabilidade e `OrigemRelato`. |
| `RelatoEstruturadoJsonMapperTest` | Serialização dos três estados, _round trip_, rejeição de JSON malformado, chaves duplicadas, conteúdo residual, propriedades desconhecidas, coerção de tipos, versão, UUID, instante, limites de tamanho e ausência do conteúdo nas mensagens. |

Para executar somente estes testes, a partir da raiz do repositório:

```bash
JAVA_HOME=/usr/lib/jvm/java-25-openjdk \
./backend/mvnw -f backend/pom.xml test \
  -Dtest='InformacaoRelatadaTest,RelatoEstruturadoTest,RelatoEstruturadoResultTest,RelatoEstruturadoJsonMapperTest'
```

A regressão completa é descrita no [README](../../README.md#testes-e-build).
