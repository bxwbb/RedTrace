package io.github.bxwbb.storage;

public class DataDoesNotExistException extends RuntimeException {
    public DataDoesNotExistException(String message) {
        super(message);
    }
}
