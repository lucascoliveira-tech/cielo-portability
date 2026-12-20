package dev.challenge.portability.application;

import java.util.UUID;

public class OperationNotFoundException extends RuntimeException {

    public OperationNotFoundException(UUID id) {
        super("Operation " + id + " was not found.");
    }
}
