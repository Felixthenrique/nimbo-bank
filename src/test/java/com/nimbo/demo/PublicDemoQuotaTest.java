package com.nimbo.demo;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nimbo.auth.TestUsers;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;

@SpringBootTest(
        properties = {
            "nimbo.demo.public-mode=true",
            "server.servlet.session.cookie.secure=true",
            "nimbo.simulation.test-fixtures=false",
            "nimbo.auth.bcrypt-strength=12",
            "nimbo.security.pin-iterations=600000",
            "nimbo.security.webauthn.rp-id=nimbo.example.test",
            "nimbo.security.webauthn.origins=https://nimbo.example.test",
            "nimbo.demo.registrations-per-day=3",
            "nimbo.demo.total-registrations=5",
            "nimbo.demo.recipients-per-day=3",
            "nimbo.demo.recipients-per-account=2",
            "nimbo.demo.total-recipients=5"
        })
class PublicDemoQuotaTest {
    // Unique namespace keeps all persisted test records intact and makes reruns independent.
    private static final String NAMESPACE =
            "qa" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);

    @DynamicPropertySource
    static void quotaNamespace(DynamicPropertyRegistry registry) {
        registry.add("nimbo.demo.quota-namespace", () -> NAMESPACE);
    }

    @Autowired WebApplicationContext context;
    @Autowired JdbcTemplate jdbc;

    @Test
    void limitsAccountCreationAndConcurrentRecipientCreationWithoutBreakingNormalFlows()
            throws Exception {
        MockMvc mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        MockHttpSession anonymous = new MockHttpSession();
        TestUsers.csrf(mvc, anonymous);
        assertThat(anonymous.getMaxInactiveInterval()).isEqualTo(300);
        TestUsers.Owner first = TestUsers.register(mvc);
        assertThat(first.session().getMaxInactiveInterval()).isEqualTo(1800);
        TestUsers.Owner second = TestUsers.register(mvc);
        TestUsers.Owner third = TestUsers.register(mvc);

        MockHttpSession session = new MockHttpSession();
        TestUsers.Csrf csrf = TestUsers.csrf(mvc, session);
        String payload =
                "{\"email\":\""
                        + TestUsers.freshEmail("limit")
                        + "\",\"holderName\":\"Lia Cirro\","
                        + "\"password\":\""
                        + TestUsers.PASSWORD
                        + "\",\"passwordConfirmation\":\""
                        + TestUsers.PASSWORD
                        + "\"}";
        mvc.perform(
                        post("/auth/register")
                                .session(session)
                                .header(csrf.header(), csrf.token())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(payload))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.code").value("DEMO_CAPACITY_REACHED"));

        // Starting a guest session cannot bypass the same registration capacity.
        mvc.perform(post("/auth/guest").session(session).header(csrf.header(), csrf.token()))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.code").value("DEMO_CAPACITY_REACHED"));

        // Six concurrent authenticated requests from the same account: exactly two may allocate
        // recipients.
        List<Callable<Integer>> requests = new ArrayList<>();
        for (int i = 0; i < 6; i++)
            requests.add(
                    () ->
                            mvc.perform(post("/pix/demo-recipients").with(first.auth()))
                                    .andReturn()
                                    .getResponse()
                                    .getStatus());
        List<Integer> statuses = new ArrayList<>();
        try (var executor = Executors.newFixedThreadPool(6)) {
            for (var result : executor.invokeAll(requests)) statuses.add(result.get());
        }
        assertThat(statuses).containsExactlyInAnyOrder(201, 201, 429, 429, 429, 429);
        mvc.perform(post("/pix/demo-recipients").with(second.auth()))
                .andExpect(status().isCreated());
        mvc.perform(post("/pix/demo-recipients").with(third.auth()))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.code").value("DEMO_RECIPIENT_LIMIT_REACHED"));
        // Rejected requests rolled back all earlier counter reservations.
        assertThat(
                        jdbc.queryForObject(
                                "select used_count from public_demo_quota where scope=? and"
                                    + " bucket=date '1970-01-01'",
                                Integer.class,
                                NAMESPACE + ":recipient"))
                .isEqualTo(3);
        assertThat(
                        jdbc.queryForObject(
                                "select used_count from public_demo_quota where scope=? and"
                                    + " bucket=date '1970-01-01'",
                                Integer.class,
                                NAMESPACE + ":registration"))
                .isEqualTo(3);
        mvc.perform(get("/accounts/{id}/statement", first.accountId()).with(first.auth()))
                .andExpect(status().isGone());
        mvc.perform(get("/accounts/{id}/statement/page", first.accountId()).with(first.auth()))
                .andExpect(status().isOk());
        mvc.perform(get("/accounts/{id}/statement/page", second.accountId()).with(first.auth()))
                .andExpect(status().isForbidden());
    }
}
