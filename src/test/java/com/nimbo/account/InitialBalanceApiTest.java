package com.nimbo.account;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.nimbo.LiveApi;
import com.nimbo.auth.TestUsers;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.UUID;

@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "nimbo.simulation.test-fixtures=false")
class InitialBalanceApiTest {
    @LocalServerPort int port;
    @Autowired JdbcTemplate jdbc;

    @Test
    void registrationCreatesOneInitialCreditAndNeverAllowsManualCredit() {
        LiveApi api = new LiveApi(port);
        for (int i = 0; i < 6; i++) {
            String email = TestUsers.freshEmail("saldo-inicial");
            UUID account = api.register(email, TestUsers.PASSWORD).accountId();
            String path = "/accounts/" + account;
            JsonNode statement = LiveApi.json(LiveApi.expect(200, api.get(path + "/statement")));
            int cents = statement.get("balanceCents").asInt();
            assertThat(cents).isBetween(50_000, 3_000_000);
            JsonNode entries = statement.get("transactions");
            assertThat(entries.size()).isEqualTo(1);
            assertThat(entries.get(0).get("type").asText()).isEqualTo("INITIAL_BALANCE");
            assertThat(entries.get(0).get("amountCents").asInt()).isEqualTo(cents);
            assertThat(entries.get(0).get("balanceAfterCents").asInt()).isEqualTo(cents);
            assertThat(
                            jdbc.queryForObject(
                                    "select count(*) from ledger_entries where account_id=? and"
                                        + " type='INITIAL_BALANCE'",
                                    Long.class,
                                    account))
                    .isEqualTo(1L);

            LiveApi.expect(422, api.post(path + "/deposits", "{\"amountCents\":100000}"));
            api.login(email, TestUsers.PASSWORD);
            assertThat(LiveApi.json(LiveApi.expect(200, api.get(path + "/statement"))))
                    .isEqualTo(statement);
        }
    }

    @Test
    void testFixturesCannotBeEnabledOnTheDemonstrationDatabase() {
        org.assertj.core.api.Assertions.assertThatThrownBy(
                        () -> new SimulationFunds(true, "jdbc:postgresql://127.0.0.1:55433/nimbo"))
                .isInstanceOf(IllegalStateException.class);
    }
}
