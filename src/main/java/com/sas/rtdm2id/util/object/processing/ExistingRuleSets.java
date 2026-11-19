package com.sas.rtdm2id.util.object.processing;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sas.rtdm2id.dao.MapStorage;
import com.sas.rtdm2id.dao.ReusedRuleSet;
import com.sas.rtdm2id.model.id.rules.Action;
import com.sas.rtdm2id.model.id.rules.Rule;
import com.sas.rtdm2id.model.id.rules.RuleSet;
import com.sas.rtdm2id.model.id.rules.Signature;
import com.sas.rtdm2id.util.ViyaApi;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.web.client.RestTemplate;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * RuleSets are found by name before they are created, so a migration can meet RuleSets that already exist: left by an
 * earlier migration of the same diagram (possibly by another version of this tool, or one that failed part-way), or
 * edited in ID since. An empty one is written like a new one. One with content is not changed: what the migration
 * would write is compared with it, and every difference is reported ({@link #differences}) so the migration can stop
 * before the Decision is created, instead of producing a Decision whose RuleSets do not match its mappings.
 */
final class ExistingRuleSets {
    private static final String PATH = "/businessRules/ruleSets/";
    private final RestTemplate restTemplate;
    private final MapStorage storage;
    // Viya representations carry links and other fields the models do not declare
    private final ObjectMapper mapper = new ObjectMapper().configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);

    ExistingRuleSets(RestTemplate restTemplate, MapStorage storage) {
        this.restTemplate = restTemplate;
        this.storage = storage;
    }

    /** Reads an existing RuleSet; one with content is checked from now on instead of written. */
    void load(String name, String id) {
        try {
            ResponseEntity<String> response = restTemplate.exchange(uri(PATH + id), HttpMethod.GET,
                ViyaApi.createGetDecisionCollectionOrGlobalVariableRevision(storage.getAccessToken()), String.class);
            require(response.getStatusCode().value() == 200 && response.getBody() != null, "RuleSet lookup failed");
            RuleSet existing = mapper.readValue(response.getBody(), RuleSet.class);
            List<Signature> signature = existing.getSignature() == null ? List.of() : existing.getSignature();
            List<Rule> rules = readRules(id);
            if (!signature.isEmpty() || !rules.isEmpty()) {
                storage.getReusedRuleSets().put(name, new ReusedRuleSet(signature, rules));
            }
        } catch (Exception exception) {
            // Never write over a RuleSet whose content is unknown
            storage.getReusedRuleSets().put(name, new ReusedRuleSet(List.of(), List.of()));
            storage.getRuleSetConflicts().putIfAbsent(name, "could not be read (" + exception.getMessage() + ")");
        }
    }

    boolean isReused(String name) {
        return storage.getReusedRuleSets().containsKey(name);
    }

    void checkSignature(String name, RuleSet wanted) {
        ReusedRuleSet existing = storage.getReusedRuleSets().get(name);
        existing.setSignatureChecked(true);
        List<Signature> terms = wanted.getSignature() == null ? List.of() : wanted.getSignature();
        if (existing.getSignature().size() != terms.size()) {
            conflict(name, "has " + existing.getSignature().size() + " signature terms, this migration declares "
                + terms.size());
            return;
        }
        for (Signature term : terms) {
            boolean found = existing.getSignature().stream().anyMatch(candidate -> term.getName().equalsIgnoreCase(candidate.getName())
                && Objects.equals(term.getDataType(), candidate.getDataType())
                && Objects.equals(term.getDirection(), candidate.getDirection()));
            if (!found) {
                conflict(name, "has no term " + term.getName() + " (" + term.getDataType() + ", " + term.getDirection() + ")");
                return;
            }
        }
    }

    /** @return true when the rule is to be posted: the reused RuleSet has a matching signature but no rules yet */
    boolean checkRule(String name, Rule wanted) {
        ReusedRuleSet existing = storage.getReusedRuleSets().get(name);
        if (storage.getRuleSetConflicts().containsKey(name)) {
            return false;
        }
        if (existing.getRules().isEmpty()) {
            return true;
        }
        int index = existing.getRulesChecked();
        existing.setRulesChecked(index + 1);
        if (index >= existing.getRules().size()) {
            conflict(name, "has " + existing.getRules().size() + " rules, this migration produces more");
        } else if (!sameRule(existing.getRules().get(index), wanted)) {
            conflict(name, "rule " + (index + 1) + " differs");
        }
        return false;
    }

    /** Differences found in this migration, including content a reused RuleSet has but the migration does not produce. */
    Map<String, String> differences() {
        storage.getReusedRuleSets().forEach((name, existing) -> {
            if (!existing.isSignatureChecked() && !existing.getSignature().isEmpty()) {
                conflict(name, "has " + existing.getSignature().size() + " signature terms, this migration declares none");
            } else if (existing.getRulesChecked() < existing.getRules().size()) {
                conflict(name, "has " + existing.getRules().size() + " rules, this migration produces "
                    + existing.getRulesChecked());
            }
        });
        return storage.getRuleSetConflicts();
    }

    private static boolean sameRule(Rule existing, Rule wanted) {
        // Rule names are generated per migration, so rules are compared by what they do. Fields Viya omits when they
        // hold their defaults are treated as those defaults.
        List<Action> existingActions = existing.getActions() == null ? List.of() : existing.getActions();
        List<Action> wantedActions = wanted.getActions() == null ? List.of() : wanted.getActions();
        if (!Objects.equals(Objects.requireNonNullElse(existing.getConditional(), "if"),
                    Objects.requireNonNullElse(wanted.getConditional(), "if"))
                || Boolean.TRUE.equals(existing.getRuleFiredTrackingEnabled()) != Boolean.TRUE.equals(wanted.getRuleFiredTrackingEnabled())
                || (existing.getConditions() != null && !existing.getConditions().isEmpty())
                || existingActions.size() != wantedActions.size()) {
            return false;
        }
        for (int index = 0; index < wantedActions.size(); index++) {
            Action have = existingActions.get(index);
            Action want = wantedActions.get(index);
            if (!(have.getType() == null || Objects.equals(have.getType(), want.getType()))
                    || !Objects.equals(trim(have.getExpression()), trim(want.getExpression()))) {
                return false;
            }
        }
        return true;
    }

    private List<Rule> readRules(String id) throws Exception {
        ResponseEntity<String> response = restTemplate.exchange(uri(PATH + id + "/rules?limit=10000"), HttpMethod.GET,
            ViyaApi.createGetByNameForCodeFiles(storage.getAccessToken()), String.class);
        require(response.getStatusCode().value() == 200 && response.getBody() != null, "RuleSet rule lookup failed");
        JsonNode items = mapper.readTree(response.getBody()).path("items");
        List<Rule> rules = new ArrayList<>();
        // Listed in execution order (viya-decisions-framework RuleRepository orders by ruleExecutionSeqNo)
        for (JsonNode item : items) {
            if (!item.has("actions")) {
                // Collection items may be summaries; read the full rule
                String ruleId = item.path("id").asText("");
                require(!ruleId.isEmpty(), "RuleSet rule has no ID");
                ResponseEntity<String> full = restTemplate.exchange(uri(PATH + id + "/rules/" + ruleId), HttpMethod.GET,
                    ViyaApi.createGetDecisionCollectionOrGlobalVariableRevision(storage.getAccessToken()), String.class);
                require(full.getStatusCode().value() == 200 && full.getBody() != null, "RuleSet rule lookup failed");
                item = mapper.readTree(full.getBody());
            }
            rules.add(mapper.treeToValue(item, Rule.class));
        }
        return rules;
    }

    private void conflict(String name, String difference) {
        storage.getRuleSetConflicts().putIfAbsent(name, difference);
    }

    private static String trim(String value) {
        return value == null ? null : value.trim();
    }

    private URI uri(String path) throws Exception {
        return ViyaApi.createUri(storage.getBaseIp(), path, storage.getProtocol());
    }

    private static void require(boolean valid, String message) {
        if (!valid) {
            throw new IllegalStateException(message);
        }
    }
}
