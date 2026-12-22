package com.sas.rtdm2id.util.object.processing;

import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;

class RtdmExpressionTranslatorTest {

    private static String numeric(String expression) {
        return RtdmExpressionTranslator.translate(expression, false).expression();
    }

    private static String text(String expression) {
        return RtdmExpressionTranslator.translate(expression, true).expression();
    }

    @Test
    void writesDoubleQuotedLiteralsAsDs2Strings() {
        // In DS2 "Y" is an identifier: the Scoring test failed to compile on HIT in ("Y", "y")
        assertEquals("x in ('Y', 'y')", numeric("x in (\"Y\", \"y\")"));
        assertEquals("'it''s' || 'say \"hi\"' || 'a\"b'", numeric("\"it's\" || 'say \"hi\"' || \"a\"\"b\""));
    }

    @Test
    void translatesIifToIfcOrIfnByItsResultType() {
        assertEquals("ifc(strip(CB_CD) EQ '5' & HIT in ('Y', 'y'), '1', ifc(strip(CB_CD) EQ '4', '2', '3'))",
            numeric("IIF(strip(CB_CD) EQ '5' & HIT in (\"Y\", \"y\"), \"1\", IIF(strip(CB_CD) EQ '4', \"2\", \"3\"))"));
        assertEquals("ifn(a > 0, 1, 0)", text("IIF(a > 0, TRUE, FALSE)"));
        assertEquals("ifn(a > 0, x, .)", text("iif(a > 0, x, .)"));
        // Neither branch shows the type: the calculated item's type decides
        assertEquals("ifc(a > 0, x, y)", text("IIF(a > 0, x, y)"));
        assertEquals("ifn(a > 0, x, y)", numeric("IIF(a > 0, x, y)"));
    }

    @Test
    void translatesConversionAndDateFunctions() {
        // An effective-date check (its lines are joined before translation)
        assertEquals("ifn(datdif(MDY(int(inputn(cats(SUBSTR(GV,6,2)), 'best32.')),1,2026), d, 'ACT/ACT') >=0, 1, 0)",
            numeric("IIF( DATDIF(MDY(TOINT(SUBSTR(GV,6,2)),1,2026), d) >=0,TRUE,FALSE)"));
        assertEquals("inputn(cats(x), 'best32.') * 2", numeric("TOFLOAT(x) * 2"));
        assertEquals("ifc(missing(n), '', cats(n)) || ';'", text("TOSTRING(n) || ';'"));
        assertEquals("datdif(a, b, '30/360')", numeric("DATDIF(a, b, '30/360')"));
    }

    @Test
    void leavesDs2FunctionsAndIdentifiersAlone() {
        assertEquals("coalescec(TRUE_FLAG, IIFX, 'TRUE') || substr(s, 1, 2) || FALSE2",
            text("coalescec(TRUE_FLAG, IIFX, 'TRUE') || substr(s, 1, 2) || FALSE2"));
        assertEquals("1e5 + .5", numeric("1e5 + .5"));
    }

    @Test
    void reportsFunctionsItCannotTranslate() {
        RtdmExpressionTranslator.Result result = RtdmExpressionTranslator.translate(
            "GETSTRING(TABLESELECT(grid, \"a = 1\"), 'COL', 1) || IIF(x, 1)", true);
        assertEquals("GETSTRING(TABLESELECT(grid, 'a = 1'), 'COL', 1) || IIF(x, 1)", result.expression());
        assertEquals(Set.of("GETSTRING", "TABLESELECT", "IIF"), result.unsupportedFunctions());
    }
}
