package com.payengine.fraud.assessment;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.payengine.fraud.activity.PaymentActivity;
import com.payengine.fraud.alert.FraudAlerts;
import com.payengine.fraud.assessment.AssessmentMetrics.Failure;
import com.payengine.fraud.exception.ErrorCode;
import com.payengine.fraud.exception.FraudException;
import com.payengine.fraud.rule.FraudEvaluationContext;
import com.payengine.fraud.rule.FraudRuleEngine;
import com.payengine.fraud.rule.FraudRuleResult;
import com.payengine.fraud.rule.RuleSet;
import com.payengine.fraud.ruleset.FraudRuleService;
import com.payengine.fraud.scoring.RiskDecision;
import com.payengine.fraud.scoring.RiskScoreCalculator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.dao.DataAccessException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Assesses each payment exactly once. The assessment, its results, the alert and the payment's
 * place in the account's history are committed together or not at all.
 */
@Service
class RiskAssessmentService {

    private static final Logger log = LoggerFactory.getLogger(RiskAssessmentService.class);

    private final RiskAssessmentRepository assessments;

    private final AccountLocks accountLocks;

    private final FraudRuleService ruleService;

    private final PaymentActivity activity;

    private final FraudRuleEngine engine;

    private final RiskScoreCalculator calculator;

    private final FraudAlerts alerts;

    private final AssessmentMetrics metrics;

    private final TransactionTemplate transaction;

    private final Clock clock;

    RiskAssessmentService(RiskAssessmentRepository assessments, AccountLocks accountLocks,
            FraudRuleService ruleService, PaymentActivity activity, FraudRuleEngine engine,
            RiskScoreCalculator calculator, FraudAlerts alerts, AssessmentMetrics metrics,
            PlatformTransactionManager transactionManager, Clock clock) {
        this.assessments = assessments;
        this.accountLocks = accountLocks;
        this.ruleService = ruleService;
        this.activity = activity;
        this.engine = engine;
        this.calculator = calculator;
        this.alerts = alerts;
        this.metrics = metrics;
        this.transaction = new TransactionTemplate(transactionManager);
        this.clock = clock;
    }

    /** Returns the original assessment if the payment was assessed before. */
    AssessmentResponse assess(AssessmentRequest request) {
        PaymentToAssess payment = request.toPayment();
        try {
            return assess(payment);
        }
        catch (RuntimeException ex) {
            metrics.failed(ex instanceof FraudException ? Failure.CONFLICT
                    : ex instanceof DataAccessException || ex instanceof TransactionException ? Failure.DATABASE
                    : Failure.UNEXPECTED);
            throw ex;
        }
    }

    private AssessmentResponse assess(PaymentToAssess payment) {
        long start = System.nanoTime();
        Outcome outcome;
        try {
            outcome = transaction.execute(status -> findOrAssess(payment));
        }
        catch (DuplicateKeyException ex) {
            // Requests with the same payer take turns, so this one had different details and
            // is refused here.
            outcome = transaction.execute(status -> new Outcome(find(payment).orElseThrow(() -> ex), true));
        }
        AssessmentResponse assessment = outcome.assessment();
        if (outcome.replayed()) {
            metrics.replayed();
        }
        else {
            metrics.assessed(assessment, System.nanoTime() - start);
        }
        log.atInfo()
                .addKeyValue("paymentId", assessment.paymentId())
                .addKeyValue("assessmentId", assessment.assessmentId())
                .addKeyValue("decision", assessment.decision())
                .addKeyValue("riskScore", assessment.riskScore())
                .addKeyValue("replayed", outcome.replayed())
                .log("Payment assessed");
        return assessment;
    }

    private Outcome findOrAssess(PaymentToAssess payment) {
        Optional<AssessmentResponse> existing = find(payment);
        if (existing.isPresent()) {
            return new Outcome(existing.get(), true);
        }
        accountLocks.lock(payment.sourceAccountId());
        // An identical request may have finished while this one was waiting.
        existing = find(payment);
        return existing.map(found -> new Outcome(found, true))
                .orElseGet(() -> new Outcome(assessWhileLocked(payment), false));
    }

    private AssessmentResponse assessWhileLocked(PaymentToAssess payment) {
        // Read after the lock was obtained, so that times follow the order of the assessments.
        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        RuleSet ruleSet = ruleService.activeRules();
        FraudEvaluationContext context = new FraudEvaluationContext(payment.amount(), activity.measure(
                payment.sourceAccountId(), payment.destinationAccountId(), now, engine.requiredActivity(ruleSet)));
        List<FraudRuleResult> results = engine.evaluate(ruleSet, context);
        RiskAssessment assessment =
                new RiskAssessment(payment, calculator.calculate(results), ruleSet.version(), results, now);
        assessments.add(assessment);
        if (assessment.getDecision() != RiskDecision.ALLOW) {
            alerts.raise(assessment.getId(), payment.paymentId(), payment.sourceAccountId(),
                    assessment.getRiskLevel(), assessment.getRiskScore(), assessment.getExplanation(), now);
        }
        activity.recordAttempt(payment.paymentId(), payment.sourceAccountId(), payment.destinationAccountId(),
                payment.amount(), payment.currency(), now);
        return AssessmentResponse.from(assessment);
    }

    private Optional<AssessmentResponse> find(PaymentToAssess payment) {
        return assessments.findByPaymentId(payment.paymentId()).map(assessment -> {
            if (!assessment.isFor(payment)) {
                throw new FraudException(ErrorCode.ASSESSMENT_CONFLICT,
                        "This payment was already assessed with different details.");
            }
            return AssessmentResponse.from(assessment);
        });
    }

    @Transactional(readOnly = true)
    public AssessmentDetails get(UUID id) {
        return assessments.findById(id).map(AssessmentDetails::from).orElseThrow(
                () -> new FraudException(ErrorCode.ASSESSMENT_NOT_FOUND, "Assessment " + id + " was not found."));
    }

    @Transactional(readOnly = true)
    public AssessmentDetails getByPayment(UUID paymentId) {
        return assessments.findByPaymentId(paymentId).map(AssessmentDetails::from).orElseThrow(
                () -> new FraudException(ErrorCode.ASSESSMENT_NOT_FOUND,
                        "Payment " + paymentId + " has no assessment."));
    }

    private record Outcome(AssessmentResponse assessment, boolean replayed) {
    }
}
