package de.firetail.compat.movebank.mirror.mcp.tools;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/** The one shape of every list result: {total, offset, returned, next_offset, items}. */
final class Page {

    static final int DEFAULT_LIMIT = 50;
    static final int MAX_LIMIT = 500;

    static final String OFFSET_HELP = "Index of the first item to return (default 0); use next_offset of the previous page.";
    static final String LIMIT_HELP = "Items per page, 1 to " + MAX_LIMIT + " (default " + DEFAULT_LIMIT + ").";

    private Page() {}

    /**
     * One page of {@code all}, each item rendered by {@code render}. {@code next_offset} is null on the last
     * page.
     * @throws IllegalArgumentException for a negative offset or a limit out of range
     */
    static <T> Map<String, Object> of(List<T> all, Integer offset, Integer limit, Function<T, Object> render) {
        int off = offset == null ? 0 : offset;
        int lim = limit == null ? DEFAULT_LIMIT : limit;
        if (off < 0) throw new IllegalArgumentException("offset must be 0 or more, got " + off);
        if (lim < 1 || lim > MAX_LIMIT) {
            throw new IllegalArgumentException("limit must be between 1 and " + MAX_LIMIT + ", got " + lim);
        }
        int from = Math.min(off, all.size()), to = Math.min(from + lim, all.size());
        Map<String, Object> page = new LinkedHashMap<>();
        page.put("total", all.size());
        page.put("offset", off);
        page.put("returned", to - from);
        page.put("next_offset", to < all.size() ? to : null);
        page.put("items", all.subList(from, to).stream().map(render).toList());
        return page;
    }
}
