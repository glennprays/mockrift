package dev.mockrift.sandboxes.domain;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.repository.CrudRepository;

public interface SandboxRevisionRepository extends CrudRepository<SandboxRevision, UUID> {
  Optional<SandboxRevision> findBySandboxIdAndRevision(UUID sandboxId, int revision);

  List<SandboxRevision> findBySandboxIdOrderByRevisionDesc(UUID sandboxId);

  Optional<SandboxRevision> findFirstBySandboxIdAndStatusOrderByRevisionDesc(UUID sandboxId, String status);

  long countBySandboxIdAndStatus(UUID sandboxId, String status);
}
