package dev.challenge.portability.adapter.scheduling;

import dev.challenge.portability.application.OperationProcessor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Durable scheduling: the state lives in PostgreSQL ({@code next_attempt_at}, claims), so any instance resumes due
 * work after a restart. Disabled in tests, which trigger processing explicitly.
 */
@Component
@EnableScheduling
@ConditionalOnProperty(name = "operations.processing.scheduler-enabled", havingValue = "true", matchIfMissing = true)
class OperationScheduler {

    private final OperationProcessor processor;

    OperationScheduler(OperationProcessor processor) {
        this.processor = processor;
    }

    @Scheduled(fixedDelayString = "${operations.processing.scheduler-interval:PT1S}")
    void processDueOperations() {
        processor.processDueOperations();
    }
}
