package com.hnp.backendofflinefirst.otp.domain;

import com.hnp.backendofflinefirst.entity.User;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class OtpMessageTest {

    @Test
    void theTextAnAdministratorStartsFromIsValidAndFillsEveryMarker() {
        assertThatCode(() -> OtpMessage.validate(OtpMessage.DEFAULT)).doesNotThrowAnyException();
        assertThat(OtpMessage.fill(OtpMessage.DEFAULT, "علی رضایی", "012345", 2))
                .isEqualTo("کاربر گرامی علی رضایی\nکد ورود شما: 012345\nاعتبار: 2 دقیقه");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "  ", "کد ندارد", "{code} و {code}", "{code} {password}", "{Code}"})
    void aTextTheCodeCouldNotBeReadFromIsRefused(String text) {
        assertThatThrownBy(() -> OtpMessage.validate(text)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aTextOverTheLimitIsRefused() {
        assertThatThrownBy(() -> OtpMessage.validate("{code}" + "ا".repeat(OtpMessage.MAX_LENGTH)))
                .hasMessageContaining("at most 500");
    }

    @Test
    void aMarkerOrADollarInsideANameIsLeftAsText() {
        assertThat(OtpMessage.fill("{name}: {code}", "$1 {code}", "111222", 2)).isEqualTo("$1 {code}: 111222");
    }

    @Test
    void theContactIsShownWithoutItsMiddle() {
        User user = new User();
        user.setPhoneNumber("09121234567");
        assertThat(OtpContact.masked(user)).isEqualTo("0912•••4567");
        user.setEmail("a.rezaei@plant.ir");
        assertThat(OtpContact.masked(user)).isEqualTo("0912•••4567 / a•••@plant.ir");
        user.setPhoneNumber("1234");
        assertThat(OtpContact.masked(user)).startsWith("•••34 /");
        user.setPhoneNumber(null);
        for (String written : new String[]{"", " ", "plant.ir", "@plant.ir"}) {
            user.setEmail(written);
            assertThat(OtpContact.masked(user)).as("written by SQL: «%s»", written).isEqualTo("•••");
        }
    }
}
