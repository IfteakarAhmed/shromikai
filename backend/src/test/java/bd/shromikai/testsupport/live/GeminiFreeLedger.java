package bd.shromikai.testsupport.live;

import bd.shromikai.shared.ai.UpstreamDiagnostic;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import org.jspecify.annotations.Nullable;

/**
 * The call ledger of the Gemini free tier (ADR-0031): a development-time guard that is deliberately
 * separate from {@link LiveSpendLedger}. Free-tier calls cost US$0, so they never touch the dollar
 * ledger or its caps; what is limited is the number of requests per Pacific day. The state lives in
 * the git-ignored {@code .live-spend/gemini-free-ledger.json}, so it survives test runs.
 */
public final class GeminiFreeLedger {

  private static final ZoneId PACIFIC = ZoneId.of("America/Los_Angeles");
  private static final ObjectMapper MAPPER =
      new ObjectMapper().enable(SerializationFeature.INDENT_OUTPUT);

  /** Refused: the request would pass the daily limit of the free tier. */
  public static final class DailyLimitException extends RuntimeException {
    public DailyLimitException(String message) {
      super(message);
    }
  }

  /** The fingerprint of entries recorded before keys were fingerprinted. */
  public static final String LEGACY_KEY = "legacy";

  private final Path file;
  private final int requestsPerDay;
  private final Clock clock;
  private final String keyFingerprint;

  /** The ledger of the key in {@code GEMINI_API_KEY}, so another key counts from zero. */
  public GeminiFreeLedger(int requestsPerDay) {
    this(
        Path.of("..", ".live-spend", "gemini-free-ledger.json"),
        requestsPerDay,
        Clock.systemUTC(),
        fingerprint(LiveEnv.get("GEMINI_API_KEY")));
  }

  public GeminiFreeLedger(Path file, int requestsPerDay, Clock clock) {
    this(file, requestsPerDay, clock, LEGACY_KEY);
  }

  /**
   * @param keyFingerprint {@link #fingerprint(String)} of the key in use; only calls recorded under
   *     it count against the daily limit, because the quota belongs to the key's project
   */
  public GeminiFreeLedger(Path file, int requestsPerDay, Clock clock, String keyFingerprint) {
    this.file = file;
    this.requestsPerDay = requestsPerDay;
    this.clock = clock;
    this.keyFingerprint = keyFingerprint;
  }

  /**
   * The first 8 hex characters of the SHA-256 of the whole key. Google keys share their first
   * characters, so a hash of a prefix could not tell two keys apart; the key itself is never kept.
   */
  public static String fingerprint(String key) {
    try {
      byte[] hash =
          java.security.MessageDigest.getInstance("SHA-256")
              .digest(key.getBytes(StandardCharsets.UTF_8));
      return java.util.HexFormat.of().formatHex(hash).substring(0, 8);
    } catch (java.security.NoSuchAlgorithmException e) {
      throw new IllegalStateException(e);
    }
  }

  /** The fingerprint of the key this ledger counts for. */
  public String keyFingerprint() {
    return keyFingerprint;
  }

  /** HTTP requests made today (Pacific time), as recorded. */
  public synchronized int requestsToday() {
    String today = today();
    int total = 0;
    for (var entry : load().withArray("calls")) {
      if (today.equals(entry.path("day").asText())
          && keyFingerprint.equals(entry.path("keyFingerprint").asText(LEGACY_KEY))) {
        total += entry.path("requests").asInt(1);
      }
    }
    return total;
  }

  /** Total free-tier calls ever recorded. */
  public synchronized int callCount() {
    return load().withArray("calls").size();
  }

  /** Throws when {@code requests} more would pass the daily limit. */
  public synchronized void reserve(String what, int requests) {
    int used = requestsToday();
    if (used + requests > requestsPerDay) {
      throw new DailyLimitException(
          "Gemini free-tier daily limit of "
              + requestsPerDay
              + " requests would be passed by "
              + what
              + ": "
              + used
              + " already made today (Pacific time).");
    }
  }

  /** Adds a finished call; the cost is always zero. */
  public synchronized void record(
      String purpose,
      String modelId,
      String outcome,
      int requests,
      long tokensIn,
      long tokensOut,
      long thoughtTokens) {
    record(purpose, modelId, outcome, requests, tokensIn, tokensOut, thoughtTokens, null);
  }

  /** As above, with why the provider refused (identifiers only), when it did. */
  public synchronized void record(
      String purpose,
      String modelId,
      String outcome,
      int requests,
      long tokensIn,
      long tokensOut,
      long thoughtTokens,
      @Nullable UpstreamDiagnostic diagnostic) {
    ObjectNode state = load();
    ArrayNode calls = state.withArray("calls");
    ObjectNode entry = calls.addObject();
    if (diagnostic != null) {
      entry.set("diagnostic", MAPPER.valueToTree(diagnostic));
    }
    entry
        .put("keyFingerprint", keyFingerprint)
        .put("at", Instant.now(clock).toString())
        .put("day", today())
        .put("purpose", purpose)
        .put("modelId", modelId)
        .put("outcome", outcome)
        .put("requests", requests)
        .put("tokensIn", tokensIn)
        .put("tokensOut", tokensOut)
        .put("thoughtTokens", thoughtTokens)
        .put("costMicros", 0);
    state.put("requestsPerDayLimit", requestsPerDay);
    save(state);
  }

  private String today() {
    return clock.instant().atZone(PACIFIC).toLocalDate().toString();
  }

  private ObjectNode load() {
    try {
      if (Files.isRegularFile(file)) {
        return (ObjectNode) MAPPER.readTree(file.toFile());
      }
      return MAPPER.createObjectNode();
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  private void save(ObjectNode state) {
    try {
      Files.createDirectories(file.toAbsolutePath().getParent());
      Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
      Files.writeString(tmp, MAPPER.writeValueAsString(state) + "\n", StandardCharsets.UTF_8);
      Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }
}
