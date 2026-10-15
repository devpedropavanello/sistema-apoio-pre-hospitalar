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

Implementado até o momento:

- Estrutura inicial do backend com Spring Boot e Java 25.
- PostgreSQL local com Docker Compose.
- Configuração de conexão por variáveis de ambiente.
- Integração com Spring Data JPA e Flyway.
- Teste de integração com PostgreSQL descartável via Testcontainers.

Ainda não existem endpoints de negócio nem migrations de tabelas do domínio.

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

## Requisitos locais

- JDK 25, com `JAVA_HOME` e `PATH` configurados.
- Docker ativo e acessível ao usuário.
- Docker Compose.
- Porta `5433` disponível para PostgreSQL.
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

A aplicação inicia em `http://localhost:8080`. Como ainda não existem endpoints de negócio, acessar a raiz pode retornar HTTP 404.

Encerre com `Ctrl + C`. As variáveis definidas no bloco são descartadas ao seu término.

## Testes e build

Com o JDK 25 e o Docker disponíveis, execute:

```bash
cd backend
./mvnw verify
```

O teste de integração inicia um PostgreSQL descartável com Testcontainers e verifica a conexão e a validação do Flyway.

Não é necessário iniciar o Compose nem fornecer as credenciais do banco de desenvolvimento para executar esse teste. A primeira execução pode baixar imagens Docker.

O build gera o JAR executável em:

```text
backend/target/pre-hospitalar-api-0.0.1-SNAPSHOT.jar
```

## Schema e migrations

O Flyway é responsável pelas alterações versionadas no schema.

O Hibernate está configurado com `ddl-auto: validate`, sem criação ou atualização automática de tabelas.

Ainda não existem migrations de domínio. Por isso, o aviso `No migrations found` é esperado nesta etapa. O Flyway cria sua tabela de controle `flyway_schema_history` ao inicializar.
