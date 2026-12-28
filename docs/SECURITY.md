# Revisão de segurança do Nimbo (24/12/2026)

Escopo: simulador local, exclusivamente com contas fictícias. Esta revisão combina leitura do código, testes adversariais automatizados, teste real pelo proxy e navegador e consulta às bases de avisos de dependências. Não é um pentest formal, certificação ou garantia de segurança para produção.

## Controles conferidos

| Área | Verificação |
|---|---|
| Cadastro e senha | Cadastro atômico, e-mail fictício único, BCrypt com salt e custo 12, sem senha em texto no banco. |
| Sessão | Cookie HttpOnly e SameSite=Strict, rotação no login, expiração, saída confirmada pelo servidor. |
| Autorização | Rotas permitidas explicitamente. Sem login: 401. Conta alheia: 403, inclusive extrato, Pix, PIN e WebAuthn. A transferência antiga confere a conta de origem. |
| CSRF | Token obrigatório em cabeçalho nas mutações; não se aceita token em URL. |
| Tentativas | Reserva atômica de tentativas impede corrida de senhas em paralelo. PIN tem contador e bloqueio persistidos. |
| Movimentações | Tokens de confirmação de uso único, presos à sessão e aos dados da operação; desafios WebAuthn não atravessam sessões. |
| Consistência | Débito, crédito e lançamentos na mesma transação PostgreSQL; travas ordenadas e testes de rollback/concorrência. |
| Cliente | Saldo anterior não aparece após trocar de conta; login só é liberado após a saída ser confirmada; saída sem resposta pede nova tentativa. |

Testes de regressão: `AuthApiTest`, `AuthSessionHttpTest`, `AuthHardeningTest`, `AuthLimitsTest`, `CredentialsAndThrottleUnitTest`, testes de token/PIN/WebAuthn e de concorrência existentes. Testamos duas contas pelo Chrome em viewport mobile, volta após logout e rejeição de acessos cruzados. Reiniciar o processo encerra a sessão anterior e preserva senha, saldo, chave e PIN. A biometria física não foi testada; os testes WebAuthn usam autenticador de software.

## Dependências

`npm audit --omit=dev` não encontrou avisos nas dependências de execução do frontend. Uma consulta à [OSV](https://osv.dev/) de 79 coordenadas Maven de execução passou de 34 para 9 correspondências de versões após atualizar Jackson, Tomcat, PostgreSQL JDBC, HttpComponents e Log4j API. Os avisos restantes pertencem à família Spring. Uma correspondência de versão não é prova de que o código vulnerável seja acessível neste app:

| Aviso oficial | Condição analisada no Nimbo |
|---|---|
| [CVE-2026-59414](https://spring.io/security/cve-2026-59414/) | Não usa `EndpointRequest` ou `PathRequest`. |
| [CVE-2026-59273](https://spring.io/security/cve-2026-59273/) | Não usa `ELRequestMatcher` com entrada do usuário. |
| [CVE-2026-59276](https://spring.io/security/cve-2026-59276/) | Não usa Digest, serviços de tokens citados, Password4j ou servidor OAuth2; usa BCrypt e sessão. |
| [CVE-2026-59282](https://spring.io/security/cve-2026-59282/) | Não expõe binding de caminhos aninhados em listas que se autoexpandem; a API usa JSON e tipos simples. |
| [CVE-2026-47889](https://spring.io/security/cve-2026-47889/) | Não usa WebFlux em Jetty; usa Tomcat. |
| [CVE-2026-59281](https://spring.io/security/cve-2026-59281/) | Não usa `EscapedErrors` para renderizar campos em HTML. |
| [CVE-2026-59313](https://spring.io/security/cve-2026-59313/) | Não usa SSE via API funcional MVC. |
| [CVE-2026-47890](https://spring.io/security/cve-2026-47890/) | Não envia fragmentos de view por SSE. |
| [CVE-2026-47884](https://spring.io/security/cve-2026-47884/) | Não usa `XsltView` ou resolução dinâmica de view XSLT. |

As correções públicas desses alertas exigem versões mais novas da família Spring; algumas correções de backport têm acesso empresarial. Planejar atualização para Spring Boot suportado antes de exposição pública e repetir os testes e a consulta de avisos. A revisão não substitui atualização de dependências. A busca por segredos conferiu os arquivos alterados contra as credenciais locais e padrões de chaves privadas; não houve correspondências.

## O que ainda falta para produção

- HTTPS obrigatório; o cookie Secure está desligado para o HTTP local. Não expor o simulador fora de loopback.
- Autenticação multifator real no login, recuperação e troca segura de senha, verificação de identidade e e-mail. PIN e WebAuthn confirmam movimentações, não substituem esses fluxos.
- Limites de requisições distribuídos e persistidos; o contador de login atual é por endereço/e-mail e reinicia com o servidor.
- Auditoria, monitoramento, gestão de segredos e backups. Revisão externa antes de qualquer dado ou dinheiro real.

Atualização de 28/12/2026: a idempotência de movimentações foi implementada e validada com testes de repetição, concorrência, recuperação após perda de resposta e reinício. A revisão de dependências acima corresponde à data original do documento.
