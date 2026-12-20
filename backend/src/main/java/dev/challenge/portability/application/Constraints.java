package dev.challenge.portability.application;

import org.hibernate.exception.ConstraintViolationException;
import org.springframework.dao.DataIntegrityViolationException;

/** Identifies which database constraint rejected a write, so expected races are handled precisely. */
final class Constraints {

    static final String IDEMPOTENCY_KEY = "uk_operations_idempotency_key";
    static final String ACTIVE_INSTALLMENT = "uk_operation_installments_active";
    static final String PROTOCOL = "uk_operations_protocol";

    private Constraints() {
    }

    static boolean violated(DataIntegrityViolationException violation, String constraint) {
        for (Throwable cause = violation; cause != null; cause = cause.getCause()) {
            if (cause instanceof ConstraintViolationException hibernate
                    && constraint.equalsIgnoreCase(hibernate.getConstraintName())) {
                return true;
            }
        }
        return false;
    }
}
