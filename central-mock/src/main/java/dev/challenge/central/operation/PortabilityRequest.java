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

    /** Returns a validation message, or null when the request is structurally valid. Lengths match the schema. */
    String validationError() {
        if (invalid(beneficiarioId, 20)) {
            return "beneficiarioId e obrigatorio (maximo 20 caracteres).";
        }
        if (parcelas == null || parcelas.isEmpty()) {
            return "Informe ao menos uma parcela.";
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

    /** SHA-256 of the logical payload; installment order does not matter. */
    String logicalHash() {
        List<String> sortedInstallments = new ArrayList<>(parcelas);
        sortedInstallments.sort(null);
        String canonical = String.join("\n", beneficiarioId, String.join(",", sortedInstallments), credorCessionario,
                contaRecebimento.banco(), contaRecebimento.agencia(), contaRecebimento.conta());
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(canonical.getBytes(UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static boolean invalid(String value, int maxLength) {
        return value == null || value.isBlank() || value.length() > maxLength;
    }
}
