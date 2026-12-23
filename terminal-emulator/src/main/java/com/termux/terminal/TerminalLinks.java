package com.termux.terminal;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Finds the web address shown at a position on the screen. */
public final class TerminalLinks {

    /** How many rows one address may cover. */
    private static final int MAX_ROWS = 20;
    /** Programs that wrap text themselves (Claude Code) may stop this many columns before the edge. */
    private static final int WRAP_MARGIN = 4;

    private static final Pattern START = Pattern.compile("https?://(?=[A-Za-z0-9\\[])");
    private static final Pattern URL_ONLY_CHARACTER = Pattern.compile("[0-9/=&?%#_]");
    private static final Pattern LIST_NUMBER = Pattern.compile("[0-9]+[.)]");

    private TerminalLinks() {}

    /** The http(s) address covering the cell, or null. Rows are external: negative is the transcript. */
    public static String urlAt(TerminalBuffer screen, int column, int row) {
        int firstRow = -screen.getActiveTranscriptRows();
        int lastRow = screen.mScreenRows - 1;
        if (column < 0 || column >= screen.mColumns || row < firstRow || row > lastRow) return null;

        for (int startRow = row; startRow >= Math.max(firstRow, row - MAX_ROWS + 1); startRow--) {
            Matcher matcher = START.matcher(cells(screen, startRow));
            while (matcher.find()) {
                String url = follow(screen, startRow, matcher.start(), lastRow, column, row);
                if (url != null) return url;
            }
        }
        return null;
    }

    /** Reads the address starting at a cell; null if it does not cover the tapped cell. */
    private static String follow(TerminalBuffer screen, int startRow, int startColumn, int lastRow, int tapColumn, int tapRow) {
        StringBuilder url = new StringBuilder();
        boolean tapped = false;
        int from = startColumn;
        for (int row = startRow; row <= lastRow && row < startRow + MAX_ROWS; row++) {
            String cells = cells(screen, row);
            int to = endOfUrlText(cells, from);
            url.append(cells, from, to);
            if (row == tapRow && tapColumn >= from && tapColumn < to) tapped = true;

            if (row == lastRow || !cells.substring(to).trim().isEmpty()) break;
            int unused = cells.length() - to;
            if (unused > WRAP_MARGIN) break;
            String next = cells(screen, row + 1);
            from = 0;
            while (from < next.length() && next.charAt(from) == ' ') from++;
            String token = next.substring(from, endOfUrlText(next, from));
            if (token.isEmpty() || START.matcher(token).lookingAt()) break;
            // A full row was certainly cut. Short of the edge, the next row could be ordinary text.
            boolean cut = unused == 0 || screen.getLineWrap(row);
            if (!cut && (!URL_ONLY_CHARACTER.matcher(token).find() || LIST_NUMBER.matcher(token).matches())) break;
        }
        return tapped ? withoutTrailingPunctuation(url.toString()) : null;
    }

    /** One char per column, so that an index is a column. Anything but ASCII becomes NUL. */
    private static String cells(TerminalBuffer screen, int row) {
        TerminalRow line = screen.allocateFullLineIfNecessary(screen.externalToInternalRow(row));
        char[] cells = new char[screen.mColumns];
        for (int column = 0; column < cells.length; column++) {
            char c = line.mText[line.findStartOfColumn(column)];
            cells[column] = c < 0x7f ? c : 0;
        }
        return new String(cells);
    }

    private static int endOfUrlText(String cells, int from) {
        int end = from;
        while (end < cells.length() && cells.charAt(end) > ' ' && "\"<>\\^`{|}".indexOf(cells.charAt(end)) < 0) end++;
        return end;
    }

    private static String withoutTrailingPunctuation(String url) {
        int end = url.length();
        while (end > 0) {
            char last = url.charAt(end - 1);
            boolean drop = ".,;:!?'*".indexOf(last) >= 0
                || (last == ')' && count(url, '(', end) < count(url, ')', end))
                || (last == ']' && count(url, '[', end) < count(url, ']', end));
            if (!drop) break;
            end--;
        }
        return url.substring(0, end);
    }

    private static int count(String text, char wanted, int end) {
        int count = 0;
        for (int i = 0; i < end; i++) if (text.charAt(i) == wanted) count++;
        return count;
    }
}
