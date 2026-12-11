package bd.shromikai.shared.ai.ollama;

import bd.shromikai.shared.ai.EmbeddingPort;
import bd.shromikai.shared.ai.LocalModelUnavailableException;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.springframework.ai.embedding.Embedding;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.embedding.EmbeddingRequest;
import org.springframework.ai.ollama.api.OllamaEmbeddingOptions;

/** bge-m3 embeddings on Ollama through Spring AI ({@code /api/embed}, batched). */
public final class OllamaEmbeddingAdapter implements EmbeddingPort {

  public static final int BGE_M3_DIMENSIONS = 1024;

  private final EmbeddingModel embeddingModel;
  private final String modelId;
  private final @Nullable String keepAlive;

  public OllamaEmbeddingAdapter(EmbeddingModel embeddingModel, String modelId) {
    this(embeddingModel, modelId, null);
  }

  /** {@code keepAlive}: how long Ollama keeps the model loaded, see {@link OllamaKeepAlive}. */
  public OllamaEmbeddingAdapter(
      EmbeddingModel embeddingModel, String modelId, @Nullable String keepAlive) {
    this.embeddingModel = embeddingModel;
    this.modelId = modelId;
    this.keepAlive = keepAlive;
  }

  /** An adapter on a given Ollama server without Spring (tests, the model benchmark). */
  public static OllamaEmbeddingAdapter forServer(
      String baseUrl, String modelId, @Nullable String keepAlive) {
    EmbeddingModel model =
        org.springframework.ai.ollama.OllamaEmbeddingModel.builder()
            .ollamaApi(
                org.springframework.ai.ollama.api.OllamaApi.builder().baseUrl(baseUrl).build())
            .defaultOptions(OllamaEmbeddingOptions.builder().model(modelId).build())
            .build();
    return new OllamaEmbeddingAdapter(model, modelId, keepAlive);
  }

  @Override
  public String modelId() {
    return modelId;
  }

  @Override
  public int dimensions() {
    return BGE_M3_DIMENSIONS;
  }

  @Override
  public List<float[]> embed(List<String> texts) {
    if (texts.isEmpty()) {
      return List.of();
    }
    try {
      return embeddingModel
          .call(
              new EmbeddingRequest(
                  texts,
                  OllamaEmbeddingOptions.builder().model(modelId).keepAlive(keepAlive).build()))
          .getResults()
          .stream()
          .map(Embedding::getOutput)
          .toList();
    } catch (RuntimeException e) {
      throw new LocalModelUnavailableException("ollama-embedding-unavailable");
    }
  }
}
