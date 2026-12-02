package bd.shromikai.tooling;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Dry scan of the synthetic clause dataset (ADR-0029): runs the pair checks over {@code
 * clauses.jsonl} and prints what they flag. No model call, no spend, nothing written. {@code
 * ./gradlew datasetScan}. Development tooling, not product code.
 */
public final class ClauseDatasetScan {

  private ClauseDatasetScan() {}

  /** One flagged clause pair. */
  record Flag(String pairId, String clauseId, String reason, String bn, String en) {}

  /** The accepted clause pairs of a dataset folder that fail a pair check. */
  static List<Flag> flagged(Path clausesFile) throws Exception {
    ObjectMapper json = new ObjectMapper();
    Map<String, JsonNode[]> pairs = new LinkedHashMap<>();
    for (String line : Files.readAllLines(clausesFile, StandardCharsets.UTF_8)) {
      if (line.isBlank()) {
        continue;
      }
      JsonNode row = json.readTree(line);
      if (!"ACCEPTED".equals(row.path("status").asText())) {
        continue;
      }
      String[] id = row.path("clauseId").asText().split("-");
      String key = row.path("pairId").asText() + "|" + id[id.length - 1];
      pairs
              .computeIfAbsent(key, k -> new JsonNode[2])[
              "bn".equals(row.path("language").asText()) ? 0 : 1] =
          row;
    }
    List<Flag> out = new ArrayList<>();
    for (Map.Entry<String, JsonNode[]> e : pairs.entrySet()) {
      JsonNode bn = e.getValue()[0];
      JsonNode en = e.getValue()[1];
      if (bn == null || en == null) {
        continue;
      }
      JsonNode kind = bn.path("gold").path("limitKind");
      String reason =
          ClauseDatasetChecks.pairProblem(
              bn.path("text").asText(),
              en.path("text").asText(),
              ClauseDatasetChecks.specDirection(
                  kind.isTextual() ? kind.asText() : null,
                  bn.path("gold").path("directionBasis").isTextual()
                      ? bn.path("gold").path("directionBasis").asText()
                      : null));
      if (reason != null) {
        String[] k = e.getKey().split("\\|");
        out.add(new Flag(k[0], k[1], reason, bn.path("text").asText(), en.path("text").asText()));
      }
    }
    return out;
  }

  public static void main(String[] args) throws Exception {
    Path file =
        Path.of(args[0]).resolve("eval/datasets/synthetic-clauses-v1/clauses/clauses.jsonl");
    int show = args.length > 1 ? Integer.parseInt(args[1]) : 0;
    List<Flag> flags = flagged(file);
    Map<String, Integer> byReason = new TreeMap<>();
    flags.forEach(f -> byReason.merge(f.reason(), 1, Integer::sum));
    System.out.println("flagged pairs: " + flags.size() + " " + byReason);
    for (Flag f : flags.subList(0, Math.min(show, flags.size()))) {
      System.out.println(
          "\n"
              + f.pairId()
              + " "
              + f.clauseId()
              + " "
              + f.reason()
              + " bn="
              + ClauseDatasetChecks.numbersIn(f.bn())
              + " en="
              + ClauseDatasetChecks.numbersIn(f.en()));
      System.out.println("  BN: " + f.bn());
      System.out.println("  EN: " + f.en());
    }
  }
}
