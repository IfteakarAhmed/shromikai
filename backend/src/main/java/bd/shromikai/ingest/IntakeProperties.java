package bd.shromikai.ingest;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotEmpty;
import java.time.Duration;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.ConstructorBinding;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

/**
 * Contract intake limits and the local OCR command (FR-24, FR-27, NFR-20) under {@code
 * shromikai.intake}. Tesseract runs as a child process fed through stdin and stdout: no file is
 * written (R-02).
 */
@Validated
@ConfigurationProperties("shromikai.intake")
public record IntakeProperties(
    @Min(1) long maxBytes,
    @Min(1) int maxPages,
    @Min(1) long maxPixels,
    @Min(1) int maxImageSide,
    Duration pdfTimeout,
    Duration ocrTimeout,
    @Min(0) double minOcrConfidence,
    @Min(1) int ocrParallel,
    @Min(1) int rasterDpi,
    @Min(1) int maxConcurrent,
    @NotEmpty List<String> tesseractCommand,
    @DefaultValue("60000") @Min(200) @Max(IntakeService.MAX_TEXT) int maxTextCharacters) {

  /** Largest accepted contract text when no limit is configured (the API's own maximum). */
  public static final int DEFAULT_MAX_TEXT = 60_000;

  @ConstructorBinding
  public IntakeProperties {}

  /** Without a text limit of its own: the default 60,000 characters. */
  public IntakeProperties(
      long maxBytes,
      int maxPages,
      long maxPixels,
      int maxImageSide,
      Duration pdfTimeout,
      Duration ocrTimeout,
      double minOcrConfidence,
      int ocrParallel,
      int rasterDpi,
      int maxConcurrent,
      List<String> tesseractCommand) {
    this(
        maxBytes,
        maxPages,
        maxPixels,
        maxImageSide,
        pdfTimeout,
        ocrTimeout,
        minOcrConfidence,
        ocrParallel,
        rasterDpi,
        maxConcurrent,
        tesseractCommand,
        DEFAULT_MAX_TEXT);
  }

  public static IntakeProperties defaults() {
    return new IntakeProperties(
        10L * 1024 * 1024,
        15,
        36_000_000L,
        6000,
        Duration.ofSeconds(10),
        Duration.ofSeconds(60),
        60.0,
        4,
        200,
        4,
        List.of("tesseract", "stdin", "stdout", "-l", "ben+eng", "tsv"));
  }
}
