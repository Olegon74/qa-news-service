package com.example.qanewsservice.monitoring;

import com.example.qanewsservice.kafka.dto.NewsEvent;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@Component
public class NewsPublicationMetrics {

    private final Counter published;
    private final Counter invalidStatus;
    private final Counter notFound;
    private final Counter technicalError;

    public NewsPublicationMetrics(MeterRegistry registry) {
        published = registry.counter("news.published");
        invalidStatus = registry.counter("news.publication.failures", "reason", "invalid_status");
        notFound = registry.counter("news.publication.failures", "reason", "not_found");
        technicalError = registry.counter("news.publication.failures", "reason", "technical_error");
    }

    @TransactionalEventListener
    public void onCommittedNewsEvent(NewsEvent event) {
        if ("NEWS_PUBLISHED".equals(event.eventType())) {
            published.increment();
        }
    }

    public void invalidStatus() {
        invalidStatus.increment();
    }

    public void notFound() {
        notFound.increment();
    }

    public void technicalError() {
        technicalError.increment();
    }

    public void countIfPublicationDoesNotCommit() {
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCompletion(int status) {
                if (status != STATUS_COMMITTED) {
                    technicalError();
                }
            }
        });
    }
}
