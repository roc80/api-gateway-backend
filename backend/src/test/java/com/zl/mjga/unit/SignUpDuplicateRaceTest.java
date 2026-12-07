package com.zl.mjga.unit;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.zl.mjga.dto.sign.SignUpDto;
import com.zl.mjga.exception.BusinessException;
import com.zl.mjga.repository.UserRepository;
import com.zl.mjga.service.SignService;
import com.zl.mjga.service.UserRolePermissionService;
import org.jooq.generated.api_gateway.tables.pojos.User;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.security.crypto.password.PasswordEncoder;

/**
 * 并发注册同名用户的测试：唯一约束才是最终裁决，被它拒绝时要返回可解释的业务错误而不是 500
 *
 * @author roc
 * @since 2026/12/5
 */
@ExtendWith(MockitoExtension.class)
class SignUpDuplicateRaceTest {

    @Mock private UserRepository userRepository;

    @Mock private PasswordEncoder passwordEncoder;

    @Mock private UserRolePermissionService userRolePermissionService;

    @InjectMocks private SignService signService;

    @Test
    void
            signUp_givenUsernameTakenBetweenCheckAndInsert_shouldReportDuplicateInsteadOfSystemError() {
        // 查重时用户还不存在，插入时已被并发请求占用
        when(userRolePermissionService.isUsernameDuplicate("dave")).thenReturn(false);
        when(passwordEncoder.encode("pwd")).thenReturn("encoded");
        doThrow(new DuplicateKeyException("duplicate key value violates unique constraint"))
                .when(userRepository)
                .insert(any(User.class));

        assertThatThrownBy(() -> signService.signUp(signUpDto("dave", "pwd")))
                .isInstanceOf(BusinessException.class)
                .hasMessage("username dave already exist");
        // 注册没有成功，不能去绑定默认角色
        verify(userRolePermissionService, never()).bindRoleModuleToUser(anyLong(), anyList());
    }

    @Test
    void signUp_givenDuplicateKeyException_shouldKeepTheCauseForDiagnosis() {
        when(userRolePermissionService.isUsernameDuplicate("dave")).thenReturn(false);
        when(passwordEncoder.encode("pwd")).thenReturn("encoded");
        DuplicateKeyException duplicateKey =
                new DuplicateKeyException("duplicate key value violates unique constraint");
        doThrow(duplicateKey).when(userRepository).insert(any(User.class));

        assertThatThrownBy(() -> signService.signUp(signUpDto("dave", "pwd")))
                .isInstanceOf(BusinessException.class)
                .hasCause(duplicateKey);
    }

    @Test
    void signUp_givenOtherIntegrityViolation_shouldPropagateUnchanged() {
        // 与用户名重复无关的完整性冲突（如字段缺失）不属于这个场景，不应被伪装成"用户名已存在"
        when(userRolePermissionService.isUsernameDuplicate("dave")).thenReturn(false);
        when(passwordEncoder.encode("pwd")).thenReturn("encoded");
        org.springframework.dao.DataIntegrityViolationException other =
                new org.springframework.dao.DataIntegrityViolationException(
                        "null value in column password");
        doThrow(other).when(userRepository).insert(any(User.class));

        assertThatThrownBy(() -> signService.signUp(signUpDto("dave", "pwd"))).isEqualTo(other);
    }

    private static SignUpDto signUpDto(String username, String password) {
        SignUpDto signUpDto = new SignUpDto();
        signUpDto.setUsername(username);
        signUpDto.setPassword(password);
        return signUpDto;
    }
}
