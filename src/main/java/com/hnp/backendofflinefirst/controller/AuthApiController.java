package com.hnp.backendofflinefirst.controller;

import com.hnp.backendofflinefirst.captcha.service.CaptchaException;
import com.hnp.backendofflinefirst.captcha.service.CaptchaGate;
import com.hnp.backendofflinefirst.domain.ClientFeatures;
import com.hnp.backendofflinefirst.domain.ClientUpgradeRequiredException;
import com.hnp.backendofflinefirst.dto.ApiErrorResponse;
import com.hnp.backendofflinefirst.dto.CaptchaResponse;
import com.hnp.backendofflinefirst.dto.LoginRequest;
import com.hnp.backendofflinefirst.dto.LoginResponse;
import com.hnp.backendofflinefirst.dto.OtpRequest;
import com.hnp.backendofflinefirst.dto.OtpRequiredResponse;
import com.hnp.backendofflinefirst.dto.device.DeviceDtos;
import com.hnp.backendofflinefirst.otp.domain.OtpChallenge;
import com.hnp.backendofflinefirst.domain.SignInChannel;
import com.hnp.backendofflinefirst.otp.service.OtpSignIn;
import com.hnp.backendofflinefirst.otp.service.OtpSignInException;
import com.hnp.backendofflinefirst.security.AppUserDetails;
import com.hnp.backendofflinefirst.security.AppUserDetailsService;
import com.hnp.backendofflinefirst.security.ClientAddressResolver;
import com.hnp.backendofflinefirst.security.JwtService;
import com.hnp.backendofflinefirst.service.ApiSessionService;
import com.hnp.backendofflinefirst.service.DeviceAuthException;
import com.hnp.backendofflinefirst.service.DeviceEnrollmentService;
import com.hnp.backendofflinefirst.ui.ErrorTranslator;
import com.hnp.backendofflinefirst.ui.FaMessages;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.List;

@RestController
@RequestMapping("/api/auth")
@RequiredArgsConstructor
public class AuthApiController {

    private final AuthenticationManager authenticationManager;
    private final JwtService jwtService;
    private final ApiSessionService apiSessionService;
    private final DeviceEnrollmentService deviceEnrollmentService;
    private final ClientAddressResolver clientAddressResolver;
    private final OtpSignIn otpSignIn;
    private final AppUserDetailsService userDetailsService;
    private final CaptchaGate captchaGate;

    /**
     * Logs a user in on a tablet.
     *
     * <h2>With device enrolment on</h2>
     *
     * <p>The device proof is checked <b>before</b> the password. An unenrolled or revoked device
     * is refused with a device error whatever password it sent, so trying passwords from a
     * device that is not allowed in reveals nothing about any account — and costs that account
     * no lockout strike either, because the password is never evaluated.
     *
     * <p>With it off, none of the device fields is read and this is the login it always was.
     *
     * <h2>With the captcha asked on tablets (V86)</h2>
     *
     * <p>Device, then the app's age, then the picture, then the password. The device comes first
     * because its refusal is what the app's one silent retry answers, and a picture already used up
     * would make that retry fail. A wrong picture costs the account no lockout strike.
     */
    @PostMapping("/login")
    public ResponseEntity<?> login(@RequestBody LoginRequest request, HttpServletRequest httpRequest) {
        Long deviceId = null;
        if (deviceEnrollmentService.isEnabled()) {
            try {
                deviceId = deviceEnrollmentService.authorizeLogin(request.getDeviceId(),
                        request.getNonce(), request.getSignature(), request.getUsername(),
                        System.currentTimeMillis());
            } catch (DeviceAuthException e) {
                return deviceError(e);
            }
        }
        String features = httpRequest.getHeader(ClientFeatures.HEADER);
        if (captchaGate.isAsked(SignInChannel.TABLET) && !ClientFeatures.supportsCaptcha(features)) {
            throw new ClientUpgradeRequiredException("Signing in with a captcha needs a newer app.");
        }
        try {
            captchaGate.check(SignInChannel.TABLET, request.getCaptchaId(), request.getCaptchaAnswer());
            Authentication auth = authenticationManager.authenticate(
                    new UsernamePasswordAuthenticationToken(request.getUsername(), request.getPassword()));
            if (mustChangePassword(auth)) {
                // Issue R-12: a published password opens no tablet session. The change happens in
                // the panel, which is where an administrator account is set up anyway.
                return ResponseEntity.status(HttpStatus.FORBIDDEN).body(new ApiErrorResponse(
                        FaMessages.passwordChangeRequiredBeforeAppLogin(), PASSWORD_CHANGE_REQUIRED));
            }
            if (!(auth.getPrincipal() instanceof AppUserDetails user)) {
                return ResponseEntity.ok().build();
            }
            if (otpSignIn.isRequiredFor(user.getUser(), SignInChannel.TABLET)) {
                if (!ClientFeatures.supportsSignInCode(features)) {
                    // Before a message is sent: this app has no place to type its code.
                    throw new ClientUpgradeRequiredException("Signing in with a one-time code needs a newer app.");
                }
                return ResponseEntity.accepted().body(OtpRequiredResponse.of(
                        otpSignIn.start(user.getUser(), SignInChannel.TABLET, deviceId), System.currentTimeMillis()));
            }
            return ResponseEntity.ok(openSession(user, request.getDeviceLabel(), httpRequest, deviceId));
        } catch (CaptchaException e) {
            // 400 and not 401, which an app reads as a wrong password.
            return ResponseEntity.badRequest().body(
                    new ApiErrorResponse(ErrorTranslator.toFa(e.getMessage()), "CAPTCHA_" + e.reason().name()));
        } catch (OtpSignInException e) {
            return otpError(e);
        } catch (AuthenticationException e) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(new ApiErrorResponse(ErrorTranslator.toFa(e.getMessage())));
        } catch (DeviceAuthException e) {
            // The device was revoked between the proof check and the session insert.
            return deviceError(e);
        }
    }

    /**
     * Whether this server asks for a picture before a password, and the picture. Asked by the login page
     * of the app; an open session, offline work and its delivery know nothing of it.
     */
    @PostMapping("/captcha")
    public CaptchaResponse captcha(HttpServletRequest httpRequest) {
        return captchaGate.isAsked(SignInChannel.TABLET)
                ? CaptchaResponse.of(captchaGate.issue(SignInChannel.TABLET, clientAddressResolver.resolve(httpRequest)))
                : CaptchaResponse.NOT_REQUIRED;
    }

    /**
     * The second step for a person with a one-time code (V82): the answer is the sign-in's own.
     *
     * <p>The device proved itself with the password, and the sign-in carries its id;
     * {@code register} still refuses it when it was revoked since.
     */
    @PostMapping("/otp")
    public ResponseEntity<?> signInWithCode(@RequestBody OtpRequest request, HttpServletRequest httpRequest) {
        try {
            OtpChallenge done = otpSignIn.verify(request.challengeId(), SignInChannel.TABLET, request.otpCode());
            if (done.deviceId() == null && deviceEnrollmentService.isEnabled()) {
                throw OtpSignInException.ended();
            }
            return ResponseEntity.ok(openSession(activeUser(done), request.deviceLabel(), httpRequest, done.deviceId()));
        } catch (OtpSignInException e) {
            return otpError(e);
        } catch (DeviceAuthException e) {
            return deviceError(e);
        }
    }

    /**
     * Another code for the same sign-in, a minute after the last. A device revoked meanwhile gets no
     * message (issue R-61): the sign-in is over, and the password step then says what is wrong with it.
     */
    @PostMapping("/otp/resend")
    public ResponseEntity<?> resendCode(@RequestBody OtpRequest request) {
        try {
            OtpChallenge waiting = otpSignIn.find(request.challengeId(), SignInChannel.TABLET);
            if (!deviceEnrollmentService.mayStillSignIn(waiting.deviceId())) {
                throw OtpSignInException.ended();
            }
            return ResponseEntity.accepted().body(OtpRequiredResponse.of(otpSignIn.resend(request.challengeId(),
                    SignInChannel.TABLET, activeUser(waiting).getUser()), System.currentTimeMillis()));
        } catch (OtpSignInException e) {
            return otpError(e);
        }
    }

    /** Read again: the account may have been closed while its code was on the way. */
    private AppUserDetails activeUser(OtpChallenge challenge) {
        return userDetailsService.loadById(challenge.userId()).filter(AppUserDetails::isEnabled)
                .orElseThrow(OtpSignInException::ended);
    }

    /** {@code OTP_…} codes are what the app branches on. A failed send is not 503, which a tablet reads as «no server». */
    private static ResponseEntity<ApiErrorResponse> otpError(OtpSignInException e) {
        HttpStatus status = switch (e.reason()) {
            case TOO_SOON, LIMITED -> HttpStatus.TOO_MANY_REQUESTS;
            case NOT_SENT -> HttpStatus.FAILED_DEPENDENCY;
            default -> HttpStatus.UNAUTHORIZED;
        };
        return ResponseEntity.status(status).body(
                new ApiErrorResponse(ErrorTranslator.toFa(e.getMessage()), "OTP_" + e.reason().name()));
    }

    /**
     * A nonce for an enrolled device to sign at login — or, with enrolment off, just
     * {@code {"enforced": false}}, which tells the tablet to log in as it always has.
     */
    @PostMapping("/challenge")
    public DeviceDtos.ChallengeResponse challenge(@RequestBody DeviceDtos.ChallengeRequest request) {
        return deviceEnrollmentService.issueChallenge(request.deviceId(), request.keyFingerprint(),
                System.currentTimeMillis());
    }

    private LoginResponse openSession(AppUserDetails user, String deviceLabel,
                                      HttpServletRequest httpRequest, Long deviceId) {
        List<String> roles = new ArrayList<>(user.getRoleCodes());
        List<String> permissions = user.getAuthorities().stream()
                .map(a -> a.getAuthority())
                .toList();
        JwtService.JwtToken token = jwtService.issueToken(user);
        // Registering also supersedes any session the user still holds on another device.
        apiSessionService.register(user, token, deviceLabel,
                httpRequest.getHeader(HttpHeaders.USER_AGENT), clientAddressResolver.resolve(httpRequest), deviceId);
        return new LoginResponse(
                user.getUsername(),
                user.getUser().getFullName(),
                roles,
                permissions,
                token.accessToken(),
                "Bearer",
                token.expiresAt(),
                System.currentTimeMillis()
        );
    }

    /** The stable code of a login refused until the shipped password is changed. Never reworded. */
    static final String PASSWORD_CHANGE_REQUIRED = "PASSWORD_CHANGE_REQUIRED";

    private static boolean mustChangePassword(Authentication auth) {
        return auth.getPrincipal() instanceof AppUserDetails user
                && user.getUser() != null
                && user.getUser().isMustChangePassword();
    }

    static ResponseEntity<DeviceDtos.ErrorResponse> deviceError(DeviceAuthException e) {
        return ResponseEntity.status(e.getError().status()).body(DeviceDtos.ErrorResponse.of(e));
    }

}
