package dev.mockrift.simulation.infrastructure;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;

import com.github.tomakehurst.wiremock.WireMockServer;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Embeds the shaded standalone WireMock server as a managed bean (ADR-0003):
 * the app itself runs on Boot's default Tomcat, so the standalone jar's bundled
 * Jetty never competes with the application server classpath.
 *
 * Defaults bind loopback (ADR-0005); container deployments override both
 * values via MOCKRIFT_MOCK_LISTENER_PORT / MOCKRIFT_MOCK_LISTENER_BIND_ADDRESS.
 * mockrift.mock-listener.port=0 binds an ephemeral port so parallel Spring test
 * contexts never collide; the effective port is published as
 * mockrift.mock-listener.effective-port once the WebServer is initialized.
 */
@Configuration
public class MockListenerConfiguration {

  @Bean(initMethod = "start", destroyMethod = "stop")
  public WireMockServer mockListener(
      @Value("${mockrift.mock-listener.port:8081}") int port,
      @Value("${mockrift.mock-listener.bind-address:127.0.0.1}") String bindAddress,
      dev.mockrift.simulation.log.RequestLogCapture capture,
      dev.mockrift.simulation.state.FaultExtension faults,
      dev.mockrift.simulation.state.InstanceStateExtension instanceState,
      dev.mockrift.mocks.CallService v2Calls,
      @Value("${mockrift.security.listener-max-body-bytes:1048576}") long maxBodyBytes) {
    BodySizeRequestFilter bodyLimit = new BodySizeRequestFilter(maxBodyBytes);
    WireMockServer server = new WireMockServer(wireMockConfig()
        .port(port)
        .bindAddress(bindAddress)
        // Templating is opt-in per stub (withTransformers("response-template")): v2 answers are rendered once by
        // Mockrift itself and must never be evaluated a second time by WireMock.
        .globalTemplating(false)
        // The listener serves only /s/...: no request journal (it would retain
        // unredacted headers in memory) and every /__admin route answers 401.
        // Stubs are managed in process through the WireMockServer API.
        .disableRequestJournal()
        .adminAuthenticator(request -> false)
        // Global post-serve capture for the request log (P1-03) and the
        // per-stub instance-state transformer (P2-01). Extensions passed here
        // run before the built-in response-template transformer, so instance
        // data is available to body templates. Neither depends on the
        // listener: construction order is capture, instance state, listener.
        .extensions(capture.action(), faults, instanceState, new dev.mockrift.mocks.V2ListenerFilter(v2Calls, bodyLimit), bodyLimit));
    server.stubFor(get(urlEqualTo("/s/__health"))
        .willReturn(aResponse()
            .withStatus(200)
            .withHeader("Content-Type", "application/json")
            .withBody("{\"listener\":\"mockrift\"}")));
    // Listener-level NO_MATCH envelope (lowest priority): every /s/* path that
    // no sandbox stub matched — including unknown slugs and archived sandboxes
    // — gets the documented 404 envelope. Sandbox endpoint stubs carry priorities far below 20000
    // and always win; this catch-all lets archive remove every sandbox-tagged
    // stub (consistent UUID metadata) without losing the envelope. The stub is
    // metadata-tagged fallback=true so RequestLogCapture classifies its hits as
    // unmatched, and the response-templating transformer generates a fresh
    // UUID requestId per response (matching the documented envelope contract).
    var catchAll = com.github.tomakehurst.wiremock.client.WireMock.request("ANY",
            com.github.tomakehurst.wiremock.client.WireMock.urlMatching("/s/.*"))
        .atPriority(20000)
        .willReturn(aResponse()
            .withStatus(404)
            .withHeader("Content-Type", "application/json")
            .withBody("{\"error\":{\"code\":\"NO_MATCH\",\"message\":\"no endpoint matched\",\"requestId\":\"{{randomValue type='UUID'}}\"}}")
            .withTransformers("response-template"))
        .build();
    catchAll.setMetadata(com.github.tomakehurst.wiremock.common.Metadata.from(
        java.util.Map.of("fallback", true)));
    server.addStubMapping(catchAll);
    return server;
  }

  /** Publishes the actually-bound listener port into a context-scoped holder. */
  @Bean
  public static org.springframework.beans.factory.config.BeanPostProcessor listenerPortPublisher(
      org.springframework.beans.factory.ObjectProvider<ListenerPortHolder> holder) {
    return new org.springframework.beans.factory.config.BeanPostProcessor() {
      @Override
      public Object postProcessAfterInitialization(Object bean, String beanName) {
        if (bean instanceof WireMockServer server && server.isRunning()) {
          ListenerPortHolder h = holder.getIfAvailable();
          if (h != null) {
            h.port = server.port();
          }
        }
        return bean;
      }
    };
  }

  /** Context-scoped holder for the resolved ephemeral listener port. */
  public static class ListenerPortHolder {
    private volatile int port = -1;

    public int port() {
      if (port == -1) {
        throw new IllegalStateException("mock listener port not resolved yet");
      }
      return port;
    }
  }

  @Bean
  public ListenerPortHolder listenerPortHolder() {
    return new ListenerPortHolder();
  }
}
