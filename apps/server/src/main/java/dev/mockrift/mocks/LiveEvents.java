package dev.mockrift.mocks;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * Server-sent events for the workbench: mock_changed and scenario_changed. Events carry only ids; the client
 * refetches the data it shows, which also makes a missed event harmless. Subscribers are capped, each connection
 * has a short timeout so clients reconnect, and a slow or broken client is dropped instead of buffered.
 */
@Component
public class LiveEvents {

  private static final Logger log = LoggerFactory.getLogger(LiveEvents.class);
  private final List<SseEmitter> emitters = new CopyOnWriteArrayList<>();
  private final AtomicLong seq = new AtomicLong();
  private final int maxSubscribers;
  private final long timeoutMs;

  public LiveEvents(@Value("${mockrift.events.max-subscribers:200}") int maxSubscribers,
      @Value("${mockrift.events.timeout-ms:300000}") long timeoutMs) {
    this.maxSubscribers = maxSubscribers;
    this.timeoutMs = timeoutMs;
  }

  /** Null when the server is at its subscriber cap; the caller answers 503 and the client retries later. */
  public SseEmitter subscribe() {
    if (emitters.size() >= maxSubscribers) {
      return null;
    }
    SseEmitter emitter = new SseEmitter(timeoutMs);
    emitters.add(emitter);
    Runnable drop = () -> emitters.remove(emitter);
    emitter.onCompletion(drop);
    emitter.onTimeout(drop);
    emitter.onError(e -> drop.run());
    try {
      emitter.send(SseEmitter.event().name("hello").id(Long.toString(seq.incrementAndGet())).data("{}"));
    } catch (IOException e) {
      drop.run();
    }
    return emitter;
  }

  public int subscribers() {
    return emitters.size();
  }

  @EventListener
  public void on(MockChanged e) {
    publish("mock_changed", "{\"mockId\":\"" + e.mockId() + "\",\"revision\":" + e.revision() + "}");
  }

  @EventListener
  public void on(ScenarioChanged e) {
    publish("scenario_changed", "{\"mockId\":\"" + e.mockId() + "\"}");
  }

  void publish(String name, String json) {
    long id = seq.incrementAndGet();
    for (SseEmitter emitter : emitters) {
      try {
        emitter.send(SseEmitter.event().name(name).id(Long.toString(id)).data(json));
      } catch (IOException | IllegalStateException e) {
        emitters.remove(emitter);
        log.debug("dropped a closed event subscriber");
      }
    }
  }
}
