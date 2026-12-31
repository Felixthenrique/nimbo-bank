# Segurança do Nimbo

O Nimbo é um simulador bancário educacional, com contas e valores fictícios. A aplicação não processa dinheiro real. Uma demonstração pública deve ser identificada como simulador educacional, sem dados reais e sem acesso aos recursos internos do servidor.

## Controles implementados

- Autenticação com Spring Security, senhas protegidas por BCrypt, sessões com cookies HttpOnly e SameSite=Strict.
- Autorização por conta e proteção CSRF nas operações de escrita.
- Confirmação de movimentações por PIN e integração WebAuthn; autorizações de uso único vinculadas à operação.
- Transações PostgreSQL atômicas, travas ordenadas e proteção contra duplicidade com chaves de idempotência.
- Migrações Flyway, validação de entradas e limites de tentativas de autenticação.
- O modo de demonstração pública exige cookies Secure, HttpOnly e SameSite=Strict, restritos ao domínio, custos de hash apropriados e origem HTTPS exata para WebAuthn. Fixtures de teste são proibidas nesse modo.
- Cotas persistentes e transacionais para cadastros e destinatários fictícios, com limites diários e totais. Requisições concorrentes não ultrapassam a capacidade; os contadores sobrevivem a reinícios. Extratos da demonstração pública são paginados.
- O acesso temporário cria uma conta sem senha de login, com prazo absoluto de 30 minutos, cotas de cadastro compartilhadas e transferências restritas aos destinatários fictícios criados no próprio grupo. Só permite criar chaves aleatórias; os registros fictícios são retidos para integridade contábil e não podem ser reabertos após a expiração.
- O cadastro instrui a usar somente nome fictício e senha exclusiva para a demonstração; chaves Pix também devem ser fictícias.

## Verificação

Os testes automatizados incluem autenticação e autorização, isolamento de contas, concorrência, rollback, idempotência e integração real com PostgreSQL. O GitHub Actions executa essas verificações a cada alteração.

O acompanhamento de avisos de dependências e a revisão de segurança fazem parte da manutenção do projeto. Os resultados não constituem uma certificação ou garantia de segurança para uso em produção. Qualquer implantação pública exige avaliação técnica e de segurança, validação do proxy HTTPS e limites, atualização de dependências, autorização de publicação e monitoramento. Uma auditoria automatizada não garante ausência de vulnerabilidades.
