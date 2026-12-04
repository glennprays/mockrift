package dev.mockrift.shared.api;

import dev.mockrift.sandboxes.service.SandboxService;
import dev.mockrift.simulation.state.InstanceView;
import dev.mockrift.simulation.state.SimulationInstance;
import dev.mockrift.simulation.state.SimulationInstanceRepository;
import dev.mockrift.simulation.state.SimulationRun;
import dev.mockrift.simulation.state.SimulationRunRepository;
import java.util.List;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Simulation instances of the run serving a sandbox's published revision. */
@RestController
@RequestMapping("/api/v1/sandboxes/{id}")
public class InstanceController {

  public record RunDto(UUID id, int revision, String startedAt) {}

  public record NextTransitionDto(String targetState, String dueAt) {}

  public record InstanceDto(
      String entityType, String key, String state, long version, String createdAt, String updatedAt,
      NextTransitionDto nextTransition) {}

  public record InstanceListDto(RunDto run, List<InstanceDto> items, long total) {}

  private final SandboxService sandboxes;
  private final SimulationRunRepository runs;
  private final SimulationInstanceRepository instances;

  public InstanceController(SandboxService sandboxes, SimulationRunRepository runs,
      SimulationInstanceRepository instances) {
    this.sandboxes = sandboxes;
    this.runs = runs;
    this.instances = instances;
  }

  @GetMapping("/instances")
  public InstanceListDto instances(@PathVariable UUID id,
      @RequestParam(defaultValue = "0") int page,
      @RequestParam(defaultValue = "20") int size) {
    sandboxes.get(id); // 404 when unknown
    if (size < 1 || size > 100) {
      throw ApiException.badRequest("BAD_REQUEST", "size must be between 1 and 100");
    }
    SimulationRun run = runs.findActive(id).orElse(null);
    if (run == null) {
      return new InstanceListDto(null, List.of(), 0);
    }
    List<InstanceDto> items = instances.list(run.id(), page, size).stream()
        .map(InstanceController::toDto)
        .toList();
    return new InstanceListDto(
        new RunDto(run.id(), run.revision(), run.startedAt().toString()), items, instances.count(run.id()));
  }

  private static InstanceDto toDto(InstanceView view) {
    SimulationInstance i = view.instance();
    NextTransitionDto next = view.next() == null
        ? null
        : new NextTransitionDto(view.next().targetState(), view.next().dueAt().toString());
    return new InstanceDto(i.entityType(), i.entityKey(), i.state(), i.version(),
        i.createdAt().toString(), i.updatedAt().toString(), next);
  }
}
