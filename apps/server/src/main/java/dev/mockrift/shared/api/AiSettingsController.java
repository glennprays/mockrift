package dev.mockrift.shared.api;

import dev.mockrift.ai.AiSettingsService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** AI provider settings, model listing and draft proposals (ADR-0010). */
@RestController
@RequestMapping("/api/v1/ai")
public class AiSettingsController {

  public record SaveRequest(String baseUrl, String model, String apiKey, Boolean consent) {}

  private final AiSettingsService settings;

  public AiSettingsController(AiSettingsService settings) {
    this.settings = settings;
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
}
