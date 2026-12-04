package dev.mockrift.shared.api;

import dev.mockrift.sandboxes.domain.SandboxRevision;
import dev.mockrift.sandboxes.service.DefinitionValidator;
import dev.mockrift.sandboxes.service.SandboxService;
import jakarta.validation.constraints.NotBlank;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/sandboxes/{id}")
public class RevisionController {

  private final SandboxService service;

  public RevisionController(SandboxService service) {
    this.service = service;
  }

  public record CreateDraftRequest(Integer fromRevision) {}

  public record RevisionDto(
      UUID sandboxId, int revision, String status, String schemaVersion, String checksum,
      Object definition, String publishedAt, String updatedAt) {

    static RevisionDto from(SandboxRevision r) {
      return new RevisionDto(r.getSandboxId(), r.getRevision(), r.getStatus(), r.getSchemaVersion(),
          r.getChecksum(), r.definitionAsMap(),
          r.getPublishedAt() == null ? null : r.getPublishedAt().toString(),
          r.getUpdatedAt() == null ? null : r.getUpdatedAt().toString());
    }
  }

  public record ValidateResponse(boolean valid, List<DefinitionValidator.ValidationError> errors, List<String> warnings) {}

  @PostMapping("/drafts")
  public ResponseEntity<RevisionDto> createDraft(@PathVariable UUID id,
      @RequestBody(required = false) CreateDraftRequest req) {
    SandboxRevision r = service.createDraft(id, req == null ? null : req.fromRevision());
    return ResponseEntity.status(201).body(RevisionDto.from(r));
  }

  @GetMapping("/revisions")
  public Map<String, Object> revisions(@PathVariable UUID id) {
    List<RevisionDto> items = service.revisions(id).stream().map(RevisionDto::from).toList();
    return Map.of("items", items, "total", items.size());
  }

  @GetMapping("/revisions/{revision}")
  public ResponseEntity<RevisionDto> revision(@PathVariable UUID id, @PathVariable int revision) {
    SandboxRevision r = service.revision(id, revision);
    return ResponseEntity.ok()
        .header("ETag", "\"" + r.getUpdatedAt().toInstant().toEpochMilli() + "\"")
        .body(RevisionDto.from(r));
  }

  @PutMapping("/drafts/{revision}")
  public ResponseEntity<RevisionDto> updateDraft(@PathVariable UUID id, @PathVariable int revision,
      @RequestHeader(value = "If-Match", required = false) String ifMatch,
      @RequestBody Map<String, Object> definition) {
    if (ifMatch == null || ifMatch.isBlank()) {
      throw ApiException.badRequest("PRECONDITION_REQUIRED", "If-Match header with the draft's updatedAt epoch millis is required");
    }
    long expected;
    try {
      expected = Long.parseLong(ifMatch.replace("\"", "").trim());
    } catch (NumberFormatException e) {
      throw ApiException.badRequest("PRECONDITION_INVALID", "If-Match must be the draft's updatedAt epoch millis");
    }
    SandboxRevision r = service.updateDraft(id, revision, expected, definition,
        dev.mockrift.sandboxes.domain.JsonbConfig.checksum(definition));
    return ResponseEntity.ok()
        .header("ETag", "\"" + r.getUpdatedAt().toInstant().toEpochMilli() + "\"")
        .body(RevisionDto.from(r));
  }

  @PostMapping("/drafts/{revision}/validate")
  public ValidateResponse validate(@PathVariable UUID id, @PathVariable int revision) {
    DefinitionValidator.ValidationResult result = service.validateRevision(id, revision);
    return new ValidateResponse(result.valid(), result.errors(), result.warnings());
  }

  @PostMapping("/drafts/{revision}/publish")
  public ResponseEntity<RevisionDto> publish(@PathVariable UUID id, @PathVariable int revision,
      @RequestBody(required = false) PublishRequest request) {
    return ResponseEntity.ok(RevisionDto.from(service.publish(id, revision, request == null ? null : request.confirmChecksum())));
  }

  public record PublishRequest(String confirmChecksum) {}

  /** Says whether publishing keeps items (hot) or clears them (state), and lists what changed. Mutates nothing. */
  @GetMapping("/drafts/{revision}/publish-preview")
  public SandboxService.PublishPreview preview(@PathVariable UUID id, @PathVariable int revision) {
    return service.previewPublish(id, revision);
  }
}
