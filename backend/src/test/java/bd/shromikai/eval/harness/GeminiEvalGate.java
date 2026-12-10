package bd.shromikai.eval.harness;

import bd.shromikai.shared.ai.ChatPort;
import bd.shromikai.shared.ai.ChatRequest;
import bd.shromikai.shared.ai.ChatResponse;
import bd.shromikai.shared.ai.UpstreamUnavailableException;
import bd.shromikai.testsupport.live.GeminiFreeLedger;
import java.util.function.LongSupplier;

/**
 * The gate in front of the Gemini port in the free-tier evaluation (ADR-0031). In a dry run it
 * plans the call and sends nothing. In a live run it refuses a call over the run's call limit,
 * times each answered call without the pacer's waiting, and <em>halts</em> the run on a 429 or on
 * the daily limit: a halted run keeps what it finished and scores nothing it did not. It never
 * touches the dollar ledger.
 */
public final class GeminiEvalGate implements ChatPort {

  private final ChatPort delegate;
  private final GeminiEvalState state;
  private final LongSupplier pacerWaitMillis;

  public GeminiEvalGate(ChatPort delegate, GeminiEvalState state, LongSupplier pacerWaitMillis) {
    this.delegate = delegate;
    this.state = state;
    this.pacerWaitMillis = pacerWaitMillis;
  }

  @Override
  public String provider() {
    return delegate.provider();
  }

  @Override
  public ChatResponse call(ChatRequest request) {
    if (state.dryRun) {
      state.planned.add(state.currentCase);
      throw new UpstreamUnavailableException(
          "dry-run", UpstreamUnavailableException.NOT_CONFIGURED, null);
    }
    String halted = state.haltReason;
    if (halted != null) {
      throw new UpstreamUnavailableException("halted", 429, null);
    }
    if (!state.liveAllowed) {
      throw new UpstreamUnavailableException(
          "live-calls-off", UpstreamUnavailableException.NOT_CONFIGURED, null);
    }
    if (state.liveCalls.incrementAndGet() > state.maxLiveCalls) {
      state.haltReason = "live-call-limit";
      throw new UpstreamUnavailableException("live-call-limit", 429, null);
    }
    long waitBefore = pacerWaitMillis.getAsLong();
    long start = System.nanoTime();
    ChatResponse response;
    try {
      response = delegate.call(request);
    } catch (GeminiFreeLedger.DailyLimitException e) {
      state.haltReason = "free-tier-daily-limit";
      throw new UpstreamUnavailableException("gemini-daily-limit", 429, null);
    } catch (UpstreamUnavailableException e) {
      if (e.httpStatus() == 429) {
        state.haltDiagnostic = e.diagnostic();
        state.haltReason = e.reasonCode();
      }
      throw e;
    }
    state.modelIds.add(response.modelId());
    long elapsed = (System.nanoTime() - start) / 1_000_000;
    state.latenciesMs.add(Math.max(0, elapsed - (pacerWaitMillis.getAsLong() - waitBefore)));
    return response;
  }
}
