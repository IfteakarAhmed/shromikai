package bd.shromikai.eval.harness;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import bd.shromikai.shared.SensitiveText;
import bd.shromikai.shared.ai.ChatPort;
import bd.shromikai.shared.ai.ChatRequest;
import bd.shromikai.shared.ai.ChatResponse;
import bd.shromikai.shared.ai.ModelRole;
import bd.shromikai.shared.ai.TokenUsage;
import bd.shromikai.shared.ai.UpstreamDiagnostic;
import bd.shromikai.shared.ai.UpstreamUnavailableException;
import bd.shromikai.testsupport.Requirement;
import bd.shromikai.testsupport.TestGateways;
import bd.shromikai.testsupport.live.GeminiFreeLedger;
import bd.shromikai.testsupport.live.GeminiFreeTierPort;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * ADR-0031: the gate in front of the Gemini port in the free-tier evaluation. A dry run plans calls
 * and sends nothing; a live run counts calls and latency without the pacer's waiting; a 429 or a
 * daily limit halts the run instead of leaving a wrong answer behind.
 */
@Tag("unit")
@Requirement("FR-80")
class GeminiEvalGateTest {

  @TempDir Path dir;

  private final GeminiEvalState state = new GeminiEvalState();
  private final AtomicInteger delegateCalls = new AtomicInteger();
  private final AtomicInteger requests = new AtomicInteger();
  private final AtomicLong waited = new AtomicLong();
  private final Clock clock = Clock.fixed(Instant.parse("2026-12-10T10:00:00Z"), ZoneOffset.UTC);

  private static ChatRequest request() {
    return new ChatRequest(
        "verify-support",
        2,
        ModelRole.VERIFIER,
        "gemini-3.6-flash",
        "s",
        SensitiveText.of("u"),
        TestGateways.MAPPER.createObjectNode(),
        10,
        Duration.ofSeconds(2),
        null,
        null);
  }

  private GeminiEvalGate gate(ChatPort delegate, int ledgerDailyLimit) {
    GeminiFreeLedger ledger =
        new GeminiFreeLedger(dir.resolve("free.json"), ledgerDailyLimit, clock);
    ChatPort counted =
        new ChatPort() {
          public String provider() {
            return "gemini";
          }

          public ChatResponse call(ChatRequest r) {
            delegateCalls.incrementAndGet();
            requests.incrementAndGet();
            return delegate.call(r);
          }
        };
    GeminiFreeTierPort free =
        new GeminiFreeTierPort(counted, ledger, "eval:citations-gemini", 1000, requests::get);
    return new GeminiEvalGate(free, state, waited::get);
  }

  private static ChatPort answering() {
    return new ChatPort() {
      public String provider() {
        return "gemini";
      }

      public ChatResponse call(ChatRequest r) {
        return new ChatResponse(
            TestGateways.json("{}"), "gemini-3.6-flash", new TokenUsage(5, 5, 0), false);
      }
    };
  }

  private static ChatPort failing(int status, String reason) {
    return new ChatPort() {
      public String provider() {
        return "gemini";
      }

      public ChatResponse call(ChatRequest r) {
        throw new UpstreamUnavailableException(reason, status, null);
      }
    };
  }

  @Test
  void shouldPlanTheCallAndSendNothing_inADryRun() {
    state.dryRun = true;
    state.currentCase = "adv-017";
    GeminiEvalGate gate = gate(answering(), 100);

    assertThatThrownBy(() -> gate.call(request()))
        .isInstanceOfSatisfying(
            UpstreamUnavailableException.class,
            e -> assertThat(e.reasonCode()).isEqualTo("dry-run"));

    assertThat(state.planned).containsExactly("adv-017");
    assertThat(delegateCalls).hasValue(0);
  }

  @Test
  void shouldRefuseALiveCall_whenLiveCallsAreNotAllowed() {
    GeminiEvalGate gate = gate(answering(), 100);

    assertThatThrownBy(() -> gate.call(request())).hasMessageContaining("live");
    assertThat(delegateCalls).hasValue(0);
  }

  @Test
  void shouldTimeTheCallWithoutTheTimeSpentWaitingForASlot() {
    state.liveAllowed = true;
    state.maxLiveCalls = 5;
    ChatPort slow =
        new ChatPort() {
          public String provider() {
            return "gemini";
          }

          public ChatResponse call(ChatRequest r) {
            waited.addAndGet(40);
            try {
              Thread.sleep(60);
            } catch (InterruptedException e) {
              Thread.currentThread().interrupt();
            }
            return answering().call(r);
          }
        };
    GeminiEvalGate gate = gate(slow, 100);

    gate.call(request());

    assertThat(state.latenciesMs).hasSize(1);
    assertThat(state.latenciesMs.getFirst()).isBetween(10L, 59L);
    assertThat(state.haltReason).isNull();
  }

  @Test
  void shouldHaltTheRun_onA429() {
    state.liveAllowed = true;
    state.maxLiveCalls = 5;
    GeminiEvalGate gate = gate(failing(429, "gemini-http-429"), 100);

    assertThatThrownBy(() -> gate.call(request())).isInstanceOf(UpstreamUnavailableException.class);

    assertThat(state.haltReason).isEqualTo("gemini-http-429");
  }

  @Test
  void shouldKeepTheQuotaDiagnosticOfTheStoppingCall() {
    state.liveAllowed = true;
    state.maxLiveCalls = 5;
    var diagnostic =
        new UpstreamDiagnostic(
            429,
            "RESOURCE_EXHAUSTED",
            12,
            java.util.List.of(
                new UpstreamDiagnostic.Violation("metric", "quota-id", "3", "gemini-3.6-flash")));
    ChatPort quota =
        new ChatPort() {
          public String provider() {
            return "gemini";
          }

          public ChatResponse call(ChatRequest r) {
            throw new UpstreamUnavailableException("gemini-http-429", 429, 12, diagnostic);
          }
        };
    GeminiEvalGate gate = gate(quota, 100);

    assertThatThrownBy(() -> gate.call(request())).isInstanceOf(UpstreamUnavailableException.class);

    assertThat(state.haltDiagnostic).isEqualTo(diagnostic);
  }

  @Test
  void shouldHaltTheRun_whenTheDailyLimitOfTheLedgerIsUsed() {
    state.liveAllowed = true;
    state.maxLiveCalls = 5;
    GeminiEvalGate gate = gate(answering(), 1);
    gate.call(request());

    assertThatThrownBy(() -> gate.call(request()))
        .isInstanceOfSatisfying(
            UpstreamUnavailableException.class,
            e -> assertThat(e.reasonCode()).isEqualTo("gemini-daily-limit"));

    assertThat(state.haltReason).isEqualTo("free-tier-daily-limit");
    assertThat(delegateCalls).hasValue(1);
  }

  @Test
  void shouldStopAfterTheCallLimit_andRefuseEverythingOnceHalted() {
    state.liveAllowed = true;
    state.maxLiveCalls = 1;
    GeminiEvalGate gate = gate(answering(), 100);
    gate.call(request());

    assertThatThrownBy(() -> gate.call(request())).isInstanceOf(UpstreamUnavailableException.class);

    assertThat(state.haltReason).isEqualTo("live-call-limit");
    assertThat(delegateCalls).hasValue(1);
  }

  @Test
  void shouldNotHaltOnAnOrdinaryServerError() {
    state.liveAllowed = true;
    state.maxLiveCalls = 5;
    GeminiEvalGate gate = gate(failing(503, "gemini-http-503"), 100);

    assertThatThrownBy(() -> gate.call(request())).isInstanceOf(UpstreamUnavailableException.class);

    assertThat(state.haltReason).isNull();
  }
}
