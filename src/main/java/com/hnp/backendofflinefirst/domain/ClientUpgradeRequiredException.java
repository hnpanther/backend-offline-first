package com.hnp.backendofflinefirst.domain;

/**
 * A new filing needs a tablet that understands the form's layout. 409, not 400: the answers are
 * not wrong, and retrying the same build will not make them acceptable.
 */
public class ClientUpgradeRequiredException extends RuntimeException {

    public static final String CODE = "CLIENT_UPGRADE_REQUIRED";

    public ClientUpgradeRequiredException(String message) {
        super(message);
    }
}
