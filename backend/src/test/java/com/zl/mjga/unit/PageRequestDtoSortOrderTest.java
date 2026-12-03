package com.zl.mjga.unit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zl.mjga.dto.PageRequestDto;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.assertj.core.groups.Tuple;
import org.jooq.SortField;
import org.jooq.SortOrder;
import org.junit.jupiter.api.Test;
import org.springframework.beans.MutablePropertyValues;
import org.springframework.validation.DataBinder;

/**
 * 多字段排序测试：ORDER BY 的优先级取决于字段先后，排序字段必须保持调用方给定的顺序
 *
 * @author roc
 * @since 2026/12/3
 */
class PageRequestDtoSortOrderTest {

    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    @Test
    void setSortBy_givenMultipleFields_shouldKeepRequestedPriority() {
        PageRequestDto<Void> pageRequestDto = new PageRequestDto<>();

        pageRequestDto.setSortBy("id:asc,name:desc,createTime:asc");

        // 期望 ORDER BY id ASC, name DESC, create_time ASC
        assertThat(pageRequestDto.getSortFields())
                .extracting(SortField::getName)
                .containsExactly("id", "name", "create_time");
        assertThat(pageRequestDto.getSortFields())
                .extracting(SortField::getOrder)
                .containsExactly(SortOrder.ASC, SortOrder.DESC, SortOrder.ASC);
    }

    @Test
    void setSortBy_givenReversedPriority_shouldProduceDifferentOrdering() {
        PageRequestDto<Void> idFirst = new PageRequestDto<>();
        idFirst.setSortBy("id:asc,name:desc");
        PageRequestDto<Void> nameFirst = new PageRequestDto<>();
        nameFirst.setSortBy("name:desc,id:asc");

        // 两种写法必须得到不同的 ORDER BY，否则调用方无法控制多字段排序的优先级
        assertThat(orderByOf(idFirst)).containsExactly("id ASC", "name DESC");
        assertThat(orderByOf(nameFirst)).containsExactly("name DESC", "id ASC");
    }

    @Test
    void jsonSortBy_shouldKeepDocumentOrder() throws Exception {
        PageRequestDto<Void> pageRequestDto =
                OBJECT_MAPPER.readValue(
                        "{\"sortBy\":\"id:asc,name:desc\"}",
                        new TypeReference<PageRequestDto<Void>>() {});

        assertThat(orderByOf(pageRequestDto)).containsExactly("id ASC", "name DESC");
    }

    @Test
    void queryParamsMapBinding_shouldKeepBindingOrderAndRejectIllegalField() {
        // query string 还能以 sortBy[key]=direction 的形式直接写入 Map（如 sortBy[id]=ASC），
        // 这条路径不经过 setSortBy(String)：既要保持绑定顺序，字段名也要在 getSortFields 里再校验一次，
        // 否则非法字段会一路进入 SQL，变成 "column does not exist" 的 500
        PageRequestDto<Void> pageRequestDto = new PageRequestDto<>();
        MutablePropertyValues queryParams = new MutablePropertyValues();
        queryParams.add("sortBy[id]", "DESC");
        queryParams.add("sortBy[name]", "ASC");
        new DataBinder(pageRequestDto).bind(queryParams);

        assertThat(pageRequestDto.getSortBy())
                .containsExactly(
                        Map.entry("id", PageRequestDto.Direction.DESC),
                        Map.entry("name", PageRequestDto.Direction.ASC));
        assertThat(orderByOf(pageRequestDto)).containsExactly("id DESC", "name ASC");

        PageRequestDto<Void> illegalField = new PageRequestDto<>();
        new DataBinder(illegalField)
                .bind(new MutablePropertyValues(Map.of("sortBy[name; select 1]", "DESC")));

        assertThat(illegalField.getSortBy()).containsKey("name; select 1");
        assertThatThrownBy(() -> illegalField.getSortFields())
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void getSortFields_givenNoSortBy_shouldFallBackToIdDesc() {
        PageRequestDto<Void> pageRequestDto = new PageRequestDto<>();

        assertThat(pageRequestDto.getSortFields())
                .extracting(SortField::getName, SortField::getOrder)
                .containsExactly(Tuple.tuple("id", SortOrder.DESC));
    }

    @Test
    void setSortBy_givenDuplicatedField_shouldKeepLastDirectionOnly() {
        PageRequestDto<Void> pageRequestDto = new PageRequestDto<>();

        pageRequestDto.setSortBy("id:asc,id:desc");

        // 同一字段重复出现时以最后一次为准，不应产生自相矛盾的 ORDER BY
        assertThat(orderByOf(pageRequestDto)).containsExactly("id DESC");
    }

    private static List<String> orderByOf(PageRequestDto<?> pageRequestDto) {
        return pageRequestDto.getSortFields().stream()
                .map(field -> field.getName() + " " + field.getOrder())
                .collect(Collectors.toList());
    }
}
