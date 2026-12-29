# Sistema visual do Nimbo

Referência para toda nova tela: mockups aprovados em 28/12/2026 (Home, Pix, Extrato, Login, Cadastro, PIN, Sucesso, Comprovante, Receber Pix).

- **Identidade:** azul-noite `#26364A`, névoa `#EDF5FA`, azul-nuvem `#D6E8F3`, azul mais profundo `#B9D9EB`; verde `#226049` para créditos/sucesso, vermelho `#9B3434` para erros. Sem amarelo ou laranja.
- **Superfícies:** fundo frio azul-claro; cards brancos com borda discreta e raio de 18px; gradiente azul com silhueta da nuvem no saldo. Reutilizar `BalanceCard`, `TopBar`, `BottomNav` e as classes de formulário/botão existentes.
- **Navegação:** 4 destinos principais fixos. Ação principal em posição fácil de encontrar (no Pix, antes dos atalhos). Fluxos de pagamento sem navegação concorrente. Mobile-first com área segura do dispositivo, testar larguras 320–440px.
- **Hierarquia:** títulos curtos, texto essencial, valores tabulares grandes, ícones coerentes. UUIDs e códigos técnicos apenas nos detalhes/perfil; CTA primário azul-noite, secundário azul-claro, sem ações falsas para recursos futuros.
- **Mascote:** logo sem rosto; mascote com corpo azul em degradê, rosto neutro durante espera, três tracinhos de alegria no sucesso, expressão triste e lágrima no erro. Movimento breve e respeitar preferência por movimento reduzido.
- **Privacidade:** o botão oculta somente o saldo da conta na Home e no extrato. Valores das movimentações continuam visíveis; não mostrar saldo após cada lançamento nem no hub Pix. O saldo aparece no fluxo de transferência, quando necessário. Não esconder apenas por CSS.
- **PIN:** seis células que representam um único input mascarado e acessível; validação e biometria existentes não mudam.
- **Simulação:** aviso breve e verdadeiro, sem confundir fluxo fictício com serviço financeiro real.
- **Acessibilidade:** contraste adequado, foco visível, alvos de toque confortáveis, rótulos acessíveis e feedback de erro. Testar fluxo real e estados sem saldo, com saldo, oculto, carregando e erro.

- **Saldo de abertura:** cada cadastro real do simulador inicia com um valor aleatório entre R$ 500 e R$ 30.000, registrado como saldo inicial. Não oferecer créditos manuais no app. Contas existentes permanecem intactas.
- **Crédito e empréstimos futuros:** o saldo inicial é uma referência histórica, não uma aprovação automática. Considerar também o saldo atual e a capacidade de pagamento fictícia; não confundir com uma avaliação de crédito real.
