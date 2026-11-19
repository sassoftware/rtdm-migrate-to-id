/*
Copyright © 2026, SAS Institute Inc., Cary, NC, USA.  All Rights Reserved.
SPDX-License-Identifier: Apache-2.0
*/
package com.sas.rtdm2id.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.sas.rtdm2id.util.ViyaApi;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.util.UriUtils;

import java.io.IOException;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Gives every RuleSet step of a Decision its RuleSet revision ({@code ruleset.versionId}), as ID's editor does.
 * ID validates a step without one against the RuleSet's current revision, but generating the code for a Scoring test
 * fails ("Map has no value for 'rulesetVersionId'"). The revision used is the RuleSet's newest (highest major.minor),
 * which for RuleSets the migration creates is their only one.
 */
@Service
public class RuleSetVersionService {

    private static final Logger log = LoggerFactory.getLogger(RuleSetVersionService.class);

    private final RestTemplate restTemplate;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public RuleSetVersionService(RestTemplate restTemplate) {
        this.restTemplate = restTemplate;
    }

    /**
     * Sets {@code versionId} on each {@code ruleset} reference in the Decision JSON that has none.
     *
     * @return the number of RuleSet references changed
     */
    public int assignVersions(JsonNode decision, String baseIp, String protocol, String accessToken) {
        List<ObjectNode> references = new ArrayList<>();
        collect(decision, references);
        Map<String, String> revisions = new HashMap<>();
        int changed = 0;
        for (ObjectNode reference : references) {
            String id = reference.path("id").asText(null);
            if (id == null || reference.hasNonNull("versionId")) {
                continue;
            }
            String revision = revisions.computeIfAbsent(id, key -> newestRevision(key, baseIp, protocol, accessToken));
            if (revision != null) {
                reference.put("versionId", revision);
                changed++;
            }
        }
        return changed;
    }

    private static void collect(JsonNode node, List<ObjectNode> references) {
        if (node.isObject()) {
            JsonNode ruleset = node.get("ruleset");
            if (ruleset != null && ruleset.isObject()) {
                references.add((ObjectNode) ruleset);
            }
            node.elements().forEachRemaining(child -> collect(child, references));
        } else if (node.isArray()) {
            node.elements().forEachRemaining(child -> collect(child, references));
        }
    }

    private String newestRevision(String ruleSetId, String baseIp, String protocol, String accessToken) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(accessToken);
        headers.set(HttpHeaders.ACCEPT, "application/json");
        String path = "/businessRules/ruleSets/" + UriUtils.encodePathSegment(ruleSetId, StandardCharsets.UTF_8)
            + "/revisions?limit=1000";
        try {
            ResponseEntity<String> response = restTemplate.exchange(ViyaApi.createUri(baseIp, path, protocol),
                HttpMethod.GET, new HttpEntity<>(headers), String.class);
            String body = response == null ? null : response.getBody();
            String newest = null;
            long newestRank = -1;
            for (JsonNode revision : objectMapper.readTree(body == null ? "{}" : body).path("items")) {
                long rank = revision.path("majorRevision").asLong(0) * 1_000_000L + revision.path("minorRevision").asLong(0);
                if (revision.hasNonNull("id") && rank > newestRank) {
                    newest = revision.get("id").asText();
                    newestRank = rank;
                }
            }
            if (newest == null) {
                log.warn("RuleSet {} has no revisions; its Decision steps keep no revision and a Scoring test of the"
                    + " Decision will fail", ruleSetId);
            }
            return newest;
        } catch (URISyntaxException | IOException | RestClientException e) {
            log.warn("Could not read the revisions of RuleSet {}; its Decision steps keep no revision and a Scoring"
                + " test of the Decision will fail: {}", ruleSetId, e.getMessage());
            return null;
        }
    }
}
