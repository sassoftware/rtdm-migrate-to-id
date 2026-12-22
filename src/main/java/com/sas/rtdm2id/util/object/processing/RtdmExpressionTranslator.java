/*
Copyright © 2023, SAS Institute Inc., Cary, NC, USA.  All Rights Reserved.
SPDX-License-Identifier: Apache-2.0
*/
package com.sas.rtdm2id.util.object.processing;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;

/**
 * Translates an RTDM calculated item expression, whose variable references were already replaced by Decision terms,
 * into DS2, the language ID runs a RuleSet's complex actions in. RTDM's expression language looks like DS2 but is not:
 * a Scoring test failed to compile on {@code "Y"} (a DS2 identifier, not a string) and DS2 has no IIF, TOINT, TOSTRING,
 * TOFLOAT, TRUE or FALSE, and no two-argument DATDIF (EDMDCMX-21754). Each replacement was checked against DS2 on Viya:
 * <ul>
 *   <li>{@code "text"} becomes {@code 'text'}</li>
 *   <li>{@code TRUE}/{@code FALSE} become {@code 1}/{@code 0} (DS2 reads them as undeclared, missing variables)</li>
 *   <li>{@code IIF(c, a, b)} becomes {@code ifc(c, a, b)} when the result is text, else {@code ifn(c, a, b)}</li>
 *   <li>{@code TOINT(x)} becomes {@code int(inputn(cats(x), 'best32.'))}, {@code TOFLOAT(x)} {@code inputn(cats(x), 'best32.')}
 *       ({@code cats} accepts text and numbers), {@code TOSTRING(x)} {@code ifc(missing(x), '', cats(x))}</li>
 *   <li>{@code DATDIF(start, end)} becomes {@code datdif(start, end, 'ACT/ACT')}: the days from start to end</li>
 * </ul>
 * Functions DS2 lacks and this class cannot translate (RTDM's data grid functions, e.g. TABLESELECT or GETSTRING) are
 * left as they are and reported, so the item can be rewritten in ID. Other functions (SUBSTR, MDY, COALESCE, ...) exist
 * in DS2 under the same name.
 */
final class RtdmExpressionTranslator {

    /** RTDM functions DS2 does not have, found in the customer extracts, that are not translated. */
    private static final Set<String> UNSUPPORTED = Set.of("TABLESELECT", "TABLEROWCOUNT", "TABLEMAX", "TABLEMIN",
        "TABLESUM", "TABLEINNERJOIN", "TABLECREATESORTEDCOPY", "TABLESELECTTOPN", "TABLESELECTBOTTOMN", "GETSTRING",
        "GETFLOAT", "GETINTEGER", "GETDATE", "GETTIMEZONEID", "GETDATEINTIMEZONE", "JOINSTRINGS", "JOINFLOATS",
        "ARRAYINDEX");

    /** The translated expression and the RTDM functions in it that could not be translated. */
    record Result(String expression, Set<String> unsupportedFunctions) {
    }

    private final String source;
    private final boolean textResult;
    private final Set<String> unsupported = new TreeSet<>();

    private RtdmExpressionTranslator(String source, boolean textResult) {
        this.source = source;
        this.textResult = textResult;
    }

    /**
     * @param textResult whether the calculated item is text; decides IIF when neither branch shows the result type
     */
    static Result translate(String expression, boolean textResult) {
        RtdmExpressionTranslator translator = new RtdmExpressionTranslator(expression, textResult);
        String translated = translator.translate(0, expression.length());
        return new Result(translated, translator.unsupported);
    }

    private String translate(int from, int to) {
        StringBuilder out = new StringBuilder();
        int i = from;
        while (i < to) {
            char c = source.charAt(i);
            if (c == '\'' || c == '"') {
                i = copyLiteral(i, to, out);
            } else if (isIdentifierStart(c) && (i == from || !isIdentifierPart(source.charAt(i - 1)))) {
                int end = i;
                while (end < to && isIdentifierPart(source.charAt(end))) {
                    end++;
                }
                String name = source.substring(i, end);
                String upper = name.toUpperCase(Locale.ROOT);
                int open = skipSpaces(end, to);
                if (open < to && source.charAt(open) == '(' && translatesCall(upper)) {
                    int close = matchingParen(open, to);
                    if (close < 0) {
                        out.append(source, i, to);
                        return out.toString();
                    }
                    List<String> arguments = new ArrayList<>();
                    for (int[] range : argumentRanges(open + 1, close)) {
                        arguments.add(translate(range[0], range[1]).strip());
                    }
                    out.append(call(upper, name, arguments));
                    i = close + 1;
                } else {
                    if (open < to && source.charAt(open) == '(' && UNSUPPORTED.contains(upper)) {
                        unsupported.add(upper);
                    }
                    out.append(switch (upper) {
                        case "TRUE" -> "1";
                        case "FALSE" -> "0";
                        default -> name;
                    });
                    i = end;
                }
            } else {
                out.append(c);
                i++;
            }
        }
        return out.toString();
    }

    private static boolean translatesCall(String upper) {
        return switch (upper) {
            case "IIF", "TOINT", "TOFLOAT", "TOSTRING", "DATDIF" -> true;
            default -> false;
        };
    }

    private String call(String upper, String name, List<String> arguments) {
        int count = arguments.size();
        switch (upper) {
            case "IIF":
                if (count == 3) {
                    return (isText(arguments.get(1), arguments.get(2)) ? "ifc(" : "ifn(") + String.join(", ", arguments) + ")";
                }
                break;
            case "TOINT":
                if (count == 1) {
                    return "int(inputn(cats(" + arguments.get(0) + "), 'best32.'))";
                }
                break;
            case "TOFLOAT":
                if (count == 1) {
                    return "inputn(cats(" + arguments.get(0) + "), 'best32.')";
                }
                break;
            case "TOSTRING":
                if (count == 1) {
                    return "ifc(missing(" + arguments.get(0) + "), '', cats(" + arguments.get(0) + "))";
                }
                break;
            case "DATDIF":
                if (count == 2) {
                    return "datdif(" + arguments.get(0) + ", " + arguments.get(1) + ", 'ACT/ACT')";
                }
                return "datdif(" + String.join(", ", arguments) + ")";
            default:
                break;
        }
        // An unexpected number of arguments: leave the call as RTDM wrote it and report it
        unsupported.add(upper);
        return name + "(" + String.join(", ", arguments) + ")";
    }

    /** Whether an IIF yields text: a branch is a string literal or a text IIF, else the item's own type decides. */
    private boolean isText(String whenTrue, String whenFalse) {
        Boolean first = literalIsText(whenTrue);
        Boolean second = literalIsText(whenFalse);
        if (first != null || second != null) {
            return Boolean.TRUE.equals(first) || Boolean.TRUE.equals(second);
        }
        return textResult;
    }

    /** True for text, false for a number, null when the branch alone does not show its type (e.g. a variable). */
    private static Boolean literalIsText(String branch) {
        if (branch.startsWith("'") || branch.startsWith("ifc(") || branch.startsWith("cats(")) {
            return Boolean.TRUE;
        }
        if (branch.equals(".") || branch.matches("[-+]?(\\d+\\.?\\d*|\\.\\d+)([eE][-+]?\\d+)?")
                || branch.startsWith("ifn(") || branch.startsWith("int(") || branch.startsWith("inputn(")
                || branch.startsWith("datdif(")) {
            return Boolean.FALSE;
        }
        return null;
    }

    /** Copies a quoted literal as a DS2 string: double quotes become single quotes, with embedded quotes escaped. */
    private int copyLiteral(int start, int to, StringBuilder out) {
        char quote = source.charAt(start);
        out.append('\'');
        int i = start + 1;
        while (i < to) {
            char c = source.charAt(i);
            if (c == quote) {
                if (i + 1 < to && source.charAt(i + 1) == quote) {
                    out.append(quote == '\'' ? "''" : "\"");
                    i += 2;
                    continue;
                }
                out.append('\'');
                return i + 1;
            }
            out.append(c == '\'' ? "''" : String.valueOf(c));
            i++;
        }
        // Unterminated literal: keep the rest as it is
        return to;
    }

    private int skipSpaces(int i, int to) {
        while (i < to && Character.isWhitespace(source.charAt(i))) {
            i++;
        }
        return i;
    }

    /** Index of the ')' closing the '(' at {@code open}, ignoring parentheses in literals; -1 if there is none. */
    private int matchingParen(int open, int to) {
        int depth = 0;
        for (int i = open; i < to; i++) {
            char c = source.charAt(i);
            if (c == '\'' || c == '"') {
                i = endOfLiteral(i, to) - 1;
            } else if (c == '(') {
                depth++;
            } else if (c == ')' && --depth == 0) {
                return i;
            }
        }
        return -1;
    }

    /** Ranges of the top-level, comma-separated arguments between {@code from} and {@code to}. */
    private List<int[]> argumentRanges(int from, int to) {
        List<int[]> ranges = new ArrayList<>();
        if (source.substring(from, to).isBlank()) {
            return ranges;
        }
        int depth = 0;
        int start = from;
        for (int i = from; i < to; i++) {
            char c = source.charAt(i);
            if (c == '\'' || c == '"') {
                i = endOfLiteral(i, to) - 1;
            } else if (c == '(') {
                depth++;
            } else if (c == ')') {
                depth--;
            } else if (c == ',' && depth == 0) {
                ranges.add(new int[] {start, i});
                start = i + 1;
            }
        }
        ranges.add(new int[] {start, to});
        return ranges;
    }

    private int endOfLiteral(int start, int to) {
        char quote = source.charAt(start);
        int i = start + 1;
        while (i < to) {
            if (source.charAt(i) == quote) {
                if (i + 1 < to && source.charAt(i + 1) == quote) {
                    i += 2;
                    continue;
                }
                return i + 1;
            }
            i++;
        }
        return to;
    }

    private static boolean isIdentifierStart(char c) {
        return Character.isLetter(c) || c == '_';
    }

    private static boolean isIdentifierPart(char c) {
        return Character.isLetterOrDigit(c) || c == '_';
    }
}
