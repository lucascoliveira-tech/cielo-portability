package dev.challenge.central.operation;

import static java.nio.charset.StandardCharsets.UTF_8;

import dev.challenge.central.beneficiary.AccountPayload;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;

/** Body of POST /operacoes-portabilidade. */
record PortabilityRequest(String beneficiarioId, List<String> parcelas, String credorCessionario,
        AccountPayload contaRecebimento) {

    /** Same limit as the portability API; it also keeps the rejection reason within its column. */
    static final int MAX_INSTALLMENTS = 50;

    /** Returns a validation message, or null when the request is structurally valid. Lengths match the schema. */
    String validationError() {
        if (invalid(beneficiarioId, 20)) {
            return "beneficiarioId e obrigatorio (maximo 20 caracteres).";
        }
        if (parcelas == null || parcelas.isEmpty()) {
            return "Informe ao menos uma parcela.";
        }
        if (parcelas.size() > MAX_INSTALLMENTS) {
            return "Informe no maximo " + MAX_INSTALLMENTS + " parcelas.";
        }
        if (parcelas.stream().anyMatch(id -> invalid(id, 20))) {
            return "Identificador de parcela invalido.";
        }
        if (new HashSet<>(parcelas).size() != parcelas.size()) {
            return "Parcelas duplicadas na solicitacao.";
        }
        if (invalid(credorCessionario, 100)) {
            return "credorCessionario e obrigatorio (maximo 100 caracteres).";
        }
        if (contaRecebimento == null || invalid(contaRecebimento.banco(), 10)
                || invalid(contaRecebimento.agencia(), 10) || invalid(contaRecebimento.conta(), 20)) {
            return "contaRecebimento exige banco, agencia e conta.";
        }
        return null;
    }

    /**
     * SHA-256 of the logical payload; installment order does not matter. Every field is length-prefixed and the
     * installment list carries its size, so no field content (commas, line breaks) can make two different requests
     * share one canonical form.
     */
    String logicalHash() {
        List<String> sortedInstallments = new ArrayList<>(parcelas);
        sortedInstallments.sort(null);
        StringBuilder canonical = new StringBuilder();
        append(canonical, beneficiarioId);
        append(canonical, String.valueOf(sortedInstallments.size()));
        sortedInstallments.forEach(installment -> append(canonical, installment));
        append(canonical, credorCessionario);
        append(canonical, contaRecebimento.banco());
        append(canonical, contaRecebimento.agencia());
        append(canonical, contaRecebimento.conta());
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(canonical.toString().getBytes(UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void append(StringBuilder canonical, String field) {
        canonical.append(field.length()).append(':').append(field);
    }

    private static boolean invalid(String value, int maxLength) {
        return value == null || value.isBlank() || value.length() > maxLength;
    }
}
