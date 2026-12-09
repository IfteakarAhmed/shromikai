package bd.shromikai.eval;

import static org.assertj.core.api.Assertions.assertThat;

import bd.shromikai.eval.EvalResults.Bundle;
import bd.shromikai.eval.EvalResults.CitationCase;
import bd.shromikai.testsupport.Requirement;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * FR-80: the verifier's support confidence is recorded per adversarial citation (evaluation.md
 * M-34), and results files written before the field existed still read, with no confidence and no
 * invented one.
 */
@Tag("unit")
@Requirement("FR-80")
class CitationCaseConfidenceTest {

  @TempDir Path dir;

  @Test
  void shouldWriteAndReadBackTheSupportConfidence() {
    CitationCase judged =
        new CitationCase("ac-9", "VALID_CONTROL", "VERIFIED", List.of(), "SUPPORTS", 0.91, true);

    EvalResults.write(dir, List.of(), List.of(judged));
    Bundle bundle = EvalResults.read(dir);

    assertThat(bundle.citations()).containsExactly(judged);
    assertThat(bundle.citations().get(0).confidence()).isEqualTo(0.91);
  }

  @Test
  void shouldReadAnOlderLineWithoutConfidenceAsNull() throws IOException {
    String legacy =
        "{\"type\":\"citation\",\"id\":\"ac-001\",\"cls\":\"NONEXISTENT_SECTION\","
            + "\"actualStatus\":\"REJECTED\",\"reasonCodes\":[\"SECTION_NOT_FOUND\"],"
            + "\"supportLabel\":null,\"recorded\":true}\n";
    Files.writeString(dir.resolve("results.jsonl"), legacy, StandardCharsets.UTF_8);

    List<CitationCase> read = EvalResults.read(dir).citations();

    assertThat(read).hasSize(1);
    assertThat(read.get(0).confidence()).isNull();
  }

  @Test
  void shouldKeepTheSixArgumentFormWithNoConfidence() {
    CitationCase old = new CitationCase("ac-1", "MISQUOTE", "REJECTED", List.of(), null, true);

    assertThat(old.confidence()).isNull();
  }
}
