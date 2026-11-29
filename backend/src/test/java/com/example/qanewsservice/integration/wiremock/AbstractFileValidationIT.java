package com.example.qanewsservice.integration.wiremock;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;

import com.example.qanewsservice.autotests.api.filter.SafeAllureFilter;
import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import io.qameta.allure.Allure;
import io.restassured.http.ContentType;
import io.restassured.response.Response;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.postgresql.PostgreSQLContainer;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.kafka.admin.auto-create=false",
        "spring.jpa.show-sql=false",
        "logging.level.org.springframework.boot.autoconfigure.security.servlet.UserDetailsServiceAutoConfiguration=ERROR",
        "app.file-service.read-timeout=2s"
})
// The extension restarts WireMock on a new port for every test class.
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
abstract class AbstractFileValidationIT {

    static final String IMAGE_ID = "img-123";
    private static final String VALIDATION_PATH = "/api/files/" + IMAGE_ID + "/validate";
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16");

    static {
        POSTGRES.start();
    }

    @RegisterExtension
    static final WireMockExtension wireMock = WireMockExtension.newInstance()
            .options(wireMockConfig().dynamicPort())
            .build();

    @DynamicPropertySource
    static void registerProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("app.file-service.base-url", wireMock::baseUrl);
    }

    @LocalServerPort
    private int port;

    @Autowired
    private JdbcTemplate jdbc;

    private final String title = "WireMock integration " + UUID.randomUUID();

    @AfterEach
    void deleteTestNews() {
        jdbc.update("delete from news where title = ?", title);
    }

    void stubFileValidation(int status, String body, int delayMillis) {
        var response = aResponse().withStatus(status).withFixedDelay(delayMillis);
        if (body != null) {
            response.withHeader("Content-Type", "application/json").withBody(body);
        }
        wireMock.stubFor(get(urlEqualTo(VALIDATION_PATH)).willReturn(response));
        Allure.addAttachment("WireMock expected response", "text/plain",
                "GET " + VALIDATION_PATH + "\nHTTP " + status + "\nDelay (ms) = " + delayMillis
                        + (body == null ? "" : "\n" + body));
    }

    static String fileResponse(boolean valid) {
        return """
                {"fileId":"img-123","valid":%s,"mimeType":"image/png"}
                """.formatted(valid);
    }

    Response createNews(String imageId, int expectedStatus) {
        // Keep authentication traffic out of Allure attachments.
        String token = given().port(port).contentType(ContentType.JSON)
                .body(Map.of("username", "admin", "password", "admin123"))
                .post("/api/auth/login")
                .then().statusCode(200).extract().path("token");
        assertThat(token != null && !token.isBlank()).as("Admin token was issued").isTrue();

        Map<String, String> body = new HashMap<>(Map.of(
                "title", title,
                "previewText", "Integration preview",
                "fullText", "Integration test content",
                "author", "WireMock IT"));
        if (imageId != null) {
            body.put("imageId", imageId);
        }

        Response response = Allure.step("RestAssured sends POST /api/news",
                () -> given().port(port).contentType(ContentType.JSON)
                        .filter(new SafeAllureFilter())
                        .auth().oauth2(token)
                        .body(body)
                        .post("/api/news"));
        Allure.step("Check News API HTTP status (expected %d, received %d)"
                        .formatted(expectedStatus, response.statusCode()),
                () -> assertThat(response.statusCode()).isEqualTo(expectedStatus));
        return response;
    }

    void assertNewsSaved(Response response, String imageId) {
        Allure.step("Check the created news in PostgreSQL", () -> {
            var rows = jdbc.queryForList("select id, image_id from news where title = ?", title);
            Allure.addAttachment("PostgreSQL rows", "text/plain", rows.toString());
            assertThat(rows).singleElement().satisfies(row -> {
                assertThat(row.get("id")).isEqualTo(response.jsonPath().getLong("id"));
                assertThat(row.get("image_id")).isEqualTo(imageId);
            });
            assertThat(response.jsonPath().getString("title")).isEqualTo(title);
            assertThat(response.jsonPath().getString("imageId")).isEqualTo(imageId);
        });
    }

    void assertNewsRejected(int expectedStatus) {
        Response response = createNews(IMAGE_ID, expectedStatus);
        assertThat(response.jsonPath().getInt("status")).isEqualTo(expectedStatus);
        Allure.step("Check that the rejected news is absent from PostgreSQL", () -> {
            Integer count = jdbc.queryForObject("select count(*) from news where title = ?", Integer.class, title);
            Allure.addAttachment("PostgreSQL row count", "text/plain", String.valueOf(count));
            assertThat(count).isZero();
        });
    }

    void verifyValidationRequest() {
        Allure.step("Verify exactly one GET " + VALIDATION_PATH + " in WireMock", () -> {
            wireMock.verify(1, getRequestedFor(urlEqualTo(VALIDATION_PATH)));
        });
    }

    void verifyNoValidationRequests() {
        Allure.step("Verify that WireMock received no requests", () -> {
            wireMock.verify(0, anyRequestedFor(anyUrl()));
        });
    }
}
