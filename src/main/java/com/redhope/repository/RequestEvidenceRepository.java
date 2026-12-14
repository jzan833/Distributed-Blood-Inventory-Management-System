package com.redhope.repository;

import com.redhope.entity.RequestEvidence;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface RequestEvidenceRepository extends JpaRepository<RequestEvidence, Long> {
    Optional<RequestEvidence> findByRequestId(Long requestId);
}
