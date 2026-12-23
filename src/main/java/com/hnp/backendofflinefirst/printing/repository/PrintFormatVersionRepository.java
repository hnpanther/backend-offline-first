package com.hnp.backendofflinefirst.printing.repository;

import com.hnp.backendofflinefirst.printing.entity.PrintFormatVersion;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;

public interface PrintFormatVersionRepository extends JpaRepository<PrintFormatVersion, Long> {

    List<PrintFormatVersion> findByPrintFormatIdOrderByVersionNoDesc(Long printFormatId);

    List<PrintFormatVersion> findByPrintFormatIdInOrderByVersionNoDesc(Collection<Long> printFormatIds);
}
