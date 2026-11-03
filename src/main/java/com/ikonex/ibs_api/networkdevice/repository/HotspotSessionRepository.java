package com.ikonex.ibs_api.networkdevice.repository;

import com.ikonex.ibs_api.networkdevice.entity.HotspotSession;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

@Repository
public interface HotspotSessionRepository extends JpaRepository<HotspotSession, Long>, JpaSpecificationExecutor<HotspotSession> {

    /** The session ending last, when a device holds more than one (it paid again). */
    Optional<HotspotSession> findFirstByMacAddressAndSessionStatusAndExpiresAtAfterOrderByExpiresAtDesc(
            String macAddress, String sessionStatus, LocalDateTime now);

    @Query("SELECT s FROM HotspotSession s WHERE s.payerPhone = :phone " +
           "AND s.sessionStatus = 'PENDING' ORDER BY s.createdAt DESC")
    List<HotspotSession> findPendingByPayerPhone(String phone);

    Optional<HotspotSession> findByMpesaReference(String mpesaReference);

    Optional<HotspotSession> findFirstByPaymentIdAndVoucherType(java.util.UUID paymentId, String voucherType);

    Optional<HotspotSession> findFirstByVoucherCodeOrderByCreatedAtDesc(String voucherCode);

    /** The voucher rows for a code, newest first, locked: two redemptions of one code run one after the other. */
    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT s FROM HotspotSession s WHERE s.voucherCode = :code ORDER BY s.createdAt DESC")
    List<HotspotSession> lockByVoucherCode(@Param("code") String code);

    Optional<HotspotSession> findFirstByVoucherCodeIgnoreCaseOrderByCreatedAtDesc(String voucherCode);

    // The casts give a null parameter a text type. Without them PostgreSQL receives an untyped
    // null, reads UPPER(null) as upper(bytea) and fails the whole query: every accounting
    // record whose username is a voucher code (cleanMac = null) was rejected.
    @Query("""
            SELECT s FROM HotspotSession s
            WHERE (CAST(:identifier AS string) IS NOT NULL AND (
                UPPER(s.voucherCode) = UPPER(CAST(:identifier AS string))
                OR s.clientPhone = CAST(:identifier AS string)
                OR s.payerPhone = CAST(:identifier AS string)
            ))
            OR (CAST(:cleanMac AS string) IS NOT NULL AND UPPER(s.macAddress) = UPPER(CAST(:cleanMac AS string)))
            ORDER BY
                CASE s.sessionStatus
                    WHEN 'ACTIVE' THEN 1
                    WHEN 'PENDING' THEN 2
                    ELSE 3
                END,
                s.createdAt DESC
            """)
    List<HotspotSession> findSessionsByAccountingIdentifier(
            @Param("identifier") String identifier,
            @Param("cleanMac") String cleanMac);

    /**
     * MAC-only lookup for the accounting fallback, restricted to ACTIVE sessions.
     *
     * Deliberately narrower than {@link #findSessionsByAccountingIdentifier}. A MAC is not
     * a unique user: it roams between subscribers and between tenants' hotspots, and every
     * hotspot records one. Without the ACTIVE restriction the fallback can attach byte
     * counters to a finished session from an earlier day, and a Stop record would then flip
     * that stale session to DISCONNECTED. ACTIVE-only means a late or replayed Stop simply
     * finds nothing, which is the safe direction to fail.
     */
    @Query("""
            SELECT s FROM HotspotSession s
            WHERE UPPER(s.macAddress) = UPPER(:cleanMac)
              AND s.sessionStatus = 'ACTIVE'
            ORDER BY s.createdAt DESC
            """)
    List<HotspotSession> findActiveSessionsByMacAddress(@Param("cleanMac") String cleanMac);

    List<HotspotSession> findByDeviceIdOrderByCreatedAtDesc(Long deviceId);

    List<HotspotSession> findByMacAddressOrderByCreatedAtDesc(String macAddress);

    List<HotspotSession> findByClientPhoneOrderByCreatedAtDesc(String clientPhone);

    @Query("SELECT s FROM HotspotSession s WHERE s.sessionStatus = 'ACTIVE' " +
           "AND s.expiresAt <= :threshold")
    List<HotspotSession> findSessionsExpiringSoon(LocalDateTime threshold);

    @Query("SELECT COUNT(s) FROM HotspotSession s WHERE s.sessionStatus = 'ACTIVE' " +
           "AND s.clientPhone = :phone AND s.expiresAt > :now AND s.macAddress <> :mac")
    long countActiveSessionsForPhoneExcludingMac(
            @Param("phone") String phone,
            @Param("mac") String mac,
            @Param("now") LocalDateTime now);

    @Modifying
    @Query("UPDATE HotspotSession s SET s.sessionStatus = 'FAILED' " +
           "WHERE s.sessionStatus = 'PENDING' AND s.payerPhone = :phone AND s.macAddress = :mac")
    int markPendingSessionsFailedForPhoneAndMac(
            @Param("phone") String phone,
            @Param("mac") String mac);

    List<HotspotSession> findByStationIdAndCompanyId(String stationId, String companyId);

    long countBySessionStatus(String sessionStatus);
    long countByDeviceId(Long deviceId);
    long countByDeviceIdAndSessionStatus(Long deviceId, String sessionStatus);
    long countByClientPhoneAndSessionStatus(String clientPhone, String sessionStatus);

    @Query("""
            SELECT COALESCE(SUM(s.dataUploadedBytes), 0), COALESCE(SUM(s.dataDownloadedBytes), 0)
            FROM HotspotSession s
            WHERE (:deviceId IS NULL OR s.device.id = :deviceId)
            AND (:clientPhone IS NULL OR s.clientPhone = :clientPhone)
            """)
    Object[] sumUsage(@Param("deviceId") Long deviceId, @Param("clientPhone") String clientPhone);

    @Query("""
            SELECT COUNT(DISTINCT s.voucherBatchId)
            FROM HotspotSession s
            WHERE s.voucherCode IS NOT NULL AND s.voucherCode <> ''
            AND s.voucherBatchId IS NOT NULL AND s.voucherBatchId <> ''
            AND (:stationId IS NULL OR s.stationId = :stationId)
            AND (:companyId IS NULL OR s.companyId = :companyId)
            """)
    long countDistinctVoucherBatchIds(@Param("stationId") String stationId, @Param("companyId") String companyId);

    /**
     * Distinct batches for voucher statistics. Window is [windowStart, windowEnd)
     * on created_at (EAT wall clock); callers pass wide sentinels instead of null
     * so no timestamp parameter is ever bound untyped. source: MINTED | PURCHASED | ALL,
     * where MINTED means payer_phone = 'MANUAL'.
     */
    @Query("""
            SELECT COUNT(DISTINCT s.voucherBatchId)
            FROM HotspotSession s
            WHERE s.voucherCode IS NOT NULL AND s.voucherCode <> ''
            AND s.voucherBatchId IS NOT NULL AND s.voucherBatchId <> ''
            AND (:stationId IS NULL OR s.stationId = :stationId)
            AND (:companyId IS NULL OR s.companyId = :companyId)
            AND s.createdAt >= :windowStart AND s.createdAt < :windowEnd
            AND (:source = 'ALL'
                 OR (:source = 'MINTED' AND s.payerPhone = 'MANUAL')
                 OR (:source = 'PURCHASED' AND s.payerPhone <> 'MANUAL'))
            AND (s.payerPhone = 'MANUAL' OR UPPER(s.sessionStatus) NOT IN ('PENDING', 'FAILED'))
            """)
    long countDistinctVoucherBatchIdsInWindow(@Param("stationId") String stationId,
                                              @Param("companyId") String companyId,
                                              @Param("windowStart") LocalDateTime windowStart,
                                              @Param("windowEnd") LocalDateTime windowEnd,
                                              @Param("source") String source);

    /** Tenant-scoped usage totals; null company = all tenants (SYSADMIN only). */
    @Query("""
            SELECT COALESCE(SUM(s.dataUploadedBytes), 0), COALESCE(SUM(s.dataDownloadedBytes), 0)
            FROM HotspotSession s
            WHERE (:deviceId IS NULL OR s.device.id = :deviceId)
            AND (:clientPhone IS NULL OR s.clientPhone = :clientPhone)
            AND (:stationId IS NULL OR s.stationId = :stationId)
            AND (:companyId IS NULL OR s.companyId = :companyId)
            """)
    Object[] sumUsageScoped(@Param("deviceId") Long deviceId, @Param("clientPhone") String clientPhone,
                            @Param("stationId") String stationId, @Param("companyId") String companyId);

    boolean existsByVoucherBatchId(String voucherBatchId);

    List<HotspotSession> findByVoucherBatchIdAndCompanyIdOrderByIdAsc(String voucherBatchId, String companyId);

    /** Rows: [voucherBatchId, total, redeemed] for each requested batch id. */
    @Query("""
            SELECT s.voucherBatchId, COUNT(s), SUM(CASE WHEN s.redeemedAt IS NOT NULL THEN 1 ELSE 0 END)
            FROM HotspotSession s
            WHERE s.voucherBatchId IN :batchIds
            GROUP BY s.voucherBatchId
            """)
    List<Object[]> countRedemptionsByVoucherBatchIds(@Param("batchIds") java.util.Collection<String> batchIds);
}
