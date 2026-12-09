package bd.shromikai.retrieval.eval;

import static org.assertj.core.api.Assertions.assertThat;

import bd.shromikai.retrieval.Retrieval;
import bd.shromikai.retrieval.SearchOptions;
import bd.shromikai.retrieval.eval.RetrievalEvalRunner.Context;
import bd.shromikai.retrieval.eval.RetrievalEvalRunner.Question;
import bd.shromikai.retrieval.eval.RetrievalEvalRunner.Row;
import bd.shromikai.retrieval.eval.RetrievalEvalRunner.Strategy;
import bd.shromikai.testsupport.Requirement;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * FR-23 / M-35: latency is measured after a discarded warm-up pass, with the query-embedding cache
 * emptied before each method's cold pass and left populated for its warm pass; per-question timings
 * are kept, and cold and warm figures are reported separately.
 */
@Tag("unit")
@Requirement("FR-23")
class RetrievalEvalRunnerLatencyTest {

  private static final List<Question> QUESTIONS =
      List.of(
          new Question("q1", "en", "first", "WAGES", List.of("XX:1@original"), "draft"),
          new Question("q2", "bn", "second", "LEAVE", List.of("XX:2@original"), "draft"),
          new Question("q3", "en", "third", "LEAVE", List.of("XX:3@original"), "draft"));

  private static final Context CONTEXT =
      new Context("sha", "now", "xx-1", "fake-embed", "fake-fast", "query-rewrite v1", 3, "no key");

  /** Records every search and every cache clear, in order. */
  private static final class Probe {
    final List<String> events = new ArrayList<>();

    Retrieval search(String query, SearchOptions options) {
      events.add(
          "search:"
              + query
              + ":v"
              + (options.vector() ? 1 : 0)
              + "t"
              + (options.text() ? 1 : 0)
              + "g"
              + (options.graph() ? 1 : 0)
              + "r"
              + (options.rewrite() ? 1 : 0));
      return new Retrieval(List.of(), false, false);
    }

    void clear() {
      events.add("clear");
    }
  }

  @Test
  void shouldDiscardAWarmUpPassBeforeAnyCacheClear() {
    Probe probe = new Probe();
    new RetrievalEvalRunner(probe::search, probe::clear).run(QUESTIONS, "no key");

    List<String> beforeFirstClear = probe.events.subList(0, probe.events.indexOf("clear"));
    assertThat(beforeFirstClear).hasSize(QUESTIONS.size());
    assertThat(beforeFirstClear).allMatch(e -> e.startsWith("search:"));
  }

  @Test
  void shouldClearTheCacheOncePerMethodThenRunColdThenWarm() {
    Probe probe = new Probe();
    List<Row> rows = new RetrievalEvalRunner(probe::search, probe::clear).run(QUESTIONS, "no key");

    long measured = rows.stream().filter(r -> r.skippedReason() == null).count();
    assertThat(measured).isEqualTo(6);
    assertThat(probe.events.stream().filter("clear"::equals).count()).isEqualTo(measured);
    int n = QUESTIONS.size();
    int first = probe.events.indexOf("clear");
    // after a clear: n cold searches, then n warm searches of the same method, then the next clear
    List<String> block = probe.events.subList(first + 1, first + 1 + 2 * n);
    assertThat(block).doesNotContain("clear");
    assertThat(block.subList(0, n)).isEqualTo(block.subList(n, 2 * n));
    assertThat(probe.events.get(first + 1 + 2 * n)).isEqualTo("clear");
  }

  @Test
  void shouldKeepPerQuestionTimingsForColdAndWarm() {
    List<Row> rows =
        new RetrievalEvalRunner(new Probe()::search, () -> {}).run(QUESTIONS, "no key");

    Row hybrid = rows.get(Strategy.HYBRID.ordinal());
    assertThat(hybrid.coldMillis()).hasSize(QUESTIONS.size()).allMatch(ms -> ms >= 0);
    assertThat(hybrid.warmMillis()).hasSize(QUESTIONS.size()).allMatch(ms -> ms >= 0);
    assertThat(hybrid.coldMeanMillis())
        .isEqualTo(
            hybrid.coldMillis().stream().mapToDouble(Double::doubleValue).average().orElse(-1));
  }

  @Test
  void shouldRunTheRewriteRowOnceBecauseEveryPassCallsTheModel() {
    Probe probe = new Probe();
    List<Row> rows = new RetrievalEvalRunner(probe::search, probe::clear).run(QUESTIONS, null);

    Row rewrite = rows.get(Strategy.HYBRID_GRAPH_REWRITE.ordinal());
    assertThat(rewrite.coldMillis()).hasSize(QUESTIONS.size());
    assertThat(rewrite.warmMillis()).isEmpty();
    assertThat(probe.events.stream().filter(e -> e.endsWith("r1")).count())
        .isEqualTo(QUESTIONS.size());
  }

  @Test
  void shouldWriteColdAndWarmSeparatelyToJsonAndMarkdown() {
    var runner = new RetrievalEvalRunner(new Probe()::search, () -> {});
    List<Row> rows = runner.run(QUESTIONS, "no key");

    JsonNode json = runner.json(CONTEXT, QUESTIONS, rows);
    assertThat(json.path("latencyProtocol").path("warmUpPasses").asInt()).isEqualTo(1);
    assertThat(json.path("questionsChecked").asInt()).isZero();
    assertThat(json.path("questionsByStatus").path("draft").asInt()).isEqualTo(QUESTIONS.size());
    JsonNode hybrid = json.path("rows").get(Strategy.HYBRID.ordinal());
    assertThat(hybrid.path("coldMillisPerQuestion")).hasSize(QUESTIONS.size());
    assertThat(hybrid.path("warmMillisPerQuestion")).hasSize(QUESTIONS.size());
    assertThat(hybrid.has("coldMeanMillis")).isTrue();
    assertThat(hybrid.has("warmMeanMillis")).isTrue();
    JsonNode skipped = json.path("rows").get(Strategy.HYBRID_GRAPH_REWRITE.ordinal());
    assertThat(skipped.has("coldMeanMillis")).isFalse();

    String md = runner.markdown(CONTEXT, QUESTIONS, rows);
    assertThat(md).contains("cold ms/query").contains("warm ms/query").contains("warm-up");
  }
}
