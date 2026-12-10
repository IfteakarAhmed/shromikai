package bd.shromikai.eval.harness;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import org.jspecify.annotations.Nullable;

/**
 * Mutable state of one Gemini free-tier evaluation run, shared by the runner and the {@link
 * GeminiEvalGate} (ADR-0031). Holds only IDs, counts and timings, never contract text.
 */
public final class GeminiEvalState {

  /** A dry run plans the calls and sends nothing. */
  public volatile boolean dryRun;

  public volatile boolean liveAllowed;

  /** The adversarial case being verified; set by the runner before each case. */
  public volatile String currentCase = "";

  /** At most this many live model calls (each may be a repair or retry underneath). */
  public volatile int maxLiveCalls;

  /** Why the run must stop (a 429, the daily limit or the call limit); {@code null} while fine. */
  public volatile @Nullable String haltReason;

  /** Why the stopping call was refused (identifiers only), when it was a provider refusal. */
  public volatile bd.shromikai.shared.ai.@Nullable UpstreamDiagnostic haltDiagnostic;

  /** Case IDs that would make a model call (dry run). */
  public final List<String> planned = new CopyOnWriteArrayList<>();

  /** Milliseconds per answered call, without time spent waiting for a pacing slot. */
  public final List<Long> latenciesMs = new CopyOnWriteArrayList<>();

  /** Model IDs the API reported in its answers. */
  public final java.util.Set<String> modelIds = java.util.concurrent.ConcurrentHashMap.newKeySet();

  public final AtomicInteger liveCalls = new AtomicInteger();
}
