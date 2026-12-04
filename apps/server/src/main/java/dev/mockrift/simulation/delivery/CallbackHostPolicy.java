package dev.mockrift.simulation.delivery;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Where callbacks may be sent (ADR-0008, D-009). Default deny: a destination
 * host must be listed in mockrift.callbacks.allowed-hosts, loopback and
 * private addresses included. Even a listed host is refused when it resolves
 * to a link-local (which covers the cloud metadata address), unspecified or
 * multicast address. The address check runs on the address actually dialed,
 * so a DNS answer that changes between checks cannot bypass it.
 */
@Component
public class CallbackHostPolicy {

  private final Set<String> allowed = new HashSet<>();

  public CallbackHostPolicy(@Value("${mockrift.callbacks.allowed-hosts:}") String allowedHosts) {
    for (String entry : allowedHosts.split(",")) {
      String normalized = normalize(entry);
      if (!normalized.isEmpty()) {
        allowed.add(normalized);
      }
    }
  }

  /** The operator's allowlist, sorted, for read-only display. */
  public java.util.List<String> allowedHosts() {
    return allowed.stream().sorted().toList();
  }

  public boolean isHostAllowed(String host) {
    return host != null && allowed.contains(normalize(host));
  }

  /** Addresses never callable, whatever the allowlist says. */
  public static boolean isForbiddenAddress(InetAddress address) {
    return address.isLinkLocalAddress() || address.isAnyLocalAddress() || address.isMulticastAddress();
  }

  /** Lowercases names; IP literals are reduced to their canonical text so 0:0:0:0:0:0:0:1 equals ::1. */
  static String normalize(String host) {
    String h = host.trim().toLowerCase(Locale.ROOT);
    if (h.startsWith("[") && h.endsWith("]")) {
      h = h.substring(1, h.length() - 1);
    }
    if (h.isEmpty()) {
      return h;
    }
    boolean literal = h.indexOf(':') >= 0 || h.chars().allMatch(c -> c == '.' || Character.isDigit(c));
    if (literal) {
      try {
        return InetAddress.getByName(h).getHostAddress();
      } catch (UnknownHostException e) {
        return h;
      }
    }
    return h;
  }
}
