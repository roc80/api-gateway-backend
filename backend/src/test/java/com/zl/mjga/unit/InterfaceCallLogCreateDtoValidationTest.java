package com.zl.mjga.unit;

import static org.assertj.core.api.Assertions.assertThat;

import com.zl.mjga.dto.api.InterfaceCallLogCreateDto;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import java.util.Set;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * 调用日志 DTO 的约束注解测试：注解必须能被 Bean Validation 实际执行，并如实表达"必填 / 非负"
 *
 * @author roc
 * @since 2026/12/5
 */
class InterfaceCallLogCreateDtoValidationTest {

    private static ValidatorFactory validatorFactory;

    private static Validator validator;

    @BeforeAll
    static void setUp() {
        validatorFactory = Validation.buildDefaultValidatorFactory();
        validator = validatorFactory.getValidator();
    }

    @AfterAll
    static void tearDown() {
        validatorFactory.close();
    }

    @Test
    void validate_givenCompleteLog_shouldHaveNoViolations() {
        // 网关上报的埋点在耗时为 0 时按 0 落库（见 InterfaceCallReportServiceImpl），必须能通过校验
        Set<ConstraintViolation<InterfaceCallLogCreateDto>> violations =
                validator.validate(
                        new InterfaceCallLogCreateDto(
                                3L, 7L, "dave", "{\"a\":1}", "{\"b\":2}", 200, true, 0));

        assertThat(violations).isEmpty();
    }

    @Test
    void validate_givenMissingRequiredFields_shouldReportThemAsNotNull() {
        Set<ConstraintViolation<InterfaceCallLogCreateDto>> violations =
                validator.validate(
                        new InterfaceCallLogCreateDto(null, null, "", null, null, null, null, -1));

        // 原先 Long/Integer/Boolean 上标注的是 @NotEmpty：Bean Validation 没有适用于这些类型的校验器，
        // 一旦真的执行校验就会抛 UnexpectedTypeException，而不是返回下面这些违规项
        assertThat(violations)
                .extracting(violation -> violation.getPropertyPath().toString())
                .containsExactlyInAnyOrder(
                        "apiId", "versionId", "caller", "statusCode", "success", "durationMs");
    }

    @Test
    void validate_givenNegativeIds_shouldReportThem() {
        Set<ConstraintViolation<InterfaceCallLogCreateDto>> violations =
                validator.validate(
                        new InterfaceCallLogCreateDto(-1L, 0L, "dave", null, null, 0, false, 5));

        assertThat(violations)
                .extracting(violation -> violation.getPropertyPath().toString())
                .containsExactlyInAnyOrder("apiId", "versionId", "statusCode");
    }
}
