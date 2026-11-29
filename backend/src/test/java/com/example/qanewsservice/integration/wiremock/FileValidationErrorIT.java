package com.example.qanewsservice.integration.wiremock;

import io.qameta.allure.Epic;
import io.qameta.allure.Feature;
import io.qameta.allure.Severity;
import io.qameta.allure.SeverityLevel;
import io.qameta.allure.Story;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@Epic("External Service Integration")
@Feature("File Validation")
@Story("Handling file validation errors")
@Severity(SeverityLevel.NORMAL)
class FileValidationErrorIT extends AbstractFileValidationIT {

    @Test
    @DisplayName("A 200 response with valid=false returns 422 and saves no news")
    void rejectsInvalidFile() {
        stubFileValidation(200, fileResponse(false), 0);

        assertNewsRejected(422);
    }

    @Test
    @DisplayName("File service HTTP 400 returns 422 and saves no news")
    void rejectsBadFileRequest() {
        stubFileValidation(400, null, 0);

        assertNewsRejected(422);
    }

    @Test
    @DisplayName("File service HTTP 404 returns 422 and saves no news")
    void rejectsMissingFile() {
        stubFileValidation(404, null, 0);

        assertNewsRejected(422);
    }

    @Test
    @DisplayName("File service HTTP 500 returns 502 and saves no news")
    void mapsServerErrorToBadGateway() {
        stubFileValidation(500, null, 0);

        assertNewsRejected(502);
    }

    @Test
    @DisplayName("File service HTTP 503 returns 503 and saves no news")
    void mapsServiceUnavailable() {
        stubFileValidation(503, null, 0);

        assertNewsRejected(503);
    }

    @Test
    @DisplayName("File service read timeout returns 504 and saves no news")
    void mapsReadTimeoutToGatewayTimeout() {
        stubFileValidation(200, fileResponse(true), 4000);

        assertNewsRejected(504);
    }

    @Test
    @DisplayName("Malformed JSON from the file service returns 502 and saves no news")
    void rejectsMalformedResponse() {
        stubFileValidation(200, "{\"fileId\":", 0);

        assertNewsRejected(502);
    }
}
