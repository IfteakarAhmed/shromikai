package bd.shromikai.api;

import bd.shromikai.analysis.AnalysisProperties;
import bd.shromikai.analysis.DailyBudget;
import bd.shromikai.analysis.DemoModels;
import bd.shromikai.shared.ai.ollama.LocalModelWarmup;
import bd.shromikai.shared.config.ShromikaiProperties;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * E-46 {@code GET /api/v1/live-status}: public, never cached. The front end asks it before it uses
 * the live system and falls back to the labelled recorded replay when {@code live} is false
 * (ADR-0037, R-12). It reveals no amount, model or contract data.
 */
@RestController
@RequestMapping("/api/v1")
public class LiveStatusController {

  private final ObjectProvider<DemoModels> recorded;
  private final ObjectProvider<LocalModelWarmup> warmup;
  private final DailyBudget budget;
  private final ShromikaiProperties properties;
  private final AnalysisProperties analysis;

  public LiveStatusController(
      ObjectProvider<DemoModels> recorded,
      ObjectProvider<LocalModelWarmup> warmup,
      DailyBudget budget,
      ShromikaiProperties properties,
      AnalysisProperties analysis) {
    this.recorded = recorded;
    this.warmup = warmup;
    this.budget = budget;
    this.properties = properties;
    this.analysis = analysis;
  }

  @GetMapping("/live-status")
  public ResponseEntity<LiveStatus> liveStatus() {
    LiveStatus status =
        LiveStatus.of(
            recorded.getIfAvailable() != null,
            properties.providers().anthropic().configured(),
            warmupState(),
            budget.remainingMicros(),
            analysis.budget().perAnalysisUsdMicros());
    return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(status);
  }

  private LiveStatus.Warmup warmupState() {
    LocalModelWarmup models = warmup.getIfAvailable();
    if (models == null) {
      return LiveStatus.Warmup.NOT_USED;
    }
    if (models.isReady()) {
      return LiveStatus.Warmup.READY;
    }
    return models.isFailed() ? LiveStatus.Warmup.FAILED : LiveStatus.Warmup.WARMING;
  }
}
