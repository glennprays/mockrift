package dev.mockrift.shared.api;

import dev.mockrift.mocks.MockImports;
import dev.mockrift.mocks.MockTemplates;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Import (OpenAPI 3, Postman v2.1) and the four starting templates (ADR-0015, brief v2 section 7). */
@RestController
@RequestMapping("/api/v1")
public class MockImportController {

  public record AnalyzeRequest(String text, String url, UUID mockId) {}

  public record ApplyRequest(String analysisId, String newMockName, UUID mockId, List<String> include, List<String> replace) {}

  public record FromTemplateRequest(String templateId, String name) {}

  private final MockImports imports;
  private final MockTemplates templates;

  public MockImportController(MockImports imports, MockTemplates templates) {
    this.imports = imports;
    this.templates = templates;
  }

  @PostMapping("/import/analyze")
  public MockImports.Analyzed analyze(@RequestBody AnalyzeRequest req) {
    return imports.analyze(req.text(), req.url(), req.mockId());
  }

  @PostMapping("/import/apply")
  public MockImports.Applied apply(@RequestBody ApplyRequest req) {
    return imports.apply(req.analysisId(), req.newMockName(), req.mockId(),
        req.include() == null ? List.of() : req.include(), req.replace() == null ? List.of() : req.replace());
  }

  @GetMapping("/mock-templates")
  public Map<String, List<MockTemplates.Template>> list() {
    return Map.of("items", templates.list());
  }

  @PostMapping("/mocks/from-template")
  public ResponseEntity<MockTemplates.Started> fromTemplate(@RequestBody FromTemplateRequest req) {
    return ResponseEntity.status(HttpStatus.CREATED).body(templates.create(req.templateId(), req.name()));
  }
}
