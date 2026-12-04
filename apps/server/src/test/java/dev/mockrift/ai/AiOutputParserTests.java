package dev.mockrift.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class AiOutputParserTests {

  @Test
  void extractsJsonFromFenceAndProseAndForcesSchemaVersion() throws Exception {
    String reply = "Here you go:\n```json\n{\"schemaVersion\":\"0.2\",\"name\":\"x\",\"endpoints\":[]}\n```\nEnjoy";
    Map<String, Object> def = AiOutputParser.parse(reply);
    assertThat(def).containsEntry("schemaVersion", "0.3").containsEntry("name", "x");
  }

  @Test
  void rejectsNoBracesAndDuplicateKeys() {
    assertThatThrownBy(() -> AiOutputParser.parse("sorry, no")).isInstanceOf(AiOutputParser.OutputInvalid.class);
    assertThatThrownBy(() -> AiOutputParser.parse("{\"name\":\"a\",\"name\":\"b\"}"))
        .isInstanceOf(AiOutputParser.OutputInvalid.class);
  }

  @Test
  @SuppressWarnings("unchecked")
  void removesEndpointIdAndDropsUnknownFieldsWithWarning() throws Exception {
    String reply = "{\"name\":\"x\",\"endpoints\":[{\"id\":\"e1\",\"method\":\"GET\",\"path\":\"/a\","
        + "\"script\":\"boom\",\"response\":{\"status\":200,\"hook\":1}}]}";
    Map<String, Object> def = AiOutputParser.parse(reply);
    Map<String, Object> ep = ((List<Map<String, Object>>) def.get("endpoints")).get(0);
    assertThat(ep).doesNotContainKeys("id", "script");
    assertThat((Map<String, Object>) ep.get("response")).doesNotContainKey("hook");
    assertThat((List<String>) def.get("warnings")).containsExactly(
        "dropped unknown field /endpoints/0/script", "dropped unknown field /endpoints/0/response/hook");
  }
}
