package com.redhope.repository;

import com.redhope.entity.InventoryAdjustment;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.domain.Page;
import org.springframework.data.jpa.repository.EntityGraph;

public interface InventoryAdjustmentRepository extends JpaRepository<InventoryAdjustment, Long> {
    @EntityGraph(attributePaths = {"hospital", "actor"})
    Page<InventoryAdjustment> findAllByOrderByCreatedAtDescIdDesc(Pageable pageable);
}
