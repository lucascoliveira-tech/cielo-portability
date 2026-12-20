package dev.challenge.portability.application;

import static org.assertj.core.api.Assertions.assertThat;

import dev.challenge.portability.CentralStub;
import dev.challenge.portability.CentralStub.Reply;
import dev.challenge.portability.IntegrationTest;
import dev.challenge.portability.domain.Authorization;
import dev.challenge.portability.domain.ReceivingAccount;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** Durable processing of active operations: recovery, backoff, polling, terminal states and concurrency. */
class OperationProcessingTest extends IntegrationTest {

    private static final String AGENDA = "/beneficiarios/BEN-001/agenda";
    private static final String OPERATIONS = "/operacoes-portabilidade";
    private static final String STATUS = "/operacoes-portabilidade/11111111-1111-4111-8111-111111111111";
    private static final Reply ACCEPTED = Reply.json(202, "{\"protocolo\":\"11111111-1111-4111-8111-111111111111\"}");

    @Autowired
    OperationService service;

    @Autowired
    OperationProcessor processor;

    @BeforeEach
    void authorizedBeneficiaryWithSchedule() {
        authorizations.save(new Authorization("BEN-001", "CONV-001", "ext-1", Instant.now()));
        LocalDate today = LocalDate.now(ZoneOffset.UTC);
        CENTRAL.reply("GET", AGENDA, Reply.json(200, "[" + item("PAR-1", today.plusMonths(1)) + ","
                + item("PAR-2", today.plusMonths(2)) + "]"));
        CENTRAL.reply("POST", OPERATIONS, ACCEPTED);
    }

    @Test
    void timeoutRecoveryResubmitsTheSamePayloadWithTheSameKeyThenConfirms() {
        CENTRAL.reply("POST", OPERATIONS, ACCEPTED.delayedBy(Duration.ofSeconds(2)));
        UUID id = submit("key-1", "PAR-1");
        assertThat(column(id, "status")).isEqualTo("REQUESTED");
        assertThat(column(id, "last_failure")).isEqualTo("TIMEOUT");

        CENTRAL.reply("POST", OPERATIONS, ACCEPTED);
        makeDue(id);
        assertThat(processor.processDueOperations()).isEqualTo(1);

        assertThat(column(id, "status")).isEqualTo("PENDING");
        assertThat(column(id, "protocol")).isEqualTo("11111111-1111-4111-8111-111111111111");
        List<CentralStub.Received> submissions = CENTRAL.received("POST", OPERATIONS);
        assertThat(submissions).hasSize(2);
        assertThat(submissions).extracting(CentralStub.Received::idempotencyKey).containsOnly(id.toString());
        assertThat(submissions.get(1).bodyText()).isEqualTo(submissions.get(0).bodyText());

        CENTRAL.reply("GET", STATUS, Reply.json(200, status("CONFIRMADA", null)));
        makeDue(id);
        processor.processDueOperations();

        assertThat(column(id, "status")).isEqualTo("CONFIRMED");
        assertThat(column(id, "completed_at")).isNotNull();
        assertThat(column(id, "next_attempt_at")).isNull();
        assertThat(activeReservations(id)).isZero();
        assertThat(events(id)).containsExactly("REQUESTED:null->REQUESTED",
                "INTEGRATION_FAILURE:REQUESTED->REQUESTED", "SUBMITTED:REQUESTED->PENDING",
                "CONFIRMED:PENDING->CONFIRMED");
        // The installment is free again for a new operation (the Central issues a new protocol for it).
        CENTRAL.reply("POST", OPERATIONS, Reply.json(202, "{\"protocolo\":\"22222222-2222-4222-8222-222222222222\"}"));
        UUID next = submit("key-2", "PAR-1");
        assertThat(column(next, "status")).isEqualTo("PENDING");
    }

    @Test
    void failedWorkIsNotRetriedBeforeItIsDue() {
        CENTRAL.reply("POST", OPERATIONS, Reply.json(503, "{}"));
        submit("key-1", "PAR-1");

        assertThat(processor.processDueOperations()).isZero();
        assertThat(CENTRAL.received("POST", OPERATIONS)).hasSize(1);
    }

    @Test
    void retriesUseCappedExponentialBackoffAndNeverReject() {
        CENTRAL.reply("POST", OPERATIONS, Reply.json(503, "{}"));
        UUID id = submit("key-1", "PAR-1");
        List<Long> delays = new ArrayList<>();
        delays.add(secondsUntilNextAttempt(id));
        for (int i = 0; i < 6; i++) {
            makeDue(id);
            processor.processDueOperations();
            delays.add(secondsUntilNextAttempt(id));
        }

        assertThat(delays).containsExactly(2L, 4L, 8L, 16L, 32L, 60L, 60L);
        assertThat(column(id, "status")).isEqualTo("REQUESTED");
        assertThat(column(id, "consecutive_failures")).isEqualTo("7");
        assertThat(column(id, "submission_attempts")).isEqualTo("7");
        assertThat(activeReservations(id)).isEqualTo(1);
    }

    @Test
    void pollingFollowsBoundedRetryAfterWithoutAddingEvents() {
        UUID id = submit("key-1", "PAR-1");
        assertThat(secondsUntilNextAttempt(id)).isEqualTo(2);

        assertPollDelay(id, Reply.json(200, status("PENDENTE", null)).withHeader("Retry-After", "7"), 7);
        assertPollDelay(id, Reply.json(200, status("PENDENTE", null)).withHeader("Retry-After", "3600"), 60);
        assertPollDelay(id, Reply.json(200, status("PENDENTE", null)).withHeader("Retry-After", "0"), 1);
        assertPollDelay(id, Reply.json(200, status("PENDENTE", null)), 2);
        assertThat(events(id)).containsExactly("REQUESTED:null->REQUESTED", "SUBMITTED:REQUESTED->PENDING");
    }

    @Test
    void rejectionIsRecordedWithReasonAndReleasesReservations() {
        UUID id = submit("key-1", "PAR-1");
        CENTRAL.reply("GET", STATUS, Reply.json(200, status("REJEITADA", "Margem insuficiente")));
        makeDue(id);

        processor.processDueOperations();

        assertThat(column(id, "status")).isEqualTo("REJECTED");
        assertThat(column(id, "rejection_reason")).isEqualTo("Margem insuficiente");
        assertThat(activeReservations(id)).isZero();
        assertThat(events(id)).last().isEqualTo("REJECTED:PENDING->REJECTED");
    }

    @Test
    void statusCheckFailuresKeepTheOperationPendingAndAreRetried() {
        UUID id = submit("key-1", "PAR-1");
        List<Reply> failures = List.of(
                Reply.json(200, status("REJEITADA", "x")).delayedBy(Duration.ofSeconds(2)),
                Reply.json(200, status("REJEITADA", "x")).signedAs("00".repeat(32)),
                Reply.json(404, "{}"),
                Reply.json(200, status("REJEITADA", "x").replace("11111111-1111-4111-8111-111111111111", "99999999-9999-4999-8999-999999999999")),
                Reply.json(200, status("DESCONHECIDO", null)));
        for (Reply failure : failures) {
            CENTRAL.reply("GET", STATUS, failure);
            makeDue(id);
            processor.processDueOperations();
            assertThat(column(id, "status")).isEqualTo("PENDING");
        }

        assertThat(column(id, "consecutive_failures")).isEqualTo("5");
        assertThat(activeReservations(id)).isEqualTo(1);
        assertThat(events(id)).filteredOn(event -> event.startsWith("INTEGRATION_FAILURE:PENDING->PENDING"))
                .hasSize(5);
        assertThat(events(id)).noneMatch(event -> event.startsWith("REJECTED"));

        CENTRAL.reply("GET", STATUS, Reply.json(200, status("CONFIRMADA", null)));
        makeDue(id);
        processor.processDueOperations();
        assertThat(column(id, "status")).isEqualTo("CONFIRMED");
        assertThat(column(id, "consecutive_failures")).isEqualTo("0");
    }

    @Test
    void concurrentSchedulersProcessAnOperationOnlyOnce() throws Exception {
        UUID id = submit("key-1", "PAR-1");
        CENTRAL.reply("GET", STATUS, Reply.json(200, status("CONFIRMADA", null)).delayedBy(Duration.ofMillis(200)));
        makeDue(id);

        int claimed = concurrently(6, processor::processDueOperations).stream().mapToInt(Integer::intValue).sum();

        assertThat(claimed).isEqualTo(1);
        assertThat(CENTRAL.received("GET", STATUS)).hasSize(1);
        assertThat(events(id)).filteredOn(event -> event.startsWith("CONFIRMED")).hasSize(1);
        assertThat(column(id, "status")).isEqualTo("CONFIRMED");
    }

    @Test
    void schedulerSkipsAnOperationWhileItsInitialSubmissionIsInFlight() {
        AtomicInteger claimedDuringSubmission = new AtomicInteger(-1);
        CENTRAL.onRequest(request -> {
            if (request.path().equals(OPERATIONS)) {
                claimedDuringSubmission.set(processor.processDueOperations());
            }
        });

        UUID id = submit("key-1", "PAR-1");

        assertThat(claimedDuringSubmission).hasValue(0);
        assertThat(CENTRAL.received("POST", OPERATIONS)).hasSize(1);
        assertThat(column(id, "status")).isEqualTo("PENDING");
    }

    @Test
    void workInterruptedByACrashIsRecoveredOnlyAfterItsClaimExpires() {
        CENTRAL.reply("POST", OPERATIONS, Reply.json(503, "{}"));
        UUID id = submit("key-1", "PAR-1");
        CENTRAL.reply("POST", OPERATIONS, ACCEPTED);
        // A previous instance claimed the operation and died before finishing.
        jdbc.update("update portability_operations set claim_token = gen_random_uuid(),"
                + " claimed_until = now() + interval '30 seconds', next_attempt_at = now() - interval '1 second'"
                + " where id = ?", id);
        assertThat(processor.processDueOperations()).isZero();

        jdbc.update("update portability_operations set claimed_until = now() - interval '1 second' where id = ?", id);
        assertThat(processor.processDueOperations()).isEqualTo(1);

        assertThat(column(id, "status")).isEqualTo("PENDING");
        assertThat(column(id, "claim_token")).isNull();
        assertThat(CENTRAL.received("POST", OPERATIONS)).extracting(CentralStub.Received::idempotencyKey)
                .containsOnly(id.toString());
    }

    @Test
    void outcomeOfAWorkerWhoseClaimWasTakenOverIsDiscarded() {
        CENTRAL.reply("POST", OPERATIONS, Reply.json(503, "{}"));
        UUID id = submit("key-1", "PAR-1");
        UUID staleToken = UUID.randomUUID();
        UUID newOwner = UUID.randomUUID();
        jdbc.update("update portability_operations set claim_token = ?, claimed_until = now() where id = ?",
                staleToken, id);
        CENTRAL.reply("POST", OPERATIONS, ACCEPTED);
        CENTRAL.onRequest(request -> jdbc.update(
                "update portability_operations set claim_token = ?, version = version + 1 where id = ?",
                newOwner, id));

        processor.process(new OperationProcessor.Claim(id, staleToken));

        assertThat(column(id, "status")).isEqualTo("REQUESTED");
        assertThat(column(id, "claim_token")).isEqualTo(newOwner.toString());
        assertThat(events(id)).noneMatch(event -> event.startsWith("SUBMITTED"));
    }

    @Test
    void terminalOperationsAreNeverProcessedAgain() {
        UUID id = submit("key-1", "PAR-1");
        CENTRAL.reply("GET", STATUS, Reply.json(200, status("CONFIRMADA", null)));
        makeDue(id);
        processor.processDueOperations();
        List<String> eventsAfterConfirmation = events(id);
        String token = UUID.randomUUID().toString();

        assertThat(processor.processDueOperations()).isZero();
        processor.process(new OperationProcessor.Claim(id, UUID.fromString(token)));

        assertThat(CENTRAL.received("GET", STATUS)).hasSize(1);
        assertThat(events(id)).isEqualTo(eventsAfterConfirmation);
        assertThat(column(id, "status")).isEqualTo("CONFIRMED");
    }

    private void assertPollDelay(UUID id, Reply reply, long expectedSeconds) {
        CENTRAL.reply("GET", STATUS, reply);
        makeDue(id);
        processor.processDueOperations();
        assertThat(column(id, "status")).isEqualTo("PENDING");
        assertThat(secondsUntilNextAttempt(id)).isEqualTo(expectedSeconds);
    }

    /** F09/H2: an accepted submission with an unusable protocol stays REQUESTED and is resubmitted. */
    @Test
    void protocolThatIsNotAUuidKeepsTheOperationRequestedAndItIsResubmitted() {
        CENTRAL.reply("POST", OPERATIONS, Reply.json(202, "{\"protocolo\":\"proto-1\"}"));
        UUID id = submit("key-1", "PAR-1");

        assertThat(column(id, "status")).isEqualTo("REQUESTED");
        assertThat(column(id, "protocol")).isNull();
        assertThat(column(id, "last_failure")).isEqualTo("UNEXPECTED_RESPONSE");

        CENTRAL.reply("POST", OPERATIONS, ACCEPTED);
        makeDue(id);
        processor.processDueOperations();

        assertThat(column(id, "status")).isEqualTo("PENDING");
        assertThat(column(id, "protocol")).isEqualTo("11111111-1111-4111-8111-111111111111");
        assertThat(CENTRAL.received("POST", OPERATIONS)).hasSize(2)
                .extracting(CentralStub.Received::idempotencyKey).containsOnly(id.toString());
    }

    /** F09/M5: the Central's free-text reason stays on the operation but never enters the append-only audit. */
    @Test
    void rejectionAuditEventUsesAControlledDescriptionInsteadOfTheCentralsReason() {
        UUID id = submit("key-1", "PAR-1");
        String reason = "Sem margem na conta 12345-6 agencia 0001, CPF 123.456.789-09";
        CENTRAL.reply("GET", STATUS, Reply.json(200, status("REJEITADA", reason)));
        makeDue(id);
        processor.processDueOperations();

        assertThat(column(id, "status")).isEqualTo("REJECTED");
        assertThat(column(id, "rejection_reason")).isEqualTo(reason);
        List<String> details = jdbc.queryForList(
                "select details from operation_events where operation_id = ?::uuid order by sequence_number",
                String.class, id.toString());
        assertThat(details.getLast()).isEqualTo("Rejected by the Central. The reason is kept on the operation.");
        assertThat(details).allSatisfy(detail -> assertThat(detail)
                .doesNotContain("12345").doesNotContain("0001").doesNotContain("123.456").doesNotContain("margem"));
    }

    private UUID submit(String key, String installmentId) {
        return service.submit(key, new OperationCommand("BEN-001", List.of(installmentId), "Banco Gama (ficticio)",
                new ReceivingAccount("903", "0003", "30003-9"))).operation().getId();
    }

    private void makeDue(UUID id) {
        jdbc.update("update portability_operations set next_attempt_at = now() - interval '1 second' where id = ?",
                id);
    }

    private long secondsUntilNextAttempt(UUID id) {
        return jdbc.queryForObject("select extract(epoch from next_attempt_at - updated_at)::bigint"
                + " from portability_operations where id = ?", Long.class, id);
    }

    private String column(UUID id, String column) {
        return jdbc.queryForObject("select " + column + "::text from portability_operations where id = ?",
                String.class, id);
    }

    private int activeReservations(UUID id) {
        return jdbc.queryForObject("select count(*) from operation_installments where operation_id = ? and active",
                Integer.class, id);
    }

    private List<String> events(UUID id) {
        return jdbc.queryForList("""
                select type || ':' || coalesce(previous_status, 'null') || '->' || current_status
                from operation_events where operation_id = ? order by sequence_number""", String.class, id);
    }

    private static <T> List<T> concurrently(int attempts, Callable<T> task) throws Exception {
        CountDownLatch start = new CountDownLatch(1);
        List<Future<T>> futures = new ArrayList<>();
        try (ExecutorService executor = Executors.newFixedThreadPool(attempts)) {
            for (int i = 0; i < attempts; i++) {
                futures.add(executor.submit(() -> {
                    start.await();
                    return task.call();
                }));
            }
            start.countDown();
        }
        List<T> results = new ArrayList<>();
        for (Future<T> future : futures) {
            results.add(future.get());
        }
        return results;
    }

    private static String status(String status, String reason) {
        return "{\"protocolo\":\"11111111-1111-4111-8111-111111111111\",\"status\":\"" + status + "\",\"motivoRejeicao\":"
                + (reason == null ? "null" : "\"" + reason + "\"") + "}";
    }

    private static String item(String id, LocalDate date) {
        return """
                {"parcelaId":"%s","convenioId":"CONV-001","valor":350.00,"dataDesconto":"%s","status":"ABERTA",
                 "credor":"Banco Alfa (ficticio)","contaRecebimento":{"banco":"901","agencia":"0001","conta":"10001-1"}}"""
                .formatted(id, date);
    }
}
