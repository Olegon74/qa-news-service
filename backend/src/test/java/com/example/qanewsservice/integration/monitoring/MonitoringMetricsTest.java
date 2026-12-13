package com.example.qanewsservice.integration.monitoring;

import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;

import com.example.qanewsservice.kafka.producer.NewsEventProducer;
import com.example.qanewsservice.service.NewsService;
import io.restassured.http.ContentType;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.actuate.observability.AutoConfigureObservability;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.boot.test.web.server.LocalManagementPort;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.postgresql.PostgreSQLContainer;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "management.server.port=0", "spring.kafka.admin.auto-create=false"
})
@ActiveProfiles("monitoring")
@AutoConfigureObservability
@Execution(ExecutionMode.SAME_THREAD)
class MonitoringMetricsTest {

    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16");
    private static final String PUBLISHED = "news_published_total";
    private static final String FAILURES = "news_publication_failures_total";

    @DynamicPropertySource
    static void databaseProperties(DynamicPropertyRegistry registry) {
        POSTGRES.start();
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @LocalServerPort
    int apiPort;

    @LocalManagementPort
    int managementPort;

    @Autowired
    NewsService newsService;

    @Autowired
    TransactionTemplate transactions;

    @MockBean
    NewsEventProducer newsEventProducer;

    private String adminToken;

    @BeforeEach
    void login() {
        adminToken = given().port(apiPort).contentType(ContentType.JSON)
                .body(Map.of("username", "admin", "password", "admin123"))
                .post("/api/auth/login")
                .then().statusCode(200).extract().path("token");
    }

    @Test
    void exposesHealthAndPrometheusOnTheManagementPort() {
        given().port(managementPort).get("/actuator/health")
                .then().statusCode(200);
        assertThat(scrape()).contains("jvm_memory_used_bytes", "hikaricp_connections_active",
                "http_server_requests_seconds_bucket", PUBLISHED, FAILURES);
        given().port(managementPort).auth().oauth2(adminToken).get("/actuator/env")
                .then().statusCode(403);
        given().port(apiPort).auth().oauth2(adminToken).get("/actuator/prometheus")
                .then().statusCode(403);
        given().port(apiPort).get("/api/news").then().statusCode(401);
    }

    @Test
    void countsOneCommittedPublicationAndOneConflictForConcurrentAttempts() throws Exception {
        long id = createDraft();
        String before = scrape();

        try (var executor = Executors.newFixedThreadPool(2)) {
            var first = executor.submit(() -> publishStatus(id));
            var second = executor.submit(() -> publishStatus(id));
            assertThat(new int[] {first.get(20, TimeUnit.SECONDS), second.get(20, TimeUnit.SECONDS)})
                    .containsExactlyInAnyOrder(200, 409);
        }

        String after = scrape();
        assertThat(counter(after, PUBLISHED, null) - counter(before, PUBLISHED, null)).isEqualTo(1);
        assertThat(counter(after, FAILURES, "invalid_status") - counter(before, FAILURES, "invalid_status"))
                .isEqualTo(1);
    }

    @Test
    void countsNotFoundAndRollbackWithoutCountingPublication() {
        long id = createDraft();
        String before = scrape();
        assertThat(publishStatus(Long.MAX_VALUE)).isEqualTo(404);

        transactions.executeWithoutResult(status -> {
            newsService.publishNews(id);
            assertThat(counter(scrape(), PUBLISHED, null)).isEqualTo(counter(before, PUBLISHED, null));
            status.setRollbackOnly();
        });

        String after = scrape();
        assertThat(counter(after, PUBLISHED, null)).isEqualTo(counter(before, PUBLISHED, null));
        assertThat(counter(after, FAILURES, "not_found") - counter(before, FAILURES, "not_found")).isEqualTo(1);
        assertThat(counter(after, FAILURES, "technical_error") - counter(before, FAILURES, "technical_error"))
                .isEqualTo(1);
    }

    private long createDraft() {
        Number id = given().port(apiPort).auth().oauth2(adminToken).contentType(ContentType.JSON)
                .body(Map.of("title", "Monitoring test " + UUID.randomUUID(), "previewText", "Preview",
                        "fullText", "Monitoring integration test", "author", "Monitoring test"))
                .post("/api/news")
                .then().statusCode(201).extract().path("id");
        return id.longValue();
    }

    private int publishStatus(long id) {
        return given().port(apiPort).auth().oauth2(adminToken)
                .post("/api/news/{id}/publish", id).statusCode();
    }

    private String scrape() {
        return given().port(managementPort).get("/actuator/prometheus")
                .then().statusCode(200).body(containsString(PUBLISHED)).extract().asString();
    }

    private double counter(String scrape, String name, String reason) {
        String labels = reason == null ? "" : "{reason=\"" + reason + "\"}";
        var sample = Pattern.compile("^" + Pattern.quote(name + labels) + " (\\S+)$", Pattern.MULTILINE)
                .matcher(scrape);
        assertThat(sample.find()).as("Prometheus counter %s%s", name, labels).isTrue();
        return Double.parseDouble(sample.group(1));
    }
}
