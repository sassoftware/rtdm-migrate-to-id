/*
Copyright © 2023, SAS Institute Inc., Cary, NC, USA.  All Rights Reserved.
SPDX-License-Identifier: Apache-2.0
*/
package com.sas.rtdm2id.util.object.processing;

import com.sas.rtdm2id.dao.MapStorage;
import com.sas.rtdm2id.mapper.IBVariableDOMapperImpl;
import com.sas.rtdm2id.mapper.VarRefMapper;
import com.sas.rtdm2id.model.id.decision.*;
import com.sas.rtdm2id.model.id.rules.Action;
import com.sas.rtdm2id.model.id.rules.Rule;
import com.sas.rtdm2id.model.id.rules.RuleSet;
import com.sas.rtdm2id.model.id.rules.Signature;
import com.sas.rtdm2id.model.rtdm.Batch;
import com.sas.rtdm2id.model.rtdm.ProcessNodeDataDO;
import com.sas.rtdm2id.model.rtdm.ValueTypeVarInfoDO;
import com.sas.rtdm2id.model.rtdm.extension.SubDiagramNodeDataDO;
import com.sas.rtdm2id.model.rtdm.extension.SubdiagramEvent;
import com.sas.rtdm2id.model.rtdm.extension.VarRef;
import com.sas.rtdm2id.util.ViyaApi;
import com.sas.rtdm2id.util.model.IBVariableDO;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestTemplate;

import java.net.URISyntaxException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedList;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static com.sas.rtdm2id.util.model.RTDM2IDConstants.NONE_DIRECTION;
import static com.sas.rtdm2id.util.model.RTDM2IDConstants.INPUT_DIRECTION;
import static com.sas.rtdm2id.util.model.RTDM2IDConstants.OUTPUT_DIRECTION;
import static com.sas.rtdm2id.util.model.RTDM2IDConstants.IN_OUT_DIRECTION;
import static com.sas.rtdm2id.util.model.RTDM2IDConstants.SOURCE_GLOBAL;

@Component
public class SubDiagramNodeConverter {
    private static final Logger log = LoggerFactory.getLogger(SubDiagramNodeConverter.class);

    private final CommonProcessing commonProcessing;
    private final RestTemplate restTemplate;
    private final MapStorage mapStorage;

    public SubDiagramNodeConverter(CommonProcessing commonProcessing, RestTemplate restTemplate, MapStorage mapStorage) {
        this.commonProcessing = commonProcessing;
        this.restTemplate = restTemplate;
        this.mapStorage = mapStorage;
    }

    public void getSubdiagrams(Batch batch) {
        // Resolve each subdiagram independently so one failure does not silently skip the remaining subdiagrams.
        // A subdiagram step without a resolved Decision reference cannot run in ID, so any failure is reported
        // (naming the subdiagram it belongs to) and fails the migration.
        List<String> failures = new ArrayList<>();
        for (SubDiagramNodeDataDO subDiagramNodeDataDO : batch.getLogicalUnit().getSubDiagramNodeDataDOs()) {
            try {
                resolveSubdiagram(subDiagramNodeDataDO);
            } catch (Exception exception) {
                log.error("Could not resolve subdiagram {}", describe(subDiagramNodeDataDO), exception);
                failures.add(describe(subDiagramNodeDataDO) + ": " + exception.getMessage());
            }
        }
        if (!failures.isEmpty()) {
            throw new IllegalStateException("Could not resolve the migrated Decision for subdiagram(s): "
                    + String.join("; ", failures));
        }
    }

    private void resolveSubdiagram(SubDiagramNodeDataDO subDiagramNodeDataDO) throws URISyntaxException {
        String campaignId = subDiagramNodeDataDO.getCampaignId();
        DecisionCollection decisionCollection
                = getDecisionCollection(mapStorage.getBaseIp(), campaignId, mapStorage.getAccessToken(), mapStorage.getProtocol());
        Decision2 decisionCodeFile = firstItem(decisionCollection);
        if (decisionCodeFile == null) {
            throw new IllegalStateException("no Decision found with description " + campaignId);
        }
        DecisionCollection decisionCollectionRevision
                = getDecisionCollectionRevision(mapStorage.getBaseIp(), decisionCodeFile.getId(), mapStorage.getAccessToken(), campaignId, mapStorage.getProtocol());
        Decision2 decisionCodeFileRevision = firstItem(decisionCollectionRevision);
        if (decisionCodeFileRevision == null) {
            throw new IllegalStateException("no revision found for Decision " + decisionCodeFile.getName()
                    + " (" + decisionCodeFile.getId() + ")");
        }
        CustomObjectStep codeStep = new CustomObjectStep();
        codeStep.setUri("/decisions/flows/" + decisionCodeFile.getId() + "/revisions/" + decisionCodeFileRevision.getId());
        codeStep.setName(decisionCodeFile.getName());
        codeStep.setType("decision");
        mapStorage.getCustomObjectStepHashMap().put(subDiagramNodeDataDO.getObjid(), codeStep);
    }

    private static Decision2 firstItem(DecisionCollection decisionCollection) {
        if (decisionCollection == null || decisionCollection.getItems() == null || decisionCollection.getItems().isEmpty()) {
            return null;
        }
        return decisionCollection.getItems().get(0);
    }

    private static String describe(SubDiagramNodeDataDO subDiagramNodeDataDO) {
        return "'" + subDiagramNodeDataDO.getNodeName() + "' (campaign " + subDiagramNodeDataDO.getCampaignId() + ")";
    }

    private DecisionCollection getDecisionCollection(String baseIp, String id, String accessToken, String protocol) throws URISyntaxException {
        ResponseEntity<DecisionCollection> getResponse = restTemplate.exchange(
                ViyaApi.createUriWithParams(baseIp, "/decisions/flows", "description", id, protocol)
                , HttpMethod.GET,
                ViyaApi.createGetDecisionCollectionOrGlobalVariableRevision(accessToken), DecisionCollection.class);
        if (getResponse.getStatusCode().value() == 200) {
            return getResponse.getBody();
        }
        return null;
    }

    private DecisionCollection getDecisionCollectionRevision(String baseIp, String id, String accessToken, String campaignId, String protocol) throws URISyntaxException {
        ResponseEntity<DecisionCollection> getResponse = restTemplate.exchange(
                ViyaApi.createUriWithParams(baseIp, "/decisions/flows/" + id + "/revisions"
                        , "description", campaignId, protocol)
                , HttpMethod.GET,
                ViyaApi.createGetDecisionCollectionOrGlobalVariableRevision(accessToken), DecisionCollection.class);
        if (getResponse.getStatusCode().value() == 200) {
            return getResponse.getBody();
        }
        return null;
    }

    public List<Step> createSubDiagram(SubDiagramNodeDataDO subDiagramNodeDataDO, Decision decision) {
        // Only the Decision signature side effects of this method are used by the Converter; the returned steps are
        // replaced by addCustomObjectStep. The step is therefore added without commonProcessing.addStep, which would
        // otherwise claim this node's cross-branch link label for a step that never reaches the Decision.
        List<Step> stepList = new ArrayList<>();
        Step step = new Step();
        step.setType(Step.TypeEnum.CUSTOM_OBJECT);
        step.setCustomObject(mapStorage.getCustomObjectStepHashMap().get(subDiagramNodeDataDO.getObjid()));

        IBVariableDOMapperImpl mapper = new IBVariableDOMapperImpl();

        for (ProcessNodeDataDO.Process.InputVariableList.IBVariableDO ibVariableDO : requestVars(subDiagramNodeDataDO)) {
            IBVariableDO ibVariableDOInner = mapper.ibVariableDoGet(ibVariableDO);

            if (ibVariableDOInner.getValue()!=null) {
                ValueTypeVarInfoDO valueTypeVarInfoDO = ibVariableDOInner.getValue().getValueTypeVarInfoDO();
                final String varInfoSource = valueTypeVarInfoDO != null ? valueTypeVarInfoDO.getVarInfoSource() : "";
                if (SOURCE_GLOBAL.equals(varInfoSource)) {
                    commonProcessing.addGlobalVariableMappingForSubDecision(ibVariableDOInner, INPUT_DIRECTION, step, decision);
                } else {
                    commonProcessing.addMapping(ibVariableDOInner, INPUT_DIRECTION, step, false, decision);
                }
                commonProcessing.addNewSignatureItem(ibVariableDOInner, "none", decision, null);
            }
        }
        for (ProcessNodeDataDO.Process.OutputVariableList.IBVariableDO ibVariableDO : replyVars(subDiagramNodeDataDO)) {
            IBVariableDO ibVariableDOInner = mapper.ibVariableDoGet(ibVariableDO);
            commonProcessing.addMapping(ibVariableDOInner, OUTPUT_DIRECTION, step, false, decision);
            commonProcessing.addNewSignatureItem(ibVariableDOInner, "none", decision, null);
        }
        stepList.add(step);
        return stepList;
    }

    public List<Step> addCustomObjectStep(SubDiagramNodeDataDO subDiagramNodeDataDO, Decision decision, Short objId, String nodeName) {
        List<Step> stepList = new LinkedList<>();
        Step step = new Step();
        step.setType(Step.TypeEnum.CUSTOM_OBJECT);
        Step inputValuesStep = mapStorage.getRuleSetStepMap().get(nodeName + "_input_values");
        if (inputValuesStep!=null) {
            // Unsupported nodes are converted into DS2 code files but we don't create a ruleset node to
            // represent the custom node inputs so inputValuesStep is null in this scenario
            commonProcessing.addStep(stepList, inputValuesStep, subDiagramNodeDataDO.getNodeId());
        }

        SubdiagramEvent subdiagramEvent = subDiagramNodeDataDO.getSubdiagramEvent();
        if (subdiagramEvent != null && subdiagramEvent.getRequestVars()!=null) {
            processCustomObjectInputMapping(subDiagramNodeDataDO, decision, stepList, step);
            useChildRequestTermNames(subDiagramNodeDataDO, step);
            if (inputValuesStep != null) {
                updateRuleSet(subdiagramEvent.getRequestVars(), inputValuesStep, decision);
            }
        }

        // Map the sub-decision's reply variables back to the Decision on the step that is actually kept, under the name
        // later nodes read them by: the linked identifier, or the RTDM output id "<NodeName>.<var>". The child declares
        // them under their external names (see childTermSource).
        for (ProcessNodeDataDO.Process.OutputVariableList.IBVariableDO ibVariableDO : replyVars(subDiagramNodeDataDO)) {
            commonProcessing.addProducedOutput(CommonProcessing.nodeOutputId(subDiagramNodeDataDO.getNodeName(), null, ibVariableDO.getName()),
                    childTermSource(ibVariableDO.getName(), ibVariableDO.getPhysicalName()), ibVariableDO.getTypeDescription(),
                    step, decision);
        }

        step.setCustomObject(mapStorage.getCustomObjectStepHashMap().get(objId));
        commonProcessing.addStep(stepList, step, subDiagramNodeDataDO.getNodeId());
        return stepList;
    }

    public void updateRuleSet(ProcessNodeDataDO.Process.InputVariableList inputVariableList, Step step, Decision decision) {
        if (inputVariableList == null || step == null || step.getRuleSet() == null) {
            return;
        }
        List<ProcessNodeDataDO.Process.InputVariableList.IBVariableDO> ibVariableDOs = inputVariableList.getIbVariableDOs();
        if (ibVariableDOs == null || ibVariableDOs.isEmpty()) {
            return;
        }

        RuleSet ruleSet = new RuleSet();
        Rule rule = new Rule();

        RuleSetStep ruleSetForUpdate = step.getRuleSet();
        List<Signature> signatureList = new ArrayList<>();
        List<Action> actionList = new ArrayList<>();

        IBVariableDOMapperImpl mapper = new IBVariableDOMapperImpl();
        Set<String> assignedTerms = commonProcessing.assignedRuleSetTerms(ibVariableDOs.stream()
            .map(ProcessNodeDataDO.Process.InputVariableList.IBVariableDO::getName).toList());

        for (ProcessNodeDataDO.Process.InputVariableList.IBVariableDO ibVariableDO : ibVariableDOs) {
            Signature signature = new Signature();
            signature.setDataType(commonProcessing.getDatatypeOfVar(ibVariableDO.getTypeDescription()).getValue());

            signature.setName(commonProcessing.sanitizeAndReduceVariableName(ibVariableDO.getName()));
            signature.setDirection(IN_OUT_DIRECTION);
            if (!signatureList.contains(signature)) {
                signatureList.add(signature);
            }

            commonProcessing.addAction(mapper.ibVariableDoGet(ibVariableDO), actionList, signatureList, step, decision,
                assignedTerms);
        }
        ruleSet.setName(ruleSetForUpdate.getName());
        ruleSet.setSignature(signatureList);

        rule.setName(UUID.randomUUID().toString());
        rule.setConditional("if");
        rule.setRuleFiredTrackingEnabled(false);
        rule.setActions(actionList);

        // Like the Reply node: the signature must be in place before the rule that references it is posted, and an
        // existing (reused) RuleSet is neither re-signed nor given a duplicate rule.
        if (!Boolean.TRUE.equals(mapStorage.getRuleSetIsUpdated().get(ruleSetForUpdate.getName()))) {
            commonProcessing.callPutRuleSet(ruleSetForUpdate, ruleSet);
        }
        if (!Boolean.TRUE.equals(mapStorage.getRuleSetIsActionUpdated().get(ruleSetForUpdate.getName()))) {
            commonProcessing.addActionToRuleSet(ruleSetForUpdate, rule);
        }
    }

    private void processCustomObjectInputMapping(SubDiagramNodeDataDO subDiagramNodeDataDO, Decision decision, List<Step> stepList, Step step) {
        IBVariableDOMapperImpl mapper = new IBVariableDOMapperImpl();

        for (ProcessNodeDataDO.Process.InputVariableList.IBVariableDO ibVariableDO : requestVars(subDiagramNodeDataDO)) {
            IBVariableDO ibVariableDOMapped = mapper.ibVariableDoGet(ibVariableDO);
            String varOriginalName = ibVariableDOMapped.getName();
            if (ibVariableDOMapped.getValue() != null) {
                ValueTypeVarInfoDO valueTypeVarInfoDO = ibVariableDOMapped.getValue().getValueTypeVarInfoDO();
                String varName = ibVariableDO.getName();
                final String varInfo = valueTypeVarInfoDO != null ? valueTypeVarInfoDO.getVarInfoId() : "";
                if (!commonProcessing.checkForCalcVariable(varInfo,ibVariableDOMapped.getTypeDescription(), stepList, step, varOriginalName, subDiagramNodeDataDO.getNodeId())) {
                    final String varInfoSource = valueTypeVarInfoDO != null ? valueTypeVarInfoDO.getVarInfoSource() : "";
                    if (SOURCE_GLOBAL.equals(varInfoSource)) {
                        commonProcessing.addGlobalVariableMappingForSubDecision(ibVariableDOMapped, INPUT_DIRECTION, step, decision);
                    } else {
                        commonProcessing.addMapping(ibVariableDOMapped, INPUT_DIRECTION, step, false, decision);
                    }
                    // The input's own name is declared as before, except where it is a request variable's term (request
                    // variables have no source prefix): declaring it again would turn that request input into in/out
                    if (valueTypeVarInfoDO == null || !commonProcessing.isRequestTerm(
                            commonProcessing.sanitizeVariableName(commonProcessing.changeVariableNameToFormat(varOriginalName)))) {
                        commonProcessing.addNewSignatureItem(ibVariableDOMapped, "none", decision, null);
                    }
                }
                if (valueTypeVarInfoDO != null) {
                    VarRef varRef = VarRefMapper.VAR_REF_MAPPER.varRefGet(valueTypeVarInfoDO);
                    commonProcessing.checkForAdditionalVariables(varName, varRef, "none", decision);
                }
            } else {
                // An unset request variable is still declared (and assigned missing) by the _input_values RuleSet, so
                // it needs its Decision term and mapping like a set one; otherwise ID rejects the RuleSet's mapping
                String term = commonProcessing.sanitizeVariableName(commonProcessing.changeVariableNameToFormat(varOriginalName));
                if (commonProcessing.isRequestTerm(term)) {
                    // Request variables have no source prefix: reading the term of this name would pass the caller's
                    // request value instead of missing (and declaring it would make that request input in/out)
                    addUnsetInputMapping(ibVariableDOMapped, commonProcessing.nodePrivateTerm(
                        commonProcessing.makeSubdiagramNodeRuleSetName(subDiagramNodeDataDO), varOriginalName), step, decision);
                } else {
                    commonProcessing.addMapping(ibVariableDOMapped, INPUT_DIRECTION, step, false, decision);
                    commonProcessing.addNewSignatureItem(ibVariableDOMapped, "none", decision, null);
                }
            }
        }
    }

    private void addUnsetInputMapping(IBVariableDO input, String unsetTerm, Step step, Decision decision) {
        Mapping mapping = new Mapping();
        mapping.setDirection(Mapping.DirectionEnum.INPUT);
        mapping.setStepTermName(commonProcessing.sanitizeAndReduceVariableName(input.getName()));
        mapping.setTargetDecisionTermName(unsetTerm);
        commonProcessing.checkMappingForDuplicate(mapping, step);
        SignatureTerm signatureTerm = new SignatureTerm();
        signatureTerm.setName(unsetTerm);
        signatureTerm.setDataType(commonProcessing.getDatatypeOfVar(input.getTypeDescription()));
        if (SignatureTerm.DataTypeEnum.DATAGRID.equals(signatureTerm.getDataType())) {
            signatureTerm.setDataGridExtension(new ArrayList<>());
        }
        commonProcessing.checkSignatureTermForDuplicate(NONE_DIRECTION, decision, signatureTerm);
    }

    /**
     * The migrated sub-decision declares its Start request variables under their own names (see
     * Converter.createDecision and CommonProcessing.requestTermName), so the step's input mappings must use those names
     * as their step terms; mappings to terms the child does not declare are rejected by ID.
     */
    private void useChildRequestTermNames(SubDiagramNodeDataDO subDiagramNodeDataDO, Step step) {
        if (step.getMappings() == null) {
            return;
        }
        for (ProcessNodeDataDO.Process.InputVariableList.IBVariableDO requestVar : requestVars(subDiagramNodeDataDO)) {
            String name = requestVar.getName() != null && !requestVar.getName().isEmpty()
                ? requestVar.getName() : requestVar.getPhysicalName();
            if (name == null) {
                continue;
            }
            Set<String> localNames = new HashSet<>(List.of(commonProcessing.sanitizeAndReduceVariableName(name),
                commonProcessing.sanitizeVariableName(name)));
            String childTerm = commonProcessing.requestTermName(childTermSource(name, requestVar.getPhysicalName()));
            for (Mapping mapping : step.getMappings()) {
                if (Mapping.DirectionEnum.INPUT.equals(mapping.getDirection())
                        && localNames.contains(mapping.getStepTermName())) {
                    mapping.setStepTermName(childTerm);
                }
            }
        }
    }

    /**
     * The name the child Decision declares one of its request/reply variables under: the external (physical) name,
     * which the child's own migration gives its Start variables (ExtractNormalizer), else the display name. The parent's
     * copy of the child's interface carries the same physical names as the child's Start node.
     */
    static String childTermSource(String name, String physicalName) {
        return physicalName != null && !physicalName.isBlank() ? physicalName : name;
    }

    private static List<ProcessNodeDataDO.Process.InputVariableList.IBVariableDO> requestVars(SubDiagramNodeDataDO subDiagramNodeDataDO) {
        SubdiagramEvent subdiagramEvent = subDiagramNodeDataDO.getSubdiagramEvent();
        if (subdiagramEvent == null || subdiagramEvent.getRequestVars() == null
                || subdiagramEvent.getRequestVars().getIbVariableDOs() == null) {
            return Collections.emptyList();
        }
        return subdiagramEvent.getRequestVars().getIbVariableDOs();
    }

    private static List<ProcessNodeDataDO.Process.OutputVariableList.IBVariableDO> replyVars(SubDiagramNodeDataDO subDiagramNodeDataDO) {
        SubdiagramEvent subdiagramEvent = subDiagramNodeDataDO.getSubdiagramEvent();
        if (subdiagramEvent == null || subdiagramEvent.getReplyVars() == null
                || subdiagramEvent.getReplyVars().getIbVariableDOs() == null) {
            return Collections.emptyList();
        }
        return subdiagramEvent.getReplyVars().getIbVariableDOs();
    }
}
