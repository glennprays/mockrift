package dev.mockrift.sandboxes.service;

import java.text.Normalizer;
import java.util.Locale;
import java.util.function.Predicate;

/** Mock address rules: lower case, digits and dashes, at most 63 characters. Mirrors the web preview. */
public final class Slugs {

  private Slugs() {}

  public static String slugify(String name) {
    if (name == null) {
      return "";
    }
    String s = Normalizer.normalize(name, Normalizer.Form.NFKD).replaceAll("\\p{M}+", "")
        .toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-").replaceAll("^-+|-+$", "");
    if (s.length() > 63) {
      s = s.substring(0, 63).replaceAll("-+$", "");
    }
    return s;
  }

  /** The first free address: {@code base}, then {@code base-2}, {@code base-3} … within the length limit. */
  public static String firstFree(String base, Predicate<String> taken) {
    if (base.isEmpty() || !taken.test(base)) {
      return base;
    }
    for (int n = 2; n < 1000; n++) {
      String suffix = "-" + n;
      String candidate = (base.length() + suffix.length() > 63 ? base.substring(0, 63 - suffix.length()) : base) + suffix;
      if (!taken.test(candidate)) {
        return candidate;
      }
    }
    throw new IllegalStateException("no free address for " + base);
  }
}
