package com.hnp.backendofflinefirst.service;

import com.hnp.backendofflinefirst.security.Capabilities;
import com.hnp.backendofflinefirst.security.SecurityUtils;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;

/**
 * Whether the signed-in user's tablet shows an asset's history and the reference documents (V83).
 *
 * <p>The site's switch <b>and</b> the user's capability: a switch that is off hides it from
 * everyone, an administrator included, and a switch that is on shows it only to roles holding the
 * capability. Asked by the mobile API alone; the panel shows both under its own rules.
 */
@Service
@RequiredArgsConstructor
public class TabletVisibility {

    private final AppSettingsService appSettings;

    /** Past rounds and form filings of an asset, «سوابق بیشتر», and a field's previous reading. */
    public boolean showsAssetHistory() {
        return appSettings.isTabletAssetHistoryEnabled()
                && SecurityUtils.hasCapability(Capabilities.TABLET_ASSET_HISTORY);
    }

    /** Reference documents of a template, an asset, a class or a form. */
    public boolean showsDocuments() {
        return appSettings.isTabletDocumentsEnabled()
                && SecurityUtils.hasCapability(Capabilities.TABLET_DOCUMENTS);
    }

    public void requireAssetHistory() {
        if (!showsAssetHistory()) {
            throw new AccessDeniedException("Asset history is not shown on the tablet.");
        }
    }

    public void requireDocuments() {
        if (!showsDocuments()) {
            throw new AccessDeniedException("Reference documents are not shown on the tablet.");
        }
    }
}
