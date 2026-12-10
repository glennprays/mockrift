package dev.mockrift.mocks;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

/**
 * Validates and normalizes endpoint, resource and scenario items. Output is a new tree holding only known fields,
 * with every id generated or kept; errors are addressed to UI fields in words (BACKEND-FLOW 2.1). The client never
 * sees a schema path, and never needs to send an id for anything it creates.
 */
@Component
public class ItemValidator {

  public static final Set<String> METHODS = Set.of("GET", "POST", "PUT", "PATCH", "DELETE", "HEAD", "OPTIONS");
  public static final Set<String> SCENARIO_ENDPOINT_KINDS = Set.of("use_response", "delay", "status", "timeout", "reset_connection");
  public static final Set<String> SCENARIO_RESOURCE_KINDS = Set.of("webhook_duplicate", "webhook_early", "webhook_drop", "move_to_state");
  static final Pattern SEGMENT = Pattern.compile("^(\\{[A-Za-z][A-Za-z0-9_]{0,31}\\}|[A-Za-z0-9._~:@!$&'()*+,;=%-]+)$");
  static final Pattern STATE = Pattern.compile("^[A-Za-z0-9_-]{1,32}$");
  static final Pattern SLUG = Pattern.compile("^[a-z0-9][a-z0-9-]{0,62}$");
  static final Pattern HEADER = Pattern.compile("^[A-Za-z0-9-]{1,64}$");
  /** Set by the transport; a mock cannot choose them. */
  static final Set<String> TRANSPORT_HEADERS = Set.of("content-length", "transfer-encoding", "connection", "keep-alive",
      "upgrade", "te", "trailer", "host", "set-cookie2");
  static final Pattern EVENT = Pattern.compile("^[A-Za-z0-9._-]{1,64}$");
  static final int MAX_RESPONSES = 50;
  static final int MAX_RECORDS = 1000;
  static final int MAX_STATES = 50;
  static final int MAX_EFFECTS = 100;
  static final int MAX_BODY_CHARS = 262_144;
  private static final JsonNodeFactory F = JsonNodeFactory.instance;

  /** Everything an item may refer to in the same mock. */
  public record Context(Map<String, JsonNode> endpoints, Map<String, JsonNode> resources, Map<String, JsonNode> scenarios) {}

  public record Result(JsonNode item, List<FieldError> errors) {}

  public Result validate(String kind, JsonNode in, String id, Context ctx) {
    List<FieldError> errors = new ArrayList<>();
    if (in == null || !in.isObject()) {
      errors.add(new FieldError("item", "The item must be an object."));
      return new Result(null, errors);
    }
    ObjectNode out = switch (kind) {
      case "endpoint" -> endpoint(in, id, ctx, errors);
      case "resource" -> resource(in, id, ctx, errors);
      case "scenario" -> scenario(in, id, ctx, errors);
      default -> {
        errors.add(new FieldError("kind", "Unknown kind."));
        yield null;
      }
    };
    return new Result(out, errors);
  }

  // ---- endpoint -----------------------------------------------------------------------------------------------

  private ObjectNode endpoint(JsonNode in, String id, Context ctx, List<FieldError> err) {
    ObjectNode out = F.objectNode();
    out.put("id", id);
    String name = text(in, "name");
    if (name.length() > 200) {
      err.add(new FieldError("name", "Name is too long (200 characters at most)."));
    }
    out.put("name", name);
    String method = text(in, "method").toUpperCase(Locale.ROOT);
    if (!METHODS.contains(method)) {
      err.add(new FieldError("method", "Method must be one of GET, POST, PUT, PATCH, DELETE, HEAD or OPTIONS."));
    }
    out.put("method", method);
    String path = text(in, "path").trim();
    String pathProblem = pathProblem(path);
    if (pathProblem != null) {
      err.add(new FieldError("path", pathProblem));
    }
    out.put("path", path);

    // resource link (endpoints grouped under their resource)
    JsonNode data = in.path("data");
    String action = data.path("action").asText("none");
    String resourceId = data.path("resourceId").isTextual() ? data.get("resourceId").asText() : null;
    if (!Set.of("none", "create", "read", "update", "delete").contains(action)) {
      err.add(new FieldError("data.action", "Action must be None, Create, Read, Update or Delete."));
      action = "none";
    }
    ObjectNode dataOut = out.putObject("data");
    dataOut.put("action", action);
    if (!"none".equals(action)) {
      if (resourceId == null || !ctx.resources().containsKey(resourceId)) {
        err.add(new FieldError("data.resourceId", "Pick the resource this endpoint works on."));
      }
      dataOut.put("resourceId", resourceId);
      if (Set.of("read", "update", "delete").contains(action) && keyParam(path) == null && !"read".equals(action)) {
        err.add(new FieldError("path", "A path parameter such as {id} is needed to find the record."));
      }
    } else {
      dataOut.putNull("resourceId");
    }
    ObjectNode mapping = dataOut.putObject("mapping");
    JsonNode inMap = data.path("mapping");
    if (inMap.isObject() && ("create".equals(action) || "update".equals(action))) {
      Iterator<Map.Entry<String, JsonNode>> it = inMap.fields();
      while (it.hasNext()) {
        var e = it.next();
        if (e.getKey().isBlank() || e.getKey().length() > 64) {
          err.add(new FieldError("data.mapping", "Field names must be 1 to 64 characters."));
          continue;
        }
        mapping.set(e.getKey(), e.getValue());
        checkTemplates(e.getValue(), "data.mapping." + e.getKey(), err);
      }
    }
    dataOut.put("callbackFrom", "create".equals(action) && "header".equals(data.path("callbackFrom").asText("header")) ? "header" : "none");
    out.put("resourceId", resourceId != null && !"none".equals(action) ? resourceId : null);

    // responses
    JsonNode responses = in.path("responses");
    ArrayNode rout = out.putArray("responses");
    if (!responses.isArray() || responses.isEmpty()) {
      err.add(new FieldError("responses", "Add at least one response."));
    } else if (responses.size() > MAX_RESPONSES) {
      err.add(new FieldError("responses", "An endpoint can have " + MAX_RESPONSES + " responses at most."));
    } else {
      int defaults = 0;
      Set<String> ids = new HashSet<>();
      for (int i = 0; i < responses.size(); i++) {
        ObjectNode r = response(responses.get(i), "responses[" + i + "]", ids, err);
        rout.add(r);
        if (r.path("rule").isNull()) {
          defaults++;
        }
      }
      if (defaults == 0) {
        err.add(new FieldError("responses", "One response must have no rule: it is the default."));
      } else if (defaults > 1) {
        err.add(new FieldError("responses", "Only one response can be the default. Give the others a rule."));
      }
    }

    // idempotency
    JsonNode idem = in.path("idempotency");
    ObjectNode iout = out.putObject("idempotency");
    String mode = idem.path("mode").asText("off");
    if (!Set.of("off", "optional", "required").contains(mode)) {
      err.add(new FieldError("idempotency.mode", "Idempotency must be Off, Optional or Required."));
      mode = "off";
    }
    String header = idem.path("header").asText("Idempotency-Key").trim();
    if (!HEADER.matcher(header).matches()) {
      err.add(new FieldError("idempotency.header", "Header names use letters, digits and dashes (64 characters at most)."));
    }
    int ttl = idem.path("ttlSeconds").asInt(86400);
    if (!idem.path("ttlSeconds").isMissingNode() && (!idem.path("ttlSeconds").isInt() || ttl < 60 || ttl > 604800)) {
      err.add(new FieldError("idempotency.ttlSeconds", "Keys are kept between 1 minute and 7 days."));
      ttl = 86400;
    }
    int conflict = idem.path("conflictStatus").asInt(409);
    if (!idem.path("conflictStatus").isMissingNode() && (!idem.path("conflictStatus").isInt() || conflict < 400 || conflict > 599)) {
      err.add(new FieldError("idempotency.conflictStatus", "Status must be a number from 400 to 599."));
      conflict = 409;
    }
    iout.put("mode", mode);
    iout.put("header", header);
    iout.put("ttlSeconds", ttl);
    iout.put("conflictStatus", conflict);
    if (idem.path("conflictBody").isTextual() || idem.path("conflictBody").isObject()) {
      iout.set("conflictBody", idem.get("conflictBody"));
    }
    return out;
  }

  private ObjectNode response(JsonNode in, String at, Set<String> ids, List<FieldError> err) {
    ObjectNode r = F.objectNode();
    String id = in.path("id").isTextual() && validUuid(in.get("id").asText()) && ids.add(in.get("id").asText())
        ? in.get("id").asText() : newId(ids);
    r.put("id", id);
    r.put("name", text(in, "name"));
    JsonNode status = in.path("status");
    int s = status.asInt(-1);
    if (!status.isInt() || s < 100 || s > 599) {
      err.add(new FieldError(at + ".status", "Status must be a number from 100 to 599."));
      s = 200;
    }
    r.put("status", s);
    JsonNode delay = in.path("delayMs");
    int d = delay.asInt(0);
    if (!delay.isMissingNode() && !delay.isNull() && (!delay.isInt() || d < 0 || d > 60_000)) {
      err.add(new FieldError(at + ".delayMs", "Delay must be between 0 and 60 s."));
      d = 0;
    }
    r.put("delayMs", d);
    ObjectNode headers = r.putObject("headers");
    JsonNode h = in.path("headers");
    if (h.isObject()) {
      Iterator<Map.Entry<String, JsonNode>> it = h.fields();
      int count = 0;
      while (it.hasNext()) {
        var e = it.next();
        if (TRANSPORT_HEADERS.contains(e.getKey().toLowerCase(Locale.ROOT))) {
          err.add(new FieldError(at + ".headers", "Header \"" + e.getKey() + "\" is set by the server and cannot be changed."));
          continue;
        }
        if (!HEADER.matcher(e.getKey()).matches() || !e.getValue().isTextual() || e.getValue().asText().length() > 1024
            || e.getValue().asText().chars().anyMatch(c -> c == '\r' || c == '\n') || ++count > 50) {
          err.add(new FieldError(at + ".headers", "Header \"" + e.getKey() + "\" is not valid. Names use letters, digits and dashes; values are single lines."));
          continue;
        }
        headers.put(e.getKey(), e.getValue().asText());
        checkTemplates(e.getValue(), at + ".headers." + e.getKey(), err);
      }
    }
    JsonNode body = in.get("body");
    if (body != null && !body.isNull()) {
      if (body.toString().length() > MAX_BODY_CHARS) {
        err.add(new FieldError(at + ".body", "The body is too large (256 KiB at most)."));
      } else {
        r.set("body", body);
        checkTemplates(body, at + ".body", err);
      }
    } else {
      r.putNull("body");
    }
    JsonNode ex = in.path("exampleRequest");
    ObjectNode exOut = r.putObject("exampleRequest");
    JsonNode exBody = ex.get("body");
    if (exBody != null && !exBody.isNull()) {
      if (exBody.toString().length() > MAX_BODY_CHARS) {
        err.add(new FieldError(at + ".exampleRequest.body", "The example request is too large (256 KiB at most)."));
      } else {
        exOut.set("body", exBody);
      }
    } else {
      exOut.putNull("body");
    }
    ObjectNode exHeaders = exOut.putObject("headers");
    if (ex.path("headers").isObject()) {
      Iterator<Map.Entry<String, JsonNode>> eh = ex.get("headers").fields();
      while (eh.hasNext()) {
        var e = eh.next();
        String lower = e.getKey().toLowerCase(Locale.ROOT);
        if (HEADER.matcher(e.getKey()).matches() && e.getValue().isTextual() && e.getValue().asText().length() <= 1024
            && !Set.of("authorization", "cookie", "proxy-authorization", "mockrift-key").contains(lower)
            && exHeaders.size() < 50) {
          exHeaders.put(e.getKey(), e.getValue().asText());
        }
      }
    }
    JsonNode rule = in.get("rule");
    if (rule == null || rule.isNull()) {
      r.putNull("rule");
    } else {
      ObjectNode ro = F.objectNode();
      String source = rule.path("source").asText("");
      if (!Set.of("header", "query", "path", "body").contains(source)) {
        err.add(new FieldError(at + ".rule.source", "Check a header, query parameter, path parameter or body field."));
      }
      String name = rule.path("name").asText("").trim();
      if (name.isEmpty() || name.length() > 128) {
        err.add(new FieldError(at + ".rule.name", "Say which " + (source.isEmpty() ? "value" : source) + " to check."));
      }
      String op = rule.path("op").asText("equals");
      if (!Set.of("equals", "not_equals", "contains", "exists").contains(op)) {
        err.add(new FieldError(at + ".rule.op", "Compare with equals, does not equal, contains or exists."));
      }
      JsonNode value = rule.path("value");
      if (!"exists".equals(op) && (value.isMissingNode() || value.isNull() || !value.isValueNode())) {
        err.add(new FieldError(at + ".rule.value", "Give the value to compare with."));
      }
      ro.put("source", source);
      ro.put("name", name);
      ro.put("op", op);
      ro.put("value", value.isValueNode() ? value.asText() : "");
      r.set("rule", ro);
    }
    return r;
  }

  /** A readable problem with a path template, or null. */
  public static String pathProblem(String path) {
    if (path.isEmpty() || path.charAt(0) != '/') {
      return "The path must start with /.";
    }
    if (path.length() > 512) {
      return "The path is too long.";
    }
    if (path.contains("?") || path.contains("#")) {
      return "Leave the query string out of the path.";
    }
    if (path.equals("/")) {
      return null;
    }
    Set<String> names = new HashSet<>();
    for (String seg : path.substring(1).split("/", -1)) {
      if (seg.isEmpty()) {
        return "The path has an empty segment.";
      }
      if (!SEGMENT.matcher(seg).matches()) {
        return "\"" + seg + "\" is not a valid path segment. Use {name} for a parameter.";
      }
      if (seg.startsWith("{") && !names.add(seg)) {
        return "The parameter " + seg + " appears twice.";
      }
    }
    return null;
  }

  /** The name of the last path parameter, which identifies the record, or null. */
  public static String keyParam(String path) {
    String key = null;
    for (String seg : path.split("/")) {
      if (seg.startsWith("{") && seg.endsWith("}")) {
        key = seg.substring(1, seg.length() - 1);
      }
    }
    return key;
  }

  // ---- resource -----------------------------------------------------------------------------------------------

  private ObjectNode resource(JsonNode in, String id, Context ctx, List<FieldError> err) {
    ObjectNode out = F.objectNode();
    out.put("id", id);
    String name = text(in, "name").trim();
    if (name.isEmpty() || name.length() > 64) {
      err.add(new FieldError("name", "Name the resource (64 characters at most)."));
    }
    ctx.resources().forEach((otherId, other) -> {
      if (!otherId.equals(id) && other.path("name").asText().equalsIgnoreCase(name)) {
        err.add(new FieldError("name", "Another resource is already called " + name + "."));
      }
    });
    out.put("name", name);

    ArrayNode states = out.putArray("states");
    Set<String> stateSet = new HashSet<>();
    JsonNode inStates = in.path("states");
    if (inStates.isArray()) {
      if (inStates.size() > MAX_STATES) {
        err.add(new FieldError("states", "A resource can have " + MAX_STATES + " states at most."));
      }
      for (int i = 0; i < inStates.size() && i < MAX_STATES; i++) {
        String st = inStates.get(i).asText("");
        if (!STATE.matcher(st).matches()) {
          err.add(new FieldError("states[" + i + "]", "State names use letters, digits, dashes and underscores (32 characters at most)."));
        } else if (!stateSet.add(st)) {
          err.add(new FieldError("states[" + i + "]", "The state " + st + " is listed twice."));
        } else {
          states.add(st);
        }
      }
    }
    String initial = in.path("initialState").isTextual() ? in.get("initialState").asText() : null;
    if (stateSet.isEmpty()) {
      out.putNull("initialState");
    } else if (initial == null || !stateSet.contains(initial)) {
      err.add(new FieldError("initialState", "Pick the starting state from the list of states."));
      out.putNull("initialState");
    } else {
      out.put("initialState", initial);
    }

    ArrayNode changes = out.putArray("stateChanges");
    JsonNode inChanges = in.path("stateChanges");
    if (inChanges.isArray()) {
      Set<String> seen = new HashSet<>();
      for (int i = 0; i < inChanges.size(); i++) {
        String at = "stateChanges[" + i + "]";
        JsonNode c = inChanges.get(i);
        ObjectNode co = F.objectNode();
        co.put("id", c.path("id").isTextual() && validUuid(c.get("id").asText()) && seen.add(c.get("id").asText())
            ? c.get("id").asText() : newId(seen));
        String from = c.path("from").asText("");
        String to = c.path("to").asText("");
        if (!stateSet.contains(from)) {
          err.add(new FieldError(at + ".from", "\"" + from + "\" is not one of the states."));
        }
        if (!stateSet.contains(to)) {
          err.add(new FieldError(at + ".to", "\"" + to + "\" is not one of the states."));
        }
        co.put("from", from);
        co.put("to", to);
        JsonNode trigger = c.path("trigger");
        String type = trigger.path("type").asText("after");
        ObjectNode to2 = co.putObject("trigger");
        to2.put("type", type);
        switch (type) {
          case "after" -> {
            JsonNode a = trigger.path("afterMs");
            long ms = a.asLong(-1);
            if (!a.isNumber() || ms < 0 || ms > 604_800_000L) {
              err.add(new FieldError(at + ".trigger.afterMs", "Time must be between 0 s and 7 days."));
              ms = 0;
            }
            to2.put("afterMs", ms);
          }
          case "call" -> {
            String ep = trigger.path("endpointId").asText("");
            if (!ctx.endpoints().containsKey(ep)) {
              err.add(new FieldError(at + ".trigger.endpointId", "Pick the endpoint whose call causes this change."));
            }
            to2.put("endpointId", ep);
          }
          case "scenario" -> { }
          default -> err.add(new FieldError(at + ".trigger.type", "A change happens after a time, on a call, or when a scenario says so."));
        }
        String emits = c.path("emits").isTextual() ? c.get("emits").asText().trim() : "";
        if (!emits.isEmpty() && !EVENT.matcher(emits).matches()) {
          err.add(new FieldError(at + ".emits", "Event names use letters, digits, dots, dashes and underscores."));
        }
        if (emits.isEmpty()) {
          co.putNull("emits");
        } else {
          co.put("emits", emits);
        }
        changes.add(co);
      }
    }

    ArrayNode records = out.putArray("initialRecords");
    JsonNode inRecords = in.path("initialRecords");
    if (inRecords.isArray()) {
      if (inRecords.size() > MAX_RECORDS) {
        err.add(new FieldError("initialRecords", "Initial data can have " + MAX_RECORDS + " records at most."));
      }
      Set<String> recordIds = new HashSet<>();
      for (int i = 0; i < inRecords.size() && i < MAX_RECORDS; i++) {
        JsonNode r = inRecords.get(i);
        if (!r.isObject()) {
          err.add(new FieldError("initialRecords[" + i + "]", "A record is an object with fields."));
          continue;
        }
        ObjectNode ro = ((ObjectNode) r).deepCopy();
        String rid = ro.path("id").isTextual() ? ro.get("id").asText() : ro.path("id").isNumber() ? ro.get("id").asText() : "";
        if (rid.isEmpty()) {
          rid = "rec_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        }
        if (rid.length() > 64 || !recordIds.add(rid)) {
          err.add(new FieldError("initialRecords[" + i + "].id", rid.length() > 64 ? "The id is too long." : "Two records have the id " + rid + "."));
        }
        ro.put("id", rid);
        if (ro.toString().length() > 16_384) {
          err.add(new FieldError("initialRecords[" + i + "]", "A record can hold 16 KiB at most."));
        }
        if (ro.hasNonNull("state") && !stateSet.contains(ro.get("state").asText())) {
          err.add(new FieldError("initialRecords[" + i + "].state", "\"" + ro.get("state").asText() + "\" is not one of the states."));
        }
        records.add(ro);
      }
    }
    return out;
  }

  // ---- scenario -----------------------------------------------------------------------------------------------

  private ObjectNode scenario(JsonNode in, String id, Context ctx, List<FieldError> err) {
    ObjectNode out = F.objectNode();
    out.put("id", id);
    String name = text(in, "name").trim();
    if (name.isEmpty() || name.length() > 100) {
      err.add(new FieldError("name", "Name the scenario (100 characters at most)."));
    }
    out.put("name", name);
    String slug = in.path("slug").isTextual() ? in.get("slug").asText().trim() : "";
    if (slug.isEmpty()) {
      slug = dev.mockrift.sandboxes.service.Slugs.slugify(name);
    }
    if (!SLUG.matcher(slug).matches()) {
      err.add(new FieldError("slug", "The header value uses lower case letters, digits and dashes."));
    }
    final String finalSlug = slug;
    ctx.scenarios().forEach((otherId, other) -> {
      if (!otherId.equals(id) && other.path("slug").asText().equals(finalSlug)) {
        err.add(new FieldError("slug", "Another scenario already uses " + finalSlug + "."));
      }
    });
    out.put("slug", slug);
    ArrayNode effects = out.putArray("effects");
    JsonNode in2 = in.path("effects");
    if (in2.isArray()) {
      if (in2.size() > MAX_EFFECTS) {
        err.add(new FieldError("effects", "A scenario can have " + MAX_EFFECTS + " effects at most."));
      }
      Set<String> seen = new HashSet<>();
      for (int i = 0; i < in2.size() && i < MAX_EFFECTS; i++) {
        effects.add(effect(in2.get(i), "effects[" + i + "]", seen, ctx, err));
      }
    }
    return out;
  }

  private ObjectNode effect(JsonNode in, String at, Set<String> seen, Context ctx, List<FieldError> err) {
    ObjectNode e = F.objectNode();
    e.put("id", in.path("id").isTextual() && validUuid(in.get("id").asText()) && seen.add(in.get("id").asText())
        ? in.get("id").asText() : newId(seen));
    String kind = in.path("kind").asText("");
    boolean endpointKind = SCENARIO_ENDPOINT_KINDS.contains(kind);
    boolean resourceKind = SCENARIO_RESOURCE_KINDS.contains(kind);
    if (!endpointKind && !resourceKind) {
      err.add(new FieldError(at + ".kind", "Pick what the scenario does."));
    }
    e.put("kind", kind);
    ObjectNode target = e.putObject("target");
    ObjectNode params = e.putObject("params");
    JsonNode inTarget = in.path("target");
    JsonNode inParams = in.path("params");
    if (endpointKind) {
      String ep = inTarget.path("endpointId").asText("");
      JsonNode endpoint = ctx.endpoints().get(ep);
      if (endpoint == null) {
        err.add(new FieldError(at + ".target", "Pick the endpoint this effect applies to."));
      }
      target.put("endpointId", ep);
      switch (kind) {
        case "use_response" -> {
          String rid = inParams.path("responseId").asText("");
          boolean ok = false;
          if (endpoint != null) {
            for (JsonNode r : endpoint.path("responses")) {
              ok |= r.path("id").asText().equals(rid);
            }
          }
          if (!ok) {
            err.add(new FieldError(at + ".params.responseId", "Pick one of the endpoint's responses."));
          }
          params.put("responseId", rid);
        }
        case "delay" -> params.put("delayMs", boundedInt(inParams.path("delayMs"), 1, 60_000, at + ".params.delayMs", "Delay must be between 1 ms and 60 s.", err));
        case "status" -> params.put("status", boundedInt(inParams.path("status"), 100, 599, at + ".params.status", "Status must be a number from 100 to 599.", err));
        case "timeout" -> params.put("delayMs", inParams.path("delayMs").isMissingNode() ? 30_000
            : boundedInt(inParams.path("delayMs"), 1, 60_000, at + ".params.delayMs", "Timeout must be between 1 ms and 60 s.", err));
        default -> { }
      }
    } else if (resourceKind) {
      String rid = inTarget.path("resourceId").asText("");
      JsonNode resource = ctx.resources().get(rid);
      if (resource == null) {
        err.add(new FieldError(at + ".target", "Pick the resource this effect applies to."));
      }
      target.put("resourceId", rid);
      if ("move_to_state".equals(kind)) {
        String state = inParams.path("state").asText("");
        boolean ok = false;
        if (resource != null) {
          for (JsonNode s : resource.path("states")) {
            ok |= s.asText().equals(state);
          }
        }
        if (!ok) {
          err.add(new FieldError(at + ".params.state", "Pick one of the resource's states."));
        }
        params.put("state", state);
      }
    }
    JsonNode pat = in.path("pattern");
    ObjectNode po = e.putObject("pattern");
    String type = pat.path("type").asText("always");
    if (!Set.of("always", "every_nth", "percent", "next_n").contains(type)) {
      err.add(new FieldError(at + ".pattern.type", "Apply always, every Nth call, a percentage of calls, or the next N calls."));
      type = "always";
    }
    po.put("type", type);
    if (!"always".equals(type)) {
      int max = "percent".equals(type) ? 100 : 1_000_000;
      po.put("n", boundedInt(pat.path("n"), 1, max, at + ".pattern.n",
          "percent".equals(type) ? "Percent must be between 1 and 100." : "N must be at least 1.", err));
    }
    return e;
  }

  // ---- helpers ------------------------------------------------------------------------------------------------

  private static int boundedInt(JsonNode n, int min, int max, String field, String message, List<FieldError> err) {
    if (!n.isInt() || n.asInt() < min || n.asInt() > max) {
      err.add(new FieldError(field, message));
      return min;
    }
    return n.asInt();
  }

  private static void checkTemplates(JsonNode node, String at, List<FieldError> err) {
    List<String> strings = new ArrayList<>();
    Templates.collectStrings(node, strings);
    for (String s : strings) {
      for (String bad : Templates.unknownValues(s)) {
        err.add(new FieldError(at, "{{" + bad + "}} is not a value Mockrift knows. Use request, path, record, uuid or now."));
        return;
      }
    }
  }

  private static String text(JsonNode in, String field) {
    return in.path(field).isTextual() ? in.get(field).asText() : "";
  }

  static boolean validUuid(String s) {
    try {
      UUID.fromString(s);
      return true;
    } catch (IllegalArgumentException e) {
      return false;
    }
  }

  private static String newId(Set<String> seen) {
    String id = UUID.randomUUID().toString();
    seen.add(id);
    return id;
  }
}
