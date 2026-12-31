package com.hnp.backendofflinefirst.domain;

import java.util.Arrays;
import java.util.EnumSet;
import java.util.Set;

/** At which doors an extra step of a sign-in is asked: the captcha, or the one-time code. */
public enum SignInScope {
    NONE("هیچ‌کدام"),
    PANEL("فقط پنل", SignInChannel.PANEL),
    TABLET("فقط تبلت", SignInChannel.TABLET),
    BOTH("پنل و تبلت", SignInChannel.PANEL, SignInChannel.TABLET);

    private final String label;
    private final Set<SignInChannel> channels = EnumSet.noneOf(SignInChannel.class);

    SignInScope(String label, SignInChannel... channels) {
        this.label = label;
        this.channels.addAll(Arrays.asList(channels));
    }

    public String getLabel() {
        return label;
    }

    public boolean covers(SignInChannel channel) {
        return channels.contains(channel);
    }

    /** A stored value nobody can read asks nothing: it must not close every door. */
    public static SignInScope ofStored(String stored) {
        return Arrays.stream(values()).filter(scope -> scope.name().equals(stored)).findFirst().orElse(NONE);
    }
}
