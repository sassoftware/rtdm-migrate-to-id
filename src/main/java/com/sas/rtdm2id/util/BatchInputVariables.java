/*
Copyright © 2026, SAS Institute Inc., Cary, NC, USA.  All Rights Reserved.
SPDX-License-Identifier: Apache-2.0
*/
package com.sas.rtdm2id.util;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.UnaryOperator;

/**
 * Restricts a Decision's inputs to the columns of a batch input table (an RTDM Batch Simulation table, used for an ID
 * Scoring test). The Decision's inputs are the Start node's request variables, often many more than the table has; ID
 * asks for every input to be mapped. Only the Decision's interface changes, never its flow:
 * <ul>
 * <li>an input term that is a column stays an input,</li>
 * <li>an input term that is not becomes internal ({@code none}),</li>
 * <li>an in/out term (a request variable also returned by the reply) that is not a column becomes output only.</li>
 * </ul>
 * Output and internal terms and Viya global variable terms are left alone. Column names are matched case-insensitively,
 * as given and after the tool's own renaming of RTDM names (e.g. reserved words), so a column named like the RTDM
 * variable matches its Decision term.
 */
public final class BatchInputVariables {

    public static final String INPUT = "input";
    public static final String IN_OUT = "inOut";
    public static final String OUTPUT = "output";
    public static final String NONE = "none";

    private final Set<String> columns = new LinkedHashSet<>();
    private final List<String> columnNames = new ArrayList<>();
    private final UnaryOperator<String> termName;
    private final Set<String> matchedColumns = new LinkedHashSet<>();
    private final List<String> keptInputs = new ArrayList<>();
    private final List<String> madeInternal = new ArrayList<>();
    private final List<String> madeOutputOnly = new ArrayList<>();

    /**
     * @param columnNames the batch input table's columns
     * @param termName    the Decision term name the tool gives an RTDM variable name (CommonProcessing.requestTermName)
     */
    public BatchInputVariables(Collection<String> columnNames, UnaryOperator<String> termName) {
        this.termName = termName;
        for (String column : columnNames) {
            if (column != null && !column.isBlank()) {
                this.columnNames.add(column);
            }
        }
    }

    /** The new direction of a Decision term with the given direction, or {@code direction} if unchanged. */
    public String direction(String name, String direction, boolean globalVariable) {
        if (name == null || globalVariable || !(INPUT.equals(direction) || IN_OUT.equals(direction))) {
            return direction;
        }
        String column = column(name);
        if (column != null) {
            matchedColumns.add(column);
            keptInputs.add(name);
            return direction;
        }
        if (IN_OUT.equals(direction)) {
            madeOutputOnly.add(name);
            return OUTPUT;
        }
        madeInternal.add(name);
        return NONE;
    }

    private String column(String term) {
        String key = term.toLowerCase(Locale.ROOT);
        for (String column : columnNames) {
            if (column.toLowerCase(Locale.ROOT).equals(key)
                    || termName.apply(column).toLowerCase(Locale.ROOT).equals(key)) {
                return column;
            }
        }
        return null;
    }

    public List<String> keptInputs() {
        return keptInputs;
    }

    public List<String> madeInternal() {
        return madeInternal;
    }

    public List<String> madeOutputOnly() {
        return madeOutputOnly;
    }

    /** Table columns no Decision input matched, e.g. test metadata or a misspelt name. */
    public List<String> unmatchedColumns() {
        List<String> unmatched = new ArrayList<>(columnNames);
        unmatched.removeAll(matchedColumns);
        return unmatched;
    }

    /** One-line summary for the migration result. */
    public String summary(String table) {
        StringBuilder text = new StringBuilder("Batch input table ").append(table).append(": ")
            .append(keptInputs.size()).append(" input(s) kept, ")
            .append(madeOutputOnly.size()).append(" in/out term(s) made output only, ")
            .append(madeInternal.size()).append(" input(s) made internal");
        List<String> unmatched = unmatchedColumns();
        if (!unmatched.isEmpty()) {
            text.append("; table columns that are not Decision inputs: ").append(String.join(", ", unmatched));
        }
        return text.toString();
    }
}
