package com.example.qanewsservice.client;

import com.example.qanewsservice.exception.FileValidationException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.ObjectReader;
import java.io.IOException;
import java.net.SocketTimeoutException;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

@Component
public class FileValidationClient {

    private final RestClient restClient;
    private final ObjectReader responseReader;

    public FileValidationClient(
            RestClient.Builder builder,
            ObjectMapper objectMapper,
            @Value("${app.file-service.base-url}") String baseUrl,
            @Value("${app.file-service.connect-timeout}") Duration connectTimeout,
            @Value("${app.file-service.read-timeout}") Duration readTimeout) {
        SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout(connectTimeout);
        requestFactory.setReadTimeout(readTimeout);
        restClient = builder.baseUrl(baseUrl).requestFactory(requestFactory).build();
        responseReader = objectMapper.reader().with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    }

    public void validate(String fileId) {
        JsonNode response;
        try {
            response = restClient.get()
                    .uri("/api/files/{fileId}/validate", fileId)
                    .accept(MediaType.APPLICATION_JSON)
                    .exchange((request, upstream) -> readValidationResponse(upstream));
        } catch (RestClientException exception) {
            if (exception.contains(SocketTimeoutException.class)) {
                throw new FileValidationException(HttpStatus.GATEWAY_TIMEOUT, "File validation timed out");
            }
            throw invalidResponse();
        }

        if (response == null || !response.path("valid").isBoolean()) {
            throw invalidResponse();
        }
        if (!response.path("valid").booleanValue()) {
            throw invalidFile();
        }
    }

    private JsonNode readValidationResponse(ClientHttpResponse upstream) throws IOException {
        int status = upstream.getStatusCode().value();
        if (status != HttpStatus.OK.value()) {
            throw mapStatus(status);
        }
        return responseReader.readTree(upstream.getBody());
    }

    private FileValidationException mapStatus(int status) {
        return switch (status) {
            case 400, 404 -> invalidFile();
            case 503 -> new FileValidationException(HttpStatus.SERVICE_UNAVAILABLE, "File validation service unavailable");
            default -> new FileValidationException(HttpStatus.BAD_GATEWAY, "File validation service failed");
        };
    }

    private FileValidationException invalidFile() {
        return new FileValidationException(HttpStatus.UNPROCESSABLE_ENTITY, "Image failed file validation");
    }

    private FileValidationException invalidResponse() {
        return new FileValidationException(HttpStatus.BAD_GATEWAY, "Invalid response from file validation service");
    }
}
