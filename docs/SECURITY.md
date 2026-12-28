# Segurança do Nimbo

O Nimbo é um simulador bancário local, com contas e valores fictícios. A aplicação não processa dinheiro real e não deve ser exposta publicamente como um banco.

## Controles implementados

- Autenticação com Spring Security, senhas protegidas por BCrypt, sessões com cookies HttpOnly e SameSite=Strict.
- Autorização por conta e proteção CSRF nas operações de escrita.
- Confirmação de movimentações por PIN e integração WebAuthn; autorizações de uso único vinculadas à operação.
- Transações PostgreSQL atômicas, travas ordenadas e proteção contra duplicidade com chaves de idempotência.
- Migrações Flyway, validação de entradas e limites de tentativas de autenticação.

## Verificação

Os testes automatizados incluem autenticação e autorização, isolamento de contas, concorrência, rollback, idempotência e integração real com PostgreSQL. O GitHub Actions executa essas verificações a cada alteração.

O acompanhamento de avisos de dependências e a revisão de segurança fazem parte da manutenção do projeto. Os resultados não constituem uma certificação ou garantia de segurança para uso em produção. Qualquer implantação pública exige uma nova avaliação técnica e de segurança.
