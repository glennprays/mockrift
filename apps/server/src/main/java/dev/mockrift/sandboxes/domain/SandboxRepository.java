package dev.mockrift.sandboxes.domain;

import java.util.Optional;
import java.util.UUID;
import org.springframework.data.repository.CrudRepository;

public interface SandboxRepository extends CrudRepository<Sandbox, UUID> {
  boolean existsBySlug(String slug);

  Optional<Sandbox> findBySlug(String slug);
}
