package dev.mockrift.shared.api;

import dev.mockrift.sandboxes.service.SandboxService;
import dev.mockrift.simulation.service.ServingService;
import dev.mockrift.simulation.state.SimulationRun;
import dev.mockrift.simulation.state.SimulationRunRepository;
import dev.mockrift.simulation.state.SimulationRunService;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Active run of a sandbox and run reset (ADR-0009). */
@RestController
@RequestMapping("/api/v1/sandboxes/{id}")
public class RunController {

  public record ResetRequest(Long seed) {}

  public record ActiveRunDto(UUID id, int revision, long seed, String startedAt, UUID resetFrom) {}

  private final SandboxService sandboxes;
  private final SimulationRunService runs;
  private final SimulationRunRepository runRepository;
  private final ServingService serving;

  public RunController(SandboxService sandboxes, SimulationRunService runs, SimulationRunRepository runRepository,
      ServingService serving) {
    this.sandboxes = sandboxes;
    this.runs = runs;
    this.runRepository = runRepository;
    this.serving = serving;
  }

  @PostMapping("/runs/reset")
  public ActiveRunDto reset(@PathVariable UUID id, @RequestBody(required = false) ResetRequest req) {
    sandboxes.requireSandboxActive(id);
    Long seed = req == null ? null : req.seed();
    if (seed != null && seed < 0) {
      throw ApiException.badRequest("BAD_REQUEST", "seed must be a non-negative integer");
    }
    SimulationRun run = runs.reset(id, seed);
    serving.reinstall(id);
    return toDto(run);
  }

  @GetMapping("/runs/active")
  public ActiveRunDto active(@PathVariable UUID id) {
    sandboxes.get(id);
    SimulationRun run = runRepository.findActive(id).orElseThrow(() ->
        new ApiException(HttpStatus.NOT_FOUND, "NO_ACTIVE_RUN", "no published revision is being served"));
    return toDto(run);
  }

  private static ActiveRunDto toDto(SimulationRun run) {
    return new ActiveRunDto(run.id(), run.revision(), run.seed(), run.startedAt().toString(), run.resetFrom());
  }
}
