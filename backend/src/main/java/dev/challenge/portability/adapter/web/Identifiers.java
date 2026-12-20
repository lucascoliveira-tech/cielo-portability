package dev.challenge.portability.adapter.web;

import java.util.regex.Pattern;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** Beneficiary and agreement IDs: 1-20 letters, digits or hyphens (matching the Central and the schema). */
final class Identifiers {

    private static final Pattern ID = Pattern.compile("[A-Za-z0-9-]{1,20}");

    private Identifiers() {
    }

    static void require(String field, String value) {
        if (value == null || !ID.matcher(value).matches()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    field + " is required: 1-20 letters, digits or hyphens.");
        }
    }
}
