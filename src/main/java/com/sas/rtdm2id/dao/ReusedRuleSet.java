package com.sas.rtdm2id.dao;

import com.sas.rtdm2id.model.id.rules.Rule;
import com.sas.rtdm2id.model.id.rules.Signature;
import lombok.Getter;
import lombok.Setter;

import java.util.List;

/**
 * An existing RuleSet a migration reuses, as read from Viya. Its content is checked against what the migration
 * produces instead of being written (see CommonProcessing.callPutRuleSet / addActionToRuleSet).
 */
@Getter
@Setter
public class ReusedRuleSet {
    private final List<Signature> signature;
    private final List<Rule> rules;
    private boolean signatureChecked;
    private int rulesChecked;

    public ReusedRuleSet(List<Signature> signature, List<Rule> rules) {
        this.signature = signature;
        this.rules = rules;
    }
}
