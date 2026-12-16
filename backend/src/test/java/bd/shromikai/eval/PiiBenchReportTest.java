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
    Files.createDirectories(root.resolve("backend/src/main/resources"));
    Files.writeString(
        root.resolve("backend/src/main/resources/application.yml"),
        "shromikai:\n  analysis:\n    hard-timeout: 150s\n");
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

  @Test
  void shouldCompareTheFirstPassWithTheLaterPasses(@TempDir Path tmp) throws Exception {
    Path root = tmp.resolve("repo");
    Path contracts = Files.createDirectories(root.resolve("eval/contracts/synthetic"));
    Files.createDirectories(root.resolve("eval/reports"));
    Files.createDirectories(root.resolve("backend/src/main/resources"));
    Files.writeString(
        root.resolve("backend/src/main/resources/application.yml"),
        "shromikai:\n  analysis:\n    hard-timeout: 150s\n");
    for (String id : PiiBenchmark.IDS) {
      Files.copy(
          Path.of("..", "eval", "contracts", "synthetic", id + ".entities.yaml"),
          contracts.resolve(id + ".entities.yaml"));
    }
    Path runs = Files.createDirectories(tmp.resolve("runs"));
    // pass 1 took 60,000 ms, passes 2 and 3 took 30,000 ms each: the first pass is twice as slow
    Files.writeString(
        runs.resolve("warm.json"),
        timed("warm", 2, "60000,30000,30000", "", 1500).replace("\"passes\":1", "\"passes\":3"));

    PiiBenchReport.main(new String[] {"dir=" + runs, "root=" + root, "out=first", "title=First"});

    String md = Files.readString(root.resolve("eval/reports/first.md"), StandardCharsets.UTF_8);
    assertThat(md).contains("## First pass compared with later passes");
    assertThat(md).contains("| `warm` | 60000 | 30000 | 2.0 × |");
  }

  private static String timed(String label, int parallel, String ms, String failed, int chars) {
    return """
        {"label":"%s","model":"m7","ollama":"x","serverParallel":"2","clientParallel":%d,"passes":1,
         "startedAt":"t","loadAverageBefore":1.5,"cpus":8,
         "contracts":[{"id":"syn-bn-01","chunks":1,"failed":0,"ms":[%s],"failedMs":[%s],
           "failureKinds":[],
           "calls":[[{"chars":%d,"ms":20000,"ok":true},{"chars":%d,"ms":30000,"ok":true},
                     {"chars":100,"ms":1000,"ok":true}]],
           "answers":[[{"status":"OK","persons":[],"organisations":[],"addresses":[],
             "employee_ids":[]}]],
           "redacted":["x"]}]}
        """
        .formatted(label, parallel, ms, failed, chars, chars);
  }

  @Test
  void shouldApplyThePreRegisteredRuleAndEstimateTheWorstCaseRedactTime(@TempDir Path tmp)
      throws Exception {
    Path root = tmp.resolve("repo");
    Path contracts = Files.createDirectories(root.resolve("eval/contracts/synthetic"));
    Files.createDirectories(root.resolve("eval/reports"));
    Files.createDirectories(root.resolve("backend/src/main/resources"));
    Files.writeString(
        root.resolve("backend/src/main/resources/application.yml"),
        "shromikai:\n  analysis:\n    hard-timeout: 150s\n");
    for (String id : PiiBenchmark.IDS) {
      Files.copy(
          Path.of("..", "eval", "contracts", "synthetic", id + ".entities.yaml"),
          contracts.resolve(id + ".entities.yaml"));
    }
    Path runs = Files.createDirectories(tmp.resolve("runs"));
    // p1: 1 failed run, median 20000; p2: 0 failed runs but a higher median -> keep 1
    Files.writeString(
        runs.resolve("7b-p1.json"), timed("7b-p1", 1, "20000,22000,18000", "60000", 1500));
    Files.writeString(runs.resolve("7b-p2.json"), timed("7b-p2", 2, "25000,26000,24000", "", 1500));

    PiiBenchReport.main(
        new String[] {"dir=" + runs, "root=" + root, "out=follow-up", "title=Follow-up"});

    String md = Files.readString(root.resolve("eval/reports/follow-up.md"), StandardCharsets.UTF_8);
    assertThat(md).startsWith("# Follow-up");
    assertThat(md).contains("Pre-registered rule", "**Result: the default is 1.**");
    assertThat(md).contains("cuts 60,000 characters into **46 chunks**");
    // p1: 46 waves x 30,000 ms max = 1380 s; one in flight cannot fit in 150 s
    assertThat(md).contains("| `7b-p1` | 1 | 2 |").contains("1380 s").contains("**yes**");
    // p2: 24 waves
    assertThat(md).contains("| `7b-p2` | 2 | 2 |");
    assertThat(md).contains("2 × 90 s = 180 s");
  }

  private static String swap(String usedBefore, String usedAfter) {
    return """
        {"before":{"host_swap":"total = 4096.00M  used = %s  free = 1.00M  (encrypted)"},
         "after":{"host_swap":"total = 4096.00M  used = %s  free = 1.00M  (encrypted)"}}
        """
        .formatted(usedBefore, usedAfter);
  }

  private Path nativeVsDockerRepo(Path tmp, String nativeSwapBefore, String nativeSwapAfter)
      throws Exception {
    Path root = tmp.resolve("repo");
    Path contracts = Files.createDirectories(root.resolve("eval/contracts/synthetic"));
    Files.createDirectories(root.resolve("eval/reports"));
    Files.createDirectories(root.resolve("backend/src/main/resources"));
    Files.writeString(
        root.resolve("backend/src/main/resources/application.yml"),
        "shromikai:\n  analysis:\n    hard-timeout: 150s\n");
    for (String id : PiiBenchmark.IDS) {
      Files.copy(
          Path.of("..", "eval", "contracts", "synthetic", id + ".entities.yaml"),
          contracts.resolve(id + ".entities.yaml"));
    }
    Path runs = Files.createDirectories(tmp.resolve("runs"));
    // docker: median 20000, first pass 40000, swap grows by 2.5 GB
    Files.writeString(
        runs.resolve("docker-7b.json"), timed("docker-7b", 2, "40000,20000,20000", "", 1500));
    Files.writeString(runs.resolve("docker-7b.env.json"), swap("500.00M", "3000.00M"));
    // native: median 15000, first pass 20000
    Files.writeString(
        runs.resolve("native-7b.json"), timed("native-7b", 2, "20000,15000,15000", "", 1500));
    Files.writeString(runs.resolve("native-7b.env.json"), swap(nativeSwapBefore, nativeSwapAfter));
    PiiBenchReport.main(
        new String[] {"dir=" + runs, "root=" + root, "out=native", "title=Native against Docker"});
    return root;
  }

  @Test
  void shouldKeepDockerWhenNativeMakesTheHostSwapMoreThanDocker(@TempDir Path tmp)
      throws Exception {
    Path root = nativeVsDockerRepo(tmp, "3.00G", "9.50G"); // +6.5 GB against +2.5 GB
    String md = Files.readString(root.resolve("eval/reports/native.md"), StandardCharsets.UTF_8);
    assertThat(md).contains("Pre-registered rule for the local model runtime");
    assertThat(md).contains("| Failed runs: native 0 <= docker 0 | true |");
    assertThat(md).contains("| Median ms: native 15000 < docker 20000 | true |");
    assertThat(md).contains("| First-pass median ms: native 20000 < docker 40000 | true |");
    assertThat(md).contains("| Host swap growth: native 6656 MiB <= docker 2500 MiB | false |");
    assertThat(md).contains("**Result: the runtime is docker.**");
    assertThat(Files.readString(root.resolve("eval/reports/native.json")))
        .contains("\"runtime\" : \"docker\"");
  }

  @Test
  void shouldChooseNativeOnlyWhenEveryCriterionHolds(@TempDir Path tmp) throws Exception {
    Path root = nativeVsDockerRepo(tmp, "3000.00M", "5000.00M"); // +2000 MiB against +2500 MiB
    String md = Files.readString(root.resolve("eval/reports/native.md"), StandardCharsets.UTF_8);
    assertThat(md).contains("| Host swap growth: native 2000 MiB <= docker 2500 MiB | true |");
    assertThat(md).contains("**Result: the runtime is native.**");
  }
}
