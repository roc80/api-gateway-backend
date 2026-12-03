package com.zl.mjga.integration.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.zl.mjga.repository.PermissionRepository;
import com.zl.mjga.repository.RolePermissionMapRepository;
import com.zl.mjga.repository.RoleRepository;
import com.zl.mjga.repository.UserRepository;
import com.zl.mjga.repository.UserRoleMapRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.test.context.jdbc.Sql;

/**
 * 删除用户/角色前的解绑 DAL 测试：RESTRICT 外键下必须先清理 user_role_map / role_permission_map
 *
 * @author roc
 * @since 2026/12/3
 */
class UserRoleMapDALTest extends AbstractDataAccessLayerTest {

    @Autowired private UserRoleMapRepository userRoleMapRepository;

    @Autowired private RolePermissionMapRepository rolePermissionMapRepository;

    @Autowired private UserRepository userRepository;

    @Autowired private RoleRepository roleRepository;

    @Autowired private PermissionRepository permissionRepository;

    @Test
    @Sql(
            statements = {
                "INSERT INTO api_gateway.user (id, username, password) VALUES (1, 'testUserA',"
                        + " 'pwd')",
                "INSERT INTO api_gateway.role (id, code, name) VALUES (1, 'GENERAL', 'GENERAL')",
                "INSERT INTO api_gateway.user_role_map (user_id, role_id) VALUES (1, 1)",
            })
    void deleteUser_withoutUnbinding_shouldBeRejectedByForeignKey() {
        // 注册流程会给每个用户绑定 GENERAL，因此"直接删用户"对任何正常用户都会失败（500）
        assertThatThrownBy(() -> userRepository.deleteById(1L))
                .isInstanceOf(DataAccessException.class);
    }

    @Test
    @Sql(
            statements = {
                "INSERT INTO api_gateway.user (id, username, password) VALUES (1, 'testUserA',"
                        + " 'pwd')",
                "INSERT INTO api_gateway.role (id, code, name) VALUES (1, 'GENERAL', 'GENERAL')",
                "INSERT INTO api_gateway.user_role_map (user_id, role_id) VALUES (1, 1)",
            })
    void deleteUser_afterUnbinding_shouldSucceedAndKeepRole() {
        userRoleMapRepository.deleteByUserId(1L);

        userRepository.deleteById(1L);

        assertThat(userRepository.existsById(1L)).isFalse();
        assertThat(roleRepository.existsById(1L)).isTrue();
    }

    @Test
    @Sql(
            statements = {
                "INSERT INTO api_gateway.user (id, username, password) VALUES (1, 'testUserA',"
                        + " 'pwd')",
                "INSERT INTO api_gateway.role (id, code, name) VALUES (1, 'testRoleA',"
                        + " 'testRoleA')",
                "INSERT INTO api_gateway.permission (id, code, name) VALUES (1,"
                        + " 'testPermissionA', 'testPermissionA')",
                "INSERT INTO api_gateway.user_role_map (user_id, role_id) VALUES (1, 1)",
                "INSERT INTO api_gateway.role_permission_map (role_id, permission_id) VALUES (1,"
                        + " 1)",
            })
    void deleteRole_withoutUnbinding_shouldBeRejectedByForeignKey() {
        assertThatThrownBy(() -> roleRepository.deleteById(1L))
                .isInstanceOf(DataAccessException.class);
    }

    @Test
    @Sql(
            statements = {
                "INSERT INTO api_gateway.user (id, username, password) VALUES (1, 'testUserA',"
                        + " 'pwd')",
                "INSERT INTO api_gateway.user (id, username, password) VALUES (2, 'testUserB',"
                        + " 'pwd')",
                "INSERT INTO api_gateway.role (id, code, name) VALUES (1, 'testRoleA',"
                        + " 'testRoleA')",
                "INSERT INTO api_gateway.role (id, code, name) VALUES (2, 'testRoleB',"
                        + " 'testRoleB')",
                "INSERT INTO api_gateway.permission (id, code, name) VALUES (1,"
                        + " 'testPermissionA', 'testPermissionA')",
                "INSERT INTO api_gateway.user_role_map (user_id, role_id) VALUES (1, 1)",
                "INSERT INTO api_gateway.user_role_map (user_id, role_id) VALUES (2, 2)",
                "INSERT INTO api_gateway.role_permission_map (role_id, permission_id) VALUES (1,"
                        + " 1)",
            })
    void deleteRole_afterUnbinding_shouldSucceedAndKeepUsersPermissionsAndOtherRoles() {
        userRoleMapRepository.deleteByRoleId(1L);
        rolePermissionMapRepository.deleteByRoleId(1L);
        roleRepository.deleteById(1L);

        assertThat(roleRepository.existsById(1L)).isFalse();
        // 只解绑目标角色，其它角色及其绑定、权限、用户都必须原样保留
        assertThat(roleRepository.existsById(2L)).isTrue();
        assertThat(userRoleMapRepository.fetchByUserId(2L)).hasSize(1);
        assertThat(userRoleMapRepository.fetchByUserId(1L)).isEmpty();
        assertThat(permissionRepository.existsById(1L)).isTrue();
        assertThat(userRepository.existsById(1L)).isTrue();
        assertThat(userRepository.existsById(2L)).isTrue();
    }
}
