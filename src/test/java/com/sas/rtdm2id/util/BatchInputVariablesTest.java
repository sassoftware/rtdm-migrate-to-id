package com.sas.rtdm2id.util;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class BatchInputVariablesTest {

    @Test
    void keepsColumnsAsInputsAndHidesTheRest() {
        BatchInputVariables rule = new BatchInputVariables(
            List.of("amount", "Region", "Timestamp", "correlation_id", "_test_name"),
            name -> "Timestamp".equals(name) ? "r_Timestamp" : name);

        assertEquals("input", rule.direction("AMOUNT", "input", false));
        assertEquals("inOut", rule.direction("REGION", "inOut", false));
        assertEquals("input", rule.direction("r_Timestamp", "input", false));
        assertEquals("none", rule.direction("UnusedRequest", "input", false));
        assertEquals("output", rule.direction("Score", "inOut", false));
        assertEquals("output", rule.direction("Result", "output", false));
        assertEquals("none", rule.direction("Internal", "none", false));
        assertEquals("input", rule.direction("GlobalRate", "input", true));

        assertEquals(List.of("AMOUNT", "REGION", "r_Timestamp"), rule.keptInputs());
        assertEquals(List.of("UnusedRequest"), rule.madeInternal());
        assertEquals(List.of("Score"), rule.madeOutputOnly());
        assertEquals(List.of("correlation_id", "_test_name"), rule.unmatchedColumns());
        assertEquals("Batch input table Public.T: 3 input(s) kept, 1 in/out term(s) made output only, 1 input(s) made"
            + " internal; table columns that are not Decision inputs: correlation_id, _test_name", rule.summary("Public.T"));
    }
}
