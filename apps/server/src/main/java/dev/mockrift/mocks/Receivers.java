package dev.mockrift.mocks;

import com.fasterxml.jackson.databind.JsonNode;
import dev.mockrift.simulation.delivery.CallbackHostPolicy;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

/** Receiver URLs of a mock and whether each host is allowed; shown on the receiver row and on failed deliveries. */
@Component
public class Receivers {

  public record Row(String url, String host, boolean allowed, String problem) {}

  private final CallbackHostPolicy policy;

  public Receivers(CallbackHostPolicy policy) {
    this.policy = policy;
  }

  /** Plain-words reason a receiver URL cannot be saved or used, or null. Link-local and metadata hosts are always refused. */
  public String problem(String url) {
    String syntax = ReceiverUrls.problem(url);
    if (syntax != null) {
      return syntax;
    }
    String host = URI.create(url).getHost();
    if (isMetadataHost(host)) {
      return host + " is a cloud metadata address and is never allowed.";
    }
    if (!policy.isHostAllowed(host)) {
      return host + " is outside the hosts this server allows.";
    }
    return null;
  }

  public List<Row> rows(JsonNode receivers) {
    List<Row> out = new ArrayList<>();
    for (JsonNode r : receivers) {
      String url = r.asText();
      String host;
      try {
        host = URI.create(url).getHost();
      } catch (IllegalArgumentException e) {
        host = null;
      }
      String problem = problem(url);
      out.add(new Row(url, host, problem == null, problem));
    }
    return out;
  }

  public Map<String, Object> policySummary() {
    return Map.of("allowedHosts", policy.allowedHosts());
  }

  static boolean isMetadataHost(String host) {
    if (host == null) {
      return false;
    }
    String h = host.toLowerCase(java.util.Locale.ROOT);
    return h.equals("metadata.google.internal") || h.equals("metadata") || h.startsWith("169.254.") || h.equals("fd00:ec2::254")
        || h.equals("[fd00:ec2::254]") || h.equals("100.100.100.200") || h.equals("metadata.azure.com");
  }
}
