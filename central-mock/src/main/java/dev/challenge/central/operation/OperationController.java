package dev.challenge.central.operation;

import dev.challenge.central.CentralProperties;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/operacoes-portabilidade")
class OperationController {

    private final OperationService service;
    private final Duration timeoutResponseDelay;

    OperationController(OperationService service, CentralProperties properties) {
        this.service = service;
        this.timeoutResponseDelay = properties.simulation().timeoutResponseDelay();
    }

    @PostMapping
    ResponseEntity<ProtocolResponse> submit(@RequestHeader("Idempotency-Key") String idempotencyKey,
            @RequestBody PortabilityRequest request) throws InterruptedException {
        if (idempotencyKey.isBlank() || idempotencyKey.length() > 100) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Idempotency-Key invalida (1 a 100 caracteres).");
        }
        String error = request.validationError();
        if (error != null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, error);
        }
        OperationService.Submission submission = service.submit(idempotencyKey, request);
        if (submission.delayResponse()) {
            // TIMEOUT scenario: the operation is already committed; only this first response is late.
            Thread.sleep(timeoutResponseDelay);
        }
        return ResponseEntity.accepted().body(new ProtocolResponse(submission.protocol()));
    }

    /** 200 with the status; while PENDENTE, Retry-After suggests when to poll again (seconds). */
    @GetMapping("/{protocolo}")
    ResponseEntity<StatusResponse> status(@PathVariable UUID protocolo) {
        PortabilityOperation operation = service.find(protocolo);
        ResponseEntity.BodyBuilder response = ResponseEntity.ok();
        if (operation.getStatus() == OperationStatus.PENDENTE) {
            long seconds = Duration.between(Instant.now(), operation.getDecideAt()).toSeconds() + 1;
            response.header(HttpHeaders.RETRY_AFTER, String.valueOf(Math.max(1, seconds)));
        }
        return response.body(new StatusResponse(operation.getProtocol(), operation.getStatus(),
                operation.getRejectionReason()));
    }

    record ProtocolResponse(UUID protocolo) {
    }

    record StatusResponse(UUID protocolo, OperationStatus status, String motivoRejeicao) {
    }
}
