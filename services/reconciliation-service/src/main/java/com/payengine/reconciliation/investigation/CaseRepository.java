package com.payengine.reconciliation.investigation;

import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.LockModeType;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

interface CaseRepository extends JpaRepository<InvestigationCase, UUID>,
        JpaSpecificationExecutor<InvestigationCase> {

    @Override
    @EntityGraph(attributePaths = "finding")
    Page<InvestigationCase> findAll(Specification<InvestigationCase> specification, Pageable pageable);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT found FROM InvestigationCase found WHERE found.finding.id = :findingId")
    Optional<InvestigationCase> findAndLockByFinding(UUID findingId);

    @Query("SELECT found.finding.id FROM InvestigationCase found WHERE found.id = :id")
    Optional<UUID> findFindingId(UUID id);

    @Query("SELECT count(found) FROM InvestigationCase found WHERE found.closedAt IS NULL")
    long countOpen();
}
