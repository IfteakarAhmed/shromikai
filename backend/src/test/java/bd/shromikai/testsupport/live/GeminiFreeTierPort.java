package bd.shromikai.testsupport.live;

import bd.shromikai.shared.ai.ChatPort;
import bd.shromikai.shared.ai.ChatRequest;
import bd.shromikai.shared.ai.ChatResponse;
import bd.shromikai.shared.ai.ModelException;
import bd.shromikai.shared.ai.UpstreamUnavailableException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.IntSupplier;

/**
 * Wraps the real Gemini port for a live run on the free tier: refuses a call that would pass the
 * run's own call limit or the daily limit, and records every call in the {@link GeminiFreeLedger}
 * at cost zero. It never touches {@link LiveSpendLedger}. {@code requestCounter} reports the HTTP
 * requests made so far (the pacer's count), so retries are counted as the requests they are.
 */
public final class GeminiFreeTierPort implements ChatPort {

  private final ChatPort delegate;
  private final GeminiFreeLedger ledger;
  private final String purpose;
  private final int maxCalls;
  private final IntSupplier requestCounter;
  private final AtomicInteger calls = new AtomicInteger();

  public GeminiFreeTierPort(
      ChatPort delegate,
      GeminiFreeLedger ledger,
      String purpose,
      int maxCalls,
      IntSupplier requestCounter) {
    this.delegate = delegate;
    this.ledger = ledger;
    this.purpose = purpose;
    this.maxCalls = maxCalls;
    this.requestCounter = requestCounter;
  }

  @Override
  public String provider() {
    return delegate.provider();
  }

  /** Calls made through this port so far. */
  public int calls() {
    return calls.get();
  }

  @Override
  public ChatResponse call(ChatRequest request) {
    if (calls.incrementAndGet() > maxCalls) {
      throw new GeminiFreeLedger.DailyLimitException(
          "More than " + maxCalls + " Gemini calls in this run; stopping");
    }
    ledger.reserve(purpose + ":" + request.promptId(), 1);
    int before = requestCounter.getAsInt();
    try {
      ChatResponse response = delegate.call(request);
      ledger.record(
          purpose + ":" + request.promptId(),
          response.modelId(),
          "OK",
          Math.max(1, requestCounter.getAsInt() - before),
          response.usage().totalInputTokens(),
          response.usage().outputTokens(),
          0);
      return response;
    } catch (ModelException e) {
      ledger.record(
          purpose + ":" + request.promptId(),
          request.modelId(),
          e.getClass().getSimpleName() + ":" + e.reasonCode(),
          Math.max(0, requestCounter.getAsInt() - before),
          0,
          0,
          0,
          e instanceof UpstreamUnavailableException u ? u.diagnostic() : null);
      throw e;
    }
  }
}
