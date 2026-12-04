package dev.mockrift.ai.eval;

import dev.mockrift.ai.AiOutputParser;
import dev.mockrift.ai.AiProviderClient;
import dev.mockrift.ai.AiSettingsService;
import dev.mockrift.ai.DraftProposalService;
import dev.mockrift.sandboxes.service.DefinitionValidator;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Runs prompts against a real provider through the production client; first answer only, no repair. */
public final class LiveProposalRunner {

  private final AiProviderClient client;
  private final AiSettingsService.Connection connection;
  private final DefinitionValidator validator = new DefinitionValidator();
  private final String draftPrompt;
  private final String chatPrompt;

  public LiveProposalRunner(AiProviderClient client, AiSettingsService.Connection connection) {
    this.client = client;
    this.connection = connection;
    this.draftPrompt = load("/ai/draft-system-prompt.md").replace("{{SCHEMA}}", load("/schema/scenario-schema.json"));
    this.chatPrompt = load("/ai/chat-system-prompt.md");
  }

  /** Empty when the reply holds no parseable definition. */
  public Optional<DraftProposalService.Proposal> draft(String prompt) {
    String reply = client.chat(connection, draftPrompt, "<request>\n" + prompt + "\n</request>");
    try {
      Map<String, Object> def = AiOutputParser.parse(reply);
      List<DefinitionValidator.ValidationError> errors = validator.validate(def).errors();
      return Optional.of(new DraftProposalService.Proposal(def, List.of(), List.of(), errors, errors.isEmpty(),
          connection.model(), 1));
    } catch (AiOutputParser.OutputInvalid e) {
      return Optional.empty();
    }
  }

  public String chat(String prompt, Map<String, Object> definition) throws com.fasterxml.jackson.core.JsonProcessingException {
    String json = definition == null ? null : new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsString(definition);
    return client.chat(connection, chatPrompt, dev.mockrift.ai.AiChatService.userMessage(prompt, json)).trim();
  }

  private static String load(String resource) {
    try (var in = LiveProposalRunner.class.getResourceAsStream(resource)) {
      if (in == null) {
        throw new IllegalStateException("missing classpath resource " + resource);
      }
      return new String(in.readAllBytes(), StandardCharsets.UTF_8).stripTrailing();
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }
}
