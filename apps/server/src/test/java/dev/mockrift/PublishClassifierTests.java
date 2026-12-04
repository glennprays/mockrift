package dev.mockrift;

import static org.assertj.core.api.Assertions.assertThat;

import dev.mockrift.sandboxes.service.PublishClassifier;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class PublishClassifierTests {

  private static Map<String, Object> def(long afterMs, String to, String body, String hookUrl) {
    return Map.of(
        "endpoints", List.of(Map.of("id", "ep-1", "method", "GET", "path", "/a", "response", Map.of("body", body))),
        "entities", List.of(Map.of("type", "pay", "states", List.of("a", "b"), "initialState", "a",
            "transitions", List.of(Map.of("from", "a", "to", to, "afterMs", afterMs)))),
        "webhooks", List.of(Map.of("name", "w", "url", hookUrl)));
  }

  @Test
  void responseAndWebhookChangesAreHot() {
    var diff = PublishClassifier.diff(def(100, "b", "x", "http://h/1"), def(100, "b", "y", "http://h/2"));
    assertThat(diff.classification()).isEqualTo(PublishClassifier.Class.HOT);
    assertThat(diff.changes()).isNotEmpty();
  }

  @Test
  void transitionTimingChangeIsState() {
    var diff = PublishClassifier.diff(def(100, "b", "x", "u"), def(200, "b", "x", "u"));
    assertThat(diff.classification()).isEqualTo(PublishClassifier.Class.STATE);
  }

  @Test
  void identicalAndFirstPublishAreHotAndChecksumIsStable() {
    assertThat(PublishClassifier.diff(def(1, "b", "x", "u"), def(1, "b", "x", "u")).changes()).isEmpty();
    assertThat(PublishClassifier.diff(null, def(1, "b", "x", "u")).classification()).isEqualTo(PublishClassifier.Class.HOT);
    assertThat(PublishClassifier.checksum(def(1, "b", "x", "u"))).isEqualTo(PublishClassifier.checksum(def(1, "b", "x", "u")));
  }
}
