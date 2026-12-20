package dev.challenge.portability.adapter.web;

import dev.challenge.portability.application.AgreementNotFoundException;
import dev.challenge.portability.application.BeneficiaryNotAuthorizedException;
import dev.challenge.portability.application.CentralIntegrationException;
import dev.challenge.portability.application.IdempotencyConflictException;
import dev.challenge.portability.application.InstallmentInActiveOperationException;
import dev.challenge.portability.application.InstallmentNotEligibleException;
import dev.challenge.portability.application.OperationNotFoundException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

/**
 * Problem Details for every error. Business outcomes (4xx) and Central technical failures (502/503/504) are kept
 * distinct; the {@code code} property identifies the case for the frontend.
 */
@RestControllerAdvice
class ApiExceptionHandler extends ResponseEntityExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(ApiExceptionHandler.class);

    @ExceptionHandler(AgreementNotFoundException.class)
    ProblemDetail agreementNotFound(AgreementNotFoundException exception) {
        return problem(HttpStatus.NOT_FOUND, "AGREEMENT_NOT_FOUND", exception.getMessage());
    }

    @ExceptionHandler(BeneficiaryNotAuthorizedException.class)
    ProblemDetail notAuthorized(BeneficiaryNotAuthorizedException exception) {
        return problem(HttpStatus.FORBIDDEN, "BENEFICIARY_NOT_AUTHORIZED", exception.getMessage());
    }

    @ExceptionHandler(OperationNotFoundException.class)
    ProblemDetail operationNotFound(OperationNotFoundException exception) {
        return problem(HttpStatus.NOT_FOUND, "OPERATION_NOT_FOUND", exception.getMessage());
    }

    @ExceptionHandler(IdempotencyConflictException.class)
    ProblemDetail idempotencyConflict(IdempotencyConflictException exception) {
        return problem(HttpStatus.CONFLICT, "IDEMPOTENCY_KEY_CONFLICT", exception.getMessage());
    }

    @ExceptionHandler(InstallmentInActiveOperationException.class)
    ProblemDetail installmentInActiveOperation(InstallmentInActiveOperationException exception) {
        ProblemDetail problem = problem(HttpStatus.CONFLICT, "INSTALLMENT_IN_ACTIVE_OPERATION",
                exception.getMessage());
        problem.setProperty("installmentIds", exception.getInstallmentIds());
        return problem;
    }

    @ExceptionHandler(InstallmentNotEligibleException.class)
    ProblemDetail installmentNotEligible(InstallmentNotEligibleException exception) {
        ProblemDetail problem = problem(HttpStatus.UNPROCESSABLE_CONTENT, "INSTALLMENT_NOT_ELIGIBLE",
                exception.getMessage());
        problem.setProperty("reasons", exception.getReasons());
        return problem;
    }

    @ExceptionHandler(CentralIntegrationException.class)
    ProblemDetail centralFailure(CentralIntegrationException exception) {
        log.warn("Central integration failure {}: {}", exception.getFailure(), exception.getMessage());
        return switch (exception.getFailure()) {
            case TIMEOUT -> problem(HttpStatus.GATEWAY_TIMEOUT, "CENTRAL_TIMEOUT",
                    "The Central did not respond in time. Try again; repeating the request is safe.");
            case UNAVAILABLE -> problem(HttpStatus.SERVICE_UNAVAILABLE, "CENTRAL_UNAVAILABLE",
                    "The Central is unavailable. Try again later.");
            case INVALID_SIGNATURE -> problem(HttpStatus.BAD_GATEWAY, "CENTRAL_INVALID_SIGNATURE",
                    "The Central response failed the integrity check and was discarded. Try again later.");
            case UNEXPECTED_RESPONSE -> problem(HttpStatus.BAD_GATEWAY, "CENTRAL_UNEXPECTED_RESPONSE",
                    "The Central returned an unexpected response. Try again later.");
        };
    }

    @ExceptionHandler(Exception.class)
    ProblemDetail unexpected(Exception exception) {
        log.error("Unexpected error", exception);
        return problem(HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL_ERROR", "Unexpected error.");
    }

    /**
     * Spring MVC errors and ResponseStatusException (invalid input, unknown route, wrong method, malformed body) also
     * get a {@code code}: INVALID_REQUEST for 400, otherwise the HTTP status name (e.g. NOT_FOUND).
     */
    @Override
    protected ResponseEntity<Object> handleExceptionInternal(Exception exception, Object body, HttpHeaders headers,
            HttpStatusCode statusCode, WebRequest request) {
        ResponseEntity<Object> response = super.handleExceptionInternal(exception, body, headers, statusCode, request);
        if (response != null && response.getBody() instanceof ProblemDetail problem
                && (problem.getProperties() == null || !problem.getProperties().containsKey("code"))) {
            HttpStatus status = HttpStatus.resolve(statusCode.value());
            problem.setProperty("code", statusCode.value() == 400 ? "INVALID_REQUEST"
                    : status != null ? status.name() : "HTTP_" + statusCode.value());
        }
        return response;
    }

    private static ProblemDetail problem(HttpStatus status, String code, String detail) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
        problem.setProperty("code", code);
        return problem;
    }
}
