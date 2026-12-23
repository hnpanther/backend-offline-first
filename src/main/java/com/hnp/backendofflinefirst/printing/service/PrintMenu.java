package com.hnp.backendofflinefirst.printing.service;

import com.hnp.backendofflinefirst.entity.FormSubmission;
import com.hnp.backendofflinefirst.entity.LogSheet;
import com.hnp.backendofflinefirst.printing.PrintProperties;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * What the two record pages ask before drawing a print button: {@code @printMenu.forFiling(submission)}.
 * An empty list draws nothing, and it is empty whenever printing is off or the owner has no format.
 */
@Component("printMenu")
@RequiredArgsConstructor
public class PrintMenu {

    private final PrintProperties properties;
    private final PrintFormatService formats;

    public boolean isEnabled() {
        return properties.isEnabled();
    }

    public List<PrintFormatService.Option> forFiling(FormSubmission filing) {
        return formats.options(PrintService.ownerOf(filing));
    }

    public List<PrintFormatService.Option> forRound(LogSheet sheet) {
        return formats.options(PrintService.ownerOf(sheet));
    }
}
