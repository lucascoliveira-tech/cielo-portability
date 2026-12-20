package dev.challenge.portability.adapter.web;

import dev.challenge.portability.application.AuthorizationService;
import dev.challenge.portability.domain.Authorization;
import java.time.Instant;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/authorizations")
class AuthorizationController {

    private final AuthorizationService service;

    AuthorizationController(AuthorizationService service) {
        this.service = service;
    }

    /** 201 when the opt-in is registered; 200 with the stored authorization when it already exists. */
    @PostMapping
    ResponseEntity<AuthorizationResponse> authorize(@RequestBody AuthorizationRequest request) {
        Identifiers.require("beneficiaryId", request.beneficiaryId());
        Identifiers.require("agreementId", request.agreementId());
        var result = service.authorize(request.beneficiaryId(), request.agreementId());
        return ResponseEntity.status(result.created() ? HttpStatus.CREATED : HttpStatus.OK)
                .body(AuthorizationResponse.from(result.authorization()));
    }

    record AuthorizationRequest(String beneficiaryId, String agreementId) {
    }

    record AuthorizationResponse(UUID id, String beneficiaryId, String agreementId, String externalAuthorizationId,
            Instant createdAt) {

        static AuthorizationResponse from(Authorization authorization) {
            return new AuthorizationResponse(authorization.getId(), authorization.getBeneficiaryId(),
                    authorization.getAgreementId(), authorization.getExternalAuthorizationId(),
                    authorization.getCreatedAt());
        }
    }
}
