package com.hnp.backendofflinefirst.reporting.repository;

import com.hnp.backendofflinefirst.reporting.entity.CustomReportVersion;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface CustomReportVersionRepository extends JpaRepository<CustomReportVersion, Long> {

    List<CustomReportVersion> findByReportIdOrderByVersionNoDesc(Long reportId);

    Optional<CustomReportVersion> findFirstByReportIdOrderByVersionNoDesc(Long reportId);
}
