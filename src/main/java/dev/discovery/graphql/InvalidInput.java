package dev.discovery.graphql;

final class InvalidInput extends RuntimeException {
    InvalidInput(String message) {
        super(message);
    }
}
