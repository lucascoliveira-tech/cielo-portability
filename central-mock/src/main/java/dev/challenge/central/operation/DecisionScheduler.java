package dev.challenge.central.operation;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
class DecisionScheduler {

    private final OperationService service;

    DecisionScheduler(OperationService service) {
        this.service = service;
    }

    @Scheduled(fixedDelayString = "${central.simulation.poll-interval:PT1S}")
    void decideDueOperations() {
        service.decideDueOperations();
    }
}
