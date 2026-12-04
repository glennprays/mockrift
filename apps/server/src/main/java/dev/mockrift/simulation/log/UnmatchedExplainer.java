package dev.mockrift.simulation.log;

import com.github.tomakehurst.wiremock.client.WireMock;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Says why a call did not match, in plain words: the closest endpoint and the first rule that failed. Pure function
 * of the live definition and the recorded call, so the answer is the same every time and nothing is guessed.
 */
public final class UnmatchedExplainer {

  public record Explanation(String closestEndpoint, List<String> reasons) {}

  private UnmatchedExplainer() {}

  /** {@code url} is the recorded path with query, e.g. /s/payments/transfers?x=1. */
  public static Explanation explain(Map<String, Object> definition, String slug, String method, String url,
      Map<String, String> headers, String body) {
    if (definition == null) {
      return new Explanation(null, List.of("The mock had no published revision when this call arrived."));
    }
    URI uri = URI.create(url.replace(" ", "%20"));
    String path = uri.getRawPath() == null ? "/" : uri.getRawPath();
    String prefix = "/s/" + slug;
    path = path.startsWith(prefix) ? path.substring(prefix.length()) : path;
    if (path.isEmpty()) {
      path = "/";
    }
    Map<String, String> query = parseQuery(uri.getRawQuery());

    Map<String, Object> best = null;
    int bestScore = -1;
    int bestFailures = Integer.MAX_VALUE;
    List<String> bestReasons = List.of();
    if (definition.get("endpoints") instanceof List<?> endpoints) {
      for (Object o : endpoints) {
        if (!(o instanceof Map<?, ?> raw)) {
          continue;
        }
        @SuppressWarnings("unchecked")
        Map<String, Object> ep = (Map<String, Object>) raw;
        boolean pathOk = pathMatches(String.valueOf(ep.get("path")), path);
        boolean methodOk = method.equalsIgnoreCase(String.valueOf(ep.get("method")));
        int score = (pathOk ? 2 : 0) + (methodOk ? 1 : 0);
        List<String> reasons = new ArrayList<>();
        if (pathOk && methodOk) {
          reasons.addAll(ruleFailures(ep, query, headers, body));
        } else if (pathOk) {
          reasons.add("The path matches, but this endpoint answers " + ep.get("method") + " and the call was " + method + ".");
        }
        if (!pathOk) {
          continue; // a method match alone is not "closest": naming it would send the reader to the wrong endpoint
        }
        if (score > bestScore || (score == bestScore && reasons.size() < bestFailures)) {
          best = ep;
          bestScore = score;
          bestFailures = reasons.size();
          bestReasons = reasons;
        }
      }
    }
    if (best == null || bestScore == 0) {
      return new Explanation(null, List.of("No endpoint in the live revision has the path " + path + "."));
    }
    String name = best.get("method") + " " + best.get("path");
    if (bestReasons.isEmpty()) {
      return new Explanation(name, List.of("The live revision now has an endpoint that matches this call. It was "
          + "answered with no match because the mock was different when the call arrived."));
    }
    return new Explanation(name, bestReasons);
  }

  private static List<String> ruleFailures(Map<String, Object> ep, Map<String, String> query,
      Map<String, String> headers, String body) {
    List<String> out = new ArrayList<>();
    if (!(ep.get("match") instanceof Map<?, ?> match)) {
      return out;
    }
    if (match.get("query") instanceof Map<?, ?> rules) {
      rules.forEach((k, v) -> {
        String actual = query.get(String.valueOf(k));
        if (!String.valueOf(v).equals(actual)) {
          out.add("Query parameter " + k + " must be " + v + ", " + (actual == null ? "but it was missing." : "but it was " + actual + "."));
        }
      });
    }
    if (match.get("headers") instanceof Map<?, ?> rules) {
      Map<String, String> lower = new HashMap<>();
      headers.forEach((k, v) -> lower.put(k.toLowerCase(Locale.ROOT), v));
      rules.forEach((k, v) -> {
        String actual = lower.get(String.valueOf(k).toLowerCase(Locale.ROOT));
        if (!String.valueOf(v).equals(actual)) {
          out.add("Header " + k + " must be " + v + ", " + (actual == null ? "but it was missing." : "but it was " + actual + "."));
        }
      });
    }
    if (match.get("bodyJsonPath") instanceof Map<?, ?> rules) {
      rules.forEach((k, v) -> {
        if (!bodyRuleHolds(body, String.valueOf(k), String.valueOf(v))) {
          out.add("Body field " + k + " must be " + v + ", but the call's body does not have it.");
        }
      });
    }
    return out;
  }

  /**
   * Asked of WireMock itself, the engine that serves the call, so the explanation agrees with the matcher. Returns
   * the expected value when the rule holds, so a passing rule never produces a reason.
   */
  private static boolean bodyRuleHolds(String body, String path, String expected) {
    if (body == null || body.isBlank()) {
      return false;
    }
    try {
      return WireMock.matchingJsonPath(path, WireMock.equalTo(expected)).match(body).isExactMatch();
    } catch (RuntimeException e) {
      return false;
    }
  }

  private static boolean pathMatches(String template, String path) {
    StringBuilder regex = new StringBuilder();
    int i = 0;
    while (i < template.length()) {
      int open = template.indexOf('{', i);
      if (open < 0) {
        regex.append(Pattern.quote(template.substring(i)));
        break;
      }
      int close = template.indexOf('}', open);
      if (close < 0) {
        regex.append(Pattern.quote(template.substring(i)));
        break;
      }
      regex.append(Pattern.quote(template.substring(i, open))).append("[^/]+");
      i = close + 1;
    }
    return path.matches(regex.toString());
  }

  private static Map<String, String> parseQuery(String raw) {
    Map<String, String> out = new HashMap<>();
    if (raw == null) {
      return out;
    }
    for (String pair : raw.split("&")) {
      if (pair.isEmpty()) {
        continue;
      }
      int eq = pair.indexOf('=');
      String k = URLDecoder.decode(eq < 0 ? pair : pair.substring(0, eq), StandardCharsets.UTF_8);
      String v = eq < 0 ? "" : URLDecoder.decode(pair.substring(eq + 1), StandardCharsets.UTF_8);
      out.putIfAbsent(k, v);
    }
    return out;
  }
}
