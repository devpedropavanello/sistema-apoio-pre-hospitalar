# Sistema de Apoio Pré-Hospitalar

## Problema

O atendimento pré-hospitalar de urgência depende da coleta, da organização e do compartilhamento rápido de informações sobre o paciente. Quando esses dados são registrados de forma incompleta, desestruturada ou transmitidos tardiamente, a continuidade da assistência pode ser prejudicada e a unidade hospitalar receptora dispõe de menos tempo para se preparar para a chegada do paciente.

## Objetivo

Desenvolver um sistema web para apoiar o registro estruturado das informações obtidas durante o atendimento pré-hospitalar, a realização de uma classificação inicial de risco e a comunicação antecipada dos dados relevantes à unidade hospitalar receptora. A solução busca contribuir para a organização do fluxo de informações entre as equipes envolvidas e para a continuidade do atendimento.

## Limites do sistema

- O sistema atua como ferramenta de apoio e não substitui a avaliação dos profissionais de saúde.
- A classificação apresentada não substitui protocolos clínicos, a regulação médica ou a tomada de decisão humana.
- O sistema não realiza diagnóstico médico nem prescreve condutas ou tratamentos.
- O projeto não pressupõe integração real com o SAMU, o SUS ou sistemas hospitalares em seu escopo inicial.
- As interfaces e comunicações externas poderão ser simuladas para fins de desenvolvimento e avaliação acadêmica.

## Status

Projeto em desenvolvimento como artefato computacional de Trabalho de Conclusão de Curso.

**Implementado:** o fluxo interno de registro de ocorrência com persistência em PostgreSQL, invocado por meio do caso de uso `RegistrarOcorrenciaUseCase`.

- Modelo de domínio de ocorrência: `Ocorrencia`, `OcorrenciaId`, `Localizacao` e `StatusOcorrencia`.
- Caso de uso de registro, com portas hexagonais de entrada e de saída.
- Implementação do serviço de registro (`RegistrarOcorrenciaService`).
- Persistência PostgreSQL: migration Flyway `V1`, entidade e adapter JPA.
- Composição Spring das dependências.
- Testes unitários e testes de integração transacionais com PostgreSQL descartável.
- Infraestrutura local: PostgreSQL com Docker Compose e configuração de conexão por variáveis de ambiente.

**Não implementado:** endpoint HTTP para registro de ocorrência. Não existe controller de ocorrência: hoje o registro só pode ser exercitado por código (por exemplo, pelos testes). Um cidadão ainda não consegue registrar uma ocorrência por navegador ou por qualquer outro cliente HTTP.

Também não há integração com SAMU, Bombeiros ou hospitais, nem autenticação ou autorização. Veja [Limitações conhecidas](#limitações-conhecidas).

## Estrutura atual

- `backend/`: API Java/Spring Boot e testes.
- `infra/`: Docker Compose e exemplo de configuração do PostgreSQL.
- `AGENTS-projeto.md`: instruções específicas para agentes de desenvolvimento.

## Tecnologias

- Java 25.
- Spring Boot 4.1.1.
- Maven Wrapper.
- Spring MVC.
- Spring Data JPA e Hibernate.
- PostgreSQL 17.
- Flyway.
- Testcontainers.
- JUnit Jupiter.

## Arquitetura

O backend é uma aplicação única, organizada segundo DDD pragmático e arquitetura hexagonal. O código do contexto de ocorrência fica em `backend/src/main/java/br/com/pavanello/prehospitalar/ocorrencia/`, dividido em três camadas:

| Camada | Responsabilidade |
| --- | --- |
| `domain` | Regras e modelos do negócio. Não depende de Spring nem de JPA. |
| `application` | Casos de uso, comandos, resultados e portas de entrada e de saída. |
| `infrastructure` | Persistência, adapters e composição Spring. |

A camada `application` não é totalmente livre de framework: `RegistrarOcorrenciaService` usa a anotação `@Transactional` do Spring.

### Fluxo implementado

```text
RegistrarOcorrenciaUseCase
    |
    v
RegistrarOcorrenciaService
    |
    v
OcorrenciaRepository
    |
    v
OcorrenciaRepositoryJpaAdapter
    |
    v
SpringDataOcorrenciaRepository
    |
    v
PostgreSQL 17
```

Atualmente nada fora dos testes invoca `RegistrarOcorrenciaUseCase`.

### Responsabilidades

| Elemento | Responsabilidade |
| --- | --- |
| `Ocorrencia` | Agregado. Valida e normaliza descrição (que não pode conter `U+0000`) e telefone, exige localização e define o status inicial `RECEBIDA`. |
| `OcorrenciaId` | Identificador tipado, que encapsula um `UUID`. `generate()` cria um novo valor. |
| `Localizacao` | Objeto de valor. Aceita coordenadas, endereço informado (que não pode conter `U+0000`) ou ambos; coordenadas devem vir em par e dentro dos intervalos válidos. |
| `StatusOcorrencia` | Enumeração do estado da ocorrência. Só existe `RECEBIDA`. |
| `RegistrarOcorrenciaCommand` | Contrato interno de entrada do caso de uso: descrição, telefone de contato e localização. |
| `LocalizacaoInput` | Contrato interno com latitude, longitude e endereço informado, usado pelo comando. |
| `RegistrarOcorrenciaResult` | Contrato interno de saída: identificador, status e instante de registro. |
| `RegistrarOcorrenciaService` | Implementa o caso de uso: monta a localização, gera o identificador, obtém e trunca o instante, cria o agregado, chama a porta de saída e devolve o resultado. |
| `OcorrenciaRepository` | Porta de saída. Declara apenas `save(Ocorrencia)`. |

`RegistrarOcorrenciaCommand`, `LocalizacaoInput` e `RegistrarOcorrenciaResult` são contratos **internos** da aplicação, não DTOs HTTP. Ainda não existe contrato HTTP.

### Validações textuais do domínio

O domínio normaliza e valida os textos com `OcorrenciaInvalidaException`, que informa o campo e um código de erro. A mensagem da exceção nunca inclui o valor rejeitado.

| Campo | Normalização e regras | Ordem das verificações |
| --- | --- | --- |
| `descricao` | `strip()`; obrigatória; até 4000 pontos de código; sem `U+0000`. | Obrigatoriedade (`OBRIGATORIO`), tamanho (`TAMANHO_EXCEDIDO`) e `U+0000` (`FORMATO_INVALIDO`). |
| `enderecoInformado` | Opcional; `strip()`, e texto vazio ou em branco equivale a ausente; até 500 pontos de código; sem `U+0000`. | Coordenadas (par e intervalos), tamanho (`TAMANHO_EXCEDIDO`), `U+0000` (`FORMATO_INVALIDO`) e suficiência da localização. |
| `telefoneContato` | `strip()`; formato `^\+[1-9][0-9]{1,14}$`. | A expressão regular já rejeita `U+0000` (`FORMATO_INVALIDO`). |

Sobre `U+0000`:

- O domínio rejeita o caractere nulo real (`U+0000`) na descrição e no endereço informado, com o código `FORMATO_INVALIDO`, **antes** de `OcorrenciaRepository.save` ser chamado. O endereço é rejeitado mesmo quando há coordenadas válidas. O conteúdo não é removido, substituído nem truncado em silêncio.
- O PostgreSQL continua recusando `U+0000` em colunas de texto (`SQLSTATE 22021`, `invalid byte sequence for encoding "UTF8": 0x00`). Essa recusa não vem de uma constraint `CHECK`, e sim da representação textual do banco. A validação do domínio evita que a entrada chegue a ele.
- O texto formado pelos seis caracteres literais `\u0000` (barra invertida, `u`, `0`, `0`, `0`, `0`) não é `U+0000` e é aceito sem modificação. Pontos de código suplementares (como emojis) também continuam aceitos.

### Composição Spring

`RegistrarOcorrenciaService` não possui `@Service`. Ele é construído por configuração explícita, e o Spring o envolve em um proxy transacional. Quem o utiliza recebe o bean gerenciado, referenciado pela interface `RegistrarOcorrenciaUseCase`.

| Elemento | Papel |
| --- | --- |
| `OcorrenciaApplicationConfiguration` | Fornece `Clock.systemUTC()` (bean `ocorrenciaClock`). |
| `OcorrenciaUseCaseConfiguration` | Registra `RegistrarOcorrenciaUseCase`, construindo `RegistrarOcorrenciaService` com o repositório e o `Clock` reais. |
| `OcorrenciaPersistenceConfiguration` | Registra o mapper (`OcorrenciaJpaMapper`) e a porta de saída (`OcorrenciaRepository`, implementada por `OcorrenciaRepositoryJpaAdapter`). |
| `SpringDataOcorrenciaRepository` | Interface Spring Data JPA, implementada pelo Spring, que dá acesso à tabela `ocorrencias`. |

As configurações ficam em `infrastructure/configuration/` e `infrastructure/persistence/jpa/`.

## Persistência e Flyway

O Flyway é responsável pelas alterações versionadas do schema. O Hibernate está configurado com `ddl-auto: validate`: ele apenas valida o mapeamento contra o schema existente e **não cria nem atualiza tabelas**.

A migration atual é `backend/src/main/resources/db/migration/V1__create_ocorrencias.sql`, que cria a tabela `ocorrencias`. O Flyway guarda o histórico na tabela `flyway_schema_history`: cada migration é aplicada uma única vez por banco, e as já aplicadas são validadas a cada inicialização. O Flyway está habilitado na aplicação, portanto a V1 é aplicada ao banco quando a API inicia sobre um banco que ainda não a tem.

### Tabela `ocorrencias`

| Coluna | Tipo SQL | Nulo |
| --- | --- | --- |
| `id` | `UUID` | Não |
| `descricao` | `TEXT` | Não |
| `telefone_contato` | `VARCHAR(16)` | Não |
| `latitude` | `DOUBLE PRECISION` | Sim |
| `longitude` | `DOUBLE PRECISION` | Sim |
| `endereco_informado` | `TEXT` | Sim |
| `status` | `VARCHAR(20)` | Não |
| `registrada_em` | `TIMESTAMPTZ(6)` | Não |

Constraints definidas na V1:

| Constraint | Regra |
| --- | --- |
| `pk_ocorrencias` | Chave primária em `id`. |
| `ck_ocorrencias_descricao` | De 1 a 4000 caracteres e diferente de vazio após `BTRIM`. |
| `ck_ocorrencias_telefone_contato` | Formato `^[+][1-9][0-9]{1,14}$`. |
| `ck_ocorrencias_status` | Somente `RECEBIDA`. |
| `ck_ocorrencias_coordenadas_em_par` | Latitude e longitude são ambas nulas ou ambas preenchidas. |
| `ck_ocorrencias_latitude` | Nula ou entre -90 e 90. |
| `ck_ocorrencias_longitude` | Nula ou entre -180 e 180. |
| `ck_ocorrencias_endereco_informado` | Nulo ou de 1 a 500 caracteres e diferente de vazio após `BTRIM`. |
| `ck_ocorrencias_localizacao_obrigatoria` | Exige coordenadas ou endereço informado. |
| `ck_ocorrencias_registrada_em_finita` | `registrada_em` deve ser um instante finito. |

A migration não cria índices além do que decorre da chave primária.

### Comportamento da persistência

- **Identificador:** o `UUID` é atribuído pela aplicação (`OcorrenciaId.generate()`), não pelo banco.
- **`Persistable<UUID>`:** como o identificador já vem preenchido, `OcorrenciaJpaEntity` implementa `Persistable<UUID>` e se considera nova até ser persistida ou carregada. Assim, o Spring Data não faz consulta prévia para decidir entre inserir e atualizar.
- **Mapeamento:** `OcorrenciaJpaMapper.toNewEntity` converte o agregado em uma entidade nova. Não existe o mapeamento inverso, pois ainda não há consulta.
- **Semântica de INSERT:** cada registro gera um `INSERT`. Os testes verificam um insert, nenhum update e nenhuma carga prévia.
- **UUID duplicado:** a tentativa de gravar um identificador já existente falha com `DataIntegrityViolationException` (violação de `pk_ocorrencias`, SQLSTATE `23505`) e o registro anterior permanece inalterado.
- **Campos opcionais:** coordenadas e endereço são opcionais, desde que ao menos um dos dois exista. Coordenadas iguais a zero são preservadas, sem conversão para nulo.
- **Precisão de microssegundos:** o serviço trunca o `Instant` para microssegundos e a coluna é `TIMESTAMPTZ(6)`. O truncamento não é feito pelo mapper.

## Transações

`RegistrarOcorrenciaService.registrar` é anotado com `@Transactional`, com propagação padrão `REQUIRED` e sem `readOnly`. A transação só vale porque o serviço é acessado pelo bean gerenciado pelo Spring (proxy). `OcorrenciaRepositoryJpaAdapter` não declara transação própria: participa da transação ativa e, se chamado sem transação, usa a do `save` do Spring Data.

Termos usados abaixo:

- **`persist`:** torna a entidade gerenciada pela sessão JPA.
- **`flush`:** sincroniza as alterações pendentes com o banco, dentro da transação.
- **`commit`:** confirma a transação e torna as alterações visíveis a outras conexões.

O que os testes de integração demonstram:

- **Transação própria do serviço:** quando não há transação externa, o serviço abre a transação e o commit ocorre antes de o resultado voltar ao chamador. O registro é então visível em outra conexão.
- **Erro de domínio:** a exceção é propagada, a transação própria é revertida e nada é gravado. Isso vale para telefone inválido e para `U+0000` na descrição, em que o proxy já abriu a transação e o relógio observa transação própria ativa antes de a exceção ocorrer.
- **`U+0000` no endereço:** `Localizacao` é construída antes de o relógio ser consultado, portanto a rejeição acontece sem nenhuma consulta ao relógio. A ausência dessa observação não significa ausência de transação: o proxy a abre antes de executar o corpo do serviço. O teste verifica a exceção de domínio, a ausência de registro e que o banco continua utilizável.
- **Transação externa:** se já existe uma transação, o serviço **participa dela**. O retorno do caso de uso pode ocorrer **antes** do commit, e o registro só fica visível a outras conexões depois do commit externo. Se o chamador externo reverter, o registro é revertido, mesmo que o `INSERT` já tenha sido enviado ao banco.
- **Atomicidade:** se uma segunda inserção da mesma transação violar a chave primária, a primeira também é revertida.

Portanto, o retorno do caso de uso **não garante**, por si só, que o commit já aconteceu: isso vale apenas quando o serviço controla a própria transação. Os testes também não cobrem falha de comunicação com o banco durante o commit, cujo resultado o chamador não poderia determinar.

**Falha tardia de persistência na transação própria do serviço:** o cenário transacional C exercitava esse caso usando uma descrição com `U+0000`, que fazia o PostgreSQL falhar durante a conclusão da transação. Como o domínio agora rejeita `U+0000` antes de `save`, o cenário C passou a verificar a rejeição de domínio e **deixou de exercitar uma falha tardia de persistência**. Essa cobertura específica não foi preservada, e nenhum outro teste a substitui:

- os testes de domínio não envolvem transação nem banco;
- a rejeição JDBC direta de `U+0000` (teste de schema) não passa pela transação controlada pelo serviço;
- o rollback pelo chamador externo (cenário E) é outra situação, em que a transação não é a do serviço;
- a atomicidade da infraestrutura (cenário G) usa uma transação criada pelo teste, e não a controlada pelo serviço.

Os cenários A, B, D, E, F e G foram mantidos, e o cenário H foi adicionado para `U+0000` no endereço. Não há teste de resposta HTTP, pois não existe endpoint HTTP de registro de ocorrências.

## Ambientes

| Ambiente | Banco | Observações |
| --- | --- | --- |
| Desenvolvimento local | PostgreSQL 17 no Docker Compose, com volume persistente, acessível em `127.0.0.1:5433` | Flyway habilitado na aplicação. Credenciais por variáveis de ambiente. |
| Testes | PostgreSQL 17 descartável criado pelo Testcontainers | Sem reutilização, porta dinâmica em `127.0.0.1`. Não usa o Compose nem o banco de desenvolvimento. |
| Produção | — | Não documentada nem validada no escopo do projeto. O projeto não afirma disponibilidade, homologação ou prontidão para produção. |

Os testes nunca devem apontar para o banco persistente do Compose. A `TestcontainersConfiguration` impede isso: antes de o Flyway executar qualquer migration, ela confere a imagem, a ausência de reutilização, a porta dinâmica (rejeitando 5432 e 5433), o binding em `127.0.0.1` e a identidade do servidor (database, usuário, hostname igual ao do container e PostgreSQL 17). Se alguma verificação falhar, a inicialização é interrompida.

## Requisitos locais

- JDK 25, com `JAVA_HOME` e `PATH` configurados.
- Docker ativo e acessível ao usuário.
- Docker Compose.
- Porta `5433` disponível para o PostgreSQL de desenvolvimento.
- Porta `8080` disponível para a API.

Não é necessário instalar Maven globalmente: utilize o Wrapper do projeto.

Confira o Java utilizado pelo Maven:

```bash
./backend/mvnw -version
```

## PostgreSQL local

Execute os comandos a partir da raiz do repositório.

Na primeira configuração, copie o exemplo:

```bash
cp -i infra/.env.example infra/.env
chmod 600 infra/.env
```

Edite `infra/.env` e preencha `POSTGRES_PASSWORD` com uma senha local. Preserve os valores de banco e usuário caso utilize os comandos de execução deste README.

O arquivo `.env` não deve ser versionado.

Valide e inicie o banco:

```bash
docker compose --env-file infra/.env -f infra/compose.yaml config --quiet
docker compose --env-file infra/.env -f infra/compose.yaml up -d
docker compose --env-file infra/.env -f infra/compose.yaml ps
```

Aguarde o estado `healthy`.

O PostgreSQL fica acessível em `127.0.0.1:5433`. Os dados são armazenados no volume nomeado `pre-hospitalar_postgres_data`.

Para parar os serviços preservando o volume:

```bash
docker compose --env-file infra/.env -f infra/compose.yaml down
```

Não utilize `down -v` se quiser preservar os dados: essa opção remove o volume.

## Executar a API

A aplicação exige estas variáveis:

| Variável | Finalidade |
| --- | --- |
| `DB_URL` | URL JDBC do PostgreSQL |
| `DB_USERNAME` | Usuário do banco |
| `DB_PASSWORD` | Senha do banco |

O arquivo `infra/.env` é utilizado pelo Docker Compose e não é carregado automaticamente pela API.

Com o banco saudável, execute este bloco em Bash, a partir da raiz:

```bash
(
    export DB_URL='jdbc:postgresql://127.0.0.1:5433/pre_hospitalar'
    export DB_USERNAME='pre_hospitalar'

    read -r -s -p 'Senha do PostgreSQL local: ' DB_PASSWORD
    printf '\n'
    export DB_PASSWORD

    cd backend || exit
    ./mvnw spring-boot:run
)
```

Informe a mesma senha configurada em `infra/.env`. Caso tenha alterado o nome do banco ou o usuário, ajuste as variáveis correspondentes.

Na inicialização, o Flyway aplica ao banco as migrations pendentes (atualmente, a `V1`).

A aplicação inicia em `http://localhost:8080`. Como ainda não existem endpoints HTTP de negócio para registro de ocorrências, acessar a raiz pode retornar HTTP 404.

Encerre com `Ctrl + C`. As variáveis definidas no bloco são descartadas ao seu término.

## Testes e build

Com o JDK 25 e o Docker disponíveis, execute a partir da raiz do repositório:

```bash
JAVA_HOME=/usr/lib/jvm/java-25-openjdk \
./backend/mvnw -f backend/pom.xml clean verify
```

O caminho de `JAVA_HOME` acima é um exemplo e varia conforme o sistema; se a variável já aponta para o JDK 25, o prefixo é dispensável. O Docker é pré-requisito, porque os testes de integração usam Testcontainers. Não é necessário iniciar o Compose nem fornecer as credenciais do banco de desenvolvimento. A primeira execução pode baixar imagens Docker.

### Tipos de teste

**Testes unitários**, sem Spring e sem banco:

- Domínio: `Ocorrencia`, `OcorrenciaId` e `Localizacao`, incluindo a rejeição de `U+0000` na descrição e no endereço.
- Aplicação: `RegistrarOcorrenciaService`, com dependências simuladas, incluindo a propagação da rejeição de `U+0000` sem chamada ao repositório.
- Mapper JPA: `OcorrenciaJpaMapper`.

**Testes de integração**, com Spring e PostgreSQL real e descartável:

- Conexão e validação do Flyway no contexto da aplicação.
- Schema: colunas, tipos, nulabilidade, constraints, aplicação da V1 e validação do mapeamento pelo Hibernate. Também caracteriza a recusa de `U+0000` diretamente pelo PostgreSQL, separadamente para `descricao` e `endereco_informado` (`SQLSTATE 22021`, rollback e ausência do registro em conexão independente).
- Adapter JPA: gravação, preservação dos campos, UUID duplicado, participação em transação externa e erros de persistência.
- Composição Spring: beans, proxy transacional com propagação `REQUIRED` e vínculo com o adapter real.
- Registro completo pelo caso de uso: commit, rollback, transação externa e erros de domínio, incluindo `U+0000` na descrição e no endereço. A falha tardia de persistência na transação própria do serviço deixou de ser exercitada (veja [Transações](#transações)).
- Segurança da inicialização: a estratégia do Flyway rejeita um banco que não seja o container descartável antes de qualquer migration.

Os testes de integração escrevem no PostgreSQL descartável e removem apenas os registros que criaram, identificados por UUIDs gerados nos próprios testes, que usam dados sintéticos.

Esses testes **não** comprovam disponibilidade em produção, desempenho, escalabilidade, segurança de uma API pública, integrações externas nem conformidade com a LGPD.

O build gera o JAR executável em:

```text
backend/target/pre-hospitalar-api-0.0.1-SNAPSHOT.jar
```

## Limitações conhecidas

- Não existe controller HTTP de ocorrência, nem contrato OpenAPI.
- Não há autenticação, autorização nem controle de acesso por perfil (RBAC).
- Não há Row-Level Security (RLS) no PostgreSQL.
- Não há integrações externas (SAMU, Bombeiros, hospitais).
- Não há consulta nem listagem de ocorrências.
- Não há atualização de ocorrências.
- `RECEBIDA` é o único status implementado.
- A propagação `REQUIRED` implica que, em uma transação externa, o caso de uso não controla o commit (veja [Transações](#transações)).
- **`U+0000`:** o domínio rejeita `U+0000` na descrição e no endereço informado (`FORMATO_INVALIDO`), mas o PostgreSQL continua não suportando esse caractere (`SQLSTATE 22021`). A análise e a correção se limitam a `U+0000`; outras entradas que o PostgreSQL possa não representar não foram investigadas.
- **Cobertura transacional:** o teste de falha tardia de persistência na transação própria do serviço deixou de existir, porque o domínio rejeita a entrada que a provocava (veja [Transações](#transações)). Nenhum outro teste cobre esse caso específico.

## Segurança e dados pessoais

A aplicação poderá processar telefone, localização e descrições de emergências, que podem conter dados pessoais sensíveis.

Proteções existentes:

- Validações de entrada no domínio e restrições de integridade no PostgreSQL, incluindo constraints `CHECK`. Essas verificações não são equivalentes: o domínio rejeita `U+0000` na descrição e no endereço antes da persistência, e o PostgreSQL também o recusa, por incompatibilidade da representação textual, e não por uma constraint `CHECK`.
- Banco de desenvolvimento publicado somente em `127.0.0.1`.
- Credenciais fora do código: `infra/.env` é ignorado pelo Git e `infra/.env.example` contém apenas nomes de variáveis.
- Testes de integração isolados em um banco descartável, com verificações de identidade antes do Flyway.

O que **não** existe: autenticação, autorização, RLS, endpoint HTTP de registro de ocorrências e controle de acesso aos dados.

Esta versão não está pronta para processar informações reais de forma pública e não afirma conformidade integral com a LGPD. Use somente dados fictícios ou anonimizados, e não versione segredos nem dados de pacientes.
