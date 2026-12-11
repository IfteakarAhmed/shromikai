package bd.shromikai.shared.ai.ollama;

/**
 * The {@code keep_alive} value that keeps a model loaded for ever. Ollama (0.40.16) rejects the
 * bare string "-1" with HTTP 400 ("missing unit in duration"); any negative duration with a unit
 * means "never unload", so "-1m" is used (the model's expiry becomes the year 2319). ADR-0034.
 */
public final class OllamaKeepAlive {

  public static final String FOREVER = "-1m";

  private OllamaKeepAlive() {}
}
