package com.veyra.platform.web;

import java.util.Map;

/**
 * Translates {@code sort=field,direction} into an ORDER BY clause. Client text never reaches
 * the SQL: only the column names supplied by the caller do.
 */
public final class SortParameter {

    private SortParameter() {
    }

    public static String toOrderBy(String sort, Map<String, String> columnsByField) {
        String[] parts = sort.split(",", -1);
        String column = columnsByField.get(parts[0]);
        String direction = parts.length == 1 ? "asc" : parts[1];
        if (column == null || parts.length > 2 || !(direction.equals("asc") || direction.equals("desc"))) {
            throw ApiException.badRequest("INVALID_SORT",
                    "Sort must be one of " + columnsByField.keySet().stream().sorted().toList()
                            + ", optionally followed by ,asc or ,desc.");
        }
        return column + " " + direction;
    }
}
