package dev.mockrift.sandboxes.service;

import dev.mockrift.simulation.delivery.CallbackHostPolicy;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

/**
 * Checks webhook receiver hosts against the operator's allowlist when a definition is published, so the failure
 * appears at the cause instead of later as an undelivered webhook. Delivery re-checks the dialed address
 * (CallbackClient), so this is feedback, not the security boundary.
 */
@Component
public class ReceiverHostValidator {

  private final CallbackHostPolicy policy;

  public ReceiverHostValidator(CallbackHostPolicy policy) {
    this.policy = policy;
  }

  public List<DefinitionValidator.ValidationError> check(Map<String, Object> definition) {
    List<DefinitionValidator.ValidationError> out = new ArrayList<>();
    if (!(definition.get("webhooks") instanceof List<?> hooks)) {
      return out;
    }
    for (int i = 0; i < hooks.size(); i++) {
      if (hooks.get(i) instanceof Map<?, ?> hook && hook.get("url") instanceof String url) {
        String host;
        try {
          host = URI.create(url).getHost();
        } catch (IllegalArgumentException e) {
          continue; // reported by the definition validator
        }
        if (host != null && !policy.isHostAllowed(host)) {
          out.add(new DefinitionValidator.ValidationError("/webhooks/" + i + "/url", "RECEIVER_NOT_ALLOWED",
              "receiver host " + host + " is not on the allowed list. Ask the server operator to add it."));
        }
      }
    }
    return out;
  }
}
