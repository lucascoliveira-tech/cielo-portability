package dev.challenge.central.beneficiary;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
class BeneficiaryController {

    private final BeneficiaryService service;

    BeneficiaryController(BeneficiaryService service) {
        this.service = service;
    }

    /** 201 when created, 200 with the same ID when the authorization already exists. */
    @PostMapping("/autorizacoes")
    ResponseEntity<AuthorizationResponse> authorize(@RequestBody AuthorizationRequest request) {
        if (isBlank(request.beneficiarioId()) || isBlank(request.convenioId())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "beneficiarioId e convenioId sao obrigatorios.");
        }
        var result = service.authorize(request.beneficiarioId(), request.convenioId());
        return ResponseEntity.status(result.created() ? HttpStatus.CREATED : HttpStatus.OK)
                .body(new AuthorizationResponse(result.authorizationId()));
    }

    @GetMapping("/beneficiarios/{beneficiarioId}/agenda")
    List<ScheduleItem> schedule(@PathVariable String beneficiarioId) {
        return service.schedule(beneficiarioId).stream().map(ScheduleItem::from).toList();
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    record AuthorizationRequest(String beneficiarioId, String convenioId) {
    }

    record AuthorizationResponse(UUID autorizacaoId) {
    }

    record ScheduleItem(String parcelaId, String convenioId, BigDecimal valor, LocalDate dataDesconto, String status,
            String credor, AccountPayload contaRecebimento) {

        static ScheduleItem from(Installment installment) {
            return new ScheduleItem(installment.getId(), installment.getAgreement().getId(), installment.getAmount(),
                    installment.getDeductionDate(), installment.getDisplayStatus(), installment.getCreditor(),
                    AccountPayload.from(installment.getReceivingAccount()));
        }
    }
}
