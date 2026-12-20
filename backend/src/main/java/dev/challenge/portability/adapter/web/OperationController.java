package dev.challenge.portability.adapter.web;

import dev.challenge.portability.application.OperationCommand;
import dev.challenge.portability.application.OperationQueries;
import dev.challenge.portability.application.OperationService;
import dev.challenge.portability.application.OperationView;
import dev.challenge.portability.domain.OperationEvent;
import dev.challenge.portability.domain.OperationInstallment;
import dev.challenge.portability.domain.PortabilityOperation;
import dev.challenge.portability.domain.ReceivingAccount;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1/operations")
class OperationController {

    private static final int MAX_INSTALLMENTS = 50;
    private static final Pattern IDEMPOTENCY_KEY = Pattern.compile("[\\x21-\\x7E]{1,100}");
    private static final Pattern BANK = Pattern.compile("\\d{3}");
    private static final Pattern BRANCH = Pattern.compile("\\d{1,10}");
    private static final Pattern ACCOUNT = Pattern.compile("(?=.{1,20}$)\\d+(-[0-9Xx])?");

    private final OperationService service;
    private final OperationQueries queries;

    OperationController(OperationService service, OperationQueries queries) {
        this.service = service;
        this.queries = queries;
    }

    /**
     * 202 with the local operation for a new request and for an identical retry. The status is PENDING when the
     * Central accepted it, or REQUESTED with {@code lastIntegrationFailure} when the submission outcome is unknown.
     */
    @PostMapping
    ResponseEntity<OperationResponse> submit(@RequestHeader("Idempotency-Key") String idempotencyKey,
            @RequestBody OperationRequest request) {
        if (!IDEMPOTENCY_KEY.matcher(idempotencyKey).matches()) {
            throw badRequest("Idempotency-Key must have 1-100 visible ASCII characters.");
        }
        OperationView view = service.submit(idempotencyKey, request.toCommand());
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(OperationResponse.from(view));
    }

    /** The 100 most recent operations, newest first, optionally for one beneficiary. No account data. */
    @GetMapping
    List<OperationSummary> list(@RequestParam(required = false) String beneficiaryId) {
        if (beneficiaryId != null) {
            Identifiers.require("beneficiaryId", beneficiaryId);
        }
        return queries.recent(beneficiaryId).stream().map(OperationSummary::from).toList();
    }

    @GetMapping("/{id}")
    OperationResponse get(@PathVariable UUID id) {
        return OperationResponse.from(queries.get(id));
    }

    /** Append-only audit history in the order it was written. */
    @GetMapping("/{id}/events")
    List<EventResponse> events(@PathVariable UUID id) {
        return queries.events(id).stream().map(EventResponse::from).toList();
    }

    private static ResponseStatusException badRequest(String detail) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, detail);
    }

    record OperationRequest(String beneficiaryId, List<String> installmentIds, String assigneeCreditor,
            AccountDto destinationAccount) {

        /** Validates and normalizes (trims text; installment order is irrelevant). */
        OperationCommand toCommand() {
            Identifiers.require("beneficiaryId", beneficiaryId);
            if (installmentIds == null || installmentIds.isEmpty() || installmentIds.size() > MAX_INSTALLMENTS) {
                throw badRequest("installmentIds must list 1-" + MAX_INSTALLMENTS + " installments.");
            }
            installmentIds.forEach(id -> Identifiers.require("installmentIds", id));
            if (new HashSet<>(installmentIds).size() != installmentIds.size()) {
                throw badRequest("installmentIds must not contain duplicates.");
            }
            String creditor = assigneeCreditor == null ? "" : assigneeCreditor.strip();
            if (creditor.isEmpty() || creditor.length() > 100 || creditor.chars().anyMatch(Character::isISOControl)) {
                throw badRequest("assigneeCreditor is required (up to 100 characters).");
            }
            if (destinationAccount == null) {
                throw badRequest("destinationAccount is required.");
            }
            String bank = strip(destinationAccount.bank());
            String branch = strip(destinationAccount.branch());
            String account = strip(destinationAccount.account());
            if (!BANK.matcher(bank).matches() || !BRANCH.matcher(branch).matches()
                    || !ACCOUNT.matcher(account).matches()) {
                throw badRequest("destinationAccount needs bank (3 digits), branch (1-10 digits) and account "
                        + "(digits with an optional check digit, e.g. 12345-6).");
            }
            return new OperationCommand(beneficiaryId, installmentIds, creditor,
                    new ReceivingAccount(bank, branch, account));
        }

        private static String strip(String value) {
            return value == null ? "" : value.strip();
        }
    }

    record AccountDto(String bank, String branch, String account) {

        static AccountDto from(ReceivingAccount account) {
            return new AccountDto(account.bank(), account.branch(), account.account());
        }
    }

    record InstallmentDto(String installmentId, String agreementId, BigDecimal amount, LocalDate deductionDate,
            String originalCreditor, AccountDto originalAccount) {

        static InstallmentDto from(OperationInstallment installment) {
            return new InstallmentDto(installment.getInstallmentId(), installment.getAgreementId(),
                    installment.getAmount(), installment.getDeductionDate(), installment.getOriginalCreditor(),
                    AccountDto.from(installment.getOriginalAccount()));
        }
    }

    /**
     * Operation details. {@code lastIntegrationFailure} uses the Problem codes (e.g. CENTRAL_TIMEOUT); with
     * {@code consecutiveFailures} and {@code nextAttemptAt} it tells the user that a retry is scheduled. A technical
     * failure never sets {@code rejectionReason}.
     */
    record OperationResponse(UUID id, String beneficiaryId, String status, String protocol, String assigneeCreditor,
            AccountDto destinationAccount, List<InstallmentDto> installments, String rejectionReason,
            String lastIntegrationFailure, int consecutiveFailures, int submissionAttempts, Instant nextAttemptAt,
            Instant createdAt, Instant updatedAt, Instant completedAt) {

        static OperationResponse from(OperationView view) {
            PortabilityOperation operation = view.operation();
            return new OperationResponse(operation.getId(), operation.getBeneficiaryId(),
                    operation.getStatus().name(), operation.getProtocol(), operation.getAssigneeCreditor(),
                    AccountDto.from(operation.getDestinationAccount()),
                    view.installments().stream().map(InstallmentDto::from).toList(),
                    operation.getRejectionReason(), failureCode(operation), operation.getConsecutiveFailures(),
                    operation.getSubmissionAttempts(), operation.getNextAttemptAt(), operation.getCreatedAt(),
                    operation.getUpdatedAt(), operation.getCompletedAt());
        }
    }

    record OperationSummary(UUID id, String beneficiaryId, String status, String protocol, String assigneeCreditor,
            List<String> installmentIds, BigDecimal totalAmount, String rejectionReason, String lastIntegrationFailure,
            Instant createdAt, Instant updatedAt, Instant completedAt) {

        static OperationSummary from(OperationView view) {
            PortabilityOperation operation = view.operation();
            return new OperationSummary(operation.getId(), operation.getBeneficiaryId(), operation.getStatus().name(),
                    operation.getProtocol(), operation.getAssigneeCreditor(),
                    view.installments().stream().map(OperationInstallment::getInstallmentId).toList(),
                    view.installments().stream().map(OperationInstallment::getAmount)
                            .reduce(BigDecimal.ZERO, BigDecimal::add),
                    operation.getRejectionReason(), failureCode(operation), operation.getCreatedAt(),
                    operation.getUpdatedAt(), operation.getCompletedAt());
        }
    }

    /** Audit event; details are sanitized on write and never contain accounts, secrets or signatures. */
    record EventResponse(long sequence, String type, String previousStatus, String currentStatus, String details,
            Instant occurredAt) {

        static EventResponse from(OperationEvent event) {
            return new EventResponse(event.getSequenceNumber(), event.getType().name(),
                    event.getPreviousStatus() == null ? null : event.getPreviousStatus().name(),
                    event.getCurrentStatus().name(), event.getDetails(), event.getCreatedAt());
        }
    }

    private static String failureCode(PortabilityOperation operation) {
        return operation.getLastFailure() == null ? null : "CENTRAL_" + operation.getLastFailure();
    }
}
