package dev.mockrift.simulation.service;

import dev.mockrift.sandboxes.domain.SandboxRepository;
import dev.mockrift.sandboxes.domain.SandboxRevision;
import dev.mockrift.sandboxes.domain.SandboxRevisionRepository;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * Installs stubs on the embedded listener. Single-JVM assumption: on
 * ApplicationReadyEvent all ACTIVE sandboxes' latest PUBLISHED revisions are
 * re-installed (stubs are in-memory and lost on restart). Multi-node
 * coordination arrives with P2 leasing.
 */
@Component
public class ServingEventListener {

  private static final Logger log = LoggerFactory.getLogger(ServingEventListener.class);

  private final ServingService serving;
  private final SandboxRepository sandboxes;
  private final SandboxRevisionRepository revisions;

  public ServingEventListener(ServingService serving, SandboxRepository sandboxes, SandboxRevisionRepository revisions) {
    this.serving = serving;
    this.sandboxes = sandboxes;
    this.revisions = revisions;
  }

  /**
   * Publish and archive both reinstall: installSandbox serves the latest
   * published revision, or ends the run and removes the stubs once the sandbox
   * is archived. SandboxService.publish/archive run without a transaction, so
   * this executes via fallbackExecution and each run change commits on its own.
   */
  @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
  public void onServingEvent(ServingEvent event) {
    serving.installSandbox(event.sandboxId(), event.keepState());
  }

  /**
   * Non-transactional on purpose: each sandbox binds its run in its own
   * transaction, so one failing sandbox neither rolls back the others nor
   * holds every sandbox row lock until the loop ends.
   */
  public void reinstallAll() {
    for (var sandbox : sandboxes.findAll()) {
      try {
        serving.installSandbox(sandbox.getId());
      } catch (Exception e) {
        log.warn("failed to reinstall stubs for sandbox {}: {}", sandbox.getSlug(), e.getMessage());
      }
    }
  }

  @org.springframework.context.event.EventListener(ApplicationReadyEvent.class)
  public void onReady() {
    reinstallAll();
    log.info("reinstalled serving stubs for all sandboxes on startup");
  }
}
