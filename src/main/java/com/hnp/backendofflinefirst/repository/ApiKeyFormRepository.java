package com.hnp.backendofflinefirst.repository;

import com.hnp.backendofflinefirst.entity.ApiKeyForm;
import com.hnp.backendofflinefirst.entity.ApiKeyFormId;
import java.util.Collection;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ApiKeyFormRepository extends JpaRepository<ApiKeyForm, ApiKeyFormId> {

    List<ApiKeyForm> findByApiKeyId(Long apiKeyId);

    /** Every key's forms for one page of the key list — one statement, not one per key. */
    List<ApiKeyForm> findByApiKeyIdIn(Collection<Long> apiKeyIds);
}
