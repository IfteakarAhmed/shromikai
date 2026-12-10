package bd.shromikai.testsupport.live;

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

  private final Path file;
  private final int requestsPerDay;
  private final Clock clock;

  public GeminiFreeLedger(int requestsPerDay) {
    this(
        Path.of("..", ".live-spend", "gemini-free-ledger.json"), requestsPerDay, Clock.systemUTC());
  }

  public GeminiFreeLedger(Path file, int requestsPerDay, Clock clock) {
    this.file = file;
    this.requestsPerDay = requestsPerDay;
    this.clock = clock;
  }

  /** HTTP requests made today (Pacific time), as recorded. */
  public synchronized int requestsToday() {
    String today = today();
    int total = 0;
    for (var entry : load().withArray("calls")) {
      if (today.equals(entry.path("day").asText())) {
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
    ObjectNode state = load();
    ArrayNode calls = state.withArray("calls");
    calls
        .addObject()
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
