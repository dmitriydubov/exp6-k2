package com.example.billing.adapter.web;

import com.example.billing.application.BillingException;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.io.InputStream;
import org.springframework.util.unit.DataSize;

/**
 * Reads the raw body of a gateway notification within a size limit: a declared {@code Content-Length} above the limit
 * is refused before reading, a body without a declared length is read up to one byte past the limit.
 */
public class WebhookBodyReader {

    private final int maxBytes;

    public WebhookBodyReader(DataSize maxSize) {
        this.maxBytes = Math.toIntExact(maxSize.toBytes());
    }

    public byte[] read(HttpServletRequest request) {
        if (request.getContentLengthLong() > maxBytes) {
            throw new PayloadTooLargeException(maxBytes);
        }
        byte[] body = readAtMost(request, maxBytes + 1);
        if (body.length > maxBytes) {
            throw new PayloadTooLargeException(maxBytes);
        }
        return body;
    }

    private static byte[] readAtMost(HttpServletRequest request, int limit) {
        try (InputStream in = request.getInputStream()) {
            return in.readNBytes(limit);
        } catch (IOException ex) {
            throw BillingException.invalid("body", ex);
        }
    }
}
