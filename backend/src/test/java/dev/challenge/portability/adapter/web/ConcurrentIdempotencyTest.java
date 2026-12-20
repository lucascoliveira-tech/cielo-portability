package dev.challenge.portability.adapter.web;

import static org.assertj.core.api.Assertions.assertThat;

import dev.challenge.portability.CentralStub.Reply;
import dev.challenge.portability.IntegrationTest;
import dev.challenge.portability.application.IdempotencyConflictException;
import dev.challenge.portability.application.OperationCommand;
import dev.challenge.portability.application.OperationService;
import dev.challenge.portability.application.OperationView;
import dev.challenge.portability.domain.Authorization;
import dev.challenge.portability.domain.ReceivingAccount;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;

/**
 * Regression for F09/H1: two requests with the same Idempotency-Key, where the second misses the initial key lookup
 * and the first commits (and reserves the installment) before the second reaches its eligibility or reservation
 * check. The interleaving is forced deterministically: the second request is held inside its Central schedule lookup
 * until the first has completed. The read timeout is raised so the held request does not time out.
 */
@TestPropertySource(properties = "central.read-timeout=PT10S")
class ConcurrentIdempotencyTest extends IntegrationTest {

    private static final String AGENDA = "/beneficiarios/BEN-001/agenda";
    private static final String OPERATIONS = "/operacoes-portabilidade";
    private static final LocalDate TODAY = LocalDate.now(ZoneOffset.UTC);

    @Autowired
    OperationService service;

    @BeforeEach
    void authorizedBeneficiaryWithSchedule() {
        authorizations.save(new Authorization("BEN-001", "CONV-001", "ext-1", Instant.now()));
        CENTRAL.reply("GET", AGENDA, schedule("ABERTA"));
        CENTRAL.reply("POST", OPERATIONS, Reply.json(202, "{\"protocolo\":\"11111111-1111-4111-8111-111111111111\"}"));
    }

    @Test
    void identicalRequestReturnsTheOperationThatTheCentralNowReportsAsInPortability() throws Exception {
        // Like the real Central: once the first operation is registered, its installment is EM_PORTABILIDADE.
        OperationView[] results = interleave(command("PAR-1"), command("PAR-1"), true);

        assertThat(results[1].operation().getId()).isEqualTo(results[0].operation().getId());
        assertSingleOperation();
    }

    @Test
    void identicalRequestReturnsTheOperationWhoseReservationItWouldOtherwiseConflictWith() throws Exception {
        // The schedule still shows the installment open, so the second request reaches the reservation check.
        OperationView[] results = interleave(command("PAR-1"), command("PAR-1"), false);

        assertThat(results[1].operation().getId()).isEqualTo(results[0].operation().getId());
        assertSingleOperation();
    }

    @Test
    void differentPayloadWithTheSameKeyIsStillAnIdempotencyConflict() {
        CompletableFuture<OperationView> second = start(command("PAR-1", "PAR-2"));
        awaitHeld();
        service.submit("key-same", command("PAR-1"));
        released.countDown();

        assertThat(second).failsWithin(15, TimeUnit.SECONDS).withThrowableOfType(ExecutionException.class)
                .havingCause().isInstanceOf(IdempotencyConflictException.class);
        assertSingleOperation();
    }

    private final CountDownLatch held = new CountDownLatch(1);
    private final CountDownLatch released = new CountDownLatch(1);
    private final AtomicInteger scheduleCalls = new AtomicInteger();
    private volatile boolean reportInPortabilityAfterRelease;

    /** Runs {@code second} until it is inside its schedule lookup, completes {@code first}, then lets {@code second} go on. */
    private OperationView[] interleave(OperationCommand first, OperationCommand second, boolean centralReportsInPortability)
            throws Exception {
        reportInPortabilityAfterRelease = centralReportsInPortability;
        CompletableFuture<OperationView> secondResult = start(second);
        awaitHeld();
        OperationView firstResult = service.submit("key-same", first);
        released.countDown();
        return new OperationView[] {firstResult, secondResult.get(15, TimeUnit.SECONDS)};
    }

    private CompletableFuture<OperationView> start(OperationCommand command) {
        CENTRAL.onRequest(request -> {
            if (request.path().equals(AGENDA) && scheduleCalls.incrementAndGet() == 1) {
                held.countDown();
                try {
                    released.await(10, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                if (reportInPortabilityAfterRelease) {
                    CENTRAL.reply("GET", AGENDA, schedule("EM_PORTABILIDADE"));
                }
            }
        });
        return CompletableFuture.supplyAsync(() -> service.submit("key-same", command));
    }

    private void awaitHeld() {
        try {
            assertThat(held.await(10, TimeUnit.SECONDS)).as("second request reached the Central").isTrue();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    private void assertSingleOperation() {
        assertThat(jdbc.queryForObject("select count(*) from portability_operations", Integer.class)).isEqualTo(1);
        assertThat(CENTRAL.received("POST", OPERATIONS)).hasSize(1);
    }

    private static OperationCommand command(String... installmentIds) {
        return new OperationCommand("BEN-001", List.of(installmentIds), "Banco Gama (ficticio)",
                new ReceivingAccount("903", "0003", "30003-9"));
    }

    private static Reply schedule(String firstInstallmentStatus) {
        return Reply.json(200, "[" + item("PAR-1", firstInstallmentStatus, TODAY.plusMonths(1)) + ","
                + item("PAR-2", "ABERTA", TODAY.plusMonths(2)) + "]");
    }

    private static String item(String id, String status, LocalDate date) {
        return """
                {"parcelaId":"%s","convenioId":"CONV-001","valor":350.00,"dataDesconto":"%s","status":"%s",
                 "credor":"Banco Alfa (ficticio)","contaRecebimento":{"banco":"901","agencia":"0001","conta":"10001-1"}}"""
                .formatted(id, date, status);
    }
}
