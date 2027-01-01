package com.nimbo.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nimbo.security.MutableClock;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.time.Duration;
import java.util.UUID;

@SpringBootTest(properties = "nimbo.simulation.test-fixtures=false")
@Import(GuestAccountApiTest.ClockConfig.class)
class GuestAccountApiTest {
    @TestConfiguration
    static class ClockConfig {
        @Bean
        @Primary
        MutableClock guestClock() {
            return new MutableClock();
        }
    }

    private static final ObjectMapper JSON = new ObjectMapper();
    @Autowired MutableClock clock;
    @Autowired WebApplicationContext context;
    @Autowired JdbcTemplate jdbc;

    record Guest(UUID id, String email, MockHttpSession session, TestUsers.Csrf csrf) {
        String path(String suffix) {
            return "/accounts/" + id + suffix;
        }
    }

    Guest create(MockMvc mvc) throws Exception {
        MockHttpSession session = new MockHttpSession();
        var csrf = TestUsers.csrf(mvc, session);
        String before = session.getId();
        var result =
                mvc.perform(
                                post("/auth/guest")
                                        .session(session)
                                        .with(
                                                r -> {
                                                    r.setRequestedSessionId(before);
                                                    r.setRequestedSessionIdFromCookie(true);
                                                    r.setRequestedSessionIdValid(true);
                                                    return r;
                                                })
                                        .header(csrf.header(), csrf.token()))
                        .andExpect(status().isCreated())
                        .andReturn();
        JsonNode body = JSON.readTree(result.getResponse().getContentAsString());
        assertThat(session.getId()).isNotEqualTo(before);
        assertThat(java.time.Instant.parse(body.get("guestExpiresAt").asText()))
                .isEqualTo(clock.instant().plus(Duration.ofMinutes(30)));
        assertThat(body.has("password")).isFalse();
        UUID account = UUID.fromString(body.get("accountId").asText());
        assertThat(
                        jdbc.queryForObject(
                                "select count(*) from user_logins where account_id=?",
                                Integer.class,
                                account))
                .isZero();
        return new Guest(
                account, body.get("email").asText(), session, TestUsers.csrf(mvc, session));
    }

    @Test
    void guestIsIndividualExpiresAbsolutelyAndCanUseItsOwnDemoRecipient() throws Exception {
        MockMvc mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        mvc.perform(post("/auth/guest")).andExpect(status().isForbidden());
        Guest a = create(mvc), b = create(mvc);
        assertThat(a.id()).isNotEqualTo(b.id());
        mvc.perform(
                        post("/auth/guest")
                                .session(a.session())
                                .header(a.csrf().header(), a.csrf().token()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.accountId").value(a.id().toString()));
        TestUsers.Owner regular = TestUsers.register(mvc);
        mvc.perform(get(b.path("/statement/page")).session(a.session()))
                .andExpect(status().isForbidden());
        mvc.perform(get(a.path("/credit")).session(a.session())).andExpect(status().isOk());
        mvc.perform(
                        post("/auth/guest")
                                .session(regular.session())
                                .header(regular.csrfHeader(), regular.csrfToken()))
                .andExpect(status().isConflict());

        // A guest cannot permanently reserve identifiers that another account might use.
        mvc.perform(
                        post(a.path("/pix-keys"))
                                .session(a.session())
                                .header(a.csrf().header(), a.csrf().token())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"type\":\"EMAIL\",\"key\":\"reserved@nimbo.test\"}"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("TEMPORARY_DEMO_RANDOM_KEY_ONLY"));
        mvc.perform(
                        post(a.path("/pix-keys/random"))
                                .session(a.session())
                                .header(a.csrf().header(), a.csrf().token()))
                .andExpect(status().isCreated());

        // A temporary recipient is tagged with its creator's demo ID, never shared with other
        // visitors.
        String created =
                mvc.perform(
                                post("/pix/demo-recipients")
                                        .session(a.session())
                                        .header(a.csrf().header(), a.csrf().token()))
                        .andExpect(status().isCreated())
                        .andReturn()
                        .getResponse()
                        .getContentAsString();
        JsonNode key = JSON.readTree(created).path("keys").get(1);
        String value = key.path("value").asText();
        String keyId = key.path("keyId").asText();
        mvc.perform(
                        get(a.path("/pix/recipient"))
                                .param("key", value)
                                .param("type", "RANDOM")
                                .session(a.session()))
                .andExpect(status().isOk());
        mvc.perform(
                        get(b.path("/pix/recipient"))
                                .param("key", value)
                                .param("type", "RANDOM")
                                .session(b.session()))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("TEMPORARY_DEMO_ISOLATION"));
        mvc.perform(
                        get("/accounts/" + regular.accountId() + "/pix/recipient")
                                .param("key", value)
                                .param("type", "RANDOM")
                                .with(regular.auth()))
                .andExpect(status().isUnprocessableEntity());

        String destination =
                "{\"key\":\""
                        + value
                        + "\",\"keyType\":\"RANDOM\",\"keyId\":\""
                        + keyId
                        + "\",\"amountCents\":100,\"description\":\"Demo\"}";
        mvc.perform(
                        post(a.path("/security/pin"))
                                .session(a.session())
                                .header(a.csrf().header(), a.csrf().token())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"pin\":\"246810\",\"pinConfirmation\":\"246810\"}"))
                .andExpect(status().isCreated());
        String auth =
                mvc.perform(
                                post(a.path("/security/authorizations"))
                                        .session(a.session())
                                        .header(a.csrf().header(), a.csrf().token())
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                "{\"pin\":\"246810\",\"operation\":{\"type\":\"PIX\","
                                                        + destination.substring(1)
                                                        + "}"))
                        .andExpect(status().isCreated())
                        .andReturn()
                        .getResponse()
                        .getContentAsString();
        String token = JSON.readTree(auth).get("token").asText();
        mvc.perform(
                        post(a.path("/pix/transfers"))
                                .session(a.session())
                                .header(a.csrf().header(), a.csrf().token())
                                .header("X-Nimbo-Authorization", token)
                                .header("Idempotency-Key", UUID.randomUUID().toString())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(destination))
                .andExpect(status().isOk());
        var reserveAuth =
                mvc.perform(
                                post(a.path("/security/authorizations"))
                                        .session(a.session())
                                        .header(a.csrf().header(), a.csrf().token())
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                "{\"pin\":\"246810\",\"operation\":{\"type\":\"RESERVE_SAVE\",\"amountCents\":100}}"))
                        .andExpect(status().isCreated())
                        .andReturn()
                        .getResponse()
                        .getContentAsString();
        mvc.perform(
                        post(a.path("/reserve/saves"))
                                .session(a.session())
                                .header(a.csrf().header(), a.csrf().token())
                                .header(
                                        "X-Nimbo-Authorization",
                                        JSON.readTree(reserveAuth).path("token").asText())
                                .header("Idempotency-Key", UUID.randomUUID().toString())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"amountCents\":100}"))
                .andExpect(status().isOk());
        mvc.perform(get(a.path("/reserve")).session(a.session()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.reservedCents").value(100));
        mvc.perform(get(a.path("/reserve")).session(b.session())).andExpect(status().isForbidden());
        MockHttpSession anon = new MockHttpSession();
        var csrf = TestUsers.csrf(mvc, anon);
        mvc.perform(
                        post("/auth/login")
                                .session(anon)
                                .header(csrf.header(), csrf.token())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        "{\"email\":\""
                                                + a.email()
                                                + "\",\"password\":\"FakePassword42!\"}"))
                .andExpect(status().isUnauthorized());

        clock.advance(Duration.ofMinutes(29));
        mvc.perform(get("/auth/me").session(a.session())).andExpect(status().isOk());
        clock.advance(Duration.ofMinutes(1));
        mvc.perform(get(a.path("/reserve")).session(a.session()))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("GUEST_SESSION_EXPIRED"));
        assertThat(a.session().isInvalid()).isTrue();
        mvc.perform(get("/auth/me").session(regular.session())).andExpect(status().isOk());
        mvc.perform(get("/auth/csrf").session(b.session())).andExpect(status().isOk());
        assertThat(b.session().isInvalid()).isTrue();
    }
}
