package dev.mockrift.shared.security;

/** Who performs a management operation; recorded in Activity. The display name is a label, not an identity. */
public record Actor(Kind kind, String name) {

  public enum Kind {
    USER("user"), TOKEN("token"), ADMIN_TOKEN("admin-token"), AGENT("agent"), SYSTEM("system"), LOCAL("local");

    private final String wire;

    Kind(String wire) {
      this.wire = wire;
    }

    public String wire() {
      return wire;
    }
  }

  public static Actor user(String name) {
    return new Actor(Kind.USER, name);
  }

  public static Actor token(String name) {
    return new Actor(Kind.TOKEN, name);
  }

  public static final Actor ADMIN_TOKEN = new Actor(Kind.ADMIN_TOKEN, "admin token");
  public static final Actor LOCAL = new Actor(Kind.LOCAL, "local");
  public static final Actor SYSTEM = new Actor(Kind.SYSTEM, "system");
  public static final Actor AGENT = new Actor(Kind.AGENT, "Agent");
}
