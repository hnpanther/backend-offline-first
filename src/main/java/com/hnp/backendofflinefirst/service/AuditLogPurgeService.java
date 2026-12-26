package com.hnp.backendofflinefirst.service;

import com.hnp.backendofflinefirst.repository.AuditLogRepository;
import com.hnp.backendofflinefirst.repository.DeviceDataPurgeRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** One transactional batch delete per call (used from background purge thread). */
@Service
@RequiredArgsConstructor
public class AuditLogPurgeService {

    private final AuditLogRepository auditLogRepository;
    private final DeviceDataPurgeRepository deviceDataPurgeRepository;

    @Transactional
    public int deleteBatchBefore(long cutoff, int limit) {
        return auditLogRepository.deleteBatchBefore(cutoff, limit);
    }

    /** The tablets' reports of removed work (V77), kept as long as the audit log is (issue R-54). */
    @Transactional
    public int deleteDeviceReportsBefore(long cutoff, int limit) {
        return deviceDataPurgeRepository.deleteBatchBefore(cutoff, limit);
    }
}
