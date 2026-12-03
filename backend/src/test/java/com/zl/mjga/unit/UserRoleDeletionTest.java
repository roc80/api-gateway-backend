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
 * 删除用户/角色的编排测试：先解除会触发 RESTRICT 外键的绑定，再删除主体
 *
 * @author roc
 * @since 2026/12/3
 */
@ExtendWith(MockitoExtension.class)
class UserRoleDeletionTest {

    @Mock private UserRepository userRepository;

    @Mock private RoleRepository roleRepository;

    @Mock private UserRoleMapRepository userRoleMapRepository;

    @Mock private PermissionRepository permissionRepository;

    @Mock private RolePermissionMapRepository rolePermissionMapRepository;

    @Mock private PasswordEncoder passwordEncoder;

    @InjectMocks private UserRolePermissionService userRolePermissionService;

    @Test
    void deleteUser_givenUserWithRoles_shouldUnbindRolesBeforeDeletingUser() {
        userRolePermissionService.deleteUser(7L);

        InOrder inOrder = inOrder(userRoleMapRepository, userRepository);
        inOrder.verify(userRoleMapRepository).deleteByUserId(7L);
        inOrder.verify(userRepository).deleteById(7L);
    }

    @Test
    void deleteRole_givenBoundRole_shouldUnbindPermissionsAndUsersBeforeDeletingRole() {
        userRolePermissionService.deleteRole(3L);

        InOrder inOrder =
                inOrder(rolePermissionMapRepository, userRoleMapRepository, roleRepository);
        inOrder.verify(rolePermissionMapRepository).deleteByRoleId(3L);
        inOrder.verify(userRoleMapRepository).deleteByRoleId(3L);
        inOrder.verify(roleRepository).deleteById(3L);
    }

    @Test
    void deleteUser_shouldNotTouchAnyOtherAggregate() {
        userRolePermissionService.deleteUser(7L);

        verifyNoInteractions(roleRepository, permissionRepository, rolePermissionMapRepository);
    }
}
