package dev.mockrift.shared.api;

import dev.mockrift.simulation.service.PlaygroundService;
import java.util.UUID;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/sandboxes/{id}")
public class PlaygroundController {

  private final PlaygroundService playground;

  public PlaygroundController(PlaygroundService playground) {
    this.playground = playground;
  }

  @PostMapping("/playground")
  public PlaygroundService.PlaygroundResponse execute(@PathVariable UUID id,
      @RequestBody PlaygroundService.PlaygroundRequest request) {
    return playground.execute(id, request);
  }
}
