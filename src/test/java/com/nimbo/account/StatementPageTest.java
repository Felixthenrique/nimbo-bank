package com.nimbo.account;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nimbo.auth.TestUsers;
import com.nimbo.pix.PixKeyType;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@SpringBootTest
class StatementPageTest {
    @Autowired WebApplicationContext context;
    @Autowired AccountService accounts;
    @Autowired ObjectMapper json;
    MockMvc mvc;
    TestUsers.Owner owner;
    TestUsers.Owner other;

    @BeforeEach
    void setup() throws Exception {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        owner = TestUsers.register(mvc);
        other = TestUsers.register(mvc, TestUsers.freshEmail("page"), "Íris Cúmulo");
    }

    private MockHttpServletRequestBuilder page() {
        return get("/accounts/{id}/statement/page", owner.accountId()).with(owner.auth());
    }

    private JsonNode read(MockHttpServletRequestBuilder request) throws Exception {
        return json.readTree(
                mvc.perform(request)
                        .andExpect(status().isOk())
                        .andReturn()
                        .getResponse()
                        .getContentAsString());
    }

    @Test
    void keysetKeepsPagesBoundedAndStableAfterNewMovement() throws Exception {
        List<UUID> ids = new ArrayList<>();
        for (int i = 0; i < 120; i++)
            ids.add(accounts.deposit(owner.accountId(), 100).transactionId());
        accounts.deposit(other.accountId(), 5);
        JsonNode home = read(page().param("limit", "4"));
        assertThat(home.path("transactions").size()).isEqualTo(4);
        assertThat(home.path("balanceCents").asInt()).isEqualTo(12000);
        assertThat(home.at("/transactions/0/transactionId").asText())
                .isEqualTo(ids.get(116).toString());
        JsonNode first = read(page());
        assertThat(first.path("transactions").size()).isEqualTo(50);
        assertThat(first.at("/transactions/0/transactionId").asText())
                .isEqualTo(ids.get(70).toString());
        accounts.deposit(owner.accountId(), 100);
        JsonNode second = read(page().param("before", first.path("nextCursor").asText()));
        JsonNode third = read(page().param("before", second.path("nextCursor").asText()));
        assertThat(second.path("transactions").size()).isEqualTo(50);
        assertThat(third.path("transactions").size()).isEqualTo(20);
        assertThat(third.path("nextCursor").isNull()).isTrue();
        List<UUID> actual = new ArrayList<>();
        for (JsonNode p : List.of(third, second, first)) {
            p.path("transactions")
                    .forEach(t -> actual.add(UUID.fromString(t.path("transactionId").asText())));
        }
        assertThat(actual).containsExactlyElementsOf(ids);
        assertThat(second.path("balanceCents").asInt()).isEqualTo(12100);
    }

    @Test
    void filtersEntireLedgerBeforePaginationAndProtectAccountBoundaries() throws Exception {
        accounts.deposit(owner.accountId(), 5000);
        Instant before = Instant.now().minusSeconds(5);
        Transaction lunch =
                accounts.transfer(
                        owner.accountId(),
                        other.accountId(),
                        1000,
                        new TransferNote(PixKeyType.CPF, "12345678909", "Almoço de sexta"));
        for (int i = 0; i < 55; i++) accounts.deposit(owner.accountId(), 100);
        JsonNode result =
                read(
                        page().param("q", "IRIS almoco 123.456.789-09")
                                .param("limit", "4")
                                .param("from", before.toString())
                                .param("until", Instant.now().plusSeconds(5).toString()));
        assertThat(result.path("transactions").size()).isEqualTo(1);
        assertThat(result.at("/transactions/0/transactionId").asText())
                .isEqualTo(lunch.transactionId().toString());
        assertThat(result.at("/transactions/0/counterpartyAccountId").isNull()).isTrue();
        assertThat(read(page().param("q", "pix enviado")).path("transactions").size()).isEqualTo(1);
        assertThat(read(page().param("q", "%")).path("transactions").isEmpty()).isTrue();

        UUID foreign = accounts.deposit(other.accountId(), 100).transactionId();
        assertThat(read(page().param("before", foreign.toString())).path("transactions").isEmpty())
                .isTrue();
        mvc.perform(get("/accounts/{id}/statement/page", other.accountId()).with(owner.auth()))
                .andExpect(status().isForbidden());
        mvc.perform(page().param("limit", "101")).andExpect(status().isBadRequest());
        mvc.perform(page().param("limit", "0")).andExpect(status().isBadRequest());
        mvc.perform(
                        page().param("from", "2027-01-02T00:00:00Z")
                                .param("until", "2027-01-01T00:00:00Z"))
                .andExpect(status().isBadRequest());
    }
}
