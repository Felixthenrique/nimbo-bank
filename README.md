<div align="center">
  <img src="docs/media/nimbo-mark.svg" alt="Nimbo" width="86" />

  <h1>Nimbo.</h1>
  <p><strong>Simulador de banco digital e motor de crédito</strong></p>
  <p>Java · Spring Boot · PostgreSQL · React · TypeScript</p>
  <a href="https://nimbo.tfelix.dev/"><img src="docs/media/demo-button.svg" alt="Acessar Nimbo online" width="226" /></a>
  <br /><br />
  <a href="https://github.com/Felixthenrique/nimbo-bank/actions/workflows/ci.yml"><img src="https://github.com/Felixthenrique/nimbo-bank/actions/workflows/ci.yml/badge.svg?branch=main" alt="CI" /></a>
  <p>Experimente sem cadastro: uma conta temporária isolada, válida por 30 minutos.</p>
</div>

## Sobre o projeto

O Nimbo é uma aplicação bancária simulada, desenvolvida para estudar engenharia de software de ponta a ponta: modelagem de domínio, transações concorrentes, persistência, autorização de operações sensíveis e regras de concessão de crédito. A interface é mobile-first e o backend é responsável por validar todas as operações financeiras.

O projeto é educacional. Saldos, chaves Pix, cartões e empréstimos são fictícios; nenhuma operação movimenta dinheiro real.

## Demonstração

<p align="center">
  <img src="docs/media/home.png" width="23%" alt="Tela inicial com saldo e últimas movimentações" />
  <img src="docs/media/card.png" width="23%" alt="Cartão virtual, limite e fatura atual" />
  <img src="docs/media/purchase.png" width="23%" alt="Simulação de compra com escolha de parcelas" />
  <img src="docs/media/score.png" width="23%" alt="Nimbo Score e histórico de pagamentos" />
</p>

<p align="center"><sub>Capturas reais da aplicação, utilizando contas e valores fictícios.</sub></p>

## Funcionalidades

| Área | Implementação |
| --- | --- |
| Conta digital | Cadastro, login, acesso temporário, saldo inicial aleatório e extrato com filtros e comprovantes. |
| Pix | Registro e busca de chaves, QR Code, Pix Copia e Cola e retomada de pagamentos com resposta perdida. |
| Cartão de crédito | Emissão e bloqueio do cartão fictício, compras parceladas, controle de limite, pagamento de faturas e antecipação com desconto. |
| Empréstimos | Simulação de propostas, contratação, parcelas e pagamento em ordem, com análise de capacidade de crédito. |
| Nimbo Score | Indicador de risco de 0 a 1.000, calculado a partir do histórico de pagamentos e comprometimento da renda. |
| Nimbo Reserva | Transferência interna entre saldo disponível e saldo reservado, com resgate e histórico; sem rendimento. |

## Arquitetura

O backend é um monólito modular organizado por domínio. Os módulos compartilham o PostgreSQL e se comunicam por serviços internos, sem depender de serviços distribuídos para concluir uma transação.

```mermaid
flowchart TD
    U["Navegador · Mobile / Desktop"] -->|"HTTPS"| T["Cloudflare Tunnel"]
    T --> N["Nginx"]
    N --> F["React + TypeScript"]
    F -->|"/api · REST/JSON"| N
    N --> B["Spring Boot · Spring Security"]
    B --> A["Account · Pix · Credit · Reserve"]
    B --> S["Auth · Security · Demo"]
    A --> D[("PostgreSQL 16")]
    S --> D
```

| Camada | Tecnologias |
| --- | --- |
| Backend | Java 21, Spring Boot 4.2.1, Spring Security, Spring Data JPA, JDBC, Maven |
| Frontend | React, TypeScript, Vite, Lucide, Vitest |
| Persistência | PostgreSQL 16, Flyway |
| Infraestrutura | Docker Compose, Nginx, Ubuntu Server, Cloudflare Tunnel |
| CI | GitHub Actions, testes unitários, testes com PostgreSQL real e integração full-stack |

### Organização do backend

```text
src/main/java/com/nimbo/
├── account/      # ciclo de vida da conta, saldo e ledger
├── pix/          # chaves e pagamentos
├── credit/       # cartão, faturas, empréstimos e score
├── reserve/      # saldo reservado, guarda e resgate
├── auth/         # autenticação, sessão e cadastro
├── security/     # PIN, WebAuthn e autorização
├── demo/         # isolamento e quotas do ambiente público
└── web/          # tratamento de erros HTTP
```

## Engenharia financeira

### Integridade das transações

- **Precisão monetária:** valores em centavos inteiros (`10000 = R$ 100,00`), evitando erros de arredondamento de ponto flutuante. Validação de saldo, valores positivos e overflow também no backend.
- **Atomicidade:** saldo e ledger são atualizados dentro da mesma transação de banco. Um erro provoca rollback de toda a movimentação.
- **Concurrency:** locks pessimistas nas linhas de conta (`SELECT ... FOR UPDATE`), adquiridos em ordem determinística, evitam atualização perdida e saldo negativo em operações simultâneas.
- **Idempotency:** cada movimentação recebe um `Idempotency-Key` UUID associado à conta e aos dados da operação. Retries da mesma solicitação retornam o comprovante original; reutilizar a chave com outra operação retorna conflito.
- **Rastreabilidade:** transferências geram dois registros imutáveis de ledger com o mesmo identificador de transação, preservando o saldo resultante e os dados relevantes do momento da operação.

### Motor de crédito

O saldo inicial da conta é sorteado entre R$ 500 e R$ 30.000. Essa referência permanece fixa para estimar renda e limite inicial; depósitos e Pix recebidos não aumentam artificialmente a capacidade de crédito.

| Regra | Política simulada |
| --- | --- |
| Score inicial | 600 de 1.000 |
| Limite inicial do cartão | R$ 200 a R$ 5.000, conforme saldo de abertura |
| Empréstimo | Até 150% do saldo inicial, descontadas as obrigações e respeitada a capacidade de pagamento |
| Capacidade mensal | 25% da renda simulada, menos o maior comprometimento mensal |
| Juros do empréstimo | 2%, 3% ou 5% ao mês conforme risco; parcelas calculadas pelo sistema Price |
| Fatura | Fechamento no dia 20; vencimento no dia 5. Pagamentos liberam limite proporcionalmente |
| Antecipação | Desconto simulado de 1% por mês antecipado, com proposta validada novamente no pagamento |

O backend reavalia saldo, limite, parcelas e elegibilidade no momento da confirmação. O valor integral de uma compra compromete o limite do cartão, mesmo quando parcelado.

### Performance e persistência

- Extrato com cursor pagination e índice por conta/data; a home consulta apenas as últimas quatro movimentações.
- Eliminação de N+1 nas consultas de faturas e empréstimos: registros relacionados são carregados em até duas consultas JDBC por lista, independentemente da quantidade de registros-pai.
- Inserção de parcelas em JDBC batch, dentro da transação que registra a compra ou o empréstimo.
- Schema versionado com Flyway; Hibernate em modo `validate`. Constraints de integridade também protegem os dados contra inserções inválidas.

## Segurança

- Autenticação por Spring Security com senhas protegidas por bcrypt e sessões no servidor; cookies `HttpOnly`, `SameSite=Strict` e `Secure` na demo HTTPS.
- Proteção CSRF em operações que alteram estado e validação de ownership em endpoints de conta.
- PIN separado da senha, com hash PBKDF2, proteção contra tentativas sucessivas e opção de confirmação por WebAuthn.
- Autorizações temporárias vinculadas ao usuário, à sessão e aos parâmetros exatos da operação. A janela para consultar cartão não autoriza movimentações.
- Demo pública com limites de uso, contas temporárias isoladas e expiração absoluta de 30 minutos. O banco e o backend não ficam diretamente expostos à internet.

São controles implementados no simulador, não uma certificação de segurança bancária.

## Executar localmente

Pré-requisitos: Java 21, Maven, Node.js 24, npm e Docker Compose.

```bash
git clone https://github.com/Felixthenrique/nimbo-bank.git
cd nimbo-bank
cp .env.example .env
# Defina uma senha exclusiva no .env antes de iniciar.
docker compose --env-file .env up -d
set -a; source .env; set +a
mvn spring-boot:run
```

Em outro terminal:

```bash
cd nimbo-bank/frontend
npm ci
npm run dev
```

Acesse [localhost:5173](http://localhost:5173). O Vite encaminha as chamadas da API ao backend local. Para executar em containers, consulte o [guia de deploy](docs/DEPLOYMENT.md).

## Qualidade e testes

O CI executa `mvn verify` em PostgreSQL 16 descartável, testes de frontend, validação TypeScript, build e integração full-stack por meio da API real.

Na última validação local da formatação do código: **709 testes aprovados** (340 backend, 354 frontend e 15 full-stack).

Os cenários incluem transferências concorrentes, rollback, retries idempotentes, isolamento entre contas, autorização, regras de crédito e consistência do ledger. O banco de testes é separado do ambiente de demonstração.

[Histórico do CI](https://github.com/Felixthenrique/nimbo-bank/actions/workflows/ci.yml) · [Como executar os testes](docs/TECHNICAL.md#tests)

## Documentação técnica

| Documento | Conteúdo |
| --- | --- |
| [Technical reference](docs/TECHNICAL.md) | Arquitetura, configuração, schema e endpoints REST |
| [Backend walkthrough](docs/WALKTHROUGH.md) | Decisões de implementação e fluxo das operações |
| [Credit API](docs/CREDIT_API.md) | Contratos de cartão, fatura, antecipação e empréstimo |
| [Reserve API](docs/RESERVE_API.md) | Movimentações do saldo reservado |
| [Security](docs/SECURITY.md) | Controles e limites do ambiente de demonstração |
| [Deployment](docs/DEPLOYMENT.md) | Execução e isolamento com Docker |

---

Desenvolvido por [Thiago Felix](https://tfelix.dev/) · [GitHub](https://github.com/Felixthenrique)
