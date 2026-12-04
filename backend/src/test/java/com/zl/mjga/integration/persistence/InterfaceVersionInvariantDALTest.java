package com.zl.mjga.integration.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import com.zl.mjga.repository.api.InterfaceVersionRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.jdbc.Sql;

/**
 * 版本不变量的 DAL 测试：当前版本在同一接口内唯一；路径占用判定与网关路由同口径
 *
 * @author roc
 * @since 2026/12/4
 */
class InterfaceVersionInvariantDALTest extends AbstractDataAccessLayerTest {

    @Autowired private InterfaceVersionRepository interfaceVersionRepository;

    @Test
    @Sql(
            statements = {
                "INSERT INTO api_gateway.api_interface (id, name, code) VALUES (1, 'a', 'code-a')",
                "INSERT INTO api_gateway.api_interface (id, name, code, deleted) VALUES (2,"
                        + " 'removed', 'code-removed', TRUE)",
                // 同一接口下出现两个 current 版本，正是原先新增/更新版本时不做处理的结果
                "INSERT INTO api_gateway.api_interface_version (id, api_id, version, is_current,"
                        + " http_method, path) VALUES (11, 1, 'v1', TRUE, 'POST', '/api/old')",
                "INSERT INTO api_gateway.api_interface_version (id, api_id, version, is_current,"
                        + " http_method, path) VALUES (12, 1, 'v2', TRUE, 'POST', '/api/live')",
                "INSERT INTO api_gateway.api_interface_version (id, api_id, version, is_current,"
                        + " http_method, path) VALUES (13, 1, 'v0', FALSE, 'POST', '/api/v0')",
                "INSERT INTO api_gateway.api_interface_version (id, api_id, version, is_current,"
                        + " http_method, path, deleted) VALUES (14, 1, 'v3', TRUE, 'POST',"
                        + " '/api/v3', TRUE)",
                // 已删除接口的当前版本：网关不会路由过去
                "INSERT INTO api_gateway.api_interface_version (id, api_id, version, is_current,"
                        + " http_method, path) VALUES (21, 2, 'v1', TRUE, 'GET', '/api/removed')",
            })
    void clearCurrentExcept_shouldLeaveOnlyTheGivenVersionCurrent() {
        int demoted = interfaceVersionRepository.clearCurrentExcept(1L, 12L);

        assertThat(demoted).isEqualTo(1);
        assertThat(interfaceVersionRepository.fetchOneById(12L).getIsCurrent()).isTrue();
        assertThat(interfaceVersionRepository.fetchOneById(11L).getIsCurrent()).isFalse();
        assertThat(interfaceVersionRepository.fetchOneById(13L).getIsCurrent()).isFalse();
        // 已删除的版本不在未删除集合里，不被触碰
        assertThat(interfaceVersionRepository.fetchOneById(14L).getIsCurrent()).isTrue();
        // 其它接口不受影响
        assertThat(interfaceVersionRepository.fetchOneById(21L).getIsCurrent()).isTrue();
    }

    @Test
    @Sql(
            statements = {
                "INSERT INTO api_gateway.api_interface (id, name, code) VALUES (1, 'a', 'code-a')",
                "INSERT INTO api_gateway.api_interface (id, name, code, deleted) VALUES (2,"
                        + " 'removed', 'code-removed', TRUE)",
                "INSERT INTO api_gateway.api_interface_version (id, api_id, version, is_current,"
                        + " http_method, path) VALUES (11, 1, 'v1', TRUE, 'POST', '/api/live')",
                "INSERT INTO api_gateway.api_interface_version (id, api_id, version, is_current,"
                        + " http_method, path) VALUES (21, 2, 'v1', TRUE, 'GET', '/api/removed')",
            })
    void clearCurrentExcept_givenNullVersionId_shouldDemoteEveryCurrentVersion() {
        // 新增版本时还没有 ID：该接口下所有 current 版本都要让位
        int demoted = interfaceVersionRepository.clearCurrentExcept(1L, null);

        assertThat(demoted).isEqualTo(1);
        assertThat(interfaceVersionRepository.fetchCurrentByApiId(1L)).isNull();
    }

    @Test
    @Sql(
            statements = {
                "INSERT INTO api_gateway.api_interface (id, name, code) VALUES (1, 'a', 'code-a')",
                "INSERT INTO api_gateway.api_interface (id, name, code) VALUES (3, 'c', 'code-c')",
                "INSERT INTO api_gateway.api_interface (id, name, code, deleted) VALUES (2,"
                        + " 'removed', 'code-removed', TRUE)",
                "INSERT INTO api_gateway.api_interface_version (id, api_id, version, is_current,"
                        + " http_method, path) VALUES (11, 1, 'v1', TRUE, 'POST', '/api/live')",
                "INSERT INTO api_gateway.api_interface_version (id, api_id, version, is_current,"
                        + " http_method, path) VALUES (31, 3, 'v1', FALSE, 'POST', '/api/not-yet')",
                "INSERT INTO api_gateway.api_interface_version (id, api_id, version, is_current,"
                        + " http_method, path) VALUES (21, 2, 'v1', TRUE, 'GET', '/api/removed')",
            })
    void existsOtherInvocableCurrent_shouldFollowGatewayRoutingRules() {
        // 被"别的"可路由当前版本占用
        assertThat(
                        interfaceVersionRepository.existsOtherInvocableCurrent(
                                "POST", "/api/live", null))
                .isTrue();
        assertThat(interfaceVersionRepository.existsOtherInvocableCurrent("POST", "/api/live", 99L))
                .isTrue();
        // 版本自己就是占用者：不算冲突
        assertThat(interfaceVersionRepository.existsOtherInvocableCurrent("POST", "/api/live", 11L))
                .isFalse();
        // 方法或路径不同、非当前版本、所属接口已删除：都不算占用
        assertThat(interfaceVersionRepository.existsOtherInvocableCurrent("GET", "/api/live", null))
                .isFalse();
        assertThat(
                        interfaceVersionRepository.existsOtherInvocableCurrent(
                                "POST", "/api/not-yet", null))
                .isFalse();
        assertThat(
                        interfaceVersionRepository.existsOtherInvocableCurrent(
                                "GET", "/api/removed", null))
                .isFalse();
    }
}
