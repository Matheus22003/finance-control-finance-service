package com.financecontrol.finance;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;

@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "spring.datasource.url=jdbc:h2:mem:finance-health-probes"
                        + ";MODE=PostgreSQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE"
        })
@ActiveProfiles("test")
class HealthAndPoolConfigurationTests {

    private final HttpClient httpClient = HttpClient.newHttpClient();

    @LocalServerPort
    private int port;

    @Autowired
    private HikariDataSource dataSource;

    @Test
    void livenessDoesNotDependOnDatabaseReadinessEndpoint() throws IOException, InterruptedException {
        var liveness = get("/health/liveness");
        var aggregateHealth = get("/health");

        assertEquals(200, liveness.statusCode());
        assertTrue(liveness.body().contains("\"status\":\"UP\""), liveness.body());
        assertEquals(200, aggregateHealth.statusCode());
        assertTrue(aggregateHealth.body().contains("\"status\":\"UP\""), aggregateHealth.body());
    }

    @Test
    void datasourcePoolUsesIdleFriendlyDefaults() {
        assertEquals(0, dataSource.getMinimumIdle());
        assertEquals(60_000L, dataSource.getIdleTimeout());
        assertEquals(0L, dataSource.getKeepaliveTime());
        assertEquals(10, dataSource.getMaximumPoolSize());
    }

    @Test
    @DirtiesContext
    void livenessStaysUpWhileAggregateHealthFailsWhenDatasourceIsUnavailable()
            throws IOException, InterruptedException {
        dataSource.close();

        var liveness = get("/health/liveness");
        var aggregateHealth = get("/health");

        assertEquals(200, liveness.statusCode(), liveness.body());
        assertTrue(liveness.body().contains("\"status\":\"UP\""), liveness.body());
        assertEquals(503, aggregateHealth.statusCode(), aggregateHealth.body());
        assertTrue(aggregateHealth.body().contains("\"status\":\"DOWN\""),
                aggregateHealth.body());
    }

    private HttpResponse<String> get(String path) throws IOException, InterruptedException {
        var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).GET().build();
        return httpClient.send(request, HttpResponse.BodyHandlers.ofString());
    }
}
