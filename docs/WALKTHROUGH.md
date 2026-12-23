# Nimbo: guia de estudo do backend

Um roteiro curto para entender o código e explicá-lo numa entrevista. Leia os arquivos nesta ordem.

## 1. Caminho de uma requisição

```
HTTP ──► AccountController ──► AccountRepository (busca por UUID)
                │
                └──► Account (regras + trava + extrato) ──► lançamentos Transaction
erros ──► ApiExceptionHandler ──► 400 / 404 / 422 em problem+json
```

Não existe camada de serviço de propósito. O controller só lê a entrada e busca as contas, e todas as regras ficam em `Account`. Com um único agregado e sem transação de banco, um serviço só repassaria chamadas. Quando entrar persistência, um `@Service` com `@Transactional` é o lugar natural para ele.

## 2. `Account`: a classe central

| Assunto | Como | Onde ver |
|---|---|---|
| Dinheiro | centavos em `int`, nunca `double` (que arredonda) | `balanceCents` |
| Valor inválido | `requirePositive` → `InvalidAmountException` (400) | `deposit`, `withdraw`, `transferTo` |
| Overflow | `amount > Integer.MAX_VALUE - balance`; por subtração, a checagem não estoura | `ensureCanCredit` |
| Saldo insuficiente | `amount > balance` | `ensureCanDebit` |
| Sem efeito parcial | **valida tudo, depois altera**; `apply` é o único que altera e não falha | `transferTo` |
| Extrato | lista só de inclusão, devolvida como cópia imutável | `history`, `statement()` |
| Thread safety | saldo e histórico só com o monitor da conta | métodos `synchronized` |
| Transferência atômica | segura **os dois** monitores para validar e aplicar | `transferTo` |
| Sem deadlock | trava sempre primeiro a conta de menor UUID | `first` / `second` |

### Por que ordenar as travas?
Se a thread 1 faz `A→B` travando A e depois B, e a thread 2 faz `B→A` travando B e depois A, cada uma pode ficar com uma trava esperando a outra para sempre. Com uma ordem global (o id da conta), todo mundo trava a "menor" primeiro, e o ciclo não se forma. Se isso quebrar, `AccountConcurrencyTest.oppositeTransfers` estoura o timeout de 30 s e falha.

### Por que não `AtomicInteger` no saldo?
Ele torna atômica a alteração de *uma* conta, mas a transferência muda *dois* saldos (e dois extratos) como uma unidade. Fazer um CAS em cada lado abre uma janela em que o dinheiro saiu de A e ainda não chegou em B, e desfazer isso é complicado. Duas travas deixam o raciocínio simples.

### Por que uma trava por conta e não uma global?
Uma trava global também estaria correta, mas serializaria o banco inteiro. Com travas por conta, transferências sem relação (A→B e C→D) rodam em paralelo.

### Lançamentos de transferência
Uma transferência grava `TRANSFER_OUT` na origem e `TRANSFER_IN` no destino com o **mesmo** `transactionId`. Cada lançamento guarda `balanceAfterCents`, então dá para refazer o extrato e auditar o saldo. O teste `randomTransfers` faz exatamente isso.

## 3. Validação em camadas

1. **Jackson** (`application.properties`): `10.5` e `"100"` são recusados em vez de virarem `10` ou `100`, e números fora do `int` não são lidos. Tudo isso dá `400 MALFORMED_REQUEST`.
2. **Controller**: os records de requisição usam `Integer`, não `int`, para que valor ausente ou `null` não vire `0`. Ids ausentes na transferência dão 400.
3. **Domínio**: valor positivo, saldo, limite e mesma conta. O domínio não confia em quem chama, então as regras valem mesmo sem HTTP.

## 4. Status HTTP

- **400**: o pedido em si está errado (formato, tipo, valor não positivo).
- **404**: uma conta citada não existe. Na transferência, as duas contas são buscadas *antes* de qualquer alteração, então um destino inexistente nunca debita a origem.
- **422**: pedido bem formado, mas recusado pela regra de negócio (saldo, mesma conta, limite). O campo `code` deixa o frontend decidir sem ler o texto.
- `POST /accounts` e `GET /accounts/{id}` mantêm o contrato original (UUID como string; inteiro puro; 404 vazio) para não quebrar clientes.

## 5. Testes e o que cada um prova

- `AccountTest`: cada regra, mais "uma operação recusada não muda nada" (saldo **e** extrato).
- `AccountConcurrencyTest`: um latch solta milhares de tarefas ao mesmo tempo em 32 threads. Verifica que não há deadlock (timeout), que exatamente 10 de 100 saques de 100 passam num saldo de 1000, que nenhum depósito se perde, e que o dinheiro se conserva e o extrato bate com o saldo.
- `AccountApiTest`: o contrato HTTP inteiro, via MockMvc.
- `ConcurrentHttpTransfersTest`: as mesmas garantias por um Tomcat real em porta aleatória.

Os testes de concorrência foram conferidos contra uma versão quebrada de propósito: trocando as travas da transferência por `synchronized (new Object())`, 9 dos 15 testes de concorrência falham.

## 6. Limitações (esteja pronto para discutir)

- **Persistência**: tudo fica em memória e se perde ao reiniciar. As travas valem só dentro de uma JVM, então duas instâncias não seriam consistentes. Próximo passo: banco relacional, uma transação por operação, `SELECT … FOR UPDATE` (na mesma ordem de contas) ou `@Version` otimista com nova tentativa, e uma tabela de lançamentos como fonte da verdade.
- **Autenticação**: não há. Quem tem o id movimenta a conta. Próximo passo: Spring Security, usuário dono das contas e checagem de dono antes de debitar.
- **Idempotência**: um retry repete a operação. Próximo passo: cabeçalho `Idempotency-Key` guardado com o resultado.
- **Limites**: centavos em `int` limitam o saldo a cerca de R$ 21 milhões, e o extrato cresce sem limite e sem paginação.
