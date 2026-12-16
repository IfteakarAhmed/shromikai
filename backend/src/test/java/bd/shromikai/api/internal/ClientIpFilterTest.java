package bd.shromikai.api.internal;

import static org.assertj.core.api.Assertions.assertThat;

import bd.shromikai.testsupport.Requirement;
import jakarta.servlet.http.HttpServletRequest;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

/**
 * FR-85, ADR-0037: the filter replaces {@code getRemoteAddr()} for everything behind it (login
 * limit, guest quota, API-key audit throttle), so no controller has to change.
 */
@Tag("unit")
@Requirement("FR-85")
class ClientIpFilterTest {

  @Test
  void shouldShowTheClientAddressToLaterFilters_whenTheEdgeForwardedIt() throws Exception {
    var filter = new ClientIpFilter(new ClientIpResolver("X-Vercel-Forwarded-For"));
    var request = new MockHttpServletRequest();
    request.setRemoteAddr("172.18.0.5");
    request.addHeader("X-Vercel-Forwarded-For", "203.0.113.7");
    AtomicReference<String> seen = new AtomicReference<>();

    filter.doFilter(
        request,
        new MockHttpServletResponse(),
        new MockFilterChain() {
          @Override
          public void doFilter(
              jakarta.servlet.ServletRequest req, jakarta.servlet.ServletResponse res) {
            seen.set(((HttpServletRequest) req).getRemoteAddr());
          }
        });

    assertThat(seen.get()).isEqualTo("203.0.113.7");
  }

  @Test
  void shouldLeaveTheRequestAloneWithoutAHeaderSetting() throws Exception {
    var filter = new ClientIpFilter(new ClientIpResolver(""));
    var request = new MockHttpServletRequest();
    request.setRemoteAddr("172.18.0.5");
    request.addHeader("X-Vercel-Forwarded-For", "203.0.113.7");
    AtomicReference<String> seen = new AtomicReference<>();

    filter.doFilter(
        request,
        new MockHttpServletResponse(),
        new MockFilterChain() {
          @Override
          public void doFilter(
              jakarta.servlet.ServletRequest req, jakarta.servlet.ServletResponse res) {
            seen.set(((HttpServletRequest) req).getRemoteAddr());
          }
        });

    assertThat(seen.get()).isEqualTo("172.18.0.5");
  }
}
