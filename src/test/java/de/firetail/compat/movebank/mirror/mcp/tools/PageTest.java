package de.firetail.compat.movebank.mirror.mcp.tools;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PageTest {

    /** Ten items, each a 100-character string: 102 bytes as JSON, 103 with the comma before it. */
    private static final List<String> TEN = Collections.nCopies(10, "x".repeat(100));

    private static Map<String, Object> page(List<String> all, Integer offset, Integer limit, int maxBytes) {
        return Page.of(all, offset, limit, s -> s, maxBytes);
    }

    /** The page's JSON size in UTF-8 bytes, measured independently of Page's own measure. */
    private static long size(Map<String, Object> page) {
        try {
            return new ObjectMapper().writeValueAsString(page).getBytes(StandardCharsets.UTF_8).length;
        } catch (JsonProcessingException e) {
            throw new AssertionError(e);
        }
    }

    @Test
    void underTheBudgetThePageIsUnchanged() {
        Map<String, Object> p = page(TEN, 0, 5, 16 * 1024);
        assertEquals(5, p.get("returned"));
        assertEquals(5, p.get("next_offset"));
        assertFalse(p.containsKey("size_limited"));
        assertFalse(p.containsKey("note"));
    }

    @Test
    void endsBeforeTheItemThatWouldTakeTheWholeResultPastTheBudget() {
        Map<String, Object> p = page(TEN, 0, 10, 1000);
        int k = (Integer) p.get("returned");
        assertTrue(k > 1 && k < 10, "returned " + k);
        assertEquals(k, ((List<?>) p.get("items")).size());
        assertEquals(k, p.get("next_offset"));
        assertEquals(10, p.get("total"));
        assertEquals(true, p.get("size_limited"));
        assertTrue(size(p) <= 1000, "page is " + size(p) + " bytes");
        assertTrue(size(p) + 103 > 1000 - 4, "one more item would still have fitted: " + size(p));
        String note = (String) p.get("note");
        for (String s : List.of(k + " of the 10", "offset=" + k, "same arguments", "1000 bytes")) {
            assertTrue(note.contains(s), "note lacks '" + s + "': " + note);
        }
        assertFalse(note.contains("count_by"), "only the caller knows whether count_by fits: " + note);
    }

    @Test
    void anItemThatFitsExactlyIsKept() {
        // smallest budget that holds four items; the reserve assumes returned 10, next_offset 10, "10 of the 10"
        // and offset=10, so the real page with 4 in each of those places is exactly 4 bytes smaller
        int b = 300;
        while ((Integer) page(TEN, 0, 10, b).get("returned") < 4) b++;
        Map<String, Object> four = page(TEN, 0, 10, b);
        assertEquals(4, four.get("returned"));
        assertEquals(b - 4, size(four));
        assertEquals(3, page(TEN, 0, 10, b - 1).get("returned"));
    }

    @Test
    void aPageThatFitsIsNotCutForTheNotesReserve() {
        long whole = size(page(TEN, 0, 10, 0));
        Map<String, Object> p = page(TEN, 0, 10, (int) whole);
        assertEquals(10, p.get("returned"));
        assertFalse(p.containsKey("size_limited"));
        assertEquals(true, page(TEN, 0, 10, (int) whole - 1).get("size_limited"));
    }

    @Test
    void theCallersHintGoesIntoTheNote() {
        String hint = "Try count_by. " + "h".repeat(300); // longer than an item, so leaving it out of the reserve shows
        Map<String, Object> p = Page.of(TEN, 0, 10, s -> s, 1000, Map.of(), Map.of(), hint);
        String note = (String) p.get("note");
        assertTrue(note.contains(hint + " For the next rows"), note);
        assertTrue(size(p) <= 1000, "the reserve must include the hint: " + size(p));
    }

    @Test
    void countsUtf8BytesNotCharacters() {
        // "ä" is 2 bytes: each item is 202 bytes; the budget leaves 300 bytes for items, so one fits (as
        // characters, 102 + 103, two would)
        List<String> umlauts = Collections.nCopies(3, "ä".repeat(100));
        long skeleton = size(page(umlauts, 0, 3, 1)) - 202;
        Map<String, Object> p = page(umlauts, 0, 3, (int) skeleton + 300);
        assertEquals(1, p.get("returned"));
        assertEquals(true, p.get("size_limited"));
    }

    @Test
    void fieldsBeforeAndAfterCountAndKeepTheirPlace() {
        Map<String, Object> plain = Page.of(TEN, 0, 10, s -> s, 1400, Map.of(), Map.of(), null);
        Map<String, Object> p = Page.of(TEN, 0, 10, s -> s, 1400, Map.of("words", List.of("w".repeat(300))),
                Map.of("excluded", "y".repeat(500)), null);
        assertTrue((Integer) p.get("returned") < (Integer) plain.get("returned"), p.get("returned") + " vs " + plain.get("returned"));
        assertEquals(10, plain.get("returned"));
        assertTrue(size(p) <= 1400, "page is " + size(p) + " bytes");
        List<String> keys = new ArrayList<>(p.keySet());
        assertEquals("words", keys.get(0));
        assertEquals("excluded", keys.get(keys.size() - 1));
    }

    @Test
    void anOversizeItemStillComesAloneSoPagingMovesOn() {
        Map<String, Object> p = page(TEN, 3, 10, 10);
        assertEquals(1, p.get("returned"));
        assertEquals(4, p.get("next_offset"));
        assertEquals(true, p.get("size_limited"));
    }

    @Test
    void notSizeLimitedWhenTheLimitEndsThePage() {
        Map<String, Object> p = page(TEN, 0, 1, 10);
        assertEquals(1, p.get("returned"));
        assertFalse(p.containsKey("size_limited"));
        Map<String, Object> last = page(TEN, 9, 10, 10);
        assertNull(last.get("next_offset"));
        assertFalse(last.containsKey("size_limited"));
    }

    @Test
    void zeroMeansNoBudget() {
        Map<String, Object> p = page(TEN, 0, 10, 0);
        assertEquals(10, p.get("returned"));
        assertFalse(p.containsKey("size_limited"));
        assertThrows(IllegalArgumentException.class, () -> page(TEN, 0, 10, -1));
    }

    @Test
    void pagingByNextOffsetReturnsEveryItemOnce() {
        List<String> all = new ArrayList<>();
        for (int i = 0; i < 37; i++) all.add(i + ":" + "y".repeat(i * 7 % 50));
        List<Object> seen = new ArrayList<>();
        Integer offset = 0;
        int pages = 0;
        while (offset != null) {
            Map<String, Object> p = page(all, offset, 500, 900);
            seen.addAll((List<?>) p.get("items"));
            offset = (Integer) p.get("next_offset");
            pages++;
        }
        assertEquals(all, seen);
        assertTrue(pages > 1, "the budget should have split the list");
    }

    @Test
    void defaultOverloadUsesTheDefaultBudget() {
        List<String> big = Collections.nCopies(500, "z".repeat(1000));
        Map<String, Object> p = Page.of(big, 0, 500, s -> s);
        int k = (Integer) p.get("returned");
        assertTrue(k > 10 && k < 17, "returned " + k);
        assertTrue(size(p) <= 16 * 1024, "page is " + size(p) + " bytes");
        assertEquals(true, p.get("size_limited"));
    }

    @Test
    void budgetSettingBlankIsTheDefaultAndBadValuesSayWhy() {
        assertEquals(16 * 1024, Page.budgetBytes(null));
        assertEquals(16 * 1024, Page.budgetBytes(""));
        assertEquals(16 * 1024, Page.budgetBytes("  "));
        assertEquals(0, Page.budgetBytes("0"));
        assertEquals(8 * 1024, Page.budgetBytes("8"));
        assertEquals(32 * 1024, Page.budgetBytes(" 32 "));
        assertEquals(Page.MAX_KB * 1024, Page.budgetBytes(String.valueOf(Page.MAX_KB)));
        for (String bad : List.of("16KB", "16.5", "-1", String.valueOf(Page.MAX_KB + 1), "9999999999")) {
            Exception e = assertThrows(IllegalArgumentException.class, () -> Page.budgetBytes(bad), bad);
            assertTrue(e.getMessage().contains("MOVEBANK_MIRROR_MCP_PAGE_KB") && e.getMessage().contains("'" + bad + "'"),
                    e.getMessage());
        }
    }
}
