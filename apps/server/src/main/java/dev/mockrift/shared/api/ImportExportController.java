package dev.mockrift.shared.api;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.mockrift.sandboxes.domain.JsonbConfig;
import dev.mockrift.sandboxes.domain.SandboxRevision;
import dev.mockrift.sandboxes.importing.DocumentParser;
import dev.mockrift.sandboxes.importing.ImportService;
import dev.mockrift.sandboxes.service.DefinitionValidator;
import dev.mockrift.sandboxes.service.SandboxService;
import java.util.List;
import java.util.UUID;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Import into a draft and export of any revision as JSON or YAML (ADR-0009). */
@RestController
@RequestMapping("/api/v1/sandboxes/{id}")
public class ImportExportController {

  public record ImportRequest(String content, String format) {}

  public record ImportResponse(RevisionController.RevisionDto revision, String detectedFormat, List<String> warnings,
      List<DefinitionValidator.ValidationError> errors) {}

  private static final ObjectMapper MAPPER = new ObjectMapper();

  private final SandboxService sandboxes;
  private final ImportService imports;
  private final DefinitionValidator validator;

  public ImportExportController(SandboxService sandboxes, ImportService imports, DefinitionValidator validator) {
    this.sandboxes = sandboxes;
    this.imports = imports;
    this.validator = validator;
  }

  @PostMapping("/drafts/{revision}/import")
  public ResponseEntity<ImportResponse> importIntoDraft(@PathVariable UUID id, @PathVariable int revision,
      @RequestHeader(value = "If-Match", required = false) String ifMatch,
      @RequestBody ImportRequest request) {
    if (ifMatch == null || ifMatch.isBlank()) {
      throw ApiException.badRequest("PRECONDITION_REQUIRED",
          "If-Match header with the draft's updatedAt epoch millis is required");
    }
    long expected;
    try {
      expected = Long.parseLong(ifMatch.replace("\"", "").trim());
    } catch (NumberFormatException e) {
      throw ApiException.badRequest("PRECONDITION_INVALID", "If-Match must be the draft's updatedAt epoch millis");
    }
    String format = request.format() == null ? "auto" : request.format();
    if (!List.of("auto", "mockrift", "openapi").contains(format)) {
      throw ApiException.badRequest("BAD_REQUEST", "format must be auto, mockrift or openapi");
    }
    if (request.content() == null) {
      throw ApiException.badRequest("BAD_REQUEST", "content is required");
    }
    ImportService.ImportResult result = imports.convert(request.content(), format);
    SandboxRevision r = sandboxes.updateDraft(id, revision, expected, result.definition(),
        JsonbConfig.checksum(result.definition()));
    List<DefinitionValidator.ValidationError> errors = validator.validate(r.definitionAsMap()).errors();
    return ResponseEntity.ok()
        .header("ETag", "\"" + r.getUpdatedAt().toInstant().toEpochMilli() + "\"")
        .body(new ImportResponse(RevisionController.RevisionDto.from(r), result.detectedFormat(), result.warnings(),
            errors));
  }

  @GetMapping("/revisions/{revision}/export")
  public ResponseEntity<String> export(@PathVariable UUID id, @PathVariable int revision,
      @RequestParam(defaultValue = "json") String format) {
    if (!"json".equals(format) && !"yaml".equals(format)) {
      throw ApiException.badRequest("BAD_REQUEST", "format must be json or yaml");
    }
    SandboxRevision r = sandboxes.revision(id, revision);
    String slug = sandboxes.get(id).getSlug();
    JsonNode node = MAPPER.valueToTree(r.definitionAsMap());
    boolean yaml = "yaml".equals(format);
    return ResponseEntity.ok()
        .contentType(MediaType.parseMediaType(yaml ? "application/yaml" : "application/json"))
        .header("Content-Disposition",
            "attachment; filename=\"" + slug + "-rev" + revision + (yaml ? ".yaml" : ".json") + "\"")
        .body(yaml ? DocumentParser.toYaml(node) : DocumentParser.toJson(node));
  }
}
