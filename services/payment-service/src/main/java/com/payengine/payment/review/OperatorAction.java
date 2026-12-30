package com.payengine.payment.review;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

import com.payengine.payment.client.FraudDecision;
import com.payengine.payment.correlation.CorrelationId;
import com.payengine.payment.exception.ErrorCode;
import com.payengine.payment.payment.FraudAssessment;
import com.payengine.payment.payment.Payment;
import com.payengine.payment.payment.PaymentStatus;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.Immutable;

/** The permanent record of one operator action, including refused ones. */
@Entity
@Immutable
@Table(name = "operator_actions")
class OperatorAction {

    static final String PRIMARY_KEY = "pk_operator_actions";

    @Id
    private UUID actionId;

    /** Assigned by the database. */
    @Column(insertable = false, updatable = false)
    private Long recordedOrder;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private ActionType actionType;

    @Column(nullable = false)
    private UUID paymentId;

    private UUID refundId;

    @Column(nullable = false)
    private String operator;

    @Column(nullable = false)
    private String reason;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private ActionOutcome outcome;

    @Enumerated(EnumType.STRING)
    private ErrorCode refusalCode;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private PaymentStatus previousStatus;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private PaymentStatus newStatus;

    private UUID fraudAssessmentId;

    @Enumerated(EnumType.STRING)
    private FraudDecision fraudDecision;

    private Integer fraudRiskScore;

    private UUID ledgerTransactionId;

    @Column(nullable = false)
    private String correlationId;

    @Column(nullable = false)
    private Instant occurredAt;

    protected OperatorAction() {
    }

    OperatorAction(ReviewCommand command, Payment payment, PaymentStatus previousStatus, Result result,
            Instant occurredAt) {
        this.actionId = command.actionId();
        this.actionType = command.type();
        this.paymentId = command.paymentId();
        this.refundId = command.refundId();
        this.operator = command.operator();
        this.reason = command.reason();
        this.outcome = result.outcome();
        this.refusalCode = result.refusal();
        this.previousStatus = previousStatus;
        this.newStatus = payment.getStatus();
        FraudAssessment assessment = payment.getFraudAssessment();
        if (assessment != null) {
            this.fraudAssessmentId = assessment.assessmentId();
            this.fraudDecision = assessment.decision();
            this.fraudRiskScore = assessment.riskScore();
        }
        this.ledgerTransactionId = result.ledgerTransactionId();
        this.correlationId = CorrelationId.current();
        this.occurredAt = occurredAt;
    }

    /** @param ledgerTransactionId what the ledger returned, if anything */
    record Result(ActionOutcome outcome, ErrorCode refusal, UUID ledgerTransactionId) {

        static Result accepted() {
            return new Result(ActionOutcome.ACCEPTED, null, null);
        }

        static Result refused(ErrorCode code) {
            return new Result(ActionOutcome.REFUSED, code, null);
        }
    }

    boolean isFor(ReviewCommand command) {
        return actionType == command.type() && paymentId.equals(command.paymentId())
                && Objects.equals(refundId, command.refundId()) && reason.equals(command.reason())
                && operator.equals(command.operator());
    }

    UUID getActionId() {
        return actionId;
    }

    ActionType getActionType() {
        return actionType;
    }

    UUID getRefundId() {
        return refundId;
    }

    String getOperator() {
        return operator;
    }

    String getReason() {
        return reason;
    }

    ActionOutcome getOutcome() {
        return outcome;
    }

    ErrorCode getRefusalCode() {
        return refusalCode;
    }

    PaymentStatus getPreviousStatus() {
        return previousStatus;
    }

    PaymentStatus getNewStatus() {
        return newStatus;
    }

    UUID getLedgerTransactionId() {
        return ledgerTransactionId;
    }

    Instant getOccurredAt() {
        return occurredAt;
    }
}
