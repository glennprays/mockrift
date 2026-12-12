package dev.mockrift.shared.api;

import dev.mockrift.ai.AgentTools;
import dev.mockrift.ai.AiProviders;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Model providers, defaults and what the agent may do. Keys are write-only. */
@RestController
@RequestMapping("/api/v1/ai")
public class AiController {

  public record ProviderRequest(String type, String name, String baseUrl, String apiKey) {}

  public record ProviderUpdate(String name, String baseUrl, String apiKey) {}

  public record DefaultsRequest(UUID providerId, String model, String effort) {}

  public record ToolModeRequest(String mode) {}

  private final AiProviders providers;
  private final AgentTools tools;

  public AiController(AiProviders providers, AgentTools tools) {
    this.providers = providers;
    this.tools = tools;
  }

  @GetMapping("/config")
  public AiProviders.Config config() {
    return providers.config();
  }

  @PostMapping("/providers")
  @ResponseStatus(HttpStatus.CREATED)
  public AiProviders.Provider create(@RequestBody ProviderRequest r) {
    return providers.create(r.type(), r.name(), r.baseUrl(), r.apiKey());
  }

  @PutMapping("/providers/{providerId}")
  public AiProviders.Provider update(@PathVariable UUID providerId, @RequestBody ProviderUpdate r) {
    return providers.update(providerId, r.name(), r.baseUrl(), r.apiKey());
  }

  @DeleteMapping("/providers/{providerId}")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void delete(@PathVariable UUID providerId) {
    providers.delete(providerId);
  }

  @GetMapping("/models")
  public Map<String, List<AiProviders.Model>> models() {
    return Map.of("items", providers.models());
  }

  @PutMapping("/defaults")
  public AiProviders.Defaults setDefaults(@RequestBody DefaultsRequest r) {
    return providers.setDefaults(r.providerId(), r.model(), r.effort());
  }

  @GetMapping("/tool-settings")
  public Map<String, List<AgentTools.Setting>> toolSettings() {
    return Map.of("items", tools.settings());
  }

  @PutMapping("/tool-settings/{tool}")
  public AgentTools.Setting setTool(@PathVariable String tool, @RequestBody ToolModeRequest r) {
    return tools.set(tool, r.mode());
  }
}
