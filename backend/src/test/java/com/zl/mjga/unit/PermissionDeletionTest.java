package com.zl.mjga.unit;

import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.verifyNoInteractions;

import com.zl.mjga.repository.PermissionRepository;
import com.zl.mjga.repository.RolePermissionMapRepository;
import com.zl.mjga.repository.RoleRepository;
import com.zl.mjga.repository.UserRepository;
import com.zl.mjga.repository.UserRoleMapRepository;
import com.zl.mjga.service.UserRolePermissionService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.password.PasswordEncoder;

/**
 * 删除权限的编排测试：先解除角色绑定再删权限本身，且全程不触碰角色表
 *
 * @author roc
 * @since 2026/12/3
 */
@ExtendWith(MockitoExtension.class)
class PermissionDeletionTest {

    @Mock private UserRepository userRepository;

    @Mock private RoleRepository roleRepository;

    @Mock private UserRoleMapRepository userRoleMapRepository;

    @Mock private PermissionRepository permissionRepository;

    @Mock private RolePermissionMapRepository rolePermissionMapRepository;

    @Mock private PasswordEncoder passwordEncoder;

    @InjectMocks private UserRolePermissionService userRolePermissionService;

    @Test
    void deletePermission_givenBoundPermission_shouldUnbindRolesBeforeDeletingIt() {
        userRolePermissionService.deletePermission(7L);

        // 绑定是 RESTRICT 外键：必须先解绑，后删权限，顺序不能颠倒
        InOrder inOrder = inOrder(rolePermissionMapRepository, permissionRepository);
        inOrder.verify(rolePermissionMapRepository).deleteByPermissionId(7L);
        inOrder.verify(permissionRepository).deleteById(7L);
    }

    @Test
    void deletePermission_givenAnyPermissionId_shouldNeverTouchRoleTable() {
        userRolePermissionService.deletePermission(1L);

        // 回归点：permissionId 与 roleId 是两套独立的自增序列，曾因误用 RoleRepository 把 id 相同的角色删掉
        verifyNoInteractions(roleRepository);
    }
}
