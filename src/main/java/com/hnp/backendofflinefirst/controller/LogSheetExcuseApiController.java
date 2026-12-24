package com.hnp.backendofflinefirst.controller;

import com.hnp.backendofflinefirst.excuse.dto.ExcuseDtos;
import com.hnp.backendofflinefirst.excuse.service.ExcuseDelivery;
import com.hnp.backendofflinefirst.security.SecurityUtils;
import com.hnp.backendofflinefirst.ui.ErrorTranslator;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** The tablet's «نتوانستم انجام دهم» (V79). Whose round it is is decided by the service, per item. */
@RestController
@RequestMapping("/api/log-sheets/excuses")
@RequiredArgsConstructor
public class LogSheetExcuseApiController {

    private final ExcuseDelivery delivery;

    @PostMapping
    @PreAuthorize("hasAuthority('POST:/api/log-sheets/excuses')")
    public List<ExcuseDtos.Result> deliver(@RequestBody ExcuseDtos.Batch batch) {
        return delivery.deliver(batch.items(), SecurityUtils.currentUserId()).stream()
                .map(result -> result.error() == null ? result : new ExcuseDtos.Result(result.clientActionId(),
                        result.logSheetId(), result.outcome(), ErrorTranslator.toFa(result.error())))
                .toList();
    }
}
