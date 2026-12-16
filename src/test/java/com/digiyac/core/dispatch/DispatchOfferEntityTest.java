package com.digiyac.core.dispatch;

import com.digiyac.core.dispatch.entity.DispatchOfferEntity;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DispatchOfferEntityTest {

    @Test
    void offerTransitionsSupportAcceptRejectExpireAndCancel() {
        DispatchOfferEntity offer = new DispatchOfferEntity(
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID(),
                1,
                1,
                Instant.now().plusSeconds(20)
        );

        assertThat(offer.getStatus()).isEqualTo(OfferStatus.PENDING);
        offer.accept();
        assertThat(offer.getStatus()).isEqualTo(OfferStatus.ACCEPTED);
        assertThat(offer.getRespondedAt()).isNotNull();
    }

    @Test
    void onlyPendingOfferCanBeRejected() {
        DispatchOfferEntity offer = new DispatchOfferEntity(
                UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                1, 1, Instant.now().plusSeconds(20));
        offer.reject();

        assertThat(offer.getStatus()).isEqualTo(OfferStatus.REJECTED);
        assertThatThrownBy(offer::accept)
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void expirationAndCancellationAreIdempotentForResolvedOffers() {
        DispatchOfferEntity expired = new DispatchOfferEntity(
                UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                1, 1, Instant.now().plusSeconds(20));
        expired.expire();
        expired.expire();
        assertThat(expired.getStatus()).isEqualTo(OfferStatus.EXPIRED);

        DispatchOfferEntity cancelled = new DispatchOfferEntity(
                UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                1, 1, Instant.now().plusSeconds(20));
        cancelled.cancel();
        assertThat(cancelled.getStatus()).isEqualTo(OfferStatus.CANCELLED);
    }
}
