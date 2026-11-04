# Instruções do projeto — Sistema de Apoio Pré-Hospitalar

Este arquivo complementa o `~/.codex/AGENTS.md` global.

## Escopo

- Construir um artefato acadêmico de apoio à triagem pré-hospitalar e à comunicação antecipada com a unidade receptora.
- Não substituir avaliação profissional, protocolo clínico, regulação, diagnóstico ou decisão humana.
- Não apresentar como real qualquer integração com SAMU, SUS, MV ou outra instituição.
- Não inventar critérios clínicos: regras de classificação exigem fonte e justificativa documentadas.

## Monorepo e tecnologias

- `backend/`: Java 25, Spring Boot, Maven Wrapper, PostgreSQL e OpenAPI.
- `frontend/`: Next.js com PWA para o cidadão e painel web com controle de acesso por perfil para central, equipes e hospital.
- `infra/`: Docker Compose e configurações locais.
- `docs/`: decisões arquiteturais e contratos.

Respeitar as versões registradas e não criar diretórios, serviços ou dependências sem necessidade concreta.

## Arquitetura

- Começar com uma aplicação backend única e modularizada; não criar microsserviços.
- Aplicar DDD de forma pragmática e manter regras de negócio independentes de HTTP e persistência.
- Implementar uma fatia funcional por vez, acompanhada de testes e documentação do contrato.
- Tratar HL7 FHIR, IA e entrada por voz como evoluções futuras, fora do núcleo inicial.

## Segurança e qualidade

- Usar somente dados fictícios ou anonimizados.
- Não versionar segredos, `.env` ou dados reais de pacientes.
- Versionar `.env.example` apenas com nomes e valores fictícios.
- Validar entradas, não expor detalhes internos e testar regras, validações e fluxos críticos.
- Executar o backend pelo Maven Wrapper.

## Comentários

- Não adicionar comentários, JavaDocs, TODOs ou FIXMEs ao código-fonte e aos testes. Utilizar nomes expressivos e organização clara.
- Permitir comentários úteis em arquivos de configuração, scripts e exemplos de variáveis de ambiente, quando orientarem quem executa ou mantém o ambiente.
- Preservar diretivas funcionais e avisos legais obrigatórios.
- Documentar decisões arquiteturais e explicações extensas em Markdown.
- Não inserir comentários desnecessários.

## Git

- Manter `main` estável e usar branches curtas `feat/`, `fix/`, `refactor/` ou `docs/`.
- Integrar branches relevantes com merge `--no-ff` e revisar diff e checks antes do commit.
