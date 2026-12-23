package com.hnp.backendofflinefirst.printing.word;

import java.util.List;

/** A Word template refused at upload; the messages are the administrator's own, in Persian. */
public class RejectedTemplateException extends IllegalArgumentException {

    private final transient List<String> problems;

    public RejectedTemplateException(String problem) {
        this(List.of(problem));
    }

    public RejectedTemplateException(List<String> problems) {
        super(String.join("\n", problems));
        this.problems = List.copyOf(problems);
    }

    public List<String> problems() {
        return problems;
    }
}
