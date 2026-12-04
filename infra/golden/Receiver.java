import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Synthetic webhook receiver for `make golden`: records every non-GET call, serves them at GET /__received. */
public class Receiver {

  record Entry(String path, String eventId, String attemptId, String timestamp, String signature, String body) {}

  static final List<Entry> entries = Collections.synchronizedList(new ArrayList<>());

  public static void main(String[] args) throws Exception {
    HttpServer server = HttpServer.create(new InetSocketAddress("0.0.0.0", 9000), 0);
    server.createContext("/", Receiver::handle);
    server.start();
    System.out.println("receiver listening on :9000");
  }

  static void handle(HttpExchange ex) throws IOException {
    if ("GET".equals(ex.getRequestMethod())) {
      if (!"/__received".equals(ex.getRequestURI().getPath())) {
        ex.sendResponseHeaders(404, -1);
        ex.close();
        return;
      }
      byte[] out = render().getBytes(StandardCharsets.UTF_8);
      ex.getResponseHeaders().add("Content-Type", "application/json");
      ex.sendResponseHeaders(200, out.length);
      ex.getResponseBody().write(out);
      ex.close();
      return;
    }
    String body = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
    entries.add(new Entry(
        ex.getRequestURI().getPath(),
        header(ex, "Mockrift-Event-Id"), header(ex, "Mockrift-Attempt-Id"),
        header(ex, "Mockrift-Timestamp"), header(ex, "Mockrift-Signature"), body));
    ex.sendResponseHeaders(200, -1);
    ex.close();
  }

  static String header(HttpExchange ex, String name) {
    String v = ex.getRequestHeaders().getFirst(name);
    return v == null ? "" : v;
  }

  static String render() {
    StringBuilder sb = new StringBuilder("[");
    synchronized (entries) {
      for (int i = 0; i < entries.size(); i++) {
        Entry e = entries.get(i);
        if (i > 0) {
          sb.append(',');
        }
        sb.append("{\"path\":").append(str(e.path()))
            .append(",\"eventId\":").append(str(e.eventId()))
            .append(",\"attemptId\":").append(str(e.attemptId()))
            .append(",\"timestamp\":").append(str(e.timestamp()))
            .append(",\"signature\":").append(str(e.signature()))
            .append(",\"body\":").append(str(e.body())).append('}');
      }
    }
    return sb.append(']').toString();
  }

  static String str(String s) {
    StringBuilder sb = new StringBuilder("\"");
    for (char c : s.toCharArray()) {
      if (c == '\\' || c == '"') {
        sb.append('\\').append(c);
      } else if (c < 0x20) {
        sb.append(String.format("\\u%04x", (int) c));
      } else {
        sb.append(c);
      }
    }
    return sb.append('"').toString();
  }
}
