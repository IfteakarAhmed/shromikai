package bd.shromikai.ingest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import bd.shromikai.shared.problem.ProblemException;
import bd.shromikai.shared.problem.ProblemType;
import bd.shromikai.testsupport.Requirement;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * FR-24, ADR-0034: the maximum accepted contract text is a setting. A text over it is refused with
 * the problem type {@code text-too-long}, which carries the limit and the length so the client can
 * explain the hardware limit in the reader's language (R-11); a text within it, and any text when
 * the limit is the default 60,000, is read as before.
 */
@Tag("unit")
@Requirement("FR-24")
class IntakeTextLimitTest {

  private static IntakeService service(int maxTextCharacters) {
    IntakeProperties d = IntakeProperties.defaults();
    IntakeProperties props =
        new IntakeProperties(
            d.maxBytes(),
            d.maxPages(),
            d.maxPixels(),
            d.maxImageSide(),
            d.pdfTimeout(),
            d.ocrTimeout(),
            d.minOcrConfidence(),
            d.ocrParallel(),
            d.rasterDpi(),
            d.maxConcurrent(),
            d.tesseractCommand(),
            maxTextCharacters);
    return new IntakeService(
        props,
        image -> {
          throw new AssertionError("OCR must not run");
        });
  }

  private static String text(int characters) {
    String line = "1. The Worker shall work eight hours a day.\n";
    StringBuilder sb = new StringBuilder();
    while (sb.length() < characters) {
      sb.append(line);
    }
    return sb.substring(0, characters);
  }

  @Test
  void shouldDefaultToSixtyThousand_whenNoLimitIsGiven() {
    assertThat(IntakeProperties.defaults().maxTextCharacters()).isEqualTo(60_000);
    assertThat(service(60_000).fromText(text(6_000)).paragraphs()).isNotEmpty();
  }

  @Test
  void shouldAcceptExactlyTheLimit_andRefuseOneMore() {
    IntakeService service = service(5_000);

    assertThat(service.fromText(text(5_000)).paragraphs()).isNotEmpty();
    assertThatThrownBy(() -> service.fromText(text(5_001)))
        .isInstanceOfSatisfying(
            ProblemException.class,
            e -> {
              assertThat(e.type()).isEqualTo(ProblemType.TEXT_TOO_LONG);
              assertThat(e.properties())
                  .containsEntry("maxCharacters", 5_000)
                  .containsEntry("characters", 5_001);
              assertThat(e.detail()).contains("5,000").doesNotContain("Worker");
            });
  }

  @Test
  void shouldCountCodePointsOfBanglaText_notUtf16Units() {
    String bangla = "চুক্তি ".repeat(715); // 7 code points each = 5,005
    int codePoints = bangla.codePointCount(0, bangla.length());

    assertThatThrownBy(() -> service(5_000).fromText(bangla))
        .isInstanceOfSatisfying(
            ProblemException.class,
            e -> assertThat(e.properties()).containsEntry("characters", codePoints));
  }

  @Test
  void shouldApplyTheSameLimitToAnUploadedTextFile() {
    List<byte[]> file = List.of(text(5_001).getBytes(StandardCharsets.UTF_8));

    assertThatThrownBy(() -> service(5_000).fromFiles(file))
        .isInstanceOfSatisfying(
            ProblemException.class, e -> assertThat(e.type()).isEqualTo(ProblemType.TEXT_TOO_LONG));
    assertThat(service(60_000).fromFiles(file).paragraphs()).isNotEmpty();
  }

  @Test
  void shouldStillRefuseOverTheAbsoluteMaximum_withTheOldProblem() {
    assertThatThrownBy(() -> service(60_000).fromText(text(60_001)))
        .isInstanceOfSatisfying(
            ProblemException.class,
            e -> assertThat(e.type()).isEqualTo(ProblemType.VALIDATION_FAILED));
  }
}
