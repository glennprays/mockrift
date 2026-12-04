package dev.mockrift.shared.api;

import dev.mockrift.sandboxes.domain.Sandbox;
import dev.mockrift.sandboxes.service.SandboxService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/sandboxes")
public class SandboxController {

  private final SandboxService service;

  public SandboxController(SandboxService service) {
    this.service = service;
  }

  public record CreateSandboxRequest(
      @NotBlank @Size(max = 200) String name,
      @NotBlank @Size(max = 63) @Pattern(regexp = "^[a-z0-9-]+$") String slug) {}

  public record PatchSandboxRequest(String name, String slug) {}

  public record SandboxDto(UUID id, String slug, String name, String status, String createdAt, String updatedAt,
      Integer liveRevision, Integer draftRevision) {
    static SandboxDto from(Sandbox s, SandboxService.RevisionSummary revisions) {
      return new SandboxDto(s.getId(), s.getSlug(), s.getName(), s.getStatus(),
          s.getCreatedAt() == null ? null : s.getCreatedAt().toString(),
          s.getUpdatedAt() == null ? null : s.getUpdatedAt().toString(),
          s.isArchived() ? null : revisions.liveRevision(), revisions.draftRevision());
    }
  }

  /** Create response: the mock plus its generated signing secret, shown exactly once. */
  public record CreatedSandboxDto(UUID id, String slug, String name, String status, String createdAt,
      String updatedAt, Integer liveRevision, Integer draftRevision, String signingSecret) {}

  public record SigningSecretDto(String signingSecret) {}

  @PostMapping
  public ResponseEntity<CreatedSandboxDto> create(@Valid @RequestBody CreateSandboxRequest req) {
    SandboxService.Created created = service.create(req.slug(), req.name());
    SandboxDto s = SandboxDto.from(created.sandbox(), SandboxService.RevisionSummary.NONE);
    return ResponseEntity.status(HttpStatus.CREATED).body(new CreatedSandboxDto(s.id(), s.slug(), s.name(),
        s.status(), s.createdAt(), s.updatedAt(), null, null, created.signingSecret()));
  }

  @PostMapping("/{id}/signing-secret/rotate")
  public SigningSecretDto rotateSigningSecret(@PathVariable UUID id) {
    return new SigningSecretDto(service.rotateSigningSecret(id));
  }

  @GetMapping
  public Map<String, Object> list(
      @RequestParam(required = false) String status,
      @RequestParam(defaultValue = "0") int page,
      @RequestParam(defaultValue = "20") int size) {
    if (size < 1 || size > 100) {
      throw ApiException.badRequest("BAD_REQUEST", "size must be between 1 and 100");
    }
    List<Sandbox> page0 = service.list(status, page, size);
    Map<UUID, SandboxService.RevisionSummary> summaries =
        service.revisionSummaries(page0.stream().map(Sandbox::getId).toList());
    List<SandboxDto> items = page0.stream()
        .map(s -> SandboxDto.from(s, summaries.getOrDefault(s.getId(), SandboxService.RevisionSummary.NONE)))
        .toList();
    return Map.of("items", items, "total", service.count(status));
  }

  @GetMapping("/{id}")
  public SandboxDto get(@PathVariable UUID id) {
    return SandboxDto.from(service.get(id), service.revisionSummary(id));
  }

  @PatchMapping("/{id}")
  public SandboxDto patch(@PathVariable UUID id, @RequestBody PatchSandboxRequest req) {
    return SandboxDto.from(service.rename(id, req.name(), req.slug() != null), service.revisionSummary(id));
  }

  @PostMapping("/{id}/archive")
  public SandboxDto archive(@PathVariable UUID id) {
    return SandboxDto.from(service.archive(id), service.revisionSummary(id));
  }
}
