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
@Story("Verifying outbound HTTP requests")
@Severity(SeverityLevel.NORMAL)
class FileValidationRequestIT extends AbstractFileValidationIT {

    @Test
    @DisplayName("Creating news with img-123 sends exactly one GET /api/files/img-123/validate")
    void sendsExactlyOneGetToValidationEndpoint() {
        stubFileValidation(200, fileResponse(true), 0);

        assertNewsSaved(createNews(IMAGE_ID, 201), IMAGE_ID);
        verifyValidationRequest();
    }

    @Test
    @DisplayName("Creating news without imageId returns 201 and sends no validation requests")
    void skipsFileValidationWhenImageIdIsMissing() {
        assertNewsSaved(createNews(null, 201), null);
        verifyNoValidationRequests();
    }
}
