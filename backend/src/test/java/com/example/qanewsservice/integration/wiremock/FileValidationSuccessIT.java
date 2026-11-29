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
@Story("Saving news with a valid image")
@Severity(SeverityLevel.NORMAL)
class FileValidationSuccessIT extends AbstractFileValidationIT {

    @Test
    @DisplayName("A valid image returns 201 and its ID is saved with the news")
    void savesNewsWithValidatedImage() {
        stubFileValidation(200, fileResponse(true), 0);

        assertNewsSaved(createNews(IMAGE_ID, 201), IMAGE_ID);
        verifyValidationRequest();
    }
}
