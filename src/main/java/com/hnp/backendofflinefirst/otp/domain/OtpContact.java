package com.hnp.backendofflinefirst.otp.domain;

import com.hnp.backendofflinefirst.entity.User;

/** Where a person's code goes, shown to somebody who has proved the password and nothing more. */
public final class OtpContact {

    private OtpContact() {
    }

    /** «0912•••4567» and «a•••@plant.ir»; both when the person has both, because the receiver chooses. */
    public static String masked(User user) {
        String phone = user.getPhoneNumber() == null ? null : maskPhone(user.getPhoneNumber());
        String email = user.getEmail() == null ? null : maskEmail(user.getEmail());
        if (phone == null || email == null) {
            return phone == null ? email : phone;
        }
        return phone + " / " + email;
    }

    private static String maskPhone(String phone) {
        return phone.length() < 9 ? "•••" + phone.substring(Math.max(0, phone.length() - 2))
                : phone.substring(0, 4) + "•••" + phone.substring(phone.length() - 4);
    }

    /** The panel and the import refuse an address without a name or «@»; a row written by SQL may hold one (issue R-64). */
    private static String maskEmail(String email) {
        int at = email.lastIndexOf('@');
        if (at < 1) {
            return "•••";
        }
        return email.charAt(0) + "•••" + email.substring(at);
    }
}
