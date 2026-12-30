package com.payengine.fraud.assessment;

import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.EntityManager;

import org.springframework.stereotype.Repository;

@Repository
class RiskAssessmentRepository {

    private final EntityManager entityManager;

    RiskAssessmentRepository(EntityManager entityManager) {
        this.entityManager = entityManager;
    }

    /** Writes at once, so that a second assessment of the same payment fails here. */
    void add(RiskAssessment assessment) {
        entityManager.persist(assessment);
        entityManager.flush();
    }

    Optional<RiskAssessment> findById(UUID id) {
        return find("id", id);
    }

    Optional<RiskAssessment> findByPaymentId(UUID paymentId) {
        return find("paymentId", paymentId);
    }

    /** The left join also finds an assessment made while every rule was disabled. */
    private Optional<RiskAssessment> find(String field, UUID value) {
        return entityManager.createQuery("SELECT assessment FROM RiskAssessment assessment "
                        + "LEFT JOIN FETCH assessment.results WHERE assessment." + field + " = :value",
                        RiskAssessment.class)
                .setParameter("value", value)
                .getResultStream().findFirst();
    }
}
