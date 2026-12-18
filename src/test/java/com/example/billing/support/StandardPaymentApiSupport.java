package com.example.billing.support;

import java.util.Map;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * Payment stand with the standard test properties; its test classes share one application context.
 */
public abstract class StandardPaymentApiSupport extends PaymentApiSupport {

    @DynamicPropertySource
    static void standardProperties(DynamicPropertyRegistry registry) {
        registerProperties(registry, Map.of());
    }
}
