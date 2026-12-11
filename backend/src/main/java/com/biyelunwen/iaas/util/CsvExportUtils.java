package com.biyelunwen.iaas.util;

import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * Pure Java 17 RFC-4180 CSV builder with UTF-8 BOM and formula-injection neutralization.
 */
public final class CsvExportUtils {

    private static final String UTF8_BOM = "\uFEFF";

    private CsvExportUtils() {
    }

    public static byte[] toUtf8BomCsvBytes(List<String> headers, List<List<String>> rows) {
        return toUtf8BomCsvString(headers, rows).getBytes(StandardCharsets.UTF_8);
    }

    public static String toUtf8BomCsvString(List<String> headers, List<List<String>> rows) {
        StringBuilder sb = new StringBuilder(UTF8_BOM);
        appendRow(sb, headers);
        if (rows != null) {
            for (List<String> row : rows) {
                appendRow(sb, row);
            }
        }
        return sb.toString();
    }

    public static String escapeCell(String raw) {
        if (raw == null) {
            return "";
        }
        String sanitized = neutralizeFormulaInjection(raw);
        boolean needsQuotes = sanitized.indexOf(',') >= 0
                || sanitized.indexOf('"') >= 0
                || sanitized.indexOf('\r') >= 0
                || sanitized.indexOf('\n') >= 0;
        if (!needsQuotes) {
            return sanitized;
        }
        return '"' + sanitized.replace("\"", "\"\"") + '"';
    }

    private static String neutralizeFormulaInjection(String value) {
        if (value.isEmpty()) {
            return value;
        }
        char first = value.charAt(0);
        if (first == '=' || first == '+' || first == '-' || first == '@') {
            return "'" + value;
        }
        return value;
    }

    private static void appendRow(StringBuilder sb, List<String> cells) {
        if (cells == null || cells.isEmpty()) {
            sb.append("\r\n");
            return;
        }
        for (int i = 0; i < cells.size(); i++) {
            if (i > 0) {
                sb.append(',');
            }
            sb.append(escapeCell(cells.get(i)));
        }
        sb.append("\r\n");
    }
}
