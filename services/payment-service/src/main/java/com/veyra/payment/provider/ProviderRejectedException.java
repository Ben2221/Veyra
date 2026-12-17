package com.veyra.payment.provider;

/** The provider refused, and would refuse again. */
public class ProviderRejectedException extends RuntimeException {

    public ProviderRejectedException(String message, Throwable cause) {
        super(message, cause);
    }
}
