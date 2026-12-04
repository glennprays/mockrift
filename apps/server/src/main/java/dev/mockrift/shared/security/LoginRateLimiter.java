package dev.mockrift.shared.security;

import java.time.Clock;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Bounded sliding-window limiter for failed sign-ins, per remote address and globally. In memory per JVM;
 * the address map is capped so a flood of sources cannot grow it. Checked before the password is hashed so
 * the Argon2 cost cannot be abused.
 */
@Component
public class LoginRateLimiter {

  private static final int MAX_TRACKED_ADDRESSES = 10_000;

  private final Clock clock;
  private final int perAddress;
  private final int global;
  private final long windowMillis;
  private final Map<String, Deque<Long>> byAddress = new HashMap<>();
  private final Deque<Long> all = new ArrayDeque<>();

  public LoginRateLimiter(Clock clock,
      @Value("${mockrift.security.login.max-failures-per-address:5}") int perAddress,
      @Value("${mockrift.security.login.max-failures-global:60}") int global,
      @Value("${mockrift.security.login.window:5m}") java.time.Duration window) {
    this.clock = clock;
    this.perAddress = perAddress;
    this.global = global;
    this.windowMillis = window.toMillis();
  }

  /** Seconds the caller must wait, or 0 when an attempt is allowed. */
  public synchronized long retryAfterSeconds(String address) {
    long now = clock.millis();
    prune(all, now);
    long wait = all.size() >= global ? waitFor(all, now) : 0;
    Deque<Long> own = byAddress.get(address);
    if (own != null) {
      prune(own, now);
      if (own.isEmpty()) {
        byAddress.remove(address);
      } else if (own.size() >= perAddress) {
        wait = Math.max(wait, waitFor(own, now));
      }
    }
    return wait;
  }

  public synchronized void recordFailure(String address) {
    long now = clock.millis();
    prune(all, now);
    all.addLast(now);
    if (!byAddress.containsKey(address) && byAddress.size() >= MAX_TRACKED_ADDRESSES) {
      byAddress.values().removeIf(d -> {
        prune(d, now);
        return d.isEmpty();
      });
      if (byAddress.size() >= MAX_TRACKED_ADDRESSES) {
        return; // still counted globally
      }
    }
    byAddress.computeIfAbsent(address, a -> new ArrayDeque<>()).addLast(now);
  }

  private long waitFor(Deque<Long> window, long now) {
    return Math.max(1, (window.peekFirst() + windowMillis - now + 999) / 1000);
  }

  private void prune(Deque<Long> window, long now) {
    while (!window.isEmpty() && window.peekFirst() <= now - windowMillis) {
      window.removeFirst();
    }
  }
}
