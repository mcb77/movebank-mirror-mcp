package de.firetail.compat.movebank.mirror.mcp.tools;

import com.fasterxml.jackson.core.JsonProcessingException;
import org.springframework.ai.util.json.JsonParser;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * The one shape of every list result: {total, offset, returned, next_offset, items}, plus size_limited and note
 * when the page was ended early by the size budget, plus the caller's own fields before and after.
 *
 * <p>The size budget exists because MCP clients cut large tool results without telling the model (pi keeps the
 * start and end of anything over 20 KB); a model that sees "returned: 500" but only part of the rows fills in
 * the rest. A page therefore ends before the item that would take the whole result past the budget, says so,
 * and {@code next_offset} continues from there. Sizes are JSON bytes (UTF-8) as Spring AI's {@link JsonParser}
 * writes the tool result. Two exceptions: a page always holds at least one item, so paging always moves on,
 * even when that item alone is over the budget; and the caller's own fields are never cut, so if they alone
 * pass the budget (e.g. a search with a very long query), the page still holds one item and is over it.
 */
final class Page {

    static final int DEFAULT_LIMIT = 50;
    static final int MAX_LIMIT = 500;

    /** Default size budget for a whole result: 16 KB, under pi's 20 KB cut. */
    static final int DEFAULT_MAX_KB = 16;
    static final int DEFAULT_MAX_BYTES = DEFAULT_MAX_KB * 1024;
    /** Largest budget the setting accepts, in KB (keeps KB * 1024 far from int overflow). */
    static final int MAX_KB = 1_000_000;
    static final String BUDGET_ENV = "MOVEBANK_MIRROR_MCP_PAGE_KB";

    static final String OFFSET_HELP = "Index of the first item to return (default 0); use next_offset of the previous page.";
    static final String LIMIT_HELP = "Items per page, 1 to " + MAX_LIMIT + " (default " + DEFAULT_LIMIT + "). A page "
            + "also ends early at the server's size budget (16 KB unless configured): then size_limited is true and "
            + "returned is less than limit. Prefer narrower filters over paging through many pages.";

    private Page() {}

    /**
     * The size budget in bytes from the setting's text (KB): blank means the default, 0 means no budget.
     * @throws IllegalArgumentException for anything but a whole number from 0 to {@link #MAX_KB}
     */
    static int budgetBytes(String kb) {
        if (kb == null || kb.isBlank()) return DEFAULT_MAX_BYTES;
        int v;
        try {
            v = Integer.parseInt(kb.trim());
        } catch (NumberFormatException e) {
            v = -1;
        }
        if (v < 0 || v > MAX_KB) {
            throw new IllegalArgumentException(BUDGET_ENV + " (movebank.page.max-kb) must be a whole number of KB from 0 "
                    + "(no budget) to " + MAX_KB + ", or empty for the default " + DEFAULT_MAX_KB + "; got '" + kb + "'");
        }
        return v * 1024;
    }

    /** {@link #of(List, Integer, Integer, Function, int)} with the default size budget. */
    static <T> Map<String, Object> of(List<T> all, Integer offset, Integer limit, Function<T, Object> render) {
        return of(all, offset, limit, render, DEFAULT_MAX_BYTES);
    }

    /** {@link #of(List, Integer, Integer, Function, int, Map, Map, String)} with no fields of the caller's own. */
    static <T> Map<String, Object> of(List<T> all, Integer offset, Integer limit, Function<T, Object> render,
                                      int maxBytes) {
        return of(all, offset, limit, render, maxBytes, Map.of(), Map.of(), null);
    }

    /**
     * One page of {@code all}, each item rendered by {@code render}, between the caller's fields {@code before}
     * and {@code after}. {@code next_offset} is null on the last page. The page ends early, with
     * {@code size_limited: true} and a note, when the next item would take the whole result past
     * {@code maxBytes}; it always holds at least one item. {@code maxBytes} 0 means no budget. {@code hint}, if
     * not null, goes into the note before the paging advice: a cheaper route the caller knows answers the same
     * query (only the caller can tell, e.g. whether count_by has all of its filters).
     * @throws IllegalArgumentException for a negative offset or a limit out of range
     */
    static <T> Map<String, Object> of(List<T> all, Integer offset, Integer limit, Function<T, Object> render,
                                      int maxBytes, Map<String, ?> before, Map<String, ?> after, String hint) {
        int off = offset == null ? 0 : offset;
        int lim = limit == null ? DEFAULT_LIMIT : limit;
        if (off < 0) throw new IllegalArgumentException("offset must be 0 or more, got " + off);
        if (lim < 1 || lim > MAX_LIMIT) {
            throw new IllegalArgumentException("limit must be between 1 and " + MAX_LIMIT + ", got " + lim);
        }
        if (maxBytes < 0) throw new IllegalArgumentException("maxBytes must be 0 or more, got " + maxBytes);
        int from = Math.min(off, all.size()), end = Math.min(from + lim, all.size());
        List<Object> items = new ArrayList<>(end - from);
        for (int i = from; i < end; i++) items.add(render.apply(all.get(i)));

        int kept = items.size();
        Integer next = end < all.size() ? end : null;
        if (maxBytes > 0 && kept > 1
                && jsonBytes(assemble(all.size(), off, kept, next, false, null, items, before, after)) > maxBytes) {
            // it must be cut: everything but the items, with the note at its longest; what is left is the items' share
            Map<String, Object> skeleton = assemble(all.size(), off, end - from, all.size(), true,
                    note(end - from, end - from, maxBytes, all.size(), hint), List.of(), before, after);
            kept = Math.min(fitting(items, maxBytes - jsonBytes(skeleton)), items.size() - 1);
        }
        boolean sizeLimited = kept < items.size();
        int to = from + kept;
        return assemble(all.size(), off, kept, to < all.size() ? to : null, sizeLimited,
                sizeLimited ? note(kept, end - from, maxBytes, to, hint) : null, items.subList(0, kept), before, after);
    }

    private static Map<String, Object> assemble(int total, int offset, int returned, Integer nextOffset,
                                                boolean sizeLimited, String note, List<Object> items,
                                                Map<String, ?> before, Map<String, ?> after) {
        Map<String, Object> page = new LinkedHashMap<>(before);
        page.put("total", total);
        page.put("offset", offset);
        page.put("returned", returned);
        page.put("next_offset", nextOffset);
        if (sizeLimited) {
            page.put("size_limited", true);
            page.put("note", note);
        }
        page.put("items", items);
        page.putAll(after);
        return page;
    }

    private static String note(int returned, int asked, int maxBytes, int nextOffset, String hint) {
        return "Page ended after " + returned + " of the " + asked + " items asked for, at the server's size budget of "
                + budgetText(maxBytes) + ". " + (hint == null ? "" : hint + " ")
                + "For the next rows, call again with the same arguments and offset=" + nextOffset + ".";
    }

    static String budgetText(int maxBytes) {
        return maxBytes % 1024 == 0 ? maxBytes / 1024 + " KB" : maxBytes + " bytes";
    }

    /**
     * How many leading {@code items} fit, as JSON array elements (with the commas between them), into
     * {@code budget} bytes: at least 1 when there are any, all when they all fit.
     */
    static int fitting(List<?> items, long budget) {
        long bytes = 0;
        for (int i = 0; i < items.size(); i++) {
            bytes += jsonBytes(items.get(i)) + (i == 0 ? 0 : 1);
            if (bytes > budget) return Math.max(i, Math.min(1, items.size()));
        }
        return items.size();
    }

    static long jsonBytes(Object value) {
        try {
            return JsonParser.getObjectMapper().writeValueAsBytes(value).length;
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("value not serialisable as JSON: " + e.getMessage(), e);
        }
    }
}
