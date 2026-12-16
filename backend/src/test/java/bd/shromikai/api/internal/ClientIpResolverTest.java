package bd.shromikai.api.internal;

import static org.assertj.core.api.Assertions.assertThat;

import bd.shromikai.testsupport.Requirement;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * FR-85, NFR-06, ADR-0037: behind Vercel, Tailscale Funnel and the local edge every request reaches
 * the backend from the same address, so the per-IP limits would treat all judges as one client.
 * When a client-IP header is configured, the address in it is used, but only when the request came
 * from a local or private peer (the edge); a request straight from the internet cannot choose its
 * own address. All addresses are documentation addresses.
 */
@Tag("unit")
@Requirement("FR-85")
class ClientIpResolverTest {

  private static final String HEADER = "X-Vercel-Forwarded-For";

  private final ClientIpResolver resolver = new ClientIpResolver(HEADER);

  @Test
  void shouldUseThePeerAddress_whenNoHeaderIsConfigured() {
    var plain = new ClientIpResolver("");

    assertThat(plain.resolve("172.18.0.5", "203.0.113.7")).isEqualTo("172.18.0.5");
  }

  @Test
  void shouldUseTheHeader_whenTheRequestCameFromTheLocalEdge() {
    assertThat(resolver.resolve("172.18.0.5", "203.0.113.7")).isEqualTo("203.0.113.7");
    assertThat(resolver.resolve("127.0.0.1", "203.0.113.7")).isEqualTo("203.0.113.7");
    assertThat(resolver.resolve("0:0:0:0:0:0:0:1", "203.0.113.7")).isEqualTo("203.0.113.7");
    assertThat(resolver.resolve("192.168.65.1", "203.0.113.7")).isEqualTo("203.0.113.7");
    assertThat(resolver.resolve("100.100.1.2", "203.0.113.7")).isEqualTo("203.0.113.7");
  }

  @Test
  void shouldIgnoreTheHeader_whenThePeerIsAPublicAddress() {
    assertThat(resolver.resolve("198.51.100.4", "203.0.113.7")).isEqualTo("198.51.100.4");
  }

  @Test
  void shouldTakeTheFirstAddressOfAList() {
    assertThat(resolver.resolve("172.18.0.5", "203.0.113.7, 10.0.0.1")).isEqualTo("203.0.113.7");
  }

  @Test
  void shouldAcceptAnIpv6Address() {
    assertThat(resolver.resolve("172.18.0.5", "2001:db8::7")).isEqualTo("2001:db8::7");
  }

  @Test
  void shouldFallBackToThePeer_whenTheHeaderIsMissingBlankOrNotAnAddress() {
    assertThat(resolver.resolve("172.18.0.5", null)).isEqualTo("172.18.0.5");
    assertThat(resolver.resolve("172.18.0.5", "  ")).isEqualTo("172.18.0.5");
    assertThat(resolver.resolve("172.18.0.5", "not-an-ip")).isEqualTo("172.18.0.5");
    assertThat(resolver.resolve("172.18.0.5", "203.0.113.7:8080")).isEqualTo("172.18.0.5");
    assertThat(resolver.resolve("172.18.0.5", "999.1.1.1")).isEqualTo("172.18.0.5");
    assertThat(resolver.resolve("172.18.0.5", "a".repeat(300))).isEqualTo("172.18.0.5");
  }
}
