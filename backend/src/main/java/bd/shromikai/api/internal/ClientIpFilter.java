package bd.shromikai.api.internal;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Runs before Spring Security and makes {@code getRemoteAddr()} return the real client address, so
 * every limit that counts per address (login, guest quota, API-key audit throttle) counts judges
 * separately even though they all arrive through the same proxies (ADR-0037). Does nothing unless
 * {@code shromikai.api.client-ip-header} is set.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
public final class ClientIpFilter extends OncePerRequestFilter {

  private final ClientIpResolver resolver;

  public ClientIpFilter(ClientIpResolver resolver) {
    this.resolver = resolver;
  }

  @Override
  protected void doFilterInternal(
      HttpServletRequest request, HttpServletResponse response, FilterChain chain)
      throws ServletException, IOException {
    if (resolver.header().isEmpty()) {
      chain.doFilter(request, response);
      return;
    }
    String client = resolver.resolve(request.getRemoteAddr(), request.getHeader(resolver.header()));
    chain.doFilter(
        new HttpServletRequestWrapper(request) {
          @Override
          public String getRemoteAddr() {
            return client;
          }
        },
        response);
  }
}
