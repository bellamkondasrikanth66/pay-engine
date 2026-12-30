package com.payengine.reconciliation.finding;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.payengine.reconciliation.projection.Subject;
import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;

interface FindingRepository extends JpaRepository<Finding, UUID>, JpaSpecificationExecutor<Finding> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<Finding> findAndLockById(UUID id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    List<Finding> findAndLockBySubjectTypeAndSubjectIdOrderById(Subject.Type subjectType, UUID subjectId);

    boolean existsBySubjectTypeAndSubjectIdAndStatusIn(Subject.Type subjectType, UUID subjectId,
            Collection<FindingStatus> statuses);
}
