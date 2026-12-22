/*
Copyright © 2026, SAS Institute Inc., Cary, NC, USA.  All Rights Reserved.
SPDX-License-Identifier: Apache-2.0
*/
package com.sas.rtdm2id.util.object.processing;

import com.sas.rtdm2id.model.rtdm.Batch;
import com.sas.rtdm2id.model.rtdm.ProcessNodeDataDO;
import com.sas.rtdm2id.model.rtdm.ReplyNodeDataDO;
import com.sas.rtdm2id.model.rtdm.StartNodeDataDO;
import com.sas.rtdm2id.model.rtdm.ValueTypeVarInfoDO;
import com.sas.rtdm2id.model.rtdm.extension.SubDiagramNodeDataDO;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static com.sas.rtdm2id.util.model.RTDM2IDConstants.EVENTS_FOLDER;
import static com.sas.rtdm2id.util.model.RTDM2IDConstants.IDENTIFIERS_FOLDER;
import static com.sas.rtdm2id.util.model.RTDM2IDConstants.SOURCE_IDENTIFIER;

/**
 * Rewrites a parsed RTDM extract into the shape the converters expect, before anything reads it. Each step makes an
 * RTDM run-time behaviour explicit in the extract.
 */
public final class ExtractNormalizer {

    private static final String INPUT_VARIABLES_FOLDER = "inputVariables";
    private static final String MODEL_PACKAGE = "com.sas.rtdm2id.model.rtdm";
    /** A request variable reference inside a calculated item expression, e.g. {@code <<events.Customer Id>>}. */
    private static final Pattern EXPRESSION_REFERENCE = Pattern.compile("<<(" + EVENTS_FOLDER + "|"
        + INPUT_VARIABLES_FOLDER + ")\\.([^<>]+)>>");

    private ExtractNormalizer() {
    }

    /** Applies every normalization. Idempotent. */
    public static void normalize(Batch batch) {
        if (batch == null || batch.getLogicalUnit() == null) {
            return;
        }
        linkUnsetInputsToIdentifiers(batch);
        useExternalNamesForInterfaceVariables(batch);
    }

    /**
     * A process or subdiagram input, or a Reply node variable, with no value but linked to an identifier gets its value
     * from that identifier at run time in RTDM (the identifier holds the Start request variable or the node output
     * linked to it). It is given that reference explicitly ({@code identifiers.<name>}, the form RTDM stores when the
     * identifier is picked as the value), so it is read like any other variable reference instead of being treated as
     * unset (a Reply variable was returned missing).
     *
     * @return the number of variables linked
     */
    static int linkUnsetInputsToIdentifiers(Batch batch) {
        int linked = 0;
        if (batch.getLogicalUnit().getReplyNodeDataDOs() != null) {
            for (ReplyNodeDataDO node : batch.getLogicalUnit().getReplyNodeDataDOs()) {
                linked += linkReplyVariablesToIdentifiers(ReplyNodeConverter.getIbVariableDOS(node));
            }
        }
        if (batch.getLogicalUnit().getProcessNodeDataDOs() != null) {
            for (ProcessNodeDataDO node : batch.getLogicalUnit().getProcessNodeDataDOs()) {
                if (node.getProcess() != null && node.getProcess().getInputVariableList() != null) {
                    linked += linkToIdentifiers(node.getProcess().getInputVariableList().getIbVariableDOs());
                }
            }
        }
        if (batch.getLogicalUnit().getSubDiagramNodeDataDOs() != null) {
            for (SubDiagramNodeDataDO node : batch.getLogicalUnit().getSubDiagramNodeDataDOs()) {
                if (node.getSubdiagramEvent() != null && node.getSubdiagramEvent().getRequestVars() != null) {
                    linked += linkToIdentifiers(node.getSubdiagramEvent().getRequestVars().getIbVariableDOs());
                }
            }
        }
        return linked;
    }

    private static int linkToIdentifiers(List<ProcessNodeDataDO.Process.InputVariableList.IBVariableDO> inputs) {
        if (inputs == null) {
            return 0;
        }
        int linked = 0;
        for (ProcessNodeDataDO.Process.InputVariableList.IBVariableDO input : inputs) {
            String identifier = identifierName(input.getIdentifier());
            if (input.getValue() != null || identifier == null) {
                continue;
            }
            ValueTypeVarInfoDO reference = new ValueTypeVarInfoDO();
            reference.setVarInfoId(IDENTIFIERS_FOLDER + "." + identifier);
            reference.setVarName(identifier);
            reference.setVarInfoSource(SOURCE_IDENTIFIER);
            reference.setVarInfoSourceName(identifier);
            String type = input.getIdentifier().getTypeDescription();
            reference.setType(type != null && !type.isBlank() ? type : input.getTypeDescription());
            ProcessNodeDataDO.Process.InputVariableList.IBVariableDO.Value value
                = new ProcessNodeDataDO.Process.InputVariableList.IBVariableDO.Value();
            value.setValueTypeVarInfoDO(reference);
            input.setValue(value);
            linked++;
        }
        return linked;
    }

    private static int linkReplyVariablesToIdentifiers(List<ReplyNodeDataDO.EventReply.ReplyVars.IBVariableDO> variables) {
        int linked = 0;
        for (ReplyNodeDataDO.EventReply.ReplyVars.IBVariableDO variable : variables) {
            String identifier = identifierName(variable.getIdentifier());
            if (variable.getValue() != null || identifier == null) {
                continue;
            }
            ReplyNodeDataDO.EventReply.ReplyVars.IBVariableDO.Value.ValueTypeVarInfoDO reference
                = new ReplyNodeDataDO.EventReply.ReplyVars.IBVariableDO.Value.ValueTypeVarInfoDO();
            reference.setVarInfoId(IDENTIFIERS_FOLDER + "." + identifier);
            reference.setVarName(identifier);
            reference.setVarInfoSource(SOURCE_IDENTIFIER);
            reference.setVarInfoSourceName(identifier);
            String type = variable.getIdentifier().getTypeDescription();
            reference.setType(type != null && !type.isBlank() ? type : variable.getTypeDescription());
            ReplyNodeDataDO.EventReply.ReplyVars.IBVariableDO.Value value
                = new ReplyNodeDataDO.EventReply.ReplyVars.IBVariableDO.Value();
            value.setValueTypeVarInfoDO(reference);
            variable.setValue(value);
            linked++;
        }
        return linked;
    }

    private static String identifierName(ProcessNodeDataDO.Process.InputVariableList.IBVariableDO.Identifier identifier) {
        if (identifier == null) {
            return null;
        }
        String name = identifier.getName() != null && !identifier.getName().isBlank() ? identifier.getName() : identifier.getId();
        return name == null || name.isBlank() ? null : name;
    }

    /**
     * RTDM has two names for a Start request or reply variable: the one shown in the designer ({@code Name}, which may
     * contain spaces) and the external one ({@code PhysicalName}) that callers and batch simulation input and output
     * tables use, e.g. {@code Customer Id} / {@code CUSTOMER_ID}. The Decision's interface must use the external name,
     * so each such variable is renamed to it on the Start node and the Reply nodes, together with every reference to it:
     * {@code events.<Name>} / {@code inputVariables.<Name>} ids, the names stored next to those ids and
     * {@code <<events.<Name>>>} in calculated item expressions. A rename that would make two variables share a name is
     * skipped. Subdiagram nodes keep their names (the parent refers to their outputs by them); SubDiagramNodeConverter
     * maps the child's interface by physical name.
     *
     * @return the renames applied, display name to external name
     */
    static Map<String, String> useExternalNamesForInterfaceVariables(Batch batch) {
        StartNodeDataDO start = batch.getLogicalUnit().getStartNodeDataDO();
        if (start == null) {
            return Map.of();
        }
        List<NamedVariable> startVariables = startVariables(start);
        Map<String, String> renames = renames(startVariables);
        if (renames.isEmpty()) {
            return renames;
        }
        startVariables.forEach(variable -> variable.rename(renames));
        if (batch.getLogicalUnit().getReplyNodeDataDOs() != null) {
            for (ReplyNodeDataDO reply : batch.getLogicalUnit().getReplyNodeDataDOs()) {
                if (reply.getEventReply() != null && reply.getEventReply().getReplyVars() != null) {
                    reply.getEventReply().getReplyVars().getIbVariableDOs().forEach(variable ->
                        new NamedVariable(variable.getName(), variable.getPhysicalName(), variable::setName).rename(renames));
                }
            }
        }
        new ReferenceRewriter(renames).visit(batch.getLogicalUnit());
        return renames;
    }

    private static List<NamedVariable> startVariables(StartNodeDataDO start) {
        List<NamedVariable> variables = new ArrayList<>();
        if (start.getEvent() != null) {
            if (start.getEvent().getRequestVars() != null) {
                start.getEvent().getRequestVars().getIbVariableDOs().forEach(variable ->
                    variables.add(new NamedVariable(variable.getName(), variable.getPhysicalName(), variable::setName)));
            }
            if (start.getEvent().getReplyVars() != null) {
                start.getEvent().getReplyVars().getIbVariableDOs().forEach(variable ->
                    variables.add(new NamedVariable(variable.getName(), variable.getPhysicalName(), variable::setName)));
            }
        }
        if (start.getInputVariables() != null) {
            start.getInputVariables().getIbVariableDOs().forEach(variable ->
                variables.add(new NamedVariable(variable.getName(), variable.getPhysicalName(), variable::setName)));
        }
        return variables;
    }

    /**
     * Display name to external name, for the variables whose names differ. A request and a reply variable with the same
     * display name are one variable to RTDM, so they must agree on the external name. A rename onto a name (compared
     * case-insensitively, as Decision terms are) that another variable keeps or is also renamed to is left out.
     */
    private static Map<String, String> renames(List<NamedVariable> variables) {
        Map<String, Set<String>> proposed = new HashMap<>();
        Set<String> kept = new HashSet<>();
        for (NamedVariable variable : variables) {
            if (variable.name() == null || variable.name().isBlank()) {
                continue;
            }
            if (variable.physicalName() == null || variable.physicalName().isBlank()
                    || variable.physicalName().equals(variable.name())) {
                kept.add(lower(variable.name()));
            } else {
                proposed.computeIfAbsent(variable.name(), name -> new HashSet<>()).add(variable.physicalName());
            }
        }
        Map<String, Integer> targets = new HashMap<>();
        proposed.values().forEach(physicalNames -> physicalNames.forEach(physical ->
            targets.merge(lower(physical), 1, Integer::sum)));
        Map<String, String> renames = new HashMap<>();
        proposed.forEach((name, physicalNames) -> {
            if (physicalNames.size() != 1 || kept.contains(lower(name))) {
                return;
            }
            String physical = physicalNames.iterator().next();
            boolean takenByOther = kept.contains(lower(physical)) && !lower(physical).equals(lower(name));
            if (!takenByOther && targets.get(lower(physical)) == 1) {
                renames.put(name, physical);
            }
        });
        return renames;
    }

    private static String lower(String value) {
        return value.toLowerCase(Locale.ROOT);
    }

    private record NamedVariable(String name, String physicalName, Consumer<String> nameSetter) {
        void rename(Map<String, String> renames) {
            String renamed = name == null ? null : renames.get(name);
            if (renamed != null) {
                nameSetter.accept(renamed);
            }
        }
    }

    /**
     * Walks the extract's object graph (the generated model classes have no common type for variable references) and
     * rewrites references to renamed request/reply variables. A whole-value {@code events.<old>} /
     * {@code inputVariables.<old>} string is a reference id; the other string fields of the same object that hold
     * {@code <old>} (VarInfoName and the like) are rewritten with it. Expression references are rewritten wherever
     * they occur.
     */
    private static final class ReferenceRewriter {
        private final Map<String, String> renames;
        private final Set<Object> visited = Collections.newSetFromMap(new IdentityHashMap<>());
        private final Map<Class<?>, List<Field>> fields = new HashMap<>();

        ReferenceRewriter(Map<String, String> renames) {
            this.renames = renames;
        }

        void visit(Object object) {
            if (object == null || !visited.add(object)) {
                return;
            }
            if (object instanceof Collection<?> collection) {
                collection.forEach(this::visit);
                return;
            }
            if (object instanceof Map<?, ?> map) {
                map.values().forEach(this::visit);
                return;
            }
            if (!object.getClass().getName().startsWith(MODEL_PACKAGE)) {
                return;
            }
            List<Field> stringFields = new ArrayList<>();
            String renamedFrom = null;
            String renamedTo = null;
            for (Field field : fieldsOf(object.getClass())) {
                Object value = get(field, object);
                if (value instanceof String text) {
                    stringFields.add(field);
                    String id = renamedId(text);
                    if (id != null) {
                        renamedFrom = text.substring(text.indexOf('.') + 1);
                        renamedTo = renames.get(renamedFrom);
                        set(field, object, id);
                    } else if (text.contains("<<")) {
                        String expression = renamedExpression(text);
                        if (!expression.equals(text)) {
                            set(field, object, expression);
                        }
                    }
                } else if (value != null) {
                    visit(value);
                }
            }
            if (renamedFrom != null) {
                for (Field field : stringFields) {
                    if (renamedFrom.equals(get(field, object))) {
                        set(field, object, renamedTo);
                    }
                }
            }
        }

        private String renamedId(String text) {
            int dot = text.indexOf('.');
            if (dot <= 0) {
                return null;
            }
            String folder = text.substring(0, dot);
            if (!EVENTS_FOLDER.equals(folder) && !INPUT_VARIABLES_FOLDER.equals(folder)) {
                return null;
            }
            String renamed = renames.get(text.substring(dot + 1));
            return renamed == null ? null : folder + "." + renamed;
        }

        private String renamedExpression(String text) {
            Matcher matcher = EXPRESSION_REFERENCE.matcher(text);
            StringBuilder result = new StringBuilder();
            while (matcher.find()) {
                String renamed = renames.get(matcher.group(2));
                String replacement = renamed == null ? matcher.group() : "<<" + matcher.group(1) + "." + renamed + ">>";
                matcher.appendReplacement(result, Matcher.quoteReplacement(replacement));
            }
            matcher.appendTail(result);
            return result.toString();
        }

        private List<Field> fieldsOf(Class<?> type) {
            return fields.computeIfAbsent(type, key -> {
                List<Field> result = new ArrayList<>();
                for (Class<?> current = key; current != null && current != Object.class; current = current.getSuperclass()) {
                    for (Field field : current.getDeclaredFields()) {
                        if (!Modifier.isStatic(field.getModifiers()) && !field.getType().isPrimitive()) {
                            field.setAccessible(true);
                            result.add(field);
                        }
                    }
                }
                return result;
            });
        }

        private static Object get(Field field, Object object) {
            try {
                return field.get(object);
            } catch (IllegalAccessException e) {
                throw new IllegalStateException("Cannot read " + field, e);
            }
        }

        private static void set(Field field, Object object, Object value) {
            try {
                field.set(object, value);
            } catch (IllegalAccessException e) {
                throw new IllegalStateException("Cannot write " + field, e);
            }
        }
    }
}
