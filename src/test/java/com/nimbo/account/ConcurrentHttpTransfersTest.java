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
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;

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

    private int transfer(UUID from, UUID to, int cents) {
        String json = "{\"fromAccountId\":\"" + from + "\",\"toAccountId\":\"" + to + "\",\"amountCents\":" + cents + "}";
        return post("/transfers", json).statusCode();
    }

    private UUID createAccount() {
        return UUID.fromString(post("/accounts", "").body().replace("\"", ""));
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
