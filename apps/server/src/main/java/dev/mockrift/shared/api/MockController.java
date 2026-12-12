package dev.mockrift.shared.api;

import dev.mockrift.mocks.MockService;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Mocks, their items and revisions (ADR-0015). Save is live: there is no draft or publish. */
@RestController
@RequestMapping("/api/v1/mocks")
public class MockController {

  public record CreateMockRequest(String name, String slug) {}

  public record CreatedMock(MockService.Summary mock, String signingSecret) {}

  public record RestoreRequest(List<MockService.ItemRef> items, Boolean confirmReset) {}

  private final MockService mocks;

  public MockController(MockService mocks) {
    this.mocks = mocks;
  }

  @GetMapping
  public Map<String, Object> list() {
    return Map.of("items", mocks.list());
  }

  @PostMapping
  public ResponseEntity<CreatedMock> create(@RequestBody CreateMockRequest req) {
    MockService.Created created = mocks.create(req.name(), req.slug());
    return ResponseEntity.status(HttpStatus.CREATED).body(new CreatedMock(created.mock(), created.signingSecret()));
  }

  @GetMapping("/{mockId}")
  public Object get(@PathVariable UUID mockId) {
    return MockService.plain(mocks.view(mockId));
  }

  @PutMapping("/{mockId}")
  public MockService.SaveResult update(@PathVariable UUID mockId, @RequestBody MockService.SaveRequest req) {
    return mocks.updateMock(mockId, req);
  }

  @PostMapping("/{mockId}/items/{kind}")
  public ResponseEntity<MockService.SaveResult> createItem(@PathVariable UUID mockId, @PathVariable String kind,
      @RequestBody MockService.SaveRequest req) {
    return ResponseEntity.status(HttpStatus.CREATED).body(mocks.create(mockId, kind, req));
  }

  @PutMapping("/{mockId}/items/{kind}/{id}")
  public MockService.SaveResult updateItem(@PathVariable UUID mockId, @PathVariable String kind,
      @PathVariable String id, @RequestBody MockService.SaveRequest req) {
    return mocks.update(mockId, kind, id, req);
  }

  @DeleteMapping("/{mockId}/items/{kind}/{id}")
  public Map<String, Object> deleteItem(@PathVariable UUID mockId, @PathVariable String kind, @PathVariable String id,
      @RequestParam(defaultValue = "false") boolean confirmReset) {
    return Map.of("revision", mocks.delete(mockId, kind, id, confirmReset));
  }

  public record BulkRequest(List<MockService.NewItem> items, Boolean confirmReset) {}

  @PostMapping("/{mockId}/items")
  public ResponseEntity<MockService.SaveResult> createItems(@PathVariable UUID mockId, @RequestBody BulkRequest req) {
    return ResponseEntity.status(HttpStatus.CREATED).body(mocks.createMany(mockId, req.items() == null ? List.of() : req.items(), "save",
        Boolean.TRUE.equals(req.confirmReset())));
  }

  @GetMapping("/{mockId}/resources/{resourceId}/crud-endpoints")
  public Map<String, Object> crudEndpoints(@PathVariable UUID mockId, @PathVariable String resourceId) {
    return Map.of("items", mocks.crudEndpoints(mockId, resourceId));
  }

  @GetMapping("/{mockId}/revisions")
  public Map<String, Object> revisions(@PathVariable UUID mockId, @RequestParam(defaultValue = "50") int limit) {
    return Map.of("items", mocks.revisions(mockId, Math.max(1, Math.min(limit, 200))));
  }

  @GetMapping("/{mockId}/revisions/{number}")
  public Object revision(@PathVariable UUID mockId, @PathVariable int number) {
    return MockService.plain(mocks.revisionSnapshot(mockId, number));
  }

  @PostMapping("/{mockId}/revisions/{number}/restore")
  public MockService.SaveResult restore(@PathVariable UUID mockId, @PathVariable int number,
      @RequestBody(required = false) RestoreRequest req) {
    return mocks.restore(mockId, number, req == null ? null : req.items(), req != null && Boolean.TRUE.equals(req.confirmReset()));
  }
}
