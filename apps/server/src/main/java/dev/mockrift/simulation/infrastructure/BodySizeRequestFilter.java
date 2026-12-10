package dev.mockrift.simulation.infrastructure;

import com.github.tomakehurst.wiremock.extension.requestfilter.RequestFilterAction;
import com.github.tomakehurst.wiremock.extension.requestfilter.StubRequestFilterV2;
import com.github.tomakehurst.wiremock.http.Request;
import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder;
import com.github.tomakehurst.wiremock.stubbing.ServeEvent;
import java.util.UUID;

/**
 * Rejects mock-listener requests whose declared Content-Length exceeds the cap. Header check only: reading the
 * body here would force full buffering. Chunked bodies without a Content-Length are not pre-checked.
 */
public class BodySizeRequestFilter implements StubRequestFilterV2 {

  private final long maxBytes;

  public BodySizeRequestFilter(long maxBytes) {
    this.maxBytes = maxBytes;
  }

  @Override
  public RequestFilterAction filter(Request request, ServeEvent serveEvent) {
    var rejection = rejection(request);
    return rejection == null ? RequestFilterAction.continueWith(request) : RequestFilterAction.stopWith(rejection);
  }

  /** The 413 answer when the declared body is over the cap, else null. */
  public com.github.tomakehurst.wiremock.http.ResponseDefinition rejection(Request request) {
    String declared = request.getHeader("Content-Length");
    if (declared != null) {
      try {
        if (Long.parseLong(declared.trim()) > maxBytes) {
          return ResponseDefinitionBuilder.responseDefinition().withStatus(413)
              .withHeader("Content-Type", "application/json").withBody("{\"error\":{\"code\":\"PAYLOAD_TOO_LARGE\","
              + "\"message\":\"request body exceeds " + maxBytes + " bytes\",\"requestId\":\"" + UUID.randomUUID()
              + "\",\"details\":[]}}").build();
        }
      } catch (NumberFormatException ignored) {
        // malformed length: let the HTTP layer handle it
      }
    }
    return null;
  }

  @Override
  public String getName() {
    return "mockrift-body-size";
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
