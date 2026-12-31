package com.hnp.backendofflinefirst.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.hnp.backendofflinefirst.captcha.domain.IssuedCaptcha;

import java.util.Base64;

/** @param image the PNG in base64; only {@code required} is present when no picture is asked */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record CaptchaResponse(boolean required, String captchaId, String image, Integer validSeconds) {

    public static final CaptchaResponse NOT_REQUIRED = new CaptchaResponse(false, null, null, null);

    public static CaptchaResponse of(IssuedCaptcha issued) {
        return new CaptchaResponse(true, issued.id(), Base64.getEncoder().encodeToString(issued.png()), issued.validSeconds());
    }
}
