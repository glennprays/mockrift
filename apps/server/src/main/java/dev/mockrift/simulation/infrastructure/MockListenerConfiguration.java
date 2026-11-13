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
 */
@Configuration
public class MockListenerConfiguration {

  @Bean(initMethod = "start", destroyMethod = "stop")
  public WireMockServer mockListener(
      @Value("${mockrift.mock-listener.port:8081}") int port,
      @Value("${mockrift.mock-listener.bind-address:127.0.0.1}") String bindAddress) {
    WireMockServer server = new WireMockServer(wireMockConfig().port(port).bindAddress(bindAddress));
    server.stubFor(get(urlEqualTo("/s/__health"))
        .willReturn(aResponse()
            .withStatus(200)
            .withHeader("Content-Type", "application/json")
            .withBody("{\"listener\":\"mockrift\"}")));
    return server;
  }
}
