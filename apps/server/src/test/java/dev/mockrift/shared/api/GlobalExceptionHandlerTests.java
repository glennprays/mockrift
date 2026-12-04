package dev.mockrift.shared.api;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpInputMessage;
import org.springframework.http.converter.HttpMessageNotReadableException;

class GlobalExceptionHandlerTests {

  private final GlobalExceptionHandler handler = new GlobalExceptionHandler();

  private static HttpMessageNotReadableException unreadable(Throwable cause) {
    return new HttpMessageNotReadableException("cannot read", cause, (HttpInputMessage) null);
  }

  @Test
  void payloadTooLargeAnywhereInTheCauseChainIs413() {
    Throwable chain = new RuntimeException("wrapper", new PayloadTooLargeException(10));
    var response = handler.handleUnreadable(unreadable(chain));
    assertThat(response.getStatusCode().value()).isEqualTo(413);
    assertThat(response.getBody().get("error").code()).isEqualTo("PAYLOAD_TOO_LARGE");
  }

  @Test
  void otherUnreadableBodiesAre400() {
    var response = handler.handleUnreadable(unreadable(new java.io.IOException("bad json")));
    assertThat(response.getStatusCode().value()).isEqualTo(400);
    assertThat(response.getBody().get("error").code()).isEqualTo("BAD_REQUEST");
  }
}
