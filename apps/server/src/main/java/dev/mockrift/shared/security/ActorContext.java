package dev.mockrift.shared.security;

import java.util.function.Supplier;

/**
 * The actor of the current management call. Set by {@link AccessFilter}; services read it so the
 * UI, API tokens and the agent leave the same Activity trail. Defaults to SYSTEM (workers, startup).
 */
public final class ActorContext {

  private static final ThreadLocal<Actor> CURRENT = new ThreadLocal<>();

  private ActorContext() {}

  public static Actor current() {
    Actor actor = CURRENT.get();
    return actor == null ? Actor.SYSTEM : actor;
  }

  static void set(Actor actor) {
    CURRENT.set(actor);
  }

  static void clear() {
    CURRENT.remove();
  }

  public static <T> T runAs(Actor actor, Supplier<T> body) {
    Actor previous = CURRENT.get();
    CURRENT.set(actor);
    try {
      return body.get();
    } finally {
      if (previous == null) {
        CURRENT.remove();
      } else {
        CURRENT.set(previous);
      }
    }
  }
}
