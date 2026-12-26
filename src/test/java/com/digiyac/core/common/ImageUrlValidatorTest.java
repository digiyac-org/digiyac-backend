package com.digiyac.core.common;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ImageUrlValidatorTest {

    @Test
    void allowsHttpsAndBoundedRasterBase64DataUrls() {
        assertThat(ImageUrlValidator.validate("https://cdn.digiyac.gh/kyc/id.jpg", "idDocumentUrl"))
                .isEqualTo("https://cdn.digiyac.gh/kyc/id.jpg");
        assertThat(ImageUrlValidator.validate("data:image/jpeg;base64,/9j/4AAQ", "liveSelfieUrl"))
                .isEqualTo("data:image/jpeg;base64,/9j/4AAQ");
        assertThat(ImageUrlValidator.validate("data:image/png;base64,iVBORw0KGgo=", "pickupPhotoUrl"))
                .isEqualTo("data:image/png;base64,iVBORw0KGgo=");
        assertThat(ImageUrlValidator.validate("data:image/webp;base64,UklGRg==", "pickupPhotoUrl"))
                .isEqualTo("data:image/webp;base64,UklGRg==");
    }

    @Test
    void rejectsUnsafeSchemesSvgDataUrlsAndOversizedValues() {
        assertThatThrownBy(() -> ImageUrlValidator.validate("javascript:alert(1)", "pickupPhotoUrl"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ImageUrlValidator.validate("http://example.com/photo.jpg", "pickupPhotoUrl"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ImageUrlValidator.validate("data:text/html;base64,PHNjcmlwdD4=", "idDocumentUrl"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ImageUrlValidator.validate("data:image/svg+xml;base64,PHN2Zz4=", "liveSelfieUrl"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ImageUrlValidator.validate(
                "https://cdn.digiyac.gh/" + "a".repeat(ImageUrlValidator.MAX_HTTPS_URL_LENGTH), "pickupPhotoUrl"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ImageUrlValidator.validate(
                "data:image/png;base64," + "A".repeat(ImageUrlValidator.MAX_DATA_URL_LENGTH), "pickupPhotoUrl"))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
