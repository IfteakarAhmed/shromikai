package bd.shromikai.eval;

import static org.assertj.core.api.Assertions.assertThat;

import bd.shromikai.testsupport.Requirement;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * FR-80, R-07: the benchmark report is generated from result files, with the count beside every
 * percentage and an interval, and says when two models cannot be separated. Toy results, invented
 * values.
 */
@Tag("unit")
@Requirement("FR-80")
class PiiBenchReportTest {

  private static String result(String label, String model, int recalledPersons) {
    String redacted =
        recalledPersons == 2 ? "[PERSON_1] [PERSON_2]" : "[PERSON_1] করিমা নমুনা খাতুন";
    return """
        {"label":"%s","model":"%s","ollama":"x","serverParallel":"2","clientParallel":1,"passes":1,
         "startedAt":"t","loadAverageBefore":1.5,"cpus":8,
         "contracts":[{"id":"syn-bn-01","chunks":1,"failed":0,"ms":[1000,3000],
           "answers":[[{"status":"OK","persons":["রহিম নমুনা সরকার","করিমা নমুনা খাতুন"],
             "organisations":[],"addresses":[],"employee_ids":[]}]],
           "redacted":["%s"]}],
         "memory":{"kernelPeakBytes":1073741824,"sampledPeakAnonBytes":536870912,
                   "sampledPeakCurrentBytes":1}}
        """
        .formatted(label, model, redacted);
  }

  @Test
  void shouldWriteATableWithCountsIntervalsTimingMemoryAndASeparationStatement(@TempDir Path tmp)
      throws Exception {
    Path root = tmp.resolve("repo");
    Path contracts = Files.createDirectories(root.resolve("eval/contracts/synthetic"));
    Files.createDirectories(root.resolve("eval/reports"));
    for (String id : PiiBenchmark.IDS) {
      Files.copy(
          Path.of("..", "eval", "contracts", "synthetic", id + ".entities.yaml"),
          contracts.resolve(id + ".entities.yaml"));
    }
    Path runs = Files.createDirectories(tmp.resolve("runs"));
    Files.writeString(runs.resolve("7b-seq.json"), result("7b-seq", "m7", 2));
    Files.writeString(runs.resolve("3b-seq.json"), result("3b-seq", "m3", 1));

    PiiBenchReport.main(new String[] {"dir=" + runs, "root=" + root});

    String md =
        Files.readString(
            root.resolve("eval/reports/pii-model-benchmark.md"), StandardCharsets.UTF_8);
    assertThat(md).contains("| `7b-seq` |", "| `3b-seq` |");
    // timing: median and max of [1000, 3000], nearest rank
    assertThat(md).contains("| `7b-seq` | 1000 | 3000 | 2 | 1024 MiB | 512 MiB | 0 |");
    // syn-bn-01 has 3 gold persons: the 7b toy redaction hides all three, the 3b one leaves one
    assertThat(md).contains("(3/3)").contains("(2/3)");
    assertThat(md).contains("Can this sample separate `7b-seq` from `3b-seq`?");
    assertThat(md).contains("cannot separate the two models on this metric");
    assertThat(Files.exists(root.resolve("eval/reports/pii-model-benchmark.json"))).isTrue();
  }
}
