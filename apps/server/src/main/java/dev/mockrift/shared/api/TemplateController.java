package dev.mockrift.shared.api;

import dev.mockrift.sandboxes.importing.ImportService;
import dev.mockrift.sandboxes.service.DefinitionValidator;
import dev.mockrift.sandboxes.service.SandboxService;
import dev.mockrift.sandboxes.service.Slugs;
import dev.mockrift.sandboxes.templates.TemplateService;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Ways to start a mock: a template, or an imported OpenAPI/Mockrift document; plus the address preview. */
@RestController
@RequestMapping("/api/v1")
public class TemplateController {

  public record FromTemplateRequest(String templateId, String name, String receiverUrl) {}

  public record FromImportRequest(String name, String content, String format) {}

  public record StartedMockDto(SandboxController.CreatedSandboxDto mock, List<String> warnings,
      List<DefinitionValidator.ValidationError> problems) {}

  private final TemplateService templates;
  private final SandboxService sandboxes;
  private final ImportService imports;
  private final DefinitionValidator validator;

  public TemplateController(TemplateService templates, SandboxService sandboxes, ImportService imports,
      DefinitionValidator validator) {
    this.templates = templates;
    this.sandboxes = sandboxes;
    this.imports = imports;
    this.validator = validator;
  }

  @GetMapping("/templates")
  public Map<String, List<TemplateService.Template>> list() {
    return Map.of("items", templates.list());
  }

  @GetMapping("/sandboxes/slug-check")
  public SandboxService.SlugCheck slugCheck(@RequestParam String name) {
    return sandboxes.checkSlug(name);
  }

  @PostMapping("/sandboxes/from-template")
  public ResponseEntity<StartedMockDto> fromTemplate(@RequestBody FromTemplateRequest request) {
    TemplateService.FromTemplate made = templates.create(request.templateId(), request.name(), request.receiverUrl());
    return ResponseEntity.status(HttpStatus.CREATED)
        .body(new StartedMockDto(dto(made.created()), List.of(), made.warnings()));
  }

  /** The document is converted first; one that cannot be imported creates nothing. */
  @PostMapping("/sandboxes/from-import")
  public ResponseEntity<StartedMockDto> fromImport(@RequestBody FromImportRequest request) {
    String name = request.name() == null ? "" : request.name().trim();
    if (name.isEmpty() || name.length() > 200) {
      throw ApiException.badRequest("BAD_REQUEST", "name must be 1 to 200 characters");
    }
    if (request.content() == null) {
      throw ApiException.badRequest("BAD_REQUEST", "content is required");
    }
    String format = request.format() == null ? "auto" : request.format();
    if (!List.of("auto", "mockrift", "openapi").contains(format)) {
      throw ApiException.badRequest("BAD_REQUEST", "format must be auto, mockrift or openapi");
    }
    String slug = Slugs.slugify(name);
    if (slug.isEmpty()) {
      throw ApiException.badRequest("INVALID_SLUG", "the name needs at least one letter or digit");
    }
    ImportService.ImportResult result = imports.convert(request.content(), format);
    SandboxService.Created created = sandboxes.create(slug, name, result.definition());
    return ResponseEntity.status(HttpStatus.CREATED).body(new StartedMockDto(dto(created), result.warnings(),
        validator.validate(result.definition()).errors()));
  }

  private static SandboxController.CreatedSandboxDto dto(SandboxService.Created created) {
    SandboxController.SandboxDto s = SandboxController.SandboxDto.from(created.sandbox(),
        new SandboxService.RevisionSummary(null, 1));
    return new SandboxController.CreatedSandboxDto(s.id(), s.slug(), s.name(), s.status(), s.createdAt(),
        s.updatedAt(), null, 1, created.signingSecret());
  }
}
