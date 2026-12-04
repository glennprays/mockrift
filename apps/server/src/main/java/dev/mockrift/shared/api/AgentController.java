package dev.mockrift.shared.api;

import dev.mockrift.ai.AgentService;
import dev.mockrift.shared.security.ActorContext;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Conversations scoped to one mock, and the decision on an action that waits for approval (ADR-0014). */
@RestController
@RequestMapping("/api/v1")
public class AgentController {

  public record CreateRequest(UUID providerId, String model, String effort) {}

  public record MessageRequest(String text) {}

  public record DecisionRequest(boolean allow) {}

  private final AgentService agent;

  public AgentController(AgentService agent) {
    this.agent = agent;
  }

  @PostMapping("/sandboxes/{id}/agent/conversations")
  @ResponseStatus(HttpStatus.CREATED)
  public AgentService.Conversation create(@PathVariable UUID id, @RequestBody(required = false) CreateRequest r) {
    return r == null ? agent.create(id, null, null, null) : agent.create(id, r.providerId(), r.model(), r.effort());
  }

  @GetMapping("/sandboxes/{id}/agent/conversations/{conversationId}")
  public AgentService.Detail get(@PathVariable UUID id, @PathVariable UUID conversationId) {
    return agent.detail(id, conversationId);
  }

  @PostMapping("/sandboxes/{id}/agent/conversations/{conversationId}/messages")
  public AgentService.Turn send(@PathVariable UUID id, @PathVariable UUID conversationId, @RequestBody MessageRequest r) {
    return agent.send(id, conversationId, r.text());
  }

  /** Only a signed-in person's call can decide; the display name is who approved it in Activity. */
  @PostMapping("/agent/actions/{actionId}/decision")
  public AgentService.Turn decide(@PathVariable UUID actionId, @RequestBody DecisionRequest r) {
    return agent.decide(actionId, r.allow(), ActorContext.current().name());
  }
}
