package com.digiyac.core.common;

import java.net.URI;
import java.util.Base64;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Validates user-supplied image references against strict HTTPS or bounded raster data-URL allowlists.
 */
public final class ImageUrlValidator {

    public static final int MAX_HTTPS_URL_LENGTH = 2_048;
    public static final int MAX_DATA_URL_LENGTH = 524_288;
    private static final Pattern RASTER_DATA_URL_PREFIX =
            Pattern.compile("^data:image/(jpeg|jpg|png|webp);base64,", Pattern.CASE_INSENSITIVE);

    private ImageUrlValidator() {
    }

    public static String validate(String rawUrl, String fieldName) {
        if (rawUrl == null || rawUrl.isBlank()) {
            throw new IllegalArgumentException(fieldName + " is required");
        }
        String value = rawUrl.trim();
        String lower = value.toLowerCase(Locale.ROOT);

        if (lower.startsWith("data:")) {
            if (value.length() > MAX_DATA_URL_LENGTH) {
                throw new IllegalArgumentException(fieldName + " data URL exceeds maximum allowed size");
            }
            var matcher = RASTER_DATA_URL_PREFIX.matcher(value);
            if (!matcher.find()) {
                throw new IllegalArgumentException(
                        fieldName + " must be an HTTPS URL or base64 JPEG/PNG/WEBP image data URL");
            }
            String base64Payload = value.substring(matcher.end());
            if (base64Payload.isBlank()) {
                throw new IllegalArgumentException(fieldName + " data URL payload is empty");
            }
            try {
                Base64.getDecoder().decode(base64Payload);
            } catch (IllegalArgumentException ex) {
                throw new IllegalArgumentException(fieldName + " contains invalid base64 image data");
            }
            return value;
        }

        if (value.length() > MAX_HTTPS_URL_LENGTH) {
            throw new IllegalArgumentException(fieldName + " URL exceeds maximum allowed length");
        }
        if (!lower.startsWith("https://")) {
            throw new IllegalArgumentException(
                    fieldName + " must be an HTTPS URL or base64 JPEG/PNG/WEBP image data URL");
        }
        try {
            URI uri = URI.create(value);
            if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null || uri.getHost().isBlank()) {
                throw new IllegalArgumentException(fieldName + " must be a valid HTTPS URL");
            }
        } catch (IllegalArgumentException ex) {
            throw new IllegalArgumentException(fieldName + " must be a valid HTTPS URL");
        }
        return value;
    }
}
