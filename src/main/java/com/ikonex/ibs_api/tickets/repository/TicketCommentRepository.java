package com.ikonex.ibs_api.tickets.repository;

import com.ikonex.ibs_api.tickets.entity.TicketComment;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface TicketCommentRepository extends JpaRepository<TicketComment, Long> {

    List<TicketComment> findByTicketIdxnoOrderByCreatedAtAsc(Long ticketId);
}
