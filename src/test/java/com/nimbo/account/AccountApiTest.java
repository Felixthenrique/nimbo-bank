package com.nimbo.account;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.nimbo.auth.TestUsers;
import com.nimbo.security.TestAuth;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.web.context.WebApplicationContext;

import java.util.UUID;

// Exercises routes, JSON parsing, and API error responses.
// Each request uses the real login session of the account owner (TestUsers.routedMvc).
// An unknown account returns 403, just like another person's account; the API does not reveal
// account existence.
@SpringBootTest
class AccountApiTest {

    @Autowired WebApplicationContext context;

    MockMvc mvc;

    @BeforeEach
    void setUp() throws Exception {
        mvc = TestUsers.routedMvc(context);
    }

    // Verify response formats of the original endpoints.

    @Test
    void createsAccount() throws Exception {
        // Accounts are created during registration, together with login; the legacy unauthenticated
        // route creates nothing.
        TestUsers.Owner owner = TestUsers.register(mvc);
        assertThat(owner.accountId().toString()).matches("[0-9a-f-]{36}");
        mvc.perform(post("/accounts"))
                .andExpect(status().isGone())
                .andExpect(jsonPath("$.code").value("ACCOUNT_CREATION_MOVED"));

        mvc.perform(get("/accounts/{id}", owner.accountId()))
                .andExpect(status().isOk())
                .andExpect(content().string("0"));
    }

    @Test
    void getBalanceUnknownAccount() throws Exception {
        UUID unknown = UUID.randomUUID();
        mvc.perform(get("/accounts/{id}", unknown))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"))
                .andExpect(content().string(not(containsString(unknown.toString()))));
    }

    @Test
    void getBalanceInvalidId() throws Exception {
        mvc.perform(get("/accounts/not-a-uuid"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
    }

    // Deposits and withdrawals.

    @Test
    void depositThenWithdraw() throws Exception {
        UUID id = createAccount();

        postJson("/accounts/" + id + "/deposits", "{\"amountCents\": 10000}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.type").value("DEPOSIT"))
                .andExpect(jsonPath("$.amountCents").value(10000))
                .andExpect(jsonPath("$.balanceAfterCents").value(10000))
                .andExpect(jsonPath("$.transactionId").isString())
                .andExpect(jsonPath("$.timestamp").isString());

        postJson("/accounts/" + id + "/withdrawals", "{\"amountCents\": 2500}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.type").value("WITHDRAWAL"))
                .andExpect(jsonPath("$.balanceAfterCents").value(7500));

        assertBalance(id, 7500);
    }

    @Test
    void withdrawRejectsInsufficientFunds() throws Exception {
        UUID id = createAccountWith(1000);

        postJson("/accounts/" + id + "/withdrawals", "{\"amountCents\": 1001}")
                .andExpect(status().isUnprocessableEntity())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("INSUFFICIENT_FUNDS"))
                .andExpect(jsonPath("$.detail", containsString("Insufficient funds")));

        assertBalance(id, 1000);
        mvc.perform(get("/accounts/{id}/statement", id))
                .andExpect(jsonPath("$.transactions", hasSize(1)));
    }

    @Test
    void depositUnknownAccount() throws Exception {
        UUID unknown = UUID.randomUUID();
        postJson("/accounts/" + unknown + "/deposits", "{\"amountCents\": 100}")
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"))
                .andExpect(content().string(not(containsString(unknown.toString()))));
    }

    @Test
    void withdrawUnknownAccount() throws Exception {
        postJson("/accounts/" + UUID.randomUUID() + "/withdrawals", "{\"amountCents\": 100}")
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "{\"amountCents\": 0}",
                "{\"amountCents\": -100}",
                "{\"amountCents\": null}",
                "{}"
            })
    void rejectsInvalidAmount(String body) throws Exception {
        UUID id = createAccountWith(1000);

        postJson("/accounts/" + id + "/deposits", body)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_AMOUNT"));
        postJson("/accounts/" + id + "/withdrawals", body)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_AMOUNT"));

        assertBalance(id, 1000);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "{\"amountCents\": 10.5}", // Fractional cents must not be truncated.
                "{\"amountCents\": \"100\"}", // A string must not be coerced into a number.
                "{\"amountCents\": 2147483648}", // Value exceeds the int range.
                "{\"amountCents\": 99999999999999999999}",
                "{\"amountCents\": true}",
                "not json",
                ""
            })
    void rejectsMalformedBody(String body) throws Exception {
        UUID id = createAccountWith(1000);

        postJson("/accounts/" + id + "/deposits", body)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MALFORMED_REQUEST"));

        assertBalance(id, 1000);
    }

    @Test
    void depositRejectsOverflow() throws Exception {
        UUID id = createAccountWith(Integer.MAX_VALUE);

        postJson("/accounts/" + id + "/deposits", "{\"amountCents\": 1}")
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("BALANCE_LIMIT_EXCEEDED"));

        assertBalance(id, Integer.MAX_VALUE);
    }

    @Test
    void rejectsNonJsonBody() throws Exception {
        UUID id = createAccount();
        mvc.perform(
                        post("/accounts/{id}/deposits", id)
                                .contentType(MediaType.TEXT_PLAIN)
                                .content("100"))
                .andExpect(status().isUnsupportedMediaType());
        assertBalance(id, 0);
    }

    // Transfers.

    @Test
    void transferMovesMoney() throws Exception {
        UUID alice = createAccountWith(10_000);
        UUID bob = createAccount();

        postJson("/transfers", transfer(alice, bob, "3000"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.type").value("TRANSFER_OUT"))
                .andExpect(jsonPath("$.amountCents").value(3000))
                .andExpect(jsonPath("$.balanceAfterCents").value(7000))
                .andExpect(jsonPath("$.counterpartyAccountId").value(bob.toString()));

        assertBalance(alice, 7000);
        assertBalance(bob, 3000);
    }

    @Test
    void transferRejectsInsufficientFunds() throws Exception {
        UUID alice = createAccountWith(1000);
        UUID bob = createAccount();

        postJson("/transfers", transfer(alice, bob, "1001"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("INSUFFICIENT_FUNDS"));

        assertBalance(alice, 1000);
        assertBalance(bob, 0);
        mvc.perform(get("/accounts/{id}/statement", bob))
                .andExpect(jsonPath("$.transactions", hasSize(0)));
    }

    @Test
    void transferRejectsSameAccount() throws Exception {
        UUID alice = createAccountWith(1000);

        postJson("/transfers", transfer(alice, alice, "100"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("SELF_TRANSFER"));

        assertBalance(alice, 1000);
    }

    @Test
    void transferUnknownDestination() throws Exception {
        UUID alice = createAccountWith(1000);

        postJson("/transfers", transfer(alice, UUID.randomUUID(), "100"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("ACCOUNT_NOT_FOUND"));

        // Verify that a rejected transfer did not debit the account.
        assertBalance(alice, 1000);
        mvc.perform(get("/accounts/{id}/statement", alice))
                .andExpect(jsonPath("$.transactions", hasSize(1)));
    }

    @Test
    void transferUnknownSource() throws Exception {
        UUID bob = createAccount();
        postJson("/transfers", transfer(UUID.randomUUID(), bob, "100"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
        assertBalance(bob, 0);
    }

    @Test
    void transferRejectsDestinationOverflow() throws Exception {
        UUID alice = createAccountWith(1000);
        UUID nearLimit = createAccountWith(Integer.MAX_VALUE);

        postJson("/transfers", transfer(alice, nearLimit, "1"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("BALANCE_LIMIT_EXCEEDED"));

        assertBalance(alice, 1000);
        assertBalance(nearLimit, Integer.MAX_VALUE);
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "-5", "null"})
    void transferRejectsInvalidAmount(String amount) throws Exception {
        UUID alice = createAccountWith(1000);
        UUID bob = createAccount();

        postJson("/transfers", transfer(alice, bob, amount))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_AMOUNT"));

        assertBalance(alice, 1000);
        assertBalance(bob, 0);
    }

    @Test
    void transferRejectsInvalidAccountIds() throws Exception {
        UUID alice = createAccountWith(1000);
        postJson("/transfers", "{\"fromAccountId\": \"" + alice + "\", \"amountCents\": 100}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail", containsString("toAccountId")));
        postJson(
                        "/transfers",
                        "{\"fromAccountId\": \"not-a-uuid\", \"toAccountId\": \""
                                + alice
                                + "\", \"amountCents\": 100}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MALFORMED_REQUEST"));
        assertBalance(alice, 1000);
    }

    // Statement.

    @Test
    void statementListsOperations() throws Exception {
        UUID alice = createAccount();
        UUID bob = createAccount();
        postJson("/accounts/" + alice + "/deposits", "{\"amountCents\": 5000}");
        postJson("/accounts/" + alice + "/withdrawals", "{\"amountCents\": 1000}");
        postJson("/transfers", transfer(alice, bob, "1500"));
        postJson(
                "/accounts/" + alice + "/withdrawals",
                "{\"amountCents\": 999999}"); // Rejected operations do not appear in the statement.

        mvc.perform(get("/accounts/{id}/statement", alice))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accountId").value(alice.toString()))
                .andExpect(jsonPath("$.balanceCents").value(2500))
                .andExpect(jsonPath("$.transactions", hasSize(3)))
                .andExpect(jsonPath("$.transactions[0].type").value("DEPOSIT"))
                .andExpect(jsonPath("$.transactions[0].balanceAfterCents").value(5000))
                .andExpect(jsonPath("$.transactions[1].type").value("WITHDRAWAL"))
                .andExpect(jsonPath("$.transactions[1].balanceAfterCents").value(4000))
                .andExpect(jsonPath("$.transactions[2].type").value("TRANSFER_OUT"))
                .andExpect(
                        jsonPath("$.transactions[2].counterpartyAccountId").value(bob.toString()))
                .andExpect(jsonPath("$.transactions[2].balanceAfterCents").value(2500));

        String debitId =
                JsonPath.read(
                        mvc.perform(get("/accounts/{id}/statement", alice))
                                .andReturn()
                                .getResponse()
                                .getContentAsString(),
                        "$.transactions[2].transactionId");

        // The destination credit shares the source debit's transaction ID.
        mvc.perform(get("/accounts/{id}/statement", bob))
                .andExpect(jsonPath("$.balanceCents").value(1500))
                .andExpect(jsonPath("$.transactions", hasSize(1)))
                .andExpect(jsonPath("$.transactions[0].type").value("TRANSFER_IN"))
                .andExpect(
                        jsonPath("$.transactions[0].counterpartyAccountId").value(alice.toString()))
                .andExpect(jsonPath("$.transactions[0].transactionId").value(debitId));
    }

    @Test
    void statementUnknownAccount() throws Exception {
        mvc.perform(get("/accounts/{id}/statement", UUID.randomUUID()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
    }

    // Register through the real API with fictitious email and test password; TestUsers keeps the
    // session.
    private UUID createAccount() throws Exception {
        return TestUsers.register(mvc).accountId();
    }

    // Open the account and deposit through the API itself.
    private UUID createAccountWith(int cents) throws Exception {
        UUID id = createAccount();
        if (cents > 0) {
            postJson("/accounts/" + id + "/deposits", "{\"amountCents\": " + cents + "}")
                    .andExpect(status().isOk());
        }
        return id;
    }

    // Withdrawals and transfers use real confirmation with a test PIN and a token per operation.
    // Missing-authorization scenarios are covered by SecurityApiTest.
    private ResultActions postJson(String path, String json) throws Exception {
        return TestAuth.postAuthorized(mvc, path, json);
    }

    private static String transfer(UUID from, UUID to, String amount) {
        return "{\"fromAccountId\": \""
                + from
                + "\", \"toAccountId\": \""
                + to
                + "\", \"amountCents\": "
                + amount
                + "}";
    }

    private void assertBalance(UUID id, int expected) throws Exception {
        mvc.perform(get("/accounts/{id}", id))
                .andExpect(status().isOk())
                .andExpect(content().string(Integer.toString(expected)));
    }
}
