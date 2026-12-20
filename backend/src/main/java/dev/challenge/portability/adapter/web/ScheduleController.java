package dev.challenge.portability.adapter.web;

import dev.challenge.portability.application.AuthorizationService;
import dev.challenge.portability.domain.ReceivingAccount;
import dev.challenge.portability.domain.ScheduledInstallment;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

@RestController
class ScheduleController {

    private final AuthorizationService service;

    ScheduleController(AuthorizationService service) {
        this.service = service;
    }

    @GetMapping("/api/v1/beneficiaries/{beneficiaryId}/schedule")
    List<InstallmentResponse> schedule(@PathVariable String beneficiaryId) {
        Identifiers.require("beneficiaryId", beneficiaryId);
        LocalDate today = LocalDate.now();
        return service.authorizedSchedule(beneficiaryId).stream()
                .map(installment -> InstallmentResponse.from(installment, today))
                .toList();
    }

    record InstallmentResponse(String installmentId, String agreementId, BigDecimal amount, LocalDate deductionDate,
            String status, boolean eligible, String creditor, ReceivingAccount receivingAccount) {

        static InstallmentResponse from(ScheduledInstallment installment, LocalDate today) {
            return new InstallmentResponse(installment.installmentId(), installment.agreementId(),
                    installment.amount(), installment.deductionDate(), installment.status(),
                    installment.isEligibleOn(today), installment.creditor(), installment.receivingAccount());
        }
    }
}
