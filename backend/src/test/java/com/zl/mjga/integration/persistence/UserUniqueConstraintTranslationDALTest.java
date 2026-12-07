package com.zl.mjga.integration.persistence;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.zl.mjga.repository.UserRepository;
import org.jooq.generated.api_gateway.tables.pojos.User;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.test.context.jdbc.Sql;

/**
 * 用户名唯一约束的异常翻译测试：注册流程靠捕获该异常把并发重复注册转成业务错误，前提是它确实以 Spring 的 DataIntegrityViolationException 抛出
 *
 * @author roc
 * @since 2026/12/5
 */
class UserUniqueConstraintTranslationDALTest extends AbstractDataAccessLayerTest {

    @Autowired private UserRepository userRepository;

    @Test
    @Sql(
            statements =
                    "INSERT INTO api_gateway.user (id, username, password) VALUES (1, 'dave',"
                            + " 'encoded')")
    void insert_givenDuplicateUsername_shouldRaiseDataIntegrityViolation() {
        User duplicate = new User().setUsername("dave").setPassword("encoded");

        // 另一个并发注册请求插入同名用户时发生的事情。
        // 必须翻译成 DuplicateKeyException：注册流程按它识别"用户名重复"并转成业务错误
        assertThatThrownBy(() -> userRepository.insert(duplicate))
                .isInstanceOf(DuplicateKeyException.class);
    }
}
