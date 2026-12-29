# Nimbo — contrato do módulo de crédito

O módulo `credit` é um simulador didático. Não há cartão de pagamento real, bandeira, adquirente, consulta a bureaus,
IOF, tarifas ou transferência de dinheiro real. Os valores monetários são inteiros em centavos; taxas mensais são
basis points (300 = 3% a.m.). Datas são ISO 8601. O calendário de faturas usa America/Sao_Paulo.

## Segurança e repetição

Todas as rotas têm prefixo `/accounts/{accountId}/credit`. A mesma sessão dona da conta e token CSRF das rotas Pix
são obrigatórios. Para POST de mutação, inclua `Idempotency-Key: <UUID>` e, exceto na simulação de empréstimo,
`X-Nimbo-Authorization: <token>`. A consulta protegida de dados do cartão não usa idempotência, mas requer uma confirmação
nova e responde com `Cache-Control: no-store`. Não persistir os dados revelados no navegador.

Emita o token em `POST /accounts/{accountId}/security/authorizations`, com PIN e `operation`; também pode usar
o fluxo WebAuthn existente com a mesma intenção. A operação não é uma string arbitrária: tipo, valor, destinatário
e demais campos são vinculados à autorização. Repetir a mesma mutação com o mesmo UUID devolve o resultado
original sem nova cobrança; uma chave com dados diferentes recebe 409. Em erro sem resultado salvo, uma nova
confirmação pode ser necessária. Ao receber o resultado original de uma mutação, recarregue as telas de consulta.

## Consultas

| Verbo e caminho relativo | Resposta principal (JSON) |
| --- | --- |
| GET `/` (na prática, sem barra final) | Profile |
| GET `/card` | Card |
| GET `/card/invoices` | Invoice[] |
| GET `/loans` | Loan[] |

**Profile**: `score` (0–1000), `riskTier` (LOW: >=750, MEDIUM: 550–749, HIGH: <550),
`simulatedIncomeCents`, `referenceBalanceCents`, `starterLimitCents`, `outstandingDebtCents`,
`monthlyCommitmentCents`, `monthlyCapacityCents`, `installmentBudgetCents`, `loanRateBps`,
`maximumLoan12MonthsCents`, `overdue`, `paidOnTime`, `paidLate`.

**Card**: `issued`, `holderName`, `totalLimitCents`, `availableLimitCents`, `usedLimitCents`,
`maskedNumber`, `blocked` (voluntário ou dívida vencida), `locked` (voluntário),
`closingDate`, `dueDate`, `currentInvoiceCents`. Sem emissão, `availableLimitCents`, `usedLimitCents`
e `maskedNumber` são null, e `totalLimitCents` é a oferta inicial.

**Invoice**: `month` (YYYY-MM), `closingDate`, `dueDate`, `totalCents`, `paidCents`,
`remainingCents`, `status` (OPEN, CLOSED, PAID, OVERDUE), `purchases` (itens com `purchaseId`,
`merchant`, `installmentNumber`, `installments`, `amountCents`, `purchasedAt`).

**Loan**: `loanId`, `quoteId`, `principalCents`, `months`, `rateBps`, `installmentCents`,
`totalCents`, `remainingCents`, `status` (ACTIVE, PAID, OVERDUE), `contractedAt`,
`installments` (itens com `number`, `dueDate`, `amountCents`, `status` (PENDING, OVERDUE, PAID), `paidOn`).

## Mutações

Todas retornam HTTP 200 com o JSON correspondente. Os exemplos são fictícios. Campo omitido não é necessário
na intenção de autorização.

| POST relativo | Corpo JSON | `operation` para autorizar | Resposta |
| --- | --- | --- | --- |
| `/card` | {} ou sem corpo | {"type":"CARD_ISSUE"} | Card |
| `/card/details` | {} ou sem corpo | {"type":"CARD_DETAILS"} | {holderName,cardNumber,cvv,expiration,simulated}; número NIMBO-DEMO e CVV SIM não são PAN/CVV reais |
| `/card/lock` | {"locked":true} | {"type":"CARD_LOCK"} | Card |
| `/card/lock` | {"locked":false} | {"type":"CARD_UNLOCK"} | Card |
| `/card/purchases` | {"amountCents":12000,"merchant":"Loja","installments":3} | {"type":"CARD_PURCHASE","amountCents":12000,"description":"Loja","installments":3} | {purchaseId,merchant,amountCents,installments,purchasedAt} |
| `/card/invoices/2027-01/payments` | {"amountCents":4000} | {"type":"CARD_PAYMENT","amountCents":4000,"description":"2027-01"} | {month,amountCents,transaction} |
| `/loans/quote` | {"principalCents":40000,"months":12} | não exige autorização | {quoteId,principalCents,months,rateBps,installmentCents,totalCents,totalInterestCents,expiresAt,simulated} |
| `/loans` | {"quoteId":"<UUID>","principalCents":40000} | {"type":"LOAN_CONTRACT","amountCents":40000,"toAccountId":"<quoteId>"} | Loan |
| `/loans/{loanId}/installments/1/payments` | {"amountCents":<valor parcela>} | {"type":"LOAN_REPAYMENT","amountCents":<valor parcela>,"toAccountId":"<loanId>","installments":1} | {loanId,installment,amountCents,transaction} |

A expiração exibida no cartão é YYYY-MM, não deverá ser enviada a um gateway. Os novos tipos de lançamento no
extrato são LOAN_DISBURSEMENT (entrada), LOAN_REPAYMENT e CARD_PAYMENT (saídas).
As demais propriedades de Transaction permanecem iguais.

Os códigos de negócio retornam `application/problem+json`: CREDIT_INVALID_REQUEST (400), CREDIT_NOT_FOUND (404),
CREDIT_CONFLICT (409), CREDIT_DECLINED (422); autorizações usam os códigos existentes de Security/Auth.
Falta de saldo ao pagar usa INSUFFICIENT_FUNDS (422).

## Política de simulação

Perfil inicial neutro (600); saldo de referência é exclusivamente a entrada INITIAL_BALANCE imutável. Contas anteriores
sem essa entrada usam o menor perfil (R$500), sem alterar o saldo. Renda e limite inicial interpolam linearmente entre
os pontos R$500/1.500/200; R$5.000/3.000/1.500; R$15.000/6.000/3.000; R$30.000/10.000/5.000
(saldo, renda, limite em reais). Pix, depósitos e empréstimos nunca são renda simulada.

A capacidade mensal de empréstimo é 25% da renda menos a maior soma mensal de parcelas abertas de cartão e empréstimo.
Limite adicional de principal: 150% do capital de abertura menos as obrigações em aberto; atraso bloqueia novos créditos.
Score melhora por faturas fechadas e parcelas nos vencimentos, cai com atraso e comprometimento excessivo. Juros mensais
2%, 3% ou 5% conforme risco. Prazo de 3 a 24 meses e principal entre R$100 e R$45.000, sujeito a política.
A simulação tem validade de 10 minutos e as condições são reavaliadas na contratação. Parcelas fixas no sistema Price
arredondadas para cima em centavos, sem encargos adicionais, total exatamente valor da parcela × prazo.

O cartão reserva o valor total das compras, parcela o valor em centavos sem perder ou criar centavos, fecha dia 20
e vence dia 5. Pagamentos parciais ou totais liberam limite proporcional; compras após o fechamento entram na fatura seguinte.
Atrasos são calculados na consulta (sem job): cartão bloqueia novas compras e crédito é recusado até regularização.
A fatura e o empréstimo são pagos via saldo, manualmente, com registro atômico no extrato; parcelas de empréstimo
são pagas integralmente e na ordem. Não há débito automático, juros de mora/rotativo, renegociação,
desconto por antecipação, análise de aumento de limite, compras reais, estorno ou pagamento mínimo nesta versão.
