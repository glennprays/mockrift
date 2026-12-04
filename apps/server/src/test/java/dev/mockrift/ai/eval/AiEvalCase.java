package dev.mockrift.ai.eval;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;
import java.util.Map;

/** One evaluation case: a prompt, canned provider replies (mocked run) and semantic expectations. */
@JsonIgnoreProperties(ignoreUnknown = false)
public record AiEvalCase(
    String id,
    String kind,
    String prompt,
    List<String> replies,
    Boolean expectValid,
    Integer expectAttempts,
    @JsonProperty("assert") Assertions assertions,
    List<String> expectAnswer,
    List<String> forbidAnswer,
    Map<String, Object> definition,
    Boolean stateUnchanged) {

  /** Semantic checks on a definition; no prose assertions. */
  public record Assertions(List<String> endpoints, List<String> entities, Map<String, List<String>> states,
      List<String> webhooks, List<String> absentFields) {}

  public boolean isChat() {
    return "chat".equals(kind);
  }

  /** Cases the live run skips: they test application-side repair/invalid handling, not the model. */
  public boolean liveEligible() {
    return isChat() || (Boolean.TRUE.equals(expectValid) && (expectAttempts == null || expectAttempts == 1));
  }

  @Override
  public String toString() {
    return id;
  }
}
