package dev.mockrift.shared.api;

import dev.mockrift.ai.AiChatService;
import dev.mockrift.ai.AiProviderClient;
import dev.mockrift.ai.AiSettingsService;
import dev.mockrift.ai.DraftProposalService;
import java.util.List;
import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** AI provider settings, model listing and draft proposals (ADR-0010). */
@RestController
@RequestMapping("/api/v1/ai")
public class AiSettingsController {

  public record SaveRequest(String baseUrl, String model, String apiKey, Boolean consent) {}

  public record DraftRequest(String prompt) {}

  public record ChatRequest(String prompt, Map<String, Object> definition) {}

  public record EnrichRequest(Map<String, Object> definition, String instructions) {}

  private final AiSettingsService settings;
  private final AiProviderClient client;
  private final DraftProposalService proposals;
  private final AiChatService chat;

  public AiSettingsController(AiSettingsService settings, AiProviderClient client, DraftProposalService proposals,
      AiChatService chat) {
    this.settings = settings;
    this.client = client;
    this.proposals = proposals;
    this.chat = chat;
  }

  @GetMapping("/settings")
  public AiSettingsService.View getSettings() {
    return settings.get();
  }

  @PutMapping("/settings")
  public AiSettingsService.View saveSettings(@RequestBody SaveRequest request) {
    return settings.save(request.baseUrl(), request.model(), request.apiKey(), Boolean.TRUE.equals(request.consent()));
  }

  @DeleteMapping("/settings")
  public ResponseEntity<Void> clearSettings() {
    settings.clear();
    return ResponseEntity.noContent().build();
  }

  /** Lists the provider's models; doubles as the connection test. */
  @GetMapping("/models")
  public Map<String, List<String>> models() {
    AiSettingsService.Connection c = settings.requireConnection(false);
    return Map.of("models", client.listModels(c.baseUrl(), c.apiKey()));
  }

  /** Returns a validated proposal; nothing is persisted. */
  @PostMapping("/drafts")
  public DraftProposalService.Proposal draft(@RequestBody DraftRequest request) {
    return proposals.generate(request.prompt());
  }

  /** Single-turn free-form chat; nothing is persisted. */
  @PostMapping("/chat")
  public AiChatService.ChatReply chat(@RequestBody ChatRequest request) {
    return chat.ask(request.prompt(), request.definition());
  }

  /** Proposes improvements to an existing draft definition; nothing is persisted. */
  @PostMapping("/enrichments")
  public DraftProposalService.Proposal enrich(@RequestBody EnrichRequest request) {
    return proposals.enrich(request.definition(), request.instructions());
  }
}
