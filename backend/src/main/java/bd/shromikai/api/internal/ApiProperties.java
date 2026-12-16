package bd.shromikai.api.internal;

import jakarta.validation.constraints.Min;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.ConstructorBinding;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

/**
 * Request limits of the REST API under {@code shromikai.api} (api.md §8.1). {@code clientIpHeader}
 * names the request header that carries the real client address behind the proxies in front of the
 * backend (empty: use the peer address; ADR-0037).
 */
@Validated
@ConfigurationProperties("shromikai.api")
public record ApiProperties(
    @Min(1) int lawSearchPerMinute, @DefaultValue("") String clientIpHeader) {

  @ConstructorBinding
  public ApiProperties {}

  public ApiProperties(int lawSearchPerMinute) {
    this(lawSearchPerMinute, "");
  }
}
