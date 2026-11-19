/*
Copyright © 2026, SAS Institute Inc., Cary, NC, USA.  All Rights Reserved.
SPDX-License-Identifier: Apache-2.0
*/
package com.sas.rtdm2id.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.sas.rtdm2id.model.id.decision.Decision;
import com.sas.rtdm2id.model.id.decision.SignatureTerm;
import com.sas.rtdm2id.util.BatchInputVariables;
import com.sas.rtdm2id.util.ViyaApi;
import com.sas.rtdm2id.util.object.processing.CommonProcessing;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.util.UriUtils;

import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Batch input tables (see {@link BatchInputVariables}): reads a CAS table's columns and restricts a Decision's inputs
 * to them, either while it is migrated or, when the table only exists later, on a Decision already on Viya.
 */
@Service
public class BatchInputService {

    public static final String DEFAULT_CAS_SERVER = "cas-shared-default";
    static final String DECISION_MEDIA_TYPE = "application/vnd.sas.decision+json";

    private final RestTemplate restTemplate;
    private final CommonProcessing commonProcessing;
    private final RuleSetVersionService ruleSetVersionService;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public BatchInputService(RestTemplate restTemplate, CommonProcessing commonProcessing,
            RuleSetVersionService ruleSetVersionService) {
        this.restTemplate = restTemplate;
        this.commonProcessing = commonProcessing;
        this.ruleSetVersionService = ruleSetVersionService;
    }

    /** A CAS table given as {@code <caslib>.<table>} on a CAS server. */
    public record CasTable(String server, String caslib, String table) {

        public static CasTable parse(String spec, String server) {
            int dot = spec == null ? -1 : spec.indexOf('.');
            if (dot <= 0 || dot == spec.length() - 1) {
                throw new IllegalArgumentException("batchInputTable must be <caslib>.<table>, e.g. Public.GLAS_TEST, but was '"
                    + spec + "'");
            }
            return new CasTable(server == null || server.isBlank() ? DEFAULT_CAS_SERVER : server,
                spec.substring(0, dot), spec.substring(dot + 1));
        }

        @Override
        public String toString() {
            return caslib + "." + table;
        }
    }

    /**
     * The table's column names, or empty if the table does not exist or is not loaded in memory (CAS Management only
     * lists loaded tables).
     */
    public Optional<List<String>> columns(String baseIp, String protocol, String accessToken, CasTable table) {
        String path = "/casManagement/servers/" + segment(table.server()) + "/caslibs/" + segment(table.caslib())
            + "/tables/" + segment(table.table()) + "/columns?limit=10000";
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(accessToken);
        headers.set(HttpHeaders.ACCEPT, "application/json");
        try {
            ResponseEntity<String> response = restTemplate.exchange(ViyaApi.createUri(baseIp, path, protocol),
                HttpMethod.GET, new HttpEntity<>(headers), String.class);
            List<String> names = new ArrayList<>();
            for (JsonNode item : objectMapper.readTree(response.getBody()).path("items")) {
                names.add(item.path("name").asText());
            }
            return Optional.of(names);
        } catch (HttpClientErrorException.NotFound e) {
            return Optional.empty();
        } catch (URISyntaxException | java.io.IOException e) {
            throw new IllegalStateException("Could not read the columns of CAS table " + table + ": " + e.getMessage(), e);
        }
    }

    private static String segment(String value) {
        return UriUtils.encodePathSegment(value, StandardCharsets.UTF_8);
    }

    public BatchInputVariables rule(List<String> columns) {
        return new BatchInputVariables(columns, commonProcessing::requestTermName);
    }

    /** Applies the table's columns to a Decision being migrated. */
    public BatchInputVariables applyTo(Decision decision, List<String> columns) {
        BatchInputVariables rule = rule(columns);
        for (SignatureTerm term : decision.getSignature()) {
            if (term.getDirection() == null) {
                continue;
            }
            String direction = rule.direction(term.getName(), term.getDirection().getValue(), term.getGlobalVariableId() != null);
            term.setDirection(SignatureTerm.DirectionEnum.fromValue(direction));
        }
        return rule;
    }

    /**
     * Applies the table's columns to a Decision already on Viya. The Decision is updated as Viya returned it (only the
     * signature directions change), with its ETag, so nothing the migration tool's model does not know is lost.
     */
    public String applyToExistingDecision(String baseIp, String protocol, String accessToken, String decisionName,
            CasTable table) {
        Optional<List<String>> columns = columns(baseIp, protocol, accessToken, table);
        if (columns.isEmpty()) {
            return "Batch input table " + table + " was not found on CAS server " + table.server()
                + " (it must exist and be loaded); Decision '" + decisionName + "' was not changed";
        }
        try {
            HttpHeaders headers = new HttpHeaders();
            headers.setBearerAuth(accessToken);
            headers.set(HttpHeaders.ACCEPT, "application/json");
            JsonNode found = objectMapper.readTree(restTemplate.exchange(
                ViyaApi.createUriWithParams(baseIp, "/decisions/flows", "name", decisionName, protocol),
                HttpMethod.GET, new HttpEntity<>(headers), String.class).getBody());
            JsonNode items = found.path("items");
            if (items.size() != 1) {
                return "Expected exactly one Decision named '" + decisionName + "', found " + items.size()
                    + "; nothing was changed";
            }
            String url = "/decisions/flows/" + items.get(0).path("id").asText();
            headers.set(HttpHeaders.ACCEPT, DECISION_MEDIA_TYPE);
            ResponseEntity<String> current = restTemplate.exchange(ViyaApi.createUri(baseIp, url, protocol),
                HttpMethod.GET, new HttpEntity<>(headers), String.class);
            ObjectNode decision = (ObjectNode) objectMapper.readTree(current.getBody());
            BatchInputVariables rule = rule(columns.get());
            for (JsonNode term : decision.path("signature")) {
                String direction = term.path("direction").asText(null);
                String updated = rule.direction(term.path("name").asText(null), direction,
                    term.hasNonNull("globalVariableId"));
                if (updated != null && !updated.equals(direction)) {
                    ((ObjectNode) term).put("direction", updated);
                }
            }
            // Decisions migrated by earlier versions of the tool have RuleSet steps without a revision, which a Scoring
            // test needs (see RuleSetVersionService)
            int versioned = ruleSetVersionService.assignVersions(decision, baseIp, protocol, accessToken);
            HttpHeaders update = new HttpHeaders();
            update.setBearerAuth(accessToken);
            update.set(HttpHeaders.ACCEPT, DECISION_MEDIA_TYPE);
            update.set(HttpHeaders.CONTENT_TYPE, DECISION_MEDIA_TYPE);
            if (current.getHeaders().getETag() != null) {
                update.setIfMatch(current.getHeaders().getETag());
            }
            restTemplate.exchange(ViyaApi.createUri(baseIp, url, protocol), HttpMethod.PUT,
                new HttpEntity<>(objectMapper.writeValueAsString(decision), update), String.class);
            return "Decision '" + decisionName + "' updated. " + rule.summary(table.toString())
                + (versioned > 0 ? ". " + versioned + " RuleSet step(s) given their RuleSet revision" : "");
        } catch (URISyntaxException | java.io.IOException e) {
            throw new IllegalStateException("Could not update Decision '" + decisionName + "': " + e.getMessage(), e);
        }
    }
}
