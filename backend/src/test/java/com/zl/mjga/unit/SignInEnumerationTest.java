package com.zl.mjga.unit;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.zl.mjga.dto.sign.SignInDto;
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
import org.springframework.security.crypto.password.PasswordEncoder;

/**
 * 登录失败信息测试：登录接口不能被用来枚举用户名或探出账号的启用状态
 *
 * @author roc
 * @since 2026/12/5
 */
@ExtendWith(MockitoExtension.class)
class SignInEnumerationTest {

    @Mock private UserRepository userRepository;

    @Mock private PasswordEncoder passwordEncoder;

    @Mock private UserRolePermissionService userRolePermissionService;

    @InjectMocks private SignService signService;

    @Test
    void signIn_givenUnknownUsernameAndGivenWrongPassword_shouldFailIndistinguishably() {
        when(userRepository.fetchOneByUsername("unknown")).thenReturn(null);
        when(userRepository.fetchOneByUsername("dave"))
                .thenReturn(new User().setUsername("dave").setPassword("encoded").setEnable(true));
        when(passwordEncoder.encode("user-not-found")).thenReturn("dummy-hash");
        when(passwordEncoder.matches(anyString(), anyString())).thenReturn(false);

        // 原先一个是 "user not found"、一个是 "password invalid"：据此就能判断某个用户名是否已注册
        assertThatThrownBy(() -> signService.signIn(new SignInDto("unknown", "whatever")))
                .isInstanceOf(BusinessException.class)
                .hasMessage("invalid username or password");
        assertThatThrownBy(() -> signService.signIn(new SignInDto("dave", "wrong-password")))
                .isInstanceOf(BusinessException.class)
                .hasMessage("invalid username or password");
    }

    @Test
    void signIn_givenUnknownUsername_shouldStillPerformAnEquallyExpensivePasswordCheck() {
        when(userRepository.fetchOneByUsername("unknown")).thenReturn(null);
        when(passwordEncoder.encode("user-not-found")).thenReturn("dummy-hash");

        assertThatThrownBy(() -> signService.signIn(new SignInDto("unknown", "whatever")))
                .isInstanceOf(BusinessException.class);

        // 用户不存在时也要走一次哈希计算与比对，否则"用户不存在"的响应明显更快，等于换了一种方式枚举
        verify(passwordEncoder).encode("user-not-found");
        verify(passwordEncoder).matches("whatever", "dummy-hash");
    }

    @Test
    void signIn_givenDisabledUserWithWrongPassword_shouldNotRevealThatTheAccountExists() {
        when(userRepository.fetchOneByUsername("dave"))
                .thenReturn(new User().setUsername("dave").setPassword("encoded").setEnable(false));
        when(passwordEncoder.matches("wrong-password", "encoded")).thenReturn(false);

        // 原先先判断启用状态再校验密码：只要知道用户名，就能探出"该账号已被禁用"
        assertThatThrownBy(() -> signService.signIn(new SignInDto("dave", "wrong-password")))
                .isInstanceOf(BusinessException.class)
                .hasMessage("invalid username or password");
    }

    @Test
    void signIn_givenDisabledUserWithCorrectPassword_shouldReportDisabled() {
        when(userRepository.fetchOneByUsername("dave"))
                .thenReturn(new User().setUsername("dave").setPassword("encoded").setEnable(false));
        when(passwordEncoder.matches("correct", "encoded")).thenReturn(true);

        // 密码正确时如实告知账号被禁用，合法用户才知道该找管理员
        assertThatThrownBy(() -> signService.signIn(new SignInDto("dave", "correct")))
                .isInstanceOf(BusinessException.class)
                .hasMessage("user disabled");
    }

    @Test
    void signIn_dummyHash_shouldBeComputedOnlyOnce() {
        when(userRepository.fetchOneByUsername(anyString())).thenReturn(null);
        when(passwordEncoder.encode("user-not-found")).thenReturn("dummy-hash");

        assertThatThrownBy(() -> signService.signIn(new SignInDto("unknown-a", "x")))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> signService.signIn(new SignInDto("unknown-b", "y")))
                .isInstanceOf(BusinessException.class);

        verify(passwordEncoder, times(1)).encode(anyString());
    }
}
