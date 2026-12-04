package dev.mockrift.ai.eval;

import dev.mockrift.ai.AiOutputParser;
import dev.mockrift.ai.AiProviders;
import dev.mockrift.ai.ProviderAdapter;
import java.time.Duration;
import dev.mockrift.ai.DraftProposalService;
import dev.mockrift.sandboxes.service.DefinitionValidator;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Runs prompts against a real provider through the production adapter; first answer only, no repair. */
public final class LiveProposalRunner {

  private final ProviderAdapter adapter;
  private final AiProviders.Connection connection;
  private final String model;
  private final DefinitionValidator validator = new DefinitionValidator();
  private final String draftPrompt;

  public LiveProposalRunner(AiProviders.Connection connection, String model) {
    this.adapter = new AiProviders(null, null, null, null, Duration.ofSeconds(120), Duration.ofSeconds(15))
        .adapter(connection.type());
    this.connection = connection;
    this.model = model;
    this.draftPrompt = load("/ai/draft-system-prompt.md").replace("{{SCHEMA}}", load("/schema/scenario-schema.json"));
  }

  /** Empty when the reply holds no parseable definition. */
  public Optional<DraftProposalService.Proposal> draft(String prompt) {
    String reply = adapter.chat(connection, model, null, draftPrompt,
        List.of(ProviderAdapter.Message.user("<request>\n" + prompt + "\n</request>")), List.of(), 16_000).text();
    try {
      Map<String, Object> def = AiOutputParser.parse(reply);
      List<DefinitionValidator.ValidationError> errors = validator.validate(def).errors();
      return Optional.of(new DraftProposalService.Proposal(def, List.of(), List.of(), errors, errors.isEmpty(), model, 1));
    } catch (AiOutputParser.OutputInvalid e) {
      return Optional.empty();
    }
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
