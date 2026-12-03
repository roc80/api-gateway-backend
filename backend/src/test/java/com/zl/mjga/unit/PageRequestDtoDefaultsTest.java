package com.zl.mjga.unit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.zl.mjga.dto.PageRequestDto;
import com.zl.mjga.dto.urp.UserQueryDto;
import org.junit.jupiter.api.Test;

/**
 * 分页参数缺省值与边界校验测试：分页对象由 query string / JSON 直接绑定，不会经过带校验的构造器
 *
 * @author roc
 * @since 2026/12/3
 */
class PageRequestDtoDefaultsTest {

    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    @Test
    void noArgConstructor_shouldFallBackToDefaultPageSize() {
        PageRequestDto<UserQueryDto> pageRequestDto = new PageRequestDto<>();

        // size 为 long 的缺省值是 0，以前会直接拼出 LIMIT 0，任何列表都查不出数据
        assertThat(pageRequestDto.getSize()).isEqualTo(PageRequestDto.DEFAULT_SIZE);
        assertThat(pageRequestDto.getOffset()).isZero();
    }

    @Test
    void jsonBody_withoutPageAndSize_shouldFallBackToDefaultPageSize() throws Exception {
        PageRequestDto<UserQueryDto> pageRequestDto =
                OBJECT_MAPPER.readValue(
                        "{\"request\":{\"username\":\"dave\"}}",
                        OBJECT_MAPPER
                                .getTypeFactory()
                                .constructParametricType(PageRequestDto.class, UserQueryDto.class));

        assertThat(pageRequestDto.getSize()).isEqualTo(PageRequestDto.DEFAULT_SIZE);
        assertThat(pageRequestDto.getRequest().getUsername()).isEqualTo("dave");
    }

    @Test
    void setters_givenZeroOrNegativeValues_shouldReject() {
        PageRequestDto<UserQueryDto> pageRequestDto = new PageRequestDto<>();

        // 非法的分页参数以前会原样进入 SQL：LIMIT 0 恒为空，负数则触发数据库报错（500）
        assertThatThrownBy(() -> pageRequestDto.setSize(0))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> pageRequestDto.setSize(-5))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> pageRequestDto.setPage(-1))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void setters_givenHugePageShouldRejectInsteadOfOverflowing() {
        PageRequestDto<UserQueryDto> pageRequestDto = new PageRequestDto<>();
        pageRequestDto.setPage(Long.MAX_VALUE);
        pageRequestDto.setSize(Long.MAX_VALUE);

        assertThatThrownBy(() -> pageRequestDto.getOffset())
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void jsonBody_givenZeroSize_shouldBeRejectedAtDeserialization() {
        assertThatThrownBy(
                        () ->
                                OBJECT_MAPPER.readValue(
                                        "{\"page\":0,\"size\":0}", PageRequestDto.class))
                .isInstanceOf(com.fasterxml.jackson.databind.JsonMappingException.class);
    }
}
