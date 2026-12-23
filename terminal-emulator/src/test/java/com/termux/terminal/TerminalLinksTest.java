package com.termux.terminal;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

public class TerminalLinksTest {

    private static final int COLUMNS = 30;

    private static TerminalBuffer screen(String... rows) {
        TerminalBuffer buffer = new TerminalBuffer(COLUMNS, 50, 10);
        for (int row = 0; row < rows.length; row++) {
            int column = 0;
            for (int i = 0; i < rows[row].length(); ) {
                int codePoint = rows[row].codePointAt(i);
                buffer.setChar(column, row, codePoint, 0);
                column += WcWidth.width(codePoint);
                i += Character.charCount(codePoint);
            }
        }
        return buffer;
    }

    @Test
    public void tapInsideUrlFindsIt() {
        TerminalBuffer b = screen("see https://a.com/x?y=1 now");
        assertEquals("https://a.com/x?y=1", TerminalLinks.urlAt(b, 4, 0));
        assertEquals("https://a.com/x?y=1", TerminalLinks.urlAt(b, 22, 0));
    }

    @Test
    public void tapElsewhereFindsNothing() {
        TerminalBuffer b = screen("see https://a.com/x now");
        assertNull(TerminalLinks.urlAt(b, 1, 0));
        assertNull(TerminalLinks.urlAt(b, 19, 0));
        assertNull(TerminalLinks.urlAt(b, 5, 3));
        assertNull(TerminalLinks.urlAt(b, -1, -1));
        assertNull(TerminalLinks.urlAt(b, COLUMNS, 99));
    }

    @Test
    public void punctuationAroundUrlIsLeftOut() {
        assertEquals("https://a.com/x", TerminalLinks.urlAt(screen("(https://a.com/x)."), 5, 0));
        assertEquals("https://a.com/x_(y)", TerminalLinks.urlAt(screen("https://a.com/x_(y),"), 5, 0));
    }

    @Test
    public void wideCharactersDoNotShiftTheTap() {
        TerminalBuffer b = screen("網址：https://a.com/x。好");
        assertNull(TerminalLinks.urlAt(b, 5, 0));
        assertEquals("https://a.com/x", TerminalLinks.urlAt(b, 6, 0));
        assertEquals("https://a.com/x", TerminalLinks.urlAt(b, 20, 0));
        assertNull(TerminalLinks.urlAt(b, 21, 0));
    }

    @Test
    public void urlFillingTheRowContinuesOnTheNext() {
        TerminalBuffer b = screen("https://example.com/aaaaaaaaaa", "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbb", "ccc end");
        String url = "https://example.com/aaaaaaaaaabbbbbbbbbbbbbbbbbbbbbbbbbbbbbbccc";
        assertEquals(url, TerminalLinks.urlAt(b, 3, 0));
        assertEquals(url, TerminalLinks.urlAt(b, 3, 1));
        assertEquals(url, TerminalLinks.urlAt(b, 2, 2));
        assertNull(TerminalLinks.urlAt(b, 4, 2));
    }

    @Test
    public void indentedUrlBrokenNearTheEdgeContinues() {
        TerminalBuffer b = screen("  https://example.com/aaaaaa", "  bb/cc?d=1 end");
        assertEquals("https://example.com/aaaaaabb/cc?d=1", TerminalLinks.urlAt(b, 4, 0));
        assertEquals("https://example.com/aaaaaabb/cc?d=1", TerminalLinks.urlAt(b, 4, 1));
    }

    @Test
    public void nextLineOfProseOrAnotherUrlIsNotJoined() {
        String url = "https://example.com/aaaaaa";
        assertEquals(url, TerminalLinks.urlAt(screen("  " + url, "  and then more"), 4, 0));
        assertEquals(url, TerminalLinks.urlAt(screen("  " + url, "  - item 1"), 4, 0));
        assertEquals(url, TerminalLinks.urlAt(screen("  " + url, "  https://b.com/1"), 4, 0));
        assertEquals("https://a.com/x", TerminalLinks.urlAt(screen("https://a.com/x", "b/c"), 4, 0));
    }

    @Test
    public void onlyWebAddressesCount() {
        assertNull(TerminalLinks.urlAt(screen("file:///etc/hosts"), 3, 0));
        assertNull(TerminalLinks.urlAt(screen("https:// nothing"), 3, 0));
    }
}
