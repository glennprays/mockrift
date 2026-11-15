package dev.mockrift.simulation.service;

import dev.mockrift.sandboxes.service.SandboxService;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

/** Publishes serving events after the controlling transaction commits. */
@Component
public class ServingEventPublisher {

  private final ApplicationEventPublisher publisher;

  public ServingEventPublisher(ApplicationEventPublisher publisher) {
    this.publisher = publisher;
  }

  public void published(UUID sandboxId) {
    publisher.publishEvent(new ServingEvent(sandboxId, ServingEvent.Type.PUBLISH));
  }

  public void archived(UUID sandboxId) {
    publisher.publishEvent(new ServingEvent(sandboxId, ServingEvent.Type.ARCHIVE));
  }
}
