package com.ikonex.ibs_api.tickets.repository;

import com.ikonex.ibs_api.tickets.entity.Ticket;
import com.ikonex.ibs_api.tickets.enums.TicketPriority;
import com.ikonex.ibs_api.tickets.enums.TicketStatus;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

@Repository
public interface TicketRepository extends JpaRepository<Ticket, Long>, JpaSpecificationExecutor<Ticket> {

    @EntityGraph(attributePaths = {"customer", "assignedAgent", "creatorUser", "creatorCustomer"})
    List<Ticket> findAll();

    @EntityGraph(attributePaths = {"customer", "assignedAgent", "creatorUser", "creatorCustomer", "router"})
    Optional<Ticket> findByTicketNumber(String ticketNumber);

    List<Ticket> findByCustomerIdxno(Long customerId);

    List<Ticket> findByAssignedAgentIdxno(Long agentId);

    List<Ticket> findByStatus(TicketStatus status);

    @Query("SELECT t FROM Ticket t WHERE t.status NOT IN (com.ikonex.ibs_api.tickets.enums.TicketStatus.RESOLVED, com.ikonex.ibs_api.tickets.enums.TicketStatus.CLOSED) " +
           "AND t.slaDeadline < :now AND t.isEscalated = false")
    Page<Ticket> findOverdueTickets(LocalDateTime now, Pageable pageable);

    @Query("SELECT COUNT(t) FROM Ticket t WHERE t.status = 'OPEN'")
    long countOpenTickets();

    @Query(value = "SELECT nextval('ticket_number_seq')", nativeQuery = true)
    Long getNextTicketNumberSequence();

    @EntityGraph(attributePaths = {"customer", "assignedAgent", "creatorUser", "creatorCustomer"})
    List<Ticket> findByStationIdAndCompanyId(String stationId, String companyId);
    List<Ticket> findByCompanyId(String companyId);

    @Query("""
            SELECT t FROM Ticket t
            WHERE t.companyId = :companyId
              AND ( t.pppoeUsername = :pppoeUsername
                 OR (t.customer IS NOT NULL AND t.customer.idxno = :customerIdxno)
                 OR (t.creatorUser IS NOT NULL AND t.creatorUser.idxno = :creatorUserIdxno) )
            ORDER BY t.createdAt DESC
            """)
    List<Ticket> findCustomerTickets(@Param("companyId") String companyId,
                                     @Param("pppoeUsername") String pppoeUsername,
                                     @Param("customerIdxno") Long customerIdxno,
                                     @Param("creatorUserIdxno") Long creatorUserIdxno);

    long countByStatus(TicketStatus status);
    long countByIsEscalatedTrue();

    @Query("""
            SELECT COUNT(t) FROM Ticket t
            WHERE t.status NOT IN (com.ikonex.ibs_api.tickets.enums.TicketStatus.RESOLVED, com.ikonex.ibs_api.tickets.enums.TicketStatus.CLOSED)
            AND t.slaDeadline < :now
            """)
    long countBreachedSla(@Param("now") LocalDateTime now);
}
