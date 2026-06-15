package com.ikonex.ibs_api.paymentintegration.repository;

import com.ikonex.ibs_api.paymentintegration.entity.TriggerPayment;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface TriggerPaymentRepository extends JpaRepository<TriggerPayment, Integer> {

    Optional<TriggerPayment> findByIdxno(Integer idxno);

    @Query(value = """
            SELECT * FROM triger_payments
            WHERE (:paymentmode IS NULL OR LOWER(paymentmode) = LOWER(CAST(:paymentmode AS VARCHAR)))
            AND   (:issuccessfull IS NULL OR issuccessfull = CAST(:issuccessfull AS BOOLEAN))
            """, nativeQuery = true)
    List<TriggerPayment> findByFilters(
            @Param("paymentmode") String paymentmode,
            @Param("issuccessfull") Boolean issuccessfull
    );
}




/*
package com.ikonex.ibs_api.paymentintegration.repository;

import com.ikonex.ibs_api.paymentintegration.entity.TriggerPayment;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

public interface TriggerPaymentRepository extends JpaRepository<TriggerPayment, Integer> {

    @Query(value = """
            SELECT * FROM triger_payments
            WHERE (:paymentmode IS NULL OR LOWER(paymentmode) = LOWER(CAST(:paymentmode AS VARCHAR)))
            AND   (:issuccessfull IS NULL OR issuccessfull = CAST(:issuccessfull AS BOOLEAN))
            """, nativeQuery = true)
    List<TriggerPayment> findByFilters(
            @Param("paymentmode") String paymentmode,
            @Param("issuccessfull") Boolean issuccessfull
    );
}

*/