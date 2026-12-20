package dev.challenge.central.beneficiary;

import static org.assertj.core.api.Assertions.assertThat;

import dev.challenge.central.IntegrationTest;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

class BeneficiaryApiTest extends IntegrationTest {

    @Test
    void createsAuthorizationOnceAndReturnsTheSameIdOnRepeat() {
        CentralResponse created = authorize("BEN-001", "CONV-001");
        CentralResponse repeated = authorize("BEN-001", "CONV-001");

        assertThat(created.status()).isEqualTo(201);
        assertThat(repeated.status()).isEqualTo(200);
        assertThat(repeated.json().get("autorizacaoId").asString())
                .isEqualTo(created.json().get("autorizacaoId").asString());
        assertThat(jdbc.queryForObject("select count(*) from authorizations", Integer.class)).isEqualTo(1);
    }

    @Test
    void rejectsAuthorizationForAgreementOfAnotherBeneficiaryOrMissingFields() {
        assertThat(authorize("BEN-001", "CONV-003").status()).isEqualTo(404);
        assertThat(authorize("BEN-999", "CONV-001").status()).isEqualTo(404);
        assertThat(authorize("BEN-001", " ").status()).isEqualTo(400);
    }

    @Test
    void deniesScheduleWithoutAuthorization() {
        CentralResponse response = get("/beneficiarios/BEN-001/agenda");

        assertThat(response.status()).isEqualTo(403);
        assertThat(response.headers().firstValue("Content-Type")).hasValue("application/problem+json");
        assertThat(get("/beneficiarios/BEN-999/agenda").status()).isEqualTo(404);
    }

    @Test
    void returnsOnlyInstallmentsOfAuthorizedAgreementsInDateOrder() {
        authorize("BEN-001", "CONV-001");

        CentralResponse response = get("/beneficiarios/BEN-001/agenda");

        assertThat(response.status()).isEqualTo(200);
        List<String> ids = new ArrayList<>();
        response.json().forEach(item -> ids.add(item.get("parcelaId").asString()));
        assertThat(ids).containsExactly("PAR-0101", "PAR-0102", "PAR-0103", "PAR-0104");

        JsonNode first = response.json().get(1);
        assertThat(first.get("convenioId").asString()).isEqualTo("CONV-001");
        assertThat(first.get("valor").decimalValue()).isEqualByComparingTo("350.00");
        assertThat(first.get("dataDesconto").asString()).isEqualTo("2027-06-05");
        assertThat(first.get("status").asString()).isEqualTo("ABERTA");
        assertThat(first.get("credor").asString()).isEqualTo("Banco Alfa (ficticio)");
        assertThat(first.get("contaRecebimento").get("conta").asString()).isEqualTo("10001-1");
        assertThat(response.json().get(0).get("status").asString()).isEqualTo("DESCONTADA");
    }
}
