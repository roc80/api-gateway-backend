package com.zl.mjga.gateway.filter;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.boot.convert.ApplicationConversionService;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.util.unit.DataSize;

/**
 * 请求体上限配置绑定测试：由 Spring 创建过滤器时配置生效；不经 Spring 构造时取缺省值
 *
 * @author roc
 * @since 2026/12/4
 */
class CustomGlobalFilterConfigBindingTest {

    private final ApplicationContextRunner contextRunner =
            new ApplicationContextRunner()
                    // SpringApplication 启动时会把 ApplicationConversionService 装到 BeanFactory 上（"1MB"
                    // 这类写法靠它转换），
                    // 这里的 runner 是裸 Spring 容器，需要显式还原同样的环境
                    .withInitializer(
                            context ->
                                    context.getBeanFactory()
                                            .setConversionService(
                                                    new ApplicationConversionService()))
                    .withBean(
                            CustomGlobalFilter.class,
                            () -> new CustomGlobalFilter(null, null, null, null));

    @Test
    void maxBodyBytes_givenConfig_shouldBindDataSizeStyleValue() {
        contextRunner
                .withPropertyValues("gateway.request.max-body-bytes:1MB")
                .run(
                        context -> {
                            CustomGlobalFilter filter = context.getBean(CustomGlobalFilter.class);

                            assertThat(ReflectionTestUtils.getField(filter, "maxBodyBytes"))
                                    .isEqualTo(DataSize.ofMegabytes(1));
                        });
    }

    @Test
    void maxBodyBytes_givenNoConfig_shouldFallBackToDefault() {
        contextRunner.run(
                context -> {
                    CustomGlobalFilter filter = context.getBean(CustomGlobalFilter.class);

                    assertThat(ReflectionTestUtils.getField(filter, "maxBodyBytes"))
                            .isEqualTo(DataSize.ofKilobytes(256));
                });
    }

    @Test
    void maxBodyBytes_givenFilterConstructedWithoutSpring_shouldHaveDefault() {
        // 单元测试直接 new 过滤器时不经过依赖注入，必须仍然带着可用的缺省上限
        CustomGlobalFilter filter = new CustomGlobalFilter(null, null, null, null);

        assertThat(ReflectionTestUtils.getField(filter, "maxBodyBytes"))
                .isEqualTo(DataSize.ofKilobytes(256));
    }
}
