package com.nimbo.account;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;

import com.jayway.jsonpath.JsonPath;
import com.nimbo.security.MovementAuthorizations;
import com.nimbo.security.TestAuth;

// Testa transferências simultâneas usando requisições HTTP a um servidor real.
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class ConcurrentHttpTransfersTest {

    @LocalServerPort
    int port;

    final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    @Test
    void concurrentTransfers() throws Exception {
        UUID a = createAccount();
        UUID b = createAccount();
        createPin(a);
        createPin(b);
        assertThat(post("/accounts/" + a + "/deposits", "{\"amountCents\": 1000}").statusCode()).isEqualTo(200);

        // Envia transferências nos dois sentidos, incluindo tentativas acima do saldo disponível.
        ExecutorService pool = Executors.newFixedThreadPool(32);
        List<CompletableFuture<Integer>> aToB = new ArrayList<>();
        List<CompletableFuture<Integer>> bToA = new ArrayList<>();
        for (int i = 0; i < 400; i++) {
            aToB.add(CompletableFuture.supplyAsync(() -> transfer(a, b, 10), pool));
            if (i % 4 == 0) {
                bToA.add(CompletableFuture.supplyAsync(() -> transfer(b, a, 10), pool));
            }
        }
        List<CompletableFuture<Integer>> requests = new ArrayList<>(aToB);
        requests.addAll(bToA);
        CompletableFuture.allOf(requests.toArray(CompletableFuture[]::new)).get(60, TimeUnit.SECONDS);
        pool.shutdown();

        assertThat(requests).extracting(CompletableFuture::join).allMatch(status -> status == 200 || status == 422);
        long acceptedAToB = aToB.stream().filter(request -> request.join() == 200).count();
        long acceptedBToA = bToA.stream().filter(request -> request.join() == 200).count();
        assertThat(aToB.size() - acceptedAToB).as("recusas A→B").isGreaterThanOrEqualTo(200);

        int balanceA = balance(a);
        int balanceB = balance(b);
        assertThat(balanceA).isEqualTo(1000 - 10 * (int) acceptedAToB + 10 * (int) acceptedBToA);
        assertThat(balanceB).isEqualTo(10 * (int) acceptedAToB - 10 * (int) acceptedBToA);
        assertThat(balanceA).isNotNegative();
        assertThat(balanceB).isNotNegative();

        // Cada transferência aceita deixa um lançamento em cada lado; as recusadas, nenhum.
        long entriesA = countOccurrences(get("/accounts/" + a + "/statement").body(), "\"transactionId\"");
        long entriesB = countOccurrences(get("/accounts/" + b + "/statement").body(), "\"transactionId\"");
        assertThat(entriesA).isEqualTo(1 + acceptedAToB + acceptedBToA); // + depósito inicial
        assertThat(entriesB).isEqualTo(acceptedAToB + acceptedBToA);
    }

    // Mesmo token enviado em paralelo: só uma requisição pode gastar a autorização.
    @Test
    void sameTokenInParallelMovesMoneyOnce() throws Exception {
        UUID a = createAccount();
        UUID b = createAccount();
        createPin(a);
        assertThat(post("/accounts/" + a + "/deposits", "{\"amountCents\": 1000}").statusCode()).isEqualTo(200);
        String token = authorize(a, b, 10);

        ExecutorService pool = Executors.newFixedThreadPool(16);
        CountDownLatch start = new CountDownLatch(1);
        List<CompletableFuture<HttpResponse<String>>> requests = new ArrayList<>();
        for (int i = 0; i < 32; i++) {
            requests.add(CompletableFuture.supplyAsync(() -> {
                await(start);
                return send(transferRequest(a, b, 10, token));
            }, pool));
        }
        start.countDown();
        CompletableFuture.allOf(requests.toArray(CompletableFuture[]::new)).get(30, TimeUnit.SECONDS);
        pool.shutdown();

        List<HttpResponse<String>> responses = requests.stream().map(CompletableFuture::join).toList();
        assertThat(responses).filteredOn(r -> r.statusCode() == 200).hasSize(1);
        assertThat(responses).filteredOn(r -> r.statusCode() == 403)
                .hasSize(31)
                .allMatch(r -> r.body().contains("AUTHORIZATION_ALREADY_USED"));
        assertThat(balance(a)).isEqualTo(990);
        assertThat(balance(b)).isEqualTo(10);
        assertThat(countOccurrences(get("/accounts/" + a + "/statement").body(), "\"transactionId\"")).isEqualTo(2);
    }

    // Tentativas erradas simultâneas são contadas uma a uma: nunca passam do limite de 5.
    @Test
    void parallelWrongPinsLockTheAccountExactlyOnce() throws Exception {
        UUID a = createAccount();
        createPin(a);
        ExecutorService pool = Executors.newFixedThreadPool(16);
        CountDownLatch start = new CountDownLatch(1);
        List<CompletableFuture<HttpResponse<String>>> attempts = new ArrayList<>();
        for (int i = 0; i < 40; i++) {
            attempts.add(CompletableFuture.supplyAsync(() -> {
                await(start);
                return post("/accounts/" + a + "/security/pin/verification", "{\"pin\": \"975310\"}");
            }, pool));
        }
        start.countDown();
        CompletableFuture.allOf(attempts.toArray(CompletableFuture[]::new)).get(30, TimeUnit.SECONDS);
        pool.shutdown();

        List<HttpResponse<String>> responses = attempts.stream().map(CompletableFuture::join).toList();
        assertThat(responses).filteredOn(r -> r.body().contains("PIN_INCORRECT")).hasSize(4);
        assertThat(responses).filteredOn(r -> r.statusCode() == 429 && r.body().contains("PIN_LOCKED")).hasSize(36);
        // Bloqueada, nem o PIN certo passa.
        assertThat(post("/accounts/" + a + "/security/pin/verification", "{\"pin\": \"" + TestAuth.PIN + "\"}")
                .statusCode()).isEqualTo(429);
    }

    private int transfer(UUID from, UUID to, int cents) {
        return send(transferRequest(from, to, cents, authorize(from, to, cents))).statusCode();
    }

    private HttpRequest transferRequest(UUID from, UUID to, int cents, String token) {
        String json = "{\"fromAccountId\":\"" + from + "\",\"toAccountId\":\"" + to + "\",\"amountCents\":" + cents + "}";
        return HttpRequest.newBuilder(uri("/transfers"))
                .header("Content-Type", "application/json")
                .header(MovementAuthorizations.HEADER, token)
                .POST(HttpRequest.BodyPublishers.ofString(json)).build();
    }

    // Pede a autorização pela API com o PIN de teste, uma por transferência.
    private String authorize(UUID from, UUID to, int cents) {
        HttpResponse<String> response = post("/accounts/" + from + "/security/authorizations",
                "{\"pin\":\"" + TestAuth.PIN + "\",\"operation\":" + TestAuth.transfer(to, cents) + "}");
        assertThat(response.statusCode()).isEqualTo(201);
        return JsonPath.read(response.body(), "$.token");
    }

    private void createPin(UUID account) {
        assertThat(post("/accounts/" + account + "/security/pin",
                "{\"pin\":\"" + TestAuth.PIN + "\",\"pinConfirmation\":\"" + TestAuth.PIN + "\"}").statusCode())
                .isEqualTo(201);
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private UUID createAccount() {
        UUID id = UUID.fromString(post("/accounts", "").body().replace("\"", ""));
        return id;
    }

    private int balance(UUID id) {
        return Integer.parseInt(get("/accounts/" + id).body());
    }

    private HttpResponse<String> post(String path, String json) {
        return send(HttpRequest.newBuilder(uri(path))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json)).build());
    }

    private HttpResponse<String> get(String path) {
        return send(HttpRequest.newBuilder(uri(path)).GET().build());
    }

    private HttpResponse<String> send(HttpRequest request) {
        try {
            return client.send(request, HttpResponse.BodyHandlers.ofString());
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private URI uri(String path) {
        return URI.create("http://localhost:" + port + path);
    }

    private static long countOccurrences(String text, String term) {
        return (text.length() - text.replace(term, "").length()) / term.length();
    }
}
