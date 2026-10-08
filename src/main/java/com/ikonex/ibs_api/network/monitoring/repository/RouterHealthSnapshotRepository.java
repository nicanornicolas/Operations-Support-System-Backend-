package com.ikonex.ibs_api.network.monitoring.repository;

import com.ikonex.ibs_api.network.monitoring.entity.RouterHealthSnapshot;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import java.util.List;

@Repository
public interface RouterHealthSnapshotRepository extends JpaRepository<RouterHealthSnapshot, Long> {

    @Query("SELECT r FROM RouterHealthSnapshot r WHERE r.routerId = :routerId ORDER BY r.createdAt DESC")
    List<RouterHealthSnapshot> findLatestByRouterId(@Param("routerId") Long routerId, Pageable pageable);

    @Query("SELECT r FROM RouterHealthSnapshot r WHERE r.routerId = :routerId ORDER BY r.createdAt DESC")
    Page<RouterHealthSnapshot> findByRouterId(@Param("routerId") Long routerId, Pageable pageable);

    /** The last snapshot with real readings; outage rows (reachable = false) are skipped. */
    @Query(value = "SELECT * FROM router_health_snapshots WHERE router_id = :routerId AND reachable ORDER BY created_at DESC LIMIT 1", nativeQuery = true)
    RouterHealthSnapshot findLatestByRouterId(@Param("routerId") Long routerId);
}