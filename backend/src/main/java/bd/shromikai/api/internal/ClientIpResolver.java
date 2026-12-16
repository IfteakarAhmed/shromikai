package bd.shromikai.api.internal;

import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

/**
 * Finds the address of the real client behind the proxies in front of the backend (Vercel,
 * Tailscale Funnel, the local edge): the per-IP limits must not see every judge as one client
 * (ADR-0037). The header named by {@code shromikai.api.client-ip-header} is honoured only when the
 * request came from a local or private peer; a request straight from the internet keeps its own
 * address, so it cannot pick the address the limits count. Without a configured header nothing
 * changes.
 */
public final class ClientIpResolver {

  private static final Pattern IPV4 =
      Pattern.compile("(25[0-5]|2[0-4]\\d|1?\\d?\\d)(\\.(25[0-5]|2[0-4]\\d|1?\\d?\\d)){3}");
  private static final Pattern IPV6 = Pattern.compile("[0-9a-fA-F:]{2,45}");

  private final String header;

  public ClientIpResolver(@Nullable String header) {
    this.header = header == null ? "" : header.strip();
  }

  /** The header to read, or an empty string when the setting is off. */
  public String header() {
    return header;
  }

  /** The address to count for this request. */
  public String resolve(String peer, @Nullable String headerValue) {
    if (header.isEmpty() || headerValue == null || !trustedPeer(peer)) {
      return peer;
    }
    String first = headerValue.split(",", 2)[0].strip();
    return isAddress(first) ? first : peer;
  }

  private static boolean isAddress(String value) {
    if (value.isEmpty() || value.length() > 45) {
      return false;
    }
    if (value.indexOf(':') >= 0) {
      return IPV6.matcher(value).matches() && value.chars().filter(c -> c == ':').count() >= 2;
    }
    return IPV4.matcher(value).matches();
  }

  /** Loopback, private (RFC 1918), link-local, unique-local and Tailscale (100.64.0.0/10) peers. */
  static boolean trustedPeer(String peer) {
    if (peer == null) {
      return false;
    }
    String p = peer.toLowerCase(java.util.Locale.ROOT);
    if (p.equals("::1")
        || p.equals("0:0:0:0:0:0:0:1")
        || p.startsWith("fc")
        || p.startsWith("fd")
        || p.startsWith("fe80:")) {
      return true;
    }
    String[] parts = p.split("\\.");
    if (parts.length != 4) {
      return false;
    }
    try {
      int a = Integer.parseInt(parts[0]);
      int b = Integer.parseInt(parts[1]);
      return a == 127
          || a == 10
          || (a == 172 && b >= 16 && b <= 31)
          || (a == 192 && b == 168)
          || (a == 169 && b == 254)
          || (a == 100 && b >= 64 && b <= 127);
    } catch (NumberFormatException e) {
      return false;
    }
  }
}
