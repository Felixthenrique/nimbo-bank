# Nimbo

[![CI](https://github.com/Felixthenrique/nimbo-bank/actions/workflows/ci.yml/badge.svg?branch=main)](https://github.com/Felixthenrique/nimbo-bank/actions/workflows/ci.yml)

O Nimbo é um simulador de banco digital mobile-first desenvolvido com **Java, Spring Boot, React e TypeScript**. O projeto explora o funcionamento de uma aplicação bancária, desde o processamento de transações e a persistência de dados até a autenticação e a experiência responsiva em mobile e desktop.

Todas as contas, saldos, pagamentos via Pix e operações de crédito são simulados. O Nimbo não movimenta dinheiro real nem oferece serviços bancários.

**[Acessar a demo](https://nimbo.tfelix.dev)**: selecione *Experimentar sem cadastro* para acessar uma conta temporária isolada, válida por 30 minutos, sem credenciais reutilizáveis. Utilize apenas dados fictícios.

## Funcionalidades

- Criação de contas, login, gerenciamento de perfil e acesso temporário isolado por 30 minutos.
- Saldo inicial simulado e aleatório, com transferências entre contas.
- Chaves Pix, QR Code, Pix Copia e Cola e recuperação de pagamentos não confirmados.
- Extrato paginado com filtros de data, busca por texto e consulta aos comprovantes.
- PIN para movimentações, confirmação por dispositivo com WebAuthn e comprovantes de transação.
- Cartão de crédito virtual, compras simuladas, faturas, empréstimos e Nimbo Score.
- Nimbo Reserva: aplicação e resgate simulados, com saldo separado do saldo disponível.
- Interface responsiva no desktop e navegação voltada para mobile.

## Destaques técnicos

- **Consistência financeira:** valores monetários são representados em centavos inteiros. Cada transferência atualiza os dois saldos e os respectivos registros no ledger de forma atômica.
- **Concurrency:** row locks no PostgreSQL evitam perda de atualizações e saldo negativo em movimentações concorrentes.
- **Idempotency:** repetir a mesma operação retorna o comprovante original, sem duplicar o débito.
- **Segurança:** sessões com Spring Security, controle de acesso por conta, proteção CSRF e confirmação específica para operações sensíveis.
- **Credit engine:** score baseado em risco, limites de cartão, compras parceladas e ofertas de empréstimo com validação da capacidade de pagamento.
- **Persistência e qualidade:** migrations com Flyway, testes de integração com PostgreSQL e verificações automatizadas via GitHub Actions.

## Tech stack

| Backend | Frontend | Database e ferramentas |
| --- | --- | --- |
| Java 21, Spring Boot 4.2.1, Spring Security, Spring Data JPA | React, TypeScript, Vite | PostgreSQL 16, Flyway, Maven, Docker Compose, GitHub Actions |

## Executar localmente

Pré-requisitos: Java 21, Maven, Node.js 24, npm e Docker com Compose.

**Backend (terminal 1):**

```bash
cp .env.example .env
# Defina uma senha exclusiva para o banco local no arquivo .env.
docker compose --env-file .env up -d
set -a; source .env; set +a
mvn spring-boot:run
```

**Frontend (terminal 2):**

```bash
cd frontend
npm ci
npm run dev
```

Acesse [http://localhost:5173](http://localhost:5173) e crie uma conta de teste.

## Testes

O GitHub Actions executa os testes de backend, frontend e integração full-stack, além do build de produção, utilizando um banco PostgreSQL isolado.

A release do Nimbo Reserva passou em 688 testes locais (333 de backend, 341 de frontend e 14 full-stack), além do build de produção.

[Execuções do CI](https://github.com/Felixthenrique/nimbo-bank/actions/workflows/ci.yml) · [Instruções para executar os testes localmente](docs/TECHNICAL.md#tests)

## Documentação

- [Referência técnica](docs/TECHNICAL.md): configuração, arquitetura, REST API, database schema e testes.
- [Backend walkthrough](docs/WALKTHROUGH.md): decisões de arquitetura e detalhes de implementação.
- [Credit API](docs/CREDIT_API.md): contratos de cartão e empréstimo simulados.
- [Reserve API](docs/RESERVE_API.md): aplicação, resgate e regras de consistência dos saldos.
- [Deploy da demo com Docker](docs/DEPLOYMENT.md): execução de uma demo isolada.
- [Controles de segurança](docs/SECURITY.md): escopo, proteções e restrições da demo pública.
