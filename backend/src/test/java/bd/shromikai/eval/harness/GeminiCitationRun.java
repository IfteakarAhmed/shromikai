package bd.shromikai.eval.harness;

import bd.shromikai.eval.AdversarialCase;
import bd.shromikai.eval.EvalResults.CitationCase;
import bd.shromikai.shared.ai.UpstreamDiagnostic;
import bd.shromikai.testsupport.live.GeminiFreeLedger;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;

/**
 * The loop of the Gemini citation evaluation (ADR-0031). It keeps every case it finished. When the
 * run is halted (a 429, the daily limit or the call limit) the case in progress and every later one
 * are <em>pending</em>: they are neither correct nor wrong, they are not in the results, and the
 * run says when the free tier allows a resume (the next midnight Pacific time).
 */
public final class GeminiCitationRun {

  private static final ZoneId PACIFIC = ZoneId.of("America/Los_Angeles");
  static final String INCOMPLETE_FILE = "incomplete.json";

  private static final ObjectMapper MAPPER =
      new ObjectMapper().enable(SerializationFeature.INDENT_OUTPUT);

  private GeminiCitationRun() {}

  /**
   * @param pendingIds cases not scored, in order
   * @param evaluated cases scored so far, earlier runs included
   * @param haltReason why the run stopped; {@code null} when it finished
   */
  public record Result(
      List<String> pendingIds,
      int evaluated,
      String haltReason,
      @Nullable UpstreamDiagnostic diagnostic) {

    public Result(List<String> pendingIds, int evaluated, String haltReason) {
      this(pendingIds, evaluated, haltReason, null);
    }

    public boolean complete() {
      return haltReason == null;
    }
  }

  /**
   * Verifies the cases not in {@code done}, in order, and hands each finished one to {@code sink}.
   */
  public static Result run(
      List<AdversarialCase> cases,
      Set<String> done,
      GeminiEvalState state,
      Function<AdversarialCase, CitationCase> verify,
      Consumer<CitationCase> sink) {
    int evaluated = (int) cases.stream().filter(c -> done.contains(c.id())).count();
    List<String> pending = new ArrayList<>();
    String halt = null;
    for (AdversarialCase c : cases) {
      if (done.contains(c.id())) {
        continue;
      }
      if (halt != null) {
        pending.add(c.id());
        continue;
      }
      state.currentCase = c.id();
      CitationCase result = verify.apply(c);
      if (state.haltReason != null) {
        halt = state.haltReason;
        pending.add(c.id());
        continue;
      }
      sink.accept(result);
      evaluated++;
    }
    return new Result(pending, evaluated, halt, halt == null ? null : state.haltDiagnostic);
  }

  /** The earliest time a free-tier run may resume: the next midnight Pacific time. */
  public static Instant resumeNotBefore(Instant now) {
    return now.atZone(PACIFIC).toLocalDate().plusDays(1).atStartOfDay(PACIFIC).toInstant();
  }

  public static void writeIncomplete(Path dir, Result result, int total, Instant now) {
    writeIncomplete(dir, result, total, now, GeminiFreeLedger.LEGACY_KEY);
  }

  /**
   * @param keyFingerprint {@link GeminiFreeLedger#fingerprint} of the key the run used: the quota
   *     belongs to its project, so a run with another key may resume at once
   */
  public static void writeIncomplete(
      Path dir, Result result, int total, Instant now, String keyFingerprint) {
    ObjectNode node = MAPPER.createObjectNode();
    node.put("keyFingerprint", keyFingerprint);
    if (result.diagnostic() != null) {
      node.set("diagnostic", MAPPER.valueToTree(result.diagnostic()));
    }
    node.put("reason", result.haltReason());
    node.put("evaluated", result.evaluated());
    node.put("total", total);
    node.put("pending", result.pendingIds().size());
    node.put("haltedAt", now.toString());
    node.put("resumeNotBefore", resumeNotBefore(now).toString());
    var ids = node.putArray("pendingIds");
    result.pendingIds().forEach(ids::add);
    try {
      Files.createDirectories(dir);
      Files.writeString(
          dir.resolve(INCOMPLETE_FILE),
          MAPPER.writeValueAsString(node) + "\n",
          StandardCharsets.UTF_8);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  /** The time before which this folder's run must not resume, when a halted run left a record. */
  public static Optional<Instant> blockedUntil(Path dir, Instant now) {
    return blockedUntil(dir, now, GeminiFreeLedger.LEGACY_KEY);
  }

  /**
   * As above for the key with this fingerprint: a record written by another key (or by none, the
   * old record format) does not block it.
   */
  public static Optional<Instant> blockedUntil(Path dir, Instant now, String keyFingerprint) {
    Path file = dir.resolve(INCOMPLETE_FILE);
    if (!Files.isRegularFile(file)) {
      return Optional.empty();
    }
    try {
      var record = MAPPER.readTree(file.toFile());
      if (!keyFingerprint.equals(
          record.path("keyFingerprint").asText(GeminiFreeLedger.LEGACY_KEY))) {
        return Optional.empty();
      }
      Instant until = Instant.parse(record.path("resumeNotBefore").asText());
      return now.isBefore(until) ? Optional.of(until) : Optional.empty();
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  public static void clearIncomplete(Path dir) {
    try {
      Files.deleteIfExists(dir.resolve(INCOMPLETE_FILE));
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }
}
