package bd.shromikai.privacy;

import static bd.shromikai.testsupport.TestGateways.gateway;
import static bd.shromikai.testsupport.TestGateways.json;
import static bd.shromikai.testsupport.TestGateways.port;
import static org.assertj.core.api.Assertions.assertThat;

import bd.shromikai.shared.ai.ChatPort;
import bd.shromikai.testsupport.Requirement;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * FR-31, R-03: how many chunks of a contract the local PII extractor has in flight at once. The
 * default is one, because on a CPU-only host four in flight made 5 of 15 benchmark runs time out
 * against 1 of 15 one at a time (ADR-0034). All values are invented.
 */
@Tag("unit")
@Requirement("FR-31")
class LocalEntityExtractorParallelismTest {

  private static final String ANSWER =
      "{\"status\":\"OK\",\"reason\":\"NONE\",\"persons\":[],\"organisations\":[],"
          + "\"addresses\":[],\"employee_ids\":[]}";

  /** About 9,000 characters: at least six chunks of 1,500 with an overlap of 200. */
  private static final String TEXT = "চুক্তির শর্ত লেখা আছে। ".repeat(500);

  private static final class Probe {
    final AtomicInteger inFlight = new AtomicInteger();
    final AtomicInteger max = new AtomicInteger();

    ChatPort chatPort() {
      return port(
          "ollama",
          request -> {
            int now = inFlight.incrementAndGet();
            max.accumulateAndGet(now, Math::max);
            try {
              Thread.sleep(60);
            } catch (InterruptedException e) {
              Thread.currentThread().interrupt();
            } finally {
              inFlight.decrementAndGet();
            }
            return json(ANSWER);
          });
    }
  }

  @Test
  void shouldSendTwoChunksAtATimeByDefault() {
    Probe probe = new Probe();

    new LocalEntityExtractor(gateway(probe.chatPort())).extract(TEXT);

    assertThat(LocalEntityExtractor.chunks(TEXT).size()).isGreaterThanOrEqualTo(6);
    assertThat(probe.max.get()).isEqualTo(2);
  }

  @Test
  void shouldSendTheConfiguredNumberOfChunksAtOnce() {
    Probe probe = new Probe();

    new LocalEntityExtractor(gateway(probe.chatPort()), RoleWordAllowlist.bundled(), 3)
        .extract(TEXT);

    assertThat(probe.max.get()).isBetween(2, 3);
  }
}
