package com.veyra.payment.provider;

/** The provider did not answer, so nobody knows whether the call had an effect. */
public class ProviderUnavailableException extends RuntimeException {

    public ProviderUnavailableException(String message, Throwable cause) {
        super(message, cause);
    }
}
