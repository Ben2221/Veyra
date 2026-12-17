package com.veyra.platform.messaging;

/** Retrying cannot help, so the message goes to the dead letter topic at once. */
public class UnprocessableMessageException extends IllegalStateException {

    public UnprocessableMessageException(String message) {
        super(message);
    }

    public UnprocessableMessageException(String message, Throwable cause) {
        super(message, cause);
    }
}
