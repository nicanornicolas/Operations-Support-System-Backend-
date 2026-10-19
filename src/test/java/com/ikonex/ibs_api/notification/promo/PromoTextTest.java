package com.ikonex.ibs_api.notification.promo;

import com.ikonex.ibs_api.customer.service.SmsDispatcher;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.time.LocalTime;

import static org.assertj.core.api.Assertions.assertThat;

class PromoTextTest {

    @Test
    void kenyanMobileNumbersInEveryStoredShape() {
        assertThat(PromoText.normalise("0712345678")).isEqualTo("254712345678");
        assertThat(PromoText.normalise("+254 712 345 678")).isEqualTo("254712345678");
        assertThat(PromoText.normalise("254112345678")).isEqualTo("254112345678");
        assertThat(PromoText.normalise("712345678")).isEqualTo("254712345678");
        assertThat(PromoText.normalise("0201234567")).isNull();      // landline
        assertThat(PromoText.normalise("AA:BB:CC:DD:EE:FF")).isNull(); // a MAC stored as a phone
        assertThat(PromoText.normalise(null)).isNull();
        assertThat(PromoText.local("254712345678")).isEqualTo("0712345678");
    }

    @Test
    void smsParts() {
        assertThat(PromoText.parts("a".repeat(160))).isEqualTo(1);
        assertThat(PromoText.parts("a".repeat(161))).isEqualTo(2);
        assertThat(PromoText.parts("a".repeat(306))).isEqualTo(2);
        assertThat(PromoText.parts("a".repeat(307))).isEqualTo(3);
        assertThat(PromoText.parts("€".repeat(80))).isEqualTo(1);   // extension characters count twice
        assertThat(PromoText.parts("€".repeat(81))).isEqualTo(2);
        assertThat(PromoText.parts("Offer 🎉")).isEqualTo(1);       // Unicode: 70 per SMS
        assertThat(PromoText.parts("x".repeat(70) + "🎉")).isEqualTo(2);
    }

    @Test
    void theOptOutLineIsAddedOnItsOwnLine() {
        assertThat(PromoService.fullText(" 20% off this weekend ", "To stop these messages call or WhatsApp 0712345678."))
                .isEqualTo("20% off this weekend\nTo stop these messages call or WhatsApp 0712345678.");
    }

    @Test
    void promotionsOnlyBetweenEightAndSeven() throws Exception {
        Constructor<?> ctor = SmsDispatcher.class.getDeclaredConstructors()[0];
        Object[] args = new Object[ctor.getParameterCount()];
        SmsDispatcher dispatcher = (SmsDispatcher) ctor.newInstance(args);
        ReflectionTestUtils.setField(dispatcher, "promoWindowStart", "08:00");
        ReflectionTestUtils.setField(dispatcher, "promoWindowEnd", "19:00");
        Method in = SmsDispatcher.class.getDeclaredMethod("inPromotionHours", LocalTime.class);
        in.setAccessible(true);
        assertThat((boolean) in.invoke(dispatcher, LocalTime.of(7, 59))).isFalse();
        assertThat((boolean) in.invoke(dispatcher, LocalTime.of(8, 0))).isTrue();
        assertThat((boolean) in.invoke(dispatcher, LocalTime.of(18, 59))).isTrue();
        assertThat((boolean) in.invoke(dispatcher, LocalTime.of(19, 0))).isFalse();
    }
}
