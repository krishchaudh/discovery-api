package dev.discovery.graphql;

final class ResourceNotFound extends RuntimeException {
    ResourceNotFound(String message) {
        super(message);
    }
}
