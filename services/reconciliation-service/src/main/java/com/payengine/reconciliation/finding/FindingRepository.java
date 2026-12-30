package com.payengine.reconciliation.finding;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

import com.payengine.reconciliation.projection.Subject;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;

interface FindingRepository extends JpaRepository<Finding, UUID>, JpaSpecificationExecutor<Finding> {

    List<Finding> findBySubjectTypeAndSubjectIdOrderById(Subject.Type subjectType, UUID subjectId);

    boolean existsBySubjectTypeAndSubjectIdAndStatusIn(Subject.Type subjectType, UUID subjectId,
            Collection<FindingStatus> statuses);
}
