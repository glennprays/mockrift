package dev.mockrift.simulation.delivery;

import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelOutboundHandlerAdapter;
import io.netty.channel.ChannelOption;
import io.netty.channel.ChannelPromise;
import java.net.ConnectException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.net.URI;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicLong;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;
import reactor.netty.ByteBufFlux;
import reactor.netty.http.client.HttpClient;

/**
 * Outbound webhook client (ADR-0008). Every attempt uses a fresh connection:
 * the host must be allowlisted, and a guard on the channel checks the address
 * actually being dialed. Redirects are not followed, the total time is bounded
 * by the job's timeout, and at most 64 KB of the response is read.
 */
@Component
public class CallbackClient {

  static final long MAX_RESPONSE_BYTES = 64 * 1024;

  private final CallbackHostPolicy policy;

  public CallbackClient(CallbackHostPolicy policy) {
    this.policy = policy;
  }

  public SendResult send(String url, Map<String, String> headers, String body, int timeoutMs) {
    URI uri;
    try {
      uri = URI.create(url);
    } catch (IllegalArgumentException e) {
      return new SendResult(SendResult.Kind.BLOCKED, null, "BLOCKED");
    }
    String scheme = uri.getScheme();
    if (uri.getHost() == null || uri.getRawUserInfo() != null
        || !("http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme))
        || !policy.isHostAllowed(uri.getHost())) {
      return new SendResult(SendResult.Kind.BLOCKED, null, "BLOCKED");
    }

    HttpClient client = HttpClient.newConnection()
        .followRedirect(false)
        .option(ChannelOption.CONNECT_TIMEOUT_MILLIS, timeoutMs)
        .doOnChannelInit((observer, channel, remote) -> channel.pipeline().addFirst("callback-guard", new Guard(policy)))
        .headers(h -> headers.forEach(h::set));

    byte[] bytes = body.getBytes(java.nio.charset.StandardCharsets.UTF_8);
    // A fixed Content-Length instead of chunked encoding: many receivers reject chunked request bodies.
    client = client.headers(h -> h.set("Content-Length", bytes.length));
    AtomicLong total = new AtomicLong();
    try {
      Integer status = client.post()
          .uri(uri)
          .send(ByteBufFlux.fromInbound(Mono.just(bytes)))
          .response((response, content) -> content
              .map(buf -> total.addAndGet(buf.readableBytes()))
              .takeWhile(read -> read <= MAX_RESPONSE_BYTES)
              .then(Mono.just(response.status().code())))
          .single()
          .timeout(Duration.ofMillis(timeoutMs))
          .block();
      if (total.get() > MAX_RESPONSE_BYTES) {
        return new SendResult(SendResult.Kind.TERMINAL, status, "RESPONSE_TOO_LARGE");
      }
      return SendResult.forStatus(status == null ? 0 : status);
    } catch (RuntimeException e) {
      return failure(e);
    }
  }

  /** A fetched document, or why it could not be read. */
  public record Fetched(String body, String error) {}

  /**
   * GET for imports, under the same guard as webhooks: allowlisted host, no forbidden address, no redirects, bounded
   * time and at most {@code maxBytes} of body (a longer one is refused, not cut).
   */
  public Fetched fetch(String url, int maxBytes, int timeoutMs) {
    URI uri;
    try {
      uri = URI.create(url);
    } catch (IllegalArgumentException e) {
      return new Fetched(null, "HOST_NOT_ALLOWED");
    }
    String scheme = uri.getScheme();
    if (uri.getHost() == null || uri.getRawUserInfo() != null
        || !("http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme))
        || !policy.isHostAllowed(uri.getHost())) {
      return new Fetched(null, "HOST_NOT_ALLOWED");
    }
    HttpClient client = HttpClient.newConnection()
        .followRedirect(false)
        .option(ChannelOption.CONNECT_TIMEOUT_MILLIS, timeoutMs)
        .doOnChannelInit((observer, channel, remote) -> channel.pipeline().addFirst("callback-guard", new Guard(policy)))
        .headers(h -> h.set("Accept", "application/json, application/yaml, text/yaml, */*"));
    try {
      var result = client.get()
          .uri(uri)
          .responseSingle((response, content) -> {
            int code = response.status().code();
            if (code < 200 || code > 299) {
              return Mono.just(new Fetched(null, "STATUS_" + code));
            }
            return content.asByteArray().defaultIfEmpty(new byte[0]).map(bytes -> bytes.length > maxBytes
                ? new Fetched(null, "TOO_LARGE") : new Fetched(new String(bytes, java.nio.charset.StandardCharsets.UTF_8), null));
          })
          .timeout(Duration.ofMillis(timeoutMs))
          .block();
      return result == null ? new Fetched(null, "EMPTY") : result;
    } catch (RuntimeException e) {
      SendResult failure = failure(e);
      return new Fetched(null, failure.errorCode());
    }
  }

  private static SendResult failure(Throwable error) {
    for (Throwable t = error; t != null; t = t.getCause()) {
      if (t instanceof BlockedDestinationException) {
        return new SendResult(SendResult.Kind.BLOCKED, null, "BLOCKED");
      }
      if (t instanceof TimeoutException || t instanceof io.netty.handler.timeout.TimeoutException) {
        return new SendResult(SendResult.Kind.RETRYABLE, null, "TIMEOUT");
      }
      if (t.getCause() == null || t.getCause() == t) {
        break;
      }
    }
    return new SendResult(SendResult.Kind.RETRYABLE, null, "CONNECT_FAILED");
  }

  /** Refuses the connect when the host is not allowlisted or the address is forbidden. */
  private static final class Guard extends ChannelOutboundHandlerAdapter {
    private final CallbackHostPolicy policy;

    Guard(CallbackHostPolicy policy) {
      this.policy = policy;
    }

    @Override
    public void connect(ChannelHandlerContext ctx, SocketAddress remote, SocketAddress local, ChannelPromise promise)
        throws Exception {
      if (!(remote instanceof InetSocketAddress target)) {
        promise.setFailure(new BlockedDestinationException("unsupported destination"));
        return;
      }
      InetAddress address = target.getAddress();
      if (address == null || CallbackHostPolicy.isForbiddenAddress(address)) {
        promise.setFailure(new BlockedDestinationException("destination address is not allowed"));
        return;
      }
      if (!policy.isHostAllowed(target.getHostString())) {
        promise.setFailure(new BlockedDestinationException("destination host is not allowlisted"));
        return;
      }
      ctx.connect(remote, local, promise);
    }
  }
}
