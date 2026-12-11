package bd.shromikai.shared.ai.ollama;

import static org.assertj.core.api.Assertions.assertThat;

import bd.shromikai.shared.SensitiveText;
import bd.shromikai.shared.ai.ChatRequest;
import bd.shromikai.shared.ai.ModelRole;
import bd.shromikai.testsupport.Requirement;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * FR-04, ADR-0034: both Ollama adapters ask Ollama to keep the model loaded for ever. Ollama
 * rejects the bare string "-1" (HTTP 400, "missing unit in duration", observed on 0.40.16); "-1m"
 * works (expiry year 2319), so that exact string is pinned. A local stub server stands in for
 * Ollama, nothing leaves the machine.
 */
@Tag("unit")
@Requirement("FR-04")
class OllamaKeepAliveTest {

  private final List<String> bodies = new CopyOnWriteArrayList<>();
  private HttpServer server;

  @BeforeEach
  void start() throws Exception {
    server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.createContext(
        "/api/chat",
        exchange -> {
          bodies.add(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
          byte[] answer =
              ("{\"model\":\"m\",\"created_at\":\"2026-01-01T00:00:00Z\",\"message\":{\"role\":"
                      + "\"assistant\",\"content\":\"{\\\"status\\\":\\\"ABSTAIN\\\"}\"},\"done\":true}")
                  .getBytes(StandardCharsets.UTF_8);
          exchange.getResponseHeaders().add("Content-Type", "application/json");
          exchange.sendResponseHeaders(200, answer.length);
          exchange.getResponseBody().write(answer);
          exchange.close();
        });
    server.createContext(
        "/api/embed",
        exchange -> {
          bodies.add(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
          byte[] answer =
              "{\"model\":\"bge-m3\",\"embeddings\":[[0.1,0.2]]}".getBytes(StandardCharsets.UTF_8);
          exchange.getResponseHeaders().add("Content-Type", "application/json");
          exchange.sendResponseHeaders(200, answer.length);
          exchange.getResponseBody().write(answer);
          exchange.close();
        });
    server.start();
  }

  @AfterEach
  void stop() {
    server.stop(0);
  }

  private String url() {
    return "http://127.0.0.1:" + server.getAddress().getPort();
  }

  @Test
  void shouldKeepTheChatModelLoadedForEver() {
    OllamaChatAdapter adapter =
        OllamaChatAdapter.forServer(url(), "m", new ObjectMapper(), OllamaKeepAlive.FOREVER);
    ObjectMapper mapper = new ObjectMapper();

    adapter.call(
        new ChatRequest(
            "pii-extract",
            1,
            ModelRole.LOCAL_PII,
            "m",
            "system",
            SensitiveText.of("warm-up"),
            mapper.createObjectNode().put("type", "object"),
            50,
            Duration.ofSeconds(5),
            0.0,
            null,
            null));

    assertThat(bodies).singleElement().asString().contains("\"keep_alive\":\"-1m\"");
  }

  @Test
  void shouldKeepTheEmbeddingModelLoadedForEver() {
    OllamaEmbeddingAdapter adapter =
        OllamaEmbeddingAdapter.forServer(url(), "bge-m3", OllamaKeepAlive.FOREVER);

    adapter.embed(List.of("warm-up"));

    assertThat(bodies).singleElement().asString().contains("\"keep_alive\":\"-1m\"");
  }
}
