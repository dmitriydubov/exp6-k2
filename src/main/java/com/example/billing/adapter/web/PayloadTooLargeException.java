package com.example.billing.adapter.web;

/**
 * Request body above the size limit of its endpoint; answered with {@code 413} before the body is interpreted.
 */
public class PayloadTooLargeException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public PayloadTooLargeException(long maxBytes) {
        super("Request body exceeds " + maxBytes + " bytes");
    }
}
