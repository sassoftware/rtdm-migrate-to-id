package com.sas.rtdm2id.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestTemplate;

import java.net.URI;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class RuleSetVersionServiceTest {

    private final RestTemplate restTemplate = mock(RestTemplate.class);
    private final RuleSetVersionService service = new RuleSetVersionService(restTemplate);

    @Test
    void givesEachRuleSetStepItsRuleSetsNewestRevision() throws Exception {
        // A Scoring test fails with "Map has no value for 'rulesetVersionId'" for a RuleSet step without a revision
        JsonNode decision = new ObjectMapper().readTree("""
            {"flow":{"steps":[
              {"type":"application/vnd.sas.decision.step.ruleset","ruleset":{"id":"rs-1","name":"Inputs"}},
              {"type":"application/vnd.sas.decision.step.condition","onTrue":{"steps":[
                {"type":"application/vnd.sas.decision.step.ruleset","ruleset":{"id":"rs-1","name":"Inputs"}},
                {"type":"application/vnd.sas.decision.step.ruleset","ruleset":{"id":"rs-2","versionId":"kept"}}]}}]}}
            """);
        when(restTemplate.exchange(eq(URI.create("https://viya.example/businessRules/ruleSets/rs-1/revisions?limit=1000")),
                eq(HttpMethod.GET), any(HttpEntity.class), eq(String.class)))
            .thenReturn(ResponseEntity.ok("{\"items\":[{\"id\":\"rev-1-0\",\"majorRevision\":1,\"minorRevision\":0},"
                + "{\"id\":\"rev-1-2\",\"majorRevision\":1,\"minorRevision\":2},"
                + "{\"id\":\"rev-1-1\",\"majorRevision\":1,\"minorRevision\":1}]}"));

        assertEquals(2, service.assignVersions(decision, "viya.example", "https", "token"));

        assertEquals(List.of("rev-1-2", "rev-1-2", "kept"), decision.findValuesAsText("versionId"));
        verify(restTemplate, times(1)).exchange(any(URI.class), eq(HttpMethod.GET), any(HttpEntity.class), eq(String.class));
    }

    @Test
    void leavesTheStepUnchangedWhenTheRevisionsCannotBeRead() throws Exception {
        JsonNode decision = new ObjectMapper().readTree("{\"steps\":[{\"ruleset\":{\"id\":\"rs-1\"}}]}");
        when(restTemplate.exchange(any(URI.class), eq(HttpMethod.GET), any(HttpEntity.class), eq(String.class)))
            .thenThrow(new ResourceAccessException("timeout"));

        assertEquals(0, service.assignVersions(decision, "viya.example", "https", "token"));
        assertFalse(decision.findPath("ruleset").has("versionId"));
    }
}
