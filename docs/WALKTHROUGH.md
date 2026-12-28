# Nimbo: guia de estudo do backend

Um roteiro curto para entender o código e explicá-lo numa entrevista. Leia os arquivos nesta ordem.

## 1. Caminho de uma requisição

```
HTTP ──► Spring Security (sessão, CSRF e dono da conta)
                └──► AccountController (valida, confere as contas, gasta o token)
                │
                └──► AccountService (@Transactional)
                        ├──► AccountRepository.findForUpdate  (SELECT … FOR UPDATE, em ordem de id)
                        ├──► Account (regras) ──► lançamentos Transaction
                        └──► LedgerEntryRepository (grava os lançamentos na mesma transação)
erros ──► Spring Security / ApiExceptionHandler ──► 400 / 401 / 403 / 404 / 422 em problem+json
```

Com o PostgreSQL, a camada de serviço passou a ter um papel claro: abrir a transação, travar as linhas na ordem certa e gravar saldo e lançamentos juntos. As regras continuam todas em `Account`, que segue testável sem Spring nem banco (`AccountTest`).

O esquema vem só das migrações do Flyway (`src/main/resources/db/migration`). O Hibernate apenas confere se as entidades batem com as tabelas (`ddl-auto=validate`).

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

### E no banco?
O `synchronized` só vale dentro de uma JVM. No fluxo persistido, quem protege o saldo é o PostgreSQL: `AccountService.transfer` faz `SELECT … FOR UPDATE` nas duas contas, sempre a de menor id primeiro (a mesma ideia de ordem global, agora entre conexões e até entre instâncias). Quem chega depois espera o commit e lê o saldo já atualizado, então nenhuma atualização se perde. Os lançamentos ganham um `entry_id` sequencial enquanto a trava está presa, e por isso o extrato fica na mesma ordem em que o saldo mudou. Sem a trava, 10 testes de concorrência com o banco falham (conferido).

Por que travar (pessimista) e não `@Version` (otimista)? Num simulador com poucas contas muito disputadas, a trava é simples e nunca precisa de nova tentativa. A versão otimista exigiria repetir a operação em caso de conflito, com cuidado para não repetir efeitos.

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
- **401 / 403**: sem sessão, outra conta ou mutação sem CSRF. `GET /accounts/{id}` devolve o saldo em centavos somente para o dono. `POST /accounts` foi substituído por `POST /auth/register` (410 para clientes antigos).

## 5. Testes e o que cada um prova

- `AccountTest`: cada regra, mais "uma operação recusada não muda nada" (saldo **e** extrato).
- `AccountConcurrencyTest`: um latch solta milhares de tarefas ao mesmo tempo em 32 threads. Verifica que não há deadlock (timeout), que exatamente 10 de 100 saques de 100 passam num saldo de 1000, que nenhum depósito se perde, e que o dinheiro se conserva e o extrato bate com o saldo.
- `AccountApiTest`: o contrato HTTP inteiro, via MockMvc.
- `ConcurrentHttpTransfersTest`: as mesmas garantias por um Tomcat real em porta aleatória.
- `PersistentLedgerTest`: as garantias de concorrência de novo, agora com conexões reais ao PostgreSQL, mais rollback (falha depois da transferência, erro do banco no meio dela) e as restrições `CHECK` do esquema.
- `RestartPersistenceTest`: sobe a aplicação três vezes no mesmo banco e confere o que sobrevive ao reinício (saldo, extrato, chaves Pix, PIN, bloqueio, aparelho) e o que não deve sobreviver (tokens e desafios).

Os testes de concorrência foram conferidos contra uma versão quebrada de propósito: trocando as travas da transferência por `synchronized (new Object())`, 9 dos 15 testes de concorrência falham.

## 6. Decisões de arquitetura e evolução

- **Persistência**: saldo, extrato, chaves Pix, PIN e aparelhos ficam no PostgreSQL. Os tokens de autorização e os desafios WebAuthn continuam só em memória, de propósito: duram minutos e um reinício os invalida. Com duas instâncias, saldo e bloqueio de PIN ficam consistentes, mas um token emitido numa instância não vale na outra.
- **Autenticação**: o cadastro cria usuário e conta na mesma transação. O Spring Security verifica a sessão e o dono da conta; senha de acesso com BCrypt, confirmação de Pix com PIN (PBKDF2) ou WebAuthn. O UUID não é uma credencial. Para estudo, leia `auth/AuthController`, `auth/WebSecurityConfig`, `auth/AccountOwnerAuthorization` e [revisão de segurança](SECURITY.md). Sessões não sobrevivem a reinícios, e o simulador não tem recuperação por e-mail real nem autenticação multifator de login.
- **Idempotência**: a mesma chave `Idempotency-Key` devolve o comprovante original, sem movimentar novamente. Uma trava transacional no PostgreSQL serializa repetições, e a resposta é gravada junto com o lançamento. O mesmo identificador com dados diferentes é recusado.
- **Limites**: centavos em `int` limitam o saldo a cerca de R$ 21 milhões, e o extrato cresce sem limite e sem paginação.
