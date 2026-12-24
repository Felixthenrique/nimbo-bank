package com.nimbo.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/**
 * Limites por cliente com valores pequenos (só neste contexto): cadastros por janela e erros de
 * login somados entre e-mails diferentes, para quem testa muitos e-mails de uma vez.
 */
@SpringBootTest(properties = {
        "nimbo.auth.max-registrations-per-client=3",
        "nimbo.auth.max-failed-logins-per-client=6"})
class AuthLimitsTest {

    @Autowired
    WebApplicationContext context;

    @Test
    void registrationsAndFailedLoginsArePerClientLimited() throws Exception {
        MockMvc mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        TestUsers.Owner owner = TestUsers.register(mvc);

        // Seis erros com e-mails diferentes (nenhum passa do limite por e-mail) esgotam o limite do cliente.
        for (int i = 0; i < 6; i++) {
            assertThat(login(mvc, TestUsers.freshEmail("varredura"), "senha-errada-1").getStatus()).isEqualTo(401);
        }
        MockHttpServletResponse blocked = login(mvc, owner.email(), TestUsers.PASSWORD);
        assertThat(blocked.getStatus()).isEqualTo(429);
        assertThat(blocked.getContentAsString()).contains("LOGIN_THROTTLED");
        assertThat(blocked.getHeader("Retry-After")).isNotBlank();

        // Cadastro: três por janela (o primeiro foi o do owner); o quarto é recusado sem criar nada.
        TestUsers.register(mvc);
        TestUsers.register(mvc);
        MockHttpSession session = new MockHttpSession();
        TestUsers.Csrf csrf = TestUsers.csrf(mvc, session);
        MockHttpServletResponse fourth = mvc.perform(post("/auth/register").session(session)
                .header(csrf.header(), csrf.token()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\": \"" + TestUsers.freshEmail("quarto") + "\", \"holderName\": \"Lia Cirro\", "
                        + "\"password\": \"" + TestUsers.PASSWORD + "\", \"passwordConfirmation\": \""
                        + TestUsers.PASSWORD + "\"}")).andReturn().getResponse();
        assertThat(fourth.getStatus()).isEqualTo(429);
        assertThat(fourth.getContentAsString()).contains("REGISTRATION_THROTTLED");
        assertThat(fourth.getHeader("Retry-After")).isNotBlank();
    }

    private static MockHttpServletResponse login(MockMvc mvc, String email, String password) throws Exception {
        MockHttpSession session = new MockHttpSession();
        TestUsers.Csrf csrf = TestUsers.csrf(mvc, session);
        return mvc.perform(post("/auth/login").session(session).header(csrf.header(), csrf.token())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\": \"" + email + "\", \"password\": \"" + password + "\"}")).andReturn().getResponse();
    }
}
