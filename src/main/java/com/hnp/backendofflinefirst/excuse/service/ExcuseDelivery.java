package com.hnp.backendofflinefirst.excuse.service;

import com.hnp.backendofflinefirst.domain.BatchTooLargeException;
import com.hnp.backendofflinefirst.excuse.domain.ExcuseSource;
import com.hnp.backendofflinefirst.excuse.domain.ExcuseText;
import com.hnp.backendofflinefirst.excuse.dto.ExcuseDtos;
import com.hnp.backendofflinefirst.excuse.entity.LogSheetExcuse;
import com.hnp.backendofflinefirst.excuse.repository.LogSheetExcuseRepository;
import com.hnp.backendofflinefirst.service.LogSheetService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Optional;

/**
 * «نتوانستم انجام دهم» from tablets: a batch of independent items, each in a transaction of its own,
 * each answered. The key makes a repeated delivery harmless.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class ExcuseDelivery {

    private final RoundExcuses roundExcuses;
    private final LogSheetExcuseRepository excuses;

    @Value("${app.sync.batch-max-items}")
    private int batchMaxItems = 500;

    /** Deliberately not transactional: one item that fails must not undo the others. */
    public List<ExcuseDtos.Result> deliver(List<ExcuseDtos.Request> items, Long userId) {
        if (items == null) {
            return List.of();
        }
        BatchTooLargeException.check(items.size(), batchMaxItems);
        return items.stream().map(item -> deliverOne(item, userId)).toList();
    }

    private ExcuseDtos.Result deliverOne(ExcuseDtos.Request item, Long userId) {
        if (item == null || item.logSheetId() == null || item.clientActionId() == null
                || item.clientActionId().isBlank() || item.clientActionId().length() > 255) {
            return result(item, "ERROR", "Log sheet server id was not provided.");
        }
        try {
            Optional<LogSheetExcuse> delivered = excuses.findFirstByClientActionId(item.clientActionId());
            if (delivered.isPresent()) {
                boolean same = delivered.get().getLogSheetId().equals(item.logSheetId())
                        && delivered.get().getRequestedByUserId().equals(userId);
                return same ? result(item, "DUPLICATE", null) : result(item, "ERROR", "Delivery key already used.");
            }
            if (!roundExcuses.isRound(item.logSheetId(), item.roundKey())) {
                return result(item, "REFUSED", "Log sheet not found.");
            }
            boolean asked = roundExcuses.notDone(item.logSheetId(), ExcuseText.delivered(item.reasonCode(), item.comment()),
                    new RoundExcuses.Speaker(userId, ExcuseSource.MOBILE, item.deviceAt(), item.clientActionId()));
            return result(item, asked ? "RECORDED" : "DUPLICATE", null);
        } catch (IllegalStateException | IllegalArgumentException | AccessDeniedException refused) {
            return result(item, "REFUSED", refused.getMessage());
        } catch (RuntimeException e) {
            log.error("Excuse for log sheet {} could not be recorded: {}", item.logSheetId(), e.getMessage(), e);
            return result(item, LogSheetService.isRetryableStorageFailure(e) ? "RETRY_LATER" : "ERROR",
                    "This log sheet could not be processed.");
        }
    }

    private static ExcuseDtos.Result result(ExcuseDtos.Request item, String outcome, String error) {
        return new ExcuseDtos.Result(item == null ? null : item.clientActionId(),
                item == null ? null : item.logSheetId(), outcome, error);
    }
}
