package com.veyra.notification.email;

import java.util.UUID;

/** An email provider. Another one, for example with an HTTP interface, needs only a second implementation. */
public interface EmailSender {

    /** @param id the same for every attempt, so that a provider or mail client can recognise a repeated message */
    record Email(UUID id, String to, String subject, String text) {
    }

    /** Returns once the provider has accepted the message. Any exception means that it may be tried again. */
    void send(Email email);
}
