package com.zl.mjga.unit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.zl.mjga.dto.urp.UserUpsertDto;
import com.zl.mjga.exception.BusinessException;
import com.zl.mjga.model.urp.ERole;
import com.zl.mjga.repository.PermissionRepository;
import com.zl.mjga.repository.RolePermissionMapRepository;
import com.zl.mjga.repository.RoleRepository;
import com.zl.mjga.repository.UserRepository;
import com.zl.mjga.repository.UserRoleMapRepository;
import com.zl.mjga.service.AccessKeyGenerator;
import com.zl.mjga.service.UserRolePermissionService;
import java.util.List;
import org.jooq.generated.api_gateway.tables.pojos.Role;
import org.jooq.generated.api_gateway.tables.pojos.User;
import org.jooq.generated.api_gateway.tables.pojos.UserRoleMap;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Mockito;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.security.crypto.password.PasswordEncoder;

/**
 * 管理员创建用户的测试：创建出来的用户必须与注册流程的用户同等可用——能过网关验签（ak/sk）、具备基础角色
 *
 * @author roc
 * @since 2026/12/5
 */
@ExtendWith(MockitoExtension.class)
class AdminCreatedUserTest {

    @Mock private UserRepository userRepository;

    @Mock private RoleRepository roleRepository;

    @Mock private UserRoleMapRepository userRoleMapRepository;

    @Mock private PermissionRepository permissionRepository;

    @Mock private RolePermissionMapRepository rolePermissionMapRepository;

    @Mock private PasswordEncoder passwordEncoder;

    @Spy private AccessKeyGenerator accessKeyGenerator = new AccessKeyGenerator();

    @InjectMocks private UserRolePermissionService userRolePermissionService;

    @Test
    void upsertUser_givenNewUser_shouldGenerateAkSkAndBindGeneralRole() {
        when(userRepository.fetchOneByUsername("newbie")).thenReturn(null);
        when(passwordEncoder.encode("pwd")).thenReturn("encoded");
        // insert 回填生成的 id（真实数据库的行为），后续绑定角色需要它
        doAnswer(
                        invocation -> {
                            invocation.getArgument(0, User.class).setId(5L);
                            return null;
                        })
                .when(userRepository)
                .insert(any(User.class));
        Role generalRole = role(9L, ERole.GENERAL);
        when(roleRepository.selectByRoleCodeIn(List.of(ERole.GENERAL.name())))
                .thenReturn(List.of(generalRole));
        when(roleRepository.selectByRoleIdIn(List.of(9L))).thenReturn(List.of(generalRole));

        userRolePermissionService.upsertUser(new UserUpsertDto(null, "newbie", "pwd", true));

        // 与注册流程的用户同等可用：ak/sk 已生成、密码已加密
        ArgumentCaptor<User> captor = ArgumentCaptor.forClass(User.class);
        verify(userRepository).insert(captor.capture());
        User created = captor.getValue();
        assertThat(created.getAccessKey()).isNotBlank();
        assertThat(created.getSecretKey()).isNotBlank();
        assertThat(created.getPassword()).isEqualTo("encoded");
        // 具备 GENERAL 角色
        UserRoleMap expectedMap = new UserRoleMap().setUserId(5L).setRoleId(9L);
        verify(userRoleMapRepository).insert(Mockito.eq(List.of(expectedMap)));
        // 创建走 insert（回填 id），不走 merge
        verify(userRepository, never()).merge(any(User.class));
    }

    @Test
    void upsertUser_givenExistingUser_shouldMergeWithoutTouchingCredentialsOrRoles() {
        User existing =
                new User()
                        .setId(5L)
                        .setUsername("dave")
                        .setAccessKey("existing-ak")
                        .setSecretKey("existing-sk");
        when(userRepository.fetchOneById(5L)).thenReturn(existing);

        userRolePermissionService.upsertUser(new UserUpsertDto(5L, "dave", null, false));

        // 更新路径不重新生成 ak/sk（会使既有凭证失效），也不重绑角色（绑定是整体替换语义，会清掉已有角色）
        ArgumentCaptor<User> captor = ArgumentCaptor.forClass(User.class);
        verify(userRepository).merge(captor.capture());
        assertThat(captor.getValue().getAccessKey()).isEqualTo("existing-ak");
        assertThat(captor.getValue().getSecretKey()).isEqualTo("existing-sk");
        assertThat(captor.getValue().getEnable()).isFalse();
        verify(userRepository, never()).insert(any(User.class));
        verify(userRoleMapRepository, never()).deleteByUserId(any(Long.class));
    }

    @Test
    void upsertUser_givenExistingUsername_shouldReportDuplicateWithoutInserting() {
        when(userRepository.fetchOneByUsername("dave")).thenReturn(new User().setId(5L));

        assertThatThrownBy(
                        () ->
                                userRolePermissionService.upsertUser(
                                        new UserUpsertDto(null, "dave", "pwd", true)))
                .isInstanceOf(BusinessException.class)
                .hasMessage("username dave already exist");
        verify(userRepository, never()).insert(any(User.class));
    }

    @Test
    void upsertUser_givenUsernameTakenBetweenCheckAndInsert_shouldReportDuplicateWithCause() {
        when(userRepository.fetchOneByUsername("newbie")).thenReturn(null);
        when(passwordEncoder.encode("pwd")).thenReturn("encoded");
        DuplicateKeyException duplicateKey =
                new DuplicateKeyException("duplicate key value violates unique constraint");
        doThrow(duplicateKey).when(userRepository).insert(any(User.class));

        assertThatThrownBy(
                        () ->
                                userRolePermissionService.upsertUser(
                                        new UserUpsertDto(null, "newbie", "pwd", true)))
                .isInstanceOf(BusinessException.class)
                .hasMessage("username newbie already exist")
                .hasCause(duplicateKey);
        // 注册没有成功，不能去绑定默认角色
        verify(userRoleMapRepository, never()).insert(anyList());
    }

    private static Role role(Long id, ERole eRole) {
        Role role = new Role();
        role.setId(id);
        role.setCode(eRole.name());
        role.setName(eRole.name());
        return role;
    }
}
