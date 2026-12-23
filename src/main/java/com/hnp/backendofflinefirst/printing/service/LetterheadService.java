package com.hnp.backendofflinefirst.printing.service;

import com.hnp.backendofflinefirst.printing.repository.PrintFileStore;
import com.hnp.backendofflinefirst.printing.word.WordImages;
import com.hnp.backendofflinefirst.security.PermissionCodes;
import com.hnp.backendofflinefirst.security.SecurityUtils;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** The organisation's name and logo at the head of every printed page; part of the panel's settings. */
@Service
@RequiredArgsConstructor
public class LetterheadService {

    private static final int MAX_LOGO_BYTES = 1024 * 1024;

    private final PrintFileStore files;
    private final WordImages images;

    public boolean editable() {
        return SecurityUtils.hasPermission(PermissionCodes.POST_SETTINGS);
    }

    public String name() {
        return files.letterhead().organisationName();
    }

    public boolean hasLogo() {
        return files.letterhead().hasLogo();
    }

    @Transactional
    public void save(String name, byte[] logo, boolean removeLogo) {
        String clean = name == null || name.isBlank() ? null : name.trim();
        if (clean != null && clean.length() > 200) {
            throw new IllegalArgumentException("نام سازمان نباید بیشتر از ۲۰۰ نویسه باشد.");
        }
        long now = System.currentTimeMillis();
        files.saveOrganisationName(clean, now);
        if (removeLogo) {
            files.saveLogo(null, null, now);
        } else if (logo != null && logo.length > 0) {
            if (logo.length > MAX_LOGO_BYTES) {
                throw new IllegalArgumentException("حجم نشان سازمان نباید بیشتر از ۱ مگابایت باشد.");
            }
            // Read and, when large, redrawn: what is stored is certainly a picture and never the raw upload's extras.
            WordImages.Prepared prepared = images.prepare(logo);
            if (prepared == null) {
                throw new IllegalArgumentException("نشان سازمان باید یک تصویر PNG یا JPG سالم باشد.");
            }
            files.saveLogo(prepared.content(), "image/" + prepared.extension(), now);
        }
    }
}
