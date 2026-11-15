package dev.mockrift.simulation.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder;
import com.github.tomakehurst.wiremock.stubbing.StubMapping;
import dev.mockrift.sandboxes.domain.Sandbox;
import dev.mockrift.sandboxes.domain.SandboxRevision;
import dev.mockrift.sandboxes.domain.SandboxRevisionRepository;
import dev.mockrift.sandboxes.domain.SandboxRepository;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.matchingJsonPath;
import static com.github.tomakehurst.wiremock.client.WireMock.request;
import static com.github.tomakehurst.wiremock.client.WireMock.urlMatching;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathTemplate;


/**
 * Translates PUBLISHED definitions into WireMock stubs and installs them
 * atomically-ish: remove by metadata, then re-add the full set.
 * NOTE: WireMock remove+add is not transactional — a sub-second window exists
 * between removal and re-add where unmatched requests hit the 404 fallback.
 * Accepted for P1 single-node serving (P2 leasing revisits this).
 *
 * Precedence: priority = 1 + (maxMatchConditions - endpointMatchConditions) * 10
 * + declarationIndex. More conditions -> smaller priority -> wins; ties break
 * by declaration order. NO_MATCH fallback stub sits at priority 10000.
 */
@Service
public class ServingService {

  private static final Logger log = LoggerFactory.getLogger(ServingService.class);
  private static final int FALLBACK_PRIORITY = 10000;
  private static final String METADATA_SANDBOX = "mockriftSandboxId";
  private static final String METADATA_REVISION = "revision";

  private final WireMockServer listener;
  private final SandboxRepository sandboxes;
  private final SandboxRevisionRepository revisions;
  private final ObjectMapper mapper = new ObjectMapper();

  public ServingService(WireMockServer listener, SandboxRepository sandboxes, SandboxRevisionRepository revisions) {
    this.listener = listener;
    this.sandboxes = sandboxes;
    this.revisions = revisions;
  }

  /** Installs the latest PUBLISHED revision of the sandbox; removes stubs if none exists. */
  public void installSandbox(UUID sandboxId) {
    Sandbox sandbox = sandboxes.findById(sandboxId).orElse(null);
    if (sandbox == null || sandbox.isArchived()) {
      removeSandbox(sandboxId);
      return;
    }
    SandboxRevision latest = revisions.findBySandboxIdOrderByRevisionDesc(sandboxId).stream()
        .filter(SandboxRevision::isPublished)
        .findFirst()
        .orElse(null);
    if (latest == null) {
      removeSandbox(sandboxId);
      return;
    }
    replaceStubs(sandbox, latest);
  }

  public void removeSandbox(UUID sandboxId) {
    listener.removeStubMappingsByMetadata(metadataPattern(sandboxId));
  }

  /** All stubs currently registered for a sandbox (endpoint + fallback); test/ops visibility. */
  public java.util.List<com.github.tomakehurst.wiremock.stubbing.StubMapping> allSandboxStubs(UUID sandboxId) {
    String id = sandboxId.toString();
    return listener.getStubMappings().stream()
        .filter(s -> {
          Object v = s.getMetadata() == null ? null : stubMetadata(s).get(METADATA_SANDBOX);
          return id.equals(String.valueOf(v));
        })
        .toList();
  }

  @SuppressWarnings("unchecked")
  private Map<String, Object> stubMetadata(com.github.tomakehurst.wiremock.stubbing.StubMapping stub) {
    Object meta = stub.getMetadata();
    if (meta instanceof Map<?, ?> m) {
      return (Map<String, Object>) m;
    }
    return Map.of();
  }

  private void replaceStubs(Sandbox sandbox, SandboxRevision revision) {
    List<StubMapping> stubs = translate(sandbox, revision);
    // remove+add window: see class javadoc.
    listener.removeStubMappingsByMetadata(metadataPattern(sandbox.getId()));
    stubs.forEach(listener::addStubMapping);
    log.info("installed {} stubs for sandbox {} revision {}", stubs.size(), sandbox.getSlug(), revision.getRevision());
  }

  /** JsonPath pattern matching stubs whose metadata.mockriftSandboxId == sandboxId. */
  private com.github.tomakehurst.wiremock.matching.StringValuePattern metadataPattern(UUID sandboxId) {
    return com.github.tomakehurst.wiremock.client.WireMock.matchingJsonPath(
        "$.mockriftSandboxId",
        com.github.tomakehurst.wiremock.client.WireMock.equalTo(sandboxId.toString()));
  }

  List<StubMapping> translate(Sandbox sandbox, SandboxRevision revision) {
    JsonNode definition = revision.definitionAsJson();
    List<StubMapping> stubs = new ArrayList<>();

    JsonNode endpoints = definition.path("endpoints");
    int maxMatch = 0;
    for (JsonNode ep : endpoints) {
      maxMatch = Math.max(maxMatch, matchConditionCount(ep.path("match")));
    }

    int declarationIndex = 0;
    for (JsonNode ep : endpoints) {
      String endpointRef = ep.path("id").isTextual() ? ep.path("id").asText() : null;
      stubs.add(endpointStub(sandbox.getSlug(), ep, maxMatch, declarationIndex++, revision.getRevision(), sandbox.getId(), endpointRef));
    }

    // fallback: NO_MATCH envelope for any other path under /s/{slug}
    stubs.add(fallbackStub(sandbox.getSlug(), sandbox.getId()));
    return stubs;
  }

  private int matchConditionCount(JsonNode match) {
    if (match == null || !match.isObject()) {
      return 0;
    }
    int count = 0;
    count += sizeOf(match.path("query"));
    count += sizeOf(match.path("headers"));
    count += sizeOf(match.path("bodyJsonPath"));
    return count;
  }

  private int sizeOf(JsonNode object) {
    return object != null && object.isObject() ? object.size() : 0;
  }

  private StubMapping endpointStub(String slug, JsonNode ep, int maxMatch, int declarationIndex, int revision, UUID sandboxId, String endpointRef) {
    int conditions = matchConditionCount(ep.path("match"));
    int priority = 1 + (maxMatch - conditions) * 10 + declarationIndex;

    String method = ep.path("method").asText();
    String path = ep.path("path").asText();
    String urlPattern = "/s/" + slug + path;

    com.github.tomakehurst.wiremock.client.MappingBuilder builder;
    if (path.contains("{")) {
      builder = com.github.tomakehurst.wiremock.client.WireMock.request(method, urlPathTemplate(urlPattern));
    } else {
      builder = com.github.tomakehurst.wiremock.client.WireMock.request(method, urlPathEqualTo(urlPattern));
    }
    builder.atPriority(priority);

    JsonNode match = ep.path("match");
    if (match.isObject()) {
      JsonNode query = match.path("query");
      if (query.isObject()) {
        Iterator<Map.Entry<String, JsonNode>> it = query.fields();
        while (it.hasNext()) {
          var e = it.next();
          builder.withQueryParam(e.getKey(), equalTo(e.getValue().asText()));
        }
      }
      JsonNode headers = match.path("headers");
      if (headers.isObject()) {
        Iterator<Map.Entry<String, JsonNode>> it = headers.fields();
        while (it.hasNext()) {
          var e = it.next();
          builder.withHeader(e.getKey(), equalTo(e.getValue().asText()));
        }
      }
      JsonNode bodyJsonPath = match.path("bodyJsonPath");
      if (bodyJsonPath.isObject()) {
        Iterator<Map.Entry<String, JsonNode>> it = bodyJsonPath.fields();
        while (it.hasNext()) {
          var e = it.next();
          builder.withRequestBody(matchingJsonPath(e.getKey(), equalTo(e.getValue().asText())));
        }
      }
    }

    ResponseDefinitionBuilder response = aResponse();
    JsonNode resp = ep.path("response");
    response.withStatus(resp.path("status").asInt(200));
    JsonNode respHeaders = resp.path("headers");
    if (respHeaders.isObject()) {
      Iterator<Map.Entry<String, JsonNode>> it = respHeaders.fields();
      while (it.hasNext()) {
        var e = it.next();
        response.withHeader(e.getKey(), e.getValue().asText());
      }
    }
    JsonNode bodyJson = resp.path("bodyJson");
    if (bodyJson.isObject()) {
      // JSON body with explicit Content-Type; Handlebars templating stays
      // enabled via globalTemplating(true). Serialize with the app mapper,
      // then parse into the shaded standalone Jackson node (cross-mapper node
      // types are incompatible).
      response.withHeader("Content-Type", "application/json");
      try {
        response.withBody(
            com.github.tomakehurst.wiremock.common.Json.write(
                com.github.tomakehurst.wiremock.common.Json.read(
                    mapper.writeValueAsString(bodyJson),
                    wiremock.com.fasterxml.jackson.databind.JsonNode.class)));
      } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
        throw new IllegalStateException("failed to serialize bodyJson", e);
      }
    }
    JsonNode body = resp.path("body");
    if (body.isTextual()) {
      response.withBody(body.asText());
    }
    JsonNode delay = resp.path("delayMs");
    if (delay.isInt() && delay.asInt() > 0) {
      response.withFixedDelay(delay.asInt());
    }

    StubMapping stub = builder.willReturn(response).build();
    Map<String, Object> meta = new HashMap<>();
    meta.put(METADATA_SANDBOX, sandboxId.toString());
    meta.put(METADATA_REVISION, revision);
    if (endpointRef != null) {
      meta.put("endpointRef", endpointRef);
    }
    stub.setMetadata(com.github.tomakehurst.wiremock.common.Metadata.from(meta));
    return stub;
  }

  private StubMapping fallbackStub(String slug, UUID sandboxId) {
    StubMapping stub = com.github.tomakehurst.wiremock.client.WireMock
        .request("ANY", urlMatching(java.util.regex.Pattern.quote("/s/" + slug) + "(/.*)?"))
        .atPriority(FALLBACK_PRIORITY)
        .willReturn(aResponse()
            .withStatus(404)
            .withHeader("Content-Type", "application/json")
            .withBody("{\"error\":{\"code\":\"NO_MATCH\",\"message\":\"no endpoint matched\",\"requestId\":\""
                + UUID.randomUUID() + "\"}}"))
        .build();
    // Metadata key must match endpoint stubs: removal by sandbox UUID relies on it.
    stub.setMetadata(com.github.tomakehurst.wiremock.common.Metadata.from(
        Map.of(METADATA_SANDBOX, sandboxId.toString(), "fallback", true)));
    return stub;
  }
}
