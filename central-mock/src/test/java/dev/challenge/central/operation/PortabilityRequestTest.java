package dev.challenge.central.operation;

import static org.assertj.core.api.Assertions.assertThat;

import dev.challenge.central.beneficiary.AccountPayload;
import java.util.List;
import org.junit.jupiter.api.Test;

/** F09/M4: the idempotency hash must be unambiguous and still ignore installment order. */
class PortabilityRequestTest {

    @Test
    void installmentIdsContainingTheOldSeparatorDoNotCollide() {
        assertThat(request("BEN-001", List.of("A,B"), "Banco", account("903", "0003", "1")).logicalHash())
                .isNotEqualTo(request("BEN-001", List.of("A", "B"), "Banco", account("903", "0003", "1")).logicalHash());
    }

    @Test
    void fieldsContainingLineBreaksDoNotCollide() {
        // Both used to serialize as "BEN\nP\nX\nY\n1\n2\n3".
        assertThat(request("BEN", List.of("P"), "X\nY", account("1", "2", "3")).logicalHash())
                .isNotEqualTo(request("BEN", List.of("P"), "X", account("Y", "1", "2\n3")).logicalHash());
    }

    @Test
    void installmentOrderDoesNotMatter() {
        assertThat(request("BEN-001", List.of("PAR-0103", "PAR-0102"), "Banco", account("903", "0003", "1"))
                .logicalHash())
                .isEqualTo(request("BEN-001", List.of("PAR-0102", "PAR-0103"), "Banco", account("903", "0003", "1"))
                        .logicalHash());
    }

    private static PortabilityRequest request(String beneficiary, List<String> installments, String creditor,
            AccountPayload account) {
        return new PortabilityRequest(beneficiary, installments, creditor, account);
    }

    private static AccountPayload account(String bank, String branch, String number) {
        return new AccountPayload(bank, branch, number);
    }
}
