package com.zl.mjga.integration.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import com.zl.mjga.repository.UserRepository;
import java.util.List;
import org.jooq.DSLContext;
import org.jooq.Record;
import org.jooq.Result;
import org.jooq.generated.api_gateway.tables.pojos.User;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.jdbc.Sql;

/**
 * access_key 索引迁移的 DAL 测试：迁移语句在 Postgres 上可执行，索引真实存在，按 access_key 查询能命中
 *
 * <p>测试环境走的是 db/migration/test 下的建表脚本，主迁移不会自动执行；这里用与 V1_0_9__index_user_access_key.sql
 * 完全相同的语句在测试库上执行一次并验证结果。
 *
 * @author roc
 * @since 2026/12/5
 */
class UserAccessKeyIndexDALTest extends AbstractDataAccessLayerTest {

    private static final String CREATE_INDEX_SQL =
            "CREATE INDEX IF NOT EXISTS idx_user_access_key ON api_gateway.user (access_key)";

    @Autowired private UserRepository userRepository;

    @Autowired private DSLContext dslContext;

    @Test
    @Sql(
            statements = {
                // 与主迁移一致的语句在这里再执行一遍：IF NOT EXISTS 保证可重复执行
                "CREATE INDEX IF NOT EXISTS idx_user_access_key ON api_gateway.user (access_key)",
                "DELETE FROM api_gateway.user",
                "INSERT INTO api_gateway.user (username, password, access_key) VALUES ('dave',"
                        + " 'encoded', 'ak-dave')",
            })
    void accessKeyIndex_shouldExistAndLookupShouldHit() {
        // 索引真实存在于 user 表的 access_key 列上
        Result<Record> indexes =
                dslContext
                        .selectFrom("pg_indexes")
                        .where("tablename = 'user'")
                        .and("indexname = 'idx_user_access_key'")
                        .fetch();

        assertThat(indexes).isNotEmpty();

        // 建索引不应影响查询语义
        User user = userRepository.fetchOneByAccessKey("ak-dave");
        assertThat(user.getUsername()).isEqualTo("dave");
        assertThat(userRepository.fetchOneByAccessKey("ak-missing")).isNull();

        // access_key 相互不同（生成器按随机字节生成），索引建立在唯一性前提之下
        List<?> duplicates =
                dslContext.selectFrom("api_gateway.user").where("access_key = 'ak-dave'").fetch();
        assertThat(duplicates).hasSize(1);
    }

    @Test
    void migrationFile_shouldUseTheSameStatementAsTheTest() throws Exception {
        // 防止迁移脚本与测试中执行的语句漂移：忽略换行与缩进后必须一致
        String migration =
                java.nio.file.Files.readString(
                        java.nio.file.Path.of(
                                "src/main/resources/db/migration/V1_0_9__index_user_access_key.sql"));
        assertThat(normalize(migration)).contains(normalize(CREATE_INDEX_SQL));
    }

    private static String normalize(String sql) {
        return sql.replaceAll("\\s+", " ").trim();
    }
}
