package com.zl.mjga.dto;

import static com.zl.mjga.utils.StringCaseUtils.convertCamelCaseToSnake;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import lombok.*;
import org.apache.commons.lang3.StringUtils;
import org.jooq.SortField;
import org.jooq.SortOrder;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class PageRequestDto<T> {

    public static final String REGEX = "^[a-zA-Z][a-zA-Z0-9_]*$";

    public static final String COLON = ":";

    /** 未显式传入 size 时的每页条数 */
    public static final int DEFAULT_SIZE = 10;

    private long page;

    @Schema(description = "每页条数，最小 1", defaultValue = "10", type = "integer")
    private long size = DEFAULT_SIZE;

    private T request;

    @Schema(description = "排序字段", example = "name:asc,age:desc", type = "string")
    private Map<String, Direction> sortBy = new HashMap<>();

    public PageRequestDto(int page, int size) {
        setPage(page);
        setSize(size);
    }

    public PageRequestDto(int page, int size, Map<String, Direction> sortBy) {
        setPage(page);
        setSize(size);
        this.sortBy = sortBy;
    }

    /** page/size 既可能走构造器，也可能由 query string 或 JSON 直接绑定，所以校验放在 setter 上 */
    public void setPage(long page) {
        if (page < 0) {
            throw new IllegalArgumentException("Page index must not be less than zero");
        }
        this.page = page;
    }

    public void setSize(long size) {
        if (size < 1) {
            throw new IllegalArgumentException("Page size must not be less than one");
        }
        this.size = size;
    }

    @AllArgsConstructor
    @Getter
    public enum Direction {
        // 升序
        ASC("ASC"),
        // 降序
        DESC("DESC");

        private final String keyword;

        public static Direction fromString(String value) {
            try {
                return Direction.valueOf(value.toUpperCase(Locale.US));
            } catch (Exception e) {
                throw new IllegalArgumentException(
                        String.format(
                                "Invalid value '%s' for orders given; Has to be either 'desc' or"
                                        + " 'asc' (case insensitive)",
                                value),
                        e);
            }
        }
    }

    public static PageRequestDto of(int page, int size) {
        return new PageRequestDto(page, size);
    }

    public static PageRequestDto of(int page, int size, Map<String, Direction> sortBy) {
        return new PageRequestDto(page, size, sortBy);
    }

    public List<SortField<Object>> getSortFields() {
        List<SortField<Object>> sortFields =
                sortBy.entrySet().stream()
                        .map(
                                (entry) ->
                                        field(name(convertCamelCaseToSnake(entry.getKey())))
                                                .sort(
                                                        SortOrder.valueOf(
                                                                entry.getValue().getKeyword())))
                        .toList();
        if (sortFields.isEmpty()) {
            return List.of(field(name("id")).sort(SortOrder.DESC));
        } else {
            return sortFields;
        }
    }

    public long getOffset() {
        if (page == 0) {
            return 0;
        }
        long offset = (page - 1) * size;
        if (offset < 0) {
            // 乘法溢出只会得到负数，直接交给 SQL 会变成数据库错误（500）
            throw new IllegalArgumentException("Page index times page size is too large");
        }
        return offset;
    }

    public void setSortBy(String sortBy) {
        this.sortBy = convertSortBy(sortBy);
    }

    private Map<String, Direction> convertSortBy(String sortBy) {
        Map<String, Direction> result = new HashMap<>();
        if (StringUtils.isEmpty(sortBy)) {
            return result;
        }
        for (String fieldSpaceDirection : sortBy.split(",")) {
            String[] fieldDirectionArray = fieldSpaceDirection.split(COLON);
            if (fieldDirectionArray.length != 2) {
                throw new IllegalArgumentException(
                        String.format(
                                "Invalid sortBy field format %s. The expect format is [col1"
                                        + " asc,col2 desc]",
                                sortBy));
            }
            String field = fieldDirectionArray[0];
            if (!verifySortField(field)) {
                throw new IllegalArgumentException(
                        String.format(
                                "Invalid Sort field %s. Sort field must match %s", sortBy, REGEX));
            }
            String direction = fieldDirectionArray[1];
            result.put(field, Direction.fromString(direction));
        }
        return result;
    }

    private static boolean verifySortField(String sortField) {
        Pattern pattern = Pattern.compile(REGEX);
        Matcher matcher = pattern.matcher(sortField);
        return matcher.matches();
    }
}
