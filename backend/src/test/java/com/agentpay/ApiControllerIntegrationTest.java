package com.agentpay;

import static org.assertj.core.api.Assertions.assertThat;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(LocalRun.TemporaryDatabase.class)
class ApiControllerIntegrationTest {
    @Value("${local.server.port}") int port;
    private final HttpClient client = HttpClient.newHttpClient();

    @Test
    void loginCreatesBearerSessionAndScopesAccountReads() throws Exception {
        String username = "http-" + UUID.randomUUID().toString().substring(0, 8);
        HttpResponse<String> register = request("POST", "/api/auth/register", null,
                "{\"username\":\"" + username + "\",\"password\":\"correct-horse-battery\"}");
        assertThat(register.statusCode()).isEqualTo(201);

        HttpResponse<String> loginResponse = request("POST", "/api/auth/login", null,
                "{\"username\":\"" + username + "\",\"password\":\"correct-horse-battery\"}");
        assertThat(loginResponse.statusCode()).isEqualTo(200);
        String login = loginResponse.body();
        String token = login.replaceAll(".*\\\"token\\\":\\\"([^\\\"]+)\\\".*", "$1");

        assertThat(request("GET", "/api/accounts", token, null).statusCode()).isEqualTo(200);
    }

    @Test
    void userEndpointRejectsMissingCredentials() throws Exception {
        assertThat(request("GET", "/api/accounts", null, null).statusCode()).isEqualTo(401);
    }

    @Test
    void healthProbeIsPublicAndReportsDatabaseReadiness() throws Exception {
        HttpResponse<String> response = request("GET", "/health", null, null);
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).contains("\"status\":\"UP\"");
        assertThat(response.body()).contains("\"database\":\"UP\"");
    }

    @Test
    void requestIdIsPropagatedForSupportAndTracing() throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/health"))
                .header("X-Request-ID", "interview-trace-42").GET();
        HttpResponse<String> response = client.send(builder.build(), HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.headers().firstValue("X-Request-ID")).hasValue("interview-trace-42");
    }

    @Test
    void bearerMutationWithoutCsrfTokenIsRejected() throws Exception {
        String username = "csrf-" + UUID.randomUUID().toString().substring(0, 8);
        request("POST", "/api/auth/register", null,
                "{\"username\":\"" + username + "\",\"password\":\"correct-horse-battery\"}");
        HttpResponse<String> loginResponse = request("POST", "/api/auth/login", null,
                "{\"username\":\"" + username + "\",\"password\":\"correct-horse-battery\"}");
        String token = loginResponse.body().replaceAll(".*\\\"token\\\":\\\"([^\\\"]+)\\\".*", "$1");
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/accounts"))
                .header("Authorization", "Bearer " + token).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString("{\"id\":\"csrf-account\",\"openingBalancePaise\":1000}"))
                .build();
        assertThat(client.send(request, HttpResponse.BodyHandlers.ofString()).statusCode()).isEqualTo(403);
    }

    private HttpResponse<String> request(String method, String path, String token, String body) throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .header("Content-Type", "application/json");
        if (token != null) builder.header("Authorization", "Bearer " + token);
        HttpRequest request = "POST".equals(method)
                ? builder.POST(HttpRequest.BodyPublishers.ofString(body == null ? "" : body)).build()
                : builder.GET().build();
        return client.send(request, HttpResponse.BodyHandlers.ofString());
    }
}
