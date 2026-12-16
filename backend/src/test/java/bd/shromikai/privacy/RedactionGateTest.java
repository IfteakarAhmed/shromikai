package bd.shromikai.privacy;

import static bd.shromikai.testsupport.TestGateways.gateway;
import static bd.shromikai.testsupport.TestGateways.json;
import static bd.shromikai.testsupport.TestGateways.port;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import bd.shromikai.shared.ai.ChatPort;
import bd.shromikai.testsupport.Requirement;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * FR-85, FR-31, ADR-0037: {@code shromikai.privacy.max-concurrent-redactions} lets only that many
 * contracts through the local PII model at once; the others wait in arrival order. Without it two
 * judges at the same time would put four chunks on a CPU-bound model and fail by timeout. 0 means
 * no limit. All values are invented.
 */
@Tag("unit")
@Requirement("FR-85")
@Requirement("FR-31")
class RedactionGateTest {

  private static final int SECONDS = 20;

  @Test
  void onlyTheConfiguredNumberOfRedactionsRunAtOnce() throws Exception {
    RedactionGate gate = new RedactionGate(1);
    AtomicInteger running = new AtomicInteger();
    AtomicInteger highest = new AtomicInteger();
    ExecutorService pool = Executors.newFixedThreadPool(4);
    List<Future<Integer>> results = new ArrayList<>();
    for (int i = 0; i < 4; i++) {
      results.add(
          pool.submit(
              () ->
                  gate.run(
                      () -> {
                        highest.accumulateAndGet(running.incrementAndGet(), Math::max);
                        sleep(50);
                        running.decrementAndGet();
                        return 1;
                      })));
    }
    for (Future<Integer> result : results) {
      assertThat(result.get(SECONDS, TimeUnit.SECONDS)).isEqualTo(1);
    }
    pool.shutdownNow();

    assertThat(highest.get()).isEqualTo(1);
  }

  @Test
  void zeroMeansNoLimit() throws Exception {
    RedactionGate gate = new RedactionGate(0);
    CountDownLatch allInside = new CountDownLatch(3);
    ExecutorService pool = Executors.newFixedThreadPool(3);
    List<Future<Boolean>> results = new ArrayList<>();
    for (int i = 0; i < 3; i++) {
      results.add(
          pool.submit(
              () ->
                  gate.run(
                      () -> {
                        allInside.countDown();
                        return await(allInside); // true only when all three are inside together
                      })));
    }
    for (Future<Boolean> result : results) {
      assertThat(result.get(SECONDS, TimeUnit.SECONDS)).isTrue();
    }
    pool.shutdownNow();
  }

  @Test
  void aFailedRedactionGivesItsPlaceBack() {
    RedactionGate gate = new RedactionGate(1);

    assertThatThrownBy(
            () ->
                gate.run(
                    () -> {
                      throw new IllegalStateException("local model failed");
                    }))
        .isInstanceOf(IllegalStateException.class);

    assertThat(gate.run(() -> "next")).isEqualTo("next");
  }

  @Test
  void waitingRedactionsAreServedInArrivalOrder() throws Exception {
    RedactionGate gate = new RedactionGate(1);
    CountDownLatch holding = new CountDownLatch(1);
    CountDownLatch release = new CountDownLatch(1);
    List<String> order = java.util.Collections.synchronizedList(new ArrayList<>());
    ExecutorService pool = Executors.newFixedThreadPool(4);
    Future<?> holder =
        pool.submit(
            () ->
                gate.run(
                    () -> {
                      holding.countDown();
                      await(release);
                      return null;
                    }));
    assertThat(holding.await(SECONDS, TimeUnit.SECONDS)).isTrue();
    List<Future<?>> waiters = new ArrayList<>();
    for (String name : List.of("first", "second", "third")) {
      waiters.add(pool.submit(() -> gate.run(() -> order.add(name))));
      waitUntilQueued(gate, waiters.size()); // each one is queued before the next one starts
    }

    release.countDown();
    holder.get(SECONDS, TimeUnit.SECONDS);
    for (Future<?> waiter : waiters) {
      waiter.get(SECONDS, TimeUnit.SECONDS);
    }
    pool.shutdownNow();

    assertThat(order).containsExactly("first", "second", "third");
  }

  @Test
  void theShieldSendsOnlyOneContractAtATimeToTheLocalModel() throws Exception {
    AtomicInteger inModel = new AtomicInteger();
    AtomicInteger highest = new AtomicInteger();
    ChatPort slowModel =
        port(
            "ollama",
            request -> {
              highest.accumulateAndGet(inModel.incrementAndGet(), Math::max);
              sleep(80);
              inModel.decrementAndGet();
              return json(
                  "{\"status\":\"OK\",\"reason\":\"NONE\",\"persons\":[],\"organisations\":[],"
                      + "\"addresses\":[],\"employee_ids\":[]}");
            });
    PrivacyShield shield =
        new PrivacyShield(
            new LocalEntityExtractor(gateway(slowModel), RoleWordAllowlist.bundled(), 1),
            new Redactor(new PiiDetector()),
            new InjectionDetector(),
            new RedactionGate(1));
    ExecutorService pool = Executors.newFixedThreadPool(3);
    List<Future<?>> results = new ArrayList<>();
    for (int i = 0; i < 3; i++) {
      int n = i;
      results.add(
          pool.submit(
              () ->
                  shield.redact(
                      List.of("Contract text number " + n + " of an invented company."),
                      new PlaceholderMap("job-" + n))));
    }
    for (Future<?> result : results) {
      result.get(SECONDS, TimeUnit.SECONDS);
    }
    pool.shutdownNow();

    assertThat(highest.get()).isEqualTo(1);
  }

  private static void waitUntilQueued(RedactionGate gate, int expected)
      throws InterruptedException {
    for (int i = 0; i < 400 && gate.queued() < expected; i++) {
      Thread.sleep(10);
    }
    assertThat(gate.queued()).isEqualTo(expected);
  }

  private static boolean await(CountDownLatch latch) {
    try {
      return latch.await(SECONDS, TimeUnit.SECONDS);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      return false;
    }
  }

  private static void sleep(long millis) {
    try {
      Thread.sleep(millis);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
  }
}
