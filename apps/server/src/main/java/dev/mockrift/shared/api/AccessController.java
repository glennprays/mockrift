package dev.mockrift.shared.api;

import dev.mockrift.activity.ActivityService;
import dev.mockrift.shared.security.ApiTokenService;
import dev.mockrift.shared.security.SessionService;
import dev.mockrift.shared.security.TeamPasswordService;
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
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Team password, API tokens, sign-everyone-out and the Activity feed. API tokens cannot reach /access (see AccessFilter). */
@RestController
@RequestMapping("/api/v1")
public class AccessController {

  public record ChangePasswordRequest(String currentPassword, String newPassword) {}

  public record CreateTokenRequest(String name) {}

  public record CreatedTokenDto(ApiTokenService.TokenView token, String secret) {}

  private final TeamPasswordService team;
  private final SessionService sessions;
  private final ApiTokenService tokens;
  private final ActivityService activity;

  public AccessController(TeamPasswordService team, SessionService sessions, ApiTokenService tokens,
      ActivityService activity) {
    this.team = team;
    this.sessions = sessions;
    this.tokens = tokens;
    this.activity = activity;
  }

  @PutMapping("/access/password")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void changePassword(@RequestBody ChangePasswordRequest request) {
    try {
      team.change(request.currentPassword(), request.newPassword());
    } catch (IllegalArgumentException e) {
      throw ApiException.badRequest("PASSWORD_POLICY", e.getMessage());
    }
  }

  @PostMapping("/access/sign-out-everyone")
  public Map<String, Integer> signOutEveryone() {
    int count = sessions.invalidateAll();
    activity.record("sessions.sign_out_everyone", null, Map.of("count", count));
    return Map.of("signedOut", count);
  }

  @GetMapping("/access/tokens")
  public Map<String, List<ApiTokenService.TokenView>> listTokens() {
    return Map.of("items", tokens.list());
  }

  @PostMapping("/access/tokens")
  @ResponseStatus(HttpStatus.CREATED)
  public CreatedTokenDto createToken(@RequestBody CreateTokenRequest request) {
    ApiTokenService.Created created = tokens.create(request.name());
    return new CreatedTokenDto(created.token(), created.secret());
  }

  @DeleteMapping("/access/tokens/{tokenId}")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void revokeToken(@PathVariable UUID tokenId) {
    tokens.revoke(tokenId);
  }

  /** Newest first; pass the last returned id as {@code before} for the next page. */
  @GetMapping("/activity")
  public Map<String, Object> activity(@RequestParam(required = false) UUID mock,
      @RequestParam(required = false) Long before, @RequestParam(defaultValue = "50") int limit) {
    if (limit < 1 || limit > 200) {
      throw ApiException.badRequest("BAD_REQUEST", "limit must be between 1 and 200");
    }
    List<ActivityService.Entry> items = activity.list(mock, before, limit);
    return Map.of("items", items, "next", items.size() == limit ? items.get(items.size() - 1).id() : -1L);
  }
}
