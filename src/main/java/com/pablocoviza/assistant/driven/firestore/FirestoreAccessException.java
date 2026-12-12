package com.pablocoviza.assistant.driven.firestore;

public class FirestoreAccessException extends RuntimeException {

    public FirestoreAccessException(String message, Throwable cause) {
        super(message, cause);
    }
}
