package bd.shromikai.privacy;

import static bd.shromikai.testsupport.TestGateways.gateway;
import static bd.shromikai.testsupport.TestGateways.json;
import static bd.shromikai.testsupport.TestGateways.port;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.Mockito.mock;

import bd.shromikai.ingest.IntakeProperties;
import bd.shromikai.ingest.IntakeService;
import bd.shromikai.shared.SensitiveText;
import bd.shromikai.shared.ai.ChatPort;
import bd.shromikai.shared.ai.ChatRequest;
import bd.shromikai.shared.ai.EgressBlockedException;
import bd.shromikai.shared.ai.ModelRole;
import bd.shromikai.testsupport.Golden;
import bd.shromikai.testsupport.Requirement;
import bd.shromikai.testsupport.SyntheticContracts;
import bd.shromikai.trace.AuditService;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * FR-28, FR-29, FR-30, R-03: the five synthetic contracts redacted with the answers that
 * qwen2.5:7b-instruct really gave (recorded by the PII benchmark, fixtures under {@code
 * fixtures/pii-extract}), through the same shield, redactor and egress guard as production. Every
 * gold value must be gone, the guard must not block the redacted text and must still block each
 * leaked value, and the redacted text of the four contracts that were not affected by the syn-bn-03
 * fix must not change (golden files made before the fix). All values are invented.
 */
@Tag("unit")
@Requirement("FR-28")
@Requirement("FR-29")
@Requirement("FR-30")
class ModelAnswerReplayTest {

  private static final Path FIXTURES =
      Path.of("src/test/resources/fixtures/pii-extract/qwen2.5-7b-instruct");

  private final PrivacyEgressGuard guard =
      new PrivacyEgressGuard(
          new PiiDetector(), mock(AuditService.class), new SimpleMeterRegistry());

  private record Result(String redacted, PlaceholderMap map) {}

  private Result redact(String id) throws IOException {
    String answer = Files.readString(FIXTURES.resolve(id + ".json"), StandardCharsets.UTF_8);
    ChatPort ollama = port("ollama", request -> json(answer));
    PrivacyShield shield =
        new PrivacyShield(
            new LocalEntityExtractor(gateway(ollama)),
            new Redactor(new PiiDetector()),
            new InjectionDetector());
    List<String> paragraphs =
        new IntakeService(IntakeProperties.defaults(), image -> null)
            .fromText(SyntheticContracts.text(id)).paragraphs().stream()
                .map(p -> p.text().reveal())
                .toList();
    PlaceholderMap map = new PlaceholderMap("replay-" + id);
    String redacted =
        String.join(
            "\n", shield.redact(paragraphs, map).stream().map(p -> p.text().reveal()).toList());
    return new Result(redacted, map);
  }

  private static ChatRequest cloudRequest(String user, PlaceholderMap map) {
    return new ChatRequest(
        "clause-classify",
        1,
        ModelRole.FAST,
        "claude-haiku-5-5",
        "Classify clauses.",
        SensitiveText.of(user),
        new ObjectMapper().createObjectNode(),
        100,
        Duration.ofSeconds(5),
        null,
        null,
        map);
  }

  @ParameterizedTest
  @ValueSource(strings = {"syn-bn-01", "syn-bn-02", "syn-bn-03", "syn-en-01", "syn-en-02"})
  void shouldRedactEveryGoldValueAndPassTheEgressGuard(String id) throws IOException {
    Result r = redact(id);

    List<String> leaked =
        SyntheticContracts.allValues(id).stream().filter(v -> r.redacted().contains(v)).toList();
    assertThat(leaked).as("gold values still in the redacted text of " + id).isEmpty();
    assertThatCode(() -> guard.check(cloudRequest(r.redacted(), r.map())))
        .as("the guard must not block the redacted text of " + id)
        .doesNotThrowAnyException();
  }

  @ParameterizedTest
  @ValueSource(strings = {"syn-bn-01", "syn-bn-02", "syn-bn-03", "syn-en-01", "syn-en-02"})
  void shouldStillBlockEachGoldValueThatLeaksIntoARequest(String id) throws IOException {
    Result r = redact(id);

    List<String> notBlocked = new java.util.ArrayList<>();
    for (String leak : SyntheticContracts.allValues(id)) {
      try {
        guard.check(cloudRequest(r.redacted() + "\n" + leak, r.map()));
        notBlocked.add(leak);
      } catch (EgressBlockedException expected) {
        // blocked, as required
      }
    }
    assertThat(notBlocked).as("leaks the guard let through in " + id).isEmpty();
  }

  @ParameterizedTest
  @ValueSource(strings = {"syn-bn-01", "syn-bn-02", "syn-en-01", "syn-en-02"})
  void shouldNotChangeTheRedactedTextOfTheContractsTheFixDoesNotConcern(String id)
      throws IOException {
    String actual = redact(id).redacted();

    assertThat(actual).isEqualTo(Golden.expect("privacy/redacted-" + id + ".txt", actual));
  }

  @Test
  void shouldKeepTheRoleWordsOfSynBn03InTheText() throws IOException {
    String redacted = redact("syn-bn-03").redacted();

    // 3 of the 9 role-word occurrences were lost before the fix (ADR-0025, run p10c)
    assertThat(redacted).contains("কর্মচারীকে", "কর্মচারীর", "কর্মচারী চিরকাল");
  }
}
