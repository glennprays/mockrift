package dev.mockrift.ai.eval;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.mockrift.ai.AiProviderClient;
import dev.mockrift.ai.AiSettingsService;
import dev.mockrift.ai.DraftProposalService;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

/**
 * Manually triggered evaluation against a real provider ({@code make eval-live}). Requires
 * MOCKRIFT_EVAL_BASE_URL, MOCKRIFT_EVAL_API_KEY and MOCKRIFT_EVAL_MODEL. Repair and invalid-output cases are
 * excluded: the live run measures the model's first answer.
 */
@Tag("live-ai")
@EnabledIfEnvironmentVariable(named = "MOCKRIFT_EVAL_BASE_URL", matches = ".+")
class AiEvalLiveTests {

  static final double THRESHOLD = 0.60;
  private static final ObjectMapper MAPPER = new ObjectMapper();

  @Test
  void liveModelMeetsThreshold() {
    String baseUrl = System.getenv("MOCKRIFT_EVAL_BASE_URL");
    String apiKey = System.getenv("MOCKRIFT_EVAL_API_KEY");
    String model = System.getenv("MOCKRIFT_EVAL_MODEL");
    if (isBlank(baseUrl) || isBlank(apiKey) || isBlank(model)) {
      throw new IllegalArgumentException(
          "MOCKRIFT_EVAL_BASE_URL, MOCKRIFT_EVAL_API_KEY and MOCKRIFT_EVAL_MODEL are all required");
    }
    LiveProposalRunner runner = new LiveProposalRunner(
        new AiProviderClient(Duration.ofSeconds(120), Duration.ofSeconds(15)),
        new AiSettingsService.Connection(baseUrl.replaceAll("/+$", ""), apiKey, model));

    List<AiEvalCase> cases = AiEvalCases.load().stream().filter(AiEvalCase::liveEligible).toList();
    List<String> summary = new ArrayList<>();
    int valid = 0;
    for (AiEvalCase c : cases) {
      long started = System.nanoTime();
      List<String> failures = new ArrayList<>();
      try {
        if (c.isChat()) {
          failures.addAll(AiEvalCases.checkAnswer(runner.chat(c.prompt(), c.definition()), c));
        } else {
          Optional<DraftProposalService.Proposal> proposal = runner.draft(c.prompt());
          if (proposal.isEmpty()) {
            failures.add("no parseable definition");
          } else {
            if (!proposal.get().valid()) {
              failures.add("schema/validator errors: " + proposal.get().errors().size());
            }
            JsonNode def = MAPPER.valueToTree(proposal.get().definition());
            failures.addAll(AiEvalCases.check(def, c));
          }
        }
      } catch (RuntimeException | com.fasterxml.jackson.core.JsonProcessingException e) {
        failures.add("provider call failed: " + e.getMessage());
      }
      long ms = (System.nanoTime() - started) / 1_000_000;
      boolean ok = failures.isEmpty();
      if (ok) {
        valid++;
      }
      String line = c.id() + ", " + (ok ? "valid" : "INVALID " + failures) + ", " + ms + "ms";
      summary.add(line);
      System.out.println("LIVE " + line);
    }
    System.out.println("LIVE EVAL " + valid + "/" + cases.size() + " valid");
    assertThat((double) valid / cases.size()).as(String.join("\n", summary)).isGreaterThanOrEqualTo(THRESHOLD);
  }

  private static boolean isBlank(String s) {
    return s == null || s.isBlank();
  }
}
