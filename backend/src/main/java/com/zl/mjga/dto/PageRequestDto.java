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

    private long page;
    private long size;
    private T request;

    @Schema(description = "排序字段", example = "name:asc,age:desc", type = "string")
    private Map<String, Direction> sortBy = new LinkedHashMap<>();

    public PageRequestDto(int page, int size) {
        checkPageAndSize(page, size);
        this.page = page;
        this.size = size;
    }

    public PageRequestDto(int page, int size, Map<String, Direction> sortBy) {
        checkPageAndSize(page, size);
        this.page = page;
        this.size = size;
        this.sortBy = sortBy;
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

    /** 按调用方给定的先后顺序生成排序字段：多字段排序的优先级就是这里的位置先后 */
    public List<SortField<Object>> getSortFields() {
        if (sortBy.isEmpty()) {
            return List.of(field(name("id")).sort(SortOrder.DESC));
        }
        List<SortField<Object>> sortFields = new ArrayList<>(sortBy.size());
        for (Map.Entry<String, Direction> entry : sortBy.entrySet()) {
            // sortBy 还能以 sortBy[key]=direction 的 query 参数直接绑定进 Map，不经过 setSortBy(String) 的校验
            if (!verifySortField(entry.getKey())) {
                throw new IllegalArgumentException(
                        String.format(
                                "Invalid Sort field %s. Sort field must match %s",
                                entry.getKey(), REGEX));
            }
            sortFields.add(
                    field(name(convertCamelCaseToSnake(entry.getKey())))
                            .sort(SortOrder.valueOf(entry.getValue().getKeyword())));
        }
        return sortFields;
    }

    private void checkPageAndSize(int page, int size) {
        if (page < 0) {
            throw new IllegalArgumentException("Page index must not be less than zero");
        }

        if (size < 1) {
            throw new IllegalArgumentException("Page size must not be less than one");
        }
    }

    public long getOffset() {
        if (page == 0) {
            return 0;
        } else {
            return (page - 1) * size;
        }
    }

    public void setSortBy(String sortBy) {
        this.sortBy = convertSortBy(sortBy);
    }

    private Map<String, Direction> convertSortBy(String sortBy) {
        // 必须保持调用方书写顺序：ORDER BY 的优先级取决于字段先后，HashMap 的迭代顺序由 hash 决定
        Map<String, Direction> result = new LinkedHashMap<>();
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
