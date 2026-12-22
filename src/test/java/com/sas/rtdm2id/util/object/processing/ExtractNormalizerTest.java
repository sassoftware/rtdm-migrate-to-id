package com.sas.rtdm2id.util.object.processing;

import com.sas.rtdm2id.dao.MapStorage;
import com.sas.rtdm2id.model.id.decision.Decision;
import com.sas.rtdm2id.model.id.decision.Mapping;
import com.sas.rtdm2id.model.id.decision.Step;
import com.sas.rtdm2id.model.id.rules.Rule;
import com.sas.rtdm2id.model.id.rules.RuleSet;
import com.sas.rtdm2id.model.rtdm.Batch;
import com.sas.rtdm2id.model.rtdm.ProcessNodeDataDO;
import com.sas.rtdm2id.model.rtdm.ReplyNodeDataDO;
import com.sas.rtdm2id.model.rtdm.StartNodeDataDO;
import com.sas.rtdm2id.model.rtdm.ValueTypeVarInfoDO;
import com.sas.rtdm2id.model.rtdm.extension.VarRef;
import com.sas.rtdm2id.util.tree.impl.TreeUtil;
import jakarta.xml.bind.JAXBContext;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestTemplate;

import java.io.StringReader;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;

class ExtractNormalizerTest {

    private static Batch parse(String xml) throws Exception {
        return (Batch) JAXBContext.newInstance(Batch.class).createUnmarshaller().unmarshal(new StringReader(xml));
    }

    private static final String IDENTIFIER_LINKED_INPUTS = """
        <Batch><LogicalUnit>
          <StartNodeDataDO><NodeId>start</NodeId><Event><RequestVars>
            <IBVariableDO><Name>Ratio</Name><PhysicalName>Ratio</PhysicalName><TypeDescription>double</TypeDescription>
              <Identifier><Id>Ratio</Id><Name>Ratio</Name><TypeDescription>double</TypeDescription></Identifier>
            </IBVariableDO>
          </RequestVars></Event></StartNodeDataDO>
          <ProcessNodeDataDO><NodeId>p1</NodeId><NodeName>Score</NodeName><Process><Name>Model</Name><InputVariableList>
            <IBVariableDO><Name>Ratio</Name><TypeDescription>double</TypeDescription>
              <Identifier><Id>Ratio</Id><Name>Ratio</Name><TypeDescription>double</TypeDescription></Identifier>
            </IBVariableDO>
            <IBVariableDO><Name>Limit</Name><TypeDescription>double</TypeDescription>
              <Identifier><Id>Limit</Id><Name>Limit</Name><TypeDescription>double</TypeDescription></Identifier>
              <Value><DoubleValue>5</DoubleValue></Value>
            </IBVariableDO>
            <IBVariableDO><Name>Unlinked</Name><TypeDescription>double</TypeDescription></IBVariableDO>
          </InputVariableList></Process></ProcessNodeDataDO>
          <SubDiagramNodeDataDO><NodeId>s1</NodeId><NodeName>Child</NodeName><CampaignId>c1</CampaignId>
            <SubdiagramEvent><RequestVars>
              <IBVariableDO><Name>Segment</Name><TypeDescription>string</TypeDescription>
                <Identifier><Id>Segment</Id><Name>Segment</Name><TypeDescription>string</TypeDescription></Identifier>
              </IBVariableDO>
            </RequestVars></SubdiagramEvent>
          </SubDiagramNodeDataDO>
        </LogicalUnit></Batch>
        """;

    @Test
    void unsetInputLinkedToAnIdentifierReadsTheIdentifier() throws Exception {
        // RTDM fills an input that has no value but an identifier from that identifier at run time; here the
        // identifier holds the Start request variable, so the code file must read the request value, not missing
        Batch batch = parse(IDENTIFIER_LINKED_INPUTS);

        assertEquals(2, ExtractNormalizer.linkUnsetInputsToIdentifiers(batch));

        ProcessNodeDataDO.Process process = batch.getLogicalUnit().getProcessNodeDataDOs().get(0).getProcess();
        List<ProcessNodeDataDO.Process.InputVariableList.IBVariableDO> inputs = process.getInputVariableList().getIbVariableDOs();
        ValueTypeVarInfoDO reference = inputs.get(0).getValue().getValueTypeVarInfoDO();
        assertEquals("identifiers.Ratio", reference.getVarInfoId());
        assertEquals("Identifier", reference.getVarInfoSource());
        assertEquals("double", reference.getType());
        // A value set in the designer wins, and an input without an identifier stays unset
        assertEquals("5", inputs.get(1).getValue().getDoubleValue());
        assertNull(inputs.get(1).getValue().getValueTypeVarInfoDO());
        assertNull(inputs.get(2).getValue());
        assertEquals("identifiers.Segment", batch.getLogicalUnit().getSubDiagramNodeDataDOs().get(0)
            .getSubdiagramEvent().getRequestVars().getIbVariableDOs().get(0).getValue().getValueTypeVarInfoDO().getVarInfoId());

        // The code file step reads the request term itself; nothing is copied to a node-private term
        CommonProcessing processing = new CommonProcessing(mock(RestTemplate.class), new MapStorage(), new TreeUtil());
        processing.registerNodeOutputs(batch);
        assertTrue(CommonProcessing.readsVariable(inputs.get(0)));
        assertFalse(CommonProcessing.isAssignedInInputValues(process, inputs.get(0)));
        assertEquals("Ratio", processing.resolveReference(reference.getVarInfoId()));

        // Idempotent
        assertEquals(0, ExtractNormalizer.linkUnsetInputsToIdentifiers(batch));
    }

    private static final String IDENTIFIER_LINKED_REPLY = """
        <Batch><LogicalUnit>
          <ProcessNodeDataDO><NodeId>p1</NodeId><NodeName>Score</NodeName><Process><Name>Model</Name><OutputVariableList>
            <IBVariableDO><Name>RISK_SCORE</Name><TypeDescription>double</TypeDescription>
              <Identifier><Id>RISK_SCORE</Id><Name>RISK_SCORE</Name><TypeDescription>double</TypeDescription></Identifier>
            </IBVariableDO>
          </OutputVariableList></Process></ProcessNodeDataDO>
          <ReplyNodeDataDO><NodeId>reply</NodeId><NodeName>Reply</NodeName><EventReply><ReplyVars>
            <IBVariableDO><Name>RISK_SCORE</Name><PhysicalName>RISK_SCORE</PhysicalName><TypeDescription>double</TypeDescription>
              <Identifier><Id>RISK_SCORE</Id><Name>RISK_SCORE</Name><TypeDescription>double</TypeDescription></Identifier>
            </IBVariableDO>
            <IBVariableDO><Name>NOTE</Name><PhysicalName>NOTE</PhysicalName><TypeDescription>string</TypeDescription></IBVariableDO>
          </ReplyVars></EventReply></ReplyNodeDataDO>
        </LogicalUnit></Batch>
        """;

    @Test
    void unsetReplyVariableLinkedToAnIdentifierReturnsTheIdentifier() throws Exception {
        // RTDM returns the identifier's value for a reply variable with no value but an identifier (here the model
        // output linked to it); the Reply RuleSet assigned missing instead, so the Decision returned no score
        Batch batch = parse(IDENTIFIER_LINKED_REPLY);

        assertEquals(1, ExtractNormalizer.linkUnsetInputsToIdentifiers(batch));

        List<ReplyNodeDataDO.EventReply.ReplyVars.IBVariableDO> replyVars = batch.getLogicalUnit().getReplyNodeDataDOs()
            .get(0).getEventReply().getReplyVars().getIbVariableDOs();
        assertEquals("identifiers.RISK_SCORE", replyVars.get(0).getValue().getValueTypeVarInfoDO().getVarInfoId());
        assertNull(replyVars.get(1).getValue());

        CommonProcessing processing = spy(new CommonProcessing(mock(RestTemplate.class), new MapStorage(), new TreeUtil()));
        doReturn(false).when(processing).checkForGlobalVariable(any(VarRef.class), any(), any(), any(), eq(true));
        processing.registerNodeOutputs(batch);
        Step step = new Step();
        RuleSet ruleSet = new RuleSet();
        Rule rule = new Rule();
        processing.processVariableToCreateRuleSet(step, new Decision(), ruleSet, rule, replyVars);

        // The reply term is assigned from the term the model output is written to
        String identifierTerm = processing.sanitizeVariableName(processing.resolveReference("identifiers.RISK_SCORE"));
        assertEquals("IdentifierRISK_SCORE", identifierTerm);
        assertTrue(step.getMappings().stream().anyMatch(mapping -> Mapping.DirectionEnum.INPUT.equals(mapping.getDirection())
            && identifierTerm.equals(mapping.getTargetDecisionTermName())), String.valueOf(step.getMappings()));
        assertTrue(rule.getActions().stream().anyMatch(action -> action.getExpression().contains(identifierTerm)),
            String.valueOf(rule.getActions()));

        // Idempotent
        assertEquals(0, ExtractNormalizer.linkUnsetInputsToIdentifiers(batch));
    }

    private static final String DISPLAY_AND_EXTERNAL_NAMES = """
        <Batch><LogicalUnit>
          <FlowDO><CalculatedDataItemList>
            <CalculatedItemDO><Name>Doubled</Name><Expression>&lt;&lt;events.Customer Id&gt;&gt; * 2 + &lt;&lt;events.Other&gt;&gt;</Expression></CalculatedItemDO>
          </CalculatedDataItemList></FlowDO>
          <StartNodeDataDO><NodeId>start</NodeId><Event>
            <RequestVars>
              <IBVariableDO><Name>Customer Id</Name><PhysicalName>CUSTOMER_ID</PhysicalName><TypeDescription>string</TypeDescription></IBVariableDO>
              <IBVariableDO><Name>Other</Name><PhysicalName>Other</PhysicalName><TypeDescription>string</TypeDescription></IBVariableDO>
              <IBVariableDO><Name>Total Amount</Name><PhysicalName>TOTAL</PhysicalName><TypeDescription>double</TypeDescription></IBVariableDO>
              <IBVariableDO><Name>TOTAL</Name><PhysicalName>TOTAL</PhysicalName><TypeDescription>double</TypeDescription></IBVariableDO>
            </RequestVars>
            <ReplyVars>
              <IBVariableDO><Name>Customer Id</Name><PhysicalName>CUSTOMER_ID</PhysicalName><TypeDescription>string</TypeDescription></IBVariableDO>
              <IBVariableDO><Name>Score Band</Name><PhysicalName>SCORE_BAND</PhysicalName><TypeDescription>string</TypeDescription></IBVariableDO>
            </ReplyVars>
          </Event></StartNodeDataDO>
          <ReplyNodeDataDO><NodeId>reply</NodeId><EventReply><ReplyVars>
            <IBVariableDO><Name>Score Band</Name><PhysicalName>SCORE_BAND</PhysicalName><TypeDescription>string</TypeDescription>
              <Value><ValueTypeVarInfoDO><VarInfoId>events.Customer Id</VarInfoId><VarInfoName>Customer Id</VarInfoName></ValueTypeVarInfoDO></Value>
            </IBVariableDO>
          </ReplyVars></EventReply></ReplyNodeDataDO>
          <ProcessNodeDataDO><NodeId>p1</NodeId><NodeName>Lookup</NodeName><Process><Name>Read</Name><InputVariableList>
            <IBVariableDO><Name>Customer Id</Name><TypeDescription>string</TypeDescription>
              <Value><ValueTypeVarInfoDO><VarInfoId>events.Customer Id</VarInfoId><VarInfoName>Customer Id</VarInfoName>
                <VarInfoSource>Event</VarInfoSource><VarInfoSourceName>Customer Event</VarInfoSourceName></ValueTypeVarInfoDO></Value>
            </IBVariableDO>
          </InputVariableList></Process></ProcessNodeDataDO>
        </LogicalUnit></Batch>
        """;

    @Test
    void requestAndReplyVariablesUseTheirExternalNames() throws Exception {
        // Callers and batch simulation tables use the physical name; the designer shows the display name
        Batch batch = parse(DISPLAY_AND_EXTERNAL_NAMES);

        Map<String, String> renames = ExtractNormalizer.useExternalNamesForInterfaceVariables(batch);

        // "Total Amount" would collide with the variable TOTAL, so it keeps its name
        assertEquals(Map.of("Customer Id", "CUSTOMER_ID", "Score Band", "SCORE_BAND"), renames);
        StartNodeDataDO.Event event = batch.getLogicalUnit().getStartNodeDataDO().getEvent();
        assertEquals(List.of("CUSTOMER_ID", "Other", "Total Amount", "TOTAL"),
            event.getRequestVars().getIbVariableDOs().stream().map(StartNodeDataDO.Event.RequestVars.IBVariableDO::getName).toList());
        assertEquals(List.of("CUSTOMER_ID", "SCORE_BAND"),
            event.getReplyVars().getIbVariableDOs().stream().map(StartNodeDataDO.Event.ReplyVars.IBVariableDO::getName).toList());

        ReplyNodeDataDO.EventReply.ReplyVars.IBVariableDO reply = batch.getLogicalUnit().getReplyNodeDataDOs().get(0)
            .getEventReply().getReplyVars().getIbVariableDOs().get(0);
        assertEquals("SCORE_BAND", reply.getName());
        assertEquals("events.CUSTOMER_ID", reply.getValue().getValueTypeVarInfoDO().getVarInfoId());

        ProcessNodeDataDO.Process.InputVariableList.IBVariableDO input = batch.getLogicalUnit().getProcessNodeDataDOs().get(0)
            .getProcess().getInputVariableList().getIbVariableDOs().get(0);
        // The process's own parameter keeps its name; only the reference to the request variable changes
        assertEquals("Customer Id", input.getName());
        ValueTypeVarInfoDO reference = input.getValue().getValueTypeVarInfoDO();
        assertEquals("events.CUSTOMER_ID", reference.getVarInfoId());
        assertEquals("CUSTOMER_ID", reference.getVarName());
        assertEquals("Customer Event", reference.getVarInfoSourceName());

        assertEquals("<<events.CUSTOMER_ID>> * 2 + <<events.Other>>", batch.getLogicalUnit().getFlowDO()
            .getCalculatedDataItemList().getCalculatedItemDOs().get(0).getExpression());

        // Idempotent
        assertEquals(Map.of(), ExtractNormalizer.useExternalNamesForInterfaceVariables(batch));
    }

    @Test
    void toleratesAnExtractWithoutStartNodeOrVariables() throws Exception {
        Batch batch = parse("<Batch><LogicalUnit></LogicalUnit></Batch>");

        ExtractNormalizer.normalize(batch);
        ExtractNormalizer.normalize(null);

        assertNull(batch.getLogicalUnit().getStartNodeDataDO());
    }
}
