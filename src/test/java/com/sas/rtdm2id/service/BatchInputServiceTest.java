package com.sas.rtdm2id.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sas.rtdm2id.dao.MapStorage;
import com.sas.rtdm2id.model.id.decision.Decision;
import com.sas.rtdm2id.model.id.decision.SignatureTerm;
import com.sas.rtdm2id.util.object.processing.CommonProcessing;
import com.sas.rtdm2id.util.tree.impl.TreeUtil;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestTemplate;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class BatchInputServiceTest {

    private final RestTemplate restTemplate = mock(RestTemplate.class);
    private final BatchInputService service = new BatchInputService(restTemplate,
        new CommonProcessing(restTemplate, new MapStorage(), new TreeUtil()), new RuleSetVersionService(restTemplate));
    private final BatchInputService.CasTable table = BatchInputService.CasTable.parse("Public.SCORING_INPUT", null);

    @Test
    void parsesCaslibAndTable() {
        assertEquals(new BatchInputService.CasTable("cas-shared-default", "Public", "SCORING_INPUT"), table);
        assertEquals("other", BatchInputService.CasTable.parse("Public.T", "other").server());
        assertThrows(IllegalArgumentException.class, () -> BatchInputService.CasTable.parse("SCORING_INPUT", null));
    }

    @Test
    void readsTheColumnsOfALoadedTable() {
        when(restTemplate.exchange(any(URI.class), eq(HttpMethod.GET), any(HttpEntity.class), eq(String.class)))
            .thenReturn(ResponseEntity.ok("{\"items\":[{\"name\":\"amount\"},{\"name\":\"region\"}]}"));

        assertEquals(Optional.of(List.of("amount", "region")), service.columns("viya.example", "https", "token", table));
        verify(restTemplate).exchange(eq(URI.create(
                "https://viya.example/casManagement/servers/cas-shared-default/caslibs/Public/tables/SCORING_INPUT/columns?limit=10000")),
            eq(HttpMethod.GET), any(HttpEntity.class), eq(String.class));
    }

    @Test
    void treatsAMissingTableAsNotThereYet() {
        when(restTemplate.exchange(any(URI.class), eq(HttpMethod.GET), any(HttpEntity.class), eq(String.class)))
            .thenThrow(HttpClientErrorException.create(HttpStatus.NOT_FOUND, "Not Found", HttpHeaders.EMPTY,
                new byte[0], StandardCharsets.UTF_8));

        assertEquals(Optional.empty(), service.columns("viya.example", "https", "token", table));
        assertTrue(service.applyToExistingDecision("viya.example", "https", "token", "Scoring Campaign", table)
            .contains("was not found"));
        verify(restTemplate, never()).exchange(any(URI.class), eq(HttpMethod.PUT), any(HttpEntity.class), eq(String.class));
    }

    @Test
    void restrictsTheInputsOfADecisionBeingMigrated() {
        Decision decision = new Decision();
        decision.getSignature().add(term("Amount", SignatureTerm.DirectionEnum.INPUT));
        decision.getSignature().add(term("Unused", SignatureTerm.DirectionEnum.INPUT));
        decision.getSignature().add(term("Score", SignatureTerm.DirectionEnum.INOUT));

        service.applyTo(decision, List.of("amount"));

        assertEquals(List.of("input", "none", "output"),
            decision.getSignature().stream().map(term -> term.getDirection().getValue()).toList());
    }

    @Test
    void updatesAnExistingDecisionAsViyaReturnedIt() throws Exception {
        when(restTemplate.exchange(argThat(uri -> uri != null && uri.getPath().endsWith("/columns")), eq(HttpMethod.GET),
                any(HttpEntity.class), eq(String.class)))
            .thenReturn(ResponseEntity.ok("{\"items\":[{\"name\":\"amount\"}]}"));
        when(restTemplate.exchange(argThat(uri -> uri != null && "/decisions/flows".equals(uri.getPath())), eq(HttpMethod.GET),
                any(HttpEntity.class), eq(String.class)))
            .thenReturn(ResponseEntity.ok("{\"items\":[{\"id\":\"dec-1\"}]}"));
        HttpHeaders etag = new HttpHeaders();
        etag.setETag("\"v1\"");
        when(restTemplate.exchange(argThat(uri -> uri != null && "/decisions/flows/dec-1".equals(uri.getPath())),
                eq(HttpMethod.GET), any(HttpEntity.class), eq(String.class)))
            .thenReturn(new ResponseEntity<>("{\"name\":\"Scoring Campaign\",\"unknownField\":42,\"signature\":["
                + "{\"name\":\"AMOUNT\",\"direction\":\"input\"},{\"name\":\"Unused\",\"direction\":\"input\"},"
                + "{\"name\":\"Score\",\"direction\":\"inOut\"},{\"name\":\"GlobalRate\",\"direction\":\"input\","
                + "\"globalVariableId\":\"g1\"}]}", etag, HttpStatus.OK));

        String result = service.applyToExistingDecision("viya.example", "https", "token", "Scoring Campaign", table);

        assertTrue(result.startsWith("Decision 'Scoring Campaign' updated. Batch input table Public.SCORING_INPUT: 1 input(s) kept"), result);
        @SuppressWarnings("unchecked")
        ArgumentCaptor<HttpEntity<String>> put = ArgumentCaptor.forClass(HttpEntity.class);
        verify(restTemplate).exchange(eq(URI.create("https://viya.example/decisions/flows/dec-1")), eq(HttpMethod.PUT),
            put.capture(), eq(String.class));
        assertEquals("\"v1\"", put.getValue().getHeaders().getIfMatch().get(0));
        JsonNode sent = new ObjectMapper().readTree(put.getValue().getBody());
        assertEquals(42, sent.path("unknownField").asInt());
        assertEquals(List.of("input", "none", "output", "input"), sent.path("signature").findValuesAsText("direction"));
    }

    private static SignatureTerm term(String name, SignatureTerm.DirectionEnum direction) {
        SignatureTerm term = new SignatureTerm();
        term.setName(name);
        term.setDirection(direction);
        return term;
    }
}
