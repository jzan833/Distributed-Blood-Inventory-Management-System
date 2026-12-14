package com.redhope.repository;

import com.redhope.entity.RequestEvent;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface RequestEventRepository extends JpaRepository<RequestEvent, Long> {
    List<RequestEvent> findByRequestIdOrderByIdAsc(Long requestId);
}
