package com.zl.mjga.integration.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.zl.mjga.repository.PermissionRepository;
import com.zl.mjga.repository.RolePermissionMapRepository;
import com.zl.mjga.repository.RoleRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.test.context.jdbc.Sql;

/**
 * role_permission_map 按权限解绑的 DAL 测试：权限被角色引用时不能直接删除，必须先解绑
 *
 * @author roc
 * @since 2026/12/3
 */
class RolePermissionMapDALTest extends AbstractDataAccessLayerTest {

    @Autowired private RolePermissionMapRepository rolePermissionMapRepository;

    @Autowired private PermissionRepository permissionRepository;

    @Autowired private RoleRepository roleRepository;

    @Test
    @Sql(
            statements = {
                "INSERT INTO api_gateway.role (id, code, name) VALUES (1, 'testRoleA',"
                        + " 'testRoleA')",
                "INSERT INTO api_gateway.permission (id, code, name) VALUES (1,"
                        + " 'testPermissionA', 'testPermissionA')",
                "INSERT INTO api_gateway.role_permission_map (role_id, permission_id) VALUES (1,"
                        + " 1)",
            })
    void deleteByPermissionId_givenBoundPermission_shouldAllowDeletingPermissionAfterwards() {
        rolePermissionMapRepository.deleteByPermissionId(1L);

        permissionRepository.deleteById(1L);

        assertThat(permissionRepository.existsById(1L)).isFalse();
        // 只解绑权限，角色本身必须保留
        assertThat(roleRepository.existsById(1L)).isTrue();
        assertThat(rolePermissionMapRepository.fetchByRoleId(1L)).isEmpty();
    }

    @Test
    @Sql(
            statements = {
                "INSERT INTO api_gateway.role (id, code, name) VALUES (1, 'testRoleA',"
                        + " 'testRoleA')",
                "INSERT INTO api_gateway.permission (id, code, name) VALUES (1,"
                        + " 'testPermissionA', 'testPermissionA')",
                "INSERT INTO api_gateway.role_permission_map (role_id, permission_id) VALUES (1,"
                        + " 1)",
            })
    void deletePermission_withoutUnbinding_shouldBeRejectedByForeignKey() {
        // 说明解绑存在的理由：绕过 service 直接删权限会被 RESTRICT 外键拒绝（表现为 500）
        assertThatThrownBy(() -> permissionRepository.deleteById(1L))
                .isInstanceOf(DataAccessException.class);
    }

    @Test
    @Sql(
            statements = {
                "INSERT INTO api_gateway.permission (id, code, name) VALUES (1,"
                        + " 'testPermissionA', 'testPermissionA')",
                "INSERT INTO api_gateway.permission (id, code, name) VALUES (2,"
                        + " 'testPermissionB', 'testPermissionB')",
                "INSERT INTO api_gateway.role (id, code, name) VALUES (1, 'testRoleA',"
                        + " 'testRoleA')",
                "INSERT INTO api_gateway.role_permission_map (role_id, permission_id) VALUES (1,"
                        + " 1)",
                "INSERT INTO api_gateway.role_permission_map (role_id, permission_id) VALUES (1,"
                        + " 2)",
            })
    void deleteByPermissionId_shouldOnlyRemoveBindingsOfThatPermission() {
        rolePermissionMapRepository.deleteByPermissionId(1L);

        assertThat(rolePermissionMapRepository.fetchByRoleId(1L))
                .extracting(mapping -> mapping.getPermissionId())
                .containsExactly(2L);
    }
}
