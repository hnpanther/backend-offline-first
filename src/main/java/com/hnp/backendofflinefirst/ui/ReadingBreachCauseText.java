package com.hnp.backendofflinefirst.ui;

import com.hnp.backendofflinefirst.domain.ReadingBreachCause;
import org.springframework.stereotype.Component;

/**
 * The Persian cause shown beside a value on an alarm. Templates call it as
 * {@code @readingBreachCause.labelOf}.
 */
@Component("readingBreachCause")
public class ReadingBreachCauseText {

    public String labelOf(String code) {
        return ReadingBreachCause.labelOf(code);
    }
}
