package com.zl.mjga.integration.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import com.zl.mjga.repository.api.InterfaceVersionRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.jdbc.Sql;

/**
 * 上传接口时的路径占用判定测试：已删除的接口不应继续占用 method + path
 *
 * @author roc
 * @since 2026/12/4
 */
class InterfaceVersionPathOccupancyDALTest extends AbstractDataAccessLayerTest {

    @Autowired private InterfaceVersionRepository interfaceVersionRepository;

    @Test
    @Sql(
            statements = {
                "INSERT INTO api_gateway.api_interface (id, name, code) VALUES (1, 'live',"
                        + " 'live-code')",
                "INSERT INTO api_gateway.api_interface (id, name, code, deleted) VALUES (2,"
                        + " 'removed', 'removed-code', TRUE)",
                "INSERT INTO api_gateway.api_interface (id, name, code, enabled, deleted) VALUES"
                        + " (3, 'removed-pending', 'removed-pending-code', FALSE, TRUE)",
                "INSERT INTO api_gateway.api_interface_version (api_id, version, is_current,"
                        + " http_method, path) VALUES (1, 'v1', TRUE, 'POST', '/api/live')",
                // 接口被逻辑删除后，它的当前版本行仍然存在
                "INSERT INTO api_gateway.api_interface_version (api_id, version, is_current,"
                        + " http_method, path) VALUES (2, 'v1', TRUE, 'POST', '/api/removed')",
                "INSERT INTO api_gateway.api_interface_version (api_id, version, is_current,"
                        + " http_method, path) VALUES (3, 'v1', TRUE, 'GET',"
                        + " '/api/removed-pending')",
            })
    void fetchCurrentByMethodPath_shouldNotTreatDeletedInterfaceAsOccupant() {
        // 仍然存在的接口（含待审核的未启用接口）占用其路径
        assertThat(interfaceVersionRepository.fetchCurrentByMethodPath("POST", "/api/live"))
                .isNotNull();

        // 已删除的接口（无论删除前是否启用）不再占用路径：网关已经不会把请求路由过去
        assertThat(interfaceVersionRepository.fetchCurrentByMethodPath("POST", "/api/removed"))
                .isNull();
        assertThat(
                        interfaceVersionRepository.fetchCurrentByMethodPath(
                                "GET", "/api/removed-pending"))
                .isNull();
    }

    @Test
    @Sql(
            statements = {
                "INSERT INTO api_gateway.api_interface (id, name, code, enabled) VALUES (1,"
                        + " 'pending', 'pending-code', FALSE)",
                "INSERT INTO api_gateway.api_interface_version (api_id, version, is_current,"
                        + " http_method, path) VALUES (1, 'v1', TRUE, 'POST', '/api/pending')",
            })
    void fetchCurrentByMethodPath_givenPendingInterface_shouldStillOccupyPath() {
        // 待审核（未启用）的接口仍然占用路径，保持原有的上传查重规则不变
        assertThat(interfaceVersionRepository.fetchCurrentByMethodPath("POST", "/api/pending"))
                .isNotNull();
        assertThat(interfaceVersionRepository.fetchCurrentByMethodPath("GET", "/api/pending"))
                .isNull();
    }
}
