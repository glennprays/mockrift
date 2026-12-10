package dev.mockrift.mocks;

import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder;
import com.github.tomakehurst.wiremock.extension.requestfilter.RequestFilterAction;
import com.github.tomakehurst.wiremock.extension.requestfilter.StubRequestFilterV2;
import com.github.tomakehurst.wiremock.http.Fault;
import com.github.tomakehurst.wiremock.http.HttpHeader;
import com.github.tomakehurst.wiremock.http.Request;
import com.github.tomakehurst.wiremock.stubbing.ServeEvent;
import dev.mockrift.simulation.infrastructure.BodySizeRequestFilter;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The one catch-all handler for v2 mocks. Every /s/{slug}/... request whose slug is a v2 mock is answered here from
 * the immutable compiled snapshot of its committed revision (CallService); nothing is added to or removed from
 * WireMock when a mock is saved, so there is no window in which a save is half installed. Slugs that are not v2
 * mocks fall through to the older stub matching until the cutover removes it.
 */
public class V2ListenerFilter implements StubRequestFilterV2 {

  private static final Logger log = LoggerFactory.getLogger(V2ListenerFilter.class);

  private final CallService calls;
  private final BodySizeRequestFilter bodyLimit;

  public V2ListenerFilter(CallService calls, BodySizeRequestFilter bodyLimit) {
    this.calls = calls;
    this.bodyLimit = bodyLimit;
  }

  @Override
  public RequestFilterAction filter(Request request, ServeEvent serveEvent) {
    String url = request.getUrl();
    if (CallService.slugOf(url).isEmpty()) {
      return RequestFilterAction.continueWith(request);
    }
    var tooLarge = bodyLimit.rejection(request);
    if (tooLarge != null && CallService.slugOf(url).flatMap(calls::isV2Mock).orElse(false)) {
      return RequestFilterAction.stopWith(tooLarge);
    }
    try {
      Map<String, List<String>> headers = new LinkedHashMap<>();
      for (HttpHeader h : request.getHeaders().all()) {
        headers.put(h.key(), h.values());
      }
      Optional<CallOutcome> outcome = calls.handle(new CallService.Incoming(request.getMethod().getName(), url, headers,
          request.getBody() == null ? new byte[0] : request.getBody()));
      if (outcome.isEmpty()) {
        return RequestFilterAction.continueWith(request);
      }
      return RequestFilterAction.stopWith(toResponse(outcome.get()));
    } catch (RuntimeException e) {
      log.error("v2 call failed", e);
      return RequestFilterAction.stopWith(ResponseDefinitionBuilder.responseDefinition().withStatus(500)
          .withHeader("Content-Type", "application/json")
          .withBody("{\"error\":\"internal\",\"message\":\"The mock could not answer this call.\"}").build());
    }
  }

  static com.github.tomakehurst.wiremock.http.ResponseDefinition toResponse(CallOutcome o) {
    ResponseDefinitionBuilder b = ResponseDefinitionBuilder.responseDefinition();
    if (o.fault() == CallOutcome.Fault.CONNECTION_RESET) {
      return b.withFault(Fault.CONNECTION_RESET_BY_PEER).build();
    }
    if (o.fault() == CallOutcome.Fault.EMPTY_RESPONSE) {
      return b.withFault(Fault.EMPTY_RESPONSE).build();
    }
    b.withStatus(o.status());
    o.headers().forEach(b::withHeader);
    if (o.body() != null && o.body().length > 0) {
      b.withBody(o.body());
    }
    if (o.delayMs() > 0) {
      b.withFixedDelay(o.delayMs());
    }
    return b.build();
  }

  @Override
  public String getName() {
    return "mockrift-v2-listener";
  }

  @Override
  public boolean applyToAdmin() {
    return false;
  }

  @Override
  public boolean applyToStubs() {
    return true;
  }
}
