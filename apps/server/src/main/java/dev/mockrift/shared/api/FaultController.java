package dev.mockrift.shared.api;

import dev.mockrift.sandboxes.domain.Sandbox;
import dev.mockrift.sandboxes.service.SandboxService;
import dev.mockrift.simulation.faults.FaultSwitch;
import dev.mockrift.simulation.faults.FaultSwitchService;
import dev.mockrift.simulation.state.SimulationRunRepository;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Runtime fault switches: no publish, no reset, effective within one second across instances (ADR-0013). */
@RestController
@RequestMapping("/api/v1")
public class FaultController {

  public record FaultDto(UUID id, UUID mockId, String mockName, String mockSlug, String endpointRef, String kind,
      String rule, int n, Integer statusCode, Integer delayMs, String preset, boolean on, String switchedBy,
      String switchedAt, String autoOffAt, String description, long served, long fired) {}

  public record SetOnRequest(boolean on, Integer autoOffMinutes) {}

  public record PresetRuleDto(String label, String kind, String rule, int n) {}

  private final FaultSwitchService faults;
  private final SandboxService sandboxes;
  private final SimulationRunRepository runs;

  public FaultController(FaultSwitchService faults, SandboxService sandboxes, SimulationRunRepository runs) {
    this.faults = faults;
    this.sandboxes = sandboxes;
    this.runs = runs;
  }

  @GetMapping("/faults")
  public Map<String, List<FaultDto>> listAll() {
    return Map.of("items", dtos(faults.listAll()));
  }

  @GetMapping("/sandboxes/{id}/faults")
  public Map<String, List<FaultDto>> list(@PathVariable UUID id) {
    return Map.of("items", dtos(faults.list(id)));
  }

  @PostMapping("/sandboxes/{id}/faults")
  @ResponseStatus(HttpStatus.CREATED)
  public FaultDto create(@PathVariable UUID id, @RequestBody FaultSwitchService.Spec spec) {
    return dtos(List.of(faults.create(id, spec))).get(0);
  }

  @PutMapping("/faults/{faultId}")
  public FaultDto setOn(@PathVariable UUID faultId, @RequestBody SetOnRequest request) {
    return dtos(List.of(faults.setOn(faultId, request.on(), request.autoOffMinutes()))).get(0);
  }

  @DeleteMapping("/faults/{faultId}")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void delete(@PathVariable UUID faultId) {
    faults.delete(faultId);
  }

  /** The exact rules a preset applies, shown in its confirmation. */
  @GetMapping("/fault-presets")
  public Map<String, Map<String, List<PresetRuleDto>>> presets() {
    Map<String, List<PresetRuleDto>> out = new java.util.LinkedHashMap<>();
    for (String name : List.of("flaky_provider", "full_outage", "slow_day")) {
      out.put(name, faults.presetRules(name).stream()
          .map(r -> new PresetRuleDto(r.label(), r.kind().wire(), r.rule().wire(), r.n())).toList());
    }
    out.put("all_off", List.of(new PresetRuleDto("Switches every fault on this mock off", "all_off", "every_nth", 1)));
    return Map.of("presets", out);
  }

  @PostMapping("/sandboxes/{id}/fault-presets/{preset}")
  public Map<String, List<FaultDto>> applyPreset(@PathVariable UUID id, @PathVariable String preset) {
    return Map.of("items", dtos(faults.applyPreset(id, preset)));
  }

  private List<FaultDto> dtos(List<FaultSwitch> switches) {
    Map<UUID, Sandbox> mocks = new java.util.HashMap<>();
    Map<UUID, Map<UUID, long[]>> counters = new java.util.HashMap<>();
    return switches.stream().map(s -> {
      Sandbox mock = mocks.computeIfAbsent(s.sandboxId(), sandboxes::get);
      Map<UUID, long[]> c = counters.computeIfAbsent(s.sandboxId(),
          sid -> runs.findActive(sid).map(r -> faults.counters(r.id())).orElse(Map.of()));
      long[] counts = c.getOrDefault(s.id(), new long[] {0, 0});
      return new FaultDto(s.id(), s.sandboxId(), mock.getName(), mock.getSlug(), s.endpointRef(), s.kind().wire(),
          s.rule().type().wire(), s.rule().n(), s.statusCode(), s.delayMs(), s.preset(), s.on(), s.switchedBy(),
          s.switchedAt() == null ? null : s.switchedAt().toString(), s.autoOffAt() == null ? null : s.autoOffAt().toString(),
          FaultSwitchService.describe(s), counts[0], counts[1]);
    }).toList();
  }
}
