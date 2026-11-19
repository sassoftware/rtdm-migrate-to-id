package com.sas.rtdm2id.util.object.processing;

import com.sas.rtdm2id.dao.MapStorage;
import com.sas.rtdm2id.model.id.decision.CodeFile;
import com.sas.rtdm2id.model.id.decision.CodeFileCollection;
import com.sas.rtdm2id.model.id.decision.RuleSetStep;
import com.sas.rtdm2id.model.id.rules.Action;
import com.sas.rtdm2id.model.id.rules.Rule;
import com.sas.rtdm2id.model.id.rules.RuleSet;
import com.sas.rtdm2id.model.id.rules.Signature;
import com.sas.rtdm2id.util.tree.impl.TreeUtil;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentMatcher;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.web.client.RestTemplate;

import java.net.URI;
import java.time.OffsetDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Re-migrating into an environment that already has a diagram's RuleSets: an empty one (left by a migration that failed
 * part-way) is written, a matching one is reused as it is, and one that differs (e.g. created by an older version of
 * the tool with other term names, or edited in ID) stops the migration without being changed.
 */
class ExistingRuleSetsTest {
    private static final String NAME = "Score_Process_ABCDEFGH12345678_input_values";
    private static final String TERMS = "[{\"name\":\"Score\",\"dataType\":\"decimal\",\"direction\":\"input\"},"
        + "{\"name\":\"Result\",\"dataType\":\"decimal\",\"direction\":\"inOut\"}]";
    private static final String RULE = "{\"id\":\"r1\",\"name\":\"generated-elsewhere\",\"conditional\":\"if\","
        + "\"actions\":[{\"type\":\"complex\",\"expression\":\"Result = Score\"}]}";

    private final RestTemplate rest = mock(RestTemplate.class);
    private final MapStorage storage = new MapStorage();
    private CommonProcessing processing;

    @BeforeEach
    void setUp() {
        storage.setBaseIp("viya.example");
        storage.setProtocol("https");
        storage.setAccessToken("token");
        processing = new CommonProcessing(rest, storage, new TreeUtil());
        when(rest.exchange(any(URI.class), eq(HttpMethod.PUT), any(HttpEntity.class), eq(RuleSet.class)))
            .thenReturn(ResponseEntity.ok(new RuleSet()));
        when(rest.exchange(any(URI.class), eq(HttpMethod.POST), any(HttpEntity.class), eq(Rule.class)))
            .thenReturn(ResponseEntity.status(201).body(new Rule()));
    }

    @Test
    void reusesAMatchingRuleSetWithoutWritingIt() {
        // The rule list holds a summary, so the full rule is read before it is compared
        when(rest.exchange(argThat(path("/rules/r1")), eq(HttpMethod.GET), any(HttpEntity.class), eq(String.class)))
            .thenReturn(ResponseEntity.ok(RULE));
        RuleSetStep ruleSet = existing("{\"name\":\"" + NAME + "\",\"signature\":" + TERMS + "}", "{\"items\":[{\"id\":\"r1\"}]}");

        migrate(ruleSet, "Result = Score");

        assertDoesNotThrow(processing::verifyReusedRuleSets);
        verify(rest, never()).exchange(any(URI.class), eq(HttpMethod.PUT), any(HttpEntity.class), eq(RuleSet.class));
        verify(rest, never()).exchange(any(URI.class), eq(HttpMethod.POST), any(HttpEntity.class), eq(Rule.class));
    }

    @Test
    void stopsWithoutChangingARuleSetWithOtherTermNames() {
        // Customer case: RuleSets created before request variables lost their "Request" prefix
        RuleSetStep ruleSet = existing("{\"name\":\"" + NAME + "\",\"signature\":" + TERMS.replace("\"Score\"", "\"RequestScore\"") + "}",
            "{\"items\":[" + RULE.replace("Result = Score", "Result = RequestScore") + "]}");

        migrate(ruleSet, "Result = Score");

        IllegalStateException failure = assertThrows(IllegalStateException.class, processing::verifyReusedRuleSets);
        assertTrue(failure.getMessage().contains(NAME + " has no term Score"), failure.getMessage());
        verify(rest, never()).exchange(any(URI.class), eq(HttpMethod.PUT), any(HttpEntity.class), eq(RuleSet.class));
        verify(rest, never()).exchange(any(URI.class), eq(HttpMethod.POST), any(HttpEntity.class), eq(Rule.class));
    }

    @Test
    void writesAnEmptyRuleSetLeftByAFailedMigration() {
        // Customer case: "The ruleset contains no rules" after a migration stopped on a missing subdiagram
        RuleSetStep ruleSet = existing("{\"name\":\"" + NAME + "\",\"signature\":[]}", "{\"items\":[]}");

        migrate(ruleSet, "Result = Score");

        assertDoesNotThrow(processing::verifyReusedRuleSets);
        verify(rest).exchange(any(URI.class), eq(HttpMethod.PUT), any(HttpEntity.class), eq(RuleSet.class));
        verify(rest).exchange(any(URI.class), eq(HttpMethod.POST), any(HttpEntity.class), eq(Rule.class));
    }

    @Test
    void addsTheRuleToAMatchingRuleSetThatHasNone() {
        RuleSetStep ruleSet = existing("{\"name\":\"" + NAME + "\",\"signature\":" + TERMS + "}", "{\"items\":[]}");

        migrate(ruleSet, "Result = Score");

        assertDoesNotThrow(processing::verifyReusedRuleSets);
        verify(rest, never()).exchange(any(URI.class), eq(HttpMethod.PUT), any(HttpEntity.class), eq(RuleSet.class));
        verify(rest).exchange(any(URI.class), eq(HttpMethod.POST), any(HttpEntity.class), eq(Rule.class));
    }

    @Test
    void reportsADifferentActionAndRulesTheMigrationDoesNotProduce() {
        RuleSetStep changed = existing("{\"name\":\"" + NAME + "\",\"signature\":" + TERMS + "}", "{\"items\":[" + RULE + "]}");
        migrate(changed, "Result = Score * 2");
        IllegalStateException failure = assertThrows(IllegalStateException.class, processing::verifyReusedRuleSets);
        assertTrue(failure.getMessage().contains(NAME + " rule 1 differs"), failure.getMessage());

        storage.clearListsAndMaps();
        setUp();
        RuleSetStep extra = existing("{\"name\":\"" + NAME + "\",\"signature\":" + TERMS + "}",
            "{\"items\":[" + RULE + "," + RULE.replace("\"r1\"", "\"r2\"") + "]}");
        migrate(extra, "Result = Score");
        failure = assertThrows(IllegalStateException.class, processing::verifyReusedRuleSets);
        assertTrue(failure.getMessage().contains(NAME + " has 2 rules, this migration produces 1"), failure.getMessage());
    }

    private RuleSetStep existing(String ruleSetJson, String rulesJson) {
        CodeFile file = new CodeFile();
        file.setId("rs1");
        file.setName(NAME);
        file.setModifiedTimeStamp(OffsetDateTime.now());
        CodeFileCollection collection = new CodeFileCollection();
        collection.setCount(1L);
        collection.setItems(List.of(file));
        when(rest.exchange(any(URI.class), eq(HttpMethod.GET), any(HttpEntity.class), eq(CodeFileCollection.class)))
            .thenReturn(ResponseEntity.ok(collection));
        when(rest.exchange(argThat(path("/ruleSets/rs1")), eq(HttpMethod.GET), any(HttpEntity.class), eq(String.class)))
            .thenReturn(ResponseEntity.ok(ruleSetJson));
        when(rest.exchange(argThat(path("/ruleSets/rs1/rules")), eq(HttpMethod.GET), any(HttpEntity.class), eq(String.class)))
            .thenReturn(ResponseEntity.ok(rulesJson));
        processing.findOrAddRuleSet(NAME, "");
        return storage.getRuleSetStepMap().get(NAME).getRuleSet();
    }

    /** What a converter writes for the RuleSet: its signature, then its rule. */
    private void migrate(RuleSetStep ruleSetStep, String expression) {
        RuleSet ruleSet = new RuleSet();
        ruleSet.setName(NAME);
        ruleSet.setSignature(List.of(term("Score", "decimal", "input"), term("Result", "decimal", "inOut")));
        Action action = new Action();
        action.setType("complex");
        action.setExpression(expression);
        Rule rule = new Rule();
        rule.setName("generated-now");
        rule.setConditional("if");
        rule.setRuleFiredTrackingEnabled(false);
        rule.setActions(List.of(action));
        processing.callPutRuleSet(ruleSetStep, ruleSet);
        processing.addActionToRuleSet(ruleSetStep, rule);
    }

    private static Signature term(String name, String dataType, String direction) {
        Signature signature = new Signature();
        signature.setName(name);
        signature.setDataType(dataType);
        signature.setDirection(direction);
        return signature;
    }

    private static ArgumentMatcher<URI> path(String suffix) {
        return uri -> uri != null && uri.getPath().endsWith(suffix);
    }
}
