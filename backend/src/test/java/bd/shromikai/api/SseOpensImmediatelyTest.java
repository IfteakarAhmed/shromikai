package bd.shromikai.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import bd.shromikai.analysis.AnalysisEvents;
import bd.shromikai.analysis.AnalysisJob;
import bd.shromikai.analysis.AnalysisProperties;
import bd.shromikai.analysis.AnalysisResults;
import bd.shromikai.auth.AuthenticatedSubject;
import bd.shromikai.testsupport.Requirement;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Clock;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * FR-58, FR-85, ADR-0037: the event stream of an analysis starts with a comment frame at once, so
 * the response headers and the first bytes leave the server without waiting for the first event or
 * the first keep-alive (15 s). Behind a proxy that waits for the first byte (Vercel: 120 s) a
 * reconnect during a long local PII step must not look like a dead origin.
 */
@Tag("unit")
@Requirement("FR-58")
@Requirement("FR-85")
class SseOpensImmediatelyTest {

  /** An emitter that records the frames the controller sends instead of writing them. */
  private static final class RecordingEmitter extends SseEmitter {
    final List<String> frames = new CopyOnWriteArrayList<>();

    RecordingEmitter(long timeout) {
      super(timeout);
    }

    @Override
    public void send(SseEventBuilder builder) {
      StringBuilder frame = new StringBuilder();
      for (var part : builder.build()) {
        frame.append(part.getData());
      }
      frames.add(frame.toString());
    }
  }

  @Test
  void shouldSendACommentFrameBeforeAnyEvent_whenTheJobHasNoEventYet() throws Exception {
    AnalysisJob job = mock(AnalysisJob.class);
    AnalysisEvents noEvents = mock(AnalysisEvents.class);
    when(noEvents.of(any(), org.mockito.ArgumentMatchers.anyBoolean())).thenReturn(List.of());
    AnalysisResults results = mock(AnalysisResults.class);
    when(results.jobFor(any(), any())).thenReturn(job);
    RecordingEmitter emitter = new RecordingEmitter(60_000);
    AnalysesController controller =
        new AnalysesController(
            null,
            null,
            results,
            noEvents,
            null,
            null,
            null,
            null,
            new AnalysisProperties(null, null),
            new ObjectMapper(),
            Clock.systemUTC()) {
          @Override
          SseEmitter newEmitter(long timeoutMillis) {
            return emitter;
          }
        };

    controller.events(AuthenticatedSubject.guest("device-hash"), UUID.randomUUID(), null, "bn");

    long deadline = System.currentTimeMillis() + 2_000;
    while (emitter.frames.isEmpty() && System.currentTimeMillis() < deadline) {
      Thread.sleep(10);
    }
    assertThat(emitter.frames).isNotEmpty();
    assertThat(emitter.frames.getFirst()).startsWith(":").contains("open");
  }
}
