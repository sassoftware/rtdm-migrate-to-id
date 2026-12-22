package com.sas.rtdm2id.util.object.processing;

import com.sas.rtdm2id.dao.MapStorage;
import com.sas.rtdm2id.model.id.decision.Decision;
import com.sas.rtdm2id.model.id.decision.Mapping;
import com.sas.rtdm2id.model.id.decision.RuleSetStep;
import com.sas.rtdm2id.model.id.decision.SignatureTerm;
import com.sas.rtdm2id.model.id.decision.Step;
import com.sas.rtdm2id.model.id.rules.Action;
import com.sas.rtdm2id.model.id.rules.Rule;
import com.sas.rtdm2id.model.id.rules.RuleSet;
import com.sas.rtdm2id.model.id.rules.Signature;
import com.sas.rtdm2id.model.rtdm.CellNodeDataDO;
import com.sas.rtdm2id.util.tree.impl.TreeUtil;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.web.client.RestTemplate;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;

class CellNodeConverterTest {

    @Test
    void assignsTheCellsNameAndCodeToTheTermsReadersUse() {
        MapStorage storage = new MapStorage();
        CommonProcessing processing = spy(new CommonProcessing(mock(RestTemplate.class), storage, new TreeUtil()));
        doNothing().when(processing).callPutRuleSet(any(), any());
        doNothing().when(processing).addActionToRuleSet(any(), any());
        CellNodeDataDO cell = cell("Cell(212)'s", "CELL5285");
        Step ruleSetStep = registeredRuleSet(storage, processing.makeCellNodeRuleSetName(cell));
        Decision decision = new Decision();

        List<Step> steps = new CellNodeConverter(processing, storage)
            .createCellValueStep(cell, EnumSet.allOf(CellNodeConverter.CellValue.class), decision);

        assertEquals(List.of(ruleSetStep), steps);
        ArgumentCaptor<RuleSet> ruleSet = ArgumentCaptor.forClass(RuleSet.class);
        verify(processing).callPutRuleSet(any(), ruleSet.capture());
        assertEquals(List.of("CellName", "CellCode"), ruleSet.getValue().getSignature().stream().map(Signature::getName).toList());
        assertTrue(ruleSet.getValue().getSignature().stream().allMatch(term -> "output".equals(term.getDirection())
            && "string".equals(term.getDataType())));
        ArgumentCaptor<Rule> rule = ArgumentCaptor.forClass(Rule.class);
        verify(processing).addActionToRuleSet(any(), rule.capture());
        assertEquals(List.of("CellName = 'Cell(212)''s'", "CellCode = 'CELL5285'"),
            rule.getValue().getActions().stream().map(Action::getExpression).toList());
        assertEquals(List.of("CellName", "CellCode"),
            ruleSetStep.getMappings().stream().map(Mapping::getTargetDecisionTermName).toList());
        assertTrue(ruleSetStep.getMappings().stream().allMatch(mapping -> Mapping.DirectionEnum.OUTPUT.equals(mapping.getDirection())));
        assertTrue(decision.getSignature().stream().anyMatch(term -> "CellCode".equals(term.getName())
            && SignatureTerm.DataTypeEnum.STRING.equals(term.getDataType())));
    }

    @Test
    void leavesAReusedRuleSetAlone() {
        MapStorage storage = new MapStorage();
        CommonProcessing processing = spy(new CommonProcessing(mock(RestTemplate.class), storage, new TreeUtil()));
        CellNodeDataDO cell = cell("Cell", "CELL1");
        String name = processing.makeCellNodeRuleSetName(cell);
        registeredRuleSet(storage, name);
        storage.getRuleSetIsUpdated().put(name, true);
        storage.getRuleSetIsActionUpdated().put(name, true);

        List<Step> steps = new CellNodeConverter(processing, storage)
            .createCellValueStep(cell, EnumSet.of(CellNodeConverter.CellValue.NAME), new Decision());

        assertEquals(1, steps.size());
        verify(processing, never()).callPutRuleSet(any(), any());
        verify(processing, never()).addActionToRuleSet(any(), any());
    }

    @Test
    void addsNoStepWhenNothingReadsTheCell() {
        MapStorage storage = new MapStorage();
        CommonProcessing processing = new CommonProcessing(mock(RestTemplate.class), storage, new TreeUtil());

        assertTrue(new CellNodeConverter(processing, storage)
            .createCellValueStep(cell("Cell", "CELL1"), null, new Decision()).isEmpty());
    }

    private static CellNodeDataDO cell(String name, String code) {
        CellNodeDataDO cell = new CellNodeDataDO();
        cell.setNodeId("cellNode");
        cell.setNodeName(name);
        cell.setNodeCode(code);
        return cell;
    }

    private static Step registeredRuleSet(MapStorage storage, String name) {
        RuleSetStep ruleSet = new RuleSetStep();
        ruleSet.setName(name);
        Step step = new Step();
        step.setType(Step.TypeEnum.RULESET);
        step.setRuleSet(ruleSet);
        step.setMappings(new ArrayList<>());
        storage.getRuleSetStepMap().put(name, step);
        storage.getRuleSetIsUpdated().put(name, false);
        storage.getRuleSetIsActionUpdated().put(name, false);
        return step;
    }
}
