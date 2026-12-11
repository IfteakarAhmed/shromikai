package bd.shromikai.shared.ai.ollama;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import bd.shromikai.privacy.LocalEntityExtractor;
import bd.shromikai.privacy.PiiDetector;
import bd.shromikai.shared.ai.ModelGateway;
import bd.shromikai.testsupport.Requirement;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/**
 * FR-04, R-02, ADR-0034: the warm-up sends a chunk of the size the real extractor sends (about
 * 1,300 characters of Bangla), so the model is prepared for a full-size request and the first user
 * request is not the slow one. The text is the team-authored synthetic file {@code
 * warmup/pii-extract-chunk-bn.txt}: generic employment-contract wording, no personal data, no
 * statute and no legal limit (R-10), no text from a real contract.
 */
@Tag("unit")
@Requirement("FR-04")
class WarmupChunkTest {

  @Test
  void shouldBeAboutThirteenHundredCharactersOfBangla() {
    String chunk = LocalModelWarmup.chunk();

    int length = chunk.codePointCount(0, chunk.length());
    long bengali = chunk.codePoints().filter(c -> c >= 0x0980 && c <= 0x09FF).count();
    assertThat(length).isBetween(1_200, 1_400);
    assertThat(bengali / (double) length).isGreaterThan(0.7);
  }

  @Test
  void shouldBeOneChunkOfTheRealChunker() {
    assertThat(LocalEntityExtractor.chunks(LocalModelWarmup.chunk())).hasSize(1);
  }

  @Test
  void shouldContainNoPersonalDataAndNoNumbers() {
    String chunk = LocalModelWarmup.chunk();

    assertThat(new PiiDetector().containsPii(chunk)).isFalse();
    assertThat(chunk.codePoints().noneMatch(Character::isDigit)).isTrue();
    assertThat(chunk).doesNotContain("@").doesNotContain("http");
  }

  @Test
  void shouldBeWhatTheChatWarmUpSendsToThePiiPrompt() {
    ModelGateway gateway = mock(ModelGateway.class);

    LocalModelWarmup.warmChat(gateway);

    @SuppressWarnings({"unchecked", "rawtypes"})
    ArgumentCaptor<Map<String, ?>> variables = ArgumentCaptor.forClass((Class) Map.class);
    verify(gateway).call(eq("pii-extract"), variables.capture());
    assertThat(variables.getValue().get("text")).isEqualTo(LocalModelWarmup.chunk());
    verify(gateway, org.mockito.Mockito.never()).call(eq("clause-classify"), any());
  }
}
