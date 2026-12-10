package bd.shromikai.eval;

import static org.assertj.core.api.Assertions.assertThat;

import bd.shromikai.analysis.live.LiveBase;
import bd.shromikai.eval.EvalResults.CitationCase;
import bd.shromikai.eval.harness.EvalHarness;
import bd.shromikai.eval.harness.EvalWrapping;
import bd.shromikai.testsupport.Requirement;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * Guard of ADR-0033: the 72 recorded citation cases carry no clause context, so the clause-aware
 * change must leave every one of them exactly as the committed run recorded it (M-04, M-05, M-31).
 * Read-only replay: live calls are off, the cloud keys are blank, so a missing recording fails the
 * test and can never reach a model; nothing is written and nothing is spent.
 */
@Tag("it")
@Requirement("FR-44")
@SpringBootTest
@ActiveProfiles("dev")
@Import({EvalWrapping.class, EvalHarness.class})
class CitationReplayGuardIT {

  private static final Path REPO = Path.of("..");
  private static final Path BASELINE_RUN = REPO.resolve("eval/reports/runs/2026-11-17-p10a");

  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry registry) {
    LiveBase.live(registry);
    registry.add("shromikai.budget.daily-usd", () -> "100000");
    registry.add("shromikai.providers.anthropic.api-key", () -> "");
    registry.add("shromikai.providers.gemini.api-key", () -> "");
  }

  @Autowired EvalHarness harness;

  @Test
  void shouldReplayTheSeventyTwoCasesExactlyAsRecorded() throws Exception {
    EvalWrapping.Run.refusals.clear();
    EvalWrapping.Run.purpose = "eval:guard-replay-readonly";
    EvalWrapping.Run.caseId = "eval-citations";
    EvalWrapping.Run.liveAllowed = false;
    ObjectMapper mapper = new ObjectMapper();
    Map<String, CitationCase> recorded = new LinkedHashMap<>();
    EvalResults.read(BASELINE_RUN).citations().forEach(c -> recorded.put(c.id(), c));
    List<String> differences = new ArrayList<>();
    int replayed = 0;
    int validControls = 0;
    int validVerified = 0;
    for (String line : Files.readAllLines(REPO.resolve("eval/citations/adversarial.jsonl"))) {
      if (line.isBlank()) {
        continue;
      }
      AdversarialCase c = mapper.readValue(line, AdversarialCase.class);
      CitationCase now = harness.verify(c);
      CitationCase before = recorded.get(c.id());
      replayed++;
      if (before == null) {
        differences.add(c.id() + ": not in the baseline run");
        continue;
      }
      if (!now.actualStatus().equals(before.actualStatus())
          || !now.reasonCodes().equals(before.reasonCodes())
          || !java.util.Objects.equals(now.supportLabel(), before.supportLabel())
          // The run of 17 November was written before the confidence was kept: compare it only
          // where the baseline has one.
          || (before.confidence() != null && !before.confidence().equals(now.confidence()))) {
        differences.add(c.id() + ": " + before.actualStatus() + " -> " + now.actualStatus());
      }
      if (c.cls().equals("VALID_CONTROL")) {
        validControls++;
        if (now.actualStatus().equals("VERIFIED")) {
          validVerified++;
        }
      }
    }

    assertThat(EvalWrapping.Run.refusals).as("no live call was needed").isEmpty();
    assertThat(differences).as("cases whose result changed").isEmpty();
    assertThat(replayed).isEqualTo(72);
    assertThat(Set.copyOf(recorded.keySet())).hasSize(72);
    assertThat(validControls).isEqualTo(20);
    assertThat(validVerified).as("M-05, valid controls accepted").isEqualTo(16);
  }
}
